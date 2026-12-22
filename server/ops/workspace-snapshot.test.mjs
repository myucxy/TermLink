// SPDX-License-Identifier: GPL-3.0-only
import assert from "node:assert/strict";
import { createCipheriv, createHash, hkdfSync } from "node:crypto";
import { readFile } from "node:fs/promises";
import { test } from "node:test";
import { deriveWorkspacePairwiseKey } from "../internal/webportal/assets/workspace-crypto.mjs";
import { openWorkspaceSnapshot, restoreWorkspaceSnapshot } from "../internal/webportal/assets/workspace-snapshot.mjs";
import { createWorkspaceTerminalCore } from "../internal/webportal/assets/workspace-terminal-core.mjs";

const readVector = async name => JSON.parse(await readFile(new URL(`../../protocol/test-vectors/${name}.json`, import.meta.url)));
const [plain, graphics, exchange] = await Promise.all([
  readVector("terminal-core-snapshot-v2"), readVector("terminal-core-graphics-snapshot-v1"), readVector("e2ee-session-v1"),
]);
const hex = value => Buffer.from(value, "hex");
const asHex = value => Buffer.from(value).toString("hex");
const uuid = value => hex(value.replaceAll("-", ""));
const digest = bytes => createHash("sha256").update(bytes).digest();
const bytes = value => Buffer.from(value);
const pairwise = hex(plain.pairwise_key);
const plainState = "terminal_state_2_21_v2";
const graphicsV1 = "terminal_state_2_22_v1";
const graphicsV2 = "terminal_state_2_22_v2";

function fixed(value, length) {
  const result = Buffer.alloc(length);
  if (length === 8) result.writeBigUInt64BE(BigInt(value));
  else result.writeUIntBE(Number(value), 0, length);
  return result;
}

function text(value) {
  const utf8 = bytes(value);
  return [fixed(utf8.length, 2), utf8];
}

function varint(value) {
  const parts = [];
  for (let n = BigInt(value); ; n >>= 7n) {
    parts.push(Number(n & 127n) + (n >= 128n ? 128 : 0));
    if (n < 128n) return bytes(parts);
  }
}

function field(number, value) {
  if (typeof value === "bigint" || typeof value === "number") return Buffer.concat([varint(number * 8), varint(value)]);
  const data = bytes(value);
  return Buffer.concat([varint(number * 8 + 2), varint(data.length), data]);
}

function binding(expected, sealed) {
  return { ...expected, objectBytes: sealed.length, objectSHA256: digest(sealed) };
}

function fromVector(vector, stateContract, sealed = hex(vector.sealed_object)) {
  return binding({
    stateContract, sessionID: vector.session_id, pcDeviceID: vector.pc_device_id, recipientDeviceID: vector.android_device_id,
    keyEpoch: BigInt(vector.key_epoch), keyID: vector.key_id, snapshotSequence: BigInt(vector.snapshot_sequence),
    columns: vector.columns, rows: vector.rows,
  }, sealed);
}

