package uz.imona.tgarchive;

import static org.assertj.core.api.Assertions.assertThat;
import static uz.imona.tgarchive.Fixtures.node;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Stores parsed updates in a real PostgreSQL and checks what a client would query. */
@Testcontainers
class ArchiveStoreTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    static HikariDataSource dataSource;
    static ArchiveStore store;
    final UpdateParser parser = new UpdateParser();

    @BeforeAll
    static void connect() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(postgres.getJdbcUrl());
        config.setUsername(postgres.getUsername());
        config.setPassword(postgres.getPassword());
        dataSource = new HikariDataSource(config);
        store = new ArchiveStore(dataSource);
    }

    @AfterAll
    static void close() {
        dataSource.close();
    }

    @BeforeEach
    void freshSchema() {
        Flyway flyway = Flyway.configure().dataSource(dataSource).cleanDisabled(false).load();
        flyway.clean();
        flyway.migrate();
    }

    @Test
    void storesMessageAuthorChatAndOffsetTogether() throws Exception {
        save(Fixtures.TEXT_REPLY);

        assertThat(queryString("SELECT body FROM v_message WHERE message_id = 5")).isEqualTo("Two lattes please");
        assertThat(queryString("SELECT author FROM v_message WHERE message_id = 5")).isEqualTo("Ali Valiyev");
        assertThat(queryString("SELECT title FROM tg_chat WHERE id = -1001234")).isEqualTo("Cafe orders");
        assertThat(queryString("SELECT status FROM tg_chat_member WHERE user_id = 7")).isEqualTo("member");
        assertThat(store.lastUpdateId()).isEqualTo(101);
    }

    @Test
    void replayingAnUpdateDoesNotDuplicateAnything() throws Exception {
        save(Fixtures.TEXT_REPLY);
        save(Fixtures.PHOTO_FORWARD);
        save(Fixtures.TEXT_REPLY);
        save(Fixtures.PHOTO_FORWARD);

        assertThat(count("tg_message")).isEqualTo(2);
        assertThat(count("tg_media")).isEqualTo(1);
        assertThat(count("tg_user")).isEqualTo(1);
        assertThat(store.lastUpdateId()).isEqualTo(102);
    }

    @Test
    void editsReplaceTheTextAndKeepTheOldVersion() throws Exception {
        save(Fixtures.TEXT_REPLY);
        save(Fixtures.EDITED);
        save(Fixtures.TEXT_REPLY); // a late redelivery of the original must not undo the edit

        assertThat(queryString("SELECT text FROM tg_message WHERE message_id = 5")).isEqualTo("Three lattes please");
        assertThat(queryString("SELECT previous_text FROM tg_message_edit WHERE message_id = 5"))
                .isEqualTo("Two lattes please");
        assertThat(count("tg_message_edit")).isEqualTo(1);
    }

    @Test
    void membershipFollowsJoinsAndKicks() throws Exception {
        save(Fixtures.JOINED);
        assertThat(queryString("SELECT status FROM tg_chat_member WHERE user_id = 8")).isEqualTo("member");

        save(Fixtures.KICKED);
        assertThat(queryString("SELECT status FROM tg_chat_member WHERE user_id = 8")).isEqualTo("kicked");

        // Seeing a user write never overrides a status Telegram reported explicitly.
        save(Fixtures.TEXT_REPLY);
        save(Fixtures.KICKED);
        assertThat(queryString("SELECT status FROM tg_chat_member WHERE user_id = 8")).isEqualTo("kicked");
    }

    @Test
    void mediaQueueTracksDownloads() throws Exception {
        save(Fixtures.TEXT_REPLY);
        save(Fixtures.DOCUMENT);

        var pending = store.pendingDownloads(10);
        assertThat(pending).singleElement().satisfies(m -> assertThat(m.fileName()).isEqualTo("invoice.pdf"));

        store.markDownloaded(pending.get(0), "-1001234/9_u-doc-1.pdf");
        assertThat(store.pendingDownloads(10)).isEmpty();
        assertThat(queryString("SELECT local_path FROM tg_media")).isEqualTo("-1001234/9_u-doc-1.pdf");
    }

    @Test
    void fullTextSearchFindsMessages() throws Exception {
        save(Fixtures.TEXT_REPLY);
        save(Fixtures.PHOTO_FORWARD);

        assertThat(queryString("""
                SELECT string_agg(message_id::text, ',') FROM tg_message
                WHERE to_tsvector('simple', coalesce(text, '') || ' ' || coalesce(caption, ''))
                      @@ plainto_tsquery('simple', 'menu')
                """)).isEqualTo("6");
    }

    private void save(String json) throws SQLException {
        store.save(parser.parse(node(json)));
    }

    private static long count(String table) throws SQLException {
        return Long.parseLong(queryString("SELECT count(*) FROM " + table));
    }

    private static String queryString(String sql) throws SQLException {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getString(1) : null;
        }
    }
}
