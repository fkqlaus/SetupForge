package setupforge.builder;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

final class CommandRunner {
    private CommandRunner() {}

    static void run(List<String> command, Path cwd, Consumer<String> log, String step)
            throws IOException, InterruptedException {
        log.accept(step + "…");
        Process process = new ProcessBuilder(command).directory(cwd.toFile()).redirectErrorStream(true).start();
        try (BufferedReader reader = process.inputReader()) {
            String line;
            while ((line = reader.readLine()) != null) {
                log.accept(line);
            }
            int status = process.waitFor();
            if (status != 0) {
                throw new IOException(step + " 실패 (종료 코드 " + status + "). 빌드 로그를 확인하세요.");
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }
}