-- Merchant sales attributes are independent of the platform's basic-attribute catalog.
CREATE TABLE product_shop_attr (
    attr_id BIGINT NOT NULL PRIMARY KEY,
    shop_id BIGINT NOT NULL,
    name VARCHAR(20) COLLATE utf8mb4_0900_bin NOT NULL,
    description VARCHAR(30) NOT NULL,
    values_json JSON NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT chk_shop_attr_id CHECK (attr_id > 0 AND shop_id > 0),
    CONSTRAINT chk_shop_attr_name CHECK (CHAR_LENGTH(name) BETWEEN 1 AND 20 AND CHAR_LENGTH(TRIM(name)) > 0),
    CONSTRAINT chk_shop_attr_values CHECK (JSON_SCHEMA_VALID('{"type":"array","minItems":1,"items":{"type":"string","minLength":1,"maxLength":20}}', values_json)),
    UNIQUE KEY uk_product_shop_attr_name (shop_id, name),
    INDEX ix_product_shop_attr (shop_id, attr_id)
);
