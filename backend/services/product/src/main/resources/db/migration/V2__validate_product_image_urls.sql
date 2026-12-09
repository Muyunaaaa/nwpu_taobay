ALTER TABLE product_spu
    ADD CONSTRAINT chk_product_spu_detail_image_strings CHECK (
        JSON_SCHEMA_VALID('{"type":"array","items":{"type":"string"}}', detail_images)
    ),
    ADD CONSTRAINT chk_product_spu_thumbnail_strings CHECK (
        JSON_SCHEMA_VALID('{"type":"array","items":{"type":"string"}}', thumbnails)
    );