// Seal fixtures with Node's OpenSSL and an independent field writer. Published vectors verify this writer too.
function seal(checkpoint, expected, { nonce = hex(plain.nonce), initialLine = 4097n, inputEpoch = 11n,
  appendContract = true } = {}) {
  const isGraphics = expected.stateContract !== plainState;
  const isV2 = expected.stateContract === graphicsV2;
  const [containerVersion, formatVersion] = isGraphics ? [3, 1] : [2, 2];
  const token = isGraphics ? "-GRAPHICS" : "";
  const formatName = `TERMLINK_TERMINAL_CORE${token.replace("-", "_")}_SNAPSHOT`;
  const domain = `TERMLINK-TERMINAL-CORE${token}-SNAPSHOT`;
  const domainVersion = !isGraphics || isV2 ? 2 : 1;
  const { sessionID, pcDeviceID, recipientDeviceID, keyEpoch, keyID, snapshotSequence, columns, rows } = expected;
  const session = uuid(sessionID), pc = uuid(pcDeviceID), recipient = uuid(recipientDeviceID);
  const info = Buffer.concat([bytes(`${domain}-KEY-V${domainVersion}\0`), recipient, fixed(keyEpoch, 8), ...text(keyID)]);
  const key = bytes(hkdfSync("sha256", pairwise, session, info, 32));
  const aad = Buffer.concat([bytes(`${domain}-OBJECT-V${domainVersion}\0`), fixed(containerVersion, 4), session, pc, recipient,
    fixed(keyEpoch, 8), ...text(keyID), fixed(snapshotSequence, 8), fixed(columns, 4), fixed(rows, 4), ...text(formatName),
    fixed(formatVersion, 4), fixed(1, 4), fixed(checkpoint.length, 8), fixed(initialLine, 8), fixed(inputEpoch, 8), nonce,
    ...(isV2 && appendContract ? text(expected.stateContract) : [])]);
  const cipher = createCipheriv("chacha20-poly1305", key, nonce, { authTagLength: 16 });
  cipher.setAAD(aad, { plaintextLength: checkpoint.length });
  const ciphertext = Buffer.concat([cipher.update(checkpoint), cipher.final(), cipher.getAuthTag()]);
  const fields = [containerVersion, session, pc, recipient, keyEpoch, keyID, snapshotSequence, columns, rows, formatName,
    formatVersion, 1, checkpoint.length, nonce, ciphertext, initialLine, inputEpoch];
  const serialized = fields.map((value, i) => value === 0n ? Buffer.alloc(0) : field(i + 1, value));
  return { key, aad, bytes: Buffer.concat(serialized), fields: serialized };
}

const importPrivate = value => crypto.subtle.importKey("pkcs8", hex(`302e020100300506032b656e04220420${value}`),
  "X25519", false, ["deriveBits"]);

test("both published native snapshot vectors open with the device-derived pairwise key", async () => {
  const privateKey = await importPrivate(exchange.android_private_key);
  const derived = await deriveWorkspacePairwiseKey(privateKey, hex(exchange.pc_public_key),
    exchange.pc_device_id, exchange.android_device_id, BigInt(exchange.key_epoch));
  assert.equal(asHex(derived), exchange.pairwise_key);
  for (const [vector, state, containerVersion] of [[plain, plainState, 2], [graphics, graphicsV1, 3]]) {
    const expected = fromVector(vector, state);
    const fixture = seal(hex(vector.checkpoint), expected);
    assert.equal(asHex(fixture.key), vector.key);
    assert.equal(asHex(fixture.aad), vector.associated_data);
    assert.equal(asHex(fixture.bytes), vector.sealed_object);
    const opened = await openWorkspaceSnapshot(derived, hex(vector.sealed_object), expected);
    assert.equal(asHex(opened.checkpoint), vector.checkpoint);
    assert.equal(opened.initialTranscriptBeforeLineID, BigInt(vector.initial_transcript_before_line_id));
    assert.equal(opened.observedLocalInputEpoch, BigInt(vector.observed_local_input_epoch));
    assert.equal(opened.containerVersion, containerVersion);
    assert.equal(opened.formatVersion, vector.format_version);
  }
});

