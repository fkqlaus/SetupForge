package setupforge.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import setupforge.install.InstallationSettings;

class ProcessSupervisorTest {
    @TempDir
    Path directory;

    @Test
    void collectsOutputAndExitCode() throws Exception {
        ProcessSupervisor supervisor = fixture("exit");
        try {
            supervisor.start();
            await(() -> supervisor.lines().stream().anyMatch(line -> line.contains("종료 · 코드 7")));
            assertEquals(7, supervisor.status().exitCode());
            assertEquals(ProcessSupervisor.State.FAILED, supervisor.status().state());
            assertTrue(supervisor.lines().contains("표준 출력"));
            assertTrue(supervisor.lines().contains("표준 오류"));
            assertTrue(Files.readString(directory.resolve("logs/app.log")).contains("표준 오류"));
        } finally {
            supervisor.close();
        }
    }

    @Test
    void preventsDoubleStartAndSupportsStopThenStart() throws Exception {
        ProcessSupervisor supervisor = fixture("stay");
        try {
            supervisor.start();
            Long first = supervisor.status().pid();
            assertNotNull(first);
            supervisor.start();
            assertEquals(first, supervisor.status().pid());
            supervisor.stop();
            assertEquals(ProcessSupervisor.State.STOPPED, supervisor.status().state());
            supervisor.start();
            assertNotEquals(first, supervisor.status().pid());
        } finally {
            supervisor.close();
        }
    }

    @Test
    void rotatesLogAndLimitsDisplayedOutput() throws Exception {
        ProcessSupervisor supervisor = fixture("large");
        Path logFile = directory.resolve("logs/app.log");
        try {
            supervisor.start();
            await(() -> supervisor.lines().stream().anyMatch(line -> line.contains("종료 · 코드 0")));
            assertEquals(250, supervisor.lines().size());
            assertTrue(Files.exists(logFile.resolveSibling("app.log.1")));
            assertTrue(Files.size(logFile) <= 2 * 1024 * 1024);
            assertTrue(Files.size(logFile.resolveSibling("app.log.1")) <= 2 * 1024 * 1024);
            assertTrue(supervisor.lines().getFirst().endsWith(" …"));
        } finally {
            supervisor.close();
        }
    }

