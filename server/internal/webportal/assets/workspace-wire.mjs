const maxFrameBytes = 1 << 20;
const maxCiphertextBytes = maxFrameBytes - 256;
const maxPlaintextBytes = maxCiphertextBytes - 16;
const maxCatalogSessions = 4096;
const maxAiRequestBytes = 48 * 1024;
const maxAiResponseBytes = 900 * 1024;
const maxCapabilities = 64;
const maxCapabilityBytes = 64;
const invalidCapabilityCharacter = /[^a-zA-Z0-9_.-]/;
const historyChunkBytes = 512 * 1024;
const legacySnapshotMax = 64n << 20n;
const graphicsSnapshotMax = (128n << 20n) + 4096n;
const maxFlowWindowEvents = 4096;
const maxFlowWindowWireBytes = 8n << 20n;
const maxUint32 = 0xffffffffn;
const maxUint64 = (1n << 64n) - 1n;
const maxInt64 = (1n << 63n) - 1n;
const uuidPattern = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const zeroUUID = "00000000-0000-0000-0000-000000000000";
const utf8Encoder = new TextEncoder();
const utf8Decoder = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true });

const messageTypes = new Set([
  1, 2, 10, 11, 12, 13, 20, 21, 22, 23, 30, 31, 32, 40, 41, 42, 50, 51, 52,
  60, 61, 62, 63, 70, 71, 72, 73, 74, 80, 81, 82, 83, 84, 85, 86, 87,
  88, 89, 90, 91, 92, 93, 94,
]);
const recipientRequired = new Set([83, 87, 88, 89, 90, 91, 92, 93]);

function invalid(reason) {
  throw new Error(`Invalid workspace protobuf: ${reason}`);
}

function readFields(bytes, wireTypes, { limit = maxFrameBytes, repeated = 0, repeatedLimit = 0 } = {}) {
  checkBytes(bytes, 1, limit, "frame size");
  const fields = [];
  if (repeated) fields[repeated] = [];
  let offset = 0;

  function varint() {
    let result = 0n;
    for (let shift = 0n; shift <= 63n; shift += 7n) {
      if (offset >= bytes.length) invalid("truncated varint");
      const byte = bytes[offset++];
      if (shift === 63n && byte > 1) invalid("varint overflow");
      if (shift > 0n && byte === 0) invalid("overlong varint");
      result |= BigInt(byte & 0x7f) << shift;
      if (byte < 0x80) return result;
    }
  }

  function tag() {
    const value = varint();
    if (value < 8n || value > maxUint32) invalid("field tag");
    return Number(value);
  }

  function advance(length) {
    if (length > bytes.length - offset) invalid("truncated field");
    offset += length;
  }

  function readLength() {
    const length = varint();
    if (length > BigInt(bytes.length - offset)) invalid("truncated length-delimited field");
    return Number(length);
  }

  function skipUnknown(number, kind, depth = 0) {
    switch (kind) {
      case 0: varint(); return;
      case 1: advance(8); return;
      case 2: advance(readLength()); return;
      case 5: advance(4); return;
      case 3:
        if (depth === 16) invalid("unknown group nesting limit");
        while (offset < bytes.length) {
          const nested = tag();
          if ((nested & 7) === 4) {
            if ((nested >>> 3) !== number) invalid("mismatched end group");
            return;
          }
          skipUnknown(nested >>> 3, nested & 7, depth + 1);
        }
        invalid("unterminated group");
        break;
      default: invalid("unknown wire type");
    }
  }

  while (offset < bytes.length) {
    const fieldTag = tag();
    const number = fieldTag >>> 3;
    const kind = fieldTag & 7;
    const expected = number <= wireTypes.length ? wireTypes[number - 1] : undefined;
    if (expected === undefined) {
      skipUnknown(number, kind);
      continue;
    }
    if (expected !== kind) invalid(`wire type for field ${number}`);
    if (number !== repeated && fields[number] !== undefined) invalid(`duplicate field ${number}`);
    if (kind === 0) {
      fields[number] = varint();
    } else {
      const length = readLength();
      const value = bytes.subarray(offset, offset + length);
      offset += length;
      if (number === repeated) {
        if (fields[number].length === repeatedLimit) invalid(`repeated field ${number} limit`);
        fields[number].push(value);
      } else {
        fields[number] = value;
      }
    }
  }
  return fields;
}