test("Graphics V2 authenticates its state contract and requires Unicode16 width", async () => {
  const expected = { ...fromVector(graphics, graphicsV2), keyID: graphics.key_id.replace("snapshot-v1", "snapshot-v2") };
  const checkpoint = hex(graphics.checkpoint);
  checkpoint.writeUInt32LE(2, 48);
  const valid = seal(checkpoint, expected, { inputEpoch: 0n });
  const opened = await openWorkspaceSnapshot(pairwise, valid.bytes, binding(expected, valid.bytes));
  assert.equal(asHex(opened.checkpoint), asHex(checkpoint));
  assert.equal(opened.observedLocalInputEpoch, 0n);

  const missingContract = seal(checkpoint, expected, { appendContract: false }).bytes;
  await assert.rejects(openWorkspaceSnapshot(pairwise, missingContract, binding(expected, missingContract)), /tag/i);
  const v1Width = seal(hex(graphics.checkpoint), expected).bytes;
  await assert.rejects(openWorkspaceSnapshot(pairwise, v1Width, binding(expected, v1Width)), /width profile/);
  const tooShort = seal(Buffer.alloc(51), expected).bytes;
  await assert.rejects(openWorkspaceSnapshot(pairwise, tooShort, binding(expected, tooShort)), /width profile/);
  const v1 = fromVector(graphics, graphicsV1, valid.bytes);
  await assert.rejects(openWorkspaceSnapshot(pairwise, valid.bytes, v1), /metadata/);
  bytes("TLSNP2S\0").copy(checkpoint);
  const crossWidth = seal(checkpoint, v1).bytes;
  await assert.rejects(openWorkspaceSnapshot(pairwise, crossWidth, binding(v1, crossWidth)), /width profile/);
});

test("sealed checksum, identities, anchor, bounds and exact profile are required", async () => {
  const sealed = hex(plain.sealed_object);
  const expected = fromVector(plain, plainState);
  for (const [change, error] of [
    [{ sessionID: plain.pc_device_id }, /metadata/],
    [{ pcDeviceID: plain.session_id }, /metadata/],
    [{ recipientDeviceID: plain.session_id }, /key ID/],
    [{ recipientDeviceID: plain.session_id, keyID: plain.key_id.replace(uuid(plain.android_device_id).toString("hex"),
      uuid(plain.session_id).toString("hex")) }, /metadata/],
    [{ pcDeviceID: plain.android_device_id.toUpperCase() }, /must differ/],
    [{ recipientDeviceID: "00000000-0000-0000-0000-000000000000" }, /zero UUID/],
    [{ keyEpoch: 1n << 63n }, /epoch/],
    [{ keyEpoch: 8n, keyID: plain.key_id.slice(0, -1) + "8" }, /metadata/],
    [{ keyID: plain.key_id.replace("00000007", "000000007") }, /key ID/],
    [{ snapshotSequence: 5199n }, /metadata/],
    [{ snapshotSequence: 0n }, /sequence/],
    [{ columns: 131 }, /metadata/],
    [{ rows: 257 }, /dimensions/],
    [{ objectSHA256: digest(hex(plain.checkpoint)) }, /SHA-256 mismatch/],
    [{ objectSHA256: Buffer.alloc(31) }, /SHA-256 size/],
    [{ objectBytes: sealed.length + 1 }, /object size/],
    [{ stateContract: "terminal_state_unknown" }, /state contract/],
  ]) {
    await assert.rejects(openWorkspaceSnapshot(pairwise, sealed, { ...expected, ...change }), error);
  }
  const other = hex(graphics.sealed_object);
  await assert.rejects(openWorkspaceSnapshot(pairwise, other, binding(expected, other)), /format or version/);
  const exceedsPlain = new Uint8Array(64 * 1024 * 1024 + 1);
  await assert.rejects(openWorkspaceSnapshot(pairwise, exceedsPlain, { ...expected, objectBytes: exceedsPlain.length }), /object size/);
  const exceedsGraphics = new Uint8Array(128 * 1024 * 1024 + 4097);
  await assert.rejects(openWorkspaceSnapshot(pairwise, exceedsGraphics,
    { ...fromVector(graphics, graphicsV1), objectBytes: exceedsGraphics.length }), /object size/);
});

