CREATE TABLE member_login_audit (
    id CHAR(36) CHARACTER SET ascii NOT NULL PRIMARY KEY,
    member_id BIGINT NOT NULL,
    login_time TIMESTAMP(6) NOT NULL,
    login_channel VARCHAR(16) NOT NULL,
    client_ip VARCHAR(45) NOT NULL,
    device VARCHAR(512) NOT NULL,
    INDEX ix_member_login_time (member_id, login_time)
);