function appendVarint(bytes, value) {
  while (value >= 128n) {
    bytes.push(Number(value & 127n) | 128);
    value >>= 7n;
  }
  bytes.push(Number(value));
}

function writeFields(fields) {
  const chunks = [];
  let length = 0;
  for (const [number, value] of fields) {
    const header = [];
    const binary = typeof value !== "bigint";
    appendVarint(header, BigInt((number << 3) | (binary ? 2 : 0)));
    appendVarint(header, binary ? BigInt(value.length) : value);
    chunks.push(header);
    length += header.length;
    if (binary) {
      chunks.push(value);
      length += value.length;
    }
  }
  if (length > maxFrameBytes) invalid("frame size");
  const bytes = new Uint8Array(length);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.length;
  }
  return bytes;
}

function checkBytes(value, min, max, name) {
  if (!(value instanceof Uint8Array) || value.length < min || value.length > max) invalid(name);
}

function uuidBytes(value, name) {
  if (typeof value !== "string" || value.length !== 36 || !uuidPattern.test(value) || value === zeroUUID) invalid(name);
  return Uint8Array.from(value.replaceAll("-", "").match(/../g), byte => Number.parseInt(byte, 16));
}

function readUUID(bytes, name) {
  checkBytes(bytes, 16, 16, name);
  if (bytes.every(byte => byte === 0)) invalid(name);
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, "0")).join("");
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

function uint32(value = 0n) {
  if (value > maxUint32) invalid("uint32 overflow");
  return Number(value);
}

function bool(value = 0n) {
  if (value > 1n) invalid("invalid boolean");
  return value === 1n;
}

function text(bytes) {
  return bytes === undefined ? "" : utf8Decoder.decode(bytes);
}

function validateEnvelope({ type, direction, seq, ack, sentAt, keyID, nonce, ciphertext }, recipient) {
  if (!messageTypes.has(type)) invalid("message type");
  if (direction !== 1 && direction !== 2) invalid("direction");
  if (typeof seq !== "bigint" || seq < 1n || seq > maxUint64) invalid("sequence");
  if (typeof ack !== "bigint" || ack < 0n || ack > maxUint64) invalid("acknowledgement");
  if (typeof sentAt !== "bigint" || sentAt < 1n || sentAt > maxInt64) invalid("sent timestamp");
  checkBytes(keyID, 8, 128, "key ID size");
  checkBytes(nonce, 12, 12, "nonce size");
  checkBytes(ciphertext, 16, maxCiphertextBytes, "ciphertext size");
  if (recipientRequired.has(type) && recipient === null) invalid("recipient ID required");
}

export function encodeWorkspaceEnvelope(envelope) {
  const { protocolVersion = 1, type, direction, sessionID, senderID, recipientID,
    seq, ack, sentAt, keyID, nonce, ciphertext } = envelope;
  if (protocolVersion !== 1) invalid("protocol version");
  const session = uuidBytes(sessionID, "session ID");
  const sender = uuidBytes(senderID, "sender ID");
  const recipient = recipientID == null ? null : uuidBytes(recipientID, "recipient ID");
  validateEnvelope({ type, direction, seq, ack, sentAt, keyID, nonce, ciphertext }, recipient);
  const fields = [[1, 1n], [2, BigInt(type)], [3, session], [4, sender], [5, BigInt(direction)], [6, seq]];
  if (ack !== 0n) fields.push([7, ack]);
  fields.push([8, sentAt], [9, keyID], [10, nonce], [11, ciphertext]);
  if (recipient !== null) fields.push([12, recipient]);
  return writeFields(fields);
}

export function decodeWorkspaceEnvelope(bytes) {
  const fields = readFields(bytes, [0, 0, 2, 2, 0, 0, 0, 0, 2, 2, 2, 2]);
  if (fields[1] !== 1n) invalid("protocol version");
  const envelope = {
    type: uint32(fields[2]),
    direction: uint32(fields[5]),
    sessionID: readUUID(fields[3], "session ID"),
    senderID: readUUID(fields[4], "sender ID"),
    recipientID: fields[12]?.length ? readUUID(fields[12], "recipient ID") : null,
    seq: fields[6],
    ack: fields[7] ?? 0n,
    sentAt: BigInt.asIntN(64, fields[8] ?? 0n),
    keyID: fields[9],
    nonce: fields[10],
    ciphertext: fields[11],
  };
  validateEnvelope(envelope, envelope.recipientID);
  // Keep the decoded bytes independent of a reused receive buffer.
  envelope.keyID = new Uint8Array(envelope.keyID);
  envelope.nonce = new Uint8Array(envelope.nonce);
  envelope.ciphertext = new Uint8Array(envelope.ciphertext);
  return envelope;
}

