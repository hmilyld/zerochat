# ZeroChat Android

原生 Android 客户端（Kotlin + Compose），协议见根目录 `docs/PROTOCOL.md`。

## 要求

- JDK 21（AGP 9 要求 17+，字节码目标 17）
- Android SDK：`platforms;android-37.2`、`build-tools;37.0.0`、`platform-tools`
- Gradle 由 wrapper 锁定为 9.9.1，不要用系统 Gradle 直接构建

`local.properties` 写本机 SDK 路径，**不要提交**（已在 `.gitignore`）：

```properties
sdk.dir=/path/to/Android/Sdk
```

## 常用命令

```bash
# 编译 debug APK
./gradlew :app:assembleDebug

# 单元测试（纯 JVM，几秒级）
./gradlew :core:crypto:test :core:network:test

# 全量检查
./gradlew test assembleDebug
```

产物路径：`app/build/outputs/apk/debug/app-debug.apk`

## 模块

| 模块 | 类型 | 职责 |
|---|---|---|
| `:app` | Android app | 单 Activity、导航、装配 |
| `:core:crypto` | 纯 Kotlin/JVM | ZC/1 密钥派生、握手、AEAD、SAS。无 Android 依赖，可在 JVM 上测 |
| `:core:network` | 纯 Kotlin/JVM | 帧编解码、HTTP/WS 传输、`RoomTransport` 抽象 |
| `:core:data` | Android library | repository、会话状态机 |
| `:core:designsystem` | Android library | 主题、色板、通用组件 |
| `:feature:room` | Android library | 创建房间 / 8 位码 / 输码加入 |
| `:feature:chat` | Android library | 消息列表、输入、SAS 核对、退出销毁 |

依赖方向固定：`feature → data → network/crypto`，`crypto` 不依赖 Android。

## 当前状态

**M0 完成**：工程骨架、7 个模块、Material 3 主题、三个可导航 destination、CI。

**M1 完成**：`:core:crypto` 全部实现并通过协议向量校验。

| 能力 | 入口 |
|---|---|
| X25519 临时密钥与协商 | `X25519`（BouncyCastle 的 RFC 7748 实现 + 全零结果拒绝） |
| HKDF-SHA256 | `Hkdf`（RFC 5869，含官方测试用例） |
| 握手派生 / 双向确认 / SAS | `Handshake`、`SessionKeys` |
| AES-256-GCM 计数器 nonce + AAD | `MessageSealer`、`MessageOpener`（seq 强制连续，重放即断开） |
| 明文封装（文本 / 图片头） | `Payload` |

```bash
# 17 个单测，其中 12 个是与 Node 参考实现逐字节比对的协议向量
./gradlew :core:crypto:test
# 重新生成向量（会改写 zc1.json）
node ../../docs/vectors/generate.mjs
```

**M2 完成**：relay（`packages/relay`）、帧编解码、HTTP/WS 客户端、`RoomRepository`、ViewModel 与三个页面已接通；`RelayEndToEndTest` 会启动真实 relay 跑完整生命周期。

**M3 完成**：`SecureChannel` 实现完整握手与双向确认，仓库层用计数器 nonce 收发文本，聊天页有消息列表、输入框与安全码展示。

**M4 进行中**：图片收发、断线 resume 与 `SESSION_RESET` 重握手、`FLAG_SECURE`、release 禁明文均已完成。

5 种语言、相机拍摄与无障碍改写已完成。**尚需真机/模拟器**：TalkBack 走查与 Baseline Profile 生成。签名已完成（见下节）。下一步 M5：单测补齐与自签名 APK 的发布流程。

## 注意

- 本仓库没有 Hilt：KSP 版本尚未对齐 Kotlin 2.4.21，M0 使用手写依赖容器（见 `docs/ANDROID-PLAN.md` §11.2 偏离项 D5）。
- 不提交 `local.properties`、`*.jks`、`keystore.properties`。
- 若依赖下载卡住或报 `Remote host terminated the handshake`，先看全局 `~/.gradle/gradle.properties` 里的 `systemProp.*.proxyHost`。Gradle 的并发下载容易被不稳定的代理打断，而 `curl` 单线程请求可能仍然正常。临时绕开而不改全局配置：

```bash
mkdir -p /tmp/guh-noproxy
cp ~/.gradle/gradle.properties /tmp/guh-noproxy/gradle.properties
sed -i '/proxyHost\|proxyPort\|nonProxyHosts/d' /tmp/guh-noproxy/gradle.properties
ln -sfn ~/.gradle/caches /tmp/guh-noproxy/caches
ln -sfn ~/.gradle/wrapper /tmp/guh-noproxy/wrapper
GRADLE_USER_HOME=/tmp/guh-noproxy ./gradlew :app:assembleDebug
```

"

## 发布（自签名，不上架商店）

签名配置从本地 `keystore.properties` 读取，**密钥与口令都不入库**（`.gitignore` 已覆盖）：

- `release.keystore` — 4096-bit RSA，有效期 10000 天，alias `zchat`
- `keystore.properties` — `storeFile / storePassword / keyAlias / keyPassword`

> **这两个文件必须离线备份。** 丢失后无法覆盖安装已分发的 App，用户只能卸载重装（签名不同系统会拒绝升级）。

```bash
# 发布包（R8 已开启）；地址必须显式传入
./gradlew :app:assembleRelease -PzchatRelayBaseUrl=https://reply.zchat.cc
ls app/build/outputs/apk/release/app-release.apk

# 校验签名
"$ANDROID_HOME/build-tools/37.0.0/apksigner" verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

- 安装：`adb install -r app-release.apk`，或直接把 APK 发给用户侧载
- 升级：`versionCode` 必须严格递增（见 `app/build.gradle.kts`），签名保持一致
- **release 禁止明文**，且构建期强制校验 relay 地址：

  ```bash
  ./gradlew :app:assembleRelease -PzchatRelayBaseUrl=https://<your-host>
  ```

  不传、或传非 `https://` 的地址，构建会直接失败并给出原因——避免发出去一个
  "装得上但连不上"的包。地址是编译期常量：**换域名就要重新打包**。
  debug 包首页底部会显示当前地址；release 不显示。

### 自动发布（打标签）

`.github/workflows/release-apk.yml` 在推送 `v*` 标签时构建并发布 GitHub Release：

1. 改 `app/build.gradle.kts`：`versionCode` +1，`versionName` 写成新版本（如 `0.5.3`）
2. 提交后打标签，标签必须是 `v` + `versionName`，否则工作流直接失败：
   `git tag v0.5.3 && git push origin v0.5.3`
3. 工作流用 secrets 还原签名文件，构建
   `assembleRelease -PzchatRelayBaseUrl=https://reply.zchat.cc`，校验签名后把
   `zchat-<version>.apk` 与 `.sha256` 挂到 Release。

需要的仓库 secrets：

| Secret | 内容 |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | `base64 -w0 release.keystore` 的输出 |
| `ANDROID_KEYSTORE_PASSWORD` | `storePassword` |
| `ANDROID_KEY_ALIAS` | `keyAlias` |
| `ANDROID_KEY_PASSWORD` | `keyPassword` |

打标签前确认 `keystore.properties` 里的 `storeFile` 能在 CI 里还原：工作流固定生成
`packages/android/release.keystore`，与本地路径一致。
