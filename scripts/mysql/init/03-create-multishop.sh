#!/usr/bin/env bash
(
  set -eu
  if [[ -z "${MULTISHOP_DB_PASSWORD:-}" ]]; then
    exit 0
  fi
  if [[ ! "$MULTISHOP_DB_PASSWORD" =~ ^[A-Za-z0-9]{24,}$ ]]; then
    echo "MULTISHOP_DB_PASSWORD must be at least 24 alphanumeric characters." >&2
    exit 1
  fi

  MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<SQL
CREATE DATABASE IF NOT EXISTS taobay_multishop CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'multishop_app'@'%' IDENTIFIED BY '${MULTISHOP_DB_PASSWORD}';
GRANT ALL PRIVILEGES ON \`taobay\_multishop\`.* TO 'multishop_app'@'%';
SQL
)
