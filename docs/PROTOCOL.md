# ZeroChat 协议 ZC/1（Android 优先）

**状态：已实现（ZC/1 冻结）**

实现位于 `packages/android` 与 `packages/relay`。帧格式、字节序、KDF 标签与帧类型编号已冻结，不得改动。任何不兼容改动必须升到 `ZC/2` 并换路径 `/v2`。

---

## 0. 适用范围

- 目标形态：**两台设备、一次性房间、1:1、双端在线、服务端零持久化**。
- 用户流程：A 创建房间 → 服务端生成 8 位码 → A 用电话把码告诉 B → B 输入码加入 → 双端握手 → 收发加密文字/图片 → 任一方退出即销毁。
- **不与现有 Web 端互通。** 现有 `packages/shared` 的 `nonce‖ciphertext` base64 格式、`IMAGE:mime\0` 明文封装、`HKDF(salt=roomId, info="zerochat-room-key")` 全部不复用，两套实现独立部署。
- 非目标：多人群聊、离线消息、历史记录、账号体系、多设备同步、推送。

---

## 1. 术语

| 术语 | 含义 |
|---|---|
| `code` | 8 位十进制码，用户口头传递，**仅用于定位房间**。不是密钥。 |
| `roomId` | 服务端生成的 128-bit 标识（base64url 22 字符），内部使用，作为 KDF 的 salt 输入。不展示给用户。 |
| seat | 座位，`A` 为创建者，`B` 为加入者。各一个，共两个。 |
| `ticket` | 服务端签发的一次性入房凭证（32 字节），30 秒有效，绑定 seat。 |
| `resumeToken` | 服务端在 `HELLO` 时下发（32 字节），在服务端宽限期内（默认 60 秒）可用于重连恢复座位。 |
| SAS | 6 位安全码，由会话密钥派生，供两人口头核对。 |

---

## 2. 传输与分帧

- 单条 WebSocket 连接，路径 `/v1/ws`。**必须 TLS（wss）**。
- 应用层只使用 **binary frame**。收到 text frame 视为协议错误，发送 `ERROR(PROTOCOL)` 后断开。
- 帧格式：

```
[0] version     1 byte  固定 0x01
[1] type        1 byte  见 2.1
[2..] payload   变长    依赖 WS 帧边界，无显式长度前缀
```

- 单帧上限 **1 MiB**。超限立即断开，不尝试续读。
- WebSocket 分片（continuation）必须由库自动合并后再交给协议层。
- 心跳使用 WS ping/pong（30 秒空闲后 ping，10 秒内无 pong 视为断开）。心跳不占应用帧。
- 所有多字节整数一律 **大端（网络序）**。

### 2.1 帧类型

| type | 名称 | 方向 | 服务端行为 |
|---|---|---|---|
| `0x01` | `HELLO` | C→S | 解析版本，校验，回 `HELLO_OK` |
| `0x02` | `HELLO_OK` | S→C | — |
| `0x03` | `UNSUPPORTED_VERSION` | S→C | 关闭连接 |
| `0x10` | `KEY_INIT` | C↔C | **原样转发**给对端 |
| `0x11` | `KEY_RESP` | C↔C | 原样转发 |
| `0x12` | `KEY_CONFIRM` | C↔C | 原样转发 |
| `0x13` | `KEY_CONFIRMED` | C↔C | 原样转发 |
| `0x20` | `TEXT` | C↔C | 原样转发 |
| `0x21` | `IMAGE` | C↔C | 原样转发 |
| `0x22` | `FILE` | C↔C | 原样转发 |
| `0x30` | `TYPING` | C↔C | 原样转发 |
| `0x31` | `ACK` | C↔C | 原样转发 |
| `0x40` | `BYE` | C→S | 销毁房间，广播 `ROOM_CLOSED` |
| `0x50` | `PEER_JOINED` | S→C | — |
| `0x51` | `PEER_LEFT` | S→C | — |
| `0x52` | `ROOM_CLOSED` | S→C | — |
| `0x53` | `SESSION_RESET` | S→C | 要求重新握手 |
| `0x7F` | `ERROR` | S→C | — |

**关键约束：服务端不得解析 `0x10`–`0x30` 的 payload，也不得记录其内容。** 这就是"盲中继"的全部含义。

### 2.2 payload 定义

