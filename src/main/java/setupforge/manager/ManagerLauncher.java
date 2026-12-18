package setupforge.manager;

import java.nio.file.Path;
import java.util.Enumeration;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;
import javax.swing.plaf.FontUIResource;

public final class ManagerLauncher {
    private ManagerLauncher() {}

    public static void manage(Path appDir) {
        if (!CentralManager.forwardOrLaunch(appDir)) {
            TrayManager.start(appDir);
        }
    }

    public static void openDesktop(Path source, String requestedId) throws Exception {
        AtomicReference<CentralFrame> frame = new AtomicReference<>();
        AtomicReference<String> pending = new AtomicReference<>(requestedId);
        CentralManager manager = CentralManager.open(source, requestedId, id ->
                SwingUtilities.invokeLater(() -> {
                    CentralFrame current = frame.get();
                    if (current != null) {
                        current.showManager(id);
                    } else if (id != null) {
                        pending.set(id);
                    }
                }));
        if (manager == null) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (ReflectiveOperationException | UnsupportedLookAndFeelException exception) {
                // Swing 기본 스타일로 실행한다.
            }
            applyDesktopFont();
            CentralFrame window = new CentralFrame(manager, source, pending.get());
            frame.set(window);
            window.showManager();
        });
    }

    private static void applyDesktopFont() {
        Enumeration<Object> keys = UIManager.getLookAndFeelDefaults().keys();
        while (keys.hasMoreElements()) {
            Object key = keys.nextElement();
            Object value = UIManager.get(key);
            if (value instanceof FontUIResource font) {
                UIManager.put(key, new FontUIResource("Malgun Gothic", font.getStyle(),
                        Math.max(12, font.getSize())));
            }
        }
    }
}
