// ZC/1 测试向量生成器（独立参考实现）。
//
// 目的：Kotlin 实现与协议文档之间没有"共同代码"可以对照，唯一可靠的办法是
// 用另一套完全独立的实现（Node 的 OpenSSL 绑定）算出同样的字节，再由 Kotlin
// 逐项比对。生成结果写入 :core:crypto 的测试资源。
//
// 用法：node docs/vectors/generate.mjs

import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(here, '../..');
const outFile = path.join(
  repoRoot,
  'packages/android/core/crypto/src/test/resources/zc1.json',
);

const hex = (buf) => Buffer.from(buf).toString('hex');
const fromBase64Url = (s) => Buffer.from(s, 'base64url');

function newKeyPair() {
  const { privateKey, publicKey } = crypto.generateKeyPairSync('x25519');
  const priv = fromBase64Url(privateKey.export({ format: 'jwk' }).d);
  const pub = fromBase64Url(publicKey.export({ format: 'jwk' }).x);
  return { priv, pub, privateKey, publicKey };
}

/** RFC 5869 HKDF-Expand-SHA256 */
function expand(prk, info, length) {
  const blocks = [];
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

const LABEL = Buffer.from('ZC/1', 'utf8');
const seqBytes = (seq) => {
  const buf = Buffer.alloc(8);
  buf.writeBigUInt64BE(BigInt(seq), 0);
  return buf;
};

function seal(key, type, seq, plaintext) {
  const nonce = Buffer.concat([Buffer.alloc(4), seqBytes(seq)]);
  const aad = Buffer.concat([LABEL, Buffer.from([type]), seqBytes(seq)]);
  const cipher = crypto.createCipheriv('aes-256-gcm', key, nonce, { authTagLength: 16 });
  cipher.setAAD(aad);
  const body = Buffer.concat([cipher.update(plaintext), cipher.final()]);
  return Buffer.concat([body, cipher.getAuthTag()]);
}

const A = newKeyPair();
const B = newKeyPair();

const roomId = crypto.randomBytes(16);
const sharedSecret = crypto.diffieHellman({
  privateKey: A.privateKey,
  publicKey: B.publicKey,
});

const transcript = Buffer.concat([LABEL, Buffer.from([0]), roomId, A.pub, B.pub]);
const salt = crypto.createHash('sha256').update(transcript).digest();
const prk = crypto.createHmac('sha256', salt).update(sharedSecret).digest();

const kA2B = expand(prk, 'ZC/1 k a2b', 32);
const kB2A = expand(prk, 'ZC/1 k b2a', 32);
const confirmKeyA = expand(prk, 'ZC/1 confirm a', 32);
const confirmKeyB = expand(prk, 'ZC/1 confirm b', 32);
const sasRaw = expand(prk, 'ZC/1 sas', 8);
const sasValue = sasRaw.readUInt32BE(0) % 1_000_000;

const confirmA = crypto
  .createHmac('sha256', confirmKeyA)
  .update('confirm a')
  .update(transcript)
  .digest();
const confirmB = crypto
  .createHmac('sha256', confirmKeyB)
  .update('confirm b')
  .update(transcript)
  .digest();

const text = 'hello 零聊';
const textPlaintext = Buffer.from(text, 'utf8');
const textCiphertext = seal(kA2B, 0x20, 0, textPlaintext);

const imageMime = 'image/webp';
const imageWidth = 64;
const imageHeight = 48;
const imageBytes = Buffer.from('89504e470d0a1a0a0000000d49484452', 'hex');
const mimeBytes = Buffer.from(imageMime, 'ascii');
const imagePlaintext = Buffer.concat([
  Buffer.from([mimeBytes.length]),
  mimeBytes,
  Buffer.from([imageWidth >> 8, imageWidth & 0xff, imageHeight >> 8, imageHeight & 0xff]),
  imageBytes,
]);
const imageCiphertext = seal(kA2B, 0x21, 1, imagePlaintext);

const vectors = {
  protocol: 'ZC/1',
  generatedBy: 'docs/vectors/generate.mjs (node:crypto)',
  note: 'Kotlin 端必须逐项复算一致；任何改动都要同时更新 docs/PROTOCOL.md',
  keyPairs: [
    { privateKey: hex(A.priv), publicKey: hex(A.pub) },
    { privateKey: hex(B.priv), publicKey: hex(B.pub) },
  ],
  roomId: hex(roomId),
  transcript: hex(transcript),
  salt: hex(salt),
  sharedSecret: hex(sharedSecret),
  prk: hex(prk),
  kA2B: hex(kA2B),
  kB2A: hex(kB2A),
  confirmKeyA: hex(confirmKeyA),
  confirmKeyB: hex(confirmKeyB),
  sasValue,
  sas: String(sasValue).padStart(6, '0'),
  confirmA: hex(confirmA),
  confirmB: hex(confirmB),
  text: {
    plaintext: text,
    seq: 0,
    ciphertext: hex(textCiphertext),
  },
  image: {
    mime: imageMime,
    width: imageWidth,
    height: imageHeight,
    bytes: hex(imageBytes),
    seq: 1,
    ciphertext: hex(imageCiphertext),
  },
};

fs.mkdirSync(path.dirname(outFile), { recursive: true });
fs.writeFileSync(outFile, JSON.stringify(vectors, null, 2) + '\n');
console.log(`wrote ${path.relative(repoRoot, outFile)}`);
console.log(`sas=${vectors.sas} kA2B=${vectors.kA2B.slice(0, 16)}…`);
