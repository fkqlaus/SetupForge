package setupforge.windows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class WindowsCommand {
    private WindowsCommand() {
    }

    public static Path systemTool(String relative) throws IOException {
        String systemRoot = System.getenv("SystemRoot");
        if (systemRoot == null || systemRoot.isBlank() || !Path.of(systemRoot).isAbsolute()) {
            throw new IOException("Windows 시스템 경로를 확인하지 못했습니다.");
        }
        Path root = Path.of(systemRoot, "System32").toRealPath();
        Path command = root.resolve(relative).toRealPath();
        if (!command.startsWith(root) || !Files.isRegularFile(command)) {
            throw new IOException("Windows 시스템 도구를 확인하지 못했습니다.");
        }
        return command;
    }

    public static byte[] output(ProcessBuilder builder, int seconds, int maxBytes)
            throws IOException, InterruptedException {
        Process process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        FutureTask<byte[]> output = new FutureTask<>(() -> process.getInputStream().readNBytes(maxBytes + 1));
        Thread.ofVirtual().name("setupforge-windows-command").start(output);
        try {
            if (!process.waitFor(seconds, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IOException("Windows 시스템 도구가 완료되지 않았습니다.");
            }
            byte[] bytes = output.get(1, TimeUnit.SECONDS);
            if (bytes.length > maxBytes) {
                throw new IOException("Windows 시스템 도구 출력이 허용 범위를 넘었습니다.");
            }
            return bytes;
        } catch (ExecutionException | TimeoutException exception) {
            throw new IOException("Windows 시스템 도구 출력을 읽지 못했습니다.", exception);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
            output.cancel(true);
        }
    }
}

