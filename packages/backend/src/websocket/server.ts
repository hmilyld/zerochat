import { WebSocketServer, WebSocket } from 'ws';
import type { Server } from 'http';
import { createWebSocketHandler } from './handler.ts';
import type { WebSocketStore } from '../store.ts';

interface HeartbeatSocket extends WebSocket {
  isAlive?: boolean;
}

export interface WebSocketServerOptions {
  /** 仅测试用：覆盖心跳间隔。 */
  heartbeatIntervalMs?: number;
}

export function setupWebSocket(
  httpServer: Server,
  store: WebSocketStore,
  options: WebSocketServerOptions = {},
): WebSocketServer {
  const handler = createWebSocketHandler(store);
  const heartbeatIntervalMs = options.heartbeatIntervalMs ?? 30_000;

  const wss = new WebSocketServer({
    server: httpServer,
    path: '/ws',
    perMessageDeflate: false,
    maxPayload: 1024 * 1024, // 1MB per message
  });

  // 反向代理/移动网络下 TCP 半开连接不会触发 close；没有心跳时它会一直占用
  // 房间的两个座位，导致真正重连的用户看到"房间已满"。
  const heartbeat = setInterval(() => {
    for (const client of wss.clients) {
      const socket = client as HeartbeatSocket;
      if (socket.isAlive === false) {
        socket.terminate();
        continue;
      }
      socket.isAlive = false;
      try {
        socket.ping();
      } catch {
        socket.terminate();
      }
    }
  }, heartbeatIntervalMs);
  heartbeat.unref();

  wss.on('close', () => {
    clearInterval(heartbeat);
  });

  wss.on('connection', (ws: WebSocket) => {
    const socket = ws as HeartbeatSocket;
    socket.isAlive = true;
    socket.on('pong', () => {
      socket.isAlive = true;
    });

    socket.on('message', (raw) => {
      void handler.handleMessage(socket, raw.toString()).catch((err) => {
        console.error('WebSocket message error:', err);
        if (socket.readyState === WebSocket.OPEN) {
          socket.send(JSON.stringify({ type: 'error', message: 'Internal server error' }));
        }
      });
    });

    socket.on('close', () => {
      handler.removeClient(socket);
    });

    socket.on('error', (err) => {
      console.error('WebSocket error:', err.message);
    });
  });

  console.log('WebSocket server ready on /ws');
  return wss;
}
