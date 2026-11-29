# 部署 relay

relay 是一个**只依赖 `ws` 的无状态转发进程**，但房间状态全在内存里：

- 不需要 Redis、数据库或磁盘卷；
- **只能跑 1 个副本**，重启或滚动发布等于清空所有正在进行的房间；
- TLS 必须由反向代理终止，relay 自己只说 `http` / `ws`。

本文件只讲 relay。Web 栈（`packages/backend` + `packages/frontend`）继续用根目录的
`Dockerfile` 和 `docker-compose.yml`，两者互不影响。

## 1. 形态

```
手机 ──https/wss──▶ nginx :443（TLS 终止）──▶ relay 127.0.0.1:8080
```

relay 端口默认只绑 `127.0.0.1`，不要直接暴露到公网。客户端内置的地址是
`https://relay.zchat.cc`（release 构建期写死，换域名必须重新打包）。

## 2. 启动

镜像发布在 `ghcr.io/hmilyld/zchat-relay`，标签形如 `relay-v0.5.5`、`sha-<commit>`、
`latest`。普通 master push 只跑测试，不会更新镜像；发布需要推 `relay-v*` tag 或手动运行
`Relay Image`。

在仓库根目录直接拉取运行：

```bash
docker compose -f docker-compose.relay.yml pull
docker compose -f docker-compose.relay.yml up -d
docker compose -f docker-compose.relay.yml ps
curl -s http://127.0.0.1:8080/v1/health
```

`/v1/health` 返回 `{"status":"ok","rooms":0}` 即正常。

需要本地改代码验证时再构建，compose 里保留了 `build:`：

```bash
docker compose -f docker-compose.relay.yml up -d --build
```

镜像本身是多阶段构建：build 阶段安装依赖并编译到 `dist/`，runtime 阶段只带
`dist/` 和 `ws`。升级就是换标签重启，没有需要迁移的数据。

发布新镜像：推 `relay-v*` tag 单独发布（Android 用 `android-v*`，不再和 relay 共用一个 tag）；
也可以在 Actions 里手动运行 `Relay Image`，填写 `relay-v<semver>`（例如 `relay-v0.5.5`）。
普通 master push 不构建镜像。拆分前发布的 `v0.5.x` relay 镜像仍然可用。
仓库是公开的，镜像可以直接匿名拉取。

> 如果构建机走了代理，`docker build` 里的 `npm` / `pnpm` 可能连不上外网。
> 本机验证时用 `docker build --network=host ...` 可以借用宿主机代理；CI 不需要。

## 3. 环境变量

| 变量 | 默认 | 说明 |
|---|---|---|
| `PORT` | `8080`（镜像内） | 监听端口 |
| `TRUST_PROXY` | `1` | 反代后必须为 `1`，否则所有请求都算同一个 IP，限流失效 |
| `WAITING_MS` | `180000` | 等待对方加入的窗口，默认 3 分钟 |
| `GRACE_MS` | `60000`（compose 里设为 `300000`） | 掉线宽限；显式退出仍然立即销毁 |
| `IDLE_MS` | `600000` | 两人都在时的空闲上限，默认 10 分钟 |
| `TICKET_MS` | `30000` | ticket / resume 有效期 |
| `APK_FILE` | 未设置 | 设置后 relay 会额外提供 `GET /zchat.apk` |

`graceMs` 与 `idleMs` 会随建房/加入响应下发给客户端，客户端据此在最后 30 秒显示倒计时——
所以调整这两个值**不需要重新发 APK**。

`TRUST_PROXY=1` 时 relay 取 `X-Forwarded-For` 的**第一段**。因此 nginx 必须用
`$remote_addr` 覆盖这个头，而不是 `$proxy_add_x_forwarded_for`（后者会把客户端
自带的伪造值留在最前面）。

## 4. nginx

`map` 放在 `http {}` 里（不要放进 `server {}`）：

