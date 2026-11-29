import assert from 'node:assert/strict';
import type { AddressInfo } from 'node:net';
import { createRelay } from '../src/app.ts';

type Frame = { type: number; payload: Buffer };

class Peer {
  private readonly queue: Frame[] = [];
  private wake: (() => void) | null = null;
  private resolveClosed!: (code: number) => void;
  readonly closed: Promise<number>;

  private constructor(private readonly ws: WebSocket) {
    this.closed = new Promise((resolve) => (this.resolveClosed = resolve));
    ws.binaryType = 'arraybuffer';
    (ws as unknown as { onmessage: (event: { data: unknown }) => void }).onmessage = (event) => {
      const buf = Buffer.from(event.data as ArrayBuffer);
      this.queue.push({ type: buf[1] ?? 0, payload: buf.subarray(2) });
      this.wake?.();
    };
    (ws as unknown as { onclose: (event: { code: number }) => void }).onclose = (event) => {
      this.resolveClosed(event.code);
    };
  }

  static async connect(url: string): Promise<Peer> {
    const ws = new WebSocket(url);
    const peer = new Peer(ws);
    await new Promise<void>((resolve, reject) => {
      (ws as unknown as { onopen: () => void }).onopen = () => resolve();
      (ws as unknown as { onerror: () => void }).onerror = () => reject(new Error('ws error'));
    });
    return peer;
  }

  close(): void {
    this.ws.close();
  }

  send(type: number, payload?: Buffer): void {
    this.ws.send(Buffer.concat([Buffer.from([1, type]), payload ?? Buffer.alloc(0)]));
  }

  async next(type: number, timeoutMs = 3000): Promise<Frame> {
    const deadline = Date.now() + timeoutMs;
    for (;;) {
      const index = this.queue.findIndex((frame) => frame.type === type);
      if (index >= 0) return this.queue.splice(index, 1)[0] as Frame;
      const remaining = deadline - Date.now();
      if (remaining <= 0) throw new Error(`timeout waiting for frame 0x${type.toString(16)}`);
      await new Promise<void>((resolve, reject) => {
        const timer = setTimeout(() => {
          this.wake = null;
          reject(new Error(`timeout waiting for frame 0x${type.toString(16)}`));
        }, remaining);
        this.wake = () => {
          clearTimeout(timer);
          this.wake = null;
          resolve();
        };
      });
    }
  }
}

const HELLO = 0x01;
const HELLO_OK = 0x02;
const KEY_INIT = 0x10;
const BYE = 0x40;
const PEER_JOINED = 0x50;
const PEER_LEFT = 0x51;
const ROOM_CLOSED = 0x52;

const relay = createRelay();
await new Promise<void>((resolve) => relay.server.listen(0, '127.0.0.1', () => resolve()));
const port = (relay.server.address() as AddressInfo).port;
const httpBase = `http://127.0.0.1:${port}`;
const wsBase = `ws://127.0.0.1:${port}/v1/ws`;

