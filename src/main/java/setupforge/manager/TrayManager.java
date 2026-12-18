package setupforge.manager;

import java.awt.AWTException;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.LayoutManager;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;

import setupforge.install.InstallationSettings;

final class TrayManager {
    private static final Color INK = new Color(23, 36, 50);
    private static final Color MUTED = new Color(89, 103, 119);
    private static final Color GREEN = new Color(21, 111, 88);
    private static final Color AMBER = new Color(145, 92, 18);
    private static final Color RED = new Color(159, 39, 45);
    private static final Color SURFACE = new Color(247, 249, 251);

    private final Settings settings;
    private final InstanceLock instanceLock;
    private final ProcessSupervisor supervisor;
    private final Path privateJava;
    private final ScheduledExecutorService commands =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon(false).name("setupforge-manager").factory());
    private final ScheduledExecutorService probes =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("setupforge-health").factory());
    private volatile ProcessSupervisor.Health lastProbe;
    private boolean closing;
    private JFrame window;
    private JLabel stateText;
    private JLabel detailText;
    private JLabel healthText;
    private JLabel logWarning;
    private JButton startButton;
    private JButton stopButton;
    private JButton restartButton;
    private JTextArea logs;
    private JTabbedPane tabs;
    private Timer refresh;
    private TrayIcon trayIcon;
    private List<String> displayedLogs = List.of();

    private TrayManager(Settings settings, InstanceLock instanceLock, Path privateJava) {
        this.settings = settings;
        this.instanceLock = instanceLock;
        this.privateJava = privateJava;
        this.supervisor = new ProcessSupervisor(
                List.of(settings.java().toString(), "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                        "-jar", settings.jar().toString()),
                settings.home().resolve("data"), settings.home().resolve("logs").resolve("application.log"));
    }

    static void start(Path appDir) {
        try {
            Settings settings = Settings.load(appDir);
            InstanceLock instanceLock = InstanceLock.tryAcquire(settings.home());
            if (instanceLock == null) {
                return;
            }
            TrayManager manager;
            try {
                manager = new TrayManager(settings, instanceLock, privateJava(appDir, settings.java()));
            } catch (IOException | RuntimeException exception) {
                instanceLock.close();
                throw exception;
            }
            Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().name("setupforge-shutdown").unstarted(() -> {
                try {
                    manager.supervisor.close();
                } catch (IOException | InterruptedException ex) {
                    System.err.println(ex.getMessage());
                }
            }));
            SwingUtilities.invokeLater(manager::begin);
        } catch (IOException | IllegalArgumentException ex) {
            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(null, ex.getMessage(),
                    "프로그램 시작 실패", JOptionPane.ERROR_MESSAGE));
        }
    }

    private void begin() {
        if (settings.tray()) {
            createDashboard();
            installTray();
            if (trayIcon == null) {
                showDashboard(false);
            }
        }
        refresh = new Timer(350, event -> refresh());
        refresh.start();
        runCommand(this::startApplication);
        if (settings.tray() && settings.health() != null) {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
            probes.scheduleWithFixedDelay(() -> {
                Long pid = supervisor.status().pid();
                lastProbe = pid == null ? null : ProcessSupervisor.checkHealth(client, settings.health(), pid);
            }, 0, 5, TimeUnit.SECONDS);
        }
    }

    private void installTray() {
        if (!SystemTray.isSupported()) {
            return;
        }
        try {
            PopupMenu menu = new PopupMenu();
            addItem(menu, "운영 화면 열기", () -> showDashboard(false));
            if (settings.logs()) {
                addItem(menu, "실시간 로그 보기", () -> showDashboard(true));
            }
            if (settings.folder()) {
                addItem(menu, "로그 폴더 열기", () -> runCommand(this::openLogs));
            }
            if (settings.restart()) {
                addItem(menu, "프로그램 재시작", () -> runCommand(this::restart));
            }
            menu.addSeparator();
            addItem(menu, "프로그램 및 관리자 종료", this::quit);
            TrayIcon icon = new TrayIcon(createIcon(), settings.name(), menu);
            icon.setImageAutoSize(true);
            icon.addActionListener(event -> SwingUtilities.invokeLater(() -> showDashboard(false)));
            SystemTray.getSystemTray().add(icon);
            trayIcon = icon;
        } catch (AWTException ex) {
            // The dashboard stays visible when the platform cannot register the icon.
        }
    }

    private void addItem(PopupMenu menu, String label, Runnable action) {
        MenuItem item = new MenuItem(label);
        item.addActionListener(event -> SwingUtilities.invokeLater(action));
        menu.add(item);
    }

    private static BufferedImage createIcon() {
        BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(new Color(19, 47, 61));
            graphics.fillRoundRect(1, 1, 30, 30, 8, 8);
            graphics.setColor(new Color(141, 226, 194));
            graphics.fillRoundRect(7, 8, 18, 3, 3, 3);
            graphics.fillRoundRect(7, 15, 14, 3, 3, 3);
            graphics.fillRoundRect(7, 22, 10, 3, 3, 3);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private void createDashboard() {
        window = new JFrame(settings.name() + " · 운영 관리");
        window.setIconImage(createIcon());
        window.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        window.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                if (trayIcon == null) {
                    quit();
                } else {
                    window.setVisible(false);
                }
            }
        });

        JPanel body = panel(new BorderLayout(0, 16));
        body.setBorder(BorderFactory.createEmptyBorder(22, 24, 22, 24));
        JLabel title = label(settings.name(), 26, INK, true);
        body.add(title, BorderLayout.NORTH);

        JPanel statusPanel = panel(new BorderLayout(0, 12));
        JPanel indicators = panel(new GridLayout(0, 1, 0, 8));
        stateText = label("실행 준비", 22, MUTED, true);
        detailText = label(" ", 14, MUTED, false);
        healthText = label(" ", 14, MUTED, false);
        indicators.add(stateText);
        indicators.add(detailText);
        indicators.add(healthText);
        statusPanel.add(indicators, BorderLayout.NORTH);

        JPanel actions = panel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        startButton = new JButton("시작");
        stopButton = new JButton("중지");
        restartButton = new JButton("재시작");
        startButton.addActionListener(event -> runCommand(this::startApplication));
        stopButton.addActionListener(event -> runCommand(supervisor::stop));
        restartButton.addActionListener(event -> runCommand(this::restart));
        actions.add(startButton);
        actions.add(stopButton);
        if (settings.restart()) {
            actions.add(restartButton);
        }
        if (settings.folder()) {
            JButton folderButton = new JButton("로그 폴더 열기");
            folderButton.addActionListener(event -> runCommand(this::openLogs));
            actions.add(folderButton);
        }
        statusPanel.add(actions, BorderLayout.CENTER);
        statusPanel.setBorder(BorderFactory.createEmptyBorder(20, 16, 12, 16));
        tabs = new JTabbedPane();
        tabs.addTab("상태", statusPanel);
        if (settings.logs()) {
            JPanel logPanel = panel(new BorderLayout(0, 5));
            logs = new JTextArea();
            logs.setEditable(false);
            logs.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
            logs.setBackground(new Color(21, 33, 47));
            logs.setForeground(new Color(223, 237, 244));
            logs.setCaretColor(new Color(223, 237, 244));
            logs.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
            logWarning = label("최근 출력 250줄", 12, MUTED, false);
            logPanel.add(logWarning, BorderLayout.NORTH);
            logPanel.add(new JScrollPane(logs), BorderLayout.CENTER);
            tabs.addTab("실시간 로그", logPanel);
        }
        body.add(tabs, BorderLayout.CENTER);
        window.setContentPane(body);
        window.setMinimumSize(new Dimension(640, 420));
        window.setSize(760, 510);
        window.setLocationByPlatform(true);
    }

    private static JPanel panel(LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setBackground(SURFACE);
        return panel;
    }

    private static JLabel label(String text, int size, Color color, boolean bold) {
        JLabel label = new JLabel(text);
        label.setForeground(color);
        label.setFont(label.getFont().deriveFont(bold ? Font.BOLD : Font.PLAIN, (float) size));
        return label;
    }

    private void showDashboard(boolean showLogs) {
        if (showLogs && logs != null) {
            tabs.setSelectedIndex(1);
        }
        window.setVisible(true);
        window.toFront();
    }

    private void refresh() {
        ProcessSupervisor.Status status = supervisor.status();
        if (!settings.tray()) {
            if (status.state() == ProcessSupervisor.State.EXITED || status.state() == ProcessSupervisor.State.FAILED) {
                quit();
            }
            return;
        }
        String text = switch (status.state()) {
            case READY -> "실행 준비";
            case RUNNING -> "프로세스 실행 중";
            case STOPPED -> "사용자가 중지함";
            case EXITED -> "프로그램 종료";
            case FAILED -> "실행 실패";
        };
        stateText.setText(text);
        stateText.setForeground(switch (status.state()) {
            case RUNNING -> GREEN;
            case FAILED -> RED;
            default -> MUTED;
        });
        if (trayIcon != null) {
            trayIcon.setToolTip(settings.name() + " · " + text);
        }
        boolean running = status.pid() != null;
        detailText.setText(running
                ? "프로세스 ID " + status.pid() + "   ·   실행 시간 " + elapsed(status.started())
                : status.exitCode() == null ? " " : "종료 코드 " + status.exitCode());
        String health = healthStatusText(settings.health() != null, status.pid(), lastProbe);
        healthText.setText(health);
        healthText.setForeground(health.startsWith("응답 정상") ? GREEN
                : health.startsWith("응답") ? AMBER : MUTED);
        startButton.setEnabled(!running && !closing);
        stopButton.setEnabled(running && !closing);
        restartButton.setEnabled(!closing);
        if (logs != null && window.isVisible()) {
            List<String> snapshot = supervisor.lines();
            if (!snapshot.equals(displayedLogs)) {
                displayedLogs = snapshot;
                logs.setText(String.join(System.lineSeparator(), snapshot));
                logs.setCaretPosition(logs.getDocument().getLength());
            }
            String problem = supervisor.logError();
            logWarning.setText(problem.isEmpty() ? "최근 출력 250줄" : "로그 파일 저장에 실패했습니다.");
            logWarning.setToolTipText(problem.isEmpty() ? null : problem);
        }
    }

    static String healthStatusText(boolean configured, Long pid, ProcessSupervisor.Health result) {
        if (!configured) {
            return "상태 검사 미설정";
        }
        if (pid == null) {
            return "상태 검사 대기";
        }
        return result == null || result.pid() != pid ? "첫 응답 검사 중" : result.message();
    }

    private static String elapsed(Instant started) {
        Duration elapsed = Duration.between(started, Instant.now());
        return "%02d:%02d:%02d".formatted(elapsed.toHours(), elapsed.toMinutesPart(), elapsed.toSecondsPart());
    }

    private void openLogs() throws IOException {
        Path folder = settings.home().resolve("logs");
        Files.createDirectories(folder);
        Desktop.getDesktop().open(folder.toFile());
    }

    private void restart() throws IOException, InterruptedException {
        supervisor.stop();
        lastProbe = null;
        startApplication();
    }

    static Path privateJava(Path appDir, Path executable) throws IOException {
        Path app = appDir.toRealPath();
        Path image = app.getParent();
        if (image == null) {
            return null;
        }
        Path resolved = executable.toRealPath();
        Path local = app.resolve("jre/bin/java.exe");
        Path bundled = image.resolve("runtime/bin/java.exe");
        return resolved.equals(local) || resolved.equals(bundled) ? resolved : null;
    }

    private void startApplication() throws IOException {
        if (supervisor.status().pid() != null) {
            return;
        }
        if (privateJava != null) {
            ProcessSupervisor.verifyPrivateJavaIdle(privateJava);
        }
        supervisor.start();
    }

    private void runCommand(IoCommand operation) {
        if (closing) {
            return;
        }
        commands.execute(() -> {
            try {
                operation.run();
            } catch (IOException | InterruptedException | RuntimeException ex) {
                SwingUtilities.invokeLater(() -> showFailure(ex));
            }
        });
    }

    private void showFailure(Exception ex) {
        JOptionPane.showMessageDialog(window, ex.getMessage(), settings.name(), JOptionPane.ERROR_MESSAGE);
        if (!settings.tray()) {
            quit();
        }
    }

    private void quit() {
        if (closing) {
            return;
        }
        closing = true;
        commands.execute(() -> {
            try {
                supervisor.stop();
            } catch (IOException | InterruptedException ex) {
                SwingUtilities.invokeLater(() -> {
                    closing = false;
                    JOptionPane.showMessageDialog(window, ex.getMessage(), settings.name(), JOptionPane.ERROR_MESSAGE);
                });
                return;
            }
            probes.shutdownNow();
            SwingUtilities.invokeLater(this::dispose);
        });
    }

    private void dispose() {
        refresh.stop();
        if (trayIcon != null) {
            SystemTray.getSystemTray().remove(trayIcon);
        }
        if (window != null) {
            window.dispose();
        }
        try {
            instanceLock.close();
        } catch (IOException ex) {
            System.err.println(ex.getMessage());
        }
        commands.shutdown();
        System.exit(0);
    }

    @FunctionalInterface
    private interface IoCommand {
        void run() throws IOException, InterruptedException;
    }

    record Settings(String name, Path home, Path jar, Path java, boolean tray, boolean logs,
                    boolean restart, boolean folder, URI health) {
        static Settings load(Path appDir) throws IOException {
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(appDir.resolve("manager.properties"), StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            String id = properties.getProperty("app.id", "");
            if (!id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,79}") || id.endsWith(".")
                    || id.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?")) {
                throw new IOException("프로그램 ID가 올바르지 않습니다.");
            }
            Path base = appDir.toRealPath();
            Path jar = base.resolve(properties.getProperty("app.jar", "payload/app.jar")).normalize();
            if (!jar.startsWith(base) || !Files.isRegularFile(jar) || !jar.toRealPath().startsWith(base)) {
                throw new IOException("설치 폴더에서 실행 JAR를 찾지 못했습니다.");
            }
            String localAppData = System.getenv("LOCALAPPDATA");
            Path localDir = localAppData == null || localAppData.isBlank()
                    ? Path.of(System.getProperty("user.home"), ".setupforge") : Path.of(localAppData, "SetupForge");
            Path java = javaExecutable(base, properties.getProperty("app.java", "21"));
            return new Settings(properties.getProperty("app.name", id), localDir.resolve(id), jar, java,
                    enabled(properties, "tray.enabled"), enabled(properties, "tray.logs"),
                    enabled(properties, "tray.restart"), enabled(properties, "tray.folder"),
                    InstallationSettings.healthUri(properties.getProperty("health.url", "")));
        }

        static Path javaExecutable(Path base, String version) throws IOException {
            Path home = switch (version) {
                case "8", "17" -> base.resolve("jre");
                case "21" -> Path.of(System.getProperty("java.home"));
                default -> throw new IOException("지원하지 않는 Java 런타임 버전입니다.");
            };
            Path java = home.resolve("bin").resolve("java.exe");
            if (!Files.isRegularFile(java)) {
                throw new IOException("번들 Java " + version + " 실행 파일을 찾지 못했습니다.");
            }
            return java;
        }

        private static boolean enabled(Properties properties, String key) {
            return Boolean.parseBoolean(properties.getProperty(key, "true"));
        }
    }

    record InstanceLock(FileChannel channel, FileLock lock) implements AutoCloseable {
        static InstanceLock tryAcquire(Path home) throws IOException {
            Files.createDirectories(home);
            FileChannel channel = FileChannel.open(home.resolve("manager.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            try {
                FileLock lock = channel.tryLock();
                if (lock != null) {
                    return new InstanceLock(channel, lock);
                }
            } catch (OverlappingFileLockException ex) {
                // Another manager in this JVM already owns this file.
            } catch (IOException | RuntimeException ex) {
                channel.close();
                throw ex;
            }
            channel.close();
            return null;
        }

        @Override
        public void close() throws IOException {
            try {
                lock.release();
            } finally {
                channel.close();
            }
        }
    }
}

