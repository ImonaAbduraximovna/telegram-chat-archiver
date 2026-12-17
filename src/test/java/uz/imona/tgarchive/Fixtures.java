package uz.imona.tgarchive;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Real-shaped Bot API updates, trimmed to the fields that matter. */
final class Fixtures {

    static final ObjectMapper JSON = new ObjectMapper();

    static final String TEXT_REPLY = """
            {"update_id": 101, "message": {"message_id": 5, "date": 1765000000,
              "chat": {"id": -1001234, "type": "supergroup", "title": "Cafe orders"},
              "from": {"id": 7, "is_bot": false, "first_name": "Ali", "last_name": "Valiyev",
                       "username": "ali_v", "language_code": "uz"},
              "text": "Two lattes please", "reply_to_message": {"message_id": 3}}}
            """;

    static final String PHOTO_FORWARD = """
            {"update_id": 102, "message": {"message_id": 6, "date": 1765000060,
              "chat": {"id": -1001234, "type": "supergroup", "title": "Cafe orders"},
              "from": {"id": 7, "first_name": "Ali"},
              "caption": "New menu",
              "photo": [
                {"file_id": "small", "file_unique_id": "u-small", "width": 90, "height": 60, "file_size": 1500},
                {"file_id": "large", "file_unique_id": "u-large", "width": 1280, "height": 853, "file_size": 120000},
                {"file_id": "medium", "file_unique_id": "u-medium", "width": 320, "height": 213, "file_size": 20000}],
              "forward_origin": {"type": "channel", "date": 1764000000,
                                 "chat": {"id": -1009999, "type": "channel", "title": "Menu"}}}}
            """;

    static final String EDITED = """
            {"update_id": 103, "edited_message": {"message_id": 5, "date": 1765000000, "edit_date": 1765000300,
              "chat": {"id": -1001234, "type": "supergroup", "title": "Cafe orders"},
              "from": {"id": 7, "first_name": "Ali"},
              "text": "Three lattes please"}}
            """;

    static final String JOINED = """
            {"update_id": 104, "message": {"message_id": 7, "date": 1765000400,
              "chat": {"id": -1001234, "type": "supergroup", "title": "Cafe orders"},
              "from": {"id": 7, "first_name": "Ali"},
              "new_chat_members": [{"id": 8, "is_bot": false, "first_name": "Sevara"}]}}
            """;

    static final String KICKED = """
            {"update_id": 105, "chat_member": {
              "chat": {"id": -1001234, "type": "supergroup", "title": "Cafe orders"},
              "from": {"id": 1, "first_name": "Owner"}, "date": 1765000500,
              "old_chat_member": {"status": "member", "user": {"id": 8, "first_name": "Sevara"}},
              "new_chat_member": {"status": "kicked", "user": {"id": 8, "first_name": "Sevara"}}}}
            """;

    static final String DOCUMENT = """
            {"update_id": 106, "message": {"message_id": 9, "date": 1765000600,
              "chat": {"id": -1001234, "type": "supergroup", "title": "Cafe orders"},
              "from": {"id": 7, "first_name": "Ali"},
              "document": {"file_id": "doc-1", "file_unique_id": "u-doc-1", "file_name": "invoice.pdf",
                           "mime_type": "application/pdf", "file_size": 52000}}}
            """;

    static final String CHANNEL_POST = """
            {"update_id": 107, "channel_post": {"message_id": 40, "date": 1765000700,
              "chat": {"id": -1009999, "type": "channel", "title": "Menu"},
              "text": "Today's special: plov"}}
            """;

    static final String POLL = """
            {"update_id": 108, "poll": {"id": "1", "question": "?", "options": []}}
            """;

    static JsonNode node(String json) {
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    private Fixtures() {
    }
}
