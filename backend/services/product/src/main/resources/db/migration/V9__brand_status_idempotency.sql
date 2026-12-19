-- Preserve successful toggle responses independently of later brand edits/deletion.
CREATE TABLE product_brand_status_request (
    staff_id BIGINT NOT NULL CHECK (staff_id > 0),
    request_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    brand_id BIGINT NOT NULL CHECK (brand_id > 0),
    response_json JSON NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (staff_id, request_key)
);
