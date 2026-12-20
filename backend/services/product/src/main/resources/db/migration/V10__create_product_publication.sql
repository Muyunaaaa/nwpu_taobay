-- Preserve legacy detail records: new publication data stays NULL until explicitly supplied.
ALTER TABLE product_spu
    MODIFY COLUMN name LONGTEXT NOT NULL,
    MODIFY COLUMN main_image LONGTEXT NULL,
    MODIFY COLUMN description LONGTEXT NOT NULL,
    ADD COLUMN selling_points LONGTEXT NULL,
    ADD COLUMN sort_order INT NULL CHECK (sort_order BETWEEN 0 AND 32767),
    ADD COLUMN brand_id BIGINT NULL,
    ADD COLUMN total_stock BIGINT NULL CHECK (total_stock >= 0),
    ADD COLUMN basic_attributes JSON NULL CHECK (JSON_TYPE(basic_attributes) = 'ARRAY'),
    ADD COLUMN sales_attributes JSON NULL CHECK (JSON_TYPE(sales_attributes) = 'ARRAY'),
    ADD COLUMN created_at TIMESTAMP(6) NULL DEFAULT NULL,
    ADD COLUMN updated_at TIMESTAMP(6) NULL DEFAULT NULL,
    ADD CONSTRAINT fk_product_spu_brand FOREIGN KEY (brand_id) REFERENCES product_brand (brand_id);

ALTER TABLE product_sku
    MODIFY COLUMN price DECIMAL(19, 2) NOT NULL,
    ADD COLUMN price_fen BIGINT NULL CHECK (price_fen > 0),
    ADD COLUMN market_price_fen BIGINT NULL CHECK (market_price_fen >= 0);

-- Attribute IDs come from independent platform and merchant tables; source disambiguates them.
-- Attribute deletion checks this indexed reference table under the shared catalog locks.
CREATE TABLE product_spu_attr_reference (
    spu_id BIGINT NOT NULL,
    attr_id BIGINT NOT NULL CHECK (attr_id > 0),
    attr_source VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL
        CHECK (attr_source IN ('PLATFORM', 'MERCHANT')),
    PRIMARY KEY (spu_id, attr_id, attr_source),
    FOREIGN KEY (spu_id) REFERENCES product_spu (spu_id),
    INDEX ix_product_spu_attr_source (attr_source, attr_id)
);
