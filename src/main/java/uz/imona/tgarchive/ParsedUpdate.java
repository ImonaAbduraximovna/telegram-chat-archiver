package uz.imona.tgarchive;

import java.time.Instant;
import java.util.List;

/**
 * Everything one Telegram update tells us, flattened into rows ready for the database.
 * Built by {@link UpdateParser}, written by {@link ArchiveStore} in a single transaction.
 */
public record ParsedUpdate(
        long updateId,
        Chat chat,
        List<User> users,
        Message message,
        List<Media> media,
        List<MemberChange> memberChanges) {

    public static ParsedUpdate ignored(long updateId) {
        return new ParsedUpdate(updateId, null, List.of(), null, List.of(), List.of());
    }

    public boolean isEmpty() {
        return chat == null && users.isEmpty() && message == null && memberChanges.isEmpty();
    }

    public record Chat(long id, String type, String title, String username) {
    }

    public record User(long id, boolean bot, String firstName, String lastName, String username,
                       String languageCode) {
    }

    /** {@code editedAt} is set when the update is an edit of an earlier message. */
    public record Message(
            long chatId,
            long messageId,
            Long fromUserId,
            Instant sentAt,
            Instant editedAt,
            String text,
            String caption,
            Long replyToMessageId,
            String forwardOriginType,
            Long forwardFromChatId,
            Long forwardFromUserId,
            Instant forwardDate,
            String mediaGroupId,
            String rawJson) {
    }

    public record Media(
            long chatId,
            long messageId,
            String kind,
            String fileId,
            String fileUniqueId,
            String fileName,
            String mimeType,
            Long fileSize,
            Integer width,
            Integer height,
            Integer duration) {
    }

    /**
     * status is Telegram's own (creator, administrator, member, restricted, left, kicked),
     * or null when the user was only seen writing in the chat.
     */
    public record MemberChange(long chatId, long userId, String status, Instant at) {
    }
}
