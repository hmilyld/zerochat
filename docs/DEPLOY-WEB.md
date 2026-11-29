# 部署 Web 端

Web 端由三部分组成：静态前端（容器内 5173）、Express/WS 后端（3001）和 Redis（6379）。**生产环境必须由反向代理把同域的 `/api` 与 `/ws` 转发到后端**；只暴露 5173 时，前端请求 `/api` 会命中静态站的 SPA fallback。

## 1. 拓扑

```text
浏览器 ──https/wss──▶ nginx :443（TLS 终止）
                         ├── /        → 127.0.0.1:5173（静态站）
                         ├── /api/    → 127.0.0.1:3001（HTTP API）
                         └── /ws      → 127.0.0.1:3001（WebSocket）
```

`docker-compose.yml` 默认把 3001、5173、6379 绑定在 `127.0.0.1`，不直接暴露公网。

## 2. 启动

```bash
cp .env.example .env
# 编辑 .env，至少设置 REDIS_PASSWORD
make up
docker compose ps
```

`.env` 关键项：

```dotenv
REDIS_PASSWORD=change-me
CORS_ORIGIN=https://chat.example.com
TRUST_PROXY=1
```

- `TRUST_PROXY=1`：让限流读取 `X-Forwarded-For`。只有确认请求一定经过可信反代时才开启。
- `CORS_ORIGIN`：同域反代时浏览器不会触发跨域；如前后端分域部署，设为前端实际 origin。

## 3. nginx 示例

```nginx
upstream zerochat_web {
    server 127.0.0.1:5173;
}

upstream zerochat_api {
    server 127.0.0.1:3001;
}

server {
    listen 443 ssl http2;
    server_name chat.example.com;

    # API 允许 5 MiB 密文；留出 JSON 与编码开销。
    client_max_body_size 6m;

    ssl_certificate     /etc/letsencrypt/live/chat.example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/chat.example.com/privkey.pem;

    add_header X-Content-Type-Options nosniff always;
    add_header X-Frame-Options DENY always;
    add_header Referrer-Policy no-referrer always;
    add_header Content-Security-Policy "default-src 'self'; img-src 'self' blob: data:; style-src 'self' 'unsafe-inline'; script-src 'self'; worker-src 'self' blob:; connect-src 'self' wss:;" always;

    location /api/ {
        proxy_pass http://zerochat_api;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

    location = /health {
        proxy_pass http://zerochat_api;
        proxy_set_header Host $host;
    }

    location /ws {
        proxy_pass http://zerochat_api;
        proxy_http_version 1.1;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection "upgrade";
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_read_timeout 3600s;
    }

    location / {
        proxy_pass http://zerochat_web;
        proxy_set_header Host $host;
    }
}
```

## 4. 验证

```bash
curl -fsS https://chat.example.com/health
curl -fsS http://127.0.0.1:3001/health
docker compose ps
```

完整链路验收：

1. 打开首页，创建一次性消息并读取一次，刷新后应显示已销毁。
2. 创建房间，第二个浏览器/设备加入，双方能收发消息。
3. 第三个连接加入应被拒绝（房间已满）。
4. 退出房间后，另一方看到对端断开，房间销毁。

## 5. 升级与回滚

```bash
# 当前可用的旧镜像（拆分前）
APP_TAG=v0.5.5 docker compose pull
APP_TAG=v0.5.5 docker compose up -d

# 拆分后的 Web 发布
APP_TAG=web-v<semver> docker compose pull
APP_TAG=web-v<semver> docker compose up -d

# 回滚到上一个标签
APP_TAG=<previous-tag> docker compose up -d
```

拆分前发布的 `v0.5.x` Web 镜像仍然可用；下一次 Web 发布开始使用 `web-v*`。

Redis 数据只保存短期密文，升级不需要迁移；回滚镜像即可。
