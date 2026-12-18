package setupforge.builder;

import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

final class JavaJarPackager implements ApplicationPackager {
    record JarInfo(String mainClass, boolean springBoot) {}

    static JarInfo analyze(Path jar) throws IOException {
        try (JarFile archive = new JarFile(jar.toFile())) {
            Manifest manifest = archive.getManifest();
            String mainClass = manifest == null ? null
                    : manifest.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS);
            if (mainClass == null || mainClass.isBlank()) {
                throw new IOException("JAR의 매니페스트에 Main-Class가 없습니다. 실행 가능한 JAR를 선택하세요.");
            }
            if (archive.getJarEntry(mainClass.replace('.', '/') + ".class") == null) {
                throw new IOException("JAR 안에서 Main-Class를 찾을 수 없습니다. 의존성이 포함된 실행 JAR를 선택하세요.");
            }
            if (!mainClass.startsWith("org.springframework.boot.loader.")
                    && manifest.getMainAttributes().getValue(Attributes.Name.CLASS_PATH) != null) {
                throw new IOException("외부 Class-Path를 사용하는 JAR는 지원하지 않습니다. 의존성을 JAR 안에 포함하세요.");
            }
            return new JarInfo(mainClass, mainClass.startsWith("org.springframework.boot.loader."));
        }
    }

    @Override
    public ApplicationImage createImage(BuildProject project, Path work, Path builderJar,
                                        Consumer<String> log) throws IOException, InterruptedException {
        JarInfo info = analyze(project.jar());
        int javaVersion = JavaRuntimeCatalog.detect(project.jar());
        log.accept("진입점 " + info.mainClass() + (info.springBoot() ? " · Spring Boot" : ""));
        Path jpackage = Path.of(System.getProperty("java.home"), "bin", "jpackage.exe");
        if (!Files.isRegularFile(jpackage)) {
            throw new IOException("jpackage가 있는 Windows JDK 21 이상으로 SetupForge를 실행하세요.");
        }
        Path input = Files.createDirectory(work.resolve("input"));
        Files.copy(builderJar, input.resolve("manager.jar"));

        Path output = Files.createDirectory(work.resolve("image"));
        List<String> command = new ArrayList<>(List.of(jpackage.toString(), "--type", "app-image", "--input", input.toString(),
                "--dest", output.toString(), "--name", project.id(), "--main-jar", "manager.jar",
                "--main-class", "setupforge.Main", "--app-version", project.version()));
        if (javaVersion == 21) {
            command.addAll(List.of("--runtime-image", JavaRuntimeCatalog.home(21).toString()));
        } else {
            command.addAll(List.of("--add-modules", "java.desktop,java.net.http,java.logging,jdk.crypto.ec",
                    "--jlink-options", "--strip-debug --no-man-pages --no-header-files"));
        }
        CommandRunner.run(command, work, log, "Java " + javaVersion + " 런타임 및 실행 파일 생성");
        Path image = output.resolve(project.id());
        if (!Files.isRegularFile(image.resolve("runtime/bin/java.exe"))) {
            throw new IOException("실행 이미지의 Java 런타임이 완전하지 않습니다.");
        }
        Path app = image.resolve("app");
        Files.createDirectory(app.resolve("payload"));
        Files.copy(project.jar(), app.resolve("payload/app.jar"));
        JavaRuntimeCatalog.bundle(javaVersion, app);
        Properties settings = project.managerSettings();
        settings.setProperty("app.java", Integer.toString(javaVersion));
        try (Writer writer = Files.newBufferedWriter(app.resolve("manager.properties"))) {
            settings.store(writer, "SetupForge");
        }
        return new ApplicationImage(image, project.id() + ".exe", "--manage");
    }
}