# Web API 契约

本文描述 `packages/backend` 对外提供的 HTTP 与 WebSocket 契约。修改字段名、状态码或消息类型前，请先阅读根目录 `CONTRIBUTING.md` 的兼容性约束。

## 基础

- 开发环境：Vite 将 `/api`、`/ws` 代理到 `http://localhost:3001`。
- 生产环境：由反向代理把同域的 `/api`、`/ws` 转发到后端，见 `docs/DEPLOY-WEB.md`。
- 请求/响应均为 JSON（WebSocket 为文本帧中的 JSON）。
- 后端只保存密文；消息内容、密钥不落库、不写日志。

## 一次性消息

### `POST /api/message`

创建一条阅后即焚消息。

```json
{ "ciphertext": "base64...", "ttl": 3600 }
```

- `ciphertext`：必填，字符串，最大 5 MiB。
- `ttl`：可选，秒；缺省使用 `MESSAGE_TTL_SECONDS`。

响应：

```json
{ "id": "16-char-base64url" }
```

状态码：`200` 成功，`400` 缺少密文，`413` 过大，`429` 限流，`500` 内部错误。

### `GET /api/message/:id`

读取并销毁消息。**这是会改变状态的 GET**，仅为兼容旧链接保留；新代码请用 POST 变体。

响应：`200 { "ciphertext": "..." }`，`400` 非法 id，`404` 已销毁/不存在，`429` 限流。

### `POST /api/message/:id/read`

与 GET 行为相同，但不会被浏览器预取误触发。前端默认使用此端点。

## 房间

### `POST /api/room`

创建房间。

响应：`200 { "roomId": "16-char-base64url" }`。

### `POST /api/room/:id/join`

占用一个房间座位。

- `200 { "roomId": "..." }`：加入成功。
- `400`：非法房间 id。
- `404`：房间不存在或已过期。
- `403`：房间已满（最多 2 人）。
- `429`：限流。

## 健康检查

### `GET /health`

```json
{ "status": "ok" }
```

## WebSocket `/ws`

- 单条消息上限 1 MiB；超过后连接被关闭。
- 客户端发送 JSON 文本；服务端转发给同房间的另一端。
- 服务端不解析 `encryptedData` 的内容。

### 客户端 → 服务端

| type | 字段 | 说明 |
|---|---|---|
| `create-room` | — | 创建房间并加入 |
| `join-room` | `roomId` | 加入已有房间；最多 2 个连接 |
| `exchange-key` | `roomId`, `publicKey`, `salt` | 转发公钥材料 |
| `send-message` | `roomId`, `encryptedData` | 转发密文 |
| `typing` | `roomId` | 转发输入状态 |
| `destroy-room` | `roomId` | 销毁房间并断开双方 |

### 服务端 → 客户端

| type | 字段 | 说明 |
|---|---|---|
| `room-joined` | `roomId`, `userId` | 加入成功 |
| `peer-joined` | `userId` | 对端加入 |
| `peer-public-key` | `publicKey`, `salt` | 对端公钥材料 |
| `new-message` | `encryptedData` | 对端密文 |
| `user-typing` | — | 对端正在输入 |
| `peer-disconnected` | — | 对端断开 |
| `room-destroyed` | — | 房间已销毁 |
| `error` | `message` | 协议/校验错误 |

服务端每 30 秒发送 WebSocket ping；浏览器会自动回 pong。连续未响应心跳的连接会被终止并释放房间座位，避免僵死连接占满 2 个名额。

## 限流

| 范围 | 默认 |
|---|---|
| 读取消息 | 10 次/分钟/IP |
| 创建消息/房间 | 30 次/分钟/IP |
| WebSocket 房间人数 | 2 个连接 |

部署在反向代理之后时，必须设置 `TRUST_PROXY=1`，否则限流会把所有用户算成代理 IP。

## 兼容性

以下内容默认不可破坏：

- 路径、HTTP 方法、字段名、状态码。
- WebSocket 消息 `type` 与字段名。
- `roomId` / `id` 的长度与字符集。
- 环境变量名称与默认值。

破坏性变更需要单独的迁移方案，并在 `CHANGELOG.md` 中标注。
