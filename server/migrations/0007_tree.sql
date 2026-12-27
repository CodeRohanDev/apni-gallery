-- What a link may do: 'send' photos, or 'read' them for a backup.
ALTER TABLE links ADD COLUMN kind TEXT NOT NULL DEFAULT 'send';
-- The family tree. Everyone in it, also those who never had a phone.
CREATE TABLE tree (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  born INTEGER,                                          -- years; often not known
  died INTEGER,
  member_id TEXT REFERENCES members(id),                 -- when they use the app
  parent1 TEXT REFERENCES tree(id) ON DELETE SET NULL,
  parent2 TEXT REFERENCES tree(id) ON DELETE SET NULL,
  partner TEXT REFERENCES tree(id) ON DELETE SET NULL,   -- kept on both sides
  photo INTEGER NOT NULL DEFAULT 0,                      -- version of their picture; 0 = none
  owner_id TEXT NOT NULL REFERENCES members(id),
  created_at INTEGER NOT NULL
);
