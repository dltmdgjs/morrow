-- Additive migration only. Apply manually after reviewing existing members.id type and table presence.
-- Keeps daily_missions, reward_events, member progress and existing health records unchanged.
CREATE TABLE daily_mission_sets (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    mission_date DATE NOT NULL,
    generation_status VARCHAR(20) NOT NULL,
    generation_source VARCHAR(20),
    attempt_token VARCHAR(36),
    claimed_at TIMESTAMP(6) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    generated_at TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_mission_set_member_date UNIQUE (member_id, mission_date),
    CONSTRAINT fk_mission_set_member FOREIGN KEY (member_id) REFERENCES members (id)
) ENGINE=InnoDB;

CREATE TABLE daily_mission_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    mission_set_id BIGINT NOT NULL,
    slot INTEGER NOT NULL,
    kind VARCHAR(20) NOT NULL,
    category VARCHAR(20) NOT NULL,
    action_code VARCHAR(64) NOT NULL,
    target_value DECIMAL(8,2) NOT NULL,
    target_unit VARCHAR(20) NOT NULL,
    title VARCHAR(80) NOT NULL,
    description VARCHAR(300) NOT NULL,
    reason VARCHAR(300) NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    completed_at TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_mission_item_set_slot UNIQUE (mission_set_id, slot),
    CONSTRAINT uk_mission_item_set_action UNIQUE (mission_set_id, action_code),
    CONSTRAINT fk_mission_item_set FOREIGN KEY (mission_set_id) REFERENCES daily_mission_sets (id),
    CONSTRAINT ck_mission_item_slot CHECK (slot BETWEEN 0 AND 4),
    CONSTRAINT ck_mission_item_kind CHECK (kind IN ('BASIC','PERSONAL')),
    CONSTRAINT ck_mission_item_category CHECK (category IN ('NUTRITION','ACTIVITY','HYDRATION','RECOVERY')),
    CONSTRAINT ck_mission_item_target CHECK (target_value > 0 AND target_value <= 1000),
    CONSTRAINT ck_mission_item_status CHECK (status IN ('ACTIVE','COMPLETED','EXPIRED'))
) ENGINE=InnoDB;
