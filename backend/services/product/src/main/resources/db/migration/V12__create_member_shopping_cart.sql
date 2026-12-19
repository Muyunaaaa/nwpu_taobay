-- Cart identity is local persistence; product/SKU deletion must retain invalid cart entries.
CREATE TABLE product_member_cart_lock (
    member_id BIGINT NOT NULL PRIMARY KEY CHECK (member_id > 0)
);

CREATE TABLE product_member_cart_item (
    cart_item_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    member_id BIGINT NOT NULL CHECK (member_id > 0),
    spu_id BIGINT NOT NULL CHECK (spu_id > 0),
    sku_id BIGINT NOT NULL CHECK (sku_id > 0),
    shop_id BIGINT NULL CHECK (shop_id > 0),
    name_snapshot LONGTEXT NOT NULL,
    main_image_snapshot LONGTEXT NULL,
    specs_snapshot JSON NOT NULL CHECK (JSON_TYPE(specs_snapshot) = 'OBJECT'),
    quantity INT NOT NULL CHECK (quantity > 0),
    delivery_method VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL
        CHECK (delivery_method IN ('EXPRESS', 'LOCAL', 'PICKUP')),
    selected BOOLEAN NOT NULL DEFAULT TRUE CHECK (selected IN (FALSE, TRUE)),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uq_product_cart_member_sku (member_id, sku_id),
    INDEX ix_product_cart_member_item (member_id, cart_item_id)
);

-- Durable ADD receipts survive item/product deletion; no product or cart-item foreign keys.
CREATE TABLE product_member_cart_request (
    member_id BIGINT NOT NULL CHECK (member_id > 0),
    request_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_payload JSON NOT NULL CHECK (JSON_TYPE(request_payload) = 'OBJECT'),
    response_json JSON NOT NULL CHECK (JSON_TYPE(response_json) = 'OBJECT'),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (member_id, request_key)
);
