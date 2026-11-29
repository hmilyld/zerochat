import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { createApp } from '../src/app.ts';
import type { Store } from '../src/store.ts';

interface FakeStore extends Store {
  messages: Map<string, string>;
  createdRooms: string[];
  joinResults: number[];
}

function makeStore(): FakeStore {
  const messages = new Map<string, string>();
  const createdRooms: string[] = [];
  const joinResults: number[] = [];

  return {
    messages,
    createdRooms,
    joinResults,
    async storeCiphertext(id, ciphertext) {
      messages.set(id, ciphertext);
    },
    async getAndDeleteCiphertext(id) {
      const value = messages.get(id) ?? null;
      messages.delete(id);
      return value;
    },
    async createRoom(roomId) {
      createdRooms.push(roomId);
    },
    async joinRoom() {
      return joinResults.shift() ?? 1;
    },
  };
}

async function withServer(app: ReturnType<typeof createApp>, run: (baseUrl: string) => Promise<void>): Promise<void> {
  const server = createServer(app);
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));

  const { port } = server.address() as AddressInfo;
  try {
    await run(`http://127.0.0.1:${port}`);
  } finally {
    await new Promise<void>((resolve, reject) => {
      server.close((err) => (err ? reject(err) : resolve()));
    });
  }
}

test('GET /health reports ok', async () => {
  const store = makeStore();
  await withServer(createApp(store), async (baseUrl) => {
    const res = await fetch(`${baseUrl}/health`);
    assert.equal(res.status, 200);
    assert.deepEqual(await res.json(), { status: 'ok' });
  });
});

test('one-time message can be read exactly once', async () => {
  const store = makeStore();
  await withServer(createApp(store), async (baseUrl) => {
    const created = await fetch(`${baseUrl}/api/message`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ ciphertext: 'ciphertext' }),
    });
    assert.equal(created.status, 200);
    const { id } = (await created.json()) as { id: string };
    assert.equal(typeof id, 'string');
    assert.equal(id.length, 16);

    const first = await fetch(`${baseUrl}/api/message/${id}`);
    assert.equal(first.status, 200);
    assert.deepEqual(await first.json(), { ciphertext: 'ciphertext' });

    const second = await fetch(`${baseUrl}/api/message/${id}`);
    assert.equal(second.status, 404);
    assert.equal(store.messages.size, 0);
  });
});

test('POST read variant also destroys the message', async () => {
  const store = makeStore();
  await withServer(createApp(store), async (baseUrl) => {
    store.messages.set('abc', 'secret');

    const res = await fetch(`${baseUrl}/api/message/abc/read`, { method: 'POST' });
    assert.equal(res.status, 200);
    assert.deepEqual(await res.json(), { ciphertext: 'secret' });
    assert.equal(store.messages.has('abc'), false);
  });
});

test('message endpoints reject missing or oversized ids', async () => {
  const store = makeStore();
  await withServer(createApp(store), async (baseUrl) => {
    const missing = await fetch(`${baseUrl}/api/message`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({}),
    });
    assert.equal(missing.status, 400);

    const tooLong = await fetch(`${baseUrl}/api/message/${'a'.repeat(65)}`);
    assert.equal(tooLong.status, 400);

    const tooLongRead = await fetch(`${baseUrl}/api/message/${'a'.repeat(65)}/read`, {
      method: 'POST',
    });
    assert.equal(tooLongRead.status, 400);
  });
});

test('room creation and join outcomes map to HTTP status codes', async () => {
  const store = makeStore();
  await withServer(createApp(store), async (baseUrl) => {
    const created = await fetch(`${baseUrl}/api/room`, { method: 'POST' });
    assert.equal(created.status, 200);
    const { roomId } = (await created.json()) as { roomId: string };
    assert.equal(roomId.length, 16);
    assert.deepEqual(store.createdRooms, [roomId]);

    store.joinResults.push(1);
    const joined = await fetch(`${baseUrl}/api/room/${roomId}/join`, { method: 'POST' });
    assert.equal(joined.status, 200);
    assert.deepEqual(await joined.json(), { roomId });

    store.joinResults.push(-1);
    const missing = await fetch(`${baseUrl}/api/room/${roomId}/join`, { method: 'POST' });
    assert.equal(missing.status, 404);

    store.joinResults.push(-2);
    const full = await fetch(`${baseUrl}/api/room/${roomId}/join`, { method: 'POST' });
    assert.equal(full.status, 403);
  });
});

test('room join rejects ids longer than 64 characters', async () => {
  const store = makeStore();
  await withServer(createApp(store), async (baseUrl) => {
    const res = await fetch(`${baseUrl}/api/room/${'a'.repeat(65)}/join`, { method: 'POST' });
    assert.equal(res.status, 400);
  });
});
