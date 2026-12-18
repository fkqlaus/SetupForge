package setupforge;

import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JOptionPane;

import setupforge.builder.BuildService;
import setupforge.manager.ManagerLauncher;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        boolean commandLine = args.length > 0 && "--build".equals(args[0]);
        try {
            Path source = Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path appDir = source.getParent();
            if ((args.length > 0 && "--manage".equals(args[0]))
                    || Files.isRegularFile(appDir.resolve("manager.properties"))) {
                ManagerLauncher.manage(appDir);
            } else if (commandLine) {
                if (args.length < 3 || args.length > 4) {
                    throw new IllegalArgumentException("--build <project.properties> <output-directory> [makensis.exe]");
                }
                String nsis = args.length == 4 ? args[3] : "";
                BuildService.buildFromFile(source, Path.of(args[1]), Path.of(args[2]), nsis, System.out::println);
            } else {
                String requestedId = args.length == 2 && "--open-app".equals(args[0]) ? args[1] : null;
                if (args.length > 0 && requestedId == null) {
                    throw new IllegalArgumentException("지원하지 않는 실행 옵션입니다.");
                }
                ManagerLauncher.openDesktop(source, requestedId);
            }
        } catch (Exception exception) {
            if (commandLine) {
                System.err.println(exception.getMessage());
                System.exit(1);
            }
            JOptionPane.showMessageDialog(null, exception.getMessage(), "SetupForge", JOptionPane.ERROR_MESSAGE);
        }
    }
}
