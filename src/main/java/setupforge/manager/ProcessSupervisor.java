package setupforge.manager;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

final class ProcessSupervisor {
    private static final long MAX_LOG_BYTES = 2 * 1024 * 1024;
    private static final int MAX_LINE_LENGTH = 4096;
    private static final int MAX_LINES = 250;
    private static final String LINE_TRUNCATED = " …";

    enum State {
        READY, RUNNING, STOPPED, EXITED, FAILED
    }

    record Status(State state, Long pid, Instant started, Integer exitCode) {
    }

    record Health(long pid, String message) {
    }

    private final List<String> command;
    private final Path workingDirectory;
    private final Path logFile;
    private final ArrayDeque<String> recent = new ArrayDeque<>();
    private volatile Process process;
    private Instant started;
    private Integer exitCode;
    private State state = State.READY;
    private boolean requestedStop;
    private boolean closed;
    private IOException logFailure;

    ProcessSupervisor(List<String> command, Path workingDirectory, Path logFile) {
        this.command = List.copyOf(command);
        this.workingDirectory = workingDirectory;
        this.logFile = logFile;
    }

    static List<ProcessHandle> processesUsing(Path executable) {
        try (Stream<ProcessHandle> processes = ProcessHandle.allProcesses()) {
            return processes.filter(ProcessHandle::isAlive)
                    .filter(process -> usesExecutable(process, executable)).limit(2).toList();
        }
    }

    static boolean usesExecutable(ProcessHandle process, Path executable) {
        return process.info().command().map(command -> executable.toString().equalsIgnoreCase(command)).orElse(false);
    }

    static void verifyPrivateJavaIdle(Path executable) throws IOException {
        if (!processesUsing(executable).isEmpty()) {
            throw new IOException("전용 Java로 실행 중인 프로세스가 있습니다. 기존 실행을 확인한 뒤 시작하세요.");
        }
    }

    synchronized void start() throws IOException {
        if (closed || process != null) {
            return;
        }
        Files.createDirectories(workingDirectory);
        Files.createDirectories(logFile.getParent());
        try {
            Process child = new ProcessBuilder(command)
                    .directory(workingDirectory.toFile())
                    .redirectErrorStream(true)
                    .start();
            process = child;
            started = child.info().startInstant().orElseGet(Instant::now);
            exitCode = null;
            requestedStop = false;
            state = State.RUNNING;
            writeLog("[관리자] 시작 · PID " + child.pid());
            Thread.ofVirtual().name("setupforge-output").start(() -> capture(child));
            child.getOutputStream().close();
        } catch (IOException ex) {
            if (process == null) {
                state = State.FAILED;
            }
            throw ex;
        }
    }

    private void capture(Process child) {
        try (Reader reader = child.inputReader(StandardCharsets.UTF_8)) {
            char[] buffer = new char[2048];
            StringBuilder line = new StringBuilder();
            boolean truncated = false;
            int length;
            while ((length = reader.read(buffer)) >= 0) {
                for (int index = 0; index < length; index++) {
                    char character = buffer[index];
                    if (character == '\n') {
                        writeCapturedLine(line, truncated);
                        line.setLength(0);
                        truncated = false;
                    } else if (line.length() < MAX_LINE_LENGTH) {
                        line.append(character);
                    } else {
                        truncated = true;
                    }
                }
            }
            if (!line.isEmpty() || truncated) {
                writeCapturedLine(line, truncated);
            }
        } catch (IOException ex) {
            writeLog("[관리자] 출력 스트림 오류 · " + ex.getMessage());
        } finally {
            child.onExit().thenAccept(this::exited);
        }
    }

    private void writeCapturedLine(StringBuilder line, boolean truncated) {
        if (!line.isEmpty() && line.charAt(line.length() - 1) == '\r') {
            line.setLength(line.length() - 1);
        }
        writeLog(line + (truncated ? LINE_TRUNCATED : ""));
    }

    private synchronized void exited(Process child) {
        if (process != child) {
            return;
        }
        exitCode = child.exitValue();
        state = requestedStop ? State.STOPPED : exitCode == 0 ? State.EXITED : State.FAILED;
        process = null;
        writeLog("[관리자] 종료 · 코드 " + exitCode);
        notifyAll();
    }

    void stop() throws InterruptedException, IOException {
        Process child;
        synchronized (this) {
            child = process;
            if (child == null) {
                return;
            }
            requestedStop |= child.isAlive();
        }
        if (child.isAlive()) {
            child.destroy();
        }
        if (!child.waitFor(2, TimeUnit.SECONDS)) {
            child.destroyForcibly();
        }
        if (!child.waitFor(3, TimeUnit.SECONDS)) {
            throw new IOException("프로그램 종료를 확인하지 못했습니다.");
        }
        synchronized (this) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            long remaining;
            while (process == child && (remaining = deadline - System.nanoTime()) > 0) {
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
            if (process == child) {
                throw new IOException("출력 스트림을 닫지 못했습니다. 잠시 후 다시 시도하세요.");
            }
        }
    }

    void close() throws IOException, InterruptedException {
        synchronized (this) {
            closed = true;
        }
        stop();
    }

    synchronized Status status() {
        Process child = process;
        if (child != null && !child.isAlive()) {
            int code = child.exitValue();
            State completed = requestedStop ? State.STOPPED : code == 0 ? State.EXITED : State.FAILED;
            return new Status(completed, null, started, code);
        }
        return new Status(state, child == null ? null : child.pid(), started, exitCode);
    }

    static Health checkHealth(HttpClient client, URI uri, long pid) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(3)).GET().build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            response.body().close();
            int code = response.statusCode();
            return new Health(pid, (code >= 200 && code < 300 ? "응답 정상" : "응답 오류") + " · HTTP " + code);
        } catch (IOException ex) {
            return new Health(pid, "응답 없음");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new Health(pid, "검사 중단");
        }
    }

    synchronized List<String> lines() {
        return List.copyOf(recent);
    }

    synchronized String logError() {
        return logFailure == null ? "" : "로그 파일 저장 실패 · " + logFailure.getMessage();
    }

    private synchronized void writeLog(String line) {
        if (recent.size() == MAX_LINES) {
            recent.removeFirst();
        }
        recent.addLast(line);
        byte[] bytes = (line + System.lineSeparator()).getBytes(StandardCharsets.UTF_8);
        try {
            if (Files.exists(logFile) && Files.size(logFile) + bytes.length > MAX_LOG_BYTES) {
                Files.move(logFile, logFile.resolveSibling(logFile.getFileName() + ".1"),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            Files.write(logFile, bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            logFailure = null;
        } catch (IOException ex) {
            logFailure = ex;
        }
    }
}

