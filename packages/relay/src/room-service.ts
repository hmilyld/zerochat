import { randomBytes, randomInt } from 'node:crypto';
import { WebSocket } from 'ws';
import {
  CloseReason,
  ErrorCode,
  FrameType,
  errorFrame,
  helloOk,
  isRelayType,
  peerJoined,
  peerLeft,
  roomClosed,
  sessionReset,
} from './protocol.ts';

export type Seat = 0 | 1;
export type RoomState = 'WAITING' | 'ACTIVE' | 'DISCONNECTED' | 'DESTROYED';

export interface RoomTimings {
  /** 等待对方加入的窗口。 */
  waitingMs: number;
  /** 掉线宽限；显式 BYE 仍然立即销毁。 */
  graceMs: number;
  /** ticket 与 resume 的有效期。 */
  ticketMs: number;
  /** 已配对后的空闲上限。 */
  idleMs: number;
  /** 连接后必须在此时间内发送 HELLO。 */
  helloTimeoutMs: number;
}

export const DEFAULT_TIMINGS: RoomTimings = {
  waitingMs: Number(process.env.WAITING_MS ?? 3 * 60_000),
  graceMs: Number(process.env.GRACE_MS ?? 60_000),
  ticketMs: Number(process.env.TICKET_MS ?? 30_000),
  idleMs: Number(process.env.IDLE_MS ?? 10 * 60_000),
  helloTimeoutMs: 5_000,
};

const MAX_CODE_ATTEMPTS = 5;

interface Room {
  roomId: string;
  code: string;
  createdAt: number;
  expiresAt: number;
  state: RoomState;
  sockets: [WebSocket | null, WebSocket | null];
  /** 该座位已签发但尚未兑换的 ticket 过期时间；0 表示空闲。 */
  pendingUntil: [number, number];
  lastActivity: number;
  waitingTimer?: NodeJS.Timeout;
  idleTimer?: NodeJS.Timeout;
  graceTimers: [NodeJS.Timeout | null, NodeJS.Timeout | null];
}

interface TicketRecord {
  roomId: string;
  seat: Seat;
  expiresAt: number;
}

interface ResumeRecord {
  roomId: string;
  seat: Seat;
  expiresAt: number;
}

interface Context {
  roomId: string;
  seat: Seat;
  helloDone: boolean;
  helloTimer?: NodeJS.Timeout;
}

export type JoinResult =
  | { ok: true; roomId: string; ticket: string; expiresAt: number }
  | { ok: false; error: 'ROOM_NOT_FOUND' | 'ROOM_FULL' | 'ROOM_EXPIRED' };

export type CreateResult = { code: string; roomId: string; ticket: string; expiresAt: number };

/**
 * 房间状态机 + 盲转发（`docs/PROTOCOL.md` §2、§5）。
 *
 * 三条不可妥协的规则：
 * 1. 服务端从不存消息，也不解析 0x10–0x30 的 payload；
 * 2. 每个房间最多两个连接，第三个无论凭证是否有效都拒绝；
 * 3. 任何销毁路径都必须广播 ROOM_CLOSED 并关闭连接，避免半开。
 */
export class RoomService {
  constructor(private readonly timings: RoomTimings = DEFAULT_TIMINGS) {}

  private readonly rooms = new Map<string, Room>();
  private readonly byCode = new Map<string, string>();
  private readonly tickets = new Map<string, TicketRecord>();
  private readonly resumes = new Map<string, ResumeRecord>();
  private readonly contexts = new Map<WebSocket, Context>();

  get roomCount(): number {
    return this.rooms.size;
  }

  createRoom(): CreateResult | null {
    let code: string | undefined;
    for (let i = 0; i < MAX_CODE_ATTEMPTS; i++) {
      const candidate = String(randomInt(0, 100_000_000)).padStart(8, '0');
      if (!this.byCode.has(candidate)) {
        code = candidate;
        break;
      }
    }
    if (!code) return null;

    const now = Date.now();
    const roomId = randomBytes(16).toString('base64url');
    const room: Room = {
      roomId,
      code,
      createdAt: now,
      expiresAt: now + this.timings.waitingMs,
      state: 'WAITING',
      sockets: [null, null],
      pendingUntil: [0, 0],
      lastActivity: now,
      graceTimers: [null, null],
    };

    this.rooms.set(roomId, room);
    this.byCode.set(code, roomId);
    room.waitingTimer = setTimeout(() => this.destroy(room, CloseReason.WAITING_TIMEOUT), this.timings.waitingMs);
    room.waitingTimer.unref();

    return { code, roomId, ticket: this.issueTicket(room, 0), expiresAt: room.expiresAt };
  }

