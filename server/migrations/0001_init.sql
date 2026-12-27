CREATE TABLE members (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  is_admin INTEGER NOT NULL DEFAULT 0,
  token_hash TEXT UNIQUE,            -- NULL once removed
  created_at INTEGER NOT NULL
);
CREATE TABLE invites (
  code_hash TEXT PRIMARY KEY,
  member_id TEXT REFERENCES members(id), -- set: sign an existing member in on a new phone
  is_admin INTEGER NOT NULL DEFAULT 0,
  expires_at INTEGER NOT NULL
);
CREATE TABLE albums (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  created_at INTEGER NOT NULL
);
CREATE TABLE media (
  id TEXT PRIMARY KEY,
  owner_id TEXT NOT NULL REFERENCES members(id),
  album_id TEXT REFERENCES albums(id) ON DELETE SET NULL,
  sha256 TEXT NOT NULL,
  name TEXT NOT NULL,
  mime TEXT NOT NULL,
  size INTEGER NOT NULL,
  width INTEGER NOT NULL DEFAULT 0,
  height INTEGER NOT NULL DEFAULT 0,
  duration INTEGER NOT NULL DEFAULT 0, -- ms
  taken_at INTEGER NOT NULL,           -- ms
  created_at INTEGER NOT NULL,
  upload_id TEXT,                      -- R2 multipart id while uploading
  uploaded_at INTEGER,                 -- NULL until complete
  deleted_at INTEGER                   -- in trash; purged after 30 days
);
CREATE INDEX media_timeline ON media(taken_at DESC, id DESC);
CREATE INDEX media_hash ON media(sha256);
CREATE TABLE parts (
  media_id TEXT NOT NULL REFERENCES media(id) ON DELETE CASCADE,
  n INTEGER NOT NULL,
  etag TEXT NOT NULL,
  PRIMARY KEY (media_id, n)
);
