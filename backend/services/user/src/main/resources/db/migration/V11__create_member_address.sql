CREATE TABLE member_address (
    id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    recipient VARCHAR(64) NOT NULL,
    phone VARCHAR(32) NOT NULL,
    district_id BIGINT NOT NULL,
    district_level TINYINT GENERATED ALWAYS AS (3) STORED,
    detail VARCHAR(255) NOT NULL,
    PRIMARY KEY (id),
    KEY ix_address_member_id (member_id, id),
    CONSTRAINT fk_address_member FOREIGN KEY (member_id) REFERENCES member_account (id),
    CONSTRAINT fk_address_district FOREIGN KEY (district_id, district_level) REFERENCES area (id, area_level),
    CONSTRAINT ck_address_id CHECK (id > 0),
    CONSTRAINT ck_address_recipient CHECK (recipient REGEXP '[^[:space:][:cntrl:][:Cf:]]'),
    CONSTRAINT ck_address_phone CHECK (phone REGEXP '[^[:space:][:cntrl:][:Cf:]]'),
    CONSTRAINT ck_address_detail CHECK (detail REGEXP '[^[:space:][:cntrl:][:Cf:]]')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
