import { createServer, type IncomingMessage, type ServerResponse } from 'node:http';
import { createReadStream, statSync } from 'node:fs';
import type { Duplex } from 'node:stream';
import { WebSocketServer } from 'ws';
import { DEFAULT_TIMINGS, RoomService, type RoomTimings } from './room-service.ts';
import { SlidingWindowLimiter } from './ratelimit.ts';
import { FrameType } from './protocol.ts';

export interface RelayOptions {
  /** 部署在反代之后时置 true，从 X-Forwarded-For 取客户端 IP。 */
  trustProxy?: boolean;
  /** 仅测试用：覆盖三个限流阈值。 */
  limits?: { create?: number; join?: number; connect?: number };
  /** 仅测试用：覆盖等待/宽限/ticket 等时限。 */
  timings?: Partial<RoomTimings>;
}

function json(res: ServerResponse, status: number, body: unknown): void {
  const payload = Buffer.from(JSON.stringify(body));
  res.writeHead(status, {
    'content-type': 'application/json; charset=utf-8',
    'content-length': String(payload.length),
    'cache-control': 'no-store',
  });
  res.end(payload);
}

export function createRelay(options: RelayOptions = {}) {
  const timings = { ...DEFAULT_TIMINGS, ...options.timings };
  const rooms = new RoomService(timings);

  const createLimiter = new SlidingWindowLimiter(options.limits?.create ?? 3, 60_000);
  const joinLimiter = new SlidingWindowLimiter(options.limits?.join ?? 10, 60_000);
  const connectLimiter = new SlidingWindowLimiter(options.limits?.connect ?? 20, 60_000);

  const clientIp = (req: IncomingMessage): string => {
    if (options.trustProxy) {
      const header = req.headers['x-forwarded-for'];
      const first = Array.isArray(header) ? header[0] : header;
      const value = first?.split(',')[0]?.trim();
      if (value) return value;
    }
    return req.socket.remoteAddress ?? 'unknown';
  };

  const server = createServer((req, res) => {
    void handleHttp(req, res);
  });

  async function handleHttp(req: IncomingMessage, res: ServerResponse): Promise<void> {
    const url = new URL(req.url ?? '/', 'http://relay');
    const ip = clientIp(req);
    const started = Date.now();

    // 只记路径与状态码：不记 query（ticket 在 query 里），不记 body。
    res.on('finish', () => {
      console.log(`[relay] ${req.method} ${url.pathname} ${res.statusCode} ${Date.now() - started}ms ${ip}`);
    });

    // 自签名分发用：设置 APK_FILE 后，同一个端口也提供安装包下载。
    const apkFile = process.env.APK_FILE;
    if (req.method === 'GET' && apkFile && url.pathname === '/zchat.apk') {
      try {
        const size = statSync(apkFile).size;
        res.writeHead(200, {
          'content-type': 'application/vnd.android.package-archive',
          'content-length': String(size),
          'cache-control': 'no-store',
        });
        createReadStream(apkFile).pipe(res);
      } catch {
        json(res, 404, { error: 'NOT_FOUND' });
      }
      return;
    }

    if (req.method === 'GET' && url.pathname === '/v1/health') {
      json(res, 200, { status: 'ok', rooms: rooms.roomCount });
      return;
    }

    if (req.method === 'POST' && url.pathname === '/v1/rooms') {
      const limit = createLimiter.take(ip);
      if (!limit.allowed) {
        res.setHeader('retry-after', String(limit.retryAfterSec));
        json(res, 429, { error: 'RATE_LIMITED' });
        return;
      }
      const created = rooms.createRoom();
      if (!created) {
        json(res, 503, { error: 'SERVER_BUSY' });
        return;
      }
      // 客户端用这两个值在最后 30 秒显示倒计时；它们始终以服务端配置为准。
      json(res, 201, { ...created, graceMs: timings.graceMs, idleMs: timings.idleMs });
      return;
    }

    const joinMatch = /^\/v1\/rooms\/(\d{8})\/join$/.exec(url.pathname);
    if (req.method === 'POST' && joinMatch) {
      const limit = joinLimiter.take(ip);
      if (!limit.allowed) {
        res.setHeader('retry-after', String(limit.retryAfterSec));
        json(res, 429, { error: 'RATE_LIMITED' });
        return;
      }
      const result = rooms.join(joinMatch[1] as string);
      if (result.ok) {
        json(res, 200, {
          roomId: result.roomId,
          ticket: result.ticket,
          expiresAt: result.expiresAt,
          graceMs: timings.graceMs,
          idleMs: timings.idleMs,
        });
        return;
      }
      const status =
        result.error === 'ROOM_FULL' ? 409 : result.error === 'ROOM_EXPIRED' ? 410 : 404;
      json(res, status, { error: result.error });
      return;
    }

    json(res, 404, { error: 'NOT_FOUND' });
  }

  function rejectUpgrade(socket: Duplex, status: number): void {
    const text = status === 429 ? 'Too Many Requests' : 'Unauthorized';
    socket.write(
      `HTTP/1.1 ${status} ${text}\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`,
    );
    socket.destroy();
  }

  const wss = new WebSocketServer({ noServer: true, maxPayload: 12 * 1024 * 1024 });

  server.on('upgrade', (req: IncomingMessage, socket: Duplex, head: Buffer) => {
    const url = new URL(req.url ?? '/', 'http://relay');
    if (url.pathname !== '/v1/ws') {
      socket.destroy();
      return;
    }

    const ip = clientIp(req);
    if (!connectLimiter.take(ip).allowed) {
      rejectUpgrade(socket, 429);
      return;
    }

    const ticket = url.searchParams.get('ticket');
    const resume = url.searchParams.get('resume');
    const redeemed = ticket
      ? rooms.redeemTicket(ticket)
      : resume
        ? rooms.redeemResume(resume)
        : null;

    if (!redeemed) {
      // 明确告诉客户端"这个房间/凭证没了"，避免它按网络故障无限重试。
      rejectUpgrade(socket, 401);
      return;
    }

    wss.handleUpgrade(req, socket, head, (ws) => {
      rooms.attach(ws, redeemed.room, redeemed.seat, resume !== null);

      ws.on('message', (data, isBinary) => {
        if (!isBinary) {
          ws.close(1003, 'binary frames only');
          return;
        }
        rooms.handleFrame(ws, Buffer.isBuffer(data) ? data : Buffer.from(data as ArrayBuffer));
      });
      ws.on('close', () => rooms.handleClose(ws));
      ws.on('error', () => rooms.handleClose(ws));
    });
  });

  async function close(): Promise<void> {
    rooms.dispose();
    for (const client of wss.clients) client.terminate();
    await new Promise<void>((resolve) => wss.close(() => resolve()));
    await new Promise<void>((resolve) => server.close(() => resolve()));
  }

  return { server, rooms, close, frameTypes: FrameType };
}
