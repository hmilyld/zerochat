# 发布流程

## 版本策略

- 产品版本以 Git tag `v<semver>` 表示，目前 Android 使用 `0.5.x`。
- Web/Android 共享产品版本；`packages/*` 的 `package.json` 版本可以独立，但发布说明必须写清对应 tag。
- 协议版本独立：ZC/1 的破坏性变更必须升级为 `ZC/2` 并使用 `/v2` 路径。

## Web 镜像

`.github/workflows/ci.yml` 在以下情况才会构建并推送 Web 镜像：

1. 推送 `v*` tag；或
2. 手动运行 `CI/CD Pipeline`，填写镜像版本标签。

普通 `master` push 和 PR 只运行 lint、format check、typecheck、构建与测试，不发布镜像。
标签包括版本 tag、`sha-<commit>` 与 `latest`：

```bash
APP_TAG=v0.5.4 docker compose pull
APP_TAG=v0.5.4 docker compose up -d
```

部署时固定 tag，避免 `latest` 漂移。

## Relay 镜像

- 推送 `v*` tag 或手动运行 `Relay Image` workflow 发布 `ghcr.io/<owner>/zchat-relay`。
- 标签包括版本 tag、`sha-<commit>` 与 `latest`；普通 master push 不发布镜像。
- relay 房间状态在内存中，**只能单副本**；发布即清空进行中的房间。

## Android APK

- 推送 `v*` tag 触发 `release-apk.yml`。
- tag 必须与 `packages/android/app/build.gradle.kts` 的 `versionName` 完全一致（例如 tag `v0.5.4` 对应 `versionName = "0.5.4"`）。
- 签名 secrets：`ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`。
- release 构建必须传 `-PzchatRelayBaseUrl=https://<host>`，且必须为 https。

发布前检查：

```bash
cd packages/android
./gradlew test assembleDebug
# 版本号与 tag 已同步
```

## 发布检查清单

- [ ] CI 全部通过。
- [ ] `CHANGELOG.md` 已更新。
- [ ] 协议/API 无未说明的破坏性变更。
- [ ] 镜像 tag 与部署文档一致。
- [ ] APK `versionName` 与 tag 一致，签名验证通过。
- [ ] 部署后 `/health`、创建/读取消息、双人房间链路验证通过。
