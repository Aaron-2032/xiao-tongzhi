CREATE TABLE IF NOT EXISTS devices (
  id TEXT PRIMARY KEY, name TEXT NOT NULL, token_hash TEXT NOT NULL UNIQUE,
  fcm_token TEXT, created_at INTEGER NOT NULL, last_seen INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS pair_codes (
  code_hash TEXT PRIMARY KEY, expires_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS pair_failures (at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS senders (
  token_hash TEXT PRIMARY KEY, name TEXT NOT NULL, category TEXT NOT NULL, created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS notices (
  id TEXT PRIMARY KEY, category TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL DEFAULT '',
  link TEXT, source TEXT, created_at INTEGER NOT NULL, read_at INTEGER, done_at INTEGER,
  push_state TEXT NOT NULL DEFAULT 'pending', push_attempts INTEGER NOT NULL DEFAULT 0, push_error TEXT
);
CREATE INDEX IF NOT EXISTS notices_created ON notices(created_at DESC);
CREATE INDEX IF NOT EXISTS notices_push ON notices(push_state, created_at);
CREATE TABLE IF NOT EXISTS reminders (
  id TEXT PRIMARY KEY, title TEXT NOT NULL, body TEXT NOT NULL DEFAULT '', due_at INTEGER NOT NULL,
  repeat TEXT NOT NULL DEFAULT 'none', status TEXT NOT NULL DEFAULT 'pending',
  created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS reminders_due ON reminders(status, due_at);
CREATE TABLE IF NOT EXISTS kv (k TEXT PRIMARY KEY, v TEXT NOT NULL, expires_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS watch (
  key TEXT PRIMARY KEY, title TEXT NOT NULL, since INTEGER NOT NULL,
  sent_at INTEGER NOT NULL, sent INTEGER NOT NULL, misses INTEGER NOT NULL
);