export function encodeCatalogRequest(requestID) {
  return writeFields([[1, uuidBytes(requestID, "request ID")]]);
}

export function decodeCatalogResponse(bytes) {
  const fields = readFields(bytes, [2, 2, 0, 2, 2], { limit: maxPlaintextBytes, repeated: 4, repeatedLimit: maxCatalogSessions });
  const requestID = readUUID(fields[1], "request ID");
  const hostInstanceID = fields[2]?.length ? readUUID(fields[2], "host instance ID") : null;
  const observedAt = BigInt.asIntN(64, fields[3] ?? 0n);
  const errorCode = text(fields[5]);
  if (!errorCode && (hostInstanceID === null || observedAt <= 0n)) invalid("catalog observation");
  const ids = new Set();
  const sessions = fields[4].map(bytes => {
    const item = readFields(bytes, [2, 2, 2, 2, 0, 0, 0, 0, 0]);
    const sessionID = readUUID(item[1], "catalog session ID");
    if (ids.has(sessionID)) invalid("duplicate catalog session ID");
    ids.add(sessionID);
    return {
      sessionID,
      shellType: text(item[2]),
      title: text(item[3]),
      lifecycle: text(item[4]),
      columns: uint32(item[5]),
      rows: uint32(item[6]),
      lastOutputSeq: item[7] ?? 0n,
      createdAt: BigInt.asIntN(64, item[8] ?? 0n),
      processAlive: bool(item[9]),
    };
  });
  return { requestID, hostInstanceID, observedAt, sessions, errorCode };
}

export function encodeAiRequest(requestID, json) {
  if (typeof json !== "string" || json.length > maxAiRequestBytes || !json.isWellFormed()) invalid("AI JSON text");
  const bytes = utf8Encoder.encode(json);
  checkBytes(bytes, 1, maxAiRequestBytes, "AI JSON size");
  return writeFields([[1, uuidBytes(requestID, "request ID")], [2, bytes]]);
}

export function decodeAiResponse(bytes) {
  const fields = readFields(bytes, [2, 2], { limit: maxAiResponseBytes });
  return { requestID: readUUID(fields[1], "request ID"), json: text(fields[2]) };
}

export function encodeTerminateRequest(requestID, reasonCode = "USER_REQUESTED") {
  if (reasonCode !== "USER_REQUESTED") invalid("termination reason");
  return writeFields([[1, uuidBytes(requestID, "request ID")], [2, utf8Encoder.encode(reasonCode)]]);
}

export function decodeTerminateResponse(bytes) {
  const fields = readFields(bytes, [2, 0, 2]);
  return { requestID: readUUID(fields[1], "request ID"), accepted: bool(fields[2]), errorCode: text(fields[3]) };
}

function checkUint64(value, name, min = 0n, max = maxUint64) {
  if (typeof value !== "bigint" || value < min || value > max) invalid(name);
}

function boundedText(bytes, max, name, min = 0) {
  if (bytes === undefined && min === 0) return "";
  checkBytes(bytes, min, max, name);
  return text(bytes);
}

function capabilityBytes(capabilities) {
  if (!Array.isArray(capabilities) || capabilities.length > maxCapabilities) invalid("capabilities count");
  return Array.from(capabilities, capability => {
    if (typeof capability !== "string" || !capability.length || capability.length > maxCapabilityBytes ||
        invalidCapabilityCharacter.test(capability)) invalid("capability");
    return utf8Encoder.encode(capability);
  });
}

export function encodeSubscribe({ requestID, resumeFromSeq, subscriberExchangePublicKey, subscriberCapabilities = [] }) {
  checkUint64(resumeFromSeq, "resume sequence");
  checkBytes(subscriberExchangePublicKey, 32, 32, "subscriber exchange public key");
  const fields = [];
  if (resumeFromSeq !== 0n) fields.push([1, resumeFromSeq]);
  fields.push([2, subscriberExchangePublicKey]);
  for (const capability of capabilityBytes(subscriberCapabilities)) fields.push([3, capability]);
  fields.push([4, uuidBytes(requestID, "request ID")]);
  return writeFields(fields);
}

