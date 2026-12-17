package uz.imona.tgarchive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs the client against a tiny local stand-in for api.telegram.org. */
class TelegramClientTest {

    private HttpServer server;
    private TelegramClient client;
    private final AtomicReference<String> lastQuery = new AtomicReference<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        client = new TelegramClient("http://127.0.0.1:" + server.getAddress().getPort(), "TEST:TOKEN", Fixtures.JSON);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void getUpdatesSendsOffsetAndReturnsResults() throws Exception {
        server.createContext("/botTEST:TOKEN/getUpdates", exchange -> {
            lastQuery.set(exchange.getRequestURI().getQuery());
            respond(exchange, 200, "{\"ok\":true,\"result\":[" + Fixtures.TEXT_REPLY + "," + Fixtures.DOCUMENT + "]}");
        });

        List<JsonNode> updates = client.getUpdates(42, 1);

        assertThat(updates).hasSize(2);
        assertThat(updates.get(0).path("update_id").asLong()).isEqualTo(101);
        assertThat(lastQuery.get()).contains("offset=42").contains("timeout=1").contains("chat_member");
    }

    @Test
    void floodControlIsRespectedAndRetried() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/botTEST:TOKEN/getUpdates", exchange -> {
            if (calls.incrementAndGet() == 1) {
                respond(exchange, 429, "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests\","
                        + "\"parameters\":{\"retry_after\":1}}");
            } else {
                respond(exchange, 200, "{\"ok\":true,\"result\":[]}");
            }
        });

        assertThat(client.getUpdates(1, 1)).isEmpty();
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void apiErrorsDoNotLeakTheToken() {
        server.createContext("/botTEST:TOKEN/getFile", exchange ->
                respond(exchange, 400, "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: file is too big\"}"));

        assertThatThrownBy(() -> client.getFilePath("abc"))
                .isInstanceOf(TelegramClient.TelegramApiException.class)
                .hasMessageContaining("file is too big")
                .hasMessageNotContaining("TOKEN")
                .satisfies(e -> assertThat(((TelegramClient.TelegramApiException) e).isPermanent()).isTrue());
    }

    @Test
    void downloadsFilesAtomically(@TempDir Path dir) throws Exception {
        server.createContext("/file/botTEST:TOKEN/photos/file_1.jpg", exchange -> respond(exchange, 200, "JPEGDATA"));

        Path target = dir.resolve("chat").resolve("6_u-large.jpg");
        client.download("photos/file_1.jpg", target);

        assertThat(Files.readString(target)).isEqualTo("JPEGDATA");
        assertThat(dir.resolve("chat").resolve("6_u-large.jpg.part")).doesNotExist();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
