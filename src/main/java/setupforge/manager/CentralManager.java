package setupforge.manager;

import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import setupforge.install.InstallationSettings;

final class CentralManager implements AutoCloseable {
    private static final String PREFIX = "SetupForge-";
    private static final String LOG_PREFIX = "[관리자] 시작 · PID ";
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9-]{1,39}");
    private static final Pattern RESERVED = Pattern.compile("con|prn|aux|nul|com[1-9]|lpt[1-9]");
    private static final int LOG_BYTES = 256 * 1024;
    private static final int LOG_LINES = 250;

    record App(String id, String name, String state, Long pid, String health, boolean running,
               boolean external, boolean logsEnabled, boolean restartEnabled, boolean folderEnabled,
               Path logDir, Instant started, String javaVersion) {
    }

    private final Path local;
    private final CentralLink link;
    private final Map<String, Installed> installed = new LinkedHashMap<>();
    private final Map<String, Managed> owned = new LinkedHashMap<>();
    private final Map<String, String> previousStates = new LinkedHashMap<>();
    private final Set<String> removing = new HashSet<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ScheduledExecutorService health = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("setupforge-central-health").factory());
    private boolean closing;
    private Thread shutdownHook;

    static CentralManager open(Path source, String requestedId, Runnable showWindow) throws Exception {
        return open(source, requestedId, ignored -> showWindow.run());
    }

    static CentralManager open(Path source, String requestedId, Consumer<String> showWindow) throws Exception {
        Objects.requireNonNull(source);
        return openAt(localAppData(), requestedId, showWindow);
    }

    static CentralManager openAt(Path local, String requestedId, Runnable showWindow) throws Exception {
        return openAt(local, requestedId, ignored -> showWindow.run());
    }

    static CentralManager openAt(Path local, String requestedId, Consumer<String> showWindow) throws Exception {
        if (requestedId != null && !validId(requestedId)) {
            throw new IOException("관리할 프로그램 ID가 올바르지 않습니다.");
        }
        Path linkDirectory = CentralLink.directory(local);
        CentralLink link = CentralLink.acquire(linkDirectory);
        if (link == null) {
            if (CentralLink.send(linkDirectory, requestedId)) {
                return null;
            }
            throw new IOException("통합 관리 프로그램과 연결하지 못했습니다.");
        }
        CentralManager manager = new CentralManager(local, link);
        try {
            manager.refresh();
            link.listen(id -> {
                if (id != null) {
                    manager.start(id);
                }
                showWindow.accept(id);
            });
            if (requestedId != null) {
                manager.start(requestedId);
            }
            manager.registerShutdownHook();
            return manager;
        } catch (Exception exception) {
            try {
                manager.close();
            } catch (Exception cleanup) {
                exception.addSuppressed(cleanup);
            }
            throw exception;
        }
    }

    private CentralManager(Path local, CentralLink link) {
        this.local = local;
        this.link = link;
        health.scheduleWithFixedDelay(this::checkHealth, 0, 5, TimeUnit.SECONDS);
    }

    static boolean forwardOrLaunch(Path appDir) {
        try {
            return forwardAt(localAppData(), appDir);
        } catch (IOException | RuntimeException exception) {
            return false;
        }
    }

    static boolean forwardAt(Path local, Path appDir) throws IOException {
        Path programs = local.resolve("Programs").toAbsolutePath().normalize();
        Path app = appDir.toAbsolutePath().normalize();
        Path root = app.getParent();
        if (root == null || !"app".equals(app.getFileName().toString())
                || !programs.equals(root.getParent())) {
            return false;
        }
        String id = idOf(root);
        if (id == null || !Files.isDirectory(programs)) {
            return false;
        }
        Installed entry = readInstalled(local, programs.toRealPath(), root, id);
        return entry != null && CentralLink.send(local.resolve("SetupForgeConsole"), id);
    }

    synchronized void refresh() throws Exception {
        checkOpen();
        releaseExited();
        Map<String, Installed> found = new LinkedHashMap<>();
        Path programs = local.resolve("Programs");
        if (Files.isDirectory(programs)) {
            Path parent = programs.toRealPath();
            try (Stream<Path> children = Files.list(programs)) {
                for (Path root : children.sorted().toList()) {
                    String id = idOf(root);
                    if (id == null) {
                        continue;
                    }
                    Installed entry = readInstalled(local, parent, root, id);
                    if (entry != null) {
                        found.put(id, entry);
                    }
                }
            }
        }
        owned.forEach((id, app) -> found.put(id, app.entry()));
        installed.clear();
        installed.putAll(found);
        previousStates.keySet().retainAll(found.keySet());
    }

    synchronized List<App> apps() {
        return installed.values().stream().map(this::snapshot).toList();
    }

    synchronized void start(String id) throws Exception {
        checkOpen();
        if (removing.contains(id)) {
            throw new IOException("이 프로그램을 제거하고 있습니다.");
        }
        refresh();
        Installed entry = installed.get(id);
        if (entry == null) {
            throw new IOException("설치된 프로그램을 찾지 못했습니다.");
        }
        if (owned.containsKey(id)) {
            return;
        }
        TrayManager.InstanceLock lock = TrayManager.InstanceLock.tryAcquire(entry.home());
        if (lock == null) {
            throw new IOException("개별 트레이에서 실행 중입니다. 그곳에서 종료한 뒤 시작하세요.");
        }
        ProcessSupervisor supervisor = new ProcessSupervisor(
                List.of(entry.java().toString(), "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                        "-Dstderr.encoding=UTF-8", "-jar", entry.jar().toString()),
                entry.home().resolve("data"), entry.logFile());
        try {
            ProcessSupervisor.verifyPrivateJavaIdle(entry.java());
            supervisor.start();
            owned.put(id, new Managed(entry, lock, supervisor));
            previousStates.remove(id);
        } catch (Exception exception) {
            try {
                supervisor.close();
                lock.close();
            } catch (Exception cleanup) {
                // Keep the lock if we can't establish whether the process stopped.
                owned.put(id, new Managed(entry, lock, supervisor));
                exception.addSuppressed(cleanup);
            }
            previousStates.put(id, "실행 실패");
            throw exception;
        }
    }

    synchronized void stop(String id) throws Exception {
        checkOpen();
        Managed managed = owned.get(id);
        if (managed != null) {
            managed.supervisor().close();
            complete(id, managed, "중지됨");
        } else {
            Installed entry = installed.get(id);
            if (entry != null && (external(entry) || !ProcessSupervisor.processesUsing(entry.java()).isEmpty())) {
                throw new IOException("중앙 관리 프로그램이 실행한 앱만 중지할 수 있습니다.");
            }
        }
    }

    synchronized void restart(String id) throws Exception {
        Installed entry = installed.get(id);
        if (entry == null || !entry.restartEnabled()) {
            throw new IOException("이 프로그램에서 재시작을 사용할 수 없습니다.");
        }
        stop(id);
        start(id);
    }

    void uninstall(String id) throws Exception {
        uninstall(id, new InstallerRemoval());
    }

    void uninstall(String id, InstallerRemoval removal) throws Exception {
        synchronized (this) {
            checkOpen();
            if (removing.contains(id)) {
                throw new IOException("이 프로그램을 제거하고 있습니다.");
            }
            refresh();
            Installed entry = installed.get(id);
            if (entry == null) {
                throw new IOException("설치된 프로그램을 찾지 못했습니다.");
            }
            if (owned.containsKey(id)) {
                throw new IOException("프로그램을 중지한 뒤 제거하세요.");
            }
            // Ensure the lock marker exists. The NSIS uninstaller takes its own exclusive handle.
            try (TrayManager.InstanceLock lock = TrayManager.InstanceLock.tryAcquire(entry.home())) {
                if (lock == null) {
                    throw new IOException("개별 트레이를 종료한 뒤 제거하세요.");
                }
                ProcessSupervisor.verifyPrivateJavaIdle(entry.java());
            }
            removing.add(id);
        }
        boolean verified = false;
        try {
            removal.uninstall(local, id);
            verified = true;
        } finally {
            synchronized (this) {
                removing.remove(id);
                if (verified && !closing) {
                    refresh();
                }
            }
        }
    }

    synchronized List<String> logs(String id) throws IOException {
        Installed entry = installed.get(id);
        if (entry == null || !entry.logsEnabled()) {
            return List.of();
        }
        Managed managed = owned.get(id);
        return managed == null ? tail(entry.logFile()) : managed.supervisor().lines();
    }

    private App snapshot(Installed entry) {
        Managed managed = owned.get(entry.id());
        if (managed != null) {
            ProcessSupervisor.Status status = managed.supervisor().status();
            return new App(entry.id(), entry.name(), stateText(status), status.pid(),
                    TrayManager.healthStatusText(entry.health() != null, status.pid(), managed.health),
                    status.pid() != null, false, entry.logsEnabled(), entry.restartEnabled(),
                    entry.folderEnabled(), entry.logFile().getParent(), status.started(), entry.version());
        }
        if (removing.contains(entry.id())) {
            return new App(entry.id(), entry.name(), "제거 중", null, "상태 검사 대기", false, true,
                    entry.logsEnabled(), entry.restartEnabled(), entry.folderEnabled(), entry.logFile().getParent(),
                    null, entry.version());
        }
        boolean hasManager = external(entry);
        List<ProcessHandle> candidates = ProcessSupervisor.processesUsing(entry.java());
        boolean external = hasManager || !candidates.isEmpty();
        ProcessHandle logged = hasManager ? findLoggedProcess(entry) : null;
        ProcessHandle process = logged != null ? logged : candidates.size() == 1 ? candidates.getFirst() : null;
        return new App(entry.id(), entry.name(), external ? (hasManager ? "개별 트레이에서 관리 중" : "관리자 없이 실행 중 · 확인 필요")
                : previousStates.getOrDefault(entry.id(), "중지됨"),
                process == null ? null : process.pid(), external ? "상태 검사 확인 불가" : "상태 검사 대기",
                process != null, external, entry.logsEnabled(), entry.restartEnabled(), entry.folderEnabled(),
                entry.logFile().getParent(), process == null ? null : process.info().startInstant().orElse(null),
                entry.version());
    }

    private static String stateText(ProcessSupervisor.Status status) {
        return switch (status.state()) {
            case READY -> "실행 준비";
            case RUNNING -> "프로세스 실행 중";
            case STOPPED -> "중지됨";
            case EXITED -> "프로그램 종료 · 코드 " + status.exitCode();
            case FAILED -> "실행 실패" + (status.exitCode() == null ? "" : " · 코드 " + status.exitCode());
        };
    }

    private void releaseExited() throws Exception {
        for (Managed managed : List.copyOf(owned.values())) {
            String id = managed.entry().id();
            ProcessSupervisor.Status status = managed.supervisor().status();
            if (status.exitCode() != null) {
                managed.supervisor().close();
                complete(id, managed, stateText(status));
            }
        }
    }

    private void complete(String id, Managed managed, String state) throws IOException {
        managed.lock().close();
        owned.remove(id);
        previousStates.put(id, state);
    }

    private void checkHealth() {
        List<Managed> apps;
        synchronized (this) {
            apps = List.copyOf(owned.values());
        }
        for (Managed managed : apps) {
            Long pid = managed.supervisor().status().pid();
            if (pid != null && managed.entry().health() != null) {
                managed.health = ProcessSupervisor.checkHealth(http, managed.entry().health(), pid);
            }
        }
    }

    private static boolean external(Installed entry) {
        if (!Files.isRegularFile(entry.home().resolve("manager.lock"), LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try (TrayManager.InstanceLock lock = TrayManager.InstanceLock.tryAcquire(entry.home())) {
            return lock == null;
        } catch (IOException exception) {
            return true;
        }
    }

    private static ProcessHandle findLoggedProcess(Installed entry) {
        try {
            List<String> lines = tail(entry.logFile());
            for (int index = lines.size() - 1; index >= 0; index--) {
                String line = lines.get(index);
                if (line.startsWith("[관리자] 종료 · 코드 ")) {
                    return null;
                }
                if (line.startsWith(LOG_PREFIX)) {
                    long pid = Long.parseLong(line.substring(LOG_PREFIX.length()).strip());
                    return ProcessHandle.of(pid).filter(ProcessHandle::isAlive)
                            .filter(process -> ProcessSupervisor.usesExecutable(process, entry.java())).orElse(null);
                }
            }
        } catch (IOException | NumberFormatException | SecurityException exception) {
            return null;
        }
        return null;
    }

    private static List<String> tail(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !safeLogParent(file)) {
            return List.of();
        }
        ByteBuffer bytes = ByteBuffer.allocate(LOG_BYTES);
        boolean cut;
        try (SeekableByteChannel channel = Files.newByteChannel(file)) {
            long start = Math.max(0, channel.size() - LOG_BYTES);
            cut = start != 0;
            channel.position(start);
            while (bytes.hasRemaining() && channel.read(bytes) != -1) {
                // Read the size-limited recent section.
            }
        }
        String[] lines = new String(bytes.array(), 0, bytes.position(), StandardCharsets.UTF_8).split("\\R");
        int start = Math.max(cut ? 1 : 0, lines.length - LOG_LINES);
        return List.copyOf(Arrays.asList(lines).subList(Math.min(start, lines.length), lines.length));
    }

    private static boolean safeLogParent(Path file) throws IOException {
        Path directory = file.getParent();
        return directory.toRealPath().equals(directory.toAbsolutePath().normalize());
    }

    private static Installed readInstalled(Path local, Path programs, Path offered, String id) {
        try {
            Path root = programs.resolve(PREFIX + id);
            if (!offered.toRealPath().equals(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
            Path app = root.resolve("app");
            Path config = app.resolve("manager.properties");
            if (!regularWithin(root, config) || Files.size(config) > 32 * 1024) {
                return null;
            }
            Properties props = new Properties();
            try (Reader reader = Files.newBufferedReader(config, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
            if (!id.equals(props.getProperty("app.id")) || !"payload/app.jar".equals(props.getProperty("app.jar"))) {
                return null;
            }
            Path jar = app.resolve("payload/app.jar");
            String version = props.getProperty("app.java", "21");
            Path java = switch (version) {
                case "8", "17" -> app.resolve("jre/bin/java.exe");
                case "21" -> root.resolve("runtime/bin/java.exe");
                default -> null;
            };
            if (java == null || !regularWithin(root, jar) || !regularWithin(root, java)
                    || !java.toRealPath().equals(java)) {
                return null;
            }
            Path home = local.resolve("SetupForge").resolve(id).toAbsolutePath().normalize();
            for (Path candidate : List.of(home.getParent(), home, home.resolve("data"), home.resolve("logs"))) {
                if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)
                        && (!Files.isDirectory(candidate, LinkOption.NOFOLLOW_LINKS)
                        || !candidate.toRealPath().equals(candidate))) {
                    return null;
                }
            }
            return new Installed(id, props.getProperty("app.name", id), home, java, jar, version,
                    Boolean.parseBoolean(props.getProperty("tray.logs", "true")),
                    Boolean.parseBoolean(props.getProperty("tray.restart", "true")),
                    Boolean.parseBoolean(props.getProperty("tray.folder", "true")),
                    InstallationSettings.healthUri(props.getProperty("health.url", "")));
        } catch (IOException | IllegalArgumentException exception) {
            return null;
        }
    }

    private static boolean regularWithin(Path root, Path file) throws IOException {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && file.toRealPath().startsWith(root);
    }

    private static String idOf(Path root) {
        String name = root.getFileName().toString();
        if (!name.startsWith(PREFIX)) {
            return null;
        }
        String id = name.substring(PREFIX.length());
        return validId(id) ? id : null;
    }

    static boolean validId(String id) {
        return ID.matcher(id).matches() && !RESERVED.matcher(id).matches();
    }

    private static Path localAppData() throws IOException {
        String value = System.getenv("LOCALAPPDATA");
        if (value == null || value.isBlank()) {
            throw new IOException("현재 Windows 계정의 데이터 디렉터리를 찾지 못했습니다.");
        }
        return Path.of(value).toRealPath();
    }

    private void checkOpen() throws IOException {
        if (closing) {
            throw new IOException("통합 관리 프로그램을 종료하고 있습니다.");
        }
    }

    private void registerShutdownHook() {
        shutdownHook = Thread.ofPlatform().name("setupforge-central-shutdown").unstarted(() -> {
            try {
                close();
            } catch (Exception exception) {
                System.err.println("통합 관리 종료 실패 · " + exception.getMessage());
            }
        });
        Runtime.getRuntime().addShutdownHook(shutdownHook);
    }

    @Override
    public synchronized void close() throws Exception {
        if (closing) {
            return;
        }
        closing = true;
        Exception failure = null;
        for (Managed managed : List.copyOf(owned.values())) {
            try {
                managed.supervisor().close();
                complete(managed.entry().id(), managed, "중지됨");
            } catch (Exception exception) {
                if (failure == null) {
                    failure = exception;
                } else {
                    failure.addSuppressed(exception);
                }
            }
        }
        if (failure != null) {
            closing = false;
            throw failure;
        }
        health.shutdownNow();
        http.shutdownNow();
        try {
            link.close();
        } finally {
            if (shutdownHook != null && Thread.currentThread() != shutdownHook) {
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdownHook);
                } catch (IllegalStateException ignored) {
                    // A JVM shutdown already in progress will observe the closed state.
                }
            }
        }
    }

    private record Installed(String id, String name, Path home, Path java, Path jar, String version,
                             boolean logsEnabled, boolean restartEnabled, boolean folderEnabled, URI health) {
        Path logFile() {
            return home.resolve("logs").resolve("application.log");
        }
    }

    private static final class Managed {
        private final Installed entry;
        private final TrayManager.InstanceLock lock;
        private final ProcessSupervisor supervisor;
        private volatile ProcessSupervisor.Health health;

        private Managed(Installed entry, TrayManager.InstanceLock lock, ProcessSupervisor supervisor) {
            this.entry = entry;
            this.lock = lock;
            this.supervisor = supervisor;
        }

        Installed entry() {
            return entry;
        }

        TrayManager.InstanceLock lock() {
            return lock;
        }

        ProcessSupervisor supervisor() {
            return supervisor;
        }
    }
}

