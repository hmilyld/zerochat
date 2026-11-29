# Android 实现说明

原生 Android 客户端（Kotlin + Compose）。线协议见 [`docs/PROTOCOL.md`](PROTOCOL.md)，构建、测试与模块表见 [`packages/android/README.md`](../packages/android/README.md)。

状态：已实现并随 `v0.5.5` 发布。

## 1. 范围

**做**：创建房间 → 服务端生成 8 位码 → 电话告知 → 对方输码加入 → 双端握手（X25519 + 确认 + SAS）→ 收发加密文字/图片/输入提示 → 任一方退出即销毁 → 关于页检查在线更新。

**不做**：一次性消息、链接/二维码分享、App Links、账号、Token、推送（FCM）、埋点统计、多人群聊、历史记录、离线缓存、WebView。

**与 Web 的关系**：两套独立实现、独立部署、不互通。Web 端继续运营。

## 2. 模块与依赖方向

```text
:app
:core:crypto       // 纯 Kotlin，无 Android 依赖，可 JVM 单测
:core:network      // 帧编解码 + HTTP/WS 客户端 + 传输抽象
:core:data         // RoomRepository / ChatRepository / 会话状态
:core:designsystem // 主题、色板、字体、通用组件
:feature:room      // 创建 / 8 位码展示 / 输码加入 / 错误态
:feature:chat      // 消息列表 / 输入 / 图片 / SAS / 退出确认
:feature:update    // 静态 update.json 检查 / APK 下载校验 / 安装器
```

依赖方向：`feature → data → network/crypto`；`crypto` 不依赖 Android；`:app` 只做装配。`domain` 层在逻辑真正跨 ViewModel 复用时再抽，不预建空模块。

## 3. 关键设计决策

### 3.1 加密实现

- X25519：BouncyCastle `org.bouncycastle:bcprov-jdk18on`（Android JCA 在 minSdk 26 上没有可靠的 X25519）。
- AES-256-GCM：JCA `Cipher("AES/GCM/NoPadding")`，使用硬件加速。
- HKDF-SHA256：JCA `Mac("HmacSHA256")` 手写 RFC 5869。
- PBKDF2：协议不使用，不提前引入。
- 所有密钥只在内存中；`ByteArray` 用完清零，不落盘、不进日志、不进崩溃报告。
- 加密在 `Dispatchers.Default` 执行；单条消息明文 512 KiB 以内。

### 3.2 传输抽象

```kotlin
interface RoomTransport {
    fun connect(ticket: String): Flow<LinkEvent>
    suspend fun send(frame: OutFrame)
}
```

v1 只有 `WsRoomTransport`。保留接口用于 v2 直连（WebRTC）时不动 UI 与加密层。

### 3.3 会话状态机

```text
Idle → Creating → WaitingPeer(60s 倒计时) → Joining → Handshaking → Ready
                                                    ↓            ↓
                                              PeerLeft / Closed / Error
```

- 倒计时用服务端 `expiresAt` 校正，不信任本地固定计时。
- `SESSION_RESET` → 丢弃旧密钥与 seq，静默重新握手，UI 显示“正在重新建立安全连接”。

### 3.4 图片

- 选图后在后台上传到 **≤512 KiB 明文、最长边 ≤1600px、WebP**；超限继续降质。
- 不允许多选、不允许原图。
- 发送前检查最终密文长度；超过 1 MiB 帧上限则拒绝并提示。

### 3.5 安全加固

- `FLAG_SECURE` 默认开启（禁截屏、最近任务预览空白）。
- `network_security_config`：`cleartextTrafficPermitted=false`，只允许生产域名。
- 不申请多余权限：无 CAMERA（用系统相机）、无存储权限（用 Photo Picker）、v1 无通知权限。
- 房间销毁时清空 `ChatRepository` 内存态与所有 `ByteArray`。

### 3.6 在线更新

- 只读固定地址的静态 `update.json`，**不调用 GitHub API**；清单地址在构建期写入 `UPDATE_FEED_URL`。
- 启动时静默检查（24 小时一次），关于页可手动检查；只有发现新版本才弹窗。
- 下载后校验 SHA-256、包名与签名证书，再通过 `FileProvider` 交给系统安装器。
- 清单格式、发布流程与边界场景见 [`docs/UPDATE.md`](UPDATE.md)。

## 4. 测试策略

| 层 | 内容 | 命令 |
|---|---|---|
| crypto | 协议向量 + 负例（错 tag、全零 ss、seq 回退、超长帧） | `./gradlew :core:crypto:test` |
| 编解码 | 帧序列化/反序列化往返 + 边界长度 | `./gradlew :core:network:test` |
| repository / 状态机 | 房间状态迁移、错误态、SecureChannel 握手 | `./gradlew :core:data:testDebugUnitTest` |
| update | 清单解析、语义化版本比较、检查间隔/跳过规则 | `./gradlew :feature:update:testDebugUnitTest` |
| 全量 | 上述测试 + debug 构建 | `./gradlew test assembleDebug` |

UI instrumentation 测试尚未纳入 CI。

## 5. 与 Web 的行为差异

| 项 | Web | Android |
|---|---|---|
| 房间寻址 | 长随机 roomId + 链接 | 8 位数字码，口头传递 |
| 邀请方式 | 复制链接 / 二维码 | 只能打电话或当面说 |
| 准入 | 知道 roomId 即可进 | ticket + 座位原子占位，第 3 人必拒 |
| 消息编码 | JSON + base64（膨胀 33%） | 二进制帧 |
| 密钥派生 | 单一 AES 密钥 | 双方向密钥 + 确认 + SAS |
| 重放防护 | 无 | `seq` 单调 + AAD |
| 图片上限 | 压缩到 0.5 MB | 明文 ≤512 KiB |
| 退出语义 | 断开连接 + 清状态 | `BYE` 立即销毁双方房间 |
| 一次性消息 | 有 | 无（产品已确认取消） |
| 语言 | 5 种（TS 内） | 5 种（`values-*`） |

## 6. 工具链

| 工具 | 版本 | 说明 |
|---|---|---|
| JDK | 21（字节码目标 17） | AGP 9 要求 JDK 17+ |
| Gradle | 9.9.1（wrapper 锁定） | AGP 9 最低 9.1.0 |
| AGP | 9.5.3 | 支持 compileSdk 37.2 |
| Kotlin | 2.4.21 | 使用 AGP 9 内置 Kotlin |
| Compose BOM | 2026.11.01 | |
| Navigation 3 | 1.2.2 | |
| compileSdk | 37.2（`compileSdk = 37` + `compileSdkMinor = 2`） | |
| targetSdk | 36 | 升级前先过 Android 17 行为变更清单 |
| minSdk | 26 | |
| build-tools | 37.0.0 | |

`jvmTarget` 由内置 Kotlin 取 `android.compileOptions.targetCompatibility`，不需要手写。

## 7. 已知偏离

| # | 偏离 | 原因 | 回滚 |
|---|---|---|---|
| D5 | 未引入 Hilt，使用手写依赖容器 | 当前模块还没有需要注解处理的 ViewModel 规模；KSP 与 Kotlin 版本已解耦，但暂不增加首轮排错面 | 引入 Hilt 前先跑一次最小 KSP 验证，再统一改 `:app` 容器与 ViewModel 构造 |
