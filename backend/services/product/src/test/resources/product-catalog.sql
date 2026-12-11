INSERT INTO product_spu (spu_id, name, description, main_image, detail_images, thumbnails, published)
VALUES (2001, 'Database T-shirt', 'Cotton', '/products/2001/main.jpg',
        JSON_ARRAY('/products/2001/details.jpg'), JSON_ARRAY('/products/2001/thumbnail.jpg'), TRUE),
       (2002, 'Unpublished hoodie', 'Cotton blend', NULL, JSON_ARRAY(), JSON_ARRAY(), FALSE);

INSERT INTO product_sku (sku_id, spu_id, specs, price, available_stock)
VALUES (200102, 2001, JSON_OBJECT('color', 'Black', 'size', 'L'), 59.90, 0),
       (200101, 2001, JSON_OBJECT('color', 'Black', 'size', 'M'), 59.90, 12);
