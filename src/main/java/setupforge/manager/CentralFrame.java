package setupforge.manager;

import java.awt.AWTException;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.Toolkit;
import java.awt.TrayIcon;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;

import setupforge.builder.BuilderPanel;
import setupforge.monitoring.ProcessMetrics;

final class CentralFrame extends JFrame {
    private static final Color INK = new Color(25, 40, 58);
    private static final Color MUTED = new Color(83, 104, 123);
    private static final Color PAGE = new Color(244, 247, 251);
    private static final Color BORDER = new Color(217, 225, 234);
    private static final Color NAV = new Color(19, 33, 51);
    private static final Color NAV_ACTIVE = new Color(36, 69, 104);
    private static final Color BLUE = new Color(26, 99, 172);
    private static final Color SELECTED_ROW = new Color(224, 239, 253);
    private static final Color GREEN = new Color(24, 111, 76);
    private static final Color RED = new Color(167, 48, 58);
    private static final Color AMBER = new Color(138, 79, 25);
    private static final Pattern PORT_NUMBER = Pattern.compile("(?:TCP|UDP)\\s+(\\d+)");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final CentralManager manager;
    private final ProcessMetrics metrics = new ProcessMetrics();
    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "setupforge-central-ui");
        thread.setDaemon(true);
        return thread;
    });
    private final CardLayout layout = new CardLayout();
    private final JPanel content = new JPanel(layout);
    private final BuilderPanel builder;
    private final JLabel total = countLabel();
    private final JLabel running = countLabel();
    private final JLabel external = countLabel();
    private final JLabel sync = new JLabel("설치 목록 확인 중");
    private final JLabel detailTitle = label("프로그램을 선택하세요", 17, INK);
    private final JLabel facts = new JLabel(" ");
    private final JTextField ports = new JTextField();
    private final JButton copyPorts = new JButton("복사");
    private final JButton fullScreen = new JButton("전체 화면");
    private final JButton uninstall = new JButton("제거…");
    private final JLabel factTiming = new JLabel(" ");
    private final JTextArea guidance = new JTextArea();
    private final JTextArea log = LogFullScreen.logArea();
    private final JTextField filter = new JTextField(13);
    private final AppTableModel model = new AppTableModel();
    private final JTable table = new JTable(model) {
        @Override
        public String getToolTipText(MouseEvent event) {
            int row = rowAtPoint(event.getPoint());
            int column = columnAtPoint(event.getPoint());
            return row >= 0 && column == 6 ? portDetails(model.appAt(row), currentMetrics) : super.getToolTipText(event);
        }

        @Override
        protected JTableHeader createDefaultTableHeader() {
            return new JTableHeader(getColumnModel()) {
                @Override
                public String getToolTipText(MouseEvent event) {
                    return switch (columnAtPoint(event.getPoint())) {
                        case 4 -> "전체 CPU 용량 중 이 프로세스의 사용률";
                        case 5 -> "현재 워킹 세트 메모리";
                        case 6 -> "사용 중인 TCP 수신 및 UDP 로컬 포트";
                        default -> super.getToolTipText(event);
                    };
                }
            };
        }
    };
    private final JButton startAll = new JButton("전체 시작");
    private final JButton stopAll = new JButton("전체 중지");
    private final JButton start = new JButton("시작");
    private final JButton stop = new JButton("중지");
    private final JButton restart = new JButton("재시작");
    private final JButton openFolder = new JButton("로그 폴더");
    private final JButton manageTab = new JButton("프로그램 관리");
    private final JButton builderTab = new JButton("설치 파일 제작");
    private List<CentralManager.App> current = List.of();
    private Map<Long, ProcessMetrics.Sample> currentMetrics = Map.of();
    private volatile String selectedId;
    private volatile String fullScreenId;
    private LogFullScreen fullScreenWindow;
    private String requestedId;
    private boolean updating;
    private boolean busy;
    private boolean closing;
    private TrayIcon icon;

    CentralFrame(CentralManager manager, Path source, String requestedId) {
        super("SetupForge");
        this.manager = manager;
        this.requestedId = requestedId;
        this.builder = new BuilderPanel(source);
        setMinimumSize(new Dimension(1080, 690));
        setSize(1270, 800);
        setLocationRelativeTo(null);
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) {
                if (icon != null) {
                    closeFullScreen();
                    setVisible(false);
                } else {
                    exit();
                }
            }
        });
        add(sidebar(), BorderLayout.WEST);
        content.add(managerPanel(), "manage");
        content.add(builder, "builder");
        add(content, BorderLayout.CENTER);
        selectTab(true);
        configureEvents();
        updateDetail(null);
        installTray();
        io.scheduleWithFixedDelay(this::poll, 0, 1, TimeUnit.SECONDS);
    }

    void showManager() {
        showManager(null);
    }

    void showManager(String id) {
        if (id != null && !closing) {
            requestedId = id;
            if (!filter.getText().isEmpty()) {
                filter.setText("");
            }
            updateTable();
            io.execute(this::poll);
        }
        selectTab(true);
        setExtendedState(getExtendedState() & ~ICONIFIED);
        setVisible(true);
        toFront();
        requestFocus();
    }

    private JPanel sidebar() {
        JPanel side = new JPanel();
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setPreferredSize(new Dimension(194, 0));
        side.setBackground(NAV);
        side.setBorder(new EmptyBorder(28, 14, 16, 14));
        JLabel brand = label("SetupForge", 23, Color.WHITE);
        brand.setBorder(new EmptyBorder(0, 8, 31, 0));
        side.add(brand);
        configureNav(manageTab, () -> selectTab(true));
        configureNav(builderTab, () -> selectTab(false));
        side.add(manageTab);
        side.add(Box.createVerticalStrut(7));
        side.add(builderTab);
        side.add(Box.createVerticalGlue());
        JButton exit = new JButton("SetupForge 종료");
        configureNav(exit, this::exit);
        side.add(exit);
        return side;
    }

    private void selectTab(boolean manage) {
        layout.show(content, manage ? "manage" : "builder");
        manageTab.setBackground(manage ? NAV_ACTIVE : NAV);
        builderTab.setBackground(manage ? NAV : NAV_ACTIVE);
    }

    private static void configureNav(JButton button, Runnable action) {
        button.setHorizontalAlignment(JButton.LEFT);
        button.setBorder(new EmptyBorder(11, 10, 11, 10));
        button.setMaximumSize(new Dimension(Integer.MAX_VALUE, 43));
        button.setAlignmentX(LEFT_ALIGNMENT);
        button.setForeground(Color.WHITE);
        button.setBackground(NAV);
        button.setFocusPainted(false);
        button.setContentAreaFilled(false);
        button.setOpaque(true);
        button.addActionListener(event -> action.run());
    }

    private JPanel managerPanel() {
        JPanel main = new JPanel(new BorderLayout(0, 16));
        main.setBackground(PAGE);
        main.setBorder(new EmptyBorder(24, 23, 18, 23));
        JPanel heading = new JPanel(new BorderLayout());
        heading.setOpaque(false);
        heading.add(label("프로그램 관리", 25, INK), BorderLayout.NORTH);
        JLabel hint = new JLabel("이 Windows 계정에 설치된 프로그램의 상태와 로그를 확인합니다.");
        hint.setBorder(new EmptyBorder(8, 0, 0, 0));
        hint.setForeground(MUTED);
        heading.add(hint, BorderLayout.SOUTH);
        JPanel overview = new JPanel(new GridLayout(1, 3, 10, 0));
        overview.setOpaque(false);
        overview.add(card("설치됨", total));
        overview.add(card("실행 중", running));
        overview.add(card("외부 관리", external));
        JPanel top = new JPanel(new BorderLayout(0, 16));
        top.setOpaque(false);
        top.add(heading, BorderLayout.NORTH);
        top.add(overview, BorderLayout.CENTER);
        main.add(top, BorderLayout.NORTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, listPanel(), detailPanel());
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setResizeWeight(0.56);
        split.setDividerSize(8);
        split.setOpaque(false);
        main.add(split, BorderLayout.CENTER);
        sync.setForeground(MUTED);
        main.add(sync, BorderLayout.SOUTH);
        return main;
    }

    private JPanel listPanel() {
        JPanel list = surface();
        JPanel tools = new JPanel(new BorderLayout(8, 0));
        tools.setOpaque(false);
        tools.add(label("설치 프로그램", 15, INK), BorderLayout.WEST);
        filter.setToolTipText("프로그램 이름 또는 앱 ID");
        filter.getAccessibleContext().setAccessibleName("프로그램 이름 또는 ID 검색");
        JLabel search = new JLabel("검색");
        search.setForeground(MUTED);
        search.setLabelFor(filter);
        JPanel searchPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        searchPanel.setOpaque(false);
        searchPanel.add(search);
        searchPanel.add(filter);
        tools.add(searchPanel, BorderLayout.EAST);
        JPanel bulk = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        bulk.setOpaque(false);
        bulk.add(startAll);
        bulk.add(stopAll);
        JPanel listHeader = new JPanel(new BorderLayout(0, 7));
        listHeader.setOpaque(false);
        listHeader.add(tools, BorderLayout.NORTH);
        listHeader.add(bulk, BorderLayout.SOUTH);
        list.add(listHeader, BorderLayout.NORTH);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setDefaultRenderer(Object.class, new RowRenderer());
        table.setSelectionBackground(SELECTED_ROW);
        table.setSelectionForeground(INK);
        table.setRowHeight(37);
        table.setFillsViewportHeight(true);
        table.setIntercellSpacing(new Dimension(8, 0));
        table.setGridColor(BORDER);
        table.setShowVerticalLines(false);
        table.getTableHeader().setReorderingAllowed(false);
        int[] widths = {125, 87, 51, 55, 58, 66, 89};
        for (int index = 0; index < widths.length; index++) {
            table.getColumnModel().getColumn(index).setPreferredWidth(widths[index]);
        }
        table.getColumnModel().getColumn(1).setCellRenderer(new StateRenderer());
        table.getColumnModel().getColumn(6).setMinWidth(79);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(BORDER));
        list.add(scroll, BorderLayout.CENTER);
        return list;
    }

    private JPanel detailPanel() {
        JPanel detail = surface();
        detail.setMinimumSize(new Dimension(285, 0));
        JPanel top = new JPanel();
        top.setOpaque(false);
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        detailTitle.setAlignmentX(LEFT_ALIGNMENT);
        facts.setForeground(MUTED);
        facts.setAlignmentX(LEFT_ALIGNMENT);
        factTiming.setForeground(MUTED);
        factTiming.setAlignmentX(LEFT_ALIGNMENT);
        top.add(detailTitle);
        top.add(Box.createVerticalStrut(7));
        top.add(facts);
        top.add(Box.createVerticalStrut(4));
        top.add(factTiming);
        JPanel portPanel = new JPanel(new BorderLayout(7, 0));
        portPanel.setOpaque(false);
        portPanel.setAlignmentX(LEFT_ALIGNMENT);
        JLabel portLabel = new JLabel("포트");
        portLabel.setLabelFor(ports);
        ports.setEditable(false);
        ports.setColumns(11);
        portPanel.add(portLabel, BorderLayout.WEST);
        portPanel.add(ports, BorderLayout.CENTER);
        portPanel.add(copyPorts, BorderLayout.EAST);
        top.add(Box.createVerticalStrut(6));
        top.add(portPanel);
        guidance.setEditable(false);
        guidance.setLineWrap(true);
        guidance.setWrapStyleWord(true);
        guidance.setOpaque(false);
        guidance.setForeground(AMBER);
        guidance.setFont(facts.getFont());
        guidance.setAlignmentX(LEFT_ALIGNMENT);
        top.add(Box.createVerticalStrut(8));
        top.add(guidance);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        actions.setOpaque(false);
        actions.setAlignmentX(LEFT_ALIGNMENT);
        for (JButton button : List.of(start, stop, restart)) {
            actions.add(button);
        }
        top.add(actions);

        JPanel files = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        files.setOpaque(false);
        files.setAlignmentX(LEFT_ALIGNMENT);
        uninstall.setForeground(RED);
        files.add(openFolder);
        files.add(uninstall);
        top.add(Box.createVerticalStrut(4));
        top.add(files);
        detail.add(top, BorderLayout.NORTH);

        JPanel logPanel = new JPanel(new BorderLayout(0, 6));
        logPanel.setOpaque(false);
        JPanel logHeading = new JPanel(new BorderLayout(10, 0));
        logHeading.setOpaque(false);
        logHeading.add(label("실시간 로그 · 최근 최대 250줄", 13, INK), BorderLayout.CENTER);
        logHeading.add(fullScreen, BorderLayout.EAST);
        logPanel.add(logHeading, BorderLayout.NORTH);
        logPanel.add(new JScrollPane(log), BorderLayout.CENTER);
        detail.add(logPanel, BorderLayout.CENTER);
        return detail;
    }

    private void configureEvents() {
        filter.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { updateTable(); }
            @Override public void removeUpdate(DocumentEvent event) { updateTable(); }
            @Override public void changedUpdate(DocumentEvent event) { updateTable(); }
        });
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && !updating) {
                CentralManager.App app = selected();
                selectedId = app == null ? null : app.id();
                LogFullScreen.updateLog(log, "로그 확인 중…");
                updateDetail(app);
            }
        });
        startAll.addActionListener(event -> confirmBulk(true));
        stopAll.addActionListener(event -> confirmBulk(false));
        start.addActionListener(event -> control("시작", manager::start));
        stop.addActionListener(event -> control("중지", manager::stop));
        restart.addActionListener(event -> control("재시작", manager::restart));
        uninstall.addActionListener(event -> confirmUninstall());
        copyPorts.addActionListener(event -> copyPortDetails());
        fullScreen.addActionListener(event -> showFullScreen());
        openFolder.addActionListener(event -> {
            CentralManager.App app = selected();
            if (app != null && app.folderEnabled() && app.logDir() != null) {
                io.execute(() -> {
                    try {
                        if (!Files.isDirectory(app.logDir())) {
                            throw new IOException("아직 로그 폴더가 생성되지 않았습니다.");
                        }
                        Desktop.getDesktop().open(app.logDir().toFile());
                    } catch (IOException | UnsupportedOperationException exception) {
                        SwingUtilities.invokeLater(() -> sync.setText(exception.getMessage()));
                    }
                });
            }
        });
    }

    private void poll() {
        try {
            manager.refresh();
            List<CentralManager.App> apps = manager.apps();
            Map<Long, ProcessMetrics.Sample> samples = sample(expectedStarts(apps));
            String id = selectedId;
            String pinned = fullScreenId;
            String display = readLog(apps, id);
            String expanded = Objects.equals(pinned, id) ? display : readLog(apps, pinned);
            SwingUtilities.invokeLater(() -> {
                if (closing) {
                    return;
                }
                current = List.copyOf(apps);
                currentMetrics = samples;
                updateTable();
                if (!busy && (sync.getText().equals("설치 목록 확인 중")
                        || sync.getText().startsWith("목록 갱신 실패"))) {
                    sync.setText("설치 목록 자동 갱신 중");
                }
                if (id != null && id.equals(selectedId)) {
                    LogFullScreen.updateLog(log, display);
                }
                if (pinned != null && pinned.equals(fullScreenId) && fullScreenWindow != null) {
                    fullScreenWindow.render(expanded);
                }
            });
        } catch (Exception exception) {
            SwingUtilities.invokeLater(() -> sync.setText("목록 갱신 실패  " + exception.getMessage()));
        }
    }

    private String readLog(List<CentralManager.App> apps, String id) {
        if (id == null) {
            return "";
        }
        CentralManager.App app = apps.stream().filter(item -> item.id().equals(id)).findFirst().orElse(null);
        if (app == null) {
            return "설치된 프로그램을 찾을 수 없습니다.";
        }
        if (!app.logsEnabled()) {
            return "이 프로그램은 로그 보기 메뉴가 비활성화되어 있습니다.";
        }
        try {
            String lines = String.join(System.lineSeparator(), manager.logs(id));
            return lines.isBlank() ? "기록된 로그가 없습니다." : lines;
        } catch (Exception exception) {
            return "로그를 읽지 못했습니다. " + exception.getMessage();
        }
    }

    static Map<Long, Instant> expectedStarts(List<CentralManager.App> apps) {
        Map<Long, Instant> starts = new HashMap<>();
        Set<Long> seen = new HashSet<>();
        Set<Long> ambiguous = new HashSet<>();
        for (CentralManager.App app : apps) {
            Long pid = app.pid();
            if (pid == null) {
                continue;
            }
            if (!seen.add(pid)) {
                ambiguous.add(pid);
            } else if (app.started() != null) {
                starts.put(pid, app.started());
            }
        }
        ambiguous.forEach(starts::remove);
        return starts;
    }

    private Map<Long, ProcessMetrics.Sample> sample(Map<Long, Instant> starts) {
        try {
            return metrics.sample(starts);
        } catch (Exception exception) {
            return Map.of();
        }
    }

    private void updateTable() {
        updating = true;
        try {
            model.replace(current, filter.getText(), currentMetrics);
            int index = model.selectionFor(selectedId, requestedId);
            if (index >= 0) {
                requestedId = null;
                table.setRowSelectionInterval(index, index);
            } else {
                table.clearSelection();
            }
            CentralManager.App app = selected();
            String id = app == null ? null : app.id();
            if (!Objects.equals(selectedId, id)) {
                LogFullScreen.updateLog(log, "로그 확인 중…");
            }
            selectedId = id;
            updateDetail(app);
            total.setText(Integer.toString(current.size()));
            running.setText(Long.toString(current.stream().filter(CentralManager.App::running).count()));
            external.setText(Long.toString(current.stream().filter(CentralManager.App::external).count()));
        } finally {
            updating = false;
        }
    }

    private CentralManager.App selected() {
        int row = table.getSelectedRow();
        return row >= 0 && row < model.getRowCount() ? model.appAt(row) : null;
    }

    private void updateDetail(CentralManager.App app) {
        String placeholder = " ";
        startAll.setEnabled(!busy && !closing && !bulkTargets(current, true).isEmpty());
        stopAll.setEnabled(!busy && !closing && !bulkTargets(current, false).isEmpty());
        boolean canControl = app != null && !app.external() && !busy && !closing;
        start.setEnabled(canControl && !app.running());
        stop.setEnabled(canControl && app.running());
        restart.setEnabled(canControl && app.running() && app.restartEnabled());
        openFolder.setEnabled(app != null && !closing && app.folderEnabled() && app.logDir() != null);
        uninstall.setEnabled(canControl && canUninstall(app));
        uninstall.setToolTipText(app != null && (app.running() || app.external())
                ? "프로그램을 완전히 중지한 뒤 제거할 수 있습니다." : "선택한 프로그램을 Windows에서 제거");
        fullScreen.setEnabled(app != null && app.logsEnabled() && !closing);
        String portText = portDetails(app, currentMetrics);
        if (!ports.getText().equals(portText)) {
            ports.setText(portText);
            ports.setCaretPosition(0);
        }
        ports.setToolTipText(portText);
        copyPorts.setEnabled(!closing && PORT_NUMBER.matcher(portText).find());
        guidance.setVisible(app != null && (app.external() || app.running()));
        if (app == null) {
            detailTitle.setText(requestedId != null ? "요청한 프로그램 확인 중"
                    : current.isEmpty() ? "설치 프로그램이 없습니다" : "검색 결과가 없습니다");
            facts.setText(placeholder);
            factTiming.setText(placeholder);
            LogFullScreen.updateLog(log, requestedId == null ? "프로그램을 선택하면 로그가 표시됩니다." : "로그 확인 중…");
        } else {
            detailTitle.setText(app.name());
            String pid = app.pid() == null ? "–" : app.pid().toString();
            String started = app.started() == null ? "–" : TIME.format(app.started());
            facts.setText(app.state() + "  ·  " + app.health() + "  ·  Java " + app.javaVersion());
            factTiming.setText("PID " + pid + "   ·   시작 " + started);
            if (app.external()) {
                guidance.setText(app.state().startsWith("관리자 없이 실행 중")
                        ? "기존 실행이 확인됐습니다. 실행 중인 프로세스를 확인하고 종료한 뒤 여기에서 시작할 수 있습니다."
                        : "개별 트레이가 관리 중입니다. 기존 앱 트레이에서 프로그램을 완전히 종료하면 여기에서 시작할 수 있습니다.");
            }
            if (!app.external() && app.running()) {
                guidance.setText("제거하려면 프로그램을 먼저 중지하세요.");
            }
            if (!app.logsEnabled()) {
                LogFullScreen.updateLog(log, "이 프로그램은 로그 보기 메뉴가 비활성화되어 있습니다.");
            }
        }
    }

    static boolean canUninstall(CentralManager.App app) {
        return app != null && !app.running() && !app.external();
    }

    private void confirmUninstall() {
        CentralManager.App app = selected();
        if (!canUninstall(app)) {
            return;
        }
        Object[] prompt = {
                app.name() + " (" + app.id() + ") 설치를 제거할까요?",
                "이 프로그램의 파일과 설치 등록을 제거합니다. 사용자 데이터와 로그는 보존됩니다."
        };
        Object[] choices = {"제거", "취소"};
        int answer = JOptionPane.showOptionDialog(this, prompt, "프로그램 제거",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, choices, choices[1]);
        if (answer == 0) {
            control("제거", List.of(app), manager::uninstall);
        }
    }

    static String portDetails(CentralManager.App app, Map<Long, ProcessMetrics.Sample> metrics) {
        if (app == null || !app.external() && !app.running()) {
            return "–";
        }
        ProcessMetrics.Sample sample = app.pid() == null ? null : metrics.get(app.pid());
        String details = sample == null ? null : sample.ports();
        return details == null ? "확인 불가" : details.isBlank() ? "없음" : details;
    }

    static String shortPorts(String details) {
        List<String> numbers = PORT_NUMBER.matcher(details).results().map(match -> match.group(1)).distinct().toList();
        if (numbers.isEmpty()) {
            return details;
        }
        String first = numbers.getFirst();
        return numbers.size() == 1 ? first : first + " +" + (numbers.size() - 1);
    }

    private void copyPortDetails() {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(ports.getText()), null);
            sync.setText("포트 목록을 복사했습니다.");
        } catch (IllegalStateException | SecurityException exception) {
            sync.setText("클립보드를 사용할 수 없습니다. 포트 필드에서 직접 복사하세요.");
        }
    }

    private void showFullScreen() {
        CentralManager.App app = selected();
        if (app == null || !app.logsEnabled() || closing) {
            return;
        }
        closeFullScreen();
        fullScreenId = app.id();
        fullScreenWindow = new LogFullScreen(this, app.name(), log.getText(), this::closeFullScreen);
        fullScreenWindow.setVisible(true);
        io.execute(this::poll);
    }

    private void closeFullScreen() {
        fullScreenId = null;
        if (fullScreenWindow != null) {
            fullScreenWindow.dispose();
            fullScreenWindow = null;
        }
    }

    static List<CentralManager.App> bulkTargets(List<CentralManager.App> apps, boolean launch) {
        return apps.stream().filter(app -> !app.external() && app.running() != launch).toList();
    }

    private void confirmBulk(boolean launch) {
        List<CentralManager.App> targets = bulkTargets(current, launch);
        if (targets.isEmpty()) {
            return;
        }
        String action = launch ? "시작" : "중지";
        JTextArea list = new JTextArea(targets.stream().map(app -> app.name() + "  (" + app.id() + ")")
                .collect(Collectors.joining(System.lineSeparator())), Math.min(targets.size(), 8), 32);
        list.setEditable(false);
        list.setCaretPosition(0);
        Object[] prompt = {"다음 프로그램 " + targets.size() + "개를 " + action + "할까요?", new JScrollPane(list)};
        int answer = JOptionPane.showConfirmDialog(this, prompt, "전체 " + action, JOptionPane.OK_CANCEL_OPTION);
        if (answer == JOptionPane.OK_OPTION) {
            control("전체 " + action, targets, launch ? manager::start : manager::stop);
        }
    }

    private void control(String action, AppOperation operation) {
        CentralManager.App app = selected();
        if (app != null && !app.external()) {
            control(action, List.of(app), operation);
        }
    }

    private void control(String action, List<CentralManager.App> targets, AppOperation operation) {
        if (busy || closing) {
            return;
        }
        busy = true;
        sync.setText(action + " 중…");
        updateDetail(selected());
        io.execute(() -> {
            List<String> errors = new ArrayList<>();
            for (CentralManager.App app : targets) {
                try {
                    operation.run(app.id());
                } catch (Exception exception) {
                    String reason = exception.getMessage() == null ? exception.getClass().getSimpleName()
                            : exception.getMessage();
                    errors.add(app.name() + " · " + reason);
                }
            }
            SwingUtilities.invokeLater(() -> {
                busy = false;
                sync.setText(errors.isEmpty() ? action + " 완료  " + targets.size() + "개"
                        : "작업 실패  " + errors.size() + "개");
                updateDetail(selected());
                if (!errors.isEmpty()) {
                    JTextArea details = new JTextArea(String.join(System.lineSeparator(), errors), Math.min(6, errors.size()), 42);
                    details.setEditable(false);
                    JOptionPane.showMessageDialog(this, new JScrollPane(details), action, JOptionPane.WARNING_MESSAGE);
                }
            });
            poll();
        });
    }

    private void installTray() {
        if (!SystemTray.isSupported()) {
            return;
        }
        PopupMenu menu = new PopupMenu();
        MenuItem open = new MenuItem("프로그램 관리 열기");
        open.addActionListener(event -> SwingUtilities.invokeLater(this::showManager));
        MenuItem quit = new MenuItem("SetupForge 종료");
        quit.addActionListener(event -> SwingUtilities.invokeLater(() -> {
            showManager();
            exit();
        }));
        menu.add(open);
        menu.addSeparator();
        menu.add(quit);
        try {
            icon = new TrayIcon(trayImage(), "SetupForge · 통합 프로그램 관리", menu);
            icon.setImageAutoSize(true);
            icon.addActionListener(open.getActionListeners()[0]);
            SystemTray.getSystemTray().add(icon);
        } catch (AWTException | SecurityException exception) {
            icon = null;
        }
    }

    private void exit() {
        if (closing) {
            return;
        }
        if (builder.isBuilding() || busy) {
            JOptionPane.showMessageDialog(this, "진행 중인 작업이 끝난 뒤 종료하세요.");
            return;
        }
        int answer = JOptionPane.showConfirmDialog(this,
                "SetupForge가 관리 중인 프로그램도 함께 중지합니다. 외부 관리 프로그램은 계속 실행됩니다.",
                "SetupForge 종료", JOptionPane.OK_CANCEL_OPTION);
        if (answer != JOptionPane.OK_OPTION) {
            return;
        }
        closing = true;
        setVisible(true);
        sync.setText("관리 프로그램 종료 중…");
        updateDetail(selected());
        io.execute(() -> {
            try {
                manager.close();
                io.shutdownNow();
                SwingUtilities.invokeLater(() -> {
                    if (icon != null) {
                        SystemTray.getSystemTray().remove(icon);
                    }
                    closeFullScreen();
                    dispose();
                });
            } catch (Exception exception) {
                SwingUtilities.invokeLater(() -> {
                    closing = false;
                    sync.setText("작업 실패  " + exception.getMessage());
                    updateDetail(selected());
                });
            }
        });
    }

    private static BufferedImage trayImage() {
        BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setColor(BLUE);
        graphics.fillRoundRect(1, 1, 30, 30, 8, 8);
        graphics.setColor(Color.WHITE);
        graphics.fillRoundRect(8, 9, 16, 3, 3, 3);
        graphics.fillRoundRect(8, 15, 12, 3, 3, 3);
        graphics.fillRoundRect(8, 21, 8, 3, 3, 3);
        graphics.dispose();
        return image;
    }

    private static JLabel label(String text, float size, Color color) {
        JLabel label = new JLabel(text);
        label.setForeground(color);
        label.setFont(label.getFont().deriveFont(Font.BOLD, size));
        return label;
    }

    private static JLabel countLabel() {
        return label("0", 24, BLUE);
    }

    private static JPanel card(String title, JLabel value) {
        JPanel card = surface();
        card.add(label(title, 12, MUTED), BorderLayout.NORTH);
        card.add(value, BorderLayout.CENTER);
        return card;
    }

    private static JPanel surface() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setBackground(Color.WHITE);
        panel.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BORDER),
                new EmptyBorder(12, 13, 12, 13)));
        return panel;
    }

    @FunctionalInterface
    private interface AppOperation {
        void run(String id) throws Exception;
    }

    static final class AppTableModel extends AbstractTableModel {
        private static final String[] COLUMNS = {"프로그램", "상태", "관리", "PID", "CPU", "메모리", "포트"};
        private List<CentralManager.App> visible = List.of();
        private Map<Long, ProcessMetrics.Sample> samples = Map.of();

        void replace(List<CentralManager.App> apps, String needle, Map<Long, ProcessMetrics.Sample> metrics) {
            String query = needle.strip().toLowerCase(Locale.ROOT);
            List<CentralManager.App> filtered = apps.stream().filter(app -> app.name().toLowerCase(Locale.ROOT).contains(query)
                    || app.id().toLowerCase(Locale.ROOT).contains(query)).toList();
            if (!visible.equals(filtered) || !samples.equals(metrics)) {
                visible = filtered;
                samples = metrics;
                fireTableDataChanged();
            }
        }

        int indexOf(String id) {
            for (int index = 0; index < visible.size(); index++) {
                if (visible.get(index).id().equals(id)) {
                    return index;
                }
            }
            return -1;
        }

        int selectionFor(String currentId, String incomingId) {
            if (incomingId != null) {
                return indexOf(incomingId);
            }
            int index = indexOf(currentId);
            return index < 0 && !visible.isEmpty() ? 0 : index;
        }

        CentralManager.App appAt(int index) {
            return visible.get(index);
        }

        @Override public int getRowCount() { return visible.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }

        @Override public Object getValueAt(int row, int column) {
            CentralManager.App app = visible.get(row);
            ProcessMetrics.Sample sample = app.pid() == null ? null : samples.get(app.pid());
            return switch (column) {
                case 0 -> app.name();
                case 1 -> shortState(app);
                case 2 -> app.external() ? "외부" : "통합";
                case 3 -> app.pid() == null ? "–" : app.pid().toString();
                case 4 -> sample == null || sample.cpuPercent() == null ? "–" : String.format(Locale.ROOT, "%.1f%%", sample.cpuPercent());
                case 5 -> sample == null || sample.memoryBytes() == null ? "–"
                        : String.format(Locale.ROOT, "%.1f MiB", sample.memoryBytes() / 1048576.0);
                case 6 -> shortPorts(portDetails(app, samples));
                default -> throw new IndexOutOfBoundsException(column);
            };
        }
    }

    private static String shortState(CentralManager.App app) {
        if (app.external()) {
            return app.running() ? "실행 중" : "외부 관리";
        }
        if (app.running()) {
            return hasHealthProblem(app.health()) ? "상태 이상" : "실행 중";
        }
        if (app.state().contains("실패") || app.state().contains("오류") || app.state().contains("비정상")) {
            return "실패";
        }
        return "중지됨";
    }

    static boolean hasHealthProblem(String health) {
        return health.startsWith("응답 오류") || health.startsWith("응답 없음") || health.contains("실패");
    }

    private static class RowRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                        boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            setBackground(selected ? SELECTED_ROW : row % 2 == 0 ? Color.WHITE : PAGE);
            setForeground(INK);
            setBorder(new EmptyBorder(0, 7, 0, 3));
            return this;
        }
    }

    private static final class StateRenderer extends RowRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                                 boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            CentralManager.App app = ((AppTableModel) table.getModel()).appAt(row);
            setText("●  " + value);
            boolean failed = app.state().contains("실패") || app.state().contains("오류")
                    || app.state().contains("비정상") || hasHealthProblem(app.health());
            setForeground(app.external() ? AMBER : failed ? RED : app.running() ? GREEN : MUTED);
            return this;
        }
    }
}