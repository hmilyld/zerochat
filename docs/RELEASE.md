# 发布流程

## 版本策略

三个组件**独立发版**，用 tag 前缀区分：

| 组件 | tag | 版本来源 | 产物 |
|---|---|---|---|
| Android | `android-v<semver>` | `packages/android/app/build.gradle.kts` 的 `versionName` | APK + `update.json` + GitHub Release |
| Web | `web-v<semver>` | tag 本身（镜像也是这个标签） | `ghcr.io/<owner>/zerochat:web-v<semver>` |
| Relay | `relay-v<semver>` | tag 本身（镜像也是这个标签） | `ghcr.io/<owner>/zchat-relay:relay-v<semver>` |

- 版本号沿用 `0.5.x` 的字面格式，但各组件只在自己发版时递增，数字不要求互相对齐。例如可以同时存在 Android `0.5.7`、Web `0.5.5`、relay `0.5.6`。
- 普通的 `v*` tag 不再使用；按组件推对应的前缀 tag。没有前缀的旧 tag（`v0.5.4`/`v0.5.5`）保留作历史。
- 只有 Android 创建 GitHub Release。客户端更新源是 `releases/latest/download/update.json`，而 GitHub 的 latest 是全局的；如果 Web/relay 也建 Release，会把 latest 顶掉，客户端更新清单就会 404。Web/relay 只打 tag、推镜像，说明写在 CHANGELOG 的对应组件段落。
- 协议版本独立：ZC/1 的破坏性变更必须升级为 `ZC/2` 并使用 `/v2` 路径。

### CHANGELOG 段落

每个组件的发布用对应 tag 作为 CHANGELOG 标题，例如：

```markdown
## [Unreleased]

## [android-v0.5.6] - 2026-12-01
### Added
...

## [web-v0.5.5] - 2026-11-30
### Fixed
...

## [relay-v0.5.5] - 2026-11-30
### Changed
...
```

- Android 的 `update.json` `notes` 和 GitHub Release 正文只取 `## [android-v<version>]` 段落；找不到该段落（或旧的 `## [<version>]`）发布失败。
- Web/relay 的段落用于镜像发布的可追溯说明；它们不创建 GitHub Release。
- `[Unreleased]` 可以保留进行中的记录，但不会被 Android 更新说明自动采用。

## Web 镜像

`.github/workflows/ci.yml` 在以下情况构建并推送 Web 镜像：

1. 推送 `web-v*` tag；
2. 手动运行 `CI/CD Pipeline`，填写 `web-v<semver>`。

普通 `master` push 和 PR 只跑 lint、format check、typecheck、构建与测试，不发布镜像。镜像标签包括：

- `web-v<semver>`：部署时固定用这个；
- `sha-<commit>`；
- `latest`：每个镜像独立的 `latest`。

```bash
APP_TAG=web-v<semver> docker compose pull
APP_TAG=web-v<semver> docker compose up -d
```

拆分前发布的 `v0.5.x` 镜像仍然可以拉取；下一次 Web 发布开始使用 `web-v*`。

部署时固定 tag，避免 `latest` 漂移。

## Relay 镜像

- 推送 `relay-v*` tag，或手动运行 `Relay Image`（填写 `relay-v<semver>`），发布 `ghcr.io/<owner>/zchat-relay`。
- 镜像标签包括 `relay-v<semver>`、`sha-<commit>` 与 `latest`；普通 master push 不发布镜像。
- relay 房间状态在内存中，**只能单副本**；发布即清空进行中的房间。

```bash
RELAY_TAG=relay-v<semver> docker compose -f docker-compose.relay.yml pull
RELAY_TAG=relay-v<semver> docker compose -f docker-compose.relay.yml up -d
```

## Android APK

- 推送 `android-v*` tag 触发 `release-apk.yml`。
- tag 必须等于 `android-` + `packages/android/app/build.gradle.kts` 的 `versionName`（例如 tag `android-v0.5.6` 对应 `versionName = "0.5.6"`）。
- 签名 secrets：`ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`。
- release 构建必须传 `-PzchatRelayBaseUrl=https://<host>`，且必须为 https。
- 工作流会同时生成并上传 `update.json`（`apkUrl` 钉到当前 tag，含 SHA-256），客户端据此检查在线更新；不用 GitHub API。
- 更新说明取自 `CHANGELOG.md` 的 `## [android-v<version>]` 段落（兼容旧的 `## [<version>]`；两者都没有则发布失败），同一段内容同时作为 GitHub Release 正文。发版前先在 CHANGELOG 写好该段落。
- 自建分发用 `-PzchatUpdateFeedUrl=https://.../update.json` 覆盖清单地址。详见 [`UPDATE.md`](UPDATE.md)。

发布前检查：

```bash
cd packages/android
./gradlew test assembleDebug
# versionName 已更新，tag 将是 android-v<versionName>
```

## 发布检查清单

- [ ] CI 全部通过。
- [ ] 确认发的是哪个组件，使用对应前缀 tag：`android-v*` / `web-v*` / `relay-v*`。
- [ ] 协议/API 无未说明的破坏性变更。
- [ ] Web/relay 的镜像 tag 与部署文档一致。
- [ ] Web/relay **没有**创建 GitHub Release（否则会顶掉 Android 的 `releases/latest`）。
- [ ] Android：`versionName` 与 tag 一致，签名验证通过。
- [ ] Android：`CHANGELOG.md` 有 `## [android-v<version>]` 段落。
- [ ] Android：Release 附带 `update.json`，且其中的 `apkUrl`、`apkSha256` 指向本次 APK；更新说明与 CHANGELOG 一致。
- [ ] 部署后 `/health`、创建/读取消息、双人房间链路验证通过（Web/relay 有发布时）。
