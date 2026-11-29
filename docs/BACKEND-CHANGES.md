# 后端改动清单（ZC/1 Relay）

配合 `docs/PROTOCOL.md` 使用。目标读者：实现 relay 的人。

---

## 0. 结论与策略

**不改造现有 `packages/backend`，新增一个独立服务。**

原因：

1. 现有 `/api/message`、`/api/room`、`/ws` 是 Web 端的活路径，改造必然破坏 Web（`packages/backend/src/index.ts:15-54`）。
2. 新协议与旧协议在帧格式、准入、密钥派生上全不兼容（见 `docs/PROTOCOL.md` §10），共存只能在"两套端点"层面共存，不如拆服务干净。
3. 新服务可以更小：没有一次性消息、没有 `serve -s` 静态站、没有 CORS、没有 Redis 依赖。

因此：

| 包 | 处置 |
|---|---|
| `packages/frontend` | **不动**，Web 继续独立运营 |
| `packages/backend` | **不动**，Web 的 API |
| `packages/shared` | **不动**，只服务 Web |
| `packages/relay` | **新增**，ZC/1 服务，供 Android 使用 |

若将来确认下线 Web，删除前三个包即可，`packages/relay` 不受影响。

**技术栈建议**：TypeScript + `ws`（与现有一致，运维方式可复用），不引框架；如果团队更熟 Kotlin，也可用 Ktor。两者都可，关键是**实现必须逐条对上 `PROTOCOL.md`**。

---

## 1. HTTP 端点

| 方法 路径 | 限流 | 请求 | 成功响应 | 错误 |
|---|---|---|---|---|
| `POST /v1/rooms` | 3/min/IP，单 IP 最多 3 个并发房间 | 空 | `201 {code:"48213907", roomId, ticket, expiresAt, graceMs, idleMs}` | 429 / 503（连试 5 次码都冲突） |
| `POST /v1/rooms/{code}/join` | 10/min/IP，全局 300/min | 空 | `200 {roomId, ticket, expiresAt, graceMs, idleMs}` | 404 `ROOM_NOT_FOUND` / 409 `ROOM_FULL` / 410 `ROOM_EXPIRED` / 429 |
| `GET /v1/health` | 无 | — | `200 {status:"ok", rooms:n}` | — |
| `WS /v1/ws?ticket=…` | 20 次/min/IP | — | 升级成功 | 401 `BAD_TICKET` |

要点：

- `code` 生成：CSPRNG 取 `0..99_999_999`，格式化为 **8 位、左补零**（`00482139` 合法）。唯一性用 `SET NX`（或内存 `Map` 的单线程原子判断），**冲突必须重新生成，绝不允许复用**，最多重试 5 次。
- `roomId`：128-bit CSPRNG，base64url 22 字符。
- `ticket`：32 字节 CSPRNG，**一次性**，`TICKET_MS`（默认 30 秒）过期，绑定 `{roomId, seat}`。校验后立即作废（先从表里删再加锁）。
- **座位释放**：连接断开后座位立即视为空闲，同一个 8 位码可以再次加入（客户端没有 resume token 时靠这条路回来）；未兑换的 ticket 到期后自动释放，不会把房间永久占满。
- `resumeToken`：与宽限期同长（`GRACE_MS`），一次性，座位已被新连接占用时拒绝。
- `expiresAt`：WAITING 阶段的截止时间（现在 + 3 分钟），仅用于 UI 倒计时。
- `graceMs` / `idleMs`：服务端当前的掉线宽限与空闲上限，供客户端在最后 30 秒显示倒计时。
  房间是否销毁仍以服务端帧为准，客户端不能用这两个值自行判定存活。
- **响应体里不得出现 code 以外的任何用户可读文案**，错误用状态码 + JSON `{"error":"ROOM_FULL"}` 形式。

---

## 2. WebSocket 接入

1. 校验 `ticket`（存在、未过期、未使用、seat 未占用），立即作废，绑定到连接。
2. 客户端 5 秒内必须发 `HELLO`，否则 `ERROR(PROTOCOL)` + 关闭。
3. 版本不在 `[1,1]` → `UNSUPPORTED_VERSION` + 关闭。
4. 回 `HELLO_OK`，payload 含 `seat`、`peerPresent`、`resumeToken`（32 字节 CSPRNG，60 秒有效，绑定 seat）。
5. **第三个连接一律拒绝**：无论 ticket 是否有效，只要两个 seat 都已占用就返回 `ROOM_FULL` 并关闭。这条是安全要求，不是产品偏好——超过 2 人时 1:1 加密模型失效。
6. `0x10`–`0x30` 帧：**原样转发给另一 seat，不解析、不记录**。
7. 其余帧由服务端处理（`BYE`、`HELLO`、ping/pong）。

`resumeToken` 用于 `WS /v1/ws?resume=…`：恢复原 seat，向双方发 `SESSION_RESET`，客户端必须重新握手。

---

## 3. 状态与存储

**v1：单进程内存。**

```ts
type Room = {
  roomId: string;
  code: string;                 // 8 位
  seats: { A?: Conn; B?: Conn };
  createdAt: number;
  state: 'WAITING' | 'ACTIVE' | 'DISCONNECTED' | 'DESTROYED';
  timers: { waiting?: Timer; idle?: Timer; grace?: Timer };
  lastActivity: number;
};
```

