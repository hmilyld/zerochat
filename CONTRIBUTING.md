# 贡献指南

感谢你参与 ZeroChat。提交改动前，请先阅读本文件与 `docs/PROTOCOL.md`。

## 环境要求

- Node.js >= 22
- pnpm 10（仓库通过 `packageManager` 固定版本）
- Android 开发另需 JDK 21 与 Android SDK（见 `packages/android/README.md`）

## 本地开发

```bash
pnpm install

# 方式一：一条命令启动 Redis + 前后端（本地 Redis 无密码）
make dev

# 方式二：手动启动本地 Redis（无密码）
docker run -d --name zerochat-redis-dev -p 6379:6379 redis:7-alpine
printf 'REDIS_URL=redis://127.0.0.1:6379\n' > .env.local
pnpm dev:backend    # http://localhost:3001
pnpm dev:frontend   # http://localhost:5173
```

停止手动启动的服务：

```bash
make dev-stop
```

本地开发使用无密码 Redis；生产环境必须通过 `.env` 设置 `REDIS_PASSWORD`。

## 常用检查

提交前至少运行与改动相关的检查：

```bash
pnpm format:check   # Prettier
pnpm lint           # ESLint
pnpm typecheck      # shared + backend + frontend + relay
pnpm build          # 前端生产构建
pnpm test           # shared、backend、frontend、relay 测试
pnpm test:coverage  # 覆盖率（shared/backend/frontend）
```

Android：

```bash
cd packages/android
./gradlew :core:crypto:test :core:network:test :core:data:testDebugUnitTest
./gradlew :app:assembleDebug
```

## 仓库结构

| 路径 | 说明 |
| --- | --- |
| `packages/backend` | Web 端 Express + WebSocket 服务 |
| `packages/frontend` | React + Vite 浏览器端 |
| `packages/shared` | Web/backend 共用的类型与加密封装 |
| `packages/relay` | ZC/1 盲中继，独立部署 |
| `packages/android` | 原生 Android 客户端 |
| `docs` | 协议、部署与实施方案 |

## 兼容性约束

以下契约默认不可破坏；确需变更时，必须在 PR 中单独说明并给出迁移方案：

- Web HTTP/WS 契约：`/api/*`、`/ws`、消息 JSON 结构。
- 部署契约：镜像名、端口 `3001` / `5173` / `6379`、环境变量。
- ZC/1 协议：帧格式、`/v1/*` 端点、Android release 地址。
- 仓库目录与包名：`packages/*`、`@zerochat/*`。

破坏性改动需要升级协议版本（例如 `ZC/2` 与 `/v2`），不能直接修改现有字节序或帧编号。

## 提交规范

使用 [Conventional Commits](https://www.conventionalcommits.org/)：

```text
feat(frontend): add room invite copy button
fix(backend): reject array room ids
chore(ci): run real type checks
docs: update relay deployment notes
```

一个 PR 尽量只做一件事；格式化、重构和功能改动分开提交，便于审查与回滚。

## 安全与隐私

- 不要提交 `.env`、`keystore.properties`、`release.keystore`、token 或任何真实密钥。
- 日志、截图和测试数据中不要包含房间码、ticket、resume token 或消息明文。
- 安全漏洞请按 `SECURITY.md` 私密报告，不要公开提交 issue。

## Pull Request 检查清单

- [ ] 已运行相关测试与类型检查。
- [ ] 未改变公共契约，或已说明兼容性与迁移方案。
- [ ] 新增/修改的行为有测试或明确的手动验证记录。
- [ ] 文档、CHANGELOG（如适用）已更新。
- [ ] 不包含密钥、个人信息或未脱敏数据。
