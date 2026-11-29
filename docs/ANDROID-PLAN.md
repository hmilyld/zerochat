# Android 实施方案（定稿草案）

配套文档：`docs/PROTOCOL.md`（线格式）、`docs/BACKEND-CHANGES.md`（服务端）。
状态：PLAN 阶段定稿，等待最后 5 项开工会签（见 §8）。

---

## 1. 范围

**做**：创建房间 → 服务端生成 8 位码 → 电话告知 → 对方输码加入 → 双端握手（X25519 + 确认 + SAS）→ 收发加密文字/图片/输入提示 → 任一方退出即销毁。

**不做**：一次性消息、链接/二维码分享、App Links、账号、Token、推送（FCM）、埋点统计、多人群聊、历史记录、离线缓存、WebView。

**与 Web 的关系**：两套独立实现，独立部署，不互通。Web 版继续运营。

---

## 2. 技术选型

| 层 | 选型 | 说明 |
|---|---|---|
| 语言 | Kotlin 2.x | |
| UI | Jetpack Compose + Material 3 | 品牌色 `#2563eb` 保留，组件全原生 |
| 导航 | Navigation 3（单 Activity） | 若开工时 N3 仍不稳定，退回 `navigation-compose 2.8.x`，仅动 NavHost |
| 状态 | ViewModel + StateFlow + `stateIn(WhileSubscribed(5_000))` | 不做一次性事件 |
| DI | Hilt | |
| HTTP | OkHttp + Retrofit + kotlinx.serialization | 只有 3 个端点 |
| WS | OkHttp `WebSocket` + `callbackFlow` | 手写连接状态机（这是本项目最容易出错的地方之一） |
| 存储 | DataStore Preferences（仅主题/语言） | **不存消息、不存密钥、不存 code** |
| 图片 | Photo Picker（`PickVisualMedia`）+ 系统相机 Intent + `Bitmap.compress(WEBP_LOSSY)` | 不用 CAMERA 权限做预览，权限最小化 |
| 加密 | BouncyCastle（X25519）+ JCA（AES-GCM / HMAC-SHA256 / PBKDF2） | 见 §4 |
| 测试 | JUnit4 + kotlinx-coroutines-test + Turbine + MockWebServer | |
| 构建 | Gradle KTS + version catalog | `minSdk 26`，`targetSdk` 取 2026 年 Play 新应用要求（开工时按 Play Console 实际值锁定） |

---

## 3. 模块划分

```
:app
:core:crypto      // 纯 Kotlin，无 Android 依赖，可 JVM 单测
:core:network     // 帧编解码 + HTTP/WS 客户端 + 传输抽象
:core:data        // RoomRepository / ChatRepository / 会话状态
:core:designsystem// 主题、色板、字体、通用组件
:feature:room     // 创建 / 8 位码展示 / 输码加入 / 错误态
:feature:chat     // 消息列表 / 输入 / 图片 / SAS / 退出确认
```

依赖方向：`feature → data → network/crypto`，`crypto` 不依赖 Android，`app` 只做装配。**不预建空模块**，`domain` 层在逻辑真的跨 ViewModel 复用时再抽。

---

## 4. 关键设计决策

### 4.1 加密实现

- X25519：BouncyCastle `org.bouncycastle:bcprov-jdk18on`（Android JCA 在 minSdk 26 上没有可靠的 X25519）。
- AES-256-GCM：JCA `Cipher("AES/GCM/NoPadding")`（硬件加速，不要用软件实现）。
- HKDF-SHA256：JCA `Mac("HmacSHA256")` 手写 RFC 5869（约 15 行，比引库更可控）。
- PBKDF2：本协议不用（旧的密码包裹功能随一次性消息一起取消），**不要为了"以后可能用"提前引入**。
- 所有密钥只在内存，`ByteArray` 用完清零；**不落盘、不进日志、不进崩溃报告**。
- 加密在 `Dispatchers.Default`；单条消息 512KiB 以内，不需要 isolate。

### 4.2 传输抽象

```kotlin
interface RoomTransport {
    fun connect(ticket: String): Flow<LinkEvent>
    suspend fun send(frame: OutFrame)
}
```

v1 只有 `WsRoomTransport`。保留接口是为了 v2 直连（WebRTC）时不动 UI 与加密层，成本 0.5 天。

### 4.3 会话状态机

```
Idle → Creating → WaitingPeer(60s 倒计时) → Joining → Handshaking → Ready
                                                    ↓            ↓
                                              PeerLeft / Closed / Error
```