test("duplicates, wrong wire types and tampered metadata, nonce, ciphertext or tag fail closed", async () => {
  const expected = fromVector(plain, plainState);
  const fixture = seal(hex(plain.checkpoint), expected);
  const mutate = (number, data) => {
    const copy = fixture.fields.slice();
    copy[number - 1] = data;
    return Buffer.concat(copy);
  };
  const flip = (value, index) => {
    const result = Buffer.from(value);
    result[index] ^= 1;
    return result;
  };
  for (const [sealed, error] of [
    [Buffer.concat([fixture.bytes, field(1, 2)]), /duplicate field 1/],
    [Buffer.concat([fixture.bytes, fixture.fields[14]]), /duplicate field 15/],
    [Buffer.concat([fixture.bytes, field(17, 0)]), /duplicate field 17/],
    [Buffer.concat([fixture.bytes, field(18, 1)]), /unknown protobuf field/],
    [mutate(5, field(5, Buffer.of(7))), /wire type/],
    [mutate(5, bytes([0x28, 0x87, 0])), /noncanonical/],
    [mutate(16, Buffer.concat([varint(16 * 8), Buffer.alloc(9, 255), Buffer.of(2)])), /overflow/],
    [fixture.bytes.subarray(0, fixture.bytes.length - 1), /truncated/],
    [mutate(12, field(12, 2)), /compression/],
    [mutate(13, field(13, 64 * 1024 * 1024 - 4095)), /payload size/],
    [mutate(14, field(14, Buffer.alloc(11))), /nonce/],
    [mutate(17, field(17, 1n << 63n)), /input epoch/],
    [mutate(16, field(16, 4098)), /tag/i],
    [mutate(17, field(17, 12)), /tag/i],
    [mutate(14, flip(fixture.fields[13], 2)), /tag/i],
    [mutate(15, flip(fixture.fields[14], 5)), /tag/i],
    [mutate(15, flip(fixture.fields[14], fixture.fields[14].length - 1)), /tag/i],
  ]) {
    await assert.rejects(openWorkspaceSnapshot(pairwise, sealed, binding(expected, sealed)), error);
  }
  await assert.rejects(openWorkspaceSnapshot(new Uint8Array(32), fixture.bytes, expected), /tag/i);
  await assert.rejects(openWorkspaceSnapshot(pairwise, flip(fixture.bytes, 75), expected), /SHA-256 mismatch/);
});

test("asynchronous verification owns its sealed and digest input bytes", async () => {
  const sealed = hex(plain.sealed_object);
  const expected = fromVector(plain, plainState, sealed);
  const opening = openWorkspaceSnapshot(pairwise, sealed, expected);
  sealed.fill(0);
  expected.objectSHA256.fill(0);
  assert.equal(asHex((await opening).checkpoint), plain.checkpoint);
});

test("snapshot objects can exceed the realtime frame limit", async () => {
  const checkpoint = Buffer.alloc(1024 * 1024, 0xa3);
  const expected = fromVector(plain, plainState);
  const fixture = seal(checkpoint, expected).bytes;
  assert.ok(fixture.length > 1024 * 1024);
  const opened = await openWorkspaceSnapshot(pairwise, fixture, binding(expected, fixture));
  assert.deepEqual(bytes(opened.checkpoint), checkpoint);
});

async function nativeGraphicsCheckpoint(module, width) {
  const { exports: ffi } = await WebAssembly.instantiate(module);
  const configSize = ffi.tl_terminal_config_v4_struct_size();
  const bufferSize = ffi.tl_terminal_buffer_struct_size();
  const ptrs = [configSize, bufferSize, 4].map(size => ffi.tl_terminal_wasm_alloc(size));
  const [config, buffer, slot] = ptrs;
  const view = (ptr, size) => new DataView(ffi.memory.buffer, ptr, size);
  let terminal = 0;
  let checkpoint = 0;
  try {
    const c = view(config, configSize);
    c.setUint32(0, 1, true);
    c.setUint32(4, configSize, true);
    c.setUint32(8, 12, true);
    c.setUint32(12, 3, true);
    c.setBigUint64(16, 43n, true);
    c.setUint32(88, width, true);
    assert.equal(ffi.tl_terminal_create_graphics_v1(config, slot), 0);
    terminal = view(slot, 4).getUint32(0, true);
    view(slot, 4).setUint32(0, 0, true);
    assert.equal(ffi.tl_terminal_checkpoint_begin(terminal, slot), 0);
    checkpoint = view(slot, 4).getUint32(0, true);
    view(buffer, bufferSize).setUint32(0, 1, true);
    view(buffer, bufferSize).setUint32(4, bufferSize, true);
    assert.equal(ffi.tl_terminal_checkpoint_export_snapshot_graphics_v1(checkpoint, buffer), 0);
    const result = view(buffer, bufferSize);
    return Buffer.from(new Uint8Array(ffi.memory.buffer, result.getUint32(8, true), Number(result.getBigUint64(16, true))));
  } finally {
    if (view(buffer, bufferSize).getUint32(8, true)) assert.equal(ffi.tl_terminal_buffer_free(buffer), 0);
    if (checkpoint) ffi.tl_terminal_checkpoint_destroy(checkpoint);
    if (terminal) ffi.tl_terminal_destroy(terminal);
    for (const pointer of ptrs) assert.equal(ffi.tl_terminal_wasm_free(pointer), 0);
  }
}

