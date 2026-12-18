package setupforge.builder;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionListener;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;

public final class BuilderPanel extends JPanel {
    private static final Color INK = new Color(22, 38, 58);
    private static final Color MUTED = new Color(74, 93, 110);
    private static final Color PAPER = new Color(245, 248, 250);
    private static final Color BORDER = new Color(209, 220, 228);
    private static final Color BLUE = new Color(22, 96, 151);
    private final BuildService service;
    private final JTextField jar = new JTextField();
    private final JTextField name = new JTextField();
    private final JTextField id = new JTextField();
    private final JTextField version = new JTextField("1.0.0");
    private final JTextField health = new JTextField();
    private final JTextField output = new JTextField(Path.of(System.getProperty("user.home"),
            "SetupForge-output").toString());
    private final JTextField nsis = new JTextField();
    private final JCheckBox tray = check("설치한 프로그램을 트레이에서 관리", true);
    private final JCheckBox logs = check("실시간 로그 메뉴", true);
    private final JCheckBox restart = check("재시작 메뉴", true);
    private final JCheckBox folder = check("로그 폴더 열기 메뉴", true);
    private final JTextArea activity = new JTextArea();
    private final JLabel status = new JLabel("실행할 JAR를 선택하세요.");
    private final JTabbedPane tabs = new JTabbedPane();
    private final JButton build = new JButton("설치 파일 만들기");
    private final JButton reveal = new JButton("출력 폴더 열기");
    private final Map<BuildProject.Feature, OptionEditor> editors = new EnumMap<>(BuildProject.Feature.class);
    private boolean building;

    public BuilderPanel(Path source) {
        super(new BorderLayout());
        this.service = new BuildService(source);
        setBackground(PAPER);
        add(header(), BorderLayout.NORTH);
        tabs.addTab("프로그램", appTab());
        tabs.addTab("설치 옵션", optionsTab());
        tabs.addTab("트레이 관리", trayTab());
        tabs.addTab("빌드 로그", logTab());
        JPanel center = new JPanel(new BorderLayout());
        center.setBackground(PAPER);
        center.setBorder(new EmptyBorder(18, 20, 18, 20));
        center.add(tabs);
        add(center, BorderLayout.CENTER);
        add(footer(), BorderLayout.SOUTH);
        tray.addActionListener(event -> updateTrayControls());
    }

    public boolean isBuilding() {
        return building;
    }