```nginx
map $http_upgrade $connection_upgrade {
    default upgrade;
    ''      close;
}

server {
    listen 443 ssl;
    http2 on;
    server_name relay.zchat.cc;

    ssl_certificate     /etc/letsencrypt/live/relay.zchat.cc/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/relay.zchat.cc/privkey.pem;

    # 单帧上限 12 MiB，反代不能比它小。
    client_max_body_size 12m;
    client_body_timeout 30s;

    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection $connection_upgrade;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $remote_addr;

        # relay 10 分钟没有帧才算空闲，且没有应用层心跳；
        # 小于 900s 会让 nginx 主动切断正常的长连接。
        proxy_read_timeout 1000s;
        proxy_send_timeout 1000s;
        proxy_buffering off;
    }
}
```

证书用 certbot 申请：

```bash
certbot --nginx -d relay.zchat.cc
```

改完 `nginx -t && systemctl reload nginx`，再用浏览器或
`wscat -c wss://relay.zchat.cc/v1/ws` 确认升级握手返回 401（没有 ticket 就应该是
401，而不是 502/504）。

### APK 下载

推荐让 nginx 直接发静态文件，不要占用 relay 的事件循环：

```nginx
location = /zchat.apk {
    root /srv/zchat;
    add_header Cache-Control "no-store";
}
```

把 `zchat-<version>.apk` 放进 `/srv/zchat/` 即可。若确实想让 relay 自己发，取消
compose 里 `APK_FILE` 的注释并挂载文件，注意容器内路径要写对。

## 5. 运维约束

- **不要扩容。** 房间、座位、ticket 都在进程内存里，第二个副本看不到第一个副本的
  房间；负载均衡会把同一房间的两端分到不同实例。
- **发布避开活跃房间。** `docker compose up -d` 会重建容器，所有进行中的房间立即
  失效。选低峰期，或先看日志里的活跃房间数。
- **健康检查**：`/v1/health`，返回 200 且 `status=ok`。
- **有人掉线时空闲计时暂停**，宽限是唯一的截止时间，避免旧的空闲截止点提前截断宽限。
- **日志**：只输出方法、路径、状态码、耗时和 IP，不含 code、ticket、resumeToken 或
  任何帧内容。接日志系统时不要打开请求体记录。
- **限流**按 IP：建房 3 次/分钟、加入 10 次/分钟、WS 连接 20 次/分钟。反代拿不到
  真实 IP 时这层保护等于没有，`TRUST_PROXY` 与 `X-Forwarded-For` 要配对。

## 6. 升级与回滚

```bash
git pull
# 拆分前发布的旧镜像仍可用
RELAY_TAG=v0.5.5 docker compose -f docker-compose.relay.yml pull
RELAY_TAG=v0.5.5 docker compose -f docker-compose.relay.yml up -d
# 拆分后的 Relay 发布
RELAY_TAG=relay-v<semver> docker compose -f docker-compose.relay.yml pull
RELAY_TAG=relay-v<semver> docker compose -f docker-compose.relay.yml up -d
curl -s http://127.0.0.1:8080/v1/health
```

回滚就是把 `RELAY_TAG` 换回上一个版本再 `pull` + `up -d`。relay 没有持久化数据，回滚不涉及数据恢复，
只是当前房间会断。

## 7. 不用 Docker 的等价做法

```bash
pnpm install --frozen-lockfile
pnpm --filter @zerochat/relay build
pnpm --filter @zerochat/relay --prod deploy --legacy /opt/zchat-relay
```

`/etc/systemd/system/zchat-relay.service`：

```ini
[Unit]
Description=ZeroChat relay
After=network.target

[Service]
WorkingDirectory=/opt/zchat-relay
ExecStart=/usr/bin/node dist/index.js
Environment=PORT=8080 TRUST_PROXY=1 WAITING_MS=180000 GRACE_MS=300000 IDLE_MS=600000
Restart=always
RestartSec=2
User=zchat

[Install]
WantedBy=multi-user.target
```

## 8. 上线验收

1. `GET /v1/health` 返回 200。
2. App 建房成功，等待页倒计时是 **3 分钟**。
3. 两端进房后互发文本，双向可达。
4. 杀掉一端进程，另一端在宽限期内保持连接；超过 `GRACE_MS` 仍未回来则房间销毁。
5. 双方静默 **10 分钟**后房间自动销毁（服务端日志出现 `reason=1`，即 `EXPIRED`）。
6. 从公网直接访问 `http://<host>:8080` 应该不通（端口只绑了回环）。