| 帧 | payload |
|---|---|
| `HELLO` | `minVersion:1` `version:1` |
| `HELLO_OK` | `version:1` `seat:1` `peerPresent:1` `resumeToken:32` |
| `UNSUPPORTED_VERSION` | `supportedMin:1` `supportedMax:1` |
| `KEY_INIT` | `pubA:32`（X25519 公钥，原始 32 字节） |
| `KEY_RESP` | `pubB:32` |
| `KEY_CONFIRM` | `tag:32` |
| `KEY_CONFIRMED` | `tag:32` |
| `TEXT` | `seq:8` `ct:变长` |
| `IMAGE` | `seq:8` `ct:变长` |
| `FILE` | `seq:8` `ct:变长` |
| `TYPING` | 空 |
| `ACK` | `seq:8`（被确认消息的序号，**明文**） |
| `PEER_JOINED` | `seat:1` |
| `PEER_LEFT` | `seat:1` `reason:1`（0=正常离开 1=超时 2=连接断开） |
| `ROOM_CLOSED` | `reason:1`（0=对方销毁 1=过期 2=双方离线 3=超时未配对） |
| `ERROR` | `code:2` `retryAfterSec:2` |

---

## 3. 握手

### 3.1 前置条件

- seat A 已通过 `POST /v1/rooms` 拿到 ticket，seat B 已通过 `POST /v1/rooms/{code}/join` 拿到 ticket。
- 两条 WS 连接均已通过 `HELLO`，且都收到 `peerPresent=1`。

### 3.2 步骤

```
A                                   B
|-- KEY_INIT(pubA) --------------->|   1 RTT
|<--------------- KEY_RESP(pubB) ---|
|-- KEY_CONFIRM(tagA) ------------>|   1 RTT
|<------------ KEY_CONFIRMED(tagB) -|
       双方进入 READY
```

1. A 生成临时 X25519 密钥对 `(skA, pubA)`；B 同理 `(skB, pubB)`。**每次连接、每次重连都重新生成**，绝不复用、绝不落盘。
2. A 发送 `KEY_INIT(pubA)`。B 收到后发送 `KEY_RESP(pubB)`。
3. 双方计算：

```
ss   = X25519(sk_self, pub_peer)            // 32 字节
若 ss 全零 → 立即中止（无效点/小标量），发 ERROR(HANDSHAKE_FAILED) 并断开

T    = "ZC/1" || 0x00 || roomId(16B) || pubA(32B) || pubB(32B)
salt = SHA-256(T) || prk = HKDF-Extract-SHA256(salt, ss)

kA2B = HKDF-Expand-SHA256(prk, "ZC/1 k a2b",      32)
kB2A = HKDF-Expand-SHA256(prk, "ZC/1 k b2a",      32)
kcA  = HKDF-Expand-SHA256(prk, "ZC/1 confirm a",  32)
kcB  = HKDF-Expand-SHA256(prk, "ZC/1 confirm b",  32)
sasB = HKDF-Expand-SHA256(prk, "ZC/1 sas",        8)
sas  = (sasB[0..3] as u32 BE) mod 1_000_000        // 6 位，左侧补零
fingerprint = base32(SHA-256(T))[0..26]            // 可选展示
```

4. A → B：`tagA = HMAC-SHA256(kcA, "confirm a" || T)`（恰好 32 字节）。
5. B 校验 `tagA`；失败则 `ERROR(HANDSHAKE_FAILED)` + `BYE`。成功后 B → A：`tagB = HMAC-SHA256(kcB, "confirm b" || T)`。
6. A 校验 `tagB`；失败同样中止。成功后双方进入 `READY`，方向密钥按 seat 绑定：
   - seat A 发送用 `kA2B`，接收用 `kB2A`
   - seat B 发送用 `kB2A`，接收用 `kA2B`

### 3.3 握手期间的数据帧

- `READY` 之前双方**不得**发送 `TEXT`/`IMAGE`/`TYPING`。收到即 `ERROR(PROTOCOL)` 并断开。
- 握手超时 15 秒 → `ERROR(HANDSHAKE_TIMEOUT)` 并断开。

### 3.4 SAS 的使用

- `READY` 时双端在标题栏显示 6 位 SAS，并在首次进入房间时提示一次："如对方在电话中，请核对 123 456"。
- **非阻塞**：不核对也能聊天。这是纵深防御，不是门槛。
- 双方显示的 SAS 必须一致；不一致说明存在中间人，应立即退出。
- 残余风险：攻击者对每次会话猜中 SAS 的概率约 10⁻⁶。

---

## 4. 消息加密

| 项 | 规定 |
|---|---|
| 算法 | AES-256-GCM |
| 密钥 | 方向密钥（见 3.2 第 6 步），每条连接独立 |
| nonce | `0x00000000` ‖ `seq` (8 字节 BE)，共 12 字节 |
| AAD | `"ZC/1"` ‖ `type` ‖ `seq`(8B BE) |
| tag | 16 字节，附在密文尾部（GCM 标准输出） |
| seq | 每方向从 `0` 开始，每条消息 `+1`；接收方要求 `seq == expected` |
| 顺序 | 不做重排；WS 保证有序，`seq` 只用于发现丢失与重放 |

