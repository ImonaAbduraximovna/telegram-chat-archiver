package uz.imona.tgarchive;

import static org.assertj.core.api.Assertions.assertThat;
import static uz.imona.tgarchive.Fixtures.node;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class UpdateParserTest {

    private final UpdateParser parser = new UpdateParser();

    @Test
    void textMessageWithReply() {
        ParsedUpdate u = parser.parse(node(Fixtures.TEXT_REPLY));

        assertThat(u.updateId()).isEqualTo(101);
        assertThat(u.chat().id()).isEqualTo(-1001234);
        assertThat(u.chat().title()).isEqualTo("Cafe orders");
        assertThat(u.users()).singleElement().satisfies(user -> {
            assertThat(user.username()).isEqualTo("ali_v");
            assertThat(user.languageCode()).isEqualTo("uz");
        });
        assertThat(u.message().text()).isEqualTo("Two lattes please");
        assertThat(u.message().replyToMessageId()).isEqualTo(3L);
        assertThat(u.message().sentAt()).isEqualTo(Instant.ofEpochSecond(1765000000));
        assertThat(u.message().editedAt()).isNull();
        // The writer is recorded as "seen" in the chat, without a status of their own.
        assertThat(u.memberChanges()).singleElement().satisfies(c -> {
            assertThat(c.userId()).isEqualTo(7);
            assertThat(c.status()).isNull();
        });
    }

    @Test
    void photoKeepsTheLargestSizeAndForwardOrigin() {
        ParsedUpdate u = parser.parse(node(Fixtures.PHOTO_FORWARD));

        assertThat(u.media()).singleElement().satisfies(m -> {
            assertThat(m.kind()).isEqualTo("photo");
            assertThat(m.fileId()).isEqualTo("large");
            assertThat(m.width()).isEqualTo(1280);
        });
        assertThat(u.message().caption()).isEqualTo("New menu");
        assertThat(u.message().forwardOriginType()).isEqualTo("channel");
        assertThat(u.message().forwardFromChatId()).isEqualTo(-1009999L);
    }

    @Test
    void editCarriesTheEditTime() {
        ParsedUpdate u = parser.parse(node(Fixtures.EDITED));

        assertThat(u.message().messageId()).isEqualTo(5);
        assertThat(u.message().editedAt()).isEqualTo(Instant.ofEpochSecond(1765000300));
        assertThat(u.message().text()).isEqualTo("Three lattes please");
    }

    @Test
    void joinsAndKicksBecomeMemberChanges() {
        ParsedUpdate joined = parser.parse(node(Fixtures.JOINED));
        assertThat(joined.memberChanges()).singleElement().satisfies(c -> {
            assertThat(c.userId()).isEqualTo(8);
            assertThat(c.status()).isEqualTo("member");
        });

        ParsedUpdate kicked = parser.parse(node(Fixtures.KICKED));
        assertThat(kicked.message()).isNull();
        assertThat(kicked.memberChanges()).singleElement().satisfies(c -> {
            assertThat(c.userId()).isEqualTo(8);
            assertThat(c.status()).isEqualTo("kicked");
        });
        assertThat(kicked.users()).extracting(ParsedUpdate.User::id).containsExactly(8L, 1L);
    }

    @Test
    void documentsKeepNameAndType() {
        ParsedUpdate u = parser.parse(node(Fixtures.DOCUMENT));

        assertThat(u.media()).singleElement().satisfies(m -> {
            assertThat(m.kind()).isEqualTo("document");
            assertThat(m.fileName()).isEqualTo("invoice.pdf");
            assertThat(m.mimeType()).isEqualTo("application/pdf");
            assertThat(m.fileSize()).isEqualTo(52000L);
        });
    }

    @Test
    void channelPostsHaveNoAuthorOrMembership() {
        ParsedUpdate u = parser.parse(node(Fixtures.CHANNEL_POST));

        assertThat(u.chat().type()).isEqualTo("channel");
        assertThat(u.message().fromUserId()).isNull();
        assertThat(u.users()).isEmpty();
        assertThat(u.memberChanges()).isEmpty();
    }

    @Test
    void unsupportedUpdatesStillAdvanceTheOffset() {
        ParsedUpdate u = parser.parse(node(Fixtures.POLL));

        assertThat(u.isEmpty()).isTrue();
        assertThat(u.updateId()).isEqualTo(108);
    }
}
