package uz.imona.tgarchive;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Main {

    private static final Logger log = LoggerFactory.getLogger(Main.class);

    private Main() {
    }

    public static void main(String[] args) throws InterruptedException {
        String token = required("BOT_TOKEN");
        HikariConfig db = new HikariConfig();
        db.setJdbcUrl(env("DB_URL", "jdbc:postgresql://localhost:5432/tgarchive"));
        db.setUsername(env("DB_USER", "tgarchive"));
        db.setPassword(env("DB_PASSWORD", "tgarchive"));
        db.setMaximumPoolSize(4);
        HikariDataSource dataSource = new HikariDataSource(db);

        Flyway.configure().dataSource(dataSource).load().migrate();

        TelegramClient telegram = new TelegramClient(env("TELEGRAM_API", "https://api.telegram.org"), token,
                new ObjectMapper());
        ArchiveStore store = new ArchiveStore(dataSource);
        Archiver archiver = new Archiver(telegram, new UpdateParser(), store);

        Thread pollThread = new Thread(archiver, "telegram-poll");
        Thread mediaThread = null;
        MediaDownloader downloader = null;
        if (Boolean.parseBoolean(env("DOWNLOAD_MEDIA", "true"))) {
            downloader = new MediaDownloader(store, telegram, Path.of(env("MEDIA_DIR", "media")));
            mediaThread = new Thread(downloader, "media-download");
        }

        MediaDownloader finalDownloader = downloader;
        Thread finalMediaThread = mediaThread;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("Shutting down");
            archiver.stop();
            pollThread.interrupt();
            if (finalDownloader != null) {
                finalDownloader.stop();
                finalMediaThread.interrupt();
            }
            try {
                pollThread.join(10_000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            dataSource.close();
        }));

        log.info("Archiver started");
        pollThread.start();
        if (mediaThread != null) {
            mediaThread.start();
        }
        pollThread.join();
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Set the " + name + " environment variable");
        }
        return value;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
