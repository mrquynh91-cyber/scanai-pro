import test from 'node:test';
import assert from 'node:assert/strict';
import { encryptApiKey, decryptApiKey } from './crypto.js';

test('encryptApiKey and decryptApiKey round-trip', () => {
  const secret = 'super-secret-master-key-123';
  const rawKey = 'AIzaSyDummyTestKey123456789';
  const encrypted = encryptApiKey(rawKey, secret);

  assert.notEqual(encrypted, rawKey);
  assert.equal(encrypted.split(':').length, 4);

  const decrypted = decryptApiKey(encrypted, secret);
  assert.equal(decrypted, rawKey);
});

test('decryptApiKey fails with wrong master secret', () => {
  const encrypted = encryptApiKey('AIzaSyDummyTestKey123456789', 'correct-secret-123');
  assert.throws(() => decryptApiKey(encrypted, 'wrong-secret-456'));
});
