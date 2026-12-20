CREATE TABLE shop_staff (
    staff_id BIGINT NOT NULL PRIMARY KEY,
    shop_id BIGINT NOT NULL,
    nickname TEXT NOT NULL,
    avatar TEXT NOT NULL,
    employee_number VARCHAR(255) COLLATE utf8mb4_bin NOT NULL,
    phone CHAR(11) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT chk_shop_staff_id CHECK (staff_id > 0),
    CONSTRAINT chk_shop_staff_shop CHECK (shop_id > 0),
    UNIQUE KEY uk_shop_employee (shop_id, employee_number),
    INDEX ix_shop_staff (shop_id, staff_id)
);

CREATE TABLE shop_staff_account (
    staff_id BIGINT NOT NULL PRIMARY KEY,
    username VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    password_hash VARCHAR(60) CHARACTER SET ascii NOT NULL,
    status TINYINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_shop_account_staff FOREIGN KEY (staff_id) REFERENCES shop_staff(staff_id) ON DELETE CASCADE,
    CONSTRAINT chk_shop_account_status CHECK (status IN (0, 1)),
    UNIQUE KEY uk_shop_account_username (username)
);

CREATE TABLE shop_staff_audit (
    id CHAR(36) CHARACTER SET ascii NOT NULL PRIMARY KEY,
    shop_id BIGINT NOT NULL,
    staff_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    action VARCHAR(32) CHARACTER SET ascii NOT NULL,
    content TEXT NOT NULL,
    occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX ix_shop_staff_audit (shop_id, staff_id, occurred_at)
);