- 倒计时用服务端 `expiresAt` 校正，不信任本地计时（现有 Web 端用固定 3600 秒本地倒计时，见 `packages/frontend/src/pages/ChatRoom.tsx:122-132`，与服务端 TTL 不同步，这个错不重犯）。
- `SESSION_RESET` → 丢弃旧密钥与 seq，静默重新握手，UI 显示"正在重新建立安全连接"。

### 4.4 图片

- 选图后立刻在后台压到 **≤512 KiB 明文、最长边 ≤1600px、WebP**，超限则再次降质。
- 不允许多选、不允许原图。
- 发送前检查最终密文长度，超 1 MiB 帧上限则拒绝并提示（不要发出去再被断开）。

### 4.5 安全加固

- `FLAG_SECURE` 默认开启（禁截屏、最近任务预览空白）。若用户要求允许截图，作为设置项，但默认关不掉的是"退出即清空内存"。
- `network_security_config`：`cleartextTrafficPermitted=false`，只允许生产域名。
- 不申请多余权限：无 CAMERA（用系统相机）、无 READ_EXTERNAL_STORAGE（用 Photo Picker）、无通知权限（v1 无推送）。
- 房间销毁时清空 `ChatRepository` 的内存态与所有 `ByteArray`。

---

## 5. 里程碑（定稿）

| 里程碑 | 交付物 | 验收标准 | 依赖 | 预估 |
|---|---|---|---|---|
| **M0** 骨架与 CI | Gradle KTS + version catalog + 7 模块 + M3 主题（品牌色）+ 5 语言资源 + `android` CI job | `./gradlew :app:assembleDebug` 与 `./gradlew test` 绿；CI 绿；三个空 destination 可导航 | 无 | 1.5d |
| **M1** 加密与向量 | `:core:crypto`：X25519 / HKDF / AES-GCM(计数器 nonce) / 握手派生 / SAS；`docs/vectors/zc1.json` 全绿 | 向量 100% 通过；Node 独立复算一致 | 无（可与 M0 并行） | 2d |
| **M2** 网络与房间 | 帧编解码 + Retrofit（3 端点）+ ticket + `RoomRepository` + 创建/倒计时/输码/加入/全部错误态 | 2 人可进、第 3 人被拒且文案准确、60s 过期、429 有倒计时 | relay R1/R2（或 mock） | 3d |
| **M3** 握手与聊天 | X25519 握手 + 双向确认 + SAS 展示 + 文本/图片/typing + 重连宽限 + 退出销毁 | 断网 60s 内可恢复并重新握手；seq 错乱会断开；图片不超帧上限；SAS 双端一致 | M1 + M2 + relay R2 | 4d |
| **M4** 体验与无障碍 | 暗色/字体缩放/RTL/edge-to-edge/48dp/WindowSizeClass/FLAG_SECURE/空态与错误插画 | TalkBack 可独立完成"创建→进房→发消息→退出" | M3 | 2d |
| **M5** 测试与发布 | repository/ViewModel 单测 + 关键路径 UI 测试 + 本地签名配置（keystore 不入库）+ **自签名 APK 分发**（推 `v*` 标签后由 CI 构建并发布 GitHub Release） | 一条命令跑全测；已签名 APK 可覆盖安装 | M0–M4 | 2d |

合计 **14.5 人日**客户端；relay 4~5 人日（并行）。日历时间约 **3 周**。

**关键路径**：M1（加密）→ M3（握手与聊天）。M1 必须最先完成，因为它是唯一"错了要推倒重来"的部分。

**进度**：M0、M1 已完成。M1 交付 21 个单测（crypto 17 + network 4），其中 12 个用例与 `docs/vectors/generate.mjs` 的 Node 参考实现逐字节比对；`assembleRelease`（R8 + lintVital）已通过。

**M2 已完成**：relay（`packages/relay`）R0–R3 落地；客户端传输层、`RoomRepository`、`RoomViewModel` 与三个页面全部接通。

**M4 进行中**：断线恢复（resume token + `SESSION_RESET` 重建通道）、图片收发（Photo Picker + 1600px/WebP/500 KiB 压缩 + 异步解码渲染）、`FLAG_SECURE`、release 禁明文的 network security config 已完成。**M4 已完成**：5 种语言、相机拍摄（`ACTION_IMAGE_CAPTURE` + FileProvider，不申请 CAMERA 权限）、房间码按位朗读的无障碍处理。**剩余且需要设备/模拟器**：TalkBack 实测与 Baseline Profile 生成。

