// SPDX-License-Identifier: GPL-3.0-only
import { chacha20poly1305 } from "./workspace-crypto-vendor-noble-ciphers.mjs";

const utf8 = new TextEncoder();
const maxInt64 = (1n << 63n) - 1n;
const mib = 1024 * 1024;
const tagBytes = 16;
const nativeMagic = utf8.encode("TLSNP2S\0");
const nativeHeaderBytes = 104;
const nativeDirectoryEntryBytes = 32;
const plainFormat = "TERMLINK_TERMINAL_CORE_SNAPSHOT";
const graphicsFormat = "TERMLINK_TERMINAL_CORE_GRAPHICS_SNAPSHOT";
const profiles = new Map([
  ["terminal_state_2_21_v2", { formatName: plainFormat, formatVersion: 2, containerVersion: 2,
    keyPrefix: "terminal-core-snapshot-v2", domain: "TERMLINK-TERMINAL-CORE-SNAPSHOT", version: 2,
    maxObject: 64 * mib, maxPlaintext: 64 * mib - 4096, width: 1, graphics: false }],
  ["terminal_state_2_22_v1", { formatName: graphicsFormat, formatVersion: 1, containerVersion: 3,
    keyPrefix: "terminal-core-graphics-snapshot-v1", domain: "TERMLINK-TERMINAL-CORE-GRAPHICS-SNAPSHOT", version: 1,
    maxObject: 128 * mib + 4096, maxPlaintext: 128 * mib, width: 1, graphics: true }],
  ["terminal_state_2_22_v2", { formatName: graphicsFormat, formatVersion: 1, containerVersion: 3,
    keyPrefix: "terminal-core-graphics-snapshot-v2", domain: "TERMLINK-TERMINAL-CORE-GRAPHICS-SNAPSHOT", version: 2,
    maxObject: 128 * mib + 4096, maxPlaintext: 128 * mib, width: 2, graphics: true }],
]);

function requireSnapshot(condition, reason) {
  if (!condition) throw new Error(`Invalid workspace snapshot: ${reason}`);
}

function bytesEqual(left, right) {
  return left instanceof Uint8Array && left.length === right.length && left.every((byte, index) => byte === right[index]);
}

function uuidBytes(value) {
  requireSnapshot(typeof value === "string" && value.length === 36 &&
    /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(value), "UUID");
  const hex = value.replaceAll("-", "");
  const bytes = Uint8Array.from({ length: 16 }, (_, i) => Number.parseInt(hex.slice(2 * i, 2 * i + 2), 16));
  requireSnapshot(bytes.some(byte => byte !== 0), "zero UUID");
  return bytes;
}

function signedRange(value, label, min = 1n) {
  requireSnapshot(typeof value === "bigint" && value >= min && value <= maxInt64, label);
}

// Only this fixed container uses the object-size budget. All fields are singular.
function readContainer(bytes) {
  const wireTypes = [0, 2, 2, 2, 0, 2, 0, 0, 0, 2, 0, 0, 0, 2, 2, 0, 0];
  const fields = [];
  let offset = 0;

  function varint() {
    let value = 0n;
    for (let shift = 0n; shift <= 63n; shift += 7n) {
      requireSnapshot(offset < bytes.length, "truncated protobuf varint");
      const byte = bytes[offset++];
      requireSnapshot(shift !== 63n || byte <= 1, "protobuf varint overflow");
      value |= BigInt(byte & 127) << shift;
      if (byte < 128) {
        requireSnapshot(shift === 0n || byte !== 0, "noncanonical protobuf varint");
        return value;
      }
    }
  }

  while (offset < bytes.length) {
    const tag = varint();
    requireSnapshot(tag >= 8n && tag <= 17n * 8n + 7n, "unknown protobuf field");
    const field = Number(tag) >>> 3;
    const wireType = Number(tag) & 7;
    requireSnapshot(wireTypes[field - 1] === wireType, `wire type for field ${field}`);
    requireSnapshot(fields[field] === undefined, `duplicate field ${field}`);
    const value = varint();
    if (wireType === 0) {
      fields[field] = value;
    } else {
      requireSnapshot(value <= BigInt(bytes.length - offset), "truncated protobuf field");
      const end = offset + Number(value);
      fields[field] = bytes.subarray(offset, end);
      offset = end;
    }
  }
  return fields;
}

