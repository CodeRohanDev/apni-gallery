-- A web address that lets a browser send photos as one member, and nothing else.
CREATE TABLE links (
  token_hash TEXT PRIMARY KEY,
  member_id TEXT NOT NULL REFERENCES members(id),
  expires_at INTEGER NOT NULL
);
