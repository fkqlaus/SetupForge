package setupforge.builder;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

final class JavaRuntimeCatalog {
    private static final int[] VERSIONS = {8, 17, 21};
    private static final String VERSIONED = "META-INF/versions/";
    private static final String BOOT_LIBRARIES = "BOOT-INF/lib/";
    private static final long MAX_NESTED_JAR = 128L * 1024 * 1024;
    private static final long MAX_NESTED_BYTES = 512L * 1024 * 1024;
    private static final int MAX_NESTED_JARS = 1024;
    private static final int MAX_ENTRIES = 250_000;
    private static final int MAX_MANIFEST_BYTES = 1024 * 1024;

    private JavaRuntimeCatalog() {
    }

    static int detect(Path jar) throws IOException {
        Compatibility result = new Compatibility();
        try (JarFile archive = new JarFile(jar.toFile(), false)) {
            for (JarEntry child : inspect(archive, "", true, result)) {
                inspectNested(archive, child, result);
            }
        }
        for (int index = 0; index < VERSIONS.length; index++) {
            if (result.issues[index] == null) {
                return VERSIONS[index];
            }
        }
        throw new IOException("Java 8·17·21에서 실행할 수 있는 클래스 조합을 찾지 못했습니다. "
                + "Java 21 검사 결과 · " + result.issues[2]);
    }

    private static List<JarEntry> inspect(JarFile archive, String prefix, boolean findNested, Compatibility result)
            throws IOException {
        boolean multiRelease = isMultiRelease(archive);
        List<Map<String, ClassHeader>> candidates = List.of(new HashMap<>(), new HashMap<>(), new HashMap<>());
        List<JarEntry> children = new ArrayList<>();
        Iterator<JarEntry> entries = archive.entries().asIterator();
        while (entries.hasNext()) {
            JarEntry entry = entries.next();
            if (++result.entries > MAX_ENTRIES) {
                throw new IOException("JAR의 전체 항목 수가 검사 한도를 초과합니다.");
            }
            if (entry.isDirectory()) {
                continue;
            }
            String name = entry.getName();
            if (findNested && isBootLibrary(name)) {
                if (children.size() >= MAX_NESTED_JARS) {
                    throw new IOException("Spring Boot 라이브러리 수가 검사 한도를 초과합니다.");
                }
                children.add(entry);
            }
            if (!name.endsWith(".class")) {
                continue;
            }
            ClassLocation location = classLocation(name, multiRelease);
            if (location == null || location.logical().equals("module-info.class")
                    || location.logical().endsWith("/module-info.class")) {
                continue;
            }
            ClassHeader header = readClass(archive, entry, location.release());
            for (int index = 0; index < VERSIONS.length; index++) {
                if (location.release() <= VERSIONS[index] && result.issues[index] == null) {
                    candidates.get(index).merge(location.logical(), header,
                            (existing, found) -> existing.release() >= found.release() ? existing : found);
                }
            }
        }
        for (int index = 0; index < VERSIONS.length; index++) {
            for (ClassHeader header : candidates.get(index).values()) {
                if (header.problem() != null) {
                    result.issues[index] = header.problem() + " (" + prefix + header.name() + ")";
                    break;
                }
                if (header.major() > VERSIONS[index] + 44 || header.minor() == 65535) {
                    String issue = header.minor() == 65535
                            ? "미리보기 기능으로 컴파일된 클래스" : "지원 범위를 넘는 클래스 버전 " + header.major();
                    result.issues[index] = issue + " (" + prefix + header.name() + ")";
                    break;
                }
            }
        }
        return children;
    }

    private static boolean isMultiRelease(JarFile archive) throws IOException {
        JarEntry entry = archive.getJarEntry(JarFile.MANIFEST_NAME);
        if (entry == null) {
            return false;
        }
        try (InputStream input = archive.getInputStream(entry)) {
            byte[] bytes = input.readNBytes(MAX_MANIFEST_BYTES + 1);
            if (bytes.length > MAX_MANIFEST_BYTES) {
                throw new IOException("JAR 매니페스트가 검사 한도를 초과합니다.");
            }
            Manifest manifest = new Manifest(new ByteArrayInputStream(bytes));
            return Boolean.parseBoolean(manifest.getMainAttributes().getValue("Multi-Release"));
        }
    }

    private static boolean isBootLibrary(String name) {
        return name.startsWith(BOOT_LIBRARIES) && name.endsWith(".jar")
                && name.indexOf('/', BOOT_LIBRARIES.length()) < 0;
    }

    private static ClassLocation classLocation(String name, boolean multiRelease) {
        if (!name.startsWith(VERSIONED)) {
            return new ClassLocation(name, 0);
        }
        if (!multiRelease) {
            return null;
        }
        int slash = name.indexOf('/', VERSIONED.length());
        if (slash < 0) {
            return null;
        }
        String version = name.substring(VERSIONED.length(), slash);
        if (!version.matches("[1-9][0-9]?")) {
            return null;
        }
        int release = Integer.parseInt(version);
        String logical = name.substring(slash + 1);
        return release >= 9 && release <= 21 && !logical.startsWith("META-INF/")
                ? new ClassLocation(logical, release) : null;
    }

    private static ClassHeader readClass(JarFile archive, JarEntry entry, int release) throws IOException {
        try (DataInputStream input = new DataInputStream(new BufferedInputStream(archive.getInputStream(entry)))) {
            if (input.readInt() != 0xCAFEBABE) {
                return malformed(entry, release, "클래스 파일의 헤더가 올바르지 않습니다.");
            }
            int minor = input.readUnsignedShort();
            int major = input.readUnsignedShort();
            if (major < 45) {
                return malformed(entry, release, "클래스 파일 버전이 올바르지 않습니다.");
            }
            return new ClassHeader(entry.getName(), release, major, minor, null);
        } catch (EOFException ex) {
            return malformed(entry, release, "클래스 파일의 헤더가 잘렸습니다.");
        }
    }

    private static ClassHeader malformed(JarEntry entry, int release, String problem) {
        return new ClassHeader(entry.getName(), release, 0, 0, problem);
    }

    private static void inspectNested(JarFile archive, JarEntry child, Compatibility result) throws IOException {
        if (child.getSize() > MAX_NESTED_JAR || child.getSize() > MAX_NESTED_BYTES - result.nestedBytes) {
            throw new IOException("Spring Boot 라이브러리 크기가 검사 한도를 초과합니다. " + child.getName());
        }
        Path temp = Files.createTempFile("setupforge-library-", ".jar");
        try {
            try (InputStream input = archive.getInputStream(child); OutputStream output = Files.newOutputStream(temp)) {
                byte[] buffer = new byte[8192];
                long copied = 0;
                int read;
                while ((read = input.read(buffer)) != -1) {
                    copied += read;
                    result.nestedBytes += read;
                    if (copied > MAX_NESTED_JAR || result.nestedBytes > MAX_NESTED_BYTES) {
                        throw new IOException("Spring Boot 라이브러리 크기가 검사 한도를 초과합니다.");
                    }
                    output.write(buffer, 0, read);
                }
            }
            try (JarFile nested = new JarFile(temp.toFile(), false)) {
                inspect(nested, child.getName() + " / ", false, result);
            }
        } catch (IOException ex) {
            throw new IOException("Spring Boot 라이브러리를 검사하지 못했습니다. " + child.getName()
                    + " · " + ex.getMessage(), ex);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static Path home(int version) throws IOException {
        if (version != 8 && version != 17 && version != 21) {
            throw new IOException("지원하지 않는 Java 런타임입니다. " + version);
        }
        Path home = Path.of("tools", "runtimes", Integer.toString(version)).toAbsolutePath().normalize();
        if (!Files.isRegularFile(home.resolve("release"), LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(home.resolve("bin/java.exe"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Java " + version + " 설치 런타임이 없습니다. prepare-runtimes.ps1을 확인하세요.");
        }
        Properties release = new Properties();
        try (Reader reader = Files.newBufferedReader(home.resolve("release"))) {
            release.load(reader);
        }
        String actual = release.getProperty("JAVA_VERSION", "").replace("\"", "");
        String osName = release.getProperty("OS_NAME", "").replace("\"", "");
        String architecture = release.getProperty("OS_ARCH", "").replace("\"", "");
        String prefix = version == 8 ? "1.8" : Integer.toString(version);
        if ((!actual.equals(prefix) && !actual.startsWith(prefix + "."))
                || !osName.equalsIgnoreCase("Windows")
                || (!architecture.equals("amd64") && !architecture.equals("x86_64"))) {
            throw new IOException("Java " + version + " 런타임의 버전 또는 대상 환경이 올바르지 않습니다. " + home);
        }
        return home;
    }

    static void bundle(int version, Path app) throws IOException {
        if (version == 21) {
            return;
        }
        Path source = home(version);
        Path target = app.resolve("jre");
        Files.walkFileTree(source, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attrs) throws IOException {
                Files.createDirectory(target.resolve(source.relativize(directory)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!attrs.isRegularFile()) {
                    throw new IOException("Java 런타임에 일반 파일이 아닌 항목이 있습니다. " + file);
                }
                Files.copy(file, target.resolve(source.relativize(file)));
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private record ClassLocation(String logical, int release) {
    }

    private record ClassHeader(String name, int release, int major, int minor, String problem) {
    }

    private static final class Compatibility {
        private final String[] issues = new String[VERSIONS.length];
        private int entries;
        private long nestedBytes;
    }
}

