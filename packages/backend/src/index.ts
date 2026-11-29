import './env.ts'; // load .env.local / .env.production based on NODE_ENV
import { createServer } from 'http';
import { createApp } from './app.ts';
import {
  connectRedis,
  createRoom,
  destroyRoom,
  getAndDeleteCiphertext,
  getRoom,
  joinRoom,
  storeCiphertext,
  touchRoom,
} from './redis/client.ts';
import { setupWebSocket } from './websocket/server.ts';

const PORT = parseInt(process.env.PORT || '3001', 10);
const TRUST_PROXY = process.env.TRUST_PROXY === '1' || process.env.TRUST_PROXY === 'true';

const store = {
  storeCiphertext,
  getAndDeleteCiphertext,
  createRoom,
  joinRoom,
  getRoom,
  destroyRoom,
  touchRoom,
};

const app = createApp(store, { trustProxy: TRUST_PROXY });

const server = createServer(app);
setupWebSocket(server, store);

async function start() {
  await connectRedis();
  server.listen(PORT, () => {
    console.log('ZeroChat backend running on http://localhost:' + PORT);
  });
}

start().catch((err) => {
  console.error('Failed to start server:', err);
  process.exit(1);
});
