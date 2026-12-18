package setupforge.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CentralManagerTest {
    @TempDir
    static Path classScratch;

    @TempDir
    Path directory;

    @BeforeAll
    static void createSmallRuntime() throws Exception {
        Path jlink = Path.of(System.getProperty("java.home"), "bin/jlink.exe");
        Process child = new ProcessBuilder(jlink.toString(), "--add-modules", "java.base", "--output",
                classScratch.resolve("runtime").toString()).inheritIO().start();
        try {
            assertTrue(child.waitFor(20, TimeUnit.SECONDS));
            assertEquals(0, child.exitValue());
        } finally {
            child.destroyForcibly();
        }
    }

    @Test
    void forwardsInstalledAppsAndControlsOnlyTheSelectedProcess() throws Exception {
        Path alpha = install("alpha-fixture");
        install("beta-fixture");
        List<String> requests = new CopyOnWriteArrayList<>();
        try (CentralManager manager = CentralManager.openAt(directory, null, id -> requests.add(id))) {
            assertEquals(2, manager.apps().size());
            assertTrue(manager.apps().stream().noneMatch(CentralManager.App::running));

            assertNull(CentralManager.openAt(directory, null, ignored -> {}));
            assertTrue(CentralManager.forwardAt(directory, alpha));
            assertEquals(2, requests.size());
            assertNull(requests.getFirst());
            assertEquals("alpha-fixture", requests.get(1));
            assertTrue(app(manager, "alpha-fixture").running());
            assertFalse(app(manager, "beta-fixture").running());

            manager.start("beta-fixture");
            awaitLog(manager, "alpha-fixture");
            awaitLog(manager, "beta-fixture");
            assertFalse(manager.logs("alpha-fixture").contains("fixture · beta-fixture"));
            assertFalse(manager.logs("beta-fixture").contains("fixture · alpha-fixture"));
            Long alphaPid = app(manager, "alpha-fixture").pid();
            Long betaPid = app(manager, "beta-fixture").pid();
            assertNotNull(alphaPid);
            assertNotNull(betaPid);
            assertNotEquals(alphaPid, betaPid);
            manager.restart("alpha-fixture");
            assertNotEquals(alphaPid, app(manager, "alpha-fixture").pid());
            assertEquals(betaPid, app(manager, "beta-fixture").pid());
            manager.stop("alpha-fixture");
            assertFalse(app(manager, "alpha-fixture").running());
            assertEquals(betaPid, app(manager, "beta-fixture").pid());
        }
    }

    @Test
    void respectsExternalLockAndReadsOnlyItsRecentLog() throws Exception {
        install("outside-fixture");
        Path home = directory.resolve("SetupForge/outside-fixture");
        Files.createDirectories(home.resolve("logs"));
        Files.writeString(home.resolve("logs/application.log"), "외부 트레이 로그");
        try (TrayManager.InstanceLock external = TrayManager.InstanceLock.tryAcquire(home);
             CentralManager manager = CentralManager.openAt(directory, null, () -> {})) {
            assertNotNull(external);
            assertTrue(app(manager, "outside-fixture").external());
            assertEquals(List.of("외부 트레이 로그"), manager.logs("outside-fixture"));
            assertThrows(IOException.class, () -> manager.start("outside-fixture"));
            assertThrows(IOException.class, () -> manager.stop("outside-fixture"));
            assertThrows(IOException.class, () -> manager.restart("outside-fixture"));
        }
        try (TrayManager.InstanceLock again = TrayManager.InstanceLock.tryAcquire(home)) {
            assertNotNull(again);
        }
    }

    @Test
    void recognizesSingleExternalJavaByPathWhenStartLogIsUnavailable() throws Exception {
        Path installed = install("external-running");
        Path home = directory.resolve("SetupForge/external-running");
        Files.createDirectories(home.resolve("logs"));
        Files.writeString(home.resolve("logs/application.log"), "로그가 이미 회전된 상황");
        Path java = installed.getParent().resolve("runtime/bin/java.exe");
        ProcessBuilder builder = new ProcessBuilder(java.toString(), "-jar",
                installed.resolve("payload/app.jar").toString(), "--exit-on-input");
        builder.directory(installed.toFile());
        Process first = builder.start();
        Process second = null;
        try (TrayManager.InstanceLock external = TrayManager.InstanceLock.tryAcquire(home)) {
            assertNotNull(external);
            try (CentralManager manager = CentralManager.openAt(directory, null, () -> {})) {
                assertEquals(first.pid(), app(manager, "external-running").pid());
                second = builder.start();
                assertNull(app(manager, "external-running").pid());
                assertTrue(app(manager, "external-running").external());
            }
            assertTrue(first.isAlive());
            assertTrue(second.isAlive());
        } finally {
            try {
                stopFixture(first);
            } finally {
                if (second != null) {
                    stopFixture(second);
                }
            }
        }
    }

    @Test
    void blocksPrivateRuntimeAlreadyRunningWithoutManagerLock() throws Exception {
        Path installed = install("orphan-fixture");
        Path java = installed.getParent().resolve("runtime/bin/java.exe");
        Process existing = new ProcessBuilder(java.toString(), "-jar",
                installed.resolve("payload/app.jar").toString(), "--exit-on-input").directory(installed.toFile()).start();
        try (CentralManager manager = CentralManager.openAt(directory, null, () -> {})) {
            assertEquals(java, TrayManager.privateJava(installed, java));
            assertNull(TrayManager.privateJava(installed, Path.of(System.getProperty("java.home"), "bin/java.exe")));
            assertThrows(IOException.class, () -> ProcessSupervisor.verifyPrivateJavaIdle(java));
            assertTrue(app(manager, "orphan-fixture").external());
            assertEquals(existing.pid(), app(manager, "orphan-fixture").pid());
            assertThrows(IOException.class, () -> manager.start("orphan-fixture"));
            assertThrows(IOException.class, () -> manager.stop("orphan-fixture"));
            assertTrue(existing.isAlive());
        } finally {
            stopFixture(existing);
        }
    }

    @Test
    void normallyExitingManagerJvmStopsItsOwnedProcess() throws Exception {
        install("hook-fixture");
        Path java = Path.of(System.getProperty("java.home"), "bin/java.exe");
        String separator = System.getProperty("path.separator");
        String classpath = String.join(separator, classDirectory(ShutdownFixture.class).toString(),
                classDirectory(CentralManager.class).toString());
        Path output = directory.resolve("shutdown-fixture-output.txt");
        Process manager = new ProcessBuilder(java.toString(), "-cp", classpath,
                ShutdownFixture.class.getName(), directory.toString())
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(manager.waitFor(15, TimeUnit.SECONDS));
            String log = Files.readString(output).strip();
            assertEquals(0, manager.exitValue(), log);
            long pid = Long.parseLong(log);
            assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
            assertTrue(Files.readString(directory.resolve("SetupForge/hook-fixture/logs/application.log"))
                    .contains("종료 · 코드"));
        } finally {
            manager.descendants().forEach(ProcessHandle::destroyForcibly);
            manager.destroyForcibly();
        }
    }

    private static Path classDirectory(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    static final class ShutdownFixture {
        public static void main(String[] args) throws Exception {
            CentralManager manager = CentralManager.openAt(Path.of(args[0]), "hook-fixture", () -> {});
            if (manager == null) {
                throw new IllegalStateException("expected local central manager");
            }
            System.out.println(app(manager, "hook-fixture").pid());
            System.exit(0);
        }
    }

    @Test
    void rejectsUnverifiedAppPathAndFallsBackWhenCentralIsAbsent() throws Exception {
        Path installed = install("valid-fixture");
        Path arbitrary = Files.createDirectories(directory.resolve("elsewhere/app"));
        Files.copy(installed.resolve("manager.properties"), arbitrary.resolve("manager.properties"));
        assertFalse(CentralManager.forwardAt(directory, installed));
        try (CentralManager manager = CentralManager.openAt(directory, null, () -> {})) {
            assertFalse(CentralManager.forwardAt(directory, arbitrary));
            Files.writeString(installed.resolve("manager.properties"), "app.id=another-fixture\napp.jar=payload/app.jar\n");
            manager.refresh();
            assertTrue(manager.apps().isEmpty());
            assertFalse(CentralManager.forwardAt(directory, installed));
        }
    }

    @Test
    void removalRequiresStoppedAppAndRefreshesOnlySelectedInstallation() throws Exception {
        Path selected = install("remove-fixture");
        install("keep-fixture");
        Path root = selected.getParent();
        Path executable = Files.createFile(root.resolve("Uninstall.exe"));
        Path logs = Files.createDirectories(directory.resolve("SetupForge/remove-fixture/logs"));
        Path saved = Files.writeString(logs.resolve("older.txt"), "keep");
        AtomicBoolean exists = new AtomicBoolean(true);
        InstallerRemoval.Registration registration = new InstallerRemoval.Registration(
                root.toString(), executable.toString(), UUID.randomUUID().toString());
        try (CentralManager manager = CentralManager.openAt(directory, null, () -> {})) {
            InstallerRemoval removal = new InstallerRemoval(id -> exists.get() ? registration : null, path -> {
                assertEquals(executable, path);
                assertEquals("제거 중", app(manager, "remove-fixture").state());
                try {
                    assertThrows(IOException.class, () -> manager.start("remove-fixture"));
                } finally {
                    Files.delete(selected.resolve("manager.properties"));
                    Files.delete(executable);
                    exists.set(false);
                }
            }, Duration.ofSeconds(1));
            manager.start("remove-fixture");
            assertThrows(IOException.class, () -> manager.uninstall("remove-fixture", removal));
            assertTrue(exists.get());
            manager.stop("remove-fixture");
            manager.uninstall("remove-fixture", removal);
            assertEquals(List.of("keep-fixture"), manager.apps().stream().map(CentralManager.App::id).toList());
            assertEquals("keep", Files.readString(saved));
        }
    }

    private Path install(String id) throws Exception {
        Path root = Files.createDirectories(directory.resolve("Programs/SetupForge-" + id));
        Path app = Files.createDirectories(root.resolve("app/payload")).getParent();
        Files.writeString(app.resolve("manager.properties"),
                "app.id=" + id + "\napp.name=설치 앱\napp.java=21\napp.jar=payload/app.jar\n");
        Path runtime = classScratch.resolve("runtime");
        try (Stream<Path> files = Files.walk(runtime)) {
            for (Path file : files.toList()) {
                Path target = root.resolve("runtime").resolve(runtime.relativize(file));
                if (Files.isDirectory(file)) {
                    Files.createDirectory(target);
                } else {
                    Files.copy(file, target);
                }
            }
        }
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, FixtureApp.class.getName());
        String name = FixtureApp.class.getName().replace('.', '/') + ".class";
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(app.resolve("payload/app.jar")), manifest);
             InputStream bytecode = FixtureApp.class.getResourceAsStream("/" + name)) {
            assertNotNull(bytecode);
            jar.putNextEntry(new JarEntry(name));
            bytecode.transferTo(jar);
            jar.closeEntry();
        }
        return app;
    }

    private static CentralManager.App app(CentralManager manager, String id) {
        return manager.apps().stream().filter(app -> app.id().equals(id)).findFirst().orElseThrow();
    }

    private static void awaitLog(CentralManager manager, String id) throws Exception {
        String expected = "fixture · " + id;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline && !manager.logs(id).contains(expected)) {
            Thread.sleep(25);
        }
        assertTrue(manager.logs(id).contains(expected));
    }

    private static void stopFixture(Process process) throws IOException, InterruptedException {
        try {
            process.getOutputStream().close();
            assertTrue(process.waitFor(10, TimeUnit.SECONDS), "fixture JVM did not exit");
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    static final class FixtureApp {
        public static void main(String[] args) throws IOException, InterruptedException {
            Path data = Path.of("").toAbsolutePath();
            System.out.println("fixture · " + data.getParent().getFileName());
            if (args.length > 0 && "--exit-on-input".equals(args[0])) {
                System.in.read();
            } else {
                Thread.sleep(45_000);
            }
        }
    }
}

