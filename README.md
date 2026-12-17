# Telegram Chat Archiver

[![CI](https://github.com/ImonaAbduraximovna/telegram-chat-archiver/actions/workflows/ci.yml/badge.svg)](https://github.com/ImonaAbduraximovna/telegram-chat-archiver/actions/workflows/ci.yml)

A Telegram bot that keeps a live, searchable copy of your group chats in PostgreSQL: every message, edit, user, membership change and file, written the moment it arrives.

Java 21 · Telegram Bot API · PostgreSQL · Flyway · HikariCP · Testcontainers

> Portfolio project. Add the bot to a group, and from then on the archive fills itself.

## What gets stored

| Table | Contents |
|---|---|
| `tg_chat` | Groups, supergroups, channels and private chats the bot is in |
| `tg_user` | Everyone who wrote, joined or was mentioned in a membership change |
| `tg_chat_member` | Each user's latest status per chat: member, administrator, left, kicked |
| `tg_message` | Text, caption, author, time, reply, forward origin, album id, plus the raw JSON |
| `tg_message_edit` | Earlier versions of edited messages |
| `tg_media` | Photos (largest size), documents, video, audio, voice, video notes, GIFs, stickers, with the local file path once downloaded |
| `v_message` | Ready-to-read view: chat title, author name, body, media count |

[`queries.sql`](queries.sql) has everyday queries: recent messages, full-text search, most active members, current members, edit history and storage usage.

## How it works

```
Telegram ──getUpdates (long poll)──▶ Archiver ──▶ UpdateParser ──▶ ArchiveStore ──▶ PostgreSQL
                                                                         │
                                                       tg_media rows ◀───┘
                                                             │
                              MediaDownloader (background) ──┴──▶ getFile ──▶ media/<chat>/<message>_<id>.<ext>
```

**Nothing lost, nothing doubled.** Each update is stored in the same transaction as the new polling offset. If the process dies between two updates, it restarts at exactly the next one. All writes are upserts, so a redelivered update changes nothing.

**Edits never erase history.** An edit overwrites the message text only if it is newer than what is stored, and the previous text goes to `tg_message_edit` first. A late redelivery of the original cannot undo an edit.

**Membership is precise.** Joins, leaves, kicks and promotions come from Telegram's own events. Seeing someone write only records them as present; it never overrides a status Telegram reported.

**Downloads never slow down capture.** Files are fetched by a separate worker from a queue in the database. Files over the Bot API's 20 MB limit are marked and skipped; network errors are retried later.

**Polite to Telegram.** Flood-control replies (`429` with `retry_after`) are waited out, network failures back off exponentially, and the bot token never appears in logs or error messages.

## Run it

1. Create a bot with [@BotFather](https://t.me/BotFather) and copy the token.
2. In @BotFather, turn **Group Privacy off** (`/setprivacy` → Disable), otherwise the bot only sees commands.
3. Add the bot to your group and make it an **admin**, so Telegram also sends join, leave and kick events.
4. Start it:

```bash
echo "BOT_TOKEN=123456:ABC..." > .env
docker compose up -d --build
```

Configuration (environment variables):

| Variable | Default | |
|---|---|---|
| `BOT_TOKEN` | required | From @BotFather |
| `DB_URL` | `jdbc:postgresql://localhost:5432/tgarchive` | Any reachable PostgreSQL, e.g. a managed cloud database |
| `DB_USER`, `DB_PASSWORD` | `tgarchive` | |
| `DOWNLOAD_MEDIA` | `true` | Set `false` to store file ids only |
| `MEDIA_DIR` | `media` | Where downloaded files go |

Telegram bots receive only messages sent after they join. Importing older history needs a user-account (MTProto) client and is a separate step.

## Tests

```bash
mvn verify
```

- `UpdateParserTest`: text, replies, photos (largest size kept), documents, forwards, edits, joins, kicks, channel posts and unsupported updates.
- `TelegramClientTest`: runs against a local stand-in for the Bot API: offsets, flood-control retry, errors without the token, atomic downloads.
- `ArchiveStoreTest`: real PostgreSQL 16 in Docker: idempotent replays, edit history, membership rules, the download queue and full-text search.

## Project layout

```
src/main/java/uz/imona/tgarchive
├── Main.java             wiring, migrations, shutdown
├── Archiver.java         long-poll loop with backoff
├── TelegramClient.java   Bot API calls and file downloads
├── UpdateParser.java     update JSON → rows
├── ArchiveStore.java     transactional upserts, offset, download queue
└── MediaDownloader.java  background file downloads
src/main/resources/db/migration/V1__schema.sql
```
