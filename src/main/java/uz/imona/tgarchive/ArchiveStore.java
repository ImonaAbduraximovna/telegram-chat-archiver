package uz.imona.tgarchive;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;

/**
 * Writes parsed updates to PostgreSQL.
 *
 * <p>Each update is saved together with the new polling offset in one transaction,
 * so after a crash the archiver resumes exactly where it stopped: nothing is lost
 * and nothing is stored twice. All writes are upserts, which also makes replays safe.
 */
public class ArchiveStore {

    private final DataSource dataSource;

    public ArchiveStore(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public long lastUpdateId() throws SQLException {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT last_update_id FROM bot_state WHERE id = 1");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    public void save(ParsedUpdate update) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                if (update.chat() != null) {
                    upsertChat(c, update.chat());
                }
                for (ParsedUpdate.User user : update.users()) {
                    upsertUser(c, user);
                }
                for (ParsedUpdate.MemberChange change : update.memberChanges()) {
                    upsertMember(c, change);
                }
                if (update.message() != null) {
                    upsertMessage(c, update.message());
                    for (ParsedUpdate.Media media : update.media()) {
                        insertMedia(c, media);
                    }
                }
                advanceOffset(c, update.updateId());
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        }
    }

    /** Media rows whose files have not been downloaded yet, oldest first. */
    public List<PendingMedia> pendingDownloads(int limit) throws SQLException {
        String sql = """
                SELECT chat_id, message_id, file_unique_id, file_id, kind, file_name
                FROM tg_media WHERE local_path IS NULL AND download_failed = FALSE
                ORDER BY created_at LIMIT ?
                """;
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, limit);
            List<PendingMedia> pending = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    pending.add(new PendingMedia(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                            rs.getString(5), rs.getString(6)));
                }
            }
            return pending;
        }
    }

    public void markDownloaded(PendingMedia media, String localPath) throws SQLException {
        updateMedia(media, "UPDATE tg_media SET local_path = ?, downloaded_at = now() "
                + "WHERE chat_id = ? AND message_id = ? AND file_unique_id = ?", localPath);
    }

    /** Files over the Bot API's 20 MB limit, or deleted ones, are flagged and skipped from then on. */
    public void markDownloadFailed(PendingMedia media, String reason) throws SQLException {
        updateMedia(media, "UPDATE tg_media SET download_failed = TRUE, download_error = ? "
                + "WHERE chat_id = ? AND message_id = ? AND file_unique_id = ?", reason);
    }

    public record PendingMedia(long chatId, long messageId, String fileUniqueId, String fileId, String kind,
                               String fileName) {
    }

    private void updateMedia(PendingMedia media, String sql, String value) throws SQLException {
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, value);
            ps.setLong(2, media.chatId());
            ps.setLong(3, media.messageId());
            ps.setString(4, media.fileUniqueId());
            ps.executeUpdate();
        }
    }

    private static void upsertChat(Connection c, ParsedUpdate.Chat chat) throws SQLException {
        String sql = """
                INSERT INTO tg_chat (id, type, title, username, updated_at) VALUES (?, ?, ?, ?, now())
                ON CONFLICT (id) DO UPDATE SET type = EXCLUDED.type,
                    title = COALESCE(EXCLUDED.title, tg_chat.title),
                    username = EXCLUDED.username, updated_at = now()
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, chat.id());
            ps.setString(2, chat.type());
            ps.setString(3, chat.title());
            ps.setString(4, chat.username());
            ps.executeUpdate();
        }
    }

    private static void upsertUser(Connection c, ParsedUpdate.User user) throws SQLException {
        String sql = """
                INSERT INTO tg_user (id, is_bot, first_name, last_name, username, language_code, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (id) DO UPDATE SET is_bot = EXCLUDED.is_bot, first_name = EXCLUDED.first_name,
                    last_name = EXCLUDED.last_name, username = EXCLUDED.username,
                    language_code = COALESCE(EXCLUDED.language_code, tg_user.language_code), updated_at = now()
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, user.id());
            ps.setBoolean(2, user.bot());
            ps.setString(3, user.firstName());
            ps.setString(4, user.lastName());
            ps.setString(5, user.username());
            ps.setString(6, user.languageCode());
            ps.executeUpdate();
        }
    }

    private static void upsertMember(Connection c, ParsedUpdate.MemberChange change) throws SQLException {
        String sql = change.status() == null
                ? """
                  INSERT INTO tg_chat_member (chat_id, user_id, status, changed_at) VALUES (?, ?, 'member', ?)
                  ON CONFLICT (chat_id, user_id) DO NOTHING
                  """
                : """
                  INSERT INTO tg_chat_member (chat_id, user_id, status, changed_at) VALUES (?, ?, ?, ?)
                  ON CONFLICT (chat_id, user_id) DO UPDATE SET status = EXCLUDED.status, changed_at = EXCLUDED.changed_at
                  WHERE tg_chat_member.changed_at <= EXCLUDED.changed_at
                  """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            int i = 1;
            ps.setLong(i++, change.chatId());
            ps.setLong(i++, change.userId());
            if (change.status() != null) {
                ps.setString(i++, change.status());
            }
            setTime(ps, i, change.at());
            ps.executeUpdate();
        }
    }

    private static void upsertMessage(Connection c, ParsedUpdate.Message m) throws SQLException {
        if (m.editedAt() != null) {
            keepPreviousVersion(c, m);
        }
        String sql = """
                INSERT INTO tg_message (chat_id, message_id, from_user_id, sent_at, edited_at, text, caption,
                    reply_to_message_id, forward_origin_type, forward_from_chat_id, forward_from_user_id,
                    forward_date, media_group_id, raw)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                ON CONFLICT (chat_id, message_id) DO UPDATE SET text = EXCLUDED.text, caption = EXCLUDED.caption,
                    edited_at = EXCLUDED.edited_at, raw = EXCLUDED.raw
                WHERE EXCLUDED.edited_at IS NOT NULL
                  AND (tg_message.edited_at IS NULL OR tg_message.edited_at <= EXCLUDED.edited_at)
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, m.chatId());
            ps.setLong(2, m.messageId());
            setLong(ps, 3, m.fromUserId());
            setTime(ps, 4, m.sentAt());
            setTime(ps, 5, m.editedAt());
            ps.setString(6, m.text());
            ps.setString(7, m.caption());
            setLong(ps, 8, m.replyToMessageId());
            ps.setString(9, m.forwardOriginType());
            setLong(ps, 10, m.forwardFromChatId());
            setLong(ps, 11, m.forwardFromUserId());
            setTime(ps, 12, m.forwardDate());
            ps.setString(13, m.mediaGroupId());
            ps.setString(14, m.rawJson());
            ps.executeUpdate();
        }
    }

    /** Before an edit overwrites a message, its current text goes to the edit history. */
    private static void keepPreviousVersion(Connection c, ParsedUpdate.Message m) throws SQLException {
        String sql = """
                INSERT INTO tg_message_edit (chat_id, message_id, previous_text, previous_caption, replaced_at)
                SELECT chat_id, message_id, text, caption, ? FROM tg_message
                WHERE chat_id = ? AND message_id = ?
                  AND (text IS DISTINCT FROM ? OR caption IS DISTINCT FROM ?)
                  AND (edited_at IS NULL OR edited_at < ?)
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            setTime(ps, 1, m.editedAt());
            ps.setLong(2, m.chatId());
            ps.setLong(3, m.messageId());
            ps.setString(4, m.text());
            ps.setString(5, m.caption());
            setTime(ps, 6, m.editedAt());
            ps.executeUpdate();
        }
    }

    private static void insertMedia(Connection c, ParsedUpdate.Media media) throws SQLException {
        String sql = """
                INSERT INTO tg_media (chat_id, message_id, file_unique_id, file_id, kind, file_name, mime_type,
                    file_size, width, height, duration)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (chat_id, message_id, file_unique_id) DO NOTHING
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, media.chatId());
            ps.setLong(2, media.messageId());
            ps.setString(3, media.fileUniqueId() != null ? media.fileUniqueId() : media.fileId());
            ps.setString(4, media.fileId());
            ps.setString(5, media.kind());
            ps.setString(6, media.fileName());
            ps.setString(7, media.mimeType());
            setLong(ps, 8, media.fileSize());
            setInt(ps, 9, media.width());
            setInt(ps, 10, media.height());
            setInt(ps, 11, media.duration());
            ps.executeUpdate();
        }
    }

    private static void advanceOffset(Connection c, long updateId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE bot_state SET last_update_id = GREATEST(last_update_id, ?), updated_at = now() WHERE id = 1")) {
            ps.setLong(1, updateId);
            ps.executeUpdate();
        }
    }

    private static void setTime(PreparedStatement ps, int index, Instant value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        } else {
            ps.setObject(index, OffsetDateTime.ofInstant(value, ZoneOffset.UTC));
        }
    }

    private static void setLong(PreparedStatement ps, int index, Long value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }

    private static void setInt(PreparedStatement ps, int index, Integer value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }
}
