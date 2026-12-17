package uz.imona.tgarchive;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns raw Bot API updates into {@link ParsedUpdate}s. Pure function of its input,
 * so every Telegram shape we care about is covered by fast unit tests.
 */
public final class UpdateParser {

    private static final String[] SINGLE_FILE_KINDS =
            {"document", "video", "audio", "voice", "video_note", "animation", "sticker"};

    public ParsedUpdate parse(JsonNode update) {
        long updateId = update.path("update_id").asLong();
        if (has(update, "message")) {
            return fromMessage(updateId, update.get("message"), false);
        }
        if (has(update, "edited_message")) {
            return fromMessage(updateId, update.get("edited_message"), true);
        }
        if (has(update, "channel_post")) {
            return fromMessage(updateId, update.get("channel_post"), false);
        }
        if (has(update, "edited_channel_post")) {
            return fromMessage(updateId, update.get("edited_channel_post"), true);
        }
        if (has(update, "chat_member")) {
            return fromMemberUpdate(updateId, update.get("chat_member"));
        }
        if (has(update, "my_chat_member")) {
            return fromMemberUpdate(updateId, update.get("my_chat_member"));
        }
        return ParsedUpdate.ignored(updateId);
    }

    private ParsedUpdate fromMessage(long updateId, JsonNode msg, boolean edit) {
        ParsedUpdate.Chat chat = chat(msg.get("chat"));
        Map<Long, ParsedUpdate.User> users = new LinkedHashMap<>();
        Long fromId = null;
        if (has(msg, "from")) {
            ParsedUpdate.User from = user(msg.get("from"));
            users.put(from.id(), from);
            fromId = from.id();
        }

        String originType = null;
        Long forwardChat = null;
        Long forwardUser = null;
        Instant forwardDate = null;
        if (has(msg, "forward_origin")) {
            JsonNode origin = msg.get("forward_origin");
            originType = text(origin, "type");
            forwardDate = seconds(origin, "date");
            if (has(origin, "sender_user")) {
                ParsedUpdate.User sender = user(origin.get("sender_user"));
                users.putIfAbsent(sender.id(), sender);
                forwardUser = sender.id();
            }
            if (has(origin, "chat")) {
                forwardChat = origin.get("chat").path("id").asLong();
            } else if (has(origin, "sender_chat")) {
                forwardChat = origin.get("sender_chat").path("id").asLong();
            }
        }

        List<ParsedUpdate.MemberChange> members = new ArrayList<>();
        Instant sentAt = seconds(msg, "date");
        if (has(msg, "new_chat_members")) {
            for (JsonNode node : msg.get("new_chat_members")) {
                ParsedUpdate.User joined = user(node);
                users.putIfAbsent(joined.id(), joined);
                members.add(new ParsedUpdate.MemberChange(chat.id(), joined.id(), "member", sentAt));
            }
        }
        if (has(msg, "left_chat_member")) {
            ParsedUpdate.User left = user(msg.get("left_chat_member"));
            users.putIfAbsent(left.id(), left);
            members.add(new ParsedUpdate.MemberChange(chat.id(), left.id(), "left", sentAt));
        }
        if (fromId != null && members.isEmpty() && !"channel".equals(chat.type())) {
            // Anyone who writes in a group is evidently in it; null status means "seen",
            // which never overwrites a status Telegram told us explicitly.
            members.add(new ParsedUpdate.MemberChange(chat.id(), fromId, null, sentAt));
        }

        long messageId = msg.path("message_id").asLong();
        ParsedUpdate.Message message = new ParsedUpdate.Message(
                chat.id(),
                messageId,
                fromId,
                sentAt,
                edit ? seconds(msg, "edit_date") : null,
                text(msg, "text"),
                text(msg, "caption"),
                has(msg, "reply_to_message") ? msg.get("reply_to_message").path("message_id").asLong() : null,
                originType,
                forwardChat,
                forwardUser,
                forwardDate,
                text(msg, "media_group_id"),
                msg.toString());

        return new ParsedUpdate(updateId, chat, List.copyOf(users.values()), message,
                media(chat.id(), messageId, msg), members);
    }

    private ParsedUpdate fromMemberUpdate(long updateId, JsonNode change) {
        ParsedUpdate.Chat chat = chat(change.get("chat"));
        JsonNode member = change.path("new_chat_member");
        ParsedUpdate.User user = user(member.get("user"));
        List<ParsedUpdate.User> users = new ArrayList<>(List.of(user));
        if (has(change, "from")) {
            ParsedUpdate.User actor = user(change.get("from"));
            if (actor.id() != user.id()) {
                users.add(actor);
            }
        }
        ParsedUpdate.MemberChange memberChange = new ParsedUpdate.MemberChange(
                chat.id(), user.id(), text(member, "status"), seconds(change, "date"));
        return new ParsedUpdate(updateId, chat, users, null, List.of(), List.of(memberChange));
    }

    private static List<ParsedUpdate.Media> media(long chatId, long messageId, JsonNode msg) {
        List<ParsedUpdate.Media> found = new ArrayList<>();
        if (has(msg, "photo") && msg.get("photo").isArray() && !msg.get("photo").isEmpty()) {
            // Telegram sends several sizes of the same photo; keep the largest.
            JsonNode largest = null;
            for (JsonNode size : msg.get("photo")) {
                if (largest == null || area(size) > area(largest)) {
                    largest = size;
                }
            }
            found.add(file(chatId, messageId, "photo", largest));
        }
        for (String kind : SINGLE_FILE_KINDS) {
            if (has(msg, kind)) {
                found.add(file(chatId, messageId, kind, msg.get(kind)));
            }
        }
        return found;
    }

    private static ParsedUpdate.Media file(long chatId, long messageId, String kind, JsonNode node) {
        return new ParsedUpdate.Media(chatId, messageId, kind,
                text(node, "file_id"),
                text(node, "file_unique_id"),
                text(node, "file_name"),
                text(node, "mime_type"),
                has(node, "file_size") ? node.get("file_size").asLong() : null,
                has(node, "width") ? node.get("width").asInt() : null,
                has(node, "height") ? node.get("height").asInt() : null,
                has(node, "duration") ? node.get("duration").asInt() : null);
    }

    private static long area(JsonNode size) {
        return size.path("width").asLong() * size.path("height").asLong();
    }

    private static ParsedUpdate.Chat chat(JsonNode node) {
        String title = text(node, "title");
        if (title == null) {
            // Private chats have no title; use the person's name.
            String first = text(node, "first_name");
            String last = text(node, "last_name");
            title = first == null ? null : (last == null ? first : first + " " + last);
        }
        return new ParsedUpdate.Chat(node.path("id").asLong(), text(node, "type"), title, text(node, "username"));
    }

    private static ParsedUpdate.User user(JsonNode node) {
        return new ParsedUpdate.User(node.path("id").asLong(), node.path("is_bot").asBoolean(false),
                text(node, "first_name"), text(node, "last_name"), text(node, "username"),
                text(node, "language_code"));
    }

    private static boolean has(JsonNode node, String field) {
        return node != null && node.hasNonNull(field);
    }

    private static String text(JsonNode node, String field) {
        return has(node, field) ? node.get(field).asText() : null;
    }

    private static Instant seconds(JsonNode node, String field) {
        return has(node, field) ? Instant.ofEpochSecond(node.get(field).asLong()) : null;
    }
}
