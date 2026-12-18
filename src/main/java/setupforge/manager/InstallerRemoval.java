package setupforge.manager;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import setupforge.install.InstallationSettings;
import setupforge.windows.WindowsCommand;

final class InstallerRemoval {
    private static final String QUERY = """
            $ErrorActionPreference = 'Stop'
            $key = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey(
                'Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\SetupForge-' + $env:SF_UNINSTALL_APP)
            if ($null -eq $key) { [Console]::WriteLine('ABSENT'); exit 0 }
            try {
                [Console]::WriteLine('PRESENT')
                foreach ($name in 'InstallLocation', 'UninstallString', 'SetupForgeOwner') {
                    $value = $key.GetValue($name, '', [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
                    [Console]::WriteLine([Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes([string]$value)))
                }
            } finally {
                $key.Dispose()
            }
            """;
    private static final String POWERSHELL = "WindowsPowerShell/v1.0/powershell.exe";
    private final RegistrationReader registry;
    private final RemovalRunner runner;
    private final Duration deadline;

    InstallerRemoval() {
        this(InstallerRemoval::readRegistration, InstallerRemoval::startUninstaller, Duration.ofSeconds(30));
    }

    InstallerRemoval(RegistrationReader registry, RemovalRunner runner, Duration deadline) {
        this.registry = registry;
        this.runner = runner;
        this.deadline = deadline;
    }

    void uninstall(Path local, String id) throws IOException, InterruptedException {
        if (!CentralManager.validId(id)) {
            throw new IOException("제거할 앱 ID가 올바르지 않습니다.");
        }
        Path programs = local.resolve("Programs").toAbsolutePath().normalize();
        Path install = programs.resolve("SetupForge-" + id);
        Path app = install.resolve("app");
        Path uninstaller = install.resolve("Uninstall.exe");
        verifyDirectory(programs);
        verifyDirectory(install);
        verifyDirectory(app);
        if (!regularAt(uninstaller) || !regularAt(app.resolve("manager.properties"))) {
            throw new IOException("SetupForge 설치 경로에서 제거기를 확인하지 못했습니다.");
        }
        Registration registration = registry.read(id);
        if (!ownedRegistration(registration, install, uninstaller)) {
            throw new IOException("앱의 설치 등록 또는 제거기 소유 정보를 확인하지 못했습니다.");
        }
        String expectedOwner = readOwner(app.resolve("manager.properties"));
        if (expectedOwner != null && !expectedOwner.equalsIgnoreCase(registration.owner())) {
            throw new IOException("관리자 설정과 Windows 설치 등록의 소유 정보가 일치하지 않습니다.");
        }
        long end = System.nanoTime() + deadline.toNanos();
        runner.run(uninstaller);
        do {
            // NSIS may hand off to its temporary uninstaller and return while it is still running.
            if (Files.notExists(uninstaller, LinkOption.NOFOLLOW_LINKS)
                    && Files.notExists(app.resolve("manager.properties"), LinkOption.NOFOLLOW_LINKS)
                    && registry.read(id) == null) {
                return;
            }
            Thread.sleep(150);
        } while (System.nanoTime() - end < 0);
        throw new IOException("제거 완료를 확인하지 못했습니다. 제거기와 설치 등록 상태를 확인하세요.");
    }

    private static String readOwner(Path settings) throws IOException {
        if (Files.size(settings) > 32 * 1024) {
            throw new IOException("관리자 설정 파일의 크기가 허용 범위를 넘었습니다.");
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(settings)) {
            properties.load(reader);
        } catch (IllegalArgumentException exception) {
            throw new IOException("관리자 설정을 읽지 못했습니다.", exception);
        }
        return properties.getProperty(InstallationSettings.OWNER_PROPERTY);
    }

    private static void verifyDirectory(Path directory) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || !directory.toRealPath().equals(directory)) {
            throw new IOException("설치 경로가 변경됐거나 연결된 경로입니다.");
        }
    }

    private static boolean regularAt(Path file) throws IOException {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && file.toRealPath().equals(file);
    }

    static boolean ownedRegistration(Registration registration, Path install, Path uninstaller) {
        if (registration == null) {
            return false;
        }
        try {
            String owner = registration.owner();
            String command = registration.uninstallString();
            return UUID.fromString(owner).toString().equalsIgnoreCase(owner)
                    && Path.of(registration.directory()).equals(install)
                    && (command.equalsIgnoreCase(uninstaller.toString())
                    || command.equalsIgnoreCase("\"" + uninstaller + "\""));
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static Registration readRegistration(String id) throws IOException, InterruptedException {
        Path shell = WindowsCommand.systemTool(POWERSHELL);
        String encoded = Base64.getEncoder().encodeToString(QUERY.getBytes(StandardCharsets.UTF_16LE));
        ProcessBuilder query = new ProcessBuilder(shell.toString(), "-NoLogo", "-NoProfile", "-NonInteractive",
                "-WindowStyle", "Hidden", "-EncodedCommand", encoded);
        query.environment().put("SF_UNINSTALL_APP", id);
        String output = new String(WindowsCommand.output(query, 4, 16 * 1024), StandardCharsets.US_ASCII);
        List<String> lines = output.lines().toList();
        if (lines.size() == 1 && "ABSENT".equals(lines.getFirst())) {
            return null;
        }
        if (lines.size() != 4 || !"PRESENT".equals(lines.getFirst())) {
            throw new IOException("Windows 설치 등록을 확인하지 못했습니다.");
        }
        try {
            return new Registration(decode(lines.get(1)), decode(lines.get(2)), decode(lines.get(3)));
        } catch (IllegalArgumentException exception) {
            throw new IOException("Windows 설치 등록 형식이 올바르지 않습니다.", exception);
        }
    }

    private static String decode(String line) {
        return new String(Base64.getDecoder().decode(line), StandardCharsets.UTF_8);
    }

    private static void startUninstaller(Path uninstaller) throws IOException, InterruptedException {
        Path temp = Path.of(System.getProperty("java.io.tmpdir")).toRealPath();
        Process process = new ProcessBuilder(uninstaller.toString(), "/S").directory(temp.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if (process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() != 0) {
            throw new IOException("제거기가 오류를 반환했습니다. 종료 코드 " + process.exitValue());
        }
    }

    record Registration(String directory, String uninstallString, String owner) {
    }

    @FunctionalInterface
    interface RegistrationReader {
        Registration read(String id) throws IOException, InterruptedException;
    }

    @FunctionalInterface
    interface RemovalRunner {
        void run(Path uninstaller) throws IOException, InterruptedException;
    }
}