  join(rawCode: string): JoinResult {
    const roomId = this.byCode.get(rawCode);
    if (!roomId) return { ok: false, error: 'ROOM_NOT_FOUND' };

    const room = this.rooms.get(roomId);
    if (!room || room.state === 'DESTROYED') return { ok: false, error: 'ROOM_NOT_FOUND' };

    if (Date.now() > room.expiresAt && room.state === 'WAITING') {
      this.destroy(room, CloseReason.EXPIRED);
      return { ok: false, error: 'ROOM_EXPIRED' };
    }

    // 座位只有在“确实连着”或“票还在有效期内”时才算占用。掉线后允许用同一个码
    // 重新加入——包括创建者（seat 0）：码是唯一凭证，座位本身不携带身份。
    // 优先复用 seat 1，保持“创建者 0 / 加入者 1”的常规布局。
    const now = Date.now();
    const free = ([0, 1] as const).filter((seat) => room.sockets[seat] === null && room.pendingUntil[seat] <= now);
    if (free.length === 0) return { ok: false, error: 'ROOM_FULL' };
    const seat: Seat = free.includes(1) ? 1 : 0;

    return {
      ok: true,
      roomId: room.roomId,
      ticket: this.issueTicket(room, seat),
      expiresAt: room.expiresAt,
    };
  }

  /** HTTP 层换到 ticket 后调用；返回 null 表示 ticket 无效。 */
  redeemTicket(token: string): { room: Room; seat: Seat } | null {
    const record = this.tickets.get(token);
    if (!record) return null;
    this.tickets.delete(token);
    if (record.expiresAt < Date.now()) return null;

    const room = this.rooms.get(record.roomId);
    if (!room || room.state === 'DESTROYED') return null;

    room.pendingUntil[record.seat] = 0;
    // 只要座位当前没有连接就可以兑换。重新用码加入依赖这一点：
    // 之前用 everAttached 拦截，导致 join 返回 200 但 WS 升级被 401 拒绝。
    if (room.sockets[record.seat]) return null;
    return { room, seat: record.seat };
  }

  redeemResume(token: string): { room: Room; seat: Seat } | null {
    const record = this.resumes.get(token);
    if (!record) return null;
    this.resumes.delete(token);
    if (record.expiresAt < Date.now()) return null;

    const room = this.rooms.get(record.roomId);
    if (!room || room.state === 'DESTROYED') return null;
    // 座位已经被新连接占走（例如用码重新加入），旧的 resume 不能再抢回来。
    if (room.sockets[record.seat]) return null;
    return { room, seat: record.seat };
  }

  /** 连接建立后立即调用；此时还没有 HELLO。 */
  attach(ws: WebSocket, room: Room, seat: Seat, resumed = false): void {
    console.log(`[relay] ws open room=${room.roomId.slice(0, 6)} seat=${seat} resumed=${resumed}`);
    room.sockets[seat] = ws;

    const context: Context = { roomId: room.roomId, seat, helloDone: false };
    context.helloTimer = setTimeout(() => {
      this.send(ws, errorFrame(ErrorCode.PROTOCOL));
      ws.close(1008, 'hello timeout');
    }, this.timings.helloTimeoutMs);
    context.helloTimer.unref();
    this.contexts.set(ws, context);

    if (resumed) {
      this.clearGrace(room, seat);
      this.send(ws, sessionReset());
      const other = room.sockets[1 - seat];
      if (other) this.send(other, sessionReset());
    }

    // 两个座位都在，房间就该是 ACTIVE——无论是 resume 还是用码重新加入。
    if (room.sockets[0] && room.sockets[1] && room.state !== 'ACTIVE') {
      room.state = 'ACTIVE';
      if (room.waitingTimer) {
        clearTimeout(room.waitingTimer);
        room.waitingTimer = undefined;
      }
      this.touch(room);
    }
  }

  /** 处理一条完整的 WebSocket 消息。帧格式见 `docs/PROTOCOL.md` §2。 */
  handleFrame(ws: WebSocket, data: Buffer): void {
    const context = this.contexts.get(ws);
    if (!context) {
      ws.close(1008, 'unknown connection');
      return;
    }
    const room = this.rooms.get(context.roomId);
    if (!room || room.state === 'DESTROYED') {
      ws.close(1000, 'room gone');
      return;
    }

    if (data.length < 2 || data[0] !== 1) {
      this.fail(ws, room, ErrorCode.PROTOCOL);
      return;
    }

    const type = data[1] as number;

    if (!context.helloDone) {
      if (type !== FrameType.HELLO || data.length < 4) {
        this.fail(ws, room, ErrorCode.PROTOCOL);
        return;
      }
      const minVersion = data[2] as number;
      const version = data[3] as number;
      if (minVersion > 1 || version < 1) {
        this.send(ws, Buffer.from([1, FrameType.UNSUPPORTED_VERSION, 1, 1]));
        ws.close(1002, 'unsupported version');
        return;
      }
      context.helloDone = true;
      if (context.helloTimer) clearTimeout(context.helloTimer);

      const otherSeat = (1 - context.seat) as Seat;
      const other = room.sockets[otherSeat];
      const resumeToken = this.issueResume(room, context.seat);
      this.send(ws, helloOk(context.seat, other !== null, resumeToken));

      if (other) this.send(other, peerJoined(context.seat));
      if (room.sockets[0] && room.sockets[1] && room.state === 'WAITING') {
        room.state = 'ACTIVE';
        if (room.waitingTimer) clearTimeout(room.waitingTimer);
        room.waitingTimer = undefined;
        this.touch(room);
      }
      return;
    }

    if (type === FrameType.BYE) {
      this.destroy(room, CloseReason.DESTROYED_BY_PEER);
      return;
    }

    if (isRelayType(type)) {
      const other = room.sockets[1 - context.seat];
      if (other) {
        this.touch(room);
        // 原样转发：不解析、不记录 payload。
        this.send(other, data);
      }
      return;
    }

    this.fail(ws, room, ErrorCode.PROTOCOL);
  }