// Native snapshot HKDF info and AAD use fixed-width big-endian values and BE16-prefixed strings.
function be(value, width) {
  const bytes = new Uint8Array(width);
  const view = new DataView(bytes.buffer);
  if (width === 2) view.setUint16(0, Number(value));
  else if (width === 4) view.setUint32(0, Number(value));
  else view.setBigUint64(0, value);
  return bytes;
}

function concatBytes(...parts) {
  const result = new Uint8Array(parts.reduce((length, part) => length + part.length, 0));
  let offset = 0;
  for (const part of parts) {
    result.set(part, offset);
    offset += part.length;
  }
  return result;
}

function prefixed(bytes) {
  return concatBytes(be(bytes.length, 2), bytes);
}

// `expected` comes from the accepted attachment and authenticated history metadata. Object SHA-256
// identifies the complete sealed protobuf object. The caller owns the returned checkpoint bytes.
export async function openWorkspaceSnapshot(pairwiseKey, sealedObject, {
  stateContract, sessionID, pcDeviceID, recipientDeviceID, keyEpoch, keyID, snapshotSequence,
  columns, rows, objectBytes, objectSHA256,
}) {
  const profile = profiles.get(stateContract);
  requireSnapshot(profile, "unsupported state contract");
  requireSnapshot(pairwiseKey instanceof Uint8Array && pairwiseKey.length === 32, "pairwise key");
  requireSnapshot(sealedObject instanceof Uint8Array && sealedObject.length > 0 &&
    sealedObject.length <= profile.maxObject && sealedObject.length === objectBytes, "sealed object size");
  requireSnapshot(objectSHA256 instanceof Uint8Array && objectSHA256.length === 32, "object SHA-256 size");
  signedRange(keyEpoch, "key epoch");
  signedRange(snapshotSequence, "snapshot sequence");
  requireSnapshot(Number.isInteger(columns) && columns >= 1 && columns <= 512 &&
    Number.isInteger(rows) && rows >= 1 && rows <= 256, "dimensions");
  const session = uuidBytes(sessionID);
  const pc = uuidBytes(pcDeviceID);
  const recipient = uuidBytes(recipientDeviceID);
  requireSnapshot(!bytesEqual(pc, recipient), "PC and recipient must differ");
  const canonicalKeyID = `${profile.keyPrefix}:${recipientDeviceID.toLowerCase().replaceAll("-", "")}:${keyEpoch.toString().padStart(8, "0")}`;
  requireSnapshot(keyID === canonicalKeyID, "key ID does not match recipient, epoch and profile");

  // Hash, parse and authenticate the same owned bytes across asynchronous Web Crypto calls.
  const sealed = new Uint8Array(sealedObject);
  const expectedDigest = new Uint8Array(objectSHA256);
  const hkdf = await crypto.subtle.importKey("raw", pairwiseKey, "HKDF", false, ["deriveBits"]);
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", sealed));
  requireSnapshot(bytesEqual(digest, expectedDigest), "object SHA-256 mismatch");

  const [ , containerVersion, wireSession, wirePC, wireRecipient, wireEpoch, wireKeyID,
    sequence, wireColumns, wireRows, wireFormat, formatVersion, compression, plaintextBytes,
    nonce, ciphertext, initialTranscriptBeforeLineID, observedLocalInputEpoch = 0n ] = readContainer(sealed);
  const format = utf8.encode(profile.formatName);
  const keyIDBytes = utf8.encode(keyID);
  requireSnapshot(containerVersion === BigInt(profile.containerVersion) && formatVersion === BigInt(profile.formatVersion) &&
    bytesEqual(wireFormat, format), "container format or version mismatch");
  requireSnapshot(bytesEqual(wireSession, session) && bytesEqual(wirePC, pc) && bytesEqual(wireRecipient, recipient) &&
    wireEpoch === keyEpoch && bytesEqual(wireKeyID, keyIDBytes) && sequence === snapshotSequence &&
    wireColumns === BigInt(columns) && wireRows === BigInt(rows), "object metadata mismatch");
  requireSnapshot(compression === 1n, "unsupported compression");
  signedRange(initialTranscriptBeforeLineID, "initial transcript line ID");
  signedRange(observedLocalInputEpoch, "observed local input epoch", 0n);
  requireSnapshot(typeof plaintextBytes === "bigint" && plaintextBytes > 0n &&
    plaintextBytes <= BigInt(profile.maxPlaintext) && ciphertext?.length === Number(plaintextBytes) + tagBytes &&
    nonce?.length === 12, "encrypted payload size or nonce");

  const encodedKeyID = prefixed(keyIDBytes);
  const info = concatBytes(utf8.encode(`${profile.domain}-KEY-V${profile.version}\0`), recipient,
    be(keyEpoch, 8), encodedKeyID);
  const aad = concatBytes(utf8.encode(`${profile.domain}-OBJECT-V${profile.version}\0`), be(containerVersion, 4),
    session, pc, recipient, be(keyEpoch, 8), encodedKeyID, be(sequence, 8), be(wireColumns, 4), be(wireRows, 4),
    prefixed(format), be(formatVersion, 4), be(compression, 4), be(plaintextBytes, 8),
    be(initialTranscriptBeforeLineID, 8), be(observedLocalInputEpoch, 8), nonce,
    profile.graphics && profile.width === 2 ? prefixed(utf8.encode(stateContract)) : new Uint8Array());
  const key = new Uint8Array(await crypto.subtle.deriveBits({ name: "HKDF", hash: "SHA-256", salt: session, info }, hkdf, 256));
  let checkpoint;
  try {
    checkpoint = chacha20poly1305(key, nonce, aad).decrypt(ciphertext);
    // The published Graphics V1 crypto vector is opaque. Only the native import path admits checkpoints.
    if (profile.graphics && (profile.width === 2 || bytesEqual(checkpoint.subarray(0, 8), nativeMagic))) {
      requireSnapshot(checkpoint.length >= 52 && new DataView(checkpoint.buffer, checkpoint.byteOffset, checkpoint.byteLength)
        .getUint32(48, true) === profile.width, "graphics width profile mismatch");
    }
    return { checkpoint, initialTranscriptBeforeLineID, observedLocalInputEpoch, snapshotSequence, columns, rows,
      graphics: profile.graphics, stateContract, formatName: profile.formatName, formatVersion: profile.formatVersion,
      containerVersion: profile.containerVersion };
  } catch (error) {
    checkpoint?.fill(0);
    throw error;
  } finally {
    key.fill(0);
  }
}

