-- Manual, additive migration only. Do not execute automatically or change existing members/password rows.
-- Confirm members.id is a signed BIGINT and that this table does not already exist before applying.
CREATE TABLE member_social_identities (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    provider VARCHAR(20) NOT NULL,
    provider_subject VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    local_password_auth_disabled BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (id),
    CONSTRAINT uk_social_provider_subject UNIQUE (provider, provider_subject),
    CONSTRAINT uk_social_member_provider UNIQUE (member_id, provider),
    CONSTRAINT fk_social_identity_member FOREIGN KEY (member_id) REFERENCES members (id)
) ENGINE=InnoDB;
