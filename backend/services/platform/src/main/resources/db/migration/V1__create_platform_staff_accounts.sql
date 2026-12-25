CREATE TABLE platform_staff (
    staff_id BIGINT NOT NULL PRIMARY KEY,
    nickname LONGTEXT NOT NULL,
    avatar TEXT NOT NULL,
    employee_number VARCHAR(255) COLLATE utf8mb4_bin NULL,
    phone TEXT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT chk_platform_staff_id CHECK (staff_id > 0),
    UNIQUE KEY uk_platform_employee (employee_number)
);

CREATE TABLE platform_staff_account (
    staff_id BIGINT NOT NULL PRIMARY KEY,
    username VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    password_hash VARCHAR(60) CHARACTER SET ascii NOT NULL,
    status TINYINT NOT NULL DEFAULT 1,
    credential_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_platform_account_staff FOREIGN KEY (staff_id) REFERENCES platform_staff(staff_id) ON DELETE CASCADE,
    CONSTRAINT chk_platform_account_status CHECK (status IN (0, 1)),
    CONSTRAINT chk_platform_credential_version CHECK (credential_version > 0),
    UNIQUE KEY uk_platform_username (username)
);

CREATE TABLE platform_staff_audit (
    id CHAR(36) CHARACTER SET ascii NOT NULL PRIMARY KEY,
    staff_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    action VARCHAR(32) CHARACTER SET ascii NOT NULL,
    content TEXT NOT NULL,
    occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX ix_platform_staff_audit (staff_id, occurred_at)
);
