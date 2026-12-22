#!/usr/bin/env bash
(
  set -eu
  # The base deployment does not require Leaf. Enable it with the registration override.
  if [[ -z "${LEAF_DB_PASSWORD:-}" ]]; then exit 0; fi
  [[ "$LEAF_DB_PASSWORD" =~ ^[A-Za-z0-9]{24,}$ ]] || {
    echo "Leaf password must be at least 24 alphanumeric characters." >&2
    exit 1
  }
  MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<SQL
CREATE DATABASE IF NOT EXISTS taobay_leaf CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'leaf_app'@'%' IDENTIFIED BY '${LEAF_DB_PASSWORD}';
CREATE TABLE IF NOT EXISTS taobay_leaf.leaf_alloc (
    biz_tag VARCHAR(128) NOT NULL PRIMARY KEY,
    max_id BIGINT NOT NULL DEFAULT 1,
    step INT NOT NULL,
    description VARCHAR(256),
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);
-- Preserve the upstream schema and seed above existing member IDs when first enabling Leaf.
SET @seed_sql = IF(EXISTS(SELECT 1 FROM information_schema.tables
    WHERE table_schema = 'taobay_user' AND table_name = 'member_account'),
    'SELECT GREATEST(COALESCE(MAX(id), 0) + 1, 1000000) INTO @member_max FROM taobay_user.member_account',
    'SET @member_max = 1000000');
PREPARE seed FROM @seed_sql;
EXECUTE seed;
DEALLOCATE PREPARE seed;
INSERT IGNORE INTO taobay_leaf.leaf_alloc (biz_tag, max_id, step, description)
    VALUES ('member', @member_max, 1000, 'Taobay member IDs');
-- A separate segment keeps shipping addresses independent from member registration.
SET @address_sql = IF(EXISTS(SELECT 1 FROM information_schema.tables
    WHERE table_schema = 'taobay_user' AND table_name = 'member_address'),
    'SELECT GREATEST(COALESCE(MAX(id), 0) + 1, 1000000) INTO @address_max FROM taobay_user.member_address',
    'SET @address_max = 1000000');
PREPARE address_seed FROM @address_sql;
EXECUTE address_seed;
DEALLOCATE PREPARE address_seed;
INSERT INTO taobay_leaf.leaf_alloc (biz_tag, max_id, step, description)
    VALUES ('member_address', @address_max, 1000, 'Taobay shipping address IDs')
    ON DUPLICATE KEY UPDATE max_id = GREATEST(max_id, @address_max);
GRANT SELECT, UPDATE ON \`taobay_leaf\`.leaf_alloc TO 'leaf_app'@'%';
SQL
)
