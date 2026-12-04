#!/usr/bin/env bash
(
  set -eu
  for password in "$USER_DB_PASSWORD" "$AUTH_DB_PASSWORD"; do
    [[ "$password" =~ ^[A-Za-z0-9]{24,}$ ]] || {
      echo "Application passwords must be at least 24 alphanumeric characters." >&2
      exit 1
    }
  done

  MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<SQL
CREATE DATABASE taobay_user CHARACTER SET utf8mb4;
CREATE DATABASE taobay_auth CHARACTER SET utf8mb4;
CREATE USER 'user_app'@'%' IDENTIFIED BY '${USER_DB_PASSWORD}';
CREATE USER 'auth_app'@'%' IDENTIFIED BY '${AUTH_DB_PASSWORD}';
GRANT ALL PRIVILEGES ON \`taobay\_user\`.* TO 'user_app'@'%';
GRANT ALL PRIVILEGES ON \`taobay\_auth\`.* TO 'auth_app'@'%';
SQL
)