**M3 已完成**：`SecureChannel` 驱动 X25519 握手（KEY_INIT/RESP/CONFIRM/CONFIRMED）、校验双方确认标签、派生方向密钥并暴露 6 位安全码；仓库层完成文本加解密与消息列表。40 个单测全绿，其中 `RoomRepositoryLinkTest` 用两个仓库实例跑完整握手并比对安全码，`RelayEndToEndTest` 启动真实 relay。`assembleRelease` 通过。剩余：图片收发与 `SESSION_RESET` 后的自动重握手（M4）。

---

## 6. 测试策略

| 层 | 内容 | 命令 |
|---|---|---|
| crypto | 全部测试向量 + 负例（错 tag、全零 ss、seq 回退、超长帧） | `./gradlew :core:crypto:test` |
| 编解码 | 帧序列化/反序列化往返 + 边界长度 | `./gradlew :core:network:test` |
| repository | MockWebServer + 假 `RoomTransport`，覆盖 404/409/410/429 与状态迁移 | `./gradlew :core:data:test` |
| ViewModel | Turbine 断言 `StateFlow`，含倒计时与重连 | `./gradlew :app:test` |
| UI | 两条关键路径：创建→等待→销毁；输码→错误→重试 | `./gradlew :app:connectedDebugAndroidTest`（可选入 CI） |
| 全量 | 上述全部 | `./gradlew test` |

优先 fake 而非 mock；断言 `value` 或 Turbine `awaitItem()`；不测 Compose 内部实现细节。

---

## 7. Android 最佳实践对照

| 项 | 状态 | 说明 |
|---|---|---|
| 三层架构、单向依赖 | 遵守 | `feature → data → network/crypto`；crypto 无 Android 依赖 |
| repository 是唯一数据出口 | 遵守 | UI 不碰 OkHttp/DataStore |
| UDF（StateFlow 下行、方法调用上行） | 遵守 | 不用 Channel / SingleLiveEvent |
| `stateIn(WhileSubscribed(5s))` | 遵守 | |
| ViewModel 不持 Context | 遵守 | 需要资源时用 `Application` 注入或 UI 层取 |
| 生命周期（`repeatOnLifecycle` / `collectAsStateWithLifecycle`） | 遵守 | 不 override Activity 生命周期做 UI 工作 |
| 结构化并发 | 遵守 | 注入 dispatcher，WebSocket 用 `callbackFlow` + `awaitClose` |
| DI | 遵守 | Hilt；crypto 构造器注入 |
| **SSOT / 离线优先** | **偏离（已确认）** | 服务端与客户端都不持久化消息，内存态为唯一来源。理由是"退出即销毁"的产品承诺 |
| 离线可用 | **偏离（已确认）** | 在线优先；断网 60 秒宽限后重连需重新握手 |
| 安全 | 遵守（部分项不适用） | 无 token 可存；FLAG_SECURE 默认开；禁明文；密钥不落盘 |
| 性能 | 遵守 | R8 full mode、Baseline Profile、Coil 按尺寸加载、LazyColumn 带 key |
| 无障碍 | 遵守 | 48dp、对比度、contentDescription、字体缩放、RTL、不锁方向 |
| 测试 | 遵守 | 见 §6 |
| 构建发布 | 遵守 | Gradle KTS + version catalog；签名从本地 `keystore.properties` 读取，密钥不入库；**自签名 APK**（不上架商店，故无 AAB/轨道要求） |

---

## 8. 开工前需要签的 5 项

| # | 事项 | 结论 | 影响 |
|---|---|---|---|
| 1 | 包名 | **已确认：`com.hmilyld.zchat`** | M0 之后改成本高（清单/签名/深链全要动） |
| 2 | 仓库位置 | **已确认：`packages/android`（单仓，Web 不动）** | 零部署改动；见 §11 |
| 3 | SAS 展示方式 | 标题栏常驻 + 首次进房提示一次，**非阻塞** | 阻塞会显著伤 UX；不展示则失去唯一纵深防御 |
| 4 | 签名密钥归属 | **已确认：本地自签名，不上架商店**。`packages/android/release.keystore` 与 `keystore.properties` 已生成并 gitignore，需离线备份 | 丢失即无法覆盖升级已装应用 |
| 5 | relay 由谁实现 | 我按 `docs/BACKEND-CHANGES.md` 写，或你交给后端同事 | 决定 R0–R4 是否排进同一里程碑 |

---

## 9. 风险登记