- **消息密钥绝不复用 nonce**：`seq` 严格递增，且不允许回绕。达到 `2^32` 条时强制重新握手（实际不可达）。
- `seq` 不匹配 → `ERROR(SEQ_REPLAY)` 并断开连接（不做容错重排，避免计数器污染）。
- 明文上限：
  - `TEXT`：32 KiB（UTF-8）
  - `IMAGE`：2 MiB（客户端把源图缩到 2048px 内再压成 WebP）
  - `FILE`：10 MiB
  - 单帧上限 **12 MiB**。再大的文件不做分片，直接拒绝（见 §7 的取舍）。

### 4.1 明文格式

- `TEXT`：UTF-8 原始字节，不加任何前缀。
- `IMAGE`：

```
[0]      mimeLen    1 byte
[1..]    mime       mimeLen bytes, ASCII，仅允许 image/jpeg、image/webp、image/png
[..]     width      2 bytes BE
[..]     height     2 bytes BE
[..]     bytes      剩余全部
```

`FILE`（图像之外的文件，如 PDF、压缩包）：

```
[0]      nameLen   1 byte
[1..]    name      UTF-8，建议 ≤ 80 字节（超出由客户端截断）
[..]     mimeLen   1 byte
[..]     mime      ASCII
[..]     bytes     剩余全部
```

注意：**`0x22` 是对 ZC/1 的增量扩展**。不认识该类型的客户端在解码阶段会断开连接，
这是刻意的（宁可失败也不静默丢弃）。当前只有自家客户端，随版本一起更新即可；
若将来出现无法同步升级的旧端，再考虑升 ZC/2 做版本协商。

这里刻意去掉了旧格式里 `IMAGE:`/`IMAGE_TEXT:` 前缀加 `\0` 扫描加 4 字节长度的做法（旧实现见 `packages/shared/src/crypto/aes.ts` 的调用方与 `packages/frontend/src/hooks/useChatCrypto.ts:86-108`）——那套格式靠字符串前缀嗅探，解析脆弱且无法表达宽高。

---

## 5. 房间生命周期

```
WAITING(60s) --B 加入--> ACTIVE --任一方 BYE--> DESTROYED
     |                      |
     |                      +--一方掉线--> DISCONNECTED(60s) --resume--> ACTIVE(重新握手)
     |                                          |
     +--超时--> DESTROYED(3)                    +--超时--> DESTROYED
                            ACTIVE 空闲 10min --> DESTROYED(2)
```

- **WAITING**：只有 A 在线。60 秒内无 B 加入 → 销毁，A 收到 `ROOM_CLOSED(3)`。
- **ACTIVE**：两人都在。10 分钟无数据帧 → 销毁。
- **DISCONNECTED**：一方 socket 断开，向另一方发 `PEER_LEFT(seat, 2)`。60 秒内可用 `resumeToken` 重连；重连成功后向双方发 `SESSION_RESET`，**必须重新握手**（旧密钥与 seq 全部作废）。
- **用码重进**：掉线后也可以用同一个码重新调用 `POST /v1/rooms/{code}/join`，拿到空座位的 ticket（优先 seat 1；seat 0 空着时也允许，码是唯一凭证）。新连接完成 `HELLO` 后，服务端给对端补发 `PEER_JOINED`（这条路径没有 `SESSION_RESET`），双方必须丢弃旧密钥、由 seat A 重新发起握手。
- **DESTROYED**：立即删除房间元数据与 `code → roomId` 索引，广播 `ROOM_CLOSED(reason)` 并关闭两条连接。
- `code` 在房间销毁后立即释放，可被新房间复用。
- **服务端不存消息**，只转发；内存中只有房间元数据、seat 状态、限流计数。

---

## 6. 错误码

| code | 名称 | 客户端处理 |
|---|---|---|
| `0x0001` | `ROOM_NOT_FOUND` | 提示"码不对或房间已消失"，停留在输入页 |
| `0x0002` | `ROOM_FULL` | 提示"房间里已经有人了" |
| `0x0003` | `ROOM_EXPIRED` | 提示"房间已过期"，回首页 |
| `0x0004` | `BAD_TICKET` | 静默重试一次，仍失败则回首页 |
| `0x0005` | `RATE_LIMITED` | 按 `retryAfterSec` 倒计时后再允许操作 |
| `0x0006` | `PROTOCOL` | 断开并提示"连接异常" |
| `0x0007` | `HANDSHAKE_FAILED` | 断开并提示"安全协商失败"，绝不明文降级 |
| `0x0008` | `HANDSHAKE_TIMEOUT` | 断开 |
| `0x0009` | `SEQ_REPLAY` | 断开（可能是攻击，也可能是严重 bug） |
| `0x000A` | `MSG_TOO_LARGE` | 提示"图片过大" |
| `0x000B` | `UNSUPPORTED_VERSION` | 引导升级 App，**不允许降级连接** |
| `0x000C` | `SESSION_RESET` | 静默重新握手 |
| `0x000D` | `SERVER_BUSY` | 提示稍后重试 |

