-- Community v1: additive tables only. No existing member/health/chat/workout table is altered.
-- Apply explicitly after backup and schema review; never run automatically on application startup.
-- InnoDB DDL is not transactionally reversible in MySQL. Re-running must be preceded by schema validation.

CREATE TABLE community_profiles (
  id BIGINT NOT NULL AUTO_INCREMENT,
  member_id BIGINT NOT NULL,
  nickname VARCHAR(24) NOT NULL,
  nickname_key VARCHAR(48) NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_profile_member UNIQUE (member_id),
  CONSTRAINT uk_community_profile_nickname UNIQUE (nickname_key),
  CONSTRAINT fk_community_profile_member FOREIGN KEY (member_id) REFERENCES members(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_posts (
  id BIGINT NOT NULL AUTO_INCREMENT,
  author_id BIGINT NOT NULL,
  category VARCHAR(20) NOT NULL,
  post_text VARCHAR(2000) NOT NULL,
  record_snapshot TEXT NULL,
  image_available BIT(1) NOT NULL,
  post_status VARCHAR(16) NOT NULL,
  client_request_id VARCHAR(36) NOT NULL,
  request_fingerprint VARCHAR(64) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_post_request UNIQUE (author_id,client_request_id),
  INDEX idx_community_post_feed (post_status,id),
  INDEX idx_community_post_author (author_id,id),
  CONSTRAINT fk_community_post_author FOREIGN KEY (author_id) REFERENCES community_profiles(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_images (
  id BIGINT NOT NULL AUTO_INCREMENT,
  post_id BIGINT NOT NULL,
  image_bytes LONGBLOB NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_image_post UNIQUE (post_id),
  CONSTRAINT fk_community_image_post FOREIGN KEY (post_id) REFERENCES community_posts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_relations (
  id BIGINT NOT NULL AUTO_INCREMENT,
  member_id BIGINT NOT NULL,
  relation_kind VARCHAR(12) NOT NULL,
  target_id BIGINT NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_relation UNIQUE (member_id,relation_kind,target_id),
  INDEX idx_community_relation_target (relation_kind,target_id),
  CONSTRAINT fk_community_relation_member FOREIGN KEY (member_id) REFERENCES members(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_comments (
  id BIGINT NOT NULL AUTO_INCREMENT,
  post_id BIGINT NOT NULL,
  author_id BIGINT NOT NULL,
  comment_text VARCHAR(1000) NOT NULL,
  comment_status VARCHAR(16) NOT NULL,
  client_request_id VARCHAR(36) NOT NULL,
  request_fingerprint VARCHAR(64) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_comment_request UNIQUE (author_id,client_request_id),
  INDEX idx_community_comment_post (post_id,comment_status,id),
  CONSTRAINT fk_community_comment_post FOREIGN KEY (post_id) REFERENCES community_posts(id),
  CONSTRAINT fk_community_comment_author FOREIGN KEY (author_id) REFERENCES community_profiles(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_reports (
  id BIGINT NOT NULL AUTO_INCREMENT,
  reporter_id BIGINT NOT NULL,
  post_id BIGINT NOT NULL,
  comment_id BIGINT NULL,
  target_key VARCHAR(32) NOT NULL,
  reason VARCHAR(24) NOT NULL,
  detail VARCHAR(500) NOT NULL,
  report_status VARCHAR(16) NOT NULL,
  resolution_action VARCHAR(24) NULL,
  created_at DATETIME(6) NOT NULL,
  resolved_at DATETIME(6) NULL,
  resolved_by_member_id BIGINT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_report_target UNIQUE (reporter_id,target_key),
  INDEX idx_community_report_status (report_status,id),
  CONSTRAINT fk_community_report_reporter FOREIGN KEY (reporter_id) REFERENCES community_profiles(id),
  CONSTRAINT fk_community_report_post FOREIGN KEY (post_id) REFERENCES community_posts(id),
  CONSTRAINT fk_community_report_comment FOREIGN KEY (comment_id) REFERENCES community_comments(id),
  CONSTRAINT fk_community_report_moderator FOREIGN KEY (resolved_by_member_id) REFERENCES members(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_workout_plans (
  id BIGINT NOT NULL AUTO_INCREMENT,
  member_id BIGINT NOT NULL,
  source_post_id BIGINT NOT NULL,
  plan_date DATE NOT NULL,
  exercise_master_id BIGINT NOT NULL,
  name VARCHAR(150) NOT NULL,
  duration_minutes INT NOT NULL,
  completed BIT(1) NOT NULL,
  exercise_record_id BIGINT NULL,
  calories_burned INT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_plan_record UNIQUE (exercise_record_id),
  INDEX idx_community_plan_member_date (member_id,plan_date,id),
  CONSTRAINT fk_community_plan_member FOREIGN KEY (member_id) REFERENCES members(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_imports (
  id BIGINT NOT NULL AUTO_INCREMENT,
  member_id BIGINT NOT NULL,
  client_request_id VARCHAR(36) NOT NULL,
  request_fingerprint VARCHAR(64) NOT NULL,
  import_kind VARCHAR(12) NOT NULL,
  result_id BIGINT NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_community_import_request UNIQUE (member_id,client_request_id),
  CONSTRAINT fk_community_import_member FOREIGN KEY (member_id) REFERENCES members(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
