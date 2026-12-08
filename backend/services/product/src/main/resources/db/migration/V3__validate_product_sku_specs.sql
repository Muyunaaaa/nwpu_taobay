ALTER TABLE product_sku
    ADD CONSTRAINT chk_product_sku_spec_strings CHECK (
        JSON_SCHEMA_VALID('{"type":"object","additionalProperties":{"type":"string"}}', specs)
    );
