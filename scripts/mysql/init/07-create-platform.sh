#!/usr/bin/env bash
(
  set -eu
  if [[ -z "${PLATFORM_DB_PASSWORD:-}" ]]; then
    exit 0
  fi
  if [[ ! "$PLATFORM_DB_PASSWORD" =~ ^[A-Za-z0-9]{24,}$ ]]; then
    echo "PLATFORM_DB_PASSWORD must be at least 24 alphanumeric characters." >&2
    exit 1
  fi

  MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<SQL
CREATE DATABASE IF NOT EXISTS taobay_platform CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'platform_app'@'%' IDENTIFIED BY '${PLATFORM_DB_PASSWORD}';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON \`taobay\_platform\`.* TO 'platform_app'@'%';
SQL
)
