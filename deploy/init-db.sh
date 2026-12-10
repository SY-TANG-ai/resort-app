#!/usr/bin/env bash
# ECS 上初始化 MySQL（cloud 的 spring.sql.init.mode=never，建表与 seed 只在这里做一次）。
# 用法： sudo DB_NAME=resort DB_USER=resort DB_PASSWORD=*** SQL_DIR=/opt/resort/sql ./deploy/init-db.sh
# 只要 schema 会重复执行（IF NOT EXISTS）；seed 会先按外键逆序 DELETE 再 INSERT，可重跑。
set -euo pipefail

DB_NAME="${DB_NAME:-resort}"
DB_USER="${DB_USER:-resort}"
DB_PASSWORD="${DB_PASSWORD:?必须通过环境变量给 DB_PASSWORD}"
SQL_DIR="${SQL_DIR:-$(dirname "$0")/../sql}"

if [ ! -f "$SQL_DIR/schema.sql" ] || [ ! -f "$SQL_DIR/seed.sql" ] || [ ! -f "$SQL_DIR/indexes.sql" ]; then
  echo "[db] 找不到 $SQL_DIR/schema.sql、seed.sql 或 indexes.sql" >&2
  exit 1
fi

echo "[db] 建库 $DB_NAME（若不存在）"
mysql -u root <<SQL
CREATE DATABASE IF NOT EXISTS ${DB_NAME} DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
CREATE USER IF NOT EXISTS '${DB_USER}'@'%' IDENTIFIED BY '${DB_PASSWORD}';
GRANT ALL PRIVILEGES ON ${DB_NAME}.* TO '${DB_USER}'@'%';
FLUSH PRIVILEGES;
SQL

echo "[db] 建表 schema.sql"
mysql -u root "$DB_NAME" < "$SQL_DIR/schema.sql"

echo "[db] 建索引 indexes.sql（--force：MySQL 8 的 CREATE INDEX 无 IF NOT EXISTS，重复执行的报错可忽略）"
mysql -u root --force "$DB_NAME" < "$SQL_DIR/indexes.sql"

echo "[db] 灌入 seed.sql（冻结 seed，ID 不许改）"
mysql -u root "$DB_NAME" < "$SQL_DIR/seed.sql"
mysql -u root "$DB_NAME" < "$SQL_DIR/backfill-room-type-rates.sql"

echo "[db] 完成。应用侧 DB_URL=jdbc:mysql://127.0.0.1:3306/${DB_NAME}?serverTimezone=Asia/Shanghai"
