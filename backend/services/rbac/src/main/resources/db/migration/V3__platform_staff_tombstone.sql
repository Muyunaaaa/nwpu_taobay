CREATE TABLE platform_staff_tombstone (
    staff_id BIGINT NOT NULL PRIMARY KEY,
    CONSTRAINT chk_platform_tombstone_staff CHECK (staff_id > 0)
);
