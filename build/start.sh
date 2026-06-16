#!/bin/bash
set -e

cd "$(dirname "$0")"

# 检查 .env 文件
if [ ! -f .env ]; then
  echo "错误: .env 文件不存在，请先创建并填入配置"
  exit 1
fi

IMAGE_NAME="ocr-enhance:latest"
CONTAINER_NAME="ocr-enhance"
PORT=8787

# ==================== docker compose ====================
has_compose=false
if command -v docker-compose &> /dev/null; then
  has_compose=true
elif docker compose version &> /dev/null; then
  has_compose=true
fi

if $has_compose; then
  echo "使用 docker-compose 启动..."
  if command -v docker-compose &> /dev/null; then
    docker-compose up -d --build
  else
    docker compose up -d --build
  fi
  echo "容器已启动，访问 http://localhost:$PORT"
  echo "查看日志: docker logs -f $CONTAINER_NAME"
  exit 0
fi

# ==================== 无 docker-compose：纯 docker ====================
echo "未检测到 docker-compose，使用 docker 原生命令..."

echo "构建镜像 $IMAGE_NAME ..."
docker build -t "$IMAGE_NAME" .

if docker ps -a --format '{{.Names}}' | grep -q "^${CONTAINER_NAME}$"; then
  echo "移除旧容器..."
  docker stop "$CONTAINER_NAME" 2>/dev/null || true
  docker rm "$CONTAINER_NAME" 2>/dev/null || true
fi

echo "启动容器..."
mkdir -p logs

docker run -d \
  --name "$CONTAINER_NAME" \
  -p "$PORT:$PORT" \
  --env-file .env \
  -v "$(pwd)/logs:/app/logs" \
  --restart unless-stopped \
  "$IMAGE_NAME"

echo "容器已启动，访问 http://localhost:$PORT"
echo "查看日志: docker logs -f $CONTAINER_NAME"
