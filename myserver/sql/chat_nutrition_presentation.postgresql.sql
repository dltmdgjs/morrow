-- Optional chat GUI snapshot, PostgreSQL. MANUAL / EXPLICIT operator action only.
-- This file is not a startup hook, Flyway migration or Gradle task.
-- Back up the target database and confirm current_database()/current_schema() first.
-- Preflight must return no rows before the ALTER below is applied.
-- If a row exists, inspect its type rather than silently overwriting it.
SELECT column_name, data_type, is_nullable
FROM information_schema.columns
WHERE table_catalog = current_database()
  AND table_schema = current_schema()
  AND table_name = 'chat_messages'
  AND column_name = 'presentation_json';

-- Existing snapshots remain NULL; no application rows are inserted, updated or deleted.
ALTER TABLE chat_messages ADD COLUMN presentation_json TEXT NULL;

-- Expected verification: data_type=text, is_nullable=YES.
-- Application serialization bounds UTF-8 payloads to 24,000 bytes.
-- Deploy ordering for ddl-auto=validate: add column first, then start the new server.
-- ddl-auto=update may add this column on a user-initiated restart; do not set create/create-drop.
-- Rollback: keep the nullable additive column and deploy the previous application version.
-- Do not drop the column: doing so destroys the saved GUI snapshots.
