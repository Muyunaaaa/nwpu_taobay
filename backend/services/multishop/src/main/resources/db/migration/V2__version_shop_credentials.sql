ALTER TABLE shop_staff_account
    ADD COLUMN credential_version BIGINT NOT NULL DEFAULT 1,
    ADD CONSTRAINT chk_shop_credential_version CHECK (credential_version > 0);
