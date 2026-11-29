# @zerochat/relay

ZC/1 盲中继服务（[docs/PROTOCOL.md](../../docs/PROTOCOL.md)）。只做房间生命周期与帧转发，**不解析、不记录、也不存储任何消息内容**。

## 运行

```bash
# 开发（tsx 直跑源码）
PORT=3002 pnpm --filter @zerochat/relay dev

# 按发布方式本地跑：先编译，再跑 dist
pnpm --filter @zerochat/relay build
TRUST_PROXY=1 PORT=3002 pnpm --filter @zerochat/relay start
```

部署（镜像、反代、超时参数）见 `docs/DEPLOY-RELAY.md`。

## 端点

| 方法 路径 | 说明 |
|---|---|
| `POST /v1/rooms` | 建房，返回 8 位码 + 一次性 ticket（30 秒有效） |
| `POST /v1/rooms/{code}/join` | 按码占座，返回 ticket。404 / 409 / 410 区分"码无效 / 已满 / 已过期" |
| `GET /v1/health` | `{status, rooms}` |
| `WS /v1/ws?ticket=…` | 进房。连接后 5 秒内必须发 `HELLO` |

## 自检

```bash
pnpm --filter @zerochat/relay smoke
```

覆盖：建房 → 8 位码加入 → 双 seat 分配 → 第三人 409 → 握手帧原样转发 → BYE 销毁 → 码释放 → 无效 ticket 拒绝 → 猜码限流。

## 必须知道的三件事

1. **状态在内存**，重启即清空。这符合"退出即销毁"的产品语义；需要多实例时再加 Redis（`SET NX` 占位 + pub/sub 转发），接口不变。
2. **限流是安全控制，不是体验优化**。8 位码只有 10⁸ 空间，没有限流就能被枚举。默认：建房 3/分/IP、加入 10/分/IP、建连 20/分/IP。
3. **日志里不许出现 code / ticket / resumeToken / 帧 payload**。改动日志前先看 `docs/PROTOCOL.md` §7 的威胁模型。

## 限流现状

已实现（`src/app.ts`）：

| 控制 | 默认 |
|---|---|
| 建房 | 3/分/IP |
| 加入 | 10/分/IP |
| WebSocket 建连 | 20/分/IP |

以下控制曾是开发期方案中的要求，但 **v1 未实现**；如果重新成为发布要求，必须先补实现与测试：

| 控制 | 原目标 | 当前状态 |
|---|---|---|
| 全局加入 | 300/分 | 当前仅按 IP 限制；单实例先依赖 10/分/IP + ticket + SAS |
| 每 IP 并发房间 | ≤3 | 当前只限制建房速率，不限制同时存在的房间数 |
| 每连接握手帧 | 10/分 | 未实现；单房间最多 2 连接 |
| 每连接数据帧 | 120/分 | 未实现；如需抗单连接刷帧再补 |