- 索引：`Map<roomId, Room>` + `Map<code, roomId>`。
- 定时器：`WAITING` 3min、`ACTIVE` 空闲 10min、`DISCONNECTED` 宽限 60s。销毁时**必须同时清掉三个定时器**，否则会泄漏。
- **不存消息**，任何帧的内容都不落盘、不进日志。
- 重启即清空：这符合"退出即销毁"的语义，是特性不是缺陷。
- 多实例需求出现时再加 Redis（`SET NX` 占位 + pub/sub 转发），接口不变。

---

## 4. 限流（必须实现，否则 8 位码可枚举）

| 维度 | 限制 | 超限处理 |
|---|---|---|
| `POST /v1/rooms` | 3/min/IP，并发房间 ≤3 | 429 + `Retry-After` |
| `POST /v1/rooms/:code/join` | 10/min/IP | 429 + `Retry-After` |
| 全局 join | 300/min | 429 |
| `WS /v1/ws` 建连 | 20/min/IP | 401/429 |
| WS 握手帧（`0x10`–`0x13`） | 10/min/连接 | `ERROR(RATE_LIMITED)` + 断开 |
| WS 数据帧（`0x20`–`0x30`） | 120/min/连接 | `ERROR(RATE_LIMITED)` + 断开 |

**必须正确取客户端 IP。** 现有后端用 `req.ip` 但没设 `trust proxy`（`packages/backend/src/index.ts:24-44`），部署在反代后面会让所有用户共享一个"代理 IP"，限流要么全放行要么全拦死。新服务要求：

- 反代设置 `X-Forwarded-For`，relay 校验来源并只信任最近一跳；
- 或直接在 relay 层用连接对端 IP（放弃反代）。

这条不做，8 位码的安全性直接归零。

---

## 5. 必须做对的六件事（逐条验收）

| # | 要求 | 验收方法 |
|---|---|---|
| 1 | `code` 原子占位，冲突重生成，销毁即释放 | 并发创建 1000 次不出现重复 code |
| 2 | `ticket` 单次使用、30s 过期、绑定 seat | 复用同一 ticket 第二次必失败 |
| 3 | 第三个连接必拒 | 用三个 ticket 试，第三个 409 |
| 4 | `WAITING` 3min、`DISCONNECTED` 60s、空闲 10min 三个超时都生效 | 定时器单测 + 手动计时 |
| 5 | 销毁时广播 `ROOM_CLOSED` 并关闭两条连接 | 一方 `BYE`，另一方 1s 内收到并断开 |
| 6 | 日志不含 code / ticket / payload | 抓一次完整会话日志做审阅 |

---

## 6. 部署与运维

- 单容器即可：`relay`（无静态站、无 Redis）。若与现有镜像合并，注意端口不要冲突（现有 3001/5173/6379 已被占用，建议 relay 用 3002）。
- **TLS 必须在反代终止**；`/v1/ws` 需要透传 `Upgrade` 与 `Connection` 头。
- 反代 `proxy_read_timeout` 必须 ≥ 120s，否则长连接会被无故切断（现有聊天室 1 小时空闲的设计对反代是坏消息，新协议空闲 10 分钟，仍要调大）。
- `client_max_body_size` 与 WS `maxPayload` 都设 1 MiB，两处必须一致。
- 健康检查 `/v1/health`。
- 结构化日志字段：`event`、`roomId` 前 6 字符、`seat`、`reason`、`durationMs`、`errorCode`。**禁止**记录 `code`、`ticket`、`resumeToken`、任何帧 payload。
- 指标：活跃房间数、握手成功率、断开原因分布、429 比例、`code` 冲突重试次数。

---

## 7. 交付顺序

| 编号 | 内容 | 预估 | 状态 |
|---|---|---|---|
| R0 | 骨架 + `/v1/health` + 限流中间件 + 正确取 IP | 1d | ✅ 完成 |
| R1 | 建房 / 加入 / 原子占位 / ticket | 1d | ✅ 完成 |
| R2 | WS 接入 + HELLO 协商 + 分帧 + 转发 + 状态机 | 1.5d | ✅ 完成 |
| R3 | 宽限 / resume / 销毁 / 日志与指标 | 0.5d | ✅ 宽限/resume/销毁完成；指标未做 |
| R4 | 一致性测试：Node 测试客户端跑 `docs/vectors/zc1.json` | 1d | ⚠️ 已用端到端冒烟覆盖帧转发，尚未跑加密向量 |

合计 **4~5 人日**。R2 必须在客户端 M2 联调前可用；客户端 M0/M1 不依赖它，可用本地 mock 顶。

代码位于 `packages/relay`，自检命令：`pnpm --filter @zerochat/relay smoke`。

---

## 8. 明确不做

- 不做账号、不做登录、不做设备表。
- 不做消息持久化、不做历史、不做离线投递。
- 不做推送（FCM 已排除在 v1）。
- 不兼容旧 Web 协议，不复用 `/api/*` 与 `/ws`。
- 不引入 Redis（v1），除非确定要多实例。
- 不做管理后台、不做数据看板。
