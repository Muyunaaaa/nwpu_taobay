CREATE TABLE product_brand (
    brand_id BIGINT NOT NULL PRIMARY KEY CHECK (brand_id > 0),
    name LONGTEXT NOT NULL,
    description TEXT NOT NULL,
    logo LONGTEXT NOT NULL,
    first_letter CHAR(1) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sort_order INT NOT NULL DEFAULT 0 CHECK (sort_order >= 0),
    status TINYINT NOT NULL DEFAULT 1 CHECK (status IN (0, 1)),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT chk_brand_first_letter CHECK (REGEXP_LIKE(first_letter, '^[A-Z]$', 'c')),
    CONSTRAINT chk_brand_description CHECK (CHAR_LENGTH(description) <= 30),
    INDEX product_brand_order (sort_order, brand_id)
);
CREATE TABLE product_brand_category (
    brand_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL DEFAULT 0 CHECK (shop_id = 0),
    category_id BIGINT NOT NULL,
    PRIMARY KEY (brand_id, category_id),
    FOREIGN KEY (brand_id) REFERENCES product_brand(brand_id),
    FOREIGN KEY (shop_id, category_id) REFERENCES product_category(shop_id, category_id),
    INDEX product_brand_category_lookup (category_id, brand_id)
);
