-- Everyday questions answered straight from the archive.

-- Last 50 messages in a chat, newest first
SELECT sent_at, author, body, media_count
FROM v_message
WHERE chat_id = :chat_id
ORDER BY sent_at DESC
LIMIT 50;

-- Search all chats for a word or phrase
SELECT chat_title, sent_at, author, body
FROM v_message
WHERE to_tsvector('simple', coalesce(body, '')) @@ plainto_tsquery('simple', :words)
ORDER BY sent_at DESC;

-- Most active members this month
SELECT u.id, trim(coalesce(u.first_name, '') || ' ' || coalesce(u.last_name, '')) AS name, count(*) AS messages
FROM tg_message m
         JOIN tg_user u ON u.id = m.from_user_id
WHERE m.chat_id = :chat_id
  AND m.sent_at >= date_trunc('month', now())
GROUP BY u.id, name
ORDER BY messages DESC
LIMIT 20;

-- Who is in the group right now
SELECT u.id, u.username, u.first_name, cm.status, cm.changed_at
FROM tg_chat_member cm
         JOIN tg_user u ON u.id = cm.user_id
WHERE cm.chat_id = :chat_id
  AND cm.status IN ('creator', 'administrator', 'member', 'restricted')
ORDER BY u.first_name;

-- What a message said before it was edited
SELECT replaced_at, previous_text, previous_caption
FROM tg_message_edit
WHERE chat_id = :chat_id AND message_id = :message_id
ORDER BY replaced_at;

-- Files received per type, and where they are stored
SELECT kind, count(*) AS files, sum(file_size) AS bytes, count(local_path) AS downloaded
FROM tg_media
GROUP BY kind
ORDER BY files DESC;
