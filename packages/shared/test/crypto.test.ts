import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  base64ToBytes,
  base64ToPrivateKey,
  base64ToPublicKey,
  base64UrlToBytes,
  bytesToBase64,
  bytesToBase64Url,
  computeSharedSecret,
  concatBytes,
  decryptAES,
  deriveAESKey,
  derivePasswordKey,
  encryptAES,
  generateKeyPair,
  privateKeyToBase64,
  publicKeyToBase64,
  randomBase64Url,
  randomBytes,
  randomId,
} from '../src/index.ts';

test('AES-GCM round-trips and rejects wrong keys or tampered data', () => {
  const key = randomBytes(32);
  const plaintext = new TextEncoder().encode('hello zerochat');
  const encrypted = encryptAES(key, plaintext);

  assert.notEqual(encrypted, bytesToBase64(plaintext));
  assert.deepEqual(decryptAES(key, encrypted), plaintext);
  assert.equal(decryptAES(randomBytes(32), encrypted), null);
  assert.equal(decryptAES(key, 'not-base64'), null);

  const tampered = base64ToBytes(encrypted);
  tampered[tampered.length - 1] ^= 1;
  assert.equal(decryptAES(key, bytesToBase64(tampered)), null);
});

test('AES-GCM rejects data shorter than nonce plus tag', () => {
  const key = randomBytes(32);
  assert.equal(decryptAES(key, bytesToBase64(randomBytes(12))), null);
});

test('HKDF is deterministic and sensitive to salt and info', () => {
  const secret = randomBytes(32);
  const salt = randomBytes(16);
  const a = deriveAESKey(secret, salt, 'zerochat-room-key');
  const b = deriveAESKey(secret, salt, 'zerochat-room-key');
  const otherSalt = deriveAESKey(secret, randomBytes(16), 'zerochat-room-key');
  const otherInfo = deriveAESKey(secret, salt, 'other-info');

  assert.equal(a.length, 32);
  assert.deepEqual(a, b);
  assert.notDeepEqual(a, otherSalt);
  assert.notDeepEqual(a, otherInfo);
});

test('X25519 derives the same shared secret on both sides', () => {
  const alice = generateKeyPair();
  const bob = generateKeyPair();
  const aliceSecret = computeSharedSecret(alice.privateKey, bob.publicKey);
  const bobSecret = computeSharedSecret(bob.privateKey, alice.publicKey);

  assert.deepEqual(aliceSecret, bobSecret);
  assert.equal(alice.publicKey.length, 32);
  assert.equal(alice.privateKey.length, 32);
});

test('key and byte encoding helpers round-trip', () => {
  const bytes = randomBytes(24);
  assert.deepEqual(base64ToBytes(bytesToBase64(bytes)), bytes);
  assert.deepEqual(base64UrlToBytes(bytesToBase64Url(bytes)), bytes);

  const pair = generateKeyPair();
  assert.deepEqual(base64ToPublicKey(publicKeyToBase64(pair.publicKey)), pair.publicKey);
  assert.deepEqual(base64ToPrivateKey(privateKeyToBase64(pair.privateKey)), pair.privateKey);
});

test('random helpers produce the requested shape', () => {
  const a = randomBase64Url(16);
  const b = randomBase64Url(16);

  assert.equal(a.length, 16);
  assert.match(a, /^[A-Za-z0-9_-]+$/);
  assert.notEqual(a, b);

  assert.match(randomId(), /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
});

test('concatBytes preserves order and length', () => {
  const result = concatBytes(new Uint8Array([1, 2]), new Uint8Array([3]), new Uint8Array([]));
  assert.deepEqual(Array.from(result), [1, 2, 3]);
});

test('PBKDF2 is deterministic and password-sensitive', () => {
  const salt = randomBytes(16);
  const a = derivePasswordKey('correct horse battery staple', salt);
  const b = derivePasswordKey('correct horse battery staple', salt);
  const c = derivePasswordKey('wrong password', salt);

  assert.equal(a.length, 32);
  assert.deepEqual(a, b);
  assert.notDeepEqual(a, c);
});
