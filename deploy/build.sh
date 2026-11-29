#!/usr/bin/env bash
# 本机构建 cloud 用的可执行 JAR（阶段 E：构建）。
# 用法： ./deploy/build.sh            # 在 resort-app-v2 根目录执行
set -euo pipefail

cd "$(dirname "$0")/.."

JAR="target/resort-app-1.0.0.jar"

echo "[build] mvn clean package ..."
mvn -q clean package

if [ ! -f "$JAR" ]; then
  echo "[build] 失败：没有产出 $JAR" >&2
  exit 1
fi

echo "[build] 产物：$JAR"
echo "[build] 下一步：把该 JAR 和 deploy/ 一起上传到 ECS，再跑 deploy.sh"
