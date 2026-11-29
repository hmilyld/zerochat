/**
 * ZC/1 线格式常量，逐项对应 `docs/PROTOCOL.md`。
 * 这里只处理"帧头 + 会话控制帧"，加密 payload 一律不解析。
 */

export const VERSION = 1;

export const FrameType = {
  HELLO: 0x01,
  HELLO_OK: 0x02,
  UNSUPPORTED_VERSION: 0x03,

  KEY_INIT: 0x10,
  KEY_RESP: 0x11,
  KEY_CONFIRM: 0x12,
  KEY_CONFIRMED: 0x13,

  TEXT: 0x20,
  IMAGE: 0x21,
  TYPING: 0x30,
  ACK: 0x31,

  BYE: 0x40,

  PEER_JOINED: 0x50,
  PEER_LEFT: 0x51,
  ROOM_CLOSED: 0x52,
  SESSION_RESET: 0x53,

  ERROR: 0x7f,
} as const;

/** 只转发、不解析的帧类型区间。 */
export function isRelayType(type: number): boolean {
  // 0x10–0x3F 全部盲转发（0x40 起是会话控制帧）。
  return type >= FrameType.KEY_INIT && type <= 0x3f;
}

export const ErrorCode = {
  ROOM_NOT_FOUND: 0x0001,
  ROOM_FULL: 0x0002,
  ROOM_EXPIRED: 0x0003,
  BAD_TICKET: 0x0004,
  RATE_LIMITED: 0x0005,
  PROTOCOL: 0x0006,
  HANDSHAKE_FAILED: 0x0007,
  HANDSHAKE_TIMEOUT: 0x0008,
  SEQ_REPLAY: 0x0009,
  MSG_TOO_LARGE: 0x000a,
  UNSUPPORTED_VERSION: 0x000b,
  SESSION_RESET: 0x000c,
  SERVER_BUSY: 0x000d,
} as const;

export const CloseReason = {
  DESTROYED_BY_PEER: 0,
  EXPIRED: 1,
  BOTH_OFFLINE: 2,
  WAITING_TIMEOUT: 3,
} as const;

export function frame(type: number, payload?: Buffer): Buffer {
  const head = Buffer.from([VERSION, type]);
  return payload && payload.length > 0 ? Buffer.concat([head, payload]) : head;
}

export function errorFrame(code: number, retryAfterSec = 0): Buffer {
  const payload = Buffer.alloc(4);
  payload.writeUInt16BE(code, 0);
  payload.writeUInt16BE(retryAfterSec, 2);
  return frame(FrameType.ERROR, payload);
}

export function helloOk(seat: 0 | 1, peerPresent: boolean, resumeToken: Buffer): Buffer {
  return frame(
    FrameType.HELLO_OK,
    Buffer.concat([
      Buffer.from([VERSION, seat, peerPresent ? 1 : 0]),
      resumeToken,
    ]),
  );
}

export function peerJoined(seat: 0 | 1): Buffer {
  return frame(FrameType.PEER_JOINED, Buffer.from([seat]));
}

export function peerLeft(seat: 0 | 1, reason: number): Buffer {
  return frame(FrameType.PEER_LEFT, Buffer.from([seat, reason]));
}

export function roomClosed(reason: number): Buffer {
  return frame(FrameType.ROOM_CLOSED, Buffer.from([reason]));
}

export function sessionReset(): Buffer {
  return frame(FrameType.SESSION_RESET);
}
