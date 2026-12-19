#!/usr/bin/env bash
(
  set -eu
  if [[ -z "${RBAC_DB_PASSWORD:-}" ]]; then exit 0; fi
  [[ "$RBAC_DB_PASSWORD" =~ ^[A-Za-z0-9]{24,}$ ]] || {
    echo "RBAC password must be at least 24 alphanumeric characters." >&2
    exit 1
  }
  MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<SQL
CREATE DATABASE IF NOT EXISTS taobay_rbac CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'rbac_app'@'%' IDENTIFIED BY '${RBAC_DB_PASSWORD}';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON taobay_rbac.* TO 'rbac_app'@'%';
SET @seed_sql = IF(EXISTS(SELECT 1 FROM information_schema.tables
    WHERE table_schema = 'taobay_rbac' AND table_name = 'merchant_role'),
    'SELECT GREATEST(COALESCE(MAX(role_id), 0) + 1, 2000000) INTO @role_max FROM taobay_rbac.merchant_role',
    'SET @role_max = 2000000');
PREPARE seed FROM @seed_sql;
EXECUTE seed;
DEALLOCATE PREPARE seed;
INSERT INTO taobay_leaf.leaf_alloc (biz_tag, max_id, step, description)
    VALUES ('rbac_role', @role_max, 1000, 'Taobay merchant role IDs')
    ON DUPLICATE KEY UPDATE max_id = GREATEST(max_id, @role_max);
SQL
)