// Bind the renderer's geometry and next source sequence before it replaces the old handle.
// Rust owns CRC32C, directory validation and the full native decoder.
export async function restoreWorkspaceSnapshot(renderer, pairwiseKey, sealedObject, expected) {
  const { checkpoint, ...metadata } = await openWorkspaceSnapshot(pairwiseKey, sealedObject, expected);
  try {
    const { graphics, stateContract, columns, rows, snapshotSequence } = metadata;
    const view = new DataView(checkpoint.buffer, checkpoint.byteOffset, checkpoint.byteLength);
    requireSnapshot(checkpoint.length >= nativeHeaderBytes + nativeDirectoryEntryBytes &&
      bytesEqual(checkpoint.subarray(0, 8), nativeMagic) && view.getUint16(8, true) === 2 &&
      view.getUint16(14, true) === nativeHeaderBytes && view.getUint16(16, true) === nativeDirectoryEntryBytes &&
      view.getBigUint64(32, true) === BigInt(nativeHeaderBytes), "native checkpoint header");
    const minor = view.getUint16(10, true);
    requireSnapshot((graphics ? minor === 22 : minor <= 21) &&
      view.getUint32(48, true) === profiles.get(stateContract).width &&
      (view.getBigUint64(64, true) & 0x10_0000n) === 0n, "native width or output profile mismatch");

    const coreOffset = view.getBigUint64(nativeHeaderBytes + 8, true);
    const coreLength = view.getBigUint64(nativeHeaderBytes + 16, true);
    requireSnapshot(view.getUint32(nativeHeaderBytes, true) === 1 &&
      coreOffset >= BigInt(nativeHeaderBytes + nativeDirectoryEntryBytes) && coreLength >= 16n &&
      coreOffset + coreLength <= BigInt(checkpoint.length), "native core state bounds");
    const start = Number(coreOffset);
    requireSnapshot(view.getUint32(start, true) === columns && view.getUint32(start + 4, true) === rows &&
      view.getBigUint64(start + 8, true) === snapshotSequence + 1n, "native checkpoint dimensions or sequence mismatch");
    renderer.importSnapshot(checkpoint, graphics);
    return metadata;
  } finally {
    checkpoint.fill(0);
  }
}
