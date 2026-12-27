-- Many families on one server. Everything from before belongs to 'home', which stays the only family on a self-hosted server.
CREATE TABLE families (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  limit_gb REAL,                     -- NULL = STORAGE_LIMIT_GB
  created_at INTEGER NOT NULL
);
INSERT INTO families(id,name,created_at) VALUES('home','Family',0);
-- A row that forgets its family lands in 'home', which has nobody in it where families sign up with Google.
ALTER TABLE members ADD COLUMN family_id TEXT NOT NULL DEFAULT 'home';
ALTER TABLE invites ADD COLUMN family_id TEXT NOT NULL DEFAULT 'home';
ALTER TABLE albums ADD COLUMN family_id TEXT NOT NULL DEFAULT 'home';
ALTER TABLE media ADD COLUMN family_id TEXT NOT NULL DEFAULT 'home';
ALTER TABLE days ADD COLUMN family_id TEXT NOT NULL DEFAULT 'home';
ALTER TABLE tree ADD COLUMN family_id TEXT NOT NULL DEFAULT 'home';
ALTER TABLE members ADD COLUMN google_id TEXT; -- the account's permanent number, never the email
CREATE UNIQUE INDEX members_google ON members(google_id);
CREATE INDEX members_family ON members(family_id);
CREATE INDEX albums_family ON albums(family_id);
CREATE INDEX days_family ON days(family_id);
CREATE INDEX tree_family ON tree(family_id);
CREATE INDEX media_family ON media(family_id, taken_at DESC, id DESC);
DROP INDEX media_timeline;
