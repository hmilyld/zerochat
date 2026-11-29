# @zerochat/relay

ZC/1 盲中继服务（`docs/BACKEND-CHANGES.md`）。只做房间生命周期与帧转发，**不解析、不记录、也不存储任何消息内容**。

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
