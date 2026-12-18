import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.TimeUnit;

/** Loopback-only demo for checking SetupForge's logs and health indicator. */
public final class PulseDemo {
    private static final int PORT = 18765;

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        server.createContext("/health", exchange -> respond(exchange, 200, "OK"));
        server.createContext("/unavailable", exchange -> respond(exchange, 503, "Unavailable"));
        server.start();
        System.out.println("PulseDemo 시작 · http://127.0.0.1:" + PORT + "/health");
        for (long tick = 1; ; tick++) {
            System.out.println(LocalTime.now().truncatedTo(ChronoUnit.SECONDS) + " · 동작 확인 #" + tick);
            if (tick % 6 == 0) {
                System.err.println("[테스트] 표준 오류 스트림 출력 예시입니다.");
            }
            TimeUnit.SECONDS.sleep(5);
        }
    }

    private static void respond(HttpExchange exchange, int status, String message) throws IOException {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(body);
        }
    }
}
