package setupforge.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import setupforge.install.InstallationSettings;

class InstallerRemovalTest {
    @TempDir
    Path local;

    @Test
    void verifiesOwnedInstallationRemovalAndLeavesUserFilesUntouched() throws Exception {
        Path root = fixture();
        Path extra = Files.writeString(root.resolve("user-extra.txt"), "keep");
        Path data = Files.createDirectories(local.resolve("SetupForge/demo/data"));
        Path settings = Files.writeString(data.resolve("prefs.txt"), "saved");
        AtomicBoolean registered = new AtomicBoolean(true);
        InstallerRemoval removal = new InstallerRemoval(
                id -> registered.get() ? registered(root) : null,
                executable -> {
                    assertEquals(root.resolve("Uninstall.exe"), executable);
                    Files.delete(root.resolve("app/manager.properties"));
                    Files.delete(executable);
                    registered.set(false);
                }, Duration.ofSeconds(1));
        removal.uninstall(local, "demo");
        assertFalse(Files.exists(root.resolve("Uninstall.exe")));
        assertEquals("keep", Files.readString(extra));
        assertEquals("saved", Files.readString(settings));
    }

    @Test
    void rejectsWrongOwnerOrCommandBeforeLaunchingAnything() throws Exception {
        Path root = fixture();
        String executable = "\"" + root.resolve("Uninstall.exe") + "\"";
        assertFalse(InstallerRemoval.ownedRegistration(
                new InstallerRemoval.Registration(root.toString(), executable, "not-an-owner"), root,
                root.resolve("Uninstall.exe")));
        AtomicBoolean ran = new AtomicBoolean();
        InstallerRemoval removal = new InstallerRemoval(
                id -> new InstallerRemoval.Registration(root.toString(), executable + " /arbitrary",
                        UUID.randomUUID().toString()),
                executablePath -> ran.set(true), Duration.ZERO);
        assertThrows(IOException.class, () -> removal.uninstall(local, "demo"));
        assertThrows(IOException.class, () -> removal.uninstall(local, "../invalid"));
        assertFalse(ran.get());
    }

    @Test
    void requiresUninstallRegistrationAndFilesToDisappear() throws Exception {
        Path root = fixture();
        InstallerRemoval removal = new InstallerRemoval(
                id -> registered(root), Files::delete, Duration.ZERO);
        IOException failure = assertThrows(IOException.class, () -> removal.uninstall(local, "demo"));
        assertTrue(failure.getMessage().contains("완료를 확인하지 못했습니다"));
    }

    @Test
    void rejectsDifferentValidRegistryOwnerBeforeLaunching() throws Exception {
        Path root = fixture();
        Files.writeString(root.resolve("app/manager.properties"),
                "app.id=demo\n" + InstallationSettings.OWNER_PROPERTY + "=99c56cb3-496d-4e55-bad0-9ace16d94a9d\n");
        AtomicBoolean started = new AtomicBoolean();
        InstallerRemoval removal = new InstallerRemoval(id -> new InstallerRemoval.Registration(
                root.toString(), root.resolve("Uninstall.exe").toString(),
                "a0683caa-eefa-42b9-b843-e0c55ff97604"), path -> started.set(true), Duration.ZERO);
        IOException error = assertThrows(IOException.class, () -> removal.uninstall(local, "demo"));
        assertTrue(error.getMessage().contains("일치하지 않습니다"));
        assertFalse(started.get());
        assertTrue(Files.isRegularFile(root.resolve("Uninstall.exe")));
    }

    private InstallerRemoval.Registration registered(Path root) {
        return new InstallerRemoval.Registration(root.toString(), "\"" + root.resolve("Uninstall.exe") + "\"",
                UUID.randomUUID().toString());
    }

    private Path fixture() throws IOException {
        Path root = Files.createDirectories(local.resolve("Programs/SetupForge-demo/app")).getParent();
        Files.writeString(root.resolve("app/manager.properties"), "app.id=demo");
        Files.createFile(root.resolve("Uninstall.exe"));
        return root.toRealPath();
    }
}