export function decodeTerminalAttachResult(bytes) {
  const fields = readFields(bytes, [2, 2, 2, 2], { limit: 8192, repeated: 4, repeatedLimit: maxCapabilities });
  const requestID = readUUID(fields[1], "request ID");
  const requiredState = boundedText(fields[2], 64, "required terminal state size");
  const errorCode = boundedText(fields[3], 64, "attach error code size");
  if ((!errorCode && !requiredState) || /[^A-Z0-9_]/.test(errorCode)) invalid("attach result");
  const hostCapabilities = fields[4].map(bytes => {
    const capability = boundedText(bytes, maxCapabilityBytes, "host capability size", 1);
    if (invalidCapabilityCharacter.test(capability)) invalid("host capability");
    return capability;
  });
  return { requestID, requiredState, errorCode, hostCapabilities };
}

export function encodeLatestSnapshotRequest({ requestID, subscriberCapabilities = [] }) {
  const fields = [[1, uuidBytes(requestID, "request ID")], [2, 1n]];
  for (const capability of capabilityBytes(subscriberCapabilities)) fields.push([8, capability]);
  return writeFields(fields);
}

export function decodeHostHistoryResponse(bytes) {
  const fields = readFields(bytes, [2, 0, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 2, 0, 2, 0, 0, 0, 2, 2, 2, 2, 2],
    { limit: historyChunkBytes + 4096 });
  const requestID = readUUID(fields[1], "request ID");
  const status = uint32(fields[2]);
  const kind = uint32(fields[3]);
  const errorCode = boundedText(fields[25], 128, "host history error code size");
  if (status < 1 || status > 5) invalid("host history status");
  // Only latest-snapshot responses belong to this request path.
  if (fields.slice(9, 17).some(value => value !== 0n) || fields[26] || fields[27] || fields[28]) {
    invalid("unexpected host history selection metadata");
  }
  const result = {
    requestID, status, kind,
    objectID: fields[4]?.length ? readUUID(fields[4], "history object ID") : null,
    snapshotSeq: fields[5] ?? 0n,
    columns: uint32(fields[6]),
    rows: uint32(fields[7]),
    initialTranscriptBeforeLineID: fields[8] ?? 0n,
    keyID: boundedText(fields[17], 128, "history key ID size"),
    formatName: boundedText(fields[18], 64, "history format name size"),
    formatVersion: uint32(fields[19]),
    objectBytes: fields[21] ?? 0n,
    chunkIndex: uint32(fields[22]),
    chunkCount: uint32(fields[23]),
    errorCode,
  };
  if (status !== 1) {
    if (kind || result.objectID || result.snapshotSeq || result.columns || result.rows ||
        result.initialTranscriptBeforeLineID || result.keyID || result.formatName || result.formatVersion ||
        result.objectBytes || result.chunkIndex || result.chunkCount || fields[20]?.length || fields[24]?.length) {
      invalid("history error carries object metadata");
    }
    return { ...result, objectSha256: new Uint8Array(), objectChunk: new Uint8Array() };
  }
  if (kind !== 1 || !result.objectID || errorCode) invalid("history snapshot result");
  checkUint64(result.snapshotSeq, "history snapshot sequence", 1n, maxInt64);
  checkUint64(result.initialTranscriptBeforeLineID, "history initial transcript line", 1n, maxInt64);
  if (result.columns < 1 || result.columns > 512 || result.rows < 1 || result.rows > 256) invalid("history snapshot dimensions");
  checkBytes(fields[17], 8, 128, "history key ID size");
  checkBytes(fields[20], 32, 32, "history object SHA-256 size");
  let maxObjectBytes;
  if (result.formatName === "TERMLINK_TERMINAL_CORE_SNAPSHOT" && result.formatVersion === 2) {
    maxObjectBytes = legacySnapshotMax;
  } else if (result.formatName === "TERMLINK_TERMINAL_CORE_GRAPHICS_SNAPSHOT" && result.formatVersion === 1) {
    maxObjectBytes = graphicsSnapshotMax;
  } else {
    invalid("history snapshot format");
  }
  checkUint64(result.objectBytes, "history object size", 1n, maxObjectBytes);
  const objectBytes = Number(result.objectBytes);
  const expectedCount = Math.ceil(objectBytes / historyChunkBytes);
  if (result.chunkCount !== expectedCount || result.chunkIndex >= expectedCount) invalid("history chunk range");
  const expectedBytes = Math.min(historyChunkBytes, objectBytes - result.chunkIndex * historyChunkBytes);
  checkBytes(fields[24], expectedBytes, expectedBytes, "history chunk size");
  return { ...result, objectSha256: new Uint8Array(fields[20]), objectChunk: new Uint8Array(fields[24]) };
}

