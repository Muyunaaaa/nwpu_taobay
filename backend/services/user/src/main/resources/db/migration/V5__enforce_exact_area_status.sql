-- ascii_bin ignores trailing spaces during equality checks. Repair existing rows first.
UPDATE area SET status = RTRIM(status)
WHERE CHAR_LENGTH(status) <> CHAR_LENGTH(RTRIM(status));

ALTER TABLE area ADD CONSTRAINT ck_area_status_no_padding
    CHECK (CHAR_LENGTH(status) = CHAR_LENGTH(RTRIM(status)));
