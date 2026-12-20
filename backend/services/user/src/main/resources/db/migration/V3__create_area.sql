CREATE TABLE area (
    id BIGINT NOT NULL,
    parent_id BIGINT NULL,
    area_code CHAR(6) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(64) NOT NULL,
    area_level TINYINT NOT NULL,
    parent_level TINYINT GENERATED ALWAYS AS (area_level - 1) STORED,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'ACTIVE',
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_area_code (area_code),
    UNIQUE KEY uk_area_id_level (id, area_level),
    CONSTRAINT fk_area_parent FOREIGN KEY (parent_id, parent_level) REFERENCES area (id, area_level),
    CONSTRAINT ck_area_level CHECK (area_level BETWEEN 1 AND 3 AND (area_level = 1) = (parent_id IS NULL)),
    CONSTRAINT ck_area_code CHECK (area_code REGEXP '^[1-9][0-9]{5}$'),
    CONSTRAINT ck_area_name CHECK (CHAR_LENGTH(TRIM(name)) > 0),
    CONSTRAINT ck_area_status CHECK (status IN ('ACTIVE', 'UNSUPPORTED', 'DISABLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
