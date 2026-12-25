CREATE TABLE platform_staff_cleanup_outbox (
    staff_id BIGINT NOT NULL PRIMARY KEY CHECK (staff_id > 0),
    operator_id BIGINT NOT NULL CHECK (operator_id > 0),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
