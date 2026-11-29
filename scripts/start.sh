#!/bin/sh
set -eu

# 生产镜像不允许无密码 Redis；本地 `make dev` 走 dev.sh，不走这个脚本。
if [ "${NODE_ENV:-production}" = "production" ] && [ -z "${REDIS_PASSWORD:-}" ]; then
  echo "REDIS_PASSWORD is required in production" >&2
  exit 1
fi

# Redis 配置：有密码时启用 requirepass，没有密码时保持本地开发行为。
if [ -n "${REDIS_PASSWORD:-}" ]; then
  printf 'requirepass %s\ndir /data\nsave 60 1000\n' "$REDIS_PASSWORD" > /etc/redis.conf
  export REDIS_URL="redis://:${REDIS_PASSWORD}@127.0.0.1:6379"
else
  printf 'dir /data\nsave 60 1000\n' > /etc/redis.conf
  export REDIS_URL="redis://127.0.0.1:6379"
fi

export PORT="${PORT:-3001}"
export NODE_ENV="${NODE_ENV:-production}"

mkdir -p /data /var/log/supervisor

# 交给 supervisord 监督 Redis、后端和静态站；任一进程退出会自动重启。
exec supervisord -c /etc/supervisord.conf
