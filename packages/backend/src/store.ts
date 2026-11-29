/** 后端 API 依赖的最小存储契约，便于单测注入内存实现。 */
export interface MessageStore {
  storeCiphertext(id: string, ciphertext: string, ttl?: number): Promise<void>;
  getAndDeleteCiphertext(id: string): Promise<string | null>;
}

export interface RoomStore {
  createRoom(roomId: string): Promise<void>;
  joinRoom(roomId: string, userId: string): Promise<number>;
}

export interface WebSocketStore extends RoomStore {
  getRoom(roomId: string): Promise<Record<string, string> | null>;
  destroyRoom(roomId: string): Promise<void>;
  touchRoom(roomId: string): Promise<void>;
}

export type Store = MessageStore & RoomStore;