    @Test
    void separatesHttpFailureFromRunningProcess() throws Exception {
        ProcessSupervisor supervisor = fixture("stay");
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            Thread.ofVirtual().start(() -> respondUnavailable(server));
            supervisor.start();
            assertEquals(ProcessSupervisor.State.RUNNING, supervisor.status().state());
            ProcessSupervisor.Health health = ProcessSupervisor.checkHealth(client, URI.create(
                    "http://127.0.0.1:" + server.getLocalPort() + "/health"), supervisor.status().pid());
            assertEquals("응답 오류 · HTTP 503", health.message());
            assertEquals(ProcessSupervisor.State.RUNNING, supervisor.status().state());
        } finally {
            supervisor.close();
        }
    }

    @Test
    void instanceLockIsExclusiveAndReusable() throws Exception {
        try (TrayManager.InstanceLock first = TrayManager.InstanceLock.tryAcquire(directory)) {
            assertNotNull(first);
            assertNull(TrayManager.InstanceLock.tryAcquire(directory));
        }
        try (TrayManager.InstanceLock again = TrayManager.InstanceLock.tryAcquire(directory)) {
            assertNotNull(again);
        }
    }

    @Test
    void healthConfigurationRequiresAnHttpEndpointWithoutCredentials() {
        assertEquals(URI.create("http://localhost:8080/health"),
                InstallationSettings.healthUri("http://localhost:8080/health"));
        assertNull(InstallationSettings.healthUri("  "));
        assertThrows(IllegalArgumentException.class, () -> InstallationSettings.healthUri("file:/config"));
        assertThrows(IllegalArgumentException.class, () -> InstallationSettings.healthUri("http://user@host/health"));
    }

    @Test
    void selectsBundledRuntimeByApplicationJavaVersion() throws IOException {
        Path app = Files.createDirectory(directory.resolve("app"));
        Path installedJava = app.resolve("jre/bin/java.exe");
        assertThrows(IOException.class, () -> TrayManager.Settings.javaExecutable(app, "17"));
        Files.createDirectories(installedJava.getParent());
        Files.createFile(installedJava);
        assertEquals(installedJava, TrayManager.Settings.javaExecutable(app, "8"));
        assertEquals(installedJava, TrayManager.Settings.javaExecutable(app, "17"));
        assertEquals(Path.of(System.getProperty("java.home"), "bin", "java.exe"),
                TrayManager.Settings.javaExecutable(app, "21"));
        assertThrows(IOException.class, () -> TrayManager.Settings.javaExecutable(app, "11"));
    }

    @Test
    void displaysHealthResultsForTheSameNumericPid() {
        Long pid = 52_350L;
        assertEquals("응답 정상 · HTTP 200", TrayManager.healthStatusText(true, pid,
                new ProcessSupervisor.Health(52_350L, "응답 정상 · HTTP 200")));
        assertEquals("응답 오류 · HTTP 503", TrayManager.healthStatusText(true, pid,
                new ProcessSupervisor.Health(52_350L, "응답 오류 · HTTP 503")));
        assertEquals("첫 응답 검사 중", TrayManager.healthStatusText(true, pid,
                new ProcessSupervisor.Health(52_351L, "응답 정상 · HTTP 200")));
    }

    @Test
    void keepsManagerAliveUntilNoTrayApplicationFinishes() throws Exception {
        Path app = Files.createDirectory(directory.resolve("installed app"));
        Path payload = Files.createDirectory(app.resolve("payload"));
        Files.writeString(app.resolve("manager.properties"), """
                app.id=tray-hidden-test
                tray.enabled=false
                app.jar=payload/app.jar
                """);
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, NoTrayChild.class.getName());
        String className = NoTrayChild.class.getName().replace('.', '/') + ".class";
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(payload.resolve("app.jar")), manifest)) {
            jar.putNextEntry(new JarEntry(className));
            try (InputStream bytecode = NoTrayChild.class.getResourceAsStream("/" + className)) {
                assertNotNull(bytecode);
                bytecode.transferTo(jar);
            }
            jar.closeEntry();
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        String classpath = String.join(System.getProperty("path.separator"),
                classDirectory(ManagerFixture.class).toString(), classDirectory(TrayManager.class).toString());
        ProcessBuilder builder = new ProcessBuilder(java.toString(), "-Djava.awt.headless=true", "-cp", classpath,
                ManagerFixture.class.getName(), app.toString());
        builder.environment().put("LOCALAPPDATA", directory.toString());
        builder.redirectErrorStream(true);
        builder.redirectOutput(directory.resolve("manager-output.log").toFile());
        long launched = System.nanoTime();
        Process manager = builder.start();
        try {
            assertTrue(manager.waitFor(15, TimeUnit.SECONDS), "headless manager should exit after the child");
            assertEquals(0, manager.exitValue());
            assertTrue(System.nanoTime() - launched >= Duration.ofSeconds(5).toNanos());
            String log = Files.readString(directory.resolve("SetupForge/tray-hidden-test/logs/application.log"));
            assertTrue(log.contains("alive without tray"));
            assertTrue(log.contains("finished after five seconds"));
        } finally {
            manager.descendants().forEach(ProcessHandle::destroyForcibly);
            manager.destroyForcibly();
        }
    }

    private static Path classDirectory(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    static final class ManagerFixture {
        public static void main(String[] args) {
            TrayManager.start(Path.of(args[0]));
        }
    }

    static final class NoTrayChild {
        public static void main(String[] args) throws InterruptedException {
            System.out.println("alive without tray");
            Thread.sleep(5_200);
            System.out.println("finished after five seconds");
        }
    }

    private ProcessSupervisor fixture(String mode) throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        Path testClasses = Path.of(ChildFixture.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return new ProcessSupervisor(List.of(java.toString(), "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                "-cp", testClasses.toString(), ChildFixture.class.getName(), mode), directory.resolve("data 한글"),
                directory.resolve("logs/app.log"));
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(condition.getAsBoolean(), "child state or output did not reach the expected value");
    }

    private static void respondUnavailable(ServerSocket server) {
        try (Socket socket = server.accept()) {
            String requestLine;
            try (BufferedReader input = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))) {
                do {
                    requestLine = input.readLine();
                } while (requestLine != null && !requestLine.isEmpty());
                socket.getOutputStream().write(("HTTP/1.1 503 Service Unavailable\r\n"
                        + "Content-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            }
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static final class ChildFixture {
        public static void main(String[] args) throws InterruptedException {
            switch (args[0]) {
                case "exit" -> {
                    System.out.println("표준 출력");
                    System.err.println("표준 오류");
                    System.exit(7);
                }
                case "stay" -> Thread.sleep(60_000);
                case "large" -> {
                    String line = "a".repeat(7000);
                    for (int index = 0; index < 620; index++) {
                        System.out.println(line);
                    }
                }
                default -> throw new IllegalArgumentException(args[0]);
            }
        }
    }
}


