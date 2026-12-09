import crypto from 'node:crypto';

const ALGORITHM = 'aes-256-gcm';
const IV_LENGTH = 12;
const SALT_LENGTH = 16;

function deriveKey(masterSecret: string, salt: Buffer): Buffer {
  return crypto.scryptSync(masterSecret, salt, 32);
}

/**
 * Encrypts a plaintext API key using AES-256-GCM.
 * Output format: base64(salt):base64(iv):base64(authTag):base64(ciphertext)
 */
export function encryptApiKey(plainKey: string, masterSecret: string): string {
  if (!plainKey.trim()) throw new Error('API key must not be empty');
  if (!masterSecret || masterSecret.length < 8) {
    throw new Error('MASTER_SECRET must be at least 8 characters');
  }

  const salt = crypto.randomBytes(SALT_LENGTH);
  const iv = crypto.randomBytes(IV_LENGTH);
  const key = deriveKey(masterSecret, salt);

  const cipher = crypto.createCipheriv(ALGORITHM, key, iv);
  const encrypted = Buffer.concat([cipher.update(plainKey.trim(), 'utf8'), cipher.final()]);
  const authTag = cipher.getAuthTag();

  return [
    salt.toString('base64'),
    iv.toString('base64'),
    authTag.toString('base64'),
    encrypted.toString('base64'),
  ].join(':');
}

/**
 * Decrypts an AES-256-GCM encrypted API key.
 */
export function decryptApiKey(encryptedPayload: string, masterSecret: string): string {
  const parts = encryptedPayload.split(':');
  if (parts.length !== 4) {
    throw new Error('Invalid encrypted API key format');
  }

  const [saltB64, ivB64, tagB64, dataB64] = parts;
  const salt = Buffer.from(saltB64, 'base64');
  const iv = Buffer.from(ivB64, 'base64');
  const authTag = Buffer.from(tagB64, 'base64');
  const encryptedData = Buffer.from(dataB64, 'base64');

  const key = deriveKey(masterSecret, salt);
  const decipher = crypto.createDecipheriv(ALGORITHM, key, iv);
  decipher.setAuthTag(authTag);

  const decrypted = Buffer.concat([decipher.update(encryptedData), decipher.final()]);
  return decrypted.toString('utf8');
}
