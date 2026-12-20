-- Moderation supplements the existing effective published flag; legacy rows are not inferred violations.
ALTER TABLE product_spu
    ADD COLUMN content_revision BIGINT NOT NULL DEFAULT 1 CHECK (content_revision > 0),
    ADD COLUMN moderation_state VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'CLEAR'
        CHECK (moderation_state IN ('CLEAR', 'BLOCKED', 'PENDING')),
    ADD COLUMN violation_reason VARCHAR(1000) NULL,
    ADD COLUMN application_no BIGINT NOT NULL DEFAULT 0 CHECK (application_no >= 0),
    ADD COLUMN submitted_revision BIGINT NULL CHECK (submitted_revision > 0),
    ADD COLUMN application_text VARCHAR(1000) NULL,
    ADD COLUMN review_decision VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL
        CHECK (review_decision IN ('APPROVED', 'REJECTED')),
    ADD COLUMN review_note VARCHAR(1000) NULL,
    ADD COLUMN requested_at DATETIME(6) NULL,
    ADD COLUMN reviewed_at DATETIME(6) NULL,
    ADD CONSTRAINT chk_product_moderation_publication CHECK (moderation_state='CLEAR' OR published=FALSE),
    ADD CONSTRAINT chk_product_violation_reason CHECK (moderation_state='CLEAR' OR
        (violation_reason IS NOT NULL AND CHAR_LENGTH(TRIM(violation_reason)) > 0)),
    ADD CONSTRAINT chk_product_pending_application CHECK (moderation_state<>'PENDING' OR
        (application_no>0 AND submitted_revision IS NOT NULL AND application_text IS NOT NULL
         AND CHAR_LENGTH(TRIM(application_text))>0));
