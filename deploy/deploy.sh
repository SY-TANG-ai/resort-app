#!/usr/bin/env bash
# ECS 上发布新版本（阶段 E：部署与回滚）。
# 用法： sudo ./deploy/deploy.sh /opt/resort/resort-app-1.0.0.jar
# 行为：备份当前 JAR -> 换上新 JAR -> 重启 systemd -> 健康检查；检查失败自动切回并退出非 0。
set -euo pipefail

APP_DIR="${APP_DIR:-/opt/resort}"
APP_JAR="$APP_DIR/resort-app.jar"
PREV_JAR="$APP_DIR/resort-app.jar.prev"
SERVICE="resort-app"
HEALTH_URL="${HEALTH_URL:-http://127.0.0.1:8080/api/rooms/search?checkIn=2026-12-01&checkOut=2026-12-03&roomCount=1}"

NEW_JAR="${1:-}"
if [ -z "$NEW_JAR" ] || [ ! -f "$NEW_JAR" ]; then
  echo "[deploy] 用法：deploy.sh <新 JAR 路径>" >&2
  exit 1
fi

mkdir -p "$APP_DIR" /var/log/resort

# 1) 备份当前版本（用于回滚）
if [ -f "$APP_JAR" ]; then
  echo "[deploy] 备份当前 JAR -> $PREV_JAR"
  cp "$APP_JAR" "$PREV_JAR"
fi

# 2) 换上新版本
echo "[deploy] 安装新 JAR"
cp "$NEW_JAR" "$APP_JAR"

# 3) 重启
echo "[deploy] 重启 $SERVICE"
systemctl restart "$SERVICE"

# 4) 健康检查：等应用起来并返回契约 envelope（最多约 60 秒）
echo "[deploy] 健康检查 $HEALTH_URL"
for i in $(seq 1 30); do
  sleep 2
  if curl -fsS "$HEALTH_URL" | grep -q '"ok"'; then
    echo "[deploy] 成功：应用已就绪（尝试 $i 次）"
    exit 0
  fi
done

# 5) 失败回滚
echo "[deploy] 健康检查失败，回滚到上一版本" >&2
if [ -f "$PREV_JAR" ]; then
  cp "$PREV_JAR" "$APP_JAR"
  systemctl restart "$SERVICE"
  echo "[deploy] 已回滚；查看 /var/log/resort/app.log 定位原因" >&2
else
  echo "[deploy] 没有可回滚的上一版本" >&2
fi
exit 1