| 风险 | 影响 | 缓解 |
|---|---|---|
| 握手实现与协议文档有偏差 | 双端连不上，且难以定位 | `docs/vectors/zc1.json` 作为唯一判据；先跑向量再联调 |
| 重连时序竞态（SESSION_RESET 与旧帧交错） | 解密失败、seq 错乱断开 | 重连后**无条件**丢弃旧密钥、seq 归零、重新握手；旧连接上的帧一律丢弃 |
| 8 位码被分布式枚举 | 抢座 | 严格限流（10/min/IP）+ SAS 核对 + 60s 窗口短 |
| 反代把 WS 长连接切掉 | 无故掉线 | `proxy_read_timeout ≥ 120s`，心跳 30s |
| 图片压缩在低端机耗时 | 发送卡顿 | 压缩放 `Dispatchers.Default`，UI 显示进度，超时 10s 放弃 |
| 无历史可对照（Web 不互通） | 回归只能靠测试 | 向量 + 协议单测 + 状态机单测全部进 CI |

---

## 10. 与 Web 端的行为差异（交付时需同步给用户/运营）

| 项 | Web | Android |
|---|---|---|
| 房间寻址 | 长随机 roomId + 链接 | 8 位数字码，口头传递 |
| 邀请方式 | 复制链接 / 二维码 | 只能打电话或当面说 |
| 准入 | 知道 roomId 即可进 | ticket + 座位原子占位，第 3 人必拒 |
| 消息编码 | JSON + base64（膨胀 33%） | 二进制帧 |
| 密钥派生 | 单一 AES 密钥 | 双方向密钥 + 确认 + SAS |
| 重放防护 | 无 | `seq` 单调 + AAD |
| 图片上限 | 压缩到 0.5MB | 明文 ≤512KiB（体验一致） |
| 退出语义 | 断开连接 + 清状态 | `BYE` 立即销毁双方房间 |
| 一次性消息 | 有 | **无**（产品已确认取消） |
| 语言 | 5 种（TS 内） | 5 种（`values-*`） |

---
## 11. 仓库布局与工具链

最终形态：**单仓，两套工具链并存**，不建 `web/` 目录，也不建第二个仓库。

```
zerochat/
├─ packages/
│  ├─ shared/  backend/  frontend/   # Web 侧，保持原状，一个文件都不动
│  ├─ android/                       # 新增：Gradle 工程（本方案）
│  └─ relay/                         # 新增（M2）：ZC/1 服务，独立 package.json
├─ docs/                             # 协议与方案（跨端）
├─ Dockerfile  docker-compose.yml  Makefile
├─ .dockerignore                     # 新增：排除 packages/android 与构建产物
└─ .github/workflows/{ci.yml, android.yml}
```

`Dockerfile` 是逐目录 COPY（`shared`/`backend`/`frontend`），`packages/android` 天然不进镜像；但仓库原先缺少 `.dockerignore`，整个目录（未来含 `.gradle/`、`build/`）会被当作构建上下文上传，因此补上。

### 11.1 工具链版本（M0 实测可用）

| 工具 | 版本 | 说明 |
|---|---|---|
| JDK | 21（字节码目标 17） | AGP 9 要求 JDK 17+ |
| Gradle | 9.9.1（wrapper 锁定） | AGP 9 最低 9.1.0 |
| AGP | 9.5.3 | 当前 9.x 稳定线；支持 compileSdk 37.2 |
| Kotlin | 2.4.21 | 走 AGP 9 **内置 Kotlin**，不再应用 `kotlin-android`；由 compose/serialization 插件把 KGP 对齐到 2.4.21 |
| Compose BOM | 2026.11.01 | |
| Navigation 3 | 1.2.2（stable） | API 以 jar 实际签名核对，不凭记忆 |
| compileSdk | 37.2（`compileSdk = 37` + `compileSdkMinor = 2`） | 最新 androidx 要求 ≥37.1；平台目录为 `android-37.2` |
| targetSdk | 36 | AGP 9 起不再默认等于 minSdk，必须显式声明；升 37 前需先过 Android 17 行为变更清单 |
| minSdk | 26 | |
| build-tools | 37.0.0 | |

`jvmTarget` 不需要手写：内置 Kotlin 默认取 `android.compileOptions.targetCompatibility`。

### 11.2 偏离项

| # | 偏离 | 原因 | 回滚 |
|---|---|---|---|
| D5 | M0 不引入 Hilt，改手写依赖容器 | M0 还没有 ViewModel，注解处理只会放大首轮排错面；KSP 2.3.x 已与 Kotlin 版本解耦，可用但没有必要现在引入 | M2 引入前先跑一次最小 KSP 验证，再统一改 `:app` 容器与 ViewModel 构造 |

### 11.3 relay 位置

`packages/relay`，与 `backend` 同为 TS + `ws`，共用 lockfile 与 Docker 构建方式；不放进 `packages/android`，避免 Node 与 Gradle 两套工具链在同一目录互踩。
