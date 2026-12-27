ALTER TABLE media ADD COLUMN viewers TEXT;         -- sorted JSON list of member ids besides the owner; NULL = whole family
ALTER TABLE comments ADD COLUMN voice INTEGER;     -- length in ms; the sound is in R2 at voice/<comment id>
ALTER TABLE albums ADD COLUMN owner_id TEXT REFERENCES members(id);
CREATE TABLE days (
  id TEXT PRIMARY KEY,
  kind TEXT NOT NULL,                              -- birthday | anniversary
  name TEXT NOT NULL,
  date TEXT NOT NULL,                              -- MM-DD
  year INTEGER,                                    -- NULL when not known
  owner_id TEXT NOT NULL REFERENCES members(id)    -- who added it
);
