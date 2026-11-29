# ZeroChat — 私密通讯，零信任架构

[English](README.md)

端到端加密的阅后即焚通讯工具。一次性消息 + 加密聊天室，所有加解密在浏览器或设备端完成，服务器永远无法看到你的内容。

## 功能

- **一次性消息** — 支持文字和图片，AES-256-GCM 加密，查看后自动销毁。
- **加密聊天室** — ECDH-X25519 密钥协商 + AES-256-GCM 逐条加密。
- **Android 客户端** — Kotlin/Compose 原生客户端，使用 ZC/1 协议。
- **盲中继** — 独立的 ZC/1 relay，只转发帧，不读取消息内容。
- **零信任** — 无需注册、无 Cookie、无追踪。密钥永不离开你的设备。

## 仓库结构

| 路径 | 说明 |
| --- | --- |
| `packages/backend` | Express 5 + `ws` + Redis，Web 端 HTTP/WS 服务 |
| `packages/frontend` | React 19 + Vite 6 + TailwindCSS 4 浏览器端 |
| `packages/shared` | Web/backend 共用类型与 `@noble` 加密封装 |
| `packages/relay` | ZC/1 盲中继，独立部署 |
| `packages/android` | 原生 Android 客户端（7 个 Gradle 模块） |
| `docs` | 协议、API、部署与发布文档 |

## 技术栈

| 层 | 技术 |
| --- | --- |
| 前端 | React 19, Vite 6, TypeScript, TailwindCSS 4, shadcn/ui |
| 后端 | Node.js 22, Express 5, ws, TypeScript |
| 存储 | Redis 7 (ioredis) |
| 中继 | Node.js 22, ws, TypeScript |
| Android | Kotlin, Compose, JDK 21 |
| 加密 | @noble/ciphers (AES-GCM), @noble/curves (X25519) |

## 环境要求

- Node.js >= 22
- pnpm 10（仓库通过 `packageManager` 固定为 `pnpm@10.34.9`）
- Docker（本地 Redis 或生产镜像）
- JDK 21 + Android SDK（仅 Android 开发）

## 本地开发

```bash
pnpm install

# 推荐：启动无密码的本地 Redis、后端和前端
make dev

# 手动：启动本地 Redis，并让后端连接它
docker run -d --name zerochat-redis-dev -p 6379:6379 redis:7-alpine
printf 'REDIS_URL=redis://127.0.0.1:6379\n' > .env.local
pnpm dev:backend    # http://localhost:3001
pnpm dev:frontend   # http://localhost:5173
```

停止 `make dev` 启动的服务：

```bash
make dev-stop
```

本地开发使用绑定在 `127.0.0.1` 的无密码 Redis。生产部署必须在 `.env` 中设置 `REDIS_PASSWORD`（见 `.env.example`）。

### 常用检查

```bash
pnpm format:check   # Prettier
pnpm lint           # ESLint
pnpm typecheck      # shared + backend + frontend + relay
pnpm test           # shared、backend、frontend、relay 测试
pnpm test:coverage  # shared/backend/frontend 覆盖率
pnpm build          # 前端生产构建
pnpm build:relay    # relay 生产构建
```

### Android

见 [`packages/android/README.md`](packages/android/README.md)。

```bash
cd packages/android
./gradlew :core:crypto:test :core:network:test :core:data:testDebugUnitTest :feature:update:testDebugUnitTest
./gradlew :app:assembleDebug
```

## 生产部署（Docker）

```bash
cp .env.example .env
# 编辑 .env，至少设置 REDIS_PASSWORD
make up
docker compose ps
```

所有 Web 服务运行在单个容器中：前端 `5173`、后端 `3001`、Redis `6379`。
compose 默认把这些端口绑定在 `127.0.0.1`。

**生产环境必须有反向代理。** 前端使用同源 `/api` 与 `/ws`，nginx/caddy 需要把这两个路径转发到后端。完整 nginx 配置见 [`docs/DEPLOY-WEB.md`](docs/DEPLOY-WEB.md)。在可信反代之后设置 `TRUST_PROXY=1`，限流才能看到真实客户端 IP。

### 从 GHCR 部署

服务器上不需要源码构建，直接拉取已发布的镜像：

```bash
APP_TAG=latest docker compose pull
docker compose up -d
```

`APP_TAG` 用具体的 Web 发布 tag（`web-v<semver>`）可以固定部署版本；不填默认 `latest`。拆分前发布的镜像仍以 `v0.5.x` 存在。

## 环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `REDIS_PASSWORD` | *必填* | 容器内 Redis 密码 |
| `PORT` | 3001 | 容器内后端端口 |
| `FRONTEND_PORT` | 5173 | 前端宿主机端口 |
| `CORS_ORIGIN` | `http://localhost:5173` | 允许的 CORS 来源；同源反代不需要 CORS |
| `MESSAGE_TTL_SECONDS` | 3600 | 一次性消息过期时间（秒） |
| `ROOM_TTL_SECONDS` | 3600 | 空房间过期时间（秒） |
| `ROOM_IDLE_SECONDS` | 3600 | 双人房间空闲过期时间（秒） |
| `TRUST_PROXY` | compose 中为 `1` | 信任一层反代以获取真实 IP；后端直接暴露时设为 `0` |

## 文档

- [`docs/PROTOCOL.md`](docs/PROTOCOL.md) — ZC/1 线协议
- [`docs/WEB-API.md`](docs/WEB-API.md) — Web HTTP/WS 契约
- [`docs/DEPLOY-WEB.md`](docs/DEPLOY-WEB.md) — Web 部署与 nginx
- [`docs/DEPLOY-RELAY.md`](docs/DEPLOY-RELAY.md) — relay 部署
- [`docs/RELEASE.md`](docs/RELEASE.md) — 发布流程
- [`docs/ANDROID.md`](docs/ANDROID.md) — Android 实现说明
- [`docs/UPDATE.md`](docs/UPDATE.md) — Android 在线更新清单与发布资产

## CI/CD

推送代码到 `master` 或提交 PR 时，GitHub Actions 只运行格式化检查、lint、类型检查、构建和测试，**不会发布镜像**。

Web 镜像只在推送 `web-v*` tag，或手动运行 `CI/CD Pipeline` 并填写 Web 标签时构建推送。发布标签包括 `web-v<semver>`、`sha-<commit>` 和 `latest`。不需要配置镜像仓库 Secrets：工作流使用自带的 `GITHUB_TOKEN`。

relay 镜像（`ghcr.io/hmilyld/zchat-relay`）在 `relay-v*` tag（或手动运行 `Relay Image`）时发布，标签为 `relay-v<semver>`、`sha-<commit>` 和 `latest`。Android 构建与签名 APK 由 `android.yml` 和 `release-apk.yml` 处理；只有 Android 创建 GitHub Release，这样 `releases/latest/download/update.json` 始终对客户端更新器有效。

## 安全

请通过 [SECURITY.md](SECURITY.md) 私密报告漏洞。不要在 issue 或日志中包含真实密钥、房间码、ticket 或消息明文。

## 许可证

[MIT](LICENSE)
