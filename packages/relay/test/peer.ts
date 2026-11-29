// ZC/1 命令行对端（自测/联调用）。
//
//   tsx test/peer.ts --create             # 建房，作为 seat A，打印 8 位码
//   tsx test/peer.ts 12345678             # 用码加入，作为 seat B
//   tsx test/peer.ts 12345678 --send "hi" # 连上并握手完成后自动发一条
//
// 交互：直接输入文字回车即发送；/img <path> 发送图片；/bye 退出并销毁房间。

import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import readline from 'node:readline';

const BASE = (process.env.RELAY ?? 'http://100.116.170.8:8080').replace(/\/$/, '');
const VERSION = 1;

const TYPE = {
  HELLO: 0x01,
  HELLO_OK: 0x02,
  UNSUPPORTED_VERSION: 0x03,
  KEY_INIT: 0x10,
  KEY_RESP: 0x11,
  KEY_CONFIRM: 0x12,
  KEY_CONFIRMED: 0x13,
  TEXT: 0x20,
  IMAGE: 0x21,
  FILE: 0x22,
  TYPING: 0x30,
  ACK: 0x31,
  BYE: 0x40,
  PEER_JOINED: 0x50,
  PEER_LEFT: 0x51,
  ROOM_CLOSED: 0x52,
  SESSION_RESET: 0x53,
  ERROR: 0x7f,
} as const;

const LABEL = Buffer.from('ZC/1', 'utf8');
const b64u = (buf: Buffer) => buf.toString('base64url');
const fromB64u = (s: string) => Buffer.from(s, 'base64url');

const args = process.argv.slice(2);
const createMode = args.includes('--create');
const codeArg = args.find((a) => /^\d{8}$/.test(a));
const fileIdx = args.indexOf('--file');
const autoFile = fileIdx >= 0 ? args[fileIdx + 1] : undefined;
const sendIdx = args.indexOf('--send');
const autoSend = sendIdx >= 0 ? args[sendIdx + 1] : undefined;
const outboxIdx = args.indexOf('--outbox');
const outboxPath = outboxIdx >= 0 ? args[outboxIdx + 1] : undefined;
const timeoutIdx = args.indexOf('--timeout');
const timeoutSec = timeoutIdx >= 0 ? Number(args[timeoutIdx + 1]) : 0;

function frame(type: number, payload: Buffer = Buffer.alloc(0)): Buffer {
  return Buffer.concat([Buffer.from([VERSION, type]), payload]);
}

function seqBytes(seq: number): Buffer {
  const buf = Buffer.alloc(8);
  buf.writeBigUInt64BE(BigInt(seq), 0);
  return buf;
}

function expand(prk: Buffer, info: string, length: number): Buffer {
  const blocks: Buffer[] = [];
  let previous = Buffer.alloc(0);
  let produced = 0;
  let counter = 1;
  while (produced < length) {
    previous = crypto
      .createHmac('sha256', prk)
      .update(previous)
      .update(Buffer.from(info, 'utf8'))
      .update(Buffer.from([counter]))
      .digest();
    blocks.push(previous);
    produced += previous.length;
    counter += 1;
  }
  return Buffer.concat(blocks).subarray(0, length);
}

function seal(key: Buffer, type: number, seq: number, plaintext: Buffer): Buffer {
  const nonce = Buffer.concat([Buffer.alloc(4), seqBytes(seq)]);
  const aad = Buffer.concat([LABEL, Buffer.from([type]), seqBytes(seq)]);
  const cipher = crypto.createCipheriv('aes-256-gcm', key, nonce, { authTagLength: 16 });
  cipher.setAAD(aad);
  const body = Buffer.concat([cipher.update(plaintext), cipher.final()]);
  return Buffer.concat([body, cipher.getAuthTag()]);
}

function open(key: Buffer, type: number, seq: number, ciphertext: Buffer): Buffer {
  const nonce = Buffer.concat([Buffer.alloc(4), seqBytes(seq)]);
  const aad = Buffer.concat([LABEL, Buffer.from([type]), seqBytes(seq)]);
  const tag = ciphertext.subarray(ciphertext.length - 16);
  const body = ciphertext.subarray(0, ciphertext.length - 16);
  const decipher = crypto.createDecipheriv('aes-256-gcm', key, nonce, { authTagLength: 16 });
  decipher.setAAD(aad);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(body), decipher.final()]);
}

interface Keys {
  kA2B: Buffer;
  kB2A: Buffer;
  kcA: Buffer;
  kcB: Buffer;
  sas: string;
}

