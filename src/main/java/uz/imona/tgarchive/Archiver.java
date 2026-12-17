package uz.imona.tgarchive;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.sql.SQLException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The main loop: long-poll Telegram, store every update with its offset, repeat.
 * Network and database failures back off and retry instead of crashing the process.
 */
public class Archiver implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(Archiver.class);
    private static final int POLL_TIMEOUT_SECONDS = 50;
    private static final long MAX_BACKOFF_MS = 60_000;

    private final TelegramClient telegram;
    private final UpdateParser parser;
    private final ArchiveStore store;
    private volatile boolean running = true;

    public Archiver(TelegramClient telegram, UpdateParser parser, ArchiveStore store) {
        this.telegram = telegram;
        this.parser = parser;
        this.store = store;
    }

    public void stop() {
        running = false;
    }

    @Override
    public void run() {
        long backoff = 1_000;
        while (running) {
            try {
                int saved = pollOnce();
                if (saved > 0) {
                    log.info("Archived {} update(s)", saved);
                }
                backoff = 1_000;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (IOException | SQLException e) {
                log.warn("Polling failed ({}), retrying in {} ms", e.getMessage(), backoff);
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
                backoff = Math.min(backoff * 2, MAX_BACKOFF_MS);
            }
        }
    }

    /** One long poll. Returns how many updates were stored. */
    int pollOnce() throws IOException, InterruptedException, SQLException {
        long offset = store.lastUpdateId() + 1;
        List<JsonNode> updates = telegram.getUpdates(offset, POLL_TIMEOUT_SECONDS);
        for (JsonNode update : updates) {
            store.save(parser.parse(update));
        }
        return updates.size();
    }
}
