CREATE TABLE tg_chat (
    id         BIGINT PRIMARY KEY,
    type       VARCHAR(20)  NOT NULL,
    title      VARCHAR(255),
    username   VARCHAR(64),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE tg_user (
    id            BIGINT PRIMARY KEY,
    is_bot        BOOLEAN      NOT NULL DEFAULT FALSE,
    first_name    VARCHAR(255),
    last_name     VARCHAR(255),
    username      VARCHAR(64),
    language_code VARCHAR(16),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Latest known status of each user in each chat (member, administrator, left, kicked, ...).
CREATE TABLE tg_chat_member (
    chat_id    BIGINT      NOT NULL REFERENCES tg_chat (id),
    user_id    BIGINT      NOT NULL REFERENCES tg_user (id),
    status     VARCHAR(20) NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (chat_id, user_id)
);

CREATE TABLE tg_message (
    chat_id              BIGINT      NOT NULL REFERENCES tg_chat (id),
    message_id           BIGINT      NOT NULL,
    from_user_id         BIGINT REFERENCES tg_user (id),
    sent_at              TIMESTAMPTZ NOT NULL,
    edited_at            TIMESTAMPTZ,
    text                 TEXT,
    caption              TEXT,
    reply_to_message_id  BIGINT,
    forward_origin_type  VARCHAR(20),
    forward_from_chat_id BIGINT,
    forward_from_user_id BIGINT,
    forward_date         TIMESTAMPTZ,
    media_group_id       VARCHAR(64),
    raw                  JSONB       NOT NULL,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (chat_id, message_id)
);

CREATE INDEX tg_message_sent_idx ON tg_message (chat_id, sent_at);
CREATE INDEX tg_message_user_idx ON tg_message (from_user_id, sent_at);
CREATE INDEX tg_message_search_idx ON tg_message
    USING gin (to_tsvector('simple', coalesce(text, '') || ' ' || coalesce(caption, '')));

-- Earlier versions of edited messages: nothing a user writes is silently lost.
CREATE TABLE tg_message_edit (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chat_id          BIGINT      NOT NULL,
    message_id       BIGINT      NOT NULL,
    previous_text    TEXT,
    previous_caption TEXT,
    replaced_at      TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (chat_id, message_id) REFERENCES tg_message (chat_id, message_id)
);

CREATE TABLE tg_media (
    chat_id         BIGINT       NOT NULL,
    message_id      BIGINT       NOT NULL,
    file_unique_id  VARCHAR(128) NOT NULL,
    file_id         VARCHAR(255) NOT NULL,
    kind            VARCHAR(20)  NOT NULL,
    file_name       VARCHAR(255),
    mime_type       VARCHAR(100),
    file_size       BIGINT,
    width           INTEGER,
    height          INTEGER,
    duration        INTEGER,
    local_path      VARCHAR(500),
    downloaded_at   TIMESTAMPTZ,
    download_failed BOOLEAN      NOT NULL DEFAULT FALSE,
    download_error  VARCHAR(500),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (chat_id, message_id, file_unique_id),
    FOREIGN KEY (chat_id, message_id) REFERENCES tg_message (chat_id, message_id)
);

CREATE INDEX tg_media_pending_idx ON tg_media (created_at) WHERE local_path IS NULL AND NOT download_failed;

-- Single row holding the last processed update id, saved in the same transaction as the data.
CREATE TABLE bot_state (
    id             INTEGER PRIMARY KEY CHECK (id = 1),
    last_update_id BIGINT      NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO bot_state (id, last_update_id) VALUES (1, 0);

-- Convenient read model for people browsing the archive.
CREATE VIEW v_message AS
SELECT m.chat_id,
       c.title                                               AS chat_title,
       m.message_id,
       m.sent_at,
       m.edited_at,
       m.from_user_id,
       trim(coalesce(u.first_name, '') || ' ' || coalesce(u.last_name, '')) AS author,
       u.username                                            AS author_username,
       coalesce(m.text, m.caption)                           AS body,
       m.reply_to_message_id,
       m.forward_origin_type,
       (SELECT count(*) FROM tg_media f WHERE f.chat_id = m.chat_id AND f.message_id = m.message_id) AS media_count
FROM tg_message m
         JOIN tg_chat c ON c.id = m.chat_id
         LEFT JOIN tg_user u ON u.id = m.from_user_id;