    private JPanel header() {
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(INK);
        header.setBorder(new EmptyBorder(20, 24, 20, 24));
        JPanel heading = new JPanel();
        heading.setOpaque(false);
        heading.setLayout(new BoxLayout(heading, BoxLayout.Y_AXIS));
        JLabel title = new JLabel("SetupForge");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 27f));
        title.setForeground(Color.WHITE);
        JLabel subtitle = new JLabel("Java 실행 JAR로 Windows 설치 파일을 제작합니다.");
        subtitle.setForeground(new Color(201, 219, 232));
        heading.add(title);
        heading.add(Box.createVerticalStrut(4));
        heading.add(subtitle);
        header.add(heading, BorderLayout.CENTER);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 10));
        actions.setOpaque(false);
        actions.add(button("프로젝트 열기", this::load));
        actions.add(button("프로젝트 저장", this::save));
        header.add(actions, BorderLayout.EAST);
        return header;
    }

    private JPanel appTab() {
        JPanel panel = form();
        row(panel, 0, "실행 JAR", chooser(jar, "jar 파일", "jar", false, this::analyze), "실행 가능한 JAR만 지원합니다.");
        row(panel, 1, "프로그램 이름", name, "설치 화면과 트레이에 표시할 이름");
        row(panel, 2, "앱 ID", id, "예: shelter-screen. 설치 폴더와 프로그램 식별에 사용합니다.");
        row(panel, 3, "버전", version, null);
        row(panel, 4, "출력 폴더", chooser(output, "", "", true, null), null);
        row(panel, 5, "makensis.exe", chooser(nsis, "NSIS 실행 파일", "exe", false, null),
                "비워 두면 프로젝트 도구 폴더, 환경 변수 및 설치 위치에서 찾습니다.");
        fill(panel, 6);
        return panel;
    }

    private JScrollPane optionsTab() {
        JPanel panel = new JPanel();
        panel.setBackground(PAPER);
        panel.setBorder(new EmptyBorder(16, 20, 16, 20));
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        for (BuildProject.Feature feature : BuildProject.Feature.values()) {
            OptionEditor editor = new OptionEditor(feature);
            editors.put(feature, editor);
            panel.add(editor.panel);
            panel.add(Box.createVerticalStrut(10));
        }
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        actions.setOpaque(false);
        actions.setAlignmentX(LEFT_ALIGNMENT);
        actions.add(button("설치 옵션 미리보기", this::preview));
        panel.add(actions);
        return new JScrollPane(panel);
    }

    private JPanel trayTab() {
        JPanel panel = form();
        row(panel, 0, "운영 모드", tray, "트레이에서 프로그램 실행 상태와 로그를 확인합니다.");
        JPanel menu = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        menu.setOpaque(false);
        menu.add(logs);
        menu.add(restart);
        menu.add(folder);
        row(panel, 1, "표시할 메뉴", menu, null);
        row(panel, 2, "HTTP 상태 검사", health,
                "예: http://localhost:8080/actuator/health. 비우면 프로세스 상태만 표시합니다.");
        fill(panel, 3);
        return panel;
    }

    private JPanel logTab() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(PAPER);
        panel.setBorder(new EmptyBorder(16, 16, 16, 16));
        activity.setEditable(false);
        activity.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        activity.setLineWrap(true);
        activity.setWrapStyleWord(true);
        activity.setMargin(new Insets(12, 12, 12, 12));
        panel.add(new JScrollPane(activity), BorderLayout.CENTER);
        return panel;
    }

    private JPanel footer() {
        JPanel panel = new JPanel(new BorderLayout(10, 0));
        panel.setBackground(Color.WHITE);
        panel.setBorder(new EmptyBorder(10, 24, 12, 24));
        status.setForeground(MUTED);
        panel.add(status, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        reveal.setEnabled(false);
        buttons.add(reveal);
        build.setForeground(Color.WHITE);
        build.setBackground(BLUE);
        build.setOpaque(true);
        build.setContentAreaFilled(false);
        build.setBorder(new EmptyBorder(8, 14, 8, 14));
        build.addActionListener(event -> buildInstaller());
        buttons.add(build);
        panel.add(buttons, BorderLayout.EAST);
        return panel;
    }

    private void updateTrayControls() {
        for (JComponent component : List.of(logs, restart, folder, health)) {
            component.setEnabled(tray.isSelected());
        }
    }

    private void analyze() {
        String selectedPath = jar.getText().strip();
        Path selected;
        try {
            selected = Path.of(selectedPath);
        } catch (IllegalArgumentException exception) {
            error(exception);
            return;
        }
        String base = selected.getFileName().toString().replaceFirst("(?i)\\.jar$", "");
        if (name.getText().isBlank()) {
            name.setText(base);
        }
        status.setText("실행 JAR를 확인하고 있습니다.");
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws IOException {
                JavaJarPackager.JarInfo info = JavaJarPackager.analyze(selected);
                int runtime = JavaRuntimeCatalog.detect(selected);
                return (info.springBoot() ? "Spring Boot 실행 JAR" : "실행 JAR") + " · Java " + runtime;
            }

            @Override
            protected void done() {
                if (building || !jar.getText().strip().equals(selectedPath)) {
                    return;
                }
                try {
                    status.setText(get());
                } catch (ExecutionException exception) {
                    status.setText("JAR 확인 실패");
                    error(exception.getCause());
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    private void buildInstaller() {
        if (building) {
            return;
        }
        BuildProject project;
        Path directory;
        try {
            project = snapshot();
            project.validate();
            if (output.getText().isBlank()) {
                throw new IllegalArgumentException("출력 폴더를 지정하세요.");
            }
            directory = Path.of(output.getText().strip());
        } catch (IllegalArgumentException exception) {
            error(exception);
            return;
        }
        String tool = nsis.getText().strip();
        building = true;
        build.setEnabled(false);
        reveal.setEnabled(false);
        activity.setText("");
        tabs.setSelectedIndex(3);
        status.setText("설치 파일을 만들고 있습니다.");
        new SwingWorker<Path, String>() {
            @Override
            protected Path doInBackground() throws IOException, InterruptedException {
                return service.build(project, directory, tool, this::publish);
            }

            @Override
            protected void process(List<String> lines) {
                for (String line : lines) {
                    activity.append(line + System.lineSeparator());
                }
                activity.setCaretPosition(activity.getDocument().getLength());
            }

            @Override
            protected void done() {
                building = false;
                build.setEnabled(true);
                try {
                    Path installer = get();
                    status.setText("생성 완료  " + installer.getFileName());
                    for (ActionListener listener : reveal.getActionListeners()) {
                        reveal.removeActionListener(listener);
                    }
                    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                        reveal.addActionListener(event -> openFolder(installer.getParent()));
                        reveal.setEnabled(true);
                    }
                } catch (ExecutionException exception) {
                    status.setText("빌드 실패");
                    error(exception.getCause());
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    status.setText("빌드 결과를 받지 못했습니다.");
                }
            }
        }.execute();
    }

    private void openFolder(Path path) {
        try {
            Desktop.getDesktop().open(path.toFile());
        } catch (IOException exception) {
            error(exception);
        }
    }

    private BuildProject snapshot() {
        Map<BuildProject.Feature, BuildProject.Choice> choices = new EnumMap<>(BuildProject.Feature.class);
        editors.forEach((key, editor) -> choices.put(key, editor.value()));
        return new BuildProject(jar.getText().isBlank() ? null : Path.of(jar.getText().strip()),
                name.getText().strip(), id.getText().strip(), version.getText().strip(), health.getText().strip(),
                tray.isSelected(), logs.isSelected(), restart.isSelected(), folder.isSelected(), choices);
    }

    private void load() {
        JFileChooser chooser = projectChooser();
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            try {
                BuildProject project = BuildProject.load(chooser.getSelectedFile().toPath());
                jar.setText(project.jar() == null ? "" : project.jar().toString());
                name.setText(project.name());
                id.setText(project.id());
                version.setText(project.version());
                health.setText(project.healthUrl());
                tray.setSelected(project.tray());
                logs.setSelected(project.logs());
                restart.setSelected(project.restart());
                folder.setSelected(project.folder());
                updateTrayControls();
                editors.forEach((key, editor) -> editor.set(project.features().get(key)));
                status.setText("프로젝트를 열었습니다.");
            } catch (IOException | IllegalArgumentException exception) {
                error(exception);
            }
        }
    }

    private void save() {
        JFileChooser chooser = projectChooser();
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            Path destination = chooser.getSelectedFile().toPath();
            if (!destination.toString().endsWith(".properties")) {
                destination = destination.resolveSibling(destination.getFileName() + ".properties");
            }
            if (Files.exists(destination)
                    && JOptionPane.showConfirmDialog(this, "이미 있는 프로젝트 파일을 덮어쓸까요?",
                    "프로젝트 저장", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
                return;
            }
            try {
                snapshot().save(destination);
                status.setText("프로젝트를 저장했습니다.");
            } catch (IOException | IllegalArgumentException exception) {
                error(exception);
            }
        }
    }

    private static JFileChooser projectChooser() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("SetupForge 프로젝트", "properties"));
        return chooser;
    }

    private void preview() {
        JPanel items = new JPanel();
        items.setLayout(new BoxLayout(items, BoxLayout.Y_AXIS));
        JCheckBox required = check("프로그램 파일 (필수)", true);
        required.setEnabled(false);
        items.add(required);
        for (OptionEditor editor : editors.values()) {
            BuildProject.Choice choice = editor.value();
            if (choice.included()) {
                items.add(check(choice.title(), choice.selected()));
                JLabel detail = new JLabel(choice.description());
                detail.setForeground(MUTED);
                items.add(detail);
                items.add(Box.createVerticalStrut(8));
            }
        }
        JScrollPane scroll = new JScrollPane(items);
        scroll.setPreferredSize(new Dimension(470, 220));
        JOptionPane.showMessageDialog(this, scroll, "설치 옵션 미리보기", JOptionPane.PLAIN_MESSAGE);
    }

    private JPanel chooser(JTextField field, String filterName, String extension,
                           boolean directories, Runnable onSelect) {
        JPanel panel = new JPanel(new BorderLayout(8, 0));
        panel.setOpaque(false);
        panel.add(field, BorderLayout.CENTER);
        panel.add(button("찾아보기", () -> {
            JFileChooser chooser = new JFileChooser();
            if (directories) {
                chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            } else {
                chooser.setFileFilter(new FileNameExtensionFilter(filterName, extension));
            }
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                field.setText(chooser.getSelectedFile().getAbsolutePath());
                if (onSelect != null) {
                    onSelect.run();
                }
            }
        }), BorderLayout.EAST);
        return panel;
    }

    private void error(Throwable error) {
        String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        JOptionPane.showMessageDialog(this, message, "SetupForge", JOptionPane.ERROR_MESSAGE);
    }

    private static JButton button(String label, Runnable action) {
        JButton button = new JButton(label);
        button.addActionListener(event -> action.run());
        return button;
    }

    private static JCheckBox check(String label, boolean selected) {
        JCheckBox box = new JCheckBox(label, selected);
        box.setOpaque(false);
        return box;
    }

    private static JPanel form() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(new EmptyBorder(18, 22, 18, 22));
        panel.setBackground(PAPER);
        return panel;
    }

    private static void row(JPanel panel, int position, String label, JComponent field, String help) {
        GridBagConstraints left = new GridBagConstraints();
        left.gridx = 0;
        left.gridy = position;
        left.anchor = GridBagConstraints.NORTHWEST;
        left.insets = new Insets(6, 0, 5, 16);
        JLabel caption = new JLabel(label);
        caption.setForeground(INK);
        if (field instanceof JTextField) {
            caption.setLabelFor(field);
        }
        panel.add(caption, left);

        JPanel right = new JPanel(new BorderLayout(0, 5));
        right.setOpaque(false);
        right.add(field, BorderLayout.NORTH);
        if (help != null) {
            JLabel hint = new JLabel(help);
            hint.setForeground(MUTED);
            right.add(hint, BorderLayout.SOUTH);
        }
        GridBagConstraints control = new GridBagConstraints();
        control.gridx = 1;
        control.gridy = position;
        control.weightx = 1;
        control.fill = GridBagConstraints.HORIZONTAL;
        control.insets = new Insets(2, 0, 8, 0);
        panel.add(right, control);
    }

    private static void fill(JPanel panel, int position) {
        GridBagConstraints spacer = new GridBagConstraints();
        spacer.gridy = position;
        spacer.weighty = 1;
        panel.add(Box.createVerticalGlue(), spacer);
    }

    private static final class OptionEditor {
        private final JPanel panel = new JPanel(new GridBagLayout());
        private final JCheckBox included = check("설치 화면에 표시", true);
        private final JCheckBox selected = check("기본 선택", false);
        private final JTextField title = new JTextField();
        private final JTextField description = new JTextField();

        private OptionEditor(BuildProject.Feature feature) {
            panel.setBackground(Color.WHITE);
            panel.setAlignmentX(LEFT_ALIGNMENT);
            panel.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BORDER),
                    new EmptyBorder(8, 12, 5, 12)));
            JPanel flags = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
            flags.setOpaque(false);
            flags.add(included);
            flags.add(selected);
            row(panel, 0, feature.title, flags, null);
            row(panel, 1, "표시 문구", title, null);
            row(panel, 2, "설명", description, null);
            panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, panel.getPreferredSize().height));
            included.addActionListener(event -> updateControls());
            set(BuildProject.defaultChoice(feature));
        }

        private void updateControls() {
            selected.setEnabled(included.isSelected());
            title.setEnabled(included.isSelected());
            description.setEnabled(included.isSelected());
        }

        private BuildProject.Choice value() {
            return new BuildProject.Choice(included.isSelected(), selected.isSelected(),
                    title.getText().strip(), description.getText().strip());
        }

        private void set(BuildProject.Choice value) {
            included.setSelected(value.included());
            selected.setSelected(value.selected());
            title.setText(value.title());
            description.setText(value.description());
            updateControls();
        }
    }
}