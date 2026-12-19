CREATE TABLE merchant_login_audit (
    id CHAR(36) CHARACTER SET ascii NOT NULL PRIMARY KEY,
    staff_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    credential_version BIGINT NOT NULL,
    login_time TIMESTAMP(6) NOT NULL,
    client_ip VARCHAR(45) NOT NULL,
    device VARCHAR(512) NOT NULL,
    INDEX ix_merchant_login_time (shop_id, staff_id, login_time)
);
