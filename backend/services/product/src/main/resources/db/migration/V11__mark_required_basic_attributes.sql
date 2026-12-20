-- Supplementary marker for the important (*) basic attributes required by §3.4.6.
-- Existing attributes stay optional; searchability does not imply required input.
ALTER TABLE product_platform_attr
    ADD COLUMN required_flag BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT chk_platform_attr_required
        CHECK (required_flag IN (FALSE, TRUE) AND (attr_type = 1 OR required_flag = FALSE));