  handleClose(ws: WebSocket): void {
    const context = this.contexts.get(ws);
    this.contexts.delete(ws);
    if (!context) return;

    const room = this.rooms.get(context.roomId);
    if (!room || room.state === 'DESTROYED') return;

    if (room.sockets[context.seat] === ws) room.sockets[context.seat] = null;
    if (context.helloTimer) clearTimeout(context.helloTimer);

    const other = room.sockets[1 - context.seat];
    if (other) this.send(other, peerLeft(context.seat, 2));

    if (!room.sockets[0] && !room.sockets[1]) {
      if (room.state === 'WAITING') {
        // 还没等到人：创建者可能只是切去拨号/锁屏。房间保留到等待窗口结束，
        // 而不是立刻销毁——否则"建房后去打电话"这个核心流程必死。
        return;
      }
      // 已配对后双方同时掉线（都切了后台）：同样给宽限期，不立刻销毁。
      // 显式 BYE 仍然是立即销毁，语义不受影响。
    }

    // 有人掉线时暂停空闲计时：否则旧的空闲截止时间可能先到，
    // 把宽限期截断，客户端按 graceMs 显示的倒计时就对不上了。
    if (room.idleTimer) {
      clearTimeout(room.idleTimer);
      room.idleTimer = undefined;
    }

    room.state = 'DISCONNECTED';
    this.clearGrace(room, context.seat);
    const timer = setTimeout(() => {
      if (!room.sockets[context.seat]) this.destroy(room, CloseReason.EXPIRED);
    }, this.timings.graceMs);
    timer.unref();
    room.graceTimers[context.seat] = timer;
  }

  /** 关闭整个服务时清理所有定时器，避免测试进程挂住。 */
  dispose(): void {
    for (const room of [...this.rooms.values()]) {
      this.destroy(room, CloseReason.BOTH_OFFLINE);
    }
    this.tickets.clear();
    this.resumes.clear();
    this.contexts.clear();
  }

  private issueTicket(room: Room, seat: Seat): string {
    const token = randomBytes(32).toString('base64url');
    const expiresAt = Date.now() + this.timings.ticketMs;
    this.tickets.set(token, { roomId: room.roomId, seat, expiresAt });
    room.pendingUntil[seat] = expiresAt;
    return token;
  }

  private issueResume(room: Room, seat: Seat): Buffer {
    const token = randomBytes(32);
    this.resumes.set(token.toString('base64url'), {
      roomId: room.roomId,
      seat,
      // resume 要在整个宽限期内可用：切后台几分钟再回来也能接上。
      expiresAt: Date.now() + this.timings.graceMs,
    });
    return token;
  }

  private touch(room: Room): void {
    room.lastActivity = Date.now();
    if (room.idleTimer) clearTimeout(room.idleTimer);
    room.idleTimer = setTimeout(() => this.destroy(room, CloseReason.EXPIRED), this.timings.idleMs);
    room.idleTimer.unref();
  }

  private clearGrace(room: Room, seat: Seat): void {
    const timer = room.graceTimers[seat];
    if (timer) clearTimeout(timer);
    room.graceTimers[seat] = null;
  }

  private fail(ws: WebSocket, room: Room, code: number): void {
    this.send(ws, errorFrame(code));
    this.destroy(room, CloseReason.DESTROYED_BY_PEER);
    ws.close(1008, 'protocol error');
  }

  private send(ws: WebSocket, frameData: Buffer): void {
    if (ws.readyState === WebSocket.OPEN) ws.send(frameData);
  }

  private destroy(room: Room, reason: number): void {
    if (room.state === 'DESTROYED') return;
    console.log(`[relay] room closed room=${room.roomId.slice(0, 6)} reason=${reason}`);
    room.state = 'DESTROYED';

    if (room.waitingTimer) clearTimeout(room.waitingTimer);
    if (room.idleTimer) clearTimeout(room.idleTimer);
    this.clearGrace(room, 0);
    this.clearGrace(room, 1);
    room.waitingTimer = undefined;
    room.idleTimer = undefined;

    this.byCode.delete(room.code);
    this.rooms.delete(room.roomId);

    for (const socket of room.sockets) {
      if (!socket) continue;
      this.contexts.delete(socket);
      if (socket.readyState === WebSocket.OPEN) {
        this.send(socket, roomClosed(reason));
        socket.close(1000, 'room closed');
      }
    }
    room.sockets = [null, null];
  }
}
