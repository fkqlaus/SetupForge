package setupforge.builder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JavaRuntimeCatalogTest {
    @TempDir
    Path directory;

    @Test
    void picksLeastCompatibleSupportedVersionFromBytecode() throws IOException {
        assertEquals(8, detectMajor(52));
        assertEquals(17, detectMajor(53));
        assertEquals(17, detectMajor(61));
        assertEquals(21, detectMajor(62));
        assertEquals(21, detectMajor(65));
        IOException unsupported = assertThrows(IOException.class, () -> detectMajor(66));
        assertTrue(unsupported.getMessage().contains("66"));
    }

    @Test
    void excludesModuleDescriptors() throws IOException {
        assertEquals(8, detect(Map.of("App.class", header(52), "module-info.class", header(66)), false));
    }

    @Test
    void rejectsPreviewClassWhenTheSelectedCandidateLoadsIt() throws IOException {
        IOException preview = assertThrows(IOException.class, () -> detect(
                Map.of("App.class", header(65, 65535)), false));
        assertTrue(preview.getMessage().contains("미리보기"));
        assertEquals(8, detect(Map.of("App.class", header(52),
                "META-INF/versions/21/App.class", header(65, 65535)), true));
    }

    @Test
    void multiReleaseFlagControlsVersionedClassesAndSelectsHighestCandidateVariant() throws IOException {
        Map<String, byte[]> entries = Map.of("App.class", header(53),
                "META-INF/versions/9/App.class", header(66),
                "META-INF/versions/21/App.class", header(65),
                "META-INF/versions/22/App.class", header(66));
        assertEquals(21, detect(entries, true));
        assertEquals(17, detect(entries, false));
    }

    @Test
    void includesSpringBootNestedLibrariesAndTheirManifest() throws IOException {
        byte[] dependency = jar(Map.of("lib/Library.class", header(53),
                "META-INF/versions/17/lib/Library.class", header(66),
                "META-INF/versions/21/lib/Library.class", header(65)), true);
        assertEquals(21, detect(Map.of("BOOT-INF/classes/App.class", header(52),
                "BOOT-INF/lib/library.jar", dependency), false));
    }

    @Test
    void ignoresMalformedUnselectedVersionedClass() throws IOException {
        assertEquals(8, detect(Map.of("App.class", header(52),
                "META-INF/versions/17/App.class", new byte[]{0}), true));
    }

    @Test
    void rejectsOversizedCompressedNestedJar() throws IOException {
        Path archive = directory.resolve("oversized.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(archive))) {
            output.putNextEntry(new JarEntry("BOOT-INF/lib/oversized.jar"));
            byte[] zeros = new byte[1024 * 1024];
            for (int chunk = 0; chunk < 129; chunk++) {
                output.write(zeros);
            }
            output.closeEntry();
        }
        IOException oversized = assertThrows(IOException.class, () -> JavaRuntimeCatalog.detect(archive));
        assertTrue(oversized.getMessage().contains("크기가 검사 한도"));
    }

    @Test
    void identifiesInvalidNestedJar() throws IOException {
        IOException invalid = assertThrows(IOException.class, () -> detect(Map.of("App.class", header(52),
                "BOOT-INF/lib/invalid.jar", new byte[]{0}), false));
        assertTrue(invalid.getMessage().contains("BOOT-INF/lib/invalid.jar"));
    }

    @Test
    void rejectsTruncatedClassAndUnsupportedRuntimeCatalogVersion() {
        assertThrows(IOException.class, () -> detect(Map.of("App.class", new byte[]{0}), false));
        assertThrows(IOException.class, () -> JavaRuntimeCatalog.home(11));
    }

    private int detectMajor(int major) throws IOException {
        return detect(Map.of("App.class", header(major)), false);
    }

    private int detect(Map<String, byte[]> entries, boolean multiRelease) throws IOException {
        Path input = Files.createTempFile(directory, "app-", ".jar");
        Files.write(input, jar(entries, multiRelease));
        return JavaRuntimeCatalog.detect(input);
    }

    private static byte[] header(int major) {
        return header(major, 0);
    }

    private static byte[] header(int major, int minor) {
        return ByteBuffer.allocate(8).putInt(0xCAFEBABE).putShort((short) minor).putShort((short) major).array();
    }

    private static byte[] jar(Map<String, byte[]> entries, boolean multiRelease) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().putValue("Build-Jdk", "99");
        if (multiRelease) {
            manifest.getMainAttributes().putValue("Multi-Release", "true");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (JarOutputStream output = new JarOutputStream(bytes, manifest)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                output.putNextEntry(new JarEntry(entry.getKey()));
                output.write(entry.getValue());
                output.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}

