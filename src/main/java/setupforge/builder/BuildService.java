package setupforge.builder;

import java.io.File;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.DosFileAttributeView;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

public final class BuildService {
    private final ApplicationPackager packager = new JavaJarPackager();
    private final InstallerBuilder installer = new NsisInstallerBuilder();
    private final Path builderJar;

    BuildService(Path builderJar) {
        this.builderJar = builderJar;
    }

    public static Path buildFromFile(Path source, Path projectFile, Path outputDirectory,
                                     String nsisSelection, Consumer<String> log)
            throws IOException, InterruptedException {
        return new BuildService(source).build(BuildProject.load(projectFile), outputDirectory, nsisSelection, log);
    }

    Path build(BuildProject project, Path directory, String nsisSelection, Consumer<String> log)
            throws IOException, InterruptedException {
        project.validate();
        if (!Files.isRegularFile(builderJar)) {
            throw new IOException("배포용 SetupForge-Console.jar를 실행한 뒤 설치 파일을 만드세요.");
        }
        Path nsis = resolveNsis(nsisSelection);
        Path output = directory.toAbsolutePath().normalize();
        Files.createDirectories(output);
        Path result = output.resolve(project.id() + "-Setup-" + project.version() + ".exe");
        if (Files.exists(result)) {
            throw new IOException("같은 이름의 설치 파일이 있습니다. 출력 폴더 또는 버전을 변경하세요.");
        }
        Path work = Files.createTempDirectory("setupforge-");
        try {
            ApplicationPackager.ApplicationImage image = packager.createImage(project, work, builderJar, log);
            Path temporaryInstaller = installer.compile(project, image, work, nsis, log);
            Files.move(temporaryInstaller, result);
            log.accept("생성 완료 " + result);
            return result;
        } finally {
            removeWork(work, log);
        }
    }

    Path resolveNsis(String selected) throws IOException {
        if (selected != null && !selected.isBlank()) {
            Path candidate = Path.of(selected).toAbsolutePath().normalize();
            if (!Files.isRegularFile(candidate)) {
                throw new IOException("지정한 makensis.exe를 찾을 수 없습니다.");
            }
            return candidate;
        }
        String configured = System.getenv("MAKENSIS_EXE");
        if (configured != null && !configured.isBlank() && Files.isRegularFile(Path.of(configured))) {
            return Path.of(configured).toAbsolutePath().normalize();
        }
        for (Path path = builderJar.getParent(); path != null; path = path.getParent()) {
            Path local = path.resolve("tools/nsis/makensis.exe");
            if (Files.isRegularFile(local)) {
                return local;
            }
        }
        for (Path path : List.of(Path.of("C:/Program Files (x86)/NSIS/makensis.exe"),
                Path.of("C:/Program Files/NSIS/makensis.exe"))) {
            if (Files.isRegularFile(path)) {
                return path;
            }
        }
        String search = System.getenv("PATH");
        if (search != null) {
            for (String directory : search.split(File.pathSeparator)) {
                if (!directory.isBlank()) {
                    Path candidate = Path.of(directory).resolve("makensis.exe").toAbsolutePath().normalize();
                    if (Files.isRegularFile(candidate)) {
                        return candidate;
                    }
                }
            }
        }
        throw new IOException("NSIS를 찾을 수 없습니다. 제작 화면에서 makensis.exe 위치를 지정하세요.");
    }

    private static void removeWork(Path work, Consumer<String> log) {
        try (Stream<Path> paths = Files.walk(work)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                try {
                    deleteWorkPath(path);
                } catch (IOException exception) {
                    log.accept("임시 파일 정리 실패 " + path);
                }
            }
        } catch (IOException exception) {
            log.accept("임시 폴더 정리 실패 " + work);
        }
    }

    private static void deleteWorkPath(Path path) throws IOException {
        try {
            Files.deleteIfExists(path);
        } catch (AccessDeniedException exception) {
            DosFileAttributeView dos = Files.getFileAttributeView(path, DosFileAttributeView.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (dos == null || Files.isSymbolicLink(path) || !dos.readAttributes().isReadOnly()) {
                throw exception;
            }
            dos.setReadOnly(false);
            Files.deleteIfExists(path);
        }
    }
}
