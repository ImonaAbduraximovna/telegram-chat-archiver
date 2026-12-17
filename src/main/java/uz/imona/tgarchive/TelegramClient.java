package uz.imona.tgarchive;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The three Bot API calls the archiver needs, with Telegram's flood control respected. */
public class TelegramClient {

    private static final Logger log = LoggerFactory.getLogger(TelegramClient.class);
    private static final String ALLOWED_UPDATES =
            "[\"message\",\"edited_message\",\"channel_post\",\"edited_channel_post\",\"chat_member\",\"my_chat_member\"]";
    private static final int MAX_FLOOD_RETRIES = 5;

    private final HttpClient http;
    private final ObjectMapper json;
    private final String apiBase;
    private final String fileBase;

    public TelegramClient(String baseUrl, String token, ObjectMapper json) {
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        this.json = json;
        this.apiBase = baseUrl + "/bot" + token + "/";
        this.fileBase = baseUrl + "/file/bot" + token + "/";
    }

    /** Long-polls for updates after {@code offset}; returns an empty list when the poll times out. */
    public List<JsonNode> getUpdates(long offset, int timeoutSeconds) throws IOException, InterruptedException {
        String query = "offset=" + offset + "&timeout=" + timeoutSeconds
                + "&allowed_updates=" + URLEncoder.encode(ALLOWED_UPDATES, StandardCharsets.UTF_8);
        JsonNode result = call("getUpdates?" + query, Duration.ofSeconds(timeoutSeconds + 15L));
        List<JsonNode> updates = new ArrayList<>();
        result.forEach(updates::add);
        return updates;
    }

    /** Resolves a file id to the path Telegram serves it from. */
    public String getFilePath(String fileId) throws IOException, InterruptedException {
        JsonNode result = call("getFile?file_id=" + URLEncoder.encode(fileId, StandardCharsets.UTF_8),
                Duration.ofSeconds(30));
        return result.path("file_path").asText(null);
    }

    public void download(String filePath, Path target) throws IOException, InterruptedException {
        Files.createDirectories(target.getParent());
        Path partial = target.resolveSibling(target.getFileName() + ".part");
        HttpRequest request = HttpRequest.newBuilder(URI.create(fileBase + filePath))
                .timeout(Duration.ofMinutes(5)).GET().build();
        HttpResponse<Path> response = http.send(request, HttpResponse.BodyHandlers.ofFile(partial));
        if (response.statusCode() != 200) {
            Files.deleteIfExists(partial);
            throw new TelegramApiException(response.statusCode(), "Download failed with HTTP " + response.statusCode());
        }
        Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private JsonNode call(String method, Duration timeout) throws IOException, InterruptedException {
        for (int attempt = 1; ; attempt++) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(apiBase + method)).timeout(timeout).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            JsonNode body = json.readTree(response.body());
            if (body.path("ok").asBoolean(false)) {
                return body.path("result");
            }
            int retryAfter = body.path("parameters").path("retry_after").asInt(0);
            if (response.statusCode() == 429 && retryAfter > 0 && attempt <= MAX_FLOOD_RETRIES) {
                log.warn("Telegram flood control: waiting {} s", retryAfter);
                Thread.sleep(retryAfter * 1000L);
                continue;
            }
            // The token is part of the URL, so it never goes into the message.
            throw new TelegramApiException(response.statusCode(), "Telegram " + method.split("\\?")[0] + " failed: HTTP "
                    + response.statusCode() + " " + body.path("description").asText(""));
        }
    }

    public static class TelegramApiException extends IOException {

        private final int status;

        public TelegramApiException(int status, String message) {
            super(message);
            this.status = status;
        }

        /** 4xx other than flood control: the request itself is wrong, retrying will not help. */
        public boolean isPermanent() {
            return status >= 400 && status < 500 && status != 429;
        }
    }
}
