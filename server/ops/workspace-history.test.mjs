import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createHash } from "node:crypto";
import { test } from "node:test";
import { createWorkspaceSnapshotCollector } from "../internal/webportal/assets/workspace-history.mjs";

const fixture = JSON.parse(await readFile(new URL("../../protocol/test-vectors/terminal-core-snapshot-v2.json", import.meta.url), "utf8"));
const uuid = (value) => Buffer.from(value.replaceAll("-", ""), "hex");
const requestID = "7b8b7a5d-12b6-49eb-9c69-7655b2cb5d9d";
const objectID = "dfe1ec4d-b2da-4c92-b7d0-4764e791f173";
const chunkBytes = 512 * 1024;
const sealed = Buffer.from(fixture.sealed_object, "hex");

function varint(input) {
  let value = BigInt(input);
  const encoded = [];
  while (value >= 128n) {
    encoded.push(Number(value & 127n) | 128);
    value >>= 7n;
  }
  encoded.push(Number(value));
  return Buffer.from(encoded);
}

function response(object, index = 0, override = {}) {
  const entries = {
    1: uuid(requestID), 2: 1, 3: 1, 4: uuid(objectID), 5: fixture.snapshot_sequence,
    6: fixture.columns, 7: fixture.rows, 8: fixture.initial_transcript_before_line_id,
    17: Buffer.from(fixture.key_id), 18: Buffer.from("TERMLINK_TERMINAL_CORE_SNAPSHOT"), 19: fixture.format_version,
    20: createHash("sha256").update(object).digest(), 21: object.length, 22: index, 23: Math.ceil(object.length / chunkBytes),
    24: object.subarray(index * chunkBytes, (index + 1) * chunkBytes), ...override,
  };
  return new Uint8Array(Buffer.concat(Object.entries(entries).flatMap(([id, data]) => {
    const tag = Number(id) * 8;
    return Buffer.isBuffer(data) ? [varint(tag + 2), varint(data.length), data] : [varint(tag), varint(data)];
  })));
}

test("retains a single contiguous immutable history object", async () => {
  const object = Buffer.alloc(chunkBytes + 42, 69);
  const reader = createWorkspaceSnapshotCollector(requestID);
  const first = reader.accept(response(object));
  assert.deepEqual(first, { requestID, objectID, chunkIndex: 0, complete: false });
  await assert.rejects(reader.restore(), /incomplete/);
  assert.equal(reader.accept(response(object, 1)).complete, true);
  reader.close();
  assert.throws(() => reader.accept(response(object)), /closed/);
});

test("rejects missed chunks, changed digest and the wrong operation", () => {
  const object = Buffer.alloc(chunkBytes + 42, 69);
  for (const [first, second, message] of [
    [null, response(object, 1), /out of order/],
    [response(object), response(object, 1, { 20: Buffer.alloc(32, 12) }), /metadata changed/],
    [null, response(object, 0, { 1: uuid(objectID) }), /different request/],
  ]) {
    const reader = createWorkspaceSnapshotCollector(requestID);
    if (first) reader.accept(first);
    assert.throws(() => reader.accept(second), message);
    assert.throws(() => reader.accept(response(object)), /closed/);
  }
});

test("passes the original sealed object from the published vector to snapshot verification", async () => {
  const reader = createWorkspaceSnapshotCollector(requestID);
  assert.equal(reader.accept(response(sealed)).complete, true);
  await assert.rejects(reader.restore(null, Buffer.alloc(32), {
    stateContract: "terminal_state_2_21_v2", sessionID: fixture.session_id, pcDeviceID: fixture.pc_device_id,
    recipientDeviceID: fixture.android_device_id, keyEpoch: BigInt(fixture.key_epoch),
  }), /tag/i);
  assert.throws(() => reader.accept(response(sealed)), /closed/);
});
