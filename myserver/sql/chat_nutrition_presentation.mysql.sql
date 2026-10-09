-- Optional chat GUI snapshot, MySQL. MANUAL / EXPLICIT operator action only.
-- This file is not a startup hook, Flyway migration or Gradle task.
-- Back up the target database and confirm the active datasource/schema first.
-- Preflight must return no rows before the ALTER below is applied.
-- If a row exists, inspect its type rather than silently overwriting it.
SELECT COLUMN_NAME, DATA_TYPE, IS_NULLABLE
FROM INFORMATION_SCHEMA.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'chat_messages'
  AND COLUMN_NAME = 'presentation_json';

-- Existing snapshots remain NULL; no application rows are inserted, updated or deleted.
ALTER TABLE chat_messages ADD COLUMN presentation_json TEXT NULL;

-- Expected verification: DATA_TYPE=text, IS_NULLABLE=YES.
-- Application serialization bounds UTF-8 payloads to 24,000 bytes.
-- Deploy ordering for ddl-auto=validate: add column first, then start the new server.
-- ddl-auto=update may add this column on a user-initiated restart; do not set create/create-drop.
-- Rollback: keep the nullable additive column and deploy the previous application version.
-- Do not drop the column: doing so destroys the saved GUI snapshots.
