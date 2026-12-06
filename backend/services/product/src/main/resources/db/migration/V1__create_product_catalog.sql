CREATE TABLE product_spu (
    spu_id BIGINT NOT NULL PRIMARY KEY CHECK (spu_id > 0),
    name VARCHAR(200) NOT NULL,
    description TEXT NOT NULL,
    main_image VARCHAR(2048),
    detail_images JSON NOT NULL CHECK (JSON_TYPE(detail_images) = 'ARRAY'),
    thumbnails JSON NOT NULL CHECK (JSON_TYPE(thumbnails) = 'ARRAY'),
    published BOOLEAN NOT NULL DEFAULT FALSE CHECK (published IN (FALSE, TRUE))
);

CREATE TABLE product_sku (
    sku_id BIGINT NOT NULL PRIMARY KEY CHECK (sku_id > 0),
    spu_id BIGINT NOT NULL,
    specs JSON NOT NULL CHECK (JSON_TYPE(specs) = 'OBJECT'),
    price DECIMAL(12, 2) NOT NULL CHECK (price >= 0),
    available_stock INT NOT NULL CHECK (available_stock >= 0),
    FOREIGN KEY (spu_id) REFERENCES product_spu (spu_id),
    INDEX product_sku_spu_id (spu_id, sku_id)
);
