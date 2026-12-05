CREATE TABLE member_account (
    id BIGINT NOT NULL AUTO_INCREMENT,
    phone VARCHAR(11) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    password_hash VARCHAR(60) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    registration_channel VARCHAR(32) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_member_account_phone UNIQUE (phone),
    CONSTRAINT ck_member_account_status CHECK (status IN ('ACTIVE', 'DISABLED'))
);