export function encodeHostHistoryChunkAck({ requestID, objectID, chunkIndex }) {
  const maxIndex = Math.ceil(Number(graphicsSnapshotMax) / historyChunkBytes) - 1;
  if (!Number.isInteger(chunkIndex) || chunkIndex < 0 || chunkIndex > maxIndex) invalid("history chunk index");
  const fields = [[1, uuidBytes(requestID, "request ID")], [2, 1n], [3, uuidBytes(objectID, "history object ID")]];
  if (chunkIndex !== 0) fields.push([4, BigInt(chunkIndex)]);
  return writeFields(fields);
}

export function encodeFlowControl({ highestContiguousSeq, maxUnackedEvents, maxUnackedWireBytes,
  paused = false, reasonCode = "", controlEpoch }) {
  checkUint64(highestContiguousSeq, "flow control sequence");
  checkUint64(maxUnackedWireBytes, "flow control wire byte limit", 0n, maxFlowWindowWireBytes);
  checkUint64(controlEpoch, "flow control epoch", 1n);
  if (!Number.isInteger(maxUnackedEvents) || maxUnackedEvents < 0 || maxUnackedEvents > maxFlowWindowEvents) {
    invalid("flow control event limit");
  }
  if (typeof paused !== "boolean") invalid("flow control paused flag");
  if (typeof reasonCode !== "string" || reasonCode.length > 64 || /[^A-Z0-9_]/.test(reasonCode)) invalid("flow control reason code");
  const fields = [];
  if (highestContiguousSeq !== 0n) fields.push([1, highestContiguousSeq]);
  if (maxUnackedEvents !== 0) fields.push([2, BigInt(maxUnackedEvents)]);
  if (maxUnackedWireBytes !== 0n) fields.push([3, maxUnackedWireBytes]);
  if (paused) fields.push([4, 1n]);
  if (reasonCode) fields.push([5, utf8Encoder.encode(reasonCode)]);
  fields.push([6, controlEpoch]);
  return writeFields(fields);
}

export function encodeOutputAck(highestContiguousSeq) {
  checkUint64(highestContiguousSeq, "output acknowledgement sequence");
  return writeFields(highestContiguousSeq === 0n ? [] : [[1, highestContiguousSeq]]);
}

export function decodeOutputChunk(bytes, envelopeSeq) {
  checkUint64(envelopeSeq, "output envelope sequence", 1n);
  const fields = readFields(bytes, [2, 0, 0], { limit: maxPlaintextBytes });
  checkBytes(fields[1], 1, maxPlaintextBytes, "output chunk size");
  const sourceEventSeq = fields[2] || envelopeSeq;
  if (sourceEventSeq !== envelopeSeq) invalid("output source sequence does not match envelope");
  return { output: new Uint8Array(fields[1]), sourceEventSeq, presentationRevision: fields[3] || sourceEventSeq };
}

export function decodeWorkspaceResize(bytes) {
  const fields = readFields(bytes, [0, 0, 0, 0, 2, 0, 2, 0, 0, 0, 0]);
  const columns = uint32(fields[1]);
  const rows = uint32(fields[2]);
  if (columns < 1 || columns > 512 || rows < 1 || rows > 512) invalid("resize dimensions");
  return { columns, rows };
}

export function decodeWorkspacePresentation(bytes) {
  const fields = readFields(bytes, [2], { limit: 8192 });
  checkBytes(fields[1], 1, 4096, "presentation data size");
  return fields[1];
}

export function encodeInputEvent({ inputID, leaseID, leaseVersion, inputSeq, input, observedLocalInputEpoch = 0n }) {
  checkUint64(leaseVersion, "lease version", 1n, maxInt64);
  checkUint64(inputSeq, "input sequence", 1n);
  checkUint64(observedLocalInputEpoch, "observed local input epoch");
  checkBytes(input, 1, 64 * 1024, "input bytes size");
  const fields = [
    [1, uuidBytes(inputID, "input ID")],
    [2, uuidBytes(leaseID, "lease ID")],
    [3, leaseVersion],
    [4, inputSeq],
    [5, input],
  ];
  if (observedLocalInputEpoch !== 0n) fields.push([6, observedLocalInputEpoch]);
  return writeFields(fields);
}

