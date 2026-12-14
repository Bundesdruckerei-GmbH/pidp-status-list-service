ALTER TABLE IF EXISTS lists ADD COLUMN IF NOT EXISTS expiration TIMESTAMP WITH TIME ZONE;
CREATE INDEX IF NOT EXISTS lists_expiration_idx ON lists (expiration);

UPDATE lists SET expiration = now() + INTERVAL '65 days' WHERE expiration IS NULL;
