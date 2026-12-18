package setupforge.manager;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;

final class CentralLink implements AutoCloseable {
    private static final String ENDPOINT = "endpoint";
    private static final int TIMEOUT = 2500;
    private final Path directory;
    private final TrayManager.InstanceLock lock;
    private final ServerSocket server;
    private final String token;

    static Path directory(Path local) throws IOException {
        Path path = local.resolve("SetupForgeConsole");
        Files.createDirectories(path);
        if (!path.toRealPath().equals(path.toAbsolutePath().normalize())) {
            throw new IOException("통합 관리 연결 디렉터리가 올바르지 않습니다.");
        }
        return path;
    }

    static CentralLink acquire(Path directory) throws IOException {
        Path lockPath = directory.resolve("manager.lock");
        if (Files.exists(lockPath, LinkOption.NOFOLLOW_LINKS)
                && !Files.isRegularFile(lockPath, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("통합 관리 잠금 파일이 올바르지 않습니다.");
        }
        TrayManager.InstanceLock lock = TrayManager.InstanceLock.tryAcquire(directory);
        if (lock == null) {
            return null;
        }
        try {
            Files.deleteIfExists(directory.resolve(ENDPOINT));
            return new CentralLink(directory, lock);
        } catch (IOException exception) {
            lock.close();
            throw exception;
        }
    }

    private CentralLink(Path directory, TrayManager.InstanceLock lock) throws IOException {
        this.directory = directory;
        this.lock = lock;
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        token = HexFormat.of().formatHex(random);
        ServerSocket socket = new ServerSocket();
        try {
            socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        } catch (IOException exception) {
            socket.close();
            throw exception;
        }
        server = socket;
    }

    void listen(Action action) throws IOException {
        Path temporary = Files.createTempFile(directory, "endpoint-", ".tmp");
        try {
            Files.writeString(temporary, server.getLocalPort() + "\n" + token + "\n", StandardCharsets.US_ASCII);
            Files.move(temporary, directory.resolve(ENDPOINT), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
        Thread.ofPlatform().daemon().name("setupforge-central-link").start(() -> serve(action));
    }

    static boolean send(Path directory, String id) {
        // The lock owner may be between acquiring its lock and publishing the endpoint.
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                        || !directory.toRealPath().equals(directory.toAbsolutePath().normalize())) {
                    return false;
                }
                Path file = directory.resolve(ENDPOINT);
                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) <= 80) {
                    return request(file, id);
                }
                if (!Files.isRegularFile(directory.resolve("manager.lock"), LinkOption.NOFOLLOW_LINKS)) {
                    return false;
                }
                Thread.sleep(120);
            } catch (IOException | NumberFormatException exception) {
                return false;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private static boolean request(Path endpoint, String id) throws IOException {
        List<String> lines = Files.readAllLines(endpoint, StandardCharsets.US_ASCII);
        if (lines.size() != 2 || !lines.get(1).matches("[0-9a-f]{64}")) {
            return false;
        }
        int port = Integer.parseInt(lines.getFirst());
        if (port < 1 || port > 65535) {
            return false;
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), TIMEOUT);
            socket.setSoTimeout(TIMEOUT);
            DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            output.writeUTF(lines.get(1));
            output.writeUTF(id == null ? "" : id);
            output.flush();
            return new DataInputStream(socket.getInputStream()).readBoolean();
        }
    }

    private void serve(Action action) {
        while (!server.isClosed()) {
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(TIMEOUT);
                DataInputStream input = new DataInputStream(socket.getInputStream());
                String proof = input.readUTF();
                String value = input.readUTF();
                boolean valid = MessageDigest.isEqual(token.getBytes(StandardCharsets.US_ASCII),
                        proof.getBytes(StandardCharsets.UTF_8)) && (value.isEmpty() || CentralManager.validId(value));
                if (valid) {
                    try {
                        action.accept(value.isEmpty() ? null : value);
                    } catch (Exception exception) {
                        valid = false;
                    }
                }
                DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                output.writeBoolean(valid);
                output.flush();
            } catch (IOException ignored) {
                // An incomplete client does not prevent the next connection.
            }
        }
    }

    @Override
    public void close() throws IOException {
        try {
            server.close();
            Files.deleteIfExists(directory.resolve(ENDPOINT));
        } finally {
            lock.close();
        }
    }

    @FunctionalInterface
    interface Action {
        void accept(String id) throws Exception;
    }
}

