CREATE TABLE likes (
  media_id TEXT NOT NULL REFERENCES media(id) ON DELETE CASCADE,
  member_id TEXT NOT NULL REFERENCES members(id),
  created_at INTEGER NOT NULL,
  PRIMARY KEY (media_id, member_id)
);
CREATE TABLE comments (
  id TEXT PRIMARY KEY,
  media_id TEXT NOT NULL REFERENCES media(id) ON DELETE CASCADE,
  member_id TEXT NOT NULL REFERENCES members(id),
  text TEXT NOT NULL,
  created_at INTEGER NOT NULL
);
CREATE INDEX comments_media ON comments(media_id, created_at);
CREATE INDEX comments_time ON comments(created_at);
CREATE INDEX likes_time ON likes(created_at);
CREATE INDEX media_uploaded ON media(uploaded_at);