const wasmPath = process.env.TERMLINK_WORKSPACE_CORE_WASM;
test("Rust WASM imports all three authenticated profiles and preserves the renderer on rejection", { skip: !wasmPath }, async () => {
  const module = await WebAssembly.compile(await readFile(wasmPath));
  const source = await createWorkspaceTerminalCore(module);
  const renderer = await createWorkspaceTerminalCore(module);
  try {
    source.create(12, 3, 42n);
    source.applyOutput(42n, bytes("original 界"));
    const native = [bytes(source.captureSnapshot()), await nativeGraphicsCheckpoint(module, 1),
      await nativeGraphicsCheckpoint(module, 2)];
    const v2KeyID = graphics.key_id.replace("snapshot-v1", "snapshot-v2");
    const profiles = [[plainState, plain.key_id], [graphicsV1, graphics.key_id], [graphicsV2, v2KeyID]];
    for (let index = 0; index < profiles.length; index++) {
      const [stateContract, keyID] = profiles[index];
      const checkpoint = native[index];
      const expected = { ...fromVector(plain, stateContract), keyID, columns: 12, rows: 3, snapshotSequence: 42n };
      const fixture = seal(checkpoint, expected).bytes;
      const restored = await restoreWorkspaceSnapshot(renderer, pairwise, fixture, binding(expected, fixture));
      assert.equal(restored.snapshotSequence, 42n);
      assert.deepEqual(bytes(renderer.captureSnapshot(index > 0)), checkpoint);
      const frame = renderer.renderFrame();
      for (const wrong of [{ columns: 11 }, { rows: 4 }, { snapshotSequence: 41n }]) {
        const wrongExpected = { ...expected, ...wrong };
        const incorrect = seal(checkpoint, wrongExpected).bytes;
        await assert.rejects(restoreWorkspaceSnapshot(renderer, pairwise, incorrect, binding(wrongExpected, incorrect)),
          /checkpoint dimensions or sequence/);
        assert.deepEqual(renderer.renderFrame(), frame);
      }
      for (const corruptOffset of [100, checkpoint.length - 1]) {
        const corrupt = Buffer.from(checkpoint);
        corrupt[corruptOffset] ^= 1;
        const incorrect = seal(corrupt, expected).bytes;
        await assert.rejects(restoreWorkspaceSnapshot(renderer, pairwise, incorrect, binding(expected, incorrect)), /import snapshot/);
        assert.deepEqual(renderer.renderFrame(), frame);
      }
      renderer.applyOutput(43n, bytes("next"));
      assert.notDeepEqual(renderer.renderFrame(), frame);
    }
    for (const [vector, state] of [[plain, plainState], [graphics, graphicsV1]]) {
      const sealed = hex(vector.sealed_object);
      await assert.rejects(restoreWorkspaceSnapshot(renderer, pairwise, sealed, fromVector(vector, state)), /native checkpoint header/);
    }
  } finally {
    source.close();
    renderer.close();
  }
});