function deriveKeys(ss: Buffer, roomId: Buffer, pubA: Buffer, pubB: Buffer): { keys: Keys; transcript: Buffer } {
  const transcript = Buffer.concat([LABEL, Buffer.from([0]), roomId, pubA, pubB]);
  const salt = crypto.createHash('sha256').update(transcript).digest();
  const prk = crypto.createHmac('sha256', salt).update(ss).digest();
  const sasRaw = expand(prk, 'ZC/1 sas', 8);
  return {
    transcript,
    keys: {
      kA2B: expand(prk, 'ZC/1 k a2b', 32),
      kB2A: expand(prk, 'ZC/1 k b2a', 32),
      kcA: expand(prk, 'ZC/1 confirm a', 32),
      kcB: expand(prk, 'ZC/1 confirm b', 32),
      sas: String(sasRaw.readUInt32BE(0) % 1_000_000).padStart(6, '0'),
    },
  };
}

function newKeyPair() {
  const { privateKey, publicKey } = crypto.generateKeyPairSync('x25519');
  return {
    privateKey,
    publicKey,
    pub: fromB64u(publicKey.export({ format: 'jwk' }).x as string),
  };
}

function publicKeyObject(raw: Buffer) {
  return crypto.createPublicKey({
    key: { kty: 'OKP', crv: 'X25519', x: b64u(raw) },
    format: 'jwk',
  });
}

async function post(pathname: string) {
  const response = await fetch(`${BASE}${pathname}`, { method: 'POST' });
  const body = await response.json();
  if (!response.ok) throw new Error(`${pathname} -> ${response.status} ${JSON.stringify(body)}`);
  return body as Record<string, string>;
}

let seat: 0 | 1 | null = null;
let roomId: Buffer | null = null;
let keyPair: ReturnType<typeof newKeyPair> | null = null;
let keys: Keys | null = null;
let transcript: Buffer | null = null;
let sendKey: Buffer | null = null;
let recvKey: Buffer | null = null;
let sendSeq = 0;
let expectSeq = 0;
let socket: WebSocket | null = null;
let autoSent = false;
const pendingOutbox: string[] = [];
let outboxOffset = 0;

function ready(): boolean {
  return sendKey !== null;
}

function say(text: string) {
  if (!socket || !ready()) return;
  const sealed = seal(sendKey!, TYPE.TEXT, sendSeq, Buffer.from(text, 'utf8'));
  socket.send(frame(TYPE.TEXT, Buffer.concat([seqBytes(sendSeq), sealed])));
  sendSeq += 1;
  console.log(`[me] ${text}`);
}

function sendImage(file: string) {
  if (!socket || !ready()) return;
  const bytes = fs.readFileSync(file);
  if (bytes.length > 10 * 1024 * 1024) {
    console.log(`! 文件 ${bytes.length} 字节，超过 10 MiB 上限`);
    return;
  }
  const mime = file.endsWith('.png') ? 'image/png' : file.endsWith('.webp') ? 'image/webp' : 'image/jpeg';
  const mimeBytes = Buffer.from(mime, 'ascii');
  const header = Buffer.alloc(1 + mimeBytes.length + 4);
  header[0] = mimeBytes.length;
  mimeBytes.copy(header, 1);
  header.writeUInt16BE(0, 1 + mimeBytes.length);
  header.writeUInt16BE(0, 3 + mimeBytes.length);

  const sealed = seal(sendKey!, TYPE.IMAGE, sendSeq, Buffer.concat([header, bytes]));
  socket.send(frame(TYPE.IMAGE, Buffer.concat([seqBytes(sendSeq), sealed])));
  sendSeq += 1;
  console.log(`[me] image ${path.basename(file)} (${bytes.length} bytes)`);
}

function sendFile(file: string) {
  if (!socket || !ready()) return;
  const bytes = fs.readFileSync(file);
  if (bytes.length > 10 * 1024 * 1024) {
    console.log(`! 文件 ${bytes.length} 字节，超过 10 MiB 上限`);
    return;
  }
  const name = Buffer.from(path.basename(file), 'utf8').subarray(0, 120);
  const mime = Buffer.from('application/octet-stream', 'ascii');
  const header = Buffer.alloc(1 + name.length + 1 + mime.length);
  header[0] = name.length;
  name.copy(header, 1);
  header[1 + name.length] = mime.length;
  mime.copy(header, 2 + name.length);

  const sealed = seal(sendKey!, TYPE.FILE, sendSeq, Buffer.concat([header, bytes]));
  socket.send(frame(TYPE.FILE, Buffer.concat([seqBytes(sendSeq), sealed])));
  sendSeq += 1;
  console.log(`[me] file ${path.basename(file)} (${bytes.length} bytes)`);
}

function ack(seq: number) {
  socket?.send(frame(TYPE.ACK, seqBytes(seq)));
}

