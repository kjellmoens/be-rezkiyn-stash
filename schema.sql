-- The database schema of Stash, for SQLite.
--
-- This file is for reading.
-- Stash makes these tables itself at the first start, in src/main/java/be/rezkiyn/stash/Database.java.
-- A test (StashTest.schemaFileIsTheSchemaOfTheDatabase) fails when this file and the code differ.
--
-- To make an empty database by hand: sqlite3 stash.db < schema.sql
-- All times are seconds since 1970 (Unix time).

PRAGMA journal_mode=WAL;
PRAGMA foreign_keys=ON;

-- Settings of the whole Stash, one text per name.
-- "models" is the list of services and models under Tools.
CREATE TABLE IF NOT EXISTS settings (
  name TEXT PRIMARY KEY,
  value TEXT NOT NULL
);

-- The users.
-- password: the hash of the password; empty: the user has no password.
-- token: the API token of the user.
-- admin: 1 for an administrator.
-- facets: the user's list for the tagger, one "tag: what belongs to it" per line; empty: no tags by itself.
-- llm_*: the user's own model for the tags; empty: the model of the server.
CREATE TABLE IF NOT EXISTS users (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL UNIQUE,
  password TEXT NOT NULL DEFAULT '',
  token TEXT NOT NULL UNIQUE,
  admin INTEGER NOT NULL DEFAULT 0,
  facets TEXT NOT NULL DEFAULT '',
  llm_provider TEXT NOT NULL DEFAULT '',
  llm_url TEXT NOT NULL DEFAULT '',
  llm_key TEXT NOT NULL DEFAULT '',
  llm_model TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL
);

-- The saved links, one row per link of a user.
-- content: the article as HTML, for reading.
-- body: the article as plain text, for the search.
-- status: 'unread' or 'archived'.
-- fetch_state: 'pending' until Stash has downloaded the page, then 'ok', 'failed' or 'dead' (the page is gone).
-- fetch_error: why the download failed.
-- auto_tag: the tag the tagger gave the link. NULL: not asked yet. '': asked, nothing fits.
CREATE TABLE IF NOT EXISTS items (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id INTEGER NOT NULL,
  url TEXT NOT NULL,
  title TEXT NOT NULL DEFAULT '',
  excerpt TEXT NOT NULL DEFAULT '',
  site TEXT NOT NULL DEFAULT '',
  author TEXT NOT NULL DEFAULT '',
  image TEXT NOT NULL DEFAULT '',
  content TEXT NOT NULL DEFAULT '',
  body TEXT NOT NULL DEFAULT '',
  word_count INTEGER NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'unread',
  favorite INTEGER NOT NULL DEFAULT 0,
  added_at INTEGER NOT NULL,
  fetch_state TEXT NOT NULL DEFAULT 'pending',
  fetch_error TEXT NOT NULL DEFAULT '',
  auto_tag TEXT,
  UNIQUE (user_id, url)
);

-- The tags of a link.
CREATE TABLE IF NOT EXISTS tags (
  item_id INTEGER NOT NULL REFERENCES items(id) ON DELETE CASCADE,
  tag TEXT NOT NULL,
  PRIMARY KEY (item_id, tag)
);

-- The logins of the web page: one row per browser that is logged in.
CREATE TABLE IF NOT EXISTS sessions (
  token TEXT PRIMARY KEY,
  created_at INTEGER NOT NULL,
  user_id INTEGER NOT NULL DEFAULT 1
);

-- The full-text search index; its rowid is the id of the link in items.
CREATE VIRTUAL TABLE IF NOT EXISTS items_fts USING fts5(title, url, tags, body, tokenize='unicode61 remove_diacritics 2');

CREATE INDEX IF NOT EXISTS tags_tag ON tags(tag);
CREATE INDEX IF NOT EXISTS items_user_added ON items(user_id, added_at);
