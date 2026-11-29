import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { WebSocket } from 'ws';
import type { ServerMessage } from '@zerochat/shared';
import { setupWebSocket } from '../src/websocket/server.ts';
import type { WebSocketStore } from '../src/store.ts';

interface FakeStore extends WebSocketStore {
  rooms: Map<string, Record<string, string>>;
}

function makeStore(): FakeStore {
  const rooms = new Map<string, Record<string, string>>();
  return {
    rooms,
    async createRoom(roomId) {
      rooms.set(roomId, { members: '0' });
    },
    async joinRoom() {
      return 1;
    },
    async getRoom(roomId) {
      return rooms.get(roomId) ?? null;
    },
    async destroyRoom(roomId) {
      rooms.delete(roomId);
    },
    async touchRoom(roomId) {
      const room = rooms.get(roomId);
      if (room) room.lastActive = Date.now().toString();
    },
  };
}

class Client {
  private readonly queue: ServerMessage[] = [];
  private wake: (() => void) | null = null;
  private readonly ws: WebSocket;
  readonly closed: Promise<number>;

  private constructor(url: string, options: { autoPong?: boolean } = {}) {
    this.ws = new WebSocket(url, options);
    this.closed = new Promise((resolve) => this.ws.once('close', (code) => resolve(code)));
    this.ws.on('message', (raw) => {
      this.queue.push(JSON.parse(raw.toString()) as ServerMessage);
      this.wake?.();
    });
  }

  static async connect(url: string, options: { autoPong?: boolean } = {}): Promise<Client> {
    const client = new Client(url, options);
    await new Promise<void>((resolve, reject) => {
      client.ws.once('open', () => resolve());
      client.ws.once('error', reject);
    });
    return client;
  }

  send(message: object): void {
    this.ws.send(JSON.stringify(message));
  }

  sendRaw(raw: string): void {
    this.ws.send(raw);
  }

  async next(type: ServerMessage['type'], timeoutMs = 2000): Promise<ServerMessage> {
    const deadline = Date.now() + timeoutMs;
    for (;;) {
      const index = this.queue.findIndex((message) => message.type === type);
      if (index >= 0) return this.queue.splice(index, 1)[0] as ServerMessage;

      const remaining = deadline - Date.now();
      if (remaining <= 0) throw new Error(`timeout waiting for ${type}`);

      await new Promise<void>((resolve, reject) => {
        const timer = setTimeout(() => {
          this.wake = null;
          reject(new Error(`timeout waiting for ${type}`));
        }, remaining);
        this.wake = () => {
          clearTimeout(timer);
          this.wake = null;
          resolve();
        };
      });
    }
  }

  close(): void {
    this.ws.close();
  }

  waitForClose(): Promise<number> {
    return this.closed;
  }
}

async function withServer(
  run: (url: string, store: FakeStore) => Promise<void>,
  options: { heartbeatIntervalMs?: number } = {},
): Promise<void> {
  const store = makeStore();
  const server = createServer();
  const wss = setupWebSocket(server, store, options);
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address() as AddressInfo;

  try {
    await run(`ws://127.0.0.1:${port}/ws`, store);
  } finally {
    for (const client of wss.clients) client.terminate();
    await new Promise<void>((resolve) => wss.close(() => resolve()));
    await new Promise<void>((resolve) => server.close(() => resolve()));
  }
}

test('third websocket client is rejected when a room already has two', async () => {
  await withServer(async (url) => {
    const alice = await Client.connect(url);
    const bob = await Client.connect(url);
    const carol = await Client.connect(url);

    alice.send({ type: 'create-room' });
    const created = (await alice.next('room-joined')) as { type: 'room-joined'; roomId: string };

    bob.send({ type: 'join-room', roomId: created.roomId });
    await bob.next('room-joined');

    carol.send({ type: 'join-room', roomId: created.roomId });
    const error = (await carol.next('error')) as { type: 'error'; message: string };
    assert.equal(error.message, '房间已满');

    alice.close();
    bob.close();
    carol.close();
  });
});

test('key exchange and chat messages are forwarded to the peer', async () => {
  await withServer(async (url) => {
    const alice = await Client.connect(url);
    const bob = await Client.connect(url);

    alice.send({ type: 'create-room' });
    const created = (await alice.next('room-joined')) as { type: 'room-joined'; roomId: string };

    bob.send({ type: 'join-room', roomId: created.roomId });
    await bob.next('room-joined');

    alice.send({
      type: 'exchange-key',
      roomId: created.roomId,
      publicKey: 'public-key',
      salt: 'salt',
    });
    const key = (await bob.next('peer-public-key')) as { publicKey: string; salt: string };
    assert.deepEqual(key, { type: 'peer-public-key', publicKey: 'public-key', salt: 'salt' });

    alice.send({ type: 'send-message', roomId: created.roomId, encryptedData: 'ciphertext' });
    const message = (await bob.next('new-message')) as { encryptedData: string };
    assert.equal(message.encryptedData, 'ciphertext');

    bob.send({ type: 'destroy-room', roomId: created.roomId });
    await alice.next('room-destroyed');

    alice.close();
    bob.close();
  });
});

test('invalid payloads are rejected without crashing the connection', async () => {
  await withServer(async (url) => {
    const alice = await Client.connect(url);

    alice.sendRaw('not-json');
    const invalidJson = (await alice.next('error')) as { message: string };
    assert.equal(invalidJson.message, 'Invalid JSON');

    alice.send({ type: 'join-room', roomId: 123 });
    const invalidRoom = (await alice.next('error')) as { message: string };
    assert.equal(invalidRoom.message, 'Invalid room id');

    alice.send({ type: 'nope' });
    const unsupported = (await alice.next('error')) as { message: string };
    assert.equal(unsupported.message, 'Unsupported message type');

    alice.close();
  });
});

test('heartbeat terminates a peer that stops answering pings', async () => {
  await withServer(
    async (url) => {
      const ws = new WebSocket(url, { autoPong: false });
      await new Promise<void>((resolve, reject) => {
        ws.once('open', () => resolve());
        ws.once('error', reject);
      });

      const code = await new Promise<number>((resolve) => ws.once('close', (value) => resolve(value)));
      assert.equal(code, 1006);
    },
    { heartbeatIntervalMs: 30 },
  );
});

test('a stale client is evicted so a replacement can join the room', async () => {
  await withServer(
    async (url) => {
      const stale = await Client.connect(url, { autoPong: false });
      const peer = await Client.connect(url);

      stale.send({ type: 'create-room' });
      const created = (await stale.next('room-joined')) as { type: 'room-joined'; roomId: string };

      peer.send({ type: 'join-room', roomId: created.roomId });
      await peer.next('room-joined');

      await stale.waitForClose();

      const replacement = await Client.connect(url);
      replacement.send({ type: 'join-room', roomId: created.roomId });
      const joined = (await replacement.next('room-joined')) as { type: 'room-joined'; roomId: string };
      assert.equal(joined.roomId, created.roomId);

      replacement.close();
      peer.close();
    },
    { heartbeatIntervalMs: 80 },
  );
});