function becomeReady() {
  if (!keys || seat === null) return;
  sendKey = seat === 0 ? keys.kA2B : keys.kB2A;
  recvKey = seat === 0 ? keys.kB2A : keys.kA2B;
  console.log(`READY seat=${seat} sas=${keys.sas}`);
  if (autoSend && !autoSent) {
    autoSent = true;
    say(autoSend);
  }
  if (autoFile && !autoSent) {
    autoSent = true;
    sendFile(autoFile);
  }
  while (pendingOutbox.length > 0 && ready()) {
    say(pendingOutbox.shift() as string);
  }
}

function onFrame(buf: Buffer) {
  const type = buf[1] as number;
  const payload = buf.subarray(2);

  switch (type) {
    case TYPE.HELLO_OK: {
      seat = payload[1] as 0 | 1;
      const peerPresent = payload[2] === 1;
      console.log(`HELLO_OK seat=${seat} peerPresent=${peerPresent}`);
      if (seat === 0 && peerPresent) startHandshake();
      break;
    }

    case TYPE.PEER_JOINED:
      console.log('PEER_JOINED');
      startHandshake();
      break;

    case TYPE.KEY_INIT: {
      if (seat !== 1 || !roomId) break;
      const pubA = Buffer.from(payload);
      const pair = newKeyPair();
      keyPair = pair;
      const ss = crypto.diffieHellman({ privateKey: pair.privateKey, publicKey: publicKeyObject(pubA) });
      const derived = deriveKeys(ss, roomId, pubA, pair.pub);
      keys = derived.keys;
      transcript = derived.transcript;
      socket!.send(frame(TYPE.KEY_RESP, pair.pub));
      console.log('KEY_RESP sent');
      break;
    }

    case TYPE.KEY_RESP: {
      if (seat !== 0 || !roomId || !keyPair) break;
      const pubB = Buffer.from(payload);
      const ss = crypto.diffieHellman({ privateKey: keyPair.privateKey, publicKey: publicKeyObject(pubB) });
      const derived = deriveKeys(ss, roomId, keyPair.pub, pubB);
      keys = derived.keys;
      transcript = derived.transcript;
      const tag = crypto.createHmac('sha256', keys.kcA).update('confirm a').update(transcript).digest();
      socket!.send(frame(TYPE.KEY_CONFIRM, tag));
      console.log('KEY_CONFIRM sent');
      break;
    }

    case TYPE.KEY_CONFIRM: {
      if (seat !== 1 || !keys) break;
      const expected = crypto.createHmac('sha256', keys.kcA).update('confirm a').update(transcript!).digest();
      if (!crypto.timingSafeEqual(expected, payload)) {
        console.log('! A 的确认标签不匹配，握手失败');
        process.exit(1);
      }
      const tag = crypto.createHmac('sha256', keys.kcB).update('confirm b').update(transcript!).digest();
      socket!.send(frame(TYPE.KEY_CONFIRMED, tag));
      becomeReady();
      break;
    }

    case TYPE.KEY_CONFIRMED: {
      if (seat !== 0 || !keys) break;
      const expected = crypto.createHmac('sha256', keys.kcB).update('confirm b').update(transcript!).digest();
      if (!crypto.timingSafeEqual(expected, payload)) {
        console.log('! B 的确认标签不匹配，握手失败');
        process.exit(1);
      }
      becomeReady();
      break;
    }

    case TYPE.TEXT: {
      if (!recvKey) break;
      const seq = Number(payload.readBigUInt64BE(0));
      if (seq !== expectSeq) {
        console.log(`! 序号不连续：期望 ${expectSeq}，收到 ${seq}`);
        process.exit(1);
      }
      try {
        const plain = open(recvKey, TYPE.TEXT, seq, payload.subarray(8));
        expectSeq += 1;
        ack(seq);
        console.log(`[peer] ${plain.toString('utf8')}`);
      } catch {
        console.log('! 解密失败');
        process.exit(1);
      }
      break;
    }

    case TYPE.IMAGE: {
      if (!recvKey) break;
      const seq = Number(payload.readBigUInt64BE(0));
      const plain = open(recvKey, TYPE.IMAGE, seq, payload.subarray(8));
      expectSeq += 1;
      const mimeLen = plain[0] as number;
      const mime = plain.subarray(1, 1 + mimeLen).toString('ascii');
      const out = `/var/tmp/opencode/received-${Date.now()}.${mime.split('/')[1] ?? 'bin'}`;
      fs.writeFileSync(out, plain.subarray(1 + mimeLen + 4));
      ack(seq);
      console.log(`[peer] image ${mime} -> ${out}`);
      break;
    }

    case TYPE.FILE: {
      if (!recvKey) break;
      const seq = Number(payload.readBigUInt64BE(0));
      const plain = open(recvKey, TYPE.FILE, seq, payload.subarray(8));
      expectSeq += 1;
      const nameLen = plain[0] as number;
      const name = plain.subarray(1, 1 + nameLen).toString('utf8');
      const mimeLen = plain[1 + nameLen] as number;
      const mime = plain.subarray(2 + nameLen, 2 + nameLen + mimeLen).toString('ascii');
      const body = plain.subarray(2 + nameLen + mimeLen);
      const out = `/var/tmp/opencode/file-${Date.now()}-${name.replace(/[^\w.-]/g, '_')}`;
      fs.writeFileSync(out, body);
      ack(seq);
      console.log(`[peer] file ${name} (${mime}, ${body.length} bytes) -> ${out}`);
      break;
    }

    case TYPE.PEER_LEFT:
      console.log('PEER_LEFT');
      break;

    case TYPE.ROOM_CLOSED:
      console.log(`ROOM_CLOSED reason=${payload[0]}`);
      process.exit(0);
      break;

    case TYPE.SESSION_RESET: {
      console.log('SESSION_RESET -> 重新握手');
      keyPair = null;
      keys = null;
      transcript = null;
      sendKey = null;
      recvKey = null;
      sendSeq = 0;
      expectSeq = 0;
      if (seat === 0) {
        // 给对端一点时间完成 HELLO，避免 KEY_INIT 早于它的通道建立。
        setTimeout(startHandshake, 300);
      }
      break;
    }

    case TYPE.ERROR:
      console.log(`ERROR code=0x${payload.readUInt16BE(0).toString(16)} retryAfter=${payload.readUInt16BE(2)}`);
      break;

    default:
      console.log(`frame 0x${type.toString(16)}`);
  }
}