try {
  // 1) 创建房间：8 位码 + ticket
  const created = await fetch(`${httpBase}/v1/rooms`, { method: 'POST' });
  assert.equal(created.status, 201);
  const a = (await created.json()) as {
    code: string;
    roomId: string;
    ticket: string;
    graceMs: number;
    idleMs: number;
  };
  assert.match(a.code, /^\d{8}$/, 'code must be 8 digits');
  // 客户端靠这两个值在最后 30 秒显示倒计时，必须出现在响应里。
  assert.equal(a.graceMs, 60_000, 'grace window is published to the client');
  assert.equal(a.idleMs, 600_000, 'idle window is published to the client');

  // 2) 创建者进房，拿到 seat 0，此时对端未到
  const peerA = await Peer.connect(`${wsBase}?ticket=${encodeURIComponent(a.ticket)}`);
  peerA.send(HELLO, Buffer.from([1, 1]));
  const aHello = await peerA.next(HELLO_OK);
  assert.equal(aHello.payload[0], 1, 'version echo');
  assert.equal(aHello.payload[1], 0, 'creator is seat 0');
  assert.equal(aHello.payload[2], 0, 'no peer yet');
  assert.equal(aHello.payload.length, 3 + 32, 'resume token is 32 bytes');

  // 3) 用 8 位码加入，拿到 ticket
  const joined = await fetch(`${httpBase}/v1/rooms/${a.code}/join`, { method: 'POST' });
  assert.equal(joined.status, 200);
  const b = (await joined.json()) as { ticket: string; roomId: string; graceMs: number };
  assert.equal(b.roomId, a.roomId, 'same room');
  assert.equal(b.graceMs, 60_000, 'joiner also learns the grace window');

  const peerB = await Peer.connect(`${wsBase}?ticket=${encodeURIComponent(b.ticket)}`);
  peerB.send(HELLO, Buffer.from([1, 1]));
  const bHello = await peerB.next(HELLO_OK);
  assert.equal(bHello.payload[1], 1, 'joiner is seat 1');
  assert.equal(bHello.payload[2], 1, 'peer present for the joiner');

  const joinedNotice = await peerA.next(PEER_JOINED);
  assert.equal(joinedNotice.payload[0], 1, 'seat 1 joined');

  // 4) 第三个连接（回到 join 接口）必须被拒
  const third = await fetch(`${httpBase}/v1/rooms/${a.code}/join`, { method: 'POST' });
  assert.equal(third.status, 409);
  assert.deepEqual(await third.json(), { error: 'ROOM_FULL' });

  // 5) 握手帧原样转发（服务端不解析 payload）
  const keyInit = Buffer.alloc(32, 7);
  peerA.send(KEY_INIT, keyInit);
  const relayed = await peerB.next(KEY_INIT);
  assert.deepEqual(relayed.payload, keyInit, 'payload must survive untouched');

  // 5b) 掉线后用同一个码重新加入（回归：join 200 但 WS 401）
  peerB.close();
  await peerA.next(PEER_LEFT, 5_000);
  const rejoin = await fetch(`${httpBase}/v1/rooms/${a.code}/join`, { method: 'POST' });
  assert.equal(rejoin.status, 200, 'a dropped seat must be re-joinable with the code');
  const again = (await rejoin.json()) as { ticket: string };
  const peerB2 = await Peer.connect(`${wsBase}?ticket=${encodeURIComponent(again.ticket)}`);
  peerB2.send(HELLO, Buffer.from([1, 1]));
  const b2Hello = await peerB2.next(HELLO_OK);
  assert.equal(b2Hello.payload[1], 1, 're-joined client sits in seat 1');

  // 5c) 创建者（seat 0）掉线后，用同一个码重进应当回到 seat 0
  peerA.close();
  await peerB2.next(PEER_LEFT, 5_000);
  const rejoinA = await fetch(`${httpBase}/v1/rooms/${a.code}/join`, { method: 'POST' });
  assert.equal(rejoinA.status, 200, "the creator's seat must be re-joinable with the code");
  const againA = (await rejoinA.json()) as { ticket: string };
  const peerA2 = await Peer.connect(`${wsBase}?ticket=${encodeURIComponent(againA.ticket)}`);
  peerA2.send(HELLO, Buffer.from([1, 1]));
  const a2Hello = await peerA2.next(HELLO_OK);
  assert.equal(a2Hello.payload[1], 0, 're-joined creator sits in seat 0');
  assert.equal(a2Hello.payload[2], 1, 'peer present for the re-joined creator');

  // 6) BYE 立即销毁房间并通知双方
  peerB2.send(BYE);
  const closedForA = await peerA2.next(ROOM_CLOSED);
  assert.equal(closedForA.payload[0], 0, 'destroyed by peer');
  await peerB2.next(ROOM_CLOSED);

  // 7) 房间已释放
  const health = (await (await fetch(`${httpBase}/v1/health`)).json()) as { rooms: number };
  assert.equal(health.rooms, 0, 'room must be gone');

  const goneCode = await fetch(`${httpBase}/v1/rooms/${a.code}/join`, { method: 'POST' });
  assert.equal(goneCode.status, 404, 'code is released after destroy');

  // 8) 无效 ticket 不得升级为 WebSocket
  await assert.rejects(
    Peer.connect(`${wsBase}?ticket=not-a-real-ticket`),
    /ws error/,
    'bad ticket must be rejected before upgrade',
  );

  // 9) 猜码限流：8 位码的安全性依赖这条
  let rateLimited = false;
  for (let i = 0; i < 12 && !rateLimited; i++) {
    const attempt = await fetch(`${httpBase}/v1/rooms/00000000/join`, { method: 'POST' });
    if (attempt.status === 429) rateLimited = true;
  }
  assert.ok(rateLimited, 'join attempts must be rate limited');

  // 10) 未兑换的 ticket 过期后，座位要重新可用
  const slow = createRelay({ timings: { ticketMs: 200 } });
  await new Promise<void>((resolve) => slow.server.listen(0, '127.0.0.1', () => resolve()));
  const slowPort = (slow.server.address() as AddressInfo).port;
  const slowBase = `http://127.0.0.1:${slowPort}`;
  try {
    const created = (await (await fetch(`${slowBase}/v1/rooms`, { method: 'POST' })).json()) as { code: string };
    const first = await fetch(`${slowBase}/v1/rooms/${created.code}/join`, { method: 'POST' });
    assert.equal(first.status, 200);
    const blocked = await fetch(`${slowBase}/v1/rooms/${created.code}/join`, { method: 'POST' });
    assert.equal(blocked.status, 409, 'an unused ticket keeps the seat reserved');
    await new Promise((resolve) => setTimeout(resolve, 300));
    const afterExpiry = await fetch(`${slowBase}/v1/rooms/${created.code}/join`, { method: 'POST' });
    assert.equal(afterExpiry.status, 200, 'the seat must be free again after the ticket expires');
  } finally {
    await slow.close();
  }

  console.log('[smoke] all relay checks passed');
} finally {
  await relay.close();
}
