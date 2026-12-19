-- Platform attribute names are not required to be unique by requirements §3.5.4.
CREATE TABLE product_platform_attr (
    attr_id BIGINT NOT NULL PRIMARY KEY CHECK (attr_id > 0),
    name VARCHAR(20) NOT NULL,
    description VARCHAR(30) NOT NULL DEFAULT '',
    attr_type TINYINT NOT NULL DEFAULT 1 CHECK (attr_type IN (0, 1)),
    search_type TINYINT NOT NULL DEFAULT 0 CHECK (search_type IN (0, 1)),
    values_json JSON NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT chk_platform_attr_name CHECK (CHAR_LENGTH(TRIM(name)) > 0),
    CONSTRAINT chk_platform_attr_values CHECK (JSON_SCHEMA_VALID('{"type":"array","items":{"type":"string","minLength":1,"maxLength":20}}', values_json)),
    CONSTRAINT chk_platform_search_attr_values CHECK (attr_type <> 1 OR search_type <> 1 OR JSON_LENGTH(values_json) > 0)
);

CREATE TABLE product_platform_attr_category (
    attr_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL DEFAULT 0 CHECK (shop_id = 0),
    category_id BIGINT NOT NULL,
    sort_order INT NOT NULL CHECK (sort_order >= 0),
    PRIMARY KEY (attr_id, category_id),
    FOREIGN KEY (attr_id) REFERENCES product_platform_attr(attr_id),
    FOREIGN KEY (shop_id, category_id) REFERENCES product_category(shop_id, category_id),
    INDEX ix_platform_attr_category (category_id, attr_id)
);
