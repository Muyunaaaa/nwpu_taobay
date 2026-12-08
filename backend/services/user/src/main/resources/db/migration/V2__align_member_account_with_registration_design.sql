ALTER TABLE member_account
    MODIFY COLUMN id BIGINT NOT NULL,
    ADD COLUMN membership_level VARCHAR(32) NOT NULL DEFAULT 'ORDINARY',
    ADD COLUMN points BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_member_account_points CHECK (points >= 0);
