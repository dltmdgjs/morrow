-- MANUAL, DESTRUCTIVE DATA CLEANUP. Never loaded by Spring or Hibernate.
-- Requires an explicitly selected development database, stopped legacy writers,
-- a verified recoverable backup, and a caller-owned transaction (autoCommit=false).
-- Verify every affected table uses InnoDB and the live foreign keys match the reviewed schema.
-- Before starting that transaction, create a CONNECTION-LOCAL temporary table:
--   CREATE TEMPORARY TABLE retired_community_group_post_ids (post_id BIGINT PRIMARY KEY);
--   INSERT INTO retired_community_group_post_ids SELECT DISTINCT post_id FROM community_group_posts;
-- Keep the same connection. Inspect all affected counts before running this file.
-- The caller must ROLLBACK on any error and verify protected data before COMMIT.
-- No COMMIT, DROP, TRUNCATE, foreign-key disabling, original-health-record deletion,
-- personal-plan deletion, import-receipt deletion, or schema change occurs here.
-- Each statement references the temporary ID table at most once (MySQL error 1137).
-- https://dev.mysql.com/doc/mysql-reslimits-excerpt/8.0/en/known-issues.html

DELETE FROM community_reports
WHERE post_id IN (SELECT post_id FROM retired_community_group_post_ids);
DELETE FROM community_reports
WHERE comment_id IN (SELECT id FROM community_comments WHERE post_id IN (SELECT post_id FROM retired_community_group_post_ids));

-- Numeric IDs overlap across post/profile/alias namespaces. Never delete FOLLOW/BLOCK.
DELETE FROM community_relations
WHERE relation_kind IN ('CHEER','SAVE','HIDE_POST') AND target_id IN (SELECT post_id FROM retired_community_group_post_ids);
DELETE FROM community_relations
WHERE relation_kind = 'HIDE_ANON' AND target_id IN (SELECT id FROM community_anonymous_aliases WHERE post_id IN (SELECT post_id FROM retired_community_group_post_ids));

DELETE FROM community_comment_identities
WHERE comment_id IN (SELECT id FROM community_comments WHERE post_id IN (SELECT post_id FROM retired_community_group_post_ids));
DELETE FROM community_post_identities WHERE post_id IN (SELECT post_id FROM retired_community_group_post_ids);
DELETE FROM community_images WHERE post_id IN (SELECT post_id FROM retired_community_group_post_ids);
DELETE FROM community_comments WHERE post_id IN (SELECT post_id FROM retired_community_group_post_ids);
DELETE FROM community_anonymous_aliases WHERE post_id IN (SELECT post_id FROM retired_community_group_post_ids);
DELETE FROM community_group_posts;
DELETE FROM community_posts WHERE id IN (SELECT post_id FROM retired_community_group_post_ids);
DELETE FROM community_group_memberships;
DELETE FROM community_groups;
DELETE FROM community_challenge_participations;
DELETE FROM community_topic_preferences;
