import { WebSocket } from 'ws';
import type { ClientMessage, ServerMessage } from '@zerochat/shared';
import { randomBase64Url } from '@zerochat/shared';
import type { WebSocketStore } from '../store.ts';

interface RoomSocket extends WebSocket {
  userId?: string;
  roomId?: string;
}

const MAX_ROOM_CLIENTS = 2;
const MAX_ROOM_ID_LENGTH = 64;
const MAX_KEY_LENGTH = 4096;
const MAX_PAYLOAD_LENGTH = 1024 * 1024;

function isNonEmptyString(value: unknown, maxLength: number): value is string {
  return typeof value === 'string' && value.length > 0 && value.length <= maxLength;
}

function parseClientMessage(raw: string): ClientMessage | null {
  try {
    const parsed: unknown = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object' || typeof (parsed as { type?: unknown }).type !== 'string') {
      return null;
    }
    return parsed as ClientMessage;
  } catch {
    return null;
  }
}

export interface WebSocketHandler {
  handleMessage(ws: RoomSocket, raw: string): Promise<void>;
  removeClient(ws: RoomSocket): void;
}

export function createWebSocketHandler(store: WebSocketStore): WebSocketHandler {
  const clients = new Map<string, RoomSocket>();

  function send(ws: WebSocket, msg: ServerMessage): void {
    if (ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(msg));
    }
  }

  function broadcastToRoom(roomId: string, msg: ServerMessage, excludeUserId?: string): void {
    for (const [uid, ws] of clients) {
      if (ws.roomId === roomId && uid !== excludeUserId && ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify(msg));
      }
    }
  }

  function roomClientCount(roomId: string): number {
    let count = 0;
    for (const ws of clients.values()) {
      if (ws.roomId === roomId) count += 1;
    }
    return count;
  }

  function isAlreadyInRoom(ws: RoomSocket, roomId: string): boolean {
    return ws.roomId === roomId && !!ws.userId && clients.has(ws.userId);
  }

  async function handleMessage(ws: RoomSocket, raw: string): Promise<void> {
    const data = parseClientMessage(raw);
    if (!data) {
      send(ws, { type: 'error', message: 'Invalid JSON' });
      return;
    }

    switch (data.type) {
      case 'create-room':
      case 'join-room': {
        const roomId = data.type === 'create-room' ? randomBase64Url(16) : data.roomId;

        if (data.type === 'join-room') {
          if (!isNonEmptyString(roomId, MAX_ROOM_ID_LENGTH)) {
            send(ws, { type: 'error', message: 'Invalid room id' });
            return;
          }

          const room = await store.getRoom(roomId);
          if (!room) {
            send(ws, { type: 'error', message: '房间不存在或已过期' });
            return;
          }

          if (!isAlreadyInRoom(ws, roomId) && roomClientCount(roomId) >= MAX_ROOM_CLIENTS) {
            send(ws, { type: 'error', message: '房间已满' });
            return;
          }
        } else {
          await store.createRoom(roomId);
        }

        // Remove old userId if reconnecting
        if (ws.userId) clients.delete(ws.userId);

        const userId = randomBase64Url(12);
        ws.userId = userId;
        ws.roomId = roomId;
        clients.set(userId, ws);
        send(ws, { type: 'room-joined', roomId, userId });
        broadcastToRoom(roomId, { type: 'peer-joined', userId }, userId);
        break;
      }

      case 'exchange-key': {
        if (!ws.roomId) return;
        if (!isNonEmptyString(data.publicKey, MAX_KEY_LENGTH) || !isNonEmptyString(data.salt, MAX_KEY_LENGTH)) {
          send(ws, { type: 'error', message: 'Invalid key payload' });
          return;
        }
        broadcastToRoom(
          ws.roomId,
          {
            type: 'peer-public-key',
            publicKey: data.publicKey,
            salt: data.salt,
          },
          ws.userId,
        );
        break;
      }

      case 'send-message': {
        if (!ws.roomId) return;
        if (!isNonEmptyString(data.encryptedData, MAX_PAYLOAD_LENGTH)) {
          send(ws, { type: 'error', message: 'Invalid message payload' });
          return;
        }
        const room = await store.getRoom(ws.roomId);
        if (!room) {
          send(ws, { type: 'room-destroyed' });
          return;
        }
        await store.touchRoom(ws.roomId);
        broadcastToRoom(
          ws.roomId,
          {
            type: 'new-message',
            encryptedData: data.encryptedData,
          },
          ws.userId,
        );
        break;
      }

      case 'typing': {
        if (!ws.roomId) return;
        broadcastToRoom(ws.roomId, { type: 'user-typing' }, ws.userId);
        break;
      }

      case 'destroy-room': {
        if (!ws.roomId) return;
        const roomId = ws.roomId;
        broadcastToRoom(roomId, { type: 'room-destroyed' });
        await store.destroyRoom(roomId);
        for (const [uid, client] of clients) {
          if (client.roomId === roomId) {
            client.close();
            clients.delete(uid);
          }
        }
        break;
      }

      default:
        send(ws, { type: 'error', message: 'Unsupported message type' });
    }
  }

  function removeClient(ws: RoomSocket): void {
    if (ws.userId) {
      clients.delete(ws.userId);
      if (ws.roomId) {
        broadcastToRoom(ws.roomId, { type: 'peer-disconnected' }, ws.userId);
      }
    }
  }

  return { handleMessage, removeClient };
}
