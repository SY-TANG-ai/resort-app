#!/usr/bin/env bash
# 回滚到上一个版本（deploy.sh 健康检查失败时也会自动做这一步）。
# 用法： sudo ./deploy/rollback.sh
set -euo pipefail

APP_DIR="${APP_DIR:-/opt/resort}"
APP_JAR="$APP_DIR/resort-app.jar"
PREV_JAR="$APP_DIR/resort-app.jar.prev"
SERVICE="resort-app"

if [ ! -f "$PREV_JAR" ]; then
  echo "[rollback] 没有备份 $PREV_JAR，无法回滚" >&2
  exit 1
fi

cp "$APP_JAR" "$APP_DIR/resort-app.jar.failed" 2>/dev/null || true
cp "$PREV_JAR" "$APP_JAR"
systemctl restart "$SERVICE"
echo "[rollback] 已切回上一版本并重启 $SERVICE；失败版本留在 $APP_DIR/resort-app.jar.failed"
