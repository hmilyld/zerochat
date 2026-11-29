# Changelog

本文件记录 ZeroChat 的主要变更。格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循仓库 tag。

## [Unreleased]

## [android-v0.5.6] - 2026-11-29

### Changed

- 加入房间页：8 位号码框均分整行宽度；输满 8 位自动加入；键盘自动弹起时内容略偏上，避免被遮挡。
- 发布流程拆分为三个独立组件：Android 用 `android-v*` tag，Web 用 `web-v*`，Relay 用 `relay-v*`；只有 Android 创建 GitHub Release，Web/relay 只发布镜像。

## [0.5.5] - 2026-11-29

### Added

- Android 在线更新：关于页手动检查 + 启动静默检查，读取固定地址的静态 `update.json`（不走 GitHub API），下载后校验 SHA-256、包名与签名并交给系统安装器；发布工作流随 Release 生成 `update.json`，更新说明直接取自 `CHANGELOG.md`。

### Fixed

- Android 在线更新：非法 `zchatUpdateFeedUrl` 不再导致启动崩溃；APK 签名校验移出主线程。
- Android 手动退出时 `BYE` 可能被 OkHttp 的取消操作抢先丢掉，服务端把退出当成掉线、房间进入等待重连。
- Android 对端用房间码重进后不再重建加密通道，双方卡在“正在等待安全通道”。
- relay 的 `join` 只签发 seat 1 的 ticket，创建者（seat 0）掉线后无法用同一个码重进。

### Changed

- Web/Relay 镜像只在 `v*` tag 或手动 workflow dispatch 时发布；普通 master push 只运行检查，不再构建镜像。
- gitleaks 允许公开的 ZC/1 测试向量文件，以及已删除的 `GITHUB_SETUP.md` 中不完整的 SSH 密钥占位文本，避免把测试数据/历史占位误报为密钥。

## [0.5.4] - 2026-11-29

### Added

- 工程化基线：EditorConfig、Git attributes、Prettier、ESLint。
- 根级 `lint`、`format`、`typecheck`、`test`、`test:coverage` 脚本。
- `LICENSE`、`SECURITY.md`、`CONTRIBUTING.md`、issue/PR 模板。
- shared 加密单测、backend API/WS 单测、frontend store/utils 单测。
- `docs/WEB-API.md`、`docs/DEPLOY-WEB.md`、`docs/RELEASE.md`。
- Dependabot 配置与 CI 依赖审计。

### Changed

- backend 拆出 `createApp()`，HTTP/WS 通过存储接口注入，便于测试。
- WebSocket 房间最多 2 个连接，并校验消息字段与长度。
- WebSocket 增加 ping/pong 心跳，自动清理掉线后占用座位的僵死连接。
- `browser-image-compression` worker 改为同源打包资源，避免运行时请求 CDN。
- 新增 `TRUST_PROXY`，反代后限流按真实客户端 IP 计数。
- Web 部署文档补充 `client_max_body_size` 与 `worker-src`，并记录 relay 限流现状。
- 本地开发统一使用无密码 Redis，避免 `make dev` 与 `.env.local` 冲突。
- Docker 镜像固定 pnpm/serve 版本，启用 supervisord 进程监督与健康检查。
- 运行依赖按安全补丁升级；生产依赖审计无 high/critical。
- README/README.zh 补齐反向代理、Android、检查命令与发布说明。
- `docs/ANDROID-PLAN.md` 精简为 `docs/ANDROID.md`，移除里程碑、开工签、风险登记等开发期内容。

### Removed

- 删除 `docs/BACKEND-CHANGES.md`；端点、限流、错误码与状态说明已由 `docs/PROTOCOL.md`、`packages/relay/README.md`、`docs/DEPLOY-RELAY.md` 覆盖。

### Fixed

- `randomId()` 生成非法 UUID（第四段 5 位）的问题。
- 前端 `typingTimer` 跨 hook 实例共享的问题。
- CI 版本号出现 `vv...` 的问题。
- 前端 3 处 `catch (err: any)`，统一为 `errorMessage()`。
- compose 的 CORS 默认端口与后端默认值不一致。
- backend `build`/`start` 指向不存在的 `dist` 的问题。

## [0.5.3] - 2026-11-29

### Added

- 原生 Android 客户端（Kotlin + Compose）。
- ZC/1 盲中继服务与协议文档。
- Web 端一次性消息与加密聊天室。
