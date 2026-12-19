CREATE TABLE product_category (
    category_id BIGINT NOT NULL PRIMARY KEY CHECK (category_id > 0),
    shop_id BIGINT NOT NULL CHECK (shop_id >= 0),
    parent_id BIGINT NULL,
    name VARCHAR(255) NOT NULL,
    image VARCHAR(2048) NOT NULL,
    icon VARCHAR(2048) NOT NULL DEFAULT '',
    sort_order INT NOT NULL DEFAULT 1 CHECK (sort_order >= 0),
    status TINYINT NOT NULL DEFAULT 1 CHECK (status IN (0, 1)),
    level INT NOT NULL CHECK (level >= 0),
    path JSON NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (shop_id, category_id),
    FOREIGN KEY (shop_id, parent_id) REFERENCES product_category (shop_id, category_id),
    CONSTRAINT chk_product_category_path CHECK (
        JSON_SCHEMA_VALID('{"type":"array","minItems":1,"items":{"type":"string","pattern":"^[1-9][0-9]*$"}}', path)
    ),
    CONSTRAINT chk_platform_category_depth CHECK (shop_id <> 0 OR level <= 2),
    INDEX product_category_parent_order (shop_id, parent_id, sort_order, category_id),
    INDEX product_category_status (shop_id, status, category_id)
);
