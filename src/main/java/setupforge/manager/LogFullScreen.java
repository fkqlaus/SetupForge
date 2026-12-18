package setupforge.manager;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

final class LogFullScreen extends JDialog {
    private static final Color BACKGROUND = new Color(19, 33, 51);
    private static final Color FOREGROUND = new Color(217, 233, 247);
    private final JTextArea log = logArea();

    LogFullScreen(JFrame owner, String name, String text, Runnable close) {
        super(owner, "전체 화면 로그");
        setUndecorated(true);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                close.run();
            }
        });
        setBounds(owner.getGraphicsConfiguration().getBounds());
        JPanel layout = new JPanel(new BorderLayout(0, 10));
        layout.setBackground(BACKGROUND);
        layout.setBorder(new EmptyBorder(14, 18, 18, 18));

        JPanel top = new JPanel(new BorderLayout(12, 0));
        top.setOpaque(false);
        JLabel title = new JLabel("실시간 로그 · " + name + "   |   최근 최대 250줄");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 16f));
        title.setForeground(FOREGROUND);
        JButton exit = new JButton("전체 화면 닫기  Esc");
        exit.addActionListener(event -> close.run());
        top.add(title, BorderLayout.CENTER);
        top.add(exit, BorderLayout.EAST);
        layout.add(top, BorderLayout.NORTH);

        log.setFont(log.getFont().deriveFont(14f));
        log.setLineWrap(true);
        log.getAccessibleContext().setAccessibleName(name + " 실시간 로그");
        layout.add(new JScrollPane(log), BorderLayout.CENTER);
        setContentPane(layout);
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("ESCAPE"), "close");
        getRootPane().getActionMap().put("close", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                close.run();
            }
        });
        render(text);
    }

    void render(String text) {
        updateLog(log, text);
    }

    static JTextArea logArea() {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setBackground(BACKGROUND);
        area.setForeground(FOREGROUND);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        area.setMargin(new Insets(9, 9, 9, 9));
        return area;
    }

    static void updateLog(JTextArea area, String text) {
        String previousText = area.getText();
        if (text.equals(previousText)) {
            return;
        }
        JScrollPane pane = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, area);
        JScrollBar bar = pane == null ? null : pane.getVerticalScrollBar();
        int previousOffset = bar == null ? 0 : bar.getValue();
        int selectionStart = area.getSelectionStart();
        int selectionEnd = area.getSelectionEnd();
        boolean hasSelection = selectionStart != selectionEnd;
        boolean atEnd = !hasSelection && (bar == null || previousOffset + bar.getVisibleAmount() >= bar.getMaximum() - 12);
        area.setText(text);
        if (atEnd) {
            area.setCaretPosition(area.getDocument().getLength());
        } else {
            if (hasSelection && text.startsWith(previousText)) {
                area.select(selectionStart, selectionEnd);
            }
            if (bar != null) {
                SwingUtilities.invokeLater(() -> bar.setValue(previousOffset));
            }
        }
    }
}