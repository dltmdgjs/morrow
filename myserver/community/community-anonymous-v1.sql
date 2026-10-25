-- Reviewed, manual-only additive migration for MySQL 8.0+.
-- Stop the old server first and back up the database. The deployment runner MUST
-- verify that ALL THREE destination tables are absent before executing any DDL.
-- No IF NOT EXISTS: a partial/unknown prior application must fail closed.
-- Exactly three CREATE TABLE statements and one alias INSERT; no original row updates.
-- DDL auto-commits. Do not drop user data or roll back to an anonymity-unaware server:
-- that server would disclose profile IDs for anonymous content. Retain read masking.

CREATE TABLE community_post_identities (
  post_id BIGINT NOT NULL,
  anonymous BIT(1) NOT NULL,
  PRIMARY KEY (post_id),
  CONSTRAINT fk_community_post_identity_post FOREIGN KEY (post_id) REFERENCES community_posts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_comment_identities (
  comment_id BIGINT NOT NULL,
  anonymous BIT(1) NOT NULL,
  PRIMARY KEY (comment_id),
  CONSTRAINT fk_community_comment_identity_comment FOREIGN KEY (comment_id) REFERENCES community_comments(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_anonymous_aliases (
  id BIGINT NOT NULL AUTO_INCREMENT,
  post_id BIGINT NOT NULL,
  author_id BIGINT NOT NULL,
  anonymous_number INT NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_alias_author UNIQUE (post_id,author_id),
  CONSTRAINT uk_community_alias_number UNIQUE (post_id,anonymous_number),
  CONSTRAINT fk_community_alias_post FOREIGN KEY (post_id) REFERENCES community_posts(id),
  CONSTRAINT fk_community_alias_author FOREIGN KEY (author_id) REFERENCES community_profiles(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Include ACTIVE/HIDDEN/DELETED comments and posts, so hiding/deletion never
-- changes another participant's alias. Identity sidecars intentionally stay empty:
-- absence means anonymous. created_at ties are resolved by durable comment ID.
INSERT INTO community_anonymous_aliases (post_id,author_id,anonymous_number)
SELECT post_id,author_id,
       ROW_NUMBER() OVER (PARTITION BY post_id ORDER BY first_created_at,first_comment_id)
FROM (
  SELECT post_id,author_id,created_at AS first_created_at,id AS first_comment_id,
         ROW_NUMBER() OVER (PARTITION BY post_id,author_id ORDER BY created_at,id) AS participant_row
  FROM community_comments
) AS first_participations
WHERE participant_row=1;
