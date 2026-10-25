-- Additive community phases 2/3. Apply only after explicit backup/schema validation.
-- No existing tables or records are altered. No auto-run and no IF NOT EXISTS masking conflicts.
-- MySQL DDL auto-commits: rollback means running the prior application, not dropping user data.
CREATE TABLE community_topic_preferences (
  id BIGINT NOT NULL AUTO_INCREMENT,
  member_id BIGINT NOT NULL,
  selected_topics VARCHAR(100) NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_topics_member UNIQUE (member_id),
  CONSTRAINT fk_community_topics_member FOREIGN KEY (member_id) REFERENCES members(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_challenge_participations (
  id BIGINT NOT NULL AUTO_INCREMENT,
  member_id BIGINT NOT NULL,
  challenge_code VARCHAR(40) NOT NULL,
  week_start DATE NOT NULL,
  active BIT(1) NOT NULL,
  joined_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_challenge_member_week UNIQUE (member_id,challenge_code,week_start),
  INDEX idx_community_challenge_week (challenge_code,week_start,active),
  CONSTRAINT fk_community_challenge_member FOREIGN KEY (member_id) REFERENCES members(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_groups (
  id BIGINT NOT NULL AUTO_INCREMENT,
  owner_id BIGINT NOT NULL,
  name VARCHAR(40) NOT NULL,
  description VARCHAR(300) NOT NULL,
  topic VARCHAR(24) NOT NULL,
  closed BIT(1) NOT NULL,
  client_request_id VARCHAR(36) NOT NULL,
  request_fingerprint VARCHAR(64) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_group_request UNIQUE (owner_id,client_request_id),
  INDEX idx_community_group_topic (closed,topic,id),
  INDEX idx_community_group_owner (owner_id,closed,id),
  CONSTRAINT fk_community_group_owner FOREIGN KEY (owner_id) REFERENCES community_profiles(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_group_memberships (
  id BIGINT NOT NULL AUTO_INCREMENT,
  group_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  active BIT(1) NOT NULL,
  joined_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_group_member UNIQUE (group_id,member_id),
  INDEX idx_community_group_member_active (member_id,active,id),
  CONSTRAINT fk_community_group_member_group FOREIGN KEY (group_id) REFERENCES community_groups(id),
  CONSTRAINT fk_community_group_member_member FOREIGN KEY (member_id) REFERENCES members(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_group_posts (
  id BIGINT NOT NULL AUTO_INCREMENT,
  group_id BIGINT NOT NULL,
  post_id BIGINT NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_group_post UNIQUE (post_id),
  INDEX idx_community_group_post_page (group_id,post_id),
  CONSTRAINT fk_community_group_post_group FOREIGN KEY (group_id) REFERENCES community_groups(id),
  CONSTRAINT fk_community_group_post_post FOREIGN KEY (post_id) REFERENCES community_posts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