错误文案一律在客户端 `strings.xml` 里，按 code 映射。**服务端不下发人类可读文案**（现有后端把中文硬编码进响应体，例如 `packages/backend/src/api/message.ts:42`、`api/room.ts:28`，原生端无法本地化，这个坑不再犯）。

---

## 7. 威胁模型

**防得住：**

- 服务端读取内容：它只转发密文，且协议禁止记录 payload。
- 被动网络监听：TLS + E2EE。
- 无码者进入：需要 ticket，ticket 需先通过码换取，且有严格限流。
- 重放：单向 `seq` + AAD 绑定。
- 降级攻击：版本协商失败即断开，不提供明文回退路径。
- 退出后残留：房间元数据立即删除，消息从未落库。

**防不住（必须知情）：**

- **掌握 8 位码的主动攻击者**：枚举成功即进房。8 位 + 10 次/分/IP 使单 IP 在一个 60 秒窗口内命中概率约 10⁻⁷；分布式攻击成功率随 IP 数线性上升。SAS 核对是唯一额外防线。
- **抢座**：攻击者先进去，真正的对方被 `ROOM_FULL` 挡在门外。此时"两人正在通电话"这件事本身就是检测手段（对方会说"我进不去"）。
- 设备被控、系统级截屏（`FLAG_SECURE` 只是平台限制，非密码学保证）。
- 流量时序与长度分析（可推测图片大小、聊天活跃度）。
- 服务端拒绝服务、服务端主动替换公钥（SAS 不一致可发现）。
- **8 位码不是密钥**：绝不可用它派生任何加密密钥。10⁸ 空间可穷举。
- 会话内不做密钥轮换（v2 议题）。

---

## 8. 版本与兼容

- `HELLO` 携带 `minVersion` 与 `version`。服务端支持区间 `[1,1]`。
- `minVersion > 1` 或 `version < 1` → `UNSUPPORTED_VERSION` + 关闭。
- 任何字段语义变化 → `ZC/2`，路径 `/v2`。
- 客户端必须实现"服务端要求升版"的可交互降级：提示升级，不允许"凑合连"。

---

## 9. 测试向量（实现的唯一判据）

必须提交 `docs/vectors/zc1.json`，内容由参考实现生成并交叉核对（建议：Kotlin `:core:crypto` 生成 + 一份 20 行 Node 脚本独立复算）：

1. 固定 seed 的 X25519 密钥对 × 2 组（含公钥）。
2. 握手中间值：`roomId`、`pubA`、`pubB` → `ss`、`salt`、`prk`、`kA2B`、`kB2A`、`kcA`、`kcB`、`sas`、`tagA`、`tagB`（全部 hex）。
3. `TEXT` 消息：`seq=0` 的完整密文（hex）。
4. `IMAGE` 消息：`seq=1` 的密文长度 + 前 16 字节。
5. 负例：错误 tag、全零 `ss`、`seq` 回退、超长帧。

运行方式：`./gradlew :core:crypto:test`。

**没有向量通过，就不算"实现正确"。** 这也是替代"Web 端已跑通"这份免费基线的唯一手段。

---

## 10. 与旧 Web 协议的差异

| 项 | 旧（Web，`packages/shared`） | 新（ZC/1） |
|---|---|---|
| 密钥派生 | `HKDF(ss, salt=UTF8(roomId), info="zerochat-room-key")` 单一密钥 | 双方向密钥 + 两个 confirm key + SAS，transcript 绑定 |
| salt | 客户端自造（`useChatCrypto.ts:28-31`），服务端下发的 salt 字段实际未使用 | `SHA-256(T)`，T 含 roomId 与双方公钥 |
| nonce | 每条消息随机 12 字节 | 每方向计数器，杜绝复用 |
| 认证 | 无（公钥谁广播谁算） | 双向 key confirmation + SAS |
| 帧 | JSON 文本 + base64（膨胀 33%），`maxPayload 1MiB` | 二进制帧，无 base64 |
| 图片 | `IMAGE:mime\0[len][bytes]` 字符串嗅探 | 类型化明文头（mime/宽/高） |
| 序号/重放 | 无 | `seq` 单调 + AAD 绑定 |
| 房间准入 | 知道 roomId 即可进（`handler.ts:41-49`） | ticket 单次 + 座位原子占位 + 第三连接必拒 |
| 版本 | 无 | `HELLO` 协商 |
| 错误 | 中文硬编码 | 错误码枚举，文案在客户端 |
| 服务端存储 | Redis 存房间元数据与 TTL | 内存 + 定时器（v1），无持久化 |
