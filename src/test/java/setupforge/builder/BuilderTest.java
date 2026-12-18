package setupforge.builder;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import setupforge.install.InstallationSettings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuilderTest {
    @TempDir
    Path temp;

    @Test
    void analyzesExecutableSpringBootJarWithoutExecutingIt() throws IOException {
        Path jar = jar("org.springframework.boot.loader.launch.JarLauncher");
        JavaJarPackager.JarInfo info = JavaJarPackager.analyze(jar);
        assertEquals("org.springframework.boot.loader.launch.JarLauncher", info.mainClass());
        assertTrue(info.springBoot());
    }

    @Test
    void rejectsJarWithoutMainClass() throws IOException {
        Path jar = jar(null);
        assertThrows(IOException.class, () -> JavaJarPackager.analyze(jar));
    }

    @Test
    void preservesKoreanLabelsAndOptionSettings() throws IOException {
        Path jar = jar("sample.Main");
        BuildProject project = project(jar);
        Path settings = temp.resolve("설치 계획.properties");
        project.validate();
        project.save(settings);
        BuildProject restored = BuildProject.load(settings);
        assertEquals(project, restored);
        assertEquals("현장 모니터", restored.managerSettings().getProperty("app.name"));
    }

    @Test
    void refusesUnsafeInstallIdentity() throws IOException {
        Path jar = jar("sample.Main");
        BuildProject project = new BuildProject(jar, "Hello", "../shared", "1.0", "",
                true, true, true, true, Map.of());
        assertThrows(IllegalArgumentException.class, project::validate);
    }

    @Test
    void translatesOptionsAndLimitsRemovalToPackagedPaths() throws IOException {
        BuildProject project = project(jar("sample.Main"));
        Path image = Files.createDirectory(temp.resolve("image"));
        Path runtime = Files.createDirectory(image.resolve("runtime"));
        Files.writeString(runtime.resolve("release"), "managed");
        Files.writeString(image.resolve("field-demo.exe"), "managed");
        String script = new NsisInstallerBuilder().render(project,
                new ApplicationPackager.ApplicationImage(image, "field-demo.exe", "--manage"), temp);
        assertTrue(script.contains("Section \"바로가기 $\\\"아이콘$\\\" $$\" DESKTOP"));
        assertTrue(script.contains("Section /o \"시작 메뉴에 등록\" START_MENU"));
        assertFalse(script.contains("Section /o \"Windows 로그인 시 자동 시작\""));
        assertTrue(script.contains("Delete \"$INSTDIR\\runtime\\release\""));
        assertFalse(script.contains("RMDir /r"));
        assertTrue(script.contains("manager.lock"));
        assertTrue(script.contains("advapi32::RegOpenKeyExW"));
        assertTrue(script.contains("SetupForgeOwner"));
        assertTrue(script.contains("Delete \"$INSTDIR\\runtime\\release\"\n  IfErrors uninstall_failed"));
    }

    @Test
    void writesOwnerIntoInstallerAndManagerSettingsAndChecksItBeforeDeletion() throws IOException {
        BuildProject project = project(jar("sample.Main"));
        Path image = Files.createDirectory(temp.resolve("image"));
        Path app = Files.createDirectory(image.resolve("app"));
        Path settings = app.resolve("manager.properties");
        Files.writeString(settings, "app.name=운영 앱\n");
        String script = new NsisInstallerBuilder().stampOwnerAndRender(project,
                new ApplicationPackager.ApplicationImage(image, "field-demo.exe", "--manage"), temp);
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(settings)) {
            properties.load(reader);
        }
        String owner = properties.getProperty(InstallationSettings.OWNER_PROPERTY);
        assertEquals(UUID.fromString(owner).toString(), owner);
        assertEquals("운영 앱", properties.getProperty("app.name"));
        assertTrue(script.contains("\"SetupForgeOwner\" \"" + owner + "\""));
        int guard = script.indexOf("StrCmp $9 \"" + owner + "\" 0 owner_mismatch");
        int deletion = script.indexOf("Delete \"$INSTDIR\\app\\manager.properties\"");
        assertTrue(guard >= 0 && deletion > guard);
        int refusal = script.indexOf("owner_mismatch:");
        assertTrue(refusal > deletion);
        assertTrue(script.substring(refusal, script.indexOf("uninstall_failed:")).contains("Abort"));
    }

    private BuildProject project(Path jar) {
        Map<BuildProject.Feature, BuildProject.Choice> values = new EnumMap<>(BuildProject.Feature.class);
        values.put(BuildProject.Feature.DESKTOP, new BuildProject.Choice(true, true, "바로가기 \"아이콘\" $", "운영 PC"));
        BuildProject.Choice startMenu = BuildProject.defaultChoice(BuildProject.Feature.START_MENU);
        values.put(BuildProject.Feature.START_MENU, new BuildProject.Choice(true, false, startMenu.title(), startMenu.description()));
        values.put(BuildProject.Feature.AUTOSTART, new BuildProject.Choice(false, false, "", ""));
        return new BuildProject(jar, "현장 모니터", "field-demo", "1.0.0", "http://localhost:8080/health",
                true, true, false, true, values);
    }

    private Path jar(String mainClass) throws IOException {
        Path path = temp.resolve("실행 파일.jar");
        Manifest manifest = new Manifest();
        Attributes attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (mainClass != null) {
            attributes.put(Attributes.Name.MAIN_CLASS, mainClass);
        }
        try (JarOutputStream archive = new JarOutputStream(Files.newOutputStream(path), manifest)) {
            if (mainClass != null) {
                archive.putNextEntry(new JarEntry(mainClass.replace('.', '/') + ".class"));
                archive.write(1);
                archive.closeEntry();
            }
        }
        return path;
    }
}