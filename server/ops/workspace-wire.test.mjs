import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import {
  decodeAiResponse,
  decodeCatalogResponse,
  decodeCleanupResponse,
  decodeHostHistoryResponse,
  decodeInputResult,
  decodeLeasePayload,
  decodeOutputChunk,
  decodeResizeResponse,
  decodeTerminalAttachResult,
  decodeTerminateResponse,
  decodeWorkspaceEnvelope,
  encodeAiRequest,
  encodeCatalogRequest,
  encodeCleanupRequest,
  encodeFlowControl,
  encodeHostHistoryChunkAck,
  encodeInputEvent,
  encodeLatestSnapshotRequest,
  encodeOutputAck,
  encodeResizeRequest,
  encodeSubscribe,
  encodeTerminateRequest,
  encodeWorkspaceEnvelope,
} from "../internal/webportal/assets/workspace-wire.mjs";

const hex = value => Buffer.from(value, "hex");
const utf8 = value => new TextEncoder().encode(value);
const join = (...parts) => Buffer.concat(parts);
const requestID = "01234567-89ab-cdef-1032-547698badcfe";
const hostInstanceID = "01020304-0506-0708-1112-131415161718";
const zeroUUID = "00000000-0000-0000-0000-000000000000";
const frameLimit = 1 << 20;
const maxUint64 = 18446744073709551615n;

// Fixtures produced by protoc 31.1 --encode=termlink.realtime.v1.<Message> using termlink_realtime.proto.
const catalogEnvelope = hex(
  "080110581a100123456789abcdef1032547698badcfe2210102132435465768798a9bacbdcedfe0f280230ffffffffffffffffff0140ffffffffffffffff7f" +
  "4a0e65706f63682d3030303030303037520c6162636465666768696a6b6c5a106162636465666768696a6b6c6d6e6f70621000112233445566778899aabbccddeeff",
);
const catalogRequest = hex("0a100123456789abcdef1032547698badcfe");
const catalogHeader = join(catalogRequest, hex("12100102030405060708111213141516171818fba0f1c2b134"));
const catalogEntry = hex("22440a10111013121514171619181b1a1d1c1f1e12037a73681a0be7bb88e7abaf20f09f98ba220752554e4e494e4728840130283881808080808080104080a0f1c2b1344801");
const catalogResponse = join(catalogHeader, catalogEntry, hex("22380a10212023222524272629282b2a2d2c2f2e12047077736822064558495445442850301838ffffffffffffffffff01408380808080808010"));
const aiRequest = join(catalogRequest, hex("12227b22616374696f6e223a226c697374222c227175657279223a22e7bb88e7abaf227d"));
const aiResponse = join(catalogRequest, hex("12167b226f6b223a747275652c226974656d73223a5b5d7d"));
const terminateRequest = join(catalogRequest, hex("120e555345525f524551554553544544"));
const terminateResponse = join(catalogRequest, hex("1001"));

const catalogRoute = {
  type: 88,
  direction: 2,
  sessionID: requestID,
  senderID: "10213243-5465-7687-98a9-bacbdcedfe0f",
  recipientID: "00112233-4455-6677-8899-aabbccddeeff",
  seq: maxUint64,
  ack: 0n,
  sentAt: 9223372036854775807n,
  keyID: utf8("epoch-00000007"),
  nonce: utf8("abcdefghijkl"),
  ciphertext: utf8("abcdefghijklmnop"),
};

function lengthField(tag, body) {
  let length = body.length;
  const size = [];
  while (length >= 128) {
    size.push((length & 127) | 128);
    length >>>= 7;
  }
  return join(tag, Uint8Array.from([...size, length]), body);
}

function assertBytes(actual, expected) {
  assert.ok(actual instanceof Uint8Array);
  assert.equal(Buffer.from(actual).toString("hex"), expected.toString("hex"));
}

test("reads and emits the protoc catalog Envelope, preserving unsigned and signed 64-bit limits", () => {
  assert.deepEqual(decodeWorkspaceEnvelope(catalogEnvelope), catalogRoute);
  assertBytes(encodeWorkspaceEnvelope({ ...catalogRoute, sessionID: requestID.toUpperCase() }), catalogEnvelope);
  const ackRoute = { ...catalogRoute, type: 21, ack: maxUint64 };
  assert.deepEqual(decodeWorkspaceEnvelope(encodeWorkspaceEnvelope(ackRoute)), ackRoute);
  for (const type of [83, 87, 89, 90, 91, 92, 93]) {
    const route = { ...catalogRoute, type };
    assert.deepEqual(decodeWorkspaceEnvelope(encodeWorkspaceEnvelope(route)), route);
  }
});

test("emits the Go realtimewire stable Envelope fixture", () => {
  // TestEnvelopeRoundTripAndStableVector in server/internal/realtimewire/envelope_test.go.
  const expected = hex(
    "080110141a10111111111111111111111111111111112210222222222222222222222222222222222801302a380740fba0f1c2b134" +
    "4a0865706f63682d3031520c3333333333333333333333335a204444444444444444444444444444444444444444444444444444444444444444",
  );
  const envelope = {
    type: 20, direction: 1, seq: 42n, ack: 7n, sentAt: 1800000000123n,
    sessionID: "11111111-1111-1111-1111-111111111111", senderID: "22222222-2222-2222-2222-222222222222", recipientID: null,
    keyID: utf8("epoch-01"), nonce: new Uint8Array(12).fill(0x33), ciphertext: new Uint8Array(32).fill(0x44),
  };
  assertBytes(encodeWorkspaceEnvelope(envelope), expected);
  assert.deepEqual(decodeWorkspaceEnvelope(expected), envelope);
});

test("round-trips the repo's legacy E2EE Envelope vector without a recipient", () => {
  const vector = JSON.parse(readFileSync(new URL("../../protocol/test-vectors/e2ee-session-v1.json", import.meta.url), "utf8"));
  const frame = join(hex(vector.associated_data), lengthField(hex("5a"), hex(vector.ciphertext)));
  const envelope = decodeWorkspaceEnvelope(frame);
  assert.deepEqual(envelope, {
    type: 20,
    direction: vector.direction,
    sessionID: vector.session_id,
    senderID: vector.pc_device_id,
    recipientID: null,
    seq: BigInt(vector.sequence),
    ack: 7n,
    sentAt: 1800000000123n,
    keyID: utf8(vector.key_id_utf8),
    nonce: new Uint8Array(hex(vector.nonce)),
    ciphertext: new Uint8Array(hex(vector.ciphertext)),
  });
  assertBytes(encodeWorkspaceEnvelope(envelope), frame);
  assert.deepEqual(decodeWorkspaceEnvelope(join(frame, hex("6200"))), envelope);
});

test("allows reordered fields, skips unknown protobuf fields, and copies received envelope bytes", () => {
  const unknown = hex("78097900010203040506077a0201027bf001017c7d01020304");
  const frame = join(unknown, catalogEnvelope.subarray(2), catalogEnvelope.subarray(0, 2));
  const envelope = decodeWorkspaceEnvelope(frame);
  frame.fill(0);
  assert.deepEqual(envelope, catalogRoute);
});

test("matches the frame and ciphertext bounds from Go", () => {
  const maxCiphertextBytes = frameLimit - 256;
  const route = { ...catalogRoute, ciphertext: new Uint8Array(maxCiphertextBytes), keyID: new Uint8Array(128) };
  const encoded = encodeWorkspaceEnvelope(route);
  assert.deepEqual(decodeWorkspaceEnvelope(encoded), route);
  const exactlyFull = join(catalogEnvelope, lengthField(hex("fa01"), new Uint8Array(frameLimit - catalogEnvelope.length - 5)));
  assert.equal(exactlyFull.length, frameLimit);
  assert.deepEqual(decodeWorkspaceEnvelope(exactlyFull), catalogRoute);
  assert.throws(() => decodeWorkspaceEnvelope(join(exactlyFull, hex("00"))), /frame size/);
  assert.throws(() => encodeWorkspaceEnvelope({ ...route, ciphertext: new Uint8Array(maxCiphertextBytes + 1) }), /ciphertext size/);
  const ciphertextAt = catalogEnvelope.indexOf(hex("5a10"));
  const oversized = join(catalogEnvelope.subarray(0, ciphertextAt), lengthField(hex("5a"), new Uint8Array(maxCiphertextBytes + 1)), catalogEnvelope.subarray(ciphertextAt + 18));
  assert.throws(() => decodeWorkspaceEnvelope(oversized), /ciphertext size/);
});

test("rejects invalid outbound Envelope route types, sizes, zero IDs, and out-of-range integers", () => {
  const invalid = [
    { protocolVersion: 2 }, { type: 0 }, { type: 95 }, { type: "88" }, { direction: 0 }, { direction: 3 },
    { sessionID: zeroUUID }, { sessionID: requestID + "\n" }, { senderID: zeroUUID }, { recipientID: zeroUUID },
    { recipientID: null }, { recipientID: "" }, { seq: 42 }, { seq: 0n }, { seq: maxUint64 + 1n },
    { ack: -1n }, { ack: maxUint64 + 1n }, { sentAt: 0n }, { sentAt: 1n << 63n },
    { keyID: new Uint8Array(7) }, { keyID: new Uint8Array(129) }, { nonce: new Uint8Array(11) },
    { ciphertext: new Uint8Array(15) }, { ciphertext: new ArrayBuffer(16) },
  ];
  for (const patch of invalid) {
    assert.throws(() => encodeWorkspaceEnvelope({ ...catalogRoute, ...patch }), /Invalid workspace protobuf/, Object.keys(patch)[0]);
  }
});

test("rejects malformed inbound Envelope tags, lengths and critical fields", () => {
  const malformedSuffixes = [
    "0801", "1001", "1a00", "2200", "2801", "3001", "38003800", "4001", "4a00", "5200", "5a00", "6200",
    "00", "06", "7e", "7c", "7b84", "7b8401", "7b".repeat(17), "7901", "7a05ff", "7a80",
    "7a80808080808080808002", "7880808080808080808002", "888080801000", "80",
  ];
  for (const suffix of malformedSuffixes) {
    assert.throws(() => decodeWorkspaceEnvelope(join(catalogEnvelope, hex(suffix))), /Invalid workspace protobuf/, suffix);
  }
  for (const version of ["0800", "0802", "088180808010", "0a0101", ""]) {
    assert.throws(() => decodeWorkspaceEnvelope(join(hex(version), catalogEnvelope.subarray(2))), /Invalid workspace protobuf/, version);
  }
  for (const type of ["1000", "105f", "10d880808010", "120158"]) {
    assert.throws(() => decodeWorkspaceEnvelope(join(catalogEnvelope.subarray(0, 2), hex(type), catalogEnvelope.subarray(4))), /Invalid workspace protobuf/, type);
  }
  const useZeroRecipient = join(catalogEnvelope.subarray(0, -16), new Uint8Array(16));
  assert.throws(() => decodeWorkspaceEnvelope(useZeroRecipient), /recipient ID/);
  assert.throws(() => decodeWorkspaceEnvelope(catalogEnvelope.subarray(0, -18)), /recipient ID required/);
  assert.throws(() => decodeWorkspaceEnvelope(new Uint8Array()), /frame size/);
  assert.throws(() => decodeWorkspaceEnvelope(new ArrayBuffer(1)), /frame size/);
});

test("matches the protoc catalog request and decodes a multi-session catalog with exact scalars", () => {
  assertBytes(encodeCatalogRequest(requestID), catalogRequest);
  assert.throws(() => encodeCatalogRequest(zeroUUID), /request ID/);
  assert.deepEqual(decodeCatalogResponse(catalogResponse), {
    requestID, hostInstanceID, observedAt: 1800000000123n, errorCode: "",
    sessions: [
      { sessionID: "11101312-1514-1716-1918-1b1a1d1c1f1e", shellType: "zsh", title: "终端 😺", lifecycle: "RUNNING",
        columns: 132, rows: 40, lastOutputSeq: 9007199254740993n, createdAt: 1800000000000n, processAlive: true },
      { sessionID: "21202322-2524-2726-2928-2b2a2d2c2f2e", shellType: "pwsh", title: "", lifecycle: "EXITED",
        columns: 80, rows: 24, lastOutputSeq: maxUint64, createdAt: 9007199254740995n, processAlive: false },
    ],
  });
  assert.deepEqual(decodeCatalogResponse(catalogHeader).sessions, []);
  const error = join(catalogRequest, hex("2a10484f53545f554e415641494c41424c45"));
  assert.deepEqual(decodeCatalogResponse(error), { requestID, hostInstanceID: null, observedAt: 0n, sessions: [], errorCode: "HOST_UNAVAILABLE" });
});

test("rejects ambiguous catalog responses, malformed scalar values, and non-UTF-8 text", () => {
  for (const bytes of [
    catalogRequest, catalogHeader.subarray(18), join(catalogHeader, catalogRequest), join(catalogHeader, hex("1200")),
    join(catalogHeader.subarray(0, -7), hex("18ffffffffffffffffff01")), join(catalogHeader, hex("1800")),
    join(catalogResponse, catalogEntry), join(catalogHeader, hex("2001")), join(catalogHeader, hex("2a01ff")),
    join(catalogHeader, hex("22120a1000000000000000000000000000000000")),
    join(catalogHeader, lengthField(hex("22"), join(catalogRequest, hex("288080808010")))),
    join(catalogHeader, lengthField(hex("22"), join(catalogRequest, hex("4802")))),
    join(catalogHeader, lengthField(hex("22"), join(catalogRequest, hex("1a01ff")))),
    join(catalogHeader, lengthField(hex("22"), join(catalogRequest, hex("1a001a00")))),
    join(catalogHeader, lengthField(hex("22"), join(catalogRequest, hex("3a00")))),
  ]) {
    assert.throws(() => decodeCatalogResponse(bytes));
  }
  const entries = Array.from({ length: 4097 }, (_, i) => {
    const entry = hex("22120a1000000000000000000000000000000000");
    entry.writeUInt32BE(i + 1, 16);
    return entry;
  });
  assert.equal(decodeCatalogResponse(join(catalogHeader, ...entries.slice(0, 4096))).sessions.length, 4096);
  assert.throws(() => decodeCatalogResponse(join(catalogHeader, ...entries)), /repeated field 4 limit/);
  assert.throws(() => decodeCatalogResponse(new Uint8Array(frameLimit - 271)), /frame size/);
});

test("matches AI protoc payloads and enforces native request and response byte budgets", () => {
  assertBytes(encodeAiRequest(requestID, '{"action":"list","query":"终端"}'), aiRequest);
  assert.deepEqual(decodeAiResponse(aiResponse), { requestID, json: '{"ok":true,"items":[]}' });
  assert.throws(() => encodeAiRequest(requestID, { action: "list" }), /AI JSON text/);
  assert.throws(() => encodeAiRequest(requestID, "\ud800"), /AI JSON text/);
  assert.doesNotThrow(() => encodeAiRequest(requestID, '"' + "a".repeat(48 * 1024 - 2) + '"'));
  assert.throws(() => encodeAiRequest(requestID, '"' + "终".repeat(16 * 1024) + '"'), /AI JSON size/);
  const maxResponse = join(catalogRequest, lengthField(hex("12"), new Uint8Array(900 * 1024 - 22).fill(32)));
  assert.equal(maxResponse.length, 900 * 1024);
  assert.equal(decodeAiResponse(maxResponse).json.length, 900 * 1024 - 22);
  assert.throws(() => decodeAiResponse(join(maxResponse, hex("00"))), /frame size/);
  assert.throws(() => decodeAiResponse(join(aiResponse, hex("1200"))), /duplicate field 2/);
  assert.throws(() => decodeAiResponse(join(catalogRequest, hex("1000"))), /wire type for field 2/);
  assert.throws(() => decodeAiResponse(join(catalogRequest, hex("1202c080"))), TypeError);
});

test("matches termination protoc payloads including omitted false and rejects ambiguous results", () => {
  assertBytes(encodeTerminateRequest(requestID), terminateRequest);
  assertBytes(encodeTerminateRequest(requestID, "USER_REQUESTED"), terminateRequest);
  assert.throws(() => encodeTerminateRequest(requestID, "AUTOMATIC"), /termination reason/);
  assert.throws(() => encodeTerminateRequest(zeroUUID), /request ID/);
  assert.deepEqual(decodeTerminateResponse(terminateResponse), { requestID, accepted: true, errorCode: "" });
  assert.deepEqual(decodeTerminateResponse(join(catalogRequest, hex("1a124d414e4147455f4e4f545f4752414e544544"))),
    { requestID, accepted: false, errorCode: "MANAGE_NOT_GRANTED" });
  assert.throws(() => decodeTerminateResponse(hex("1001")), /request ID/);
  assert.throws(() => decodeTerminateResponse(join(terminateResponse, hex("1000"))), /duplicate field 2/);
  assert.throws(() => decodeTerminateResponse(join(catalogRequest, hex("1002"))), /invalid boolean/);
  assert.throws(() => decodeTerminateResponse(join(catalogRequest, hex("120101"))), /wire type for field 2/);
});

const terminalCapabilities = ["terminal_state_2_21_v2", "host_history_v1"];
const terminalSequence = 9007199254740993n;
const snapshotChunkBytes = 512 * 1024;
const exchangeKey = Uint8Array.from({ length: 32 }, (_, i) => i + 1);
const subscribe = {
  requestID, resumeFromSeq: terminalSequence,
  subscriberExchangePublicKey: exchangeKey, subscriberCapabilities: terminalCapabilities,
};

// Generated with protoc from the terminal payload messages in termlink_realtime.proto.
const subscribeFixture = join(
  hex("08818080808080801012200102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20"),
  hex("1a167465726d696e616c5f73746174655f325f32315f76321a0f686f73745f686973746f72795f763122100123456789abcdef1032547698badcfe"),
);
const attachFixture = join(catalogRequest, hex("12167465726d696e616c5f73746174655f325f32315f7632220f686f73745f686973746f72795f763122127465726d696e616c5f6174746163685f7631"));
const snapshotHeaderFixture = join(catalogRequest,
  hex("1001180122100102030405060708111213141516171828818080808080801030840138284083808080808080108a010d736e617073686f742d74657374"));
const snapshotLegacyFormatFixture = hex("92011f5445524d4c494e4b5f5445524d494e414c5f434f52455f534e415053484f54980102");
const snapshotHashFixture = hex("a201200102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20");
const snapshotMetadataFixture = join(snapshotHeaderFixture, snapshotLegacyFormatFixture, snapshotHashFixture);
const snapshotChunkFixture = join(snapshotMetadataFixture, hex("a801848020b00101b80102c2010461626364"));
const snapshotErrorFixture = join(catalogRequest, hex("1002ca0112534e415053484f545f4e4f545f5245414459"));

// A small independent builder for adversarial numeric-field variations of the protoc snapshot.
function wireUint(tag, value) {
  const encoded = [];
  while (value >= 128n) {
    encoded.push(Number(value & 127n) | 128);
    value >>= 7n;
  }
  return join(hex(tag), Uint8Array.from([...encoded, Number(value)]));
}

function historyChunk(objectBytes, chunkIndex, chunkCount, chunk, metadata = snapshotMetadataFixture) {
  return join(metadata, wireUint("a801", objectBytes), wireUint("b001", BigInt(chunkIndex)),
    wireUint("b801", BigInt(chunkCount)), lengthField(hex("c201"), chunk));
}

test("Subscribe and TerminalAttachResult match protoc, with zero resume and correlated rejection support", () => {
  assertBytes(encodeSubscribe(subscribe), subscribeFixture);
  assertBytes(encodeSubscribe({ ...subscribe, resumeFromSeq: 0n }), subscribeFixture.subarray(9));
  assert.deepEqual(decodeTerminalAttachResult(attachFixture), {
    requestID, requiredState: "terminal_state_2_21_v2", errorCode: "", hostCapabilities: ["host_history_v1", "terminal_attach_v1"],
  });
  const rejected = join(catalogRequest, hex("1a1153455353494f4e5f4e4f545f464f554e44"));
  assert.deepEqual(decodeTerminalAttachResult(rejected), {
    requestID, requiredState: "", errorCode: "SESSION_NOT_FOUND", hostCapabilities: [],
  });
});

test("Subscribe and attachment enforce UUID, key, capabilities, UTF-8, and wire field bounds", () => {
  for (const patch of [
    { requestID: zeroUUID }, { resumeFromSeq: 0 }, { resumeFromSeq: -1n }, { resumeFromSeq: maxUint64 + 1n },
    { subscriberExchangePublicKey: new Uint8Array(31) }, { subscriberExchangePublicKey: new Uint8Array(33) },
    { subscriberExchangePublicKey: Array(32).fill(1) }, { subscriberCapabilities: ["host_history_v1\n"] },
    { subscriberCapabilities: ["é"] }, { subscriberCapabilities: [""] }, { subscriberCapabilities: Array(1) },
    { subscriberCapabilities: ["x".repeat(65)] }, { subscriberCapabilities: Array(65).fill("host_history_v1") },
  ]) assert.throws(() => encodeSubscribe({ ...subscribe, ...patch }), /Invalid workspace protobuf/);

  for (const malformed of [
    catalogRequest, attachFixture.subarray(18), join(attachFixture, catalogRequest),
    join(attachFixture, hex("1200")), join(attachFixture, hex("1801")), join(attachFixture, hex("2001")),
    join(attachFixture, hex("2200")), join(attachFixture, hex("2201ff")), join(attachFixture, hex("1a0161")),
    join(attachFixture, lengthField(hex("22"), utf8("a".repeat(65)))),
    join(catalogRequest, lengthField(hex("12"), utf8("a".repeat(65)))),
  ]) assert.throws(() => decodeTerminalAttachResult(malformed));

  const caps = Buffer.from(Array.from({ length: 64 }, () => [0x22, 1, 0x61]).flat());
  const withCaps = join(attachFixture.subarray(0, 42), caps);
  assert.equal(decodeTerminalAttachResult(withCaps).hostCapabilities.length, 64);
  assert.throws(() => decodeTerminalAttachResult(join(withCaps, hex("220161"))), /repeated field 4 limit/);
});

test("encodes latest-snapshot request and the per-chunk receipt ACK as distinct protoc payloads", () => {
  const request = join(catalogRequest, hex("100142167465726d696e616c5f73746174655f325f32315f7632420f686f73745f686973746f72795f7631"));
  assertBytes(encodeLatestSnapshotRequest({ requestID, subscriberCapabilities: terminalCapabilities }), request);
  assertBytes(encodeLatestSnapshotRequest({ requestID }), join(catalogRequest, hex("1001")));
  assert.throws(() => encodeLatestSnapshotRequest({ requestID, subscriberCapabilities: ["x".repeat(65)] }), /capability/);
  const ack = join(catalogRequest, hex("10011a10010203040506070811121314151617182001"));
  const receipt = { requestID, objectID: hostInstanceID, chunkIndex: 1 };
  assertBytes(encodeHostHistoryChunkAck(receipt), ack);
  assertBytes(encodeHostHistoryChunkAck({ ...receipt, chunkIndex: 0 }), ack.subarray(0, -2));
  assertBytes(encodeHostHistoryChunkAck({ ...receipt, chunkIndex: 256 }), join(ack.subarray(0, -2), hex("208002")));
  for (const chunkIndex of [-1, 1.5, 257, 0n]) {
    assert.throws(() => encodeHostHistoryChunkAck({ ...receipt, chunkIndex }), /chunk index/);
  }
  assert.throws(() => encodeHostHistoryChunkAck({ ...receipt, objectID: zeroUUID }), /object ID/);
});

test("decodes the protoc latest snapshot chunk and empty error response without losing metadata or retaining input views", () => {
  const received = new Uint8Array(snapshotChunkFixture);
  const snapshot = decodeHostHistoryResponse(received);
  received.fill(0);
  assert.deepEqual(snapshot, {
    requestID, status: 1, kind: 1, objectID: hostInstanceID, snapshotSeq: terminalSequence, columns: 132, rows: 40,
    initialTranscriptBeforeLineID: 9007199254740995n, keyID: "snapshot-test",
    formatName: "TERMLINK_TERMINAL_CORE_SNAPSHOT", formatVersion: 2, objectSha256: exchangeKey,
    objectBytes: 524292n, chunkIndex: 1, chunkCount: 2, objectChunk: utf8("abcd"), errorCode: "",
  });
  assert.deepEqual(decodeHostHistoryResponse(snapshotErrorFixture), {
    requestID, status: 2, kind: 0, objectID: null, snapshotSeq: 0n, columns: 0, rows: 0,
    initialTranscriptBeforeLineID: 0n, keyID: "", formatName: "", formatVersion: 0, objectSha256: new Uint8Array(),
    objectBytes: 0n, chunkIndex: 0, chunkCount: 0, objectChunk: new Uint8Array(), errorCode: "SNAPSHOT_NOT_READY",
  });
  for (const status of [3, 4, 5]) {
    assert.equal(decodeHostHistoryResponse(join(catalogRequest, wireUint("10", BigInt(status)))).status, status);
  }
});

test("validates first, final, legacy limit, and Graphics limit chunks without allocating the complete object", () => {
  const full = Buffer.alloc(snapshotChunkBytes, 0x37);
  const first = decodeHostHistoryResponse(historyChunk(524292n, 0, 2, full));
  assertBytes(first.objectChunk, full);
  assert.equal(decodeHostHistoryResponse(historyChunk(1n, 0, 1, hex("00"))).chunkCount, 1);
  const legacyMax = 64n << 20n;
  assert.equal(decodeHostHistoryResponse(historyChunk(legacyMax, 127, 128, full)).chunkIndex, 127);
  assert.throws(() => decodeHostHistoryResponse(historyChunk(legacyMax + 1n, 128, 129, hex("00"))), /history object size/);
  const graphicsFormat = join(lengthField(hex("9201"), utf8("TERMLINK_TERMINAL_CORE_GRAPHICS_SNAPSHOT")), hex("980101"));
  const graphics = join(snapshotHeaderFixture, graphicsFormat, snapshotHashFixture);
  const graphicsMax = (128n << 20n) + 4096n;
  const final = decodeHostHistoryResponse(historyChunk(graphicsMax, 256, 257, Buffer.alloc(4096), graphics));
  assert.equal(final.objectBytes, graphicsMax);
  assert.equal(final.chunkIndex, 256);
  assert.throws(() => decodeHostHistoryResponse(historyChunk(graphicsMax + 1n, 256, 257, Buffer.alloc(4097), graphics)), /history object size/);
});

test("rejects ambiguous, oversized, inconsistent or non-snapshot history chunks", () => {
  const corruptHeader = (offset, value) => {
    const mutated = Buffer.from(snapshotChunkFixture);
    mutated[offset] = value;
    return mutated;
  };
  for (const [label, malformed] of [
    ["unknown status", corruptHeader(19, 6)], ["unexpected object kind", corruptHeader(21, 2)],
    ["no request ID", snapshotChunkFixture.subarray(18)], ["duplicate request ID", join(snapshotChunkFixture, catalogRequest)],
    ["duplicate chunk bytes", join(snapshotChunkFixture, hex("c20100"))], ["fixed wire type", join(snapshotErrorFixture, hex("b50100000000"))],
    ["zero object ID", join(snapshotChunkFixture.subarray(0, 24), Buffer.alloc(16), snapshotChunkFixture.subarray(40))],
    ["unexpected transcript selection", join(snapshotChunkFixture, hex("4801"))],
    ["unexpected history extension", join(snapshotChunkFixture, hex("d20100"))],
    ["success with an error", join(snapshotChunkFixture, hex("ca010158"))],
    ["failure with an object", join(snapshotErrorFixture, hex("c2010100"))],
    ["failure with chunk metadata", join(snapshotErrorFixture, hex("b80101"))],
    ["oversized error text", join(catalogRequest, hex("1002"), lengthField(hex("ca01"), utf8("X".repeat(129))))],
    ["bad digest length", historyChunk(1n, 0, 1, hex("00"), join(snapshotHeaderFixture, snapshotLegacyFormatFixture, hex("a2010100")))],
    ["missing format", historyChunk(1n, 0, 1, hex("00"), join(snapshotHeaderFixture, snapshotHashFixture))],
    ["zero object size", historyChunk(0n, 0, 1, hex("00"))], ["impossible object size", historyChunk(maxUint64, 0, 1, hex("00"))],
    ["wrong count", historyChunk(524292n, 1, 3, utf8("abcd"))], ["past final index", historyChunk(524292n, 2, 2, utf8("abcd"))],
    ["short middle chunk", historyChunk(524292n, 0, 2, utf8("abcd"))], ["long final chunk", historyChunk(524292n, 1, 2, utf8("abcde"))],
    ["frame too large", new Uint8Array(snapshotChunkBytes + 4097)],
  ]) assert.throws(() => decodeHostHistoryResponse(malformed), /Invalid workspace protobuf/, label);
});

test("encodes paused and open FlowControl and cumulative-only OutputACK using proto3 defaults", () => {
  const open = { highestContiguousSeq: terminalSequence, maxUnackedEvents: 32, maxUnackedWireBytes: 3145728n,
    reasonCode: "ANDROID_RENDER_QUEUE_AVAILABLE", controlEpoch: 9007199254740997n };
  assertBytes(encodeFlowControl(open), hex("0881808080808080101020188080c0012a1e414e44524f49445f52454e4445525f51554555455f415641494c41424c45308580808080808010"));
  assertBytes(encodeFlowControl({ highestContiguousSeq: 0n, maxUnackedEvents: 0, maxUnackedWireBytes: 0n,
    paused: true, reasonCode: "ANDROID_SUBSCRIBER_BOOTSTRAP", controlEpoch: 1n }),
  hex("20012a1c414e44524f49445f535542534352494245525f424f4f5453545241503001"));
  assertBytes(encodeOutputAck(terminalSequence), hex("088180808080808010"));
  assertBytes(encodeOutputAck(maxUint64), hex("08ffffffffffffffffff01"));
  assertBytes(encodeOutputAck(0n), hex(""));
  assert.doesNotThrow(() => encodeFlowControl({ ...open, maxUnackedEvents: 4096, maxUnackedWireBytes: 8n << 20n }));
  for (const patch of [
    { highestContiguousSeq: maxUint64 + 1n }, { maxUnackedEvents: 4097 }, { maxUnackedEvents: -1 }, { maxUnackedEvents: 32n },
    { maxUnackedWireBytes: (8n << 20n) + 1n }, { maxUnackedWireBytes: 0 }, { paused: 1 }, { reasonCode: "OPEN\n" },
    { reasonCode: "A".repeat(65) }, { controlEpoch: 0n }, { controlEpoch: maxUint64 + 1n },
  ]) assert.throws(() => encodeFlowControl({ ...open, ...patch }), /Invalid workspace protobuf/);
  for (const sequence of [0, -1n, maxUint64 + 1n]) assert.throws(() => encodeOutputAck(sequence), /acknowledgement sequence/);
});

test("decodes raw output, validates its ordered Envelope sequence, and applies native fallbacks to legacy fields", () => {
  const fixture = hex("0a071b5b33316d00ff10818080808080801018ffffffffffffffffff01");
  const legacy = hex("0a071b5b33316d00ff");
  const output = new Uint8Array(hex("1b5b33316d00ff"));
  assert.deepEqual(decodeOutputChunk(fixture, terminalSequence), {
    output, sourceEventSeq: terminalSequence, presentationRevision: maxUint64,
  });
  const received = join(legacy, hex("10001800"));
  const decoded = decodeOutputChunk(received, terminalSequence);
  received.fill(0);
  assert.deepEqual(decoded, { output, sourceEventSeq: terminalSequence, presentationRevision: terminalSequence });
  assert.equal(decodeOutputChunk(legacy, maxUint64).presentationRevision, maxUint64);
  assert.throws(() => decodeOutputChunk(fixture, terminalSequence + 1n), /source sequence/);
  for (const malformed of [hex("0a00"), hex("1001"), hex("0801"), join(fixture, hex("1801")), join(legacy, hex("120100")),
    hex("0a05ff"), new Uint8Array(frameLimit - 271)]) {
    assert.throws(() => decodeOutputChunk(malformed, terminalSequence), /Invalid workspace protobuf/);
  }
  assert.throws(() => decodeOutputChunk(fixture, 0n), /output envelope sequence/);
  const maxPlaintext = frameLimit - 272;
  const largest = lengthField(hex("0a"), Buffer.alloc(maxPlaintext - 4));
  assert.equal(largest.length, maxPlaintext);
  assert.equal(decodeOutputChunk(largest, 1n).output.length, maxPlaintext - 4);
});

test("encodes interactive InputEvent/ResizeRequest/CleanupRequest and decodes their responses", () => {
  const leaseID = "21202322-2524-2726-2928-2b2a2d2c2f2e";
  const input = encodeInputEvent({
    inputID: requestID,
    leaseID,
    leaseVersion: 3n,
    inputSeq: 9n,
    input: utf8("ls\r"),
  });
  assert.ok(input.length > 36);
  assert.throws(() => encodeInputEvent({ inputID: zeroUUID, leaseID, leaseVersion: 1n, inputSeq: 1n, input: utf8("a") }), /input ID/);
  assert.throws(() => encodeInputEvent({ inputID: requestID, leaseID, leaseVersion: 0n, inputSeq: 1n, input: utf8("a") }), /lease version/);
  assert.throws(() => encodeInputEvent({ inputID: requestID, leaseID, leaseVersion: 1n, inputSeq: 1n, input: new Uint8Array() }), /input bytes/);

  const accepted = decodeInputResult(join(catalogRequest, hex("1001")));
  assert.deepEqual(accepted, { inputID: requestID, accepted: true, reasonCode: "" });
  const rejected = decodeInputResult(join(catalogRequest, hex("10001a0d4c454153455f494e56414c4944")));
  assert.deepEqual(rejected, { inputID: requestID, accepted: false, reasonCode: "LEASE_INVALID" });

  const resize = encodeResizeRequest({
    columns: 120, rows: 36, leaseID, leaseVersion: 2n, requestID, restore: false,
    observedLocalInputEpoch: 5n, expiresAtMs: 1_700_000_000_000n,
  });
  assert.ok(resize.length > 44);
  // Field 9 (0x48 = 9<<3) and field 10 (0x50 = 10<<3) must be present in ResizeRequest.
  assert.ok(Buffer.from(resize).includes(hex("480550")));
  assert.throws(() => encodeResizeRequest({ columns: 0, rows: 24, leaseID, leaseVersion: 1n, requestID }), /columns/);
  assert.throws(() => encodeResizeRequest({ columns: 80, rows: 24, leaseID, leaseVersion: 1n, requestID, expiresAtMs: 0n }), /resize expiry/);

  // Non-canonical overlong varints must be rejected across wire decoders.
  assert.throws(() => decodeInputResult(join(catalogRequest, hex("108100"))), /overlong varint/);
  // LeasePayload (LEASE_REVOKED) decodes local_input_epoch (field 5).
  const revoked = decodeLeasePayload(join(hex("0a10212023222524272629282b2a2d2c2f2e1003220b4c4f43414c5f494e5055542807")));
  assert.deepEqual(revoked, {
    leaseID, version: 3n, expiresAtMs: 0n, reasonCode: "LOCAL_INPUT", localInputEpoch: 7n,
  });
  const resizeOK = decodeResizeResponse(join(catalogRequest, hex("10781824")));
  assert.deepEqual(resizeOK, { requestID, columns: 120, rows: 36, errorCode: "" });
  const resizeErr = decodeResizeResponse(join(catalogRequest, hex("220d4c454153455f494e56414c4944")));
  assert.deepEqual(resizeErr, { requestID, columns: 0, rows: 0, errorCode: "LEASE_INVALID" });

  const cleanup = encodeCleanupRequest(requestID, [hostInstanceID, leaseID]);
  assert.ok(cleanup.length > 50);
  assert.throws(() => encodeCleanupRequest(requestID, []), /cleanup session count/);
  const item1 = join(hex("0a1001020304050607081112131415161718"), lengthField(hex("12"), utf8("DELETED")));
  const item2 = join(hex("0a10212023222524272629282b2a2d2c2f2e"), lengthField(hex("12"), utf8("FAILED")));
  const cleanupResp = decodeCleanupResponse(join(
    catalogRequest,
    lengthField(hex("12"), item1),
    lengthField(hex("12"), item2),
    lengthField(hex("1a"), utf8("SOME_FAILURE")),
  ));
  assert.deepEqual(cleanupResp, {
    requestID,
    results: [
      { sessionID: hostInstanceID, status: "DELETED" },
      { sessionID: leaseID, status: "FAILED" },
    ],
    errorCode: "SOME_FAILURE",
  });
});
