-- available_stock remains the sellable quantity used by details and the cart.
ALTER TABLE product_sku
    ADD COLUMN locked_stock INT NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_sku_locked_stock CHECK (
        locked_stock >= 0 AND available_stock + locked_stock <= 2147483647
    );

-- Keep one immutable item snapshot per order, even after release or product deletion.
CREATE TABLE product_sku_stock_lock (
    order_no VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    member_id BIGINT NOT NULL CHECK (member_id > 0),
    items JSON NOT NULL CHECK (JSON_TYPE(items) = 'ARRAY' AND JSON_LENGTH(items) BETWEEN 1 AND 100),
    status VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL
        CHECK (status IN ('LOCKED', 'CONFIRMED', 'RELEASED', 'EXPIRED')),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    expires_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    INDEX ix_stock_lock_member (member_id, created_at, order_no),
    INDEX ix_stock_lock_expiry (status, expires_at, order_no)
);