function startHandshake() {
  if (seat !== 0 || keyPair || !socket) return;
  const pair = newKeyPair();
  keyPair = pair;
  socket.send(frame(TYPE.KEY_INIT, pair.pub));
  console.log('KEY_INIT sent');
}

async function main() {
  let ticket: string;
  let code: string;

  if (createMode) {
    const room = await post('/v1/rooms');
    code = room.code;
    ticket = room.ticket;
    roomId = fromB64u(room.roomId);
    console.log(`code=${code}`);
    console.log(`（在另一台设备上创建，或用本进程等待对方加入）`);
  } else {
    if (!codeArg) {
      console.log('用法：tsx test/peer.ts 12345678  或  --create');
      process.exit(1);
    }
    code = codeArg;
    const room = await post(`/v1/rooms/${code}/join`);
    ticket = room.ticket;
    roomId = fromB64u(room.roomId);
    console.log(`joined code=${code}`);
  }

  const wsUrl = `${BASE.replace(/^http/, 'ws')}/v1/ws?ticket=${encodeURIComponent(ticket)}`;
  const ws = new WebSocket(wsUrl);
  socket = ws;
  ws.binaryType = 'arraybuffer';

  ws.addEventListener('open', () => {
    ws.send(frame(TYPE.HELLO, Buffer.from([1, 1])));
    console.log('WS open, HELLO sent');
  });
  ws.addEventListener('message', (event) => onFrame(Buffer.from(event.data as ArrayBuffer)));
  ws.addEventListener('close', () => {
    console.log('WS closed');
    process.exit(0);
  });
  ws.addEventListener('error', () => console.log('WS error'));

  if (timeoutSec > 0) {
    setTimeout(() => {
      console.log('timeout');
      process.exit(0);
    }, timeoutSec * 1000);
  }

  if (process.stdin.isTTY) {
    const rl = readline.createInterface({ input: process.stdin });
    rl.on('line', (line) => {
      const text = line.trim();
      if (!text) return;
      if (text === '/bye') {
        ws.send(frame(TYPE.BYE));
        return;
      }
      if (text.startsWith('/img ')) {
        sendImage(text.slice(5).trim());
        return;
      }
      say(text);
    });
  }
}

// 需要演示"对方主动销毁房间"时：kill -USR2 <pid>
process.on('SIGUSR2', () => {
  console.log('SIGUSR2 -> BYE');
  socket?.send(frame(TYPE.BYE));
});

if (outboxPath) {
  setInterval(() => {
    try {
      const content = fs.readFileSync(outboxPath, 'utf8');
      if (content.length > outboxOffset) {
        const chunk = content.slice(outboxOffset);
        outboxOffset = content.length;
        for (const line of chunk.split('\n')) {
          const text = line.trim();
          if (!text) continue;
          if (ready()) say(text);
          else pendingOutbox.push(text);
        }
      }
    } catch {
      // 文件还没创建，忽略
    }
  }, 400).unref();
}

main().catch((error) => {
  console.error('fatal', error);
  process.exit(1);
});
