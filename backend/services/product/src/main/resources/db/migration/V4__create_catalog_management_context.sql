-- Legacy public-detail records retain NULL ownership until explicitly migrated by an operator.
ALTER TABLE product_spu
    ADD COLUMN shop_id BIGINT NULL CHECK (shop_id > 0),
    ADD COLUMN platform_category_id BIGINT NULL CHECK (platform_category_id > 0),
    ADD COLUMN shop_category_id BIGINT NULL CHECK (shop_category_id > 0),
    ADD INDEX product_spu_shop_category (shop_id, shop_category_id),
    ADD INDEX product_spu_platform_category (platform_category_id);

CREATE TABLE product_catalog_lock (
    shop_id BIGINT NOT NULL PRIMARY KEY CHECK (shop_id >= 0)
);

CREATE TABLE product_catalog_audit (
    audit_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    staff_id BIGINT NOT NULL CHECK (staff_id > 0),
    shop_id BIGINT NOT NULL CHECK (shop_id >= 0),
    action VARCHAR(64) NOT NULL,
    target_id BIGINT NOT NULL CHECK (target_id > 0),
    detail JSON NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX product_catalog_audit_shop_time (shop_id, created_at)
);
