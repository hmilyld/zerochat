# 发布流程

## 版本策略

- 产品版本以 Git tag `v<semver>` 表示，目前 Android 使用 `0.5.x`。
- Web/Android 共享产品版本；`packages/*` 的 `package.json` 版本可以独立，但发布说明必须写清对应 tag。
- 协议版本独立：ZC/1 的破坏性变更必须升级为 `ZC/2` 并使用 `/v2` 路径。

## Web 镜像

推送到 `master` 后，`.github/workflows/ci.yml` 会：

1. 运行 lint、format check、typecheck、前端/relay 构建与测试。
2. 构建并推送 `ghcr.io/<owner>/zerochat:v<YYYYMMDD>-<shortsha>` 与 `latest`。

部署时固定 tag，避免 `latest` 漂移：

```bash
APP_TAG=v20261129-1c511b1 docker compose pull
APP_TAG=v20261129-1c511b1 docker compose up -d
```

## Relay 镜像

- 推送 `v*` tag 或手动运行 `Relay Image` workflow 发布 `ghcr.io/<owner>/zchat-relay`。
- 标签包括 `v*`、`sha-<commit>`，master 构建更新 `latest`。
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
