package uz.imona.tgarchive;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Copies media files to local storage in the background, so a slow download never
 * holds up message capture. Files are stored as {@code <chat>/<message>_<unique id><ext>}.
 */
public class MediaDownloader implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(MediaDownloader.class);

    private final ArchiveStore store;
    private final TelegramClient telegram;
    private final Path root;
    private volatile boolean running = true;

    public MediaDownloader(ArchiveStore store, TelegramClient telegram, Path root) {
        this.store = store;
        this.telegram = telegram;
        this.root = root;
    }

    public void stop() {
        running = false;
    }

    @Override
    public void run() {
        while (running) {
            try {
                List<ArchiveStore.PendingMedia> batch = store.pendingDownloads(20);
                if (batch.isEmpty()) {
                    Thread.sleep(5_000);
                    continue;
                }
                for (ArchiveStore.PendingMedia media : batch) {
                    downloadOne(media);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (SQLException e) {
                log.error("Database error in media downloader, retrying in 30 s", e);
                sleepQuietly(30_000);
            }
        }
    }

    void downloadOne(ArchiveStore.PendingMedia media) throws SQLException, InterruptedException {
        try {
            String filePath = telegram.getFilePath(media.fileId());
            if (filePath == null) {
                store.markDownloadFailed(media, "Telegram returned no file path");
                return;
            }
            Path target = root.resolve(Long.toString(media.chatId()))
                    .resolve(media.messageId() + "_" + safe(media.fileUniqueId()) + extension(filePath));
            telegram.download(filePath, target);
            store.markDownloaded(media, root.relativize(target).toString());
        } catch (TelegramClient.TelegramApiException e) {
            if (!e.isPermanent()) {
                log.warn("Telegram error downloading {}, will retry later: {}", media.fileUniqueId(), e.getMessage());
                sleepQuietly(10_000);
                return;
            }
            // Most often "file is too big" (Bot API limit is 20 MB); retrying will not help.
            log.warn("Skipping {} in chat {}: {}", media.kind(), media.chatId(), e.getMessage());
            store.markDownloadFailed(media, e.getMessage());
        } catch (IOException e) {
            log.warn("Network error downloading {}, will retry later: {}", media.fileUniqueId(), e.getMessage());
            sleepQuietly(10_000);
        }
    }

    static String extension(String filePath) {
        int slash = filePath.lastIndexOf('/');
        int dot = filePath.lastIndexOf('.');
        return dot > slash && dot >= 0 ? filePath.substring(dot) : "";
    }

    private static String safe(String value) {
        return value.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
