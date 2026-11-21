-- Boolean flags are mapped as Java primitives, so a NULL row would fail to load.
-- Backfill the historical NULLs (the columns were created with a DEFAULT but no NOT NULL),
-- then enforce the constraint the entities already assume.

UPDATE users        SET active   = true  WHERE active   IS NULL;
UPDATE boards       SET archived = false WHERE archived IS NULL;
UPDATE comments     SET edited   = false WHERE edited   IS NULL;

ALTER TABLE users    ALTER COLUMN active   SET DEFAULT true;
ALTER TABLE users    ALTER COLUMN active   SET NOT NULL;

ALTER TABLE boards   ALTER COLUMN archived SET DEFAULT false;
ALTER TABLE boards   ALTER COLUMN archived SET NOT NULL;

ALTER TABLE comments ALTER COLUMN edited   SET DEFAULT false;
ALTER TABLE comments ALTER COLUMN edited   SET NOT NULL;

-- Optimistic-locking columns: a NULL version makes Hibernate treat a loaded row as transient.
UPDATE boards      SET version = 0 WHERE version IS NULL;
UPDATE board_lists SET version = 0 WHERE version IS NULL;
UPDATE cards       SET version = 0 WHERE version IS NULL;
UPDATE comments    SET version = 0 WHERE version IS NULL;

ALTER TABLE boards      ALTER COLUMN version SET NOT NULL;
ALTER TABLE board_lists ALTER COLUMN version SET NOT NULL;
ALTER TABLE cards       ALTER COLUMN version SET NOT NULL;
ALTER TABLE comments    ALTER COLUMN version SET NOT NULL;

-- board_members.created_at was the only timestamp column without a time zone.
ALTER TABLE board_members
    ALTER COLUMN created_at TYPE TIMESTAMP WITH TIME ZONE;
