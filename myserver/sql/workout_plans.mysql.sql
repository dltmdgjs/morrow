-- Manual, additive migration only. Never run automatically against a user's database.
-- Back up the target database and verify the schema/database selected by the server first.
-- Requires InnoDB and members.id as signed BIGINT. MySQL 8.0.16+ enforces the CHECK clauses.
-- Verify both tables are absent, including tables already created by Hibernate ddl-auto=update.
-- CREATE intentionally has no IF NOT EXISTS: a conflicting existing schema must not be ignored.
-- Instant values use microsecond precision; use a consistent UTC JDBC/session configuration.
-- MySQL DDL implicitly commits. A failed second CREATE may leave the first table present:
-- inspect the actual schema before retrying instead of executing this script repeatedly.
-- Rollback of the application: deploy the prior app/server version while retaining these tables
-- and all new plan data. Existing members, chat, health records, and mission tables are unchanged.
-- A saved source message/catalog ID and a completed exercise record ID are durable snapshots,
-- NOT foreign keys. Deleting their original rows must not erase plans or make items record twice.

CREATE TABLE workout_plans (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    plan_date DATE NOT NULL,
    source_message_id BIGINT NOT NULL,
    title VARCHAR(100) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_workout_plan_member_date_source UNIQUE (member_id, plan_date, source_message_id),
    INDEX idx_workout_plan_member_date (member_id, plan_date),
    CONSTRAINT fk_workout_plan_member FOREIGN KEY (member_id) REFERENCES members (id),
    CONSTRAINT ck_workout_plan_source CHECK (source_message_id > 0)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4;

CREATE TABLE workout_plan_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    plan_id BIGINT NOT NULL,
    item_slot INTEGER NOT NULL,
    exercise_master_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    duration_minutes INTEGER NOT NULL,
    reason VARCHAR(200) NOT NULL,
    completed BOOLEAN NOT NULL,
    exercise_record_id BIGINT,
    calories_burned INTEGER,
    completed_at TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_workout_item_plan_slot UNIQUE (plan_id, item_slot),
    CONSTRAINT uk_workout_item_record UNIQUE (exercise_record_id),
    INDEX idx_workout_item_plan (plan_id, item_slot),
    CONSTRAINT fk_workout_item_plan FOREIGN KEY (plan_id) REFERENCES workout_plans (id),
    CONSTRAINT ck_workout_item_slot CHECK (item_slot BETWEEN 0 AND 4),
    CONSTRAINT ck_workout_item_master CHECK (exercise_master_id > 0),
    CONSTRAINT ck_workout_item_duration CHECK (duration_minutes BETWEEN 1 AND 180),
    CONSTRAINT ck_workout_item_completion CHECK (
        (completed = FALSE AND exercise_record_id IS NULL AND calories_burned IS NULL AND completed_at IS NULL)
        OR (completed = TRUE AND exercise_record_id IS NOT NULL AND exercise_record_id > 0
            AND calories_burned IS NOT NULL AND calories_burned >= 0 AND completed_at IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4;

-- The service validates 1..5 distinct catalog exercises and total time <=240 minutes per plan.
-- These cross-row limits remain service invariants; no trigger or existing-table alteration is added.
-- Nullable UNIQUE exercise_record_id intentionally allows many unchecked items with NULL IDs.