export function decodeInputResult(bytes) {
  const fields = readFields(bytes, [2, 0, 2], { limit: 4096 });
  return {
    inputID: readUUID(fields[1], "input ID"),
    accepted: bool(fields[2]),
    reasonCode: boundedText(fields[3], 128, "input reason code size"),
  };
}

export function encodeResizeRequest({
  columns, rows, cellWidthPx = 0, cellHeightPx = 0, leaseID, leaseVersion, requestID,
  restore = false, observedLocalInputEpoch = 0n, expiresAtMs = BigInt(Date.now() + 10000),
}) {
  if (!Number.isInteger(columns) || columns < 1 || columns > 512) invalid("resize columns");
  if (!Number.isInteger(rows) || rows < 1 || rows > 512) invalid("resize rows");
  if (!Number.isInteger(cellWidthPx) || cellWidthPx < 0 || cellWidthPx > 1024) invalid("cell width");
  if (!Number.isInteger(cellHeightPx) || cellHeightPx < 0 || cellHeightPx > 1024) invalid("cell height");
  checkUint64(leaseVersion, "lease version", 1n, maxInt64);
  if (typeof restore !== "boolean") invalid("resize restore flag");
  checkUint64(observedLocalInputEpoch, "observed local input epoch", 0n, maxUint64);
  checkUint64(expiresAtMs, "resize expiry", 1n, maxInt64);
  const fields = [
    [1, BigInt(columns)],
    [2, BigInt(rows)],
  ];
  if (cellWidthPx) fields.push([3, BigInt(cellWidthPx)]);
  if (cellHeightPx) fields.push([4, BigInt(cellHeightPx)]);
  fields.push([5, uuidBytes(leaseID, "lease ID")], [6, leaseVersion], [7, uuidBytes(requestID, "request ID")]);
  if (restore) fields.push([8, 1n]);
  if (observedLocalInputEpoch !== 0n) fields.push([9, observedLocalInputEpoch]);
  fields.push([10, expiresAtMs]);
  return writeFields(fields);
}

export function decodeLeasePayload(bytes) {
  const fields = readFields(bytes, [2, 0, 0, 2, 0], { limit: 4096 });
  return {
    leaseID: fields[1]?.length ? readUUID(fields[1], "lease ID") : "",
    version: fields[2] ?? 0n,
    expiresAtMs: fields[3] ?? 0n,
    reasonCode: boundedText(fields[4], 128, "lease reason code size"),
    localInputEpoch: fields[5] ?? 0n,
  };
}

export function decodeResizeResponse(bytes) {
  const fields = readFields(bytes, [2, 0, 0, 2], { limit: 4096 });
  return {
    requestID: readUUID(fields[1], "request ID"),
    columns: uint32(fields[2]),
    rows: uint32(fields[3]),
    errorCode: boundedText(fields[4], 128, "resize error code size"),
  };
}

export function encodeCleanupRequest(requestID, sessionIDs) {
  if (!Array.isArray(sessionIDs) || sessionIDs.length < 1 || sessionIDs.length > 64) invalid("cleanup session count");
  const seen = new Set();
  const fields = [[1, uuidBytes(requestID, "request ID")]];
  for (const id of sessionIDs) {
    const raw = uuidBytes(id, "cleanup session ID");
    const norm = id.toLowerCase();
    if (seen.has(norm)) invalid("duplicate cleanup session ID");
    seen.add(norm);
    fields.push([2, raw]);
  }
  return writeFields(fields);
}

export function decodeCleanupResponse(bytes) {
  const fields = readFields(bytes, [2, 2, 2], { limit: 64 * 1024, repeated: 2, repeatedLimit: 64 });
  const requestID = readUUID(fields[1], "request ID");
  const results = fields[2].map((entry) => {
    const item = readFields(entry, [2, 2], { limit: 512 });
    return {
      sessionID: readUUID(item[1], "cleanup result session ID"),
      status: boundedText(item[2], 64, "cleanup result status size", 1),
    };
  });
  return { requestID, results, errorCode: boundedText(fields[3], 128, "cleanup error code size") };
}
