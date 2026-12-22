// SPDX-License-Identifier: GPL-3.0-only
import { chacha20poly1305 } from "./workspace-crypto-vendor-noble-ciphers.mjs";

const utf8 = new TextEncoder();
const maxUint64 = (1n << 64n) - 1n;
const maxInt64 = (1n << 63n) - 1n;
const maxCiphertextBytes = 1024 * 1024 - 256;
const tagBytes = 16;

function requireBytes(value, name, min, max = min) {
  if (!(value instanceof Uint8Array) || value.length < min || value.length > max) {
    throw new TypeError(`Invalid ${name} bytes`);
  }
}

function requireInteger(value, name, min, max) {
  if (typeof value !== "bigint" || value < min || value > max) {
    throw new RangeError(`Invalid ${name}`);
  }
}

function requireDirection(direction) {
  if (direction !== 1 && direction !== 2) throw new RangeError("Invalid direction");
}

function uuidBytes(value) {
  if (typeof value !== "string" || value.length !== 36 ||
      !/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(value)) {
    throw new TypeError("Invalid UUID");
  }
  const hex = value.replaceAll("-", "");
  return Uint8Array.from({ length: 16 }, (_, i) => Number.parseInt(hex.slice(2 * i, 2 * i + 2), 16));
}

function concatBytes(...parts) {
  const bytes = new Uint8Array(parts.reduce((length, part) => length + part.length, 0));
  let offset = 0;
  for (const part of parts) {
    bytes.set(part, offset);
    offset += part.length;
  }
  return bytes;
}

async function hkdf(input, salt, info) {
  const key = await crypto.subtle.importKey("raw", input, "HKDF", false, ["deriveBits"]);
  return new Uint8Array(await crypto.subtle.deriveBits({ name: "HKDF", hash: "SHA-256", salt, info }, key, 256));
}

// Both peers supply PC then browser. Clear the returned key with fill(0) when finished.
export async function deriveWorkspacePairwiseKey(privateKey, peerPublicBytes, pcDeviceUUID, browserDeviceUUID, epoch) {
  requireBytes(peerPublicBytes, "peer X25519 public key", 32);
  requireInteger(epoch, "key epoch", 1n, maxInt64);

  const epochBytes = new Uint8Array(8);
  new DataView(epochBytes.buffer).setBigUint64(0, epoch);
  const pairInfo = concatBytes(utf8.encode("TERMLINK-PAIRWISE-V1\0"),
    uuidBytes(pcDeviceUUID), uuidBytes(browserDeviceUUID), epochBytes);
  const peer = await crypto.subtle.importKey("raw", peerPublicBytes, "X25519", false, []);
  const salt = await crypto.subtle.digest("SHA-256", utf8.encode("TERMLINK-E2EE-V1"));
  const shared = new Uint8Array(await crypto.subtle.deriveBits({ name: "X25519", public: peer }, privateKey, 256));
  try {
    return await hkdf(shared, salt, pairInfo);
  } finally {
    shared.fill(0);
  }
}

// Direction 1 is PC to browser, 2 is browser to PC. keyID is the raw realtime wire value.
export async function deriveWorkspaceSessionKey(privateKey, peerPublicBytes, pcDeviceUUID, browserDeviceUUID,
                                                sessionUUID, epoch, direction, keyID) {
  requireDirection(direction);
  requireBytes(keyID, "key ID", 8, 128);
  const sessionInfo = concatBytes(utf8.encode("TERMLINK-SESSION-KEY-V1\0"),
    uuidBytes(sessionUUID), Uint8Array.of(direction), keyID);
  const pairwise = await deriveWorkspacePairwiseKey(privateKey, peerPublicBytes, pcDeviceUUID, browserDeviceUUID, epoch);
  try {
    const salt = await crypto.subtle.digest("SHA-256", utf8.encode("TERMLINK-E2EE-V1"));
    return await hkdf(pairwise, salt, sessionInfo);
  } finally {
    pairwise.fill(0);
  }
}

function appendVarint(bytes, value) {
  while (value >= 128n) {
    bytes.push(Number(value & 127n) | 128);
    value >>= 7n;
  }
  bytes.push(Number(value));
}

// Authenticate the fixed Envelope V1 metadata in field order, with proto3 defaults omitted.
function associatedData({ protocolVersion = 1, type, direction, sessionID, senderID, recipientID,
                          seq, ack, sentAt, keyID }, nonce) {
  if (protocolVersion !== 1) throw new RangeError("Unsupported protocol version");
  if (!Number.isInteger(type) || type < 1 || type > 0x7fffffff) throw new RangeError("Invalid message type");
  requireDirection(direction);
  requireInteger(seq, "sequence", 1n, maxUint64);
  requireInteger(ack, "acknowledgement", 0n, maxUint64);
  requireInteger(sentAt, "timestamp", 1n, maxInt64);
  requireBytes(keyID, "key ID", 8, 128);

  const bytes = [];
  const integer = (field, value) => {
    bytes.push(field << 3);
    appendVarint(bytes, value);
  };
  const blob = (field, value) => {
    bytes.push((field << 3) | 2);
    appendVarint(bytes, BigInt(value.length));
    bytes.push(...value);
  };
  integer(1, 1n);
  integer(2, BigInt(type));
  blob(3, uuidBytes(sessionID));
  blob(4, uuidBytes(senderID));
  integer(5, BigInt(direction));
  integer(6, seq);
  if (ack !== 0n) integer(7, ack);
  integer(8, sentAt);
  blob(9, keyID);
  blob(10, nonce);
  if (recipientID !== undefined && recipientID !== null) blob(12, uuidBytes(recipientID));
  return Uint8Array.from(bytes);
}

// Omitting the nonce uses fresh randomness. A caller supplying one owns its uniqueness under this key.
export function encryptWorkspacePayload(key, envelope, plaintext) {
  requireBytes(key, "session key", 32);
  requireBytes(plaintext, "plaintext", 0, maxCiphertextBytes - tagBytes);
  const suppliedNonce = envelope.nonce;
  if (suppliedNonce !== undefined) requireBytes(suppliedNonce, "nonce", 12);
  const nonce = suppliedNonce === undefined ? crypto.getRandomValues(new Uint8Array(12)) : new Uint8Array(suppliedNonce);
  const ciphertext = chacha20poly1305(key, nonce, associatedData(envelope, nonce)).encrypt(plaintext);
  return { nonce, ciphertext };
}

export function decryptWorkspacePayload(key, envelope) {
  requireBytes(key, "session key", 32);
  const { nonce, ciphertext } = envelope;
  requireBytes(nonce, "nonce", 12);
  requireBytes(ciphertext, "ciphertext", tagBytes, maxCiphertextBytes);
  return chacha20poly1305(key, nonce, associatedData(envelope, nonce)).decrypt(ciphertext);
}
