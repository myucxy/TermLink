// SPDX-License-Identifier: GPL-3.0-only
import assert from "node:assert/strict";
import { createCipheriv, createHash } from "node:crypto";
import { readFile } from "node:fs/promises";
import { test } from "node:test";
import { openWorkspaceTerminal } from "../internal/webportal/assets/workspace-live-terminal.mjs";
import { deriveWorkspaceSessionKey, decryptWorkspacePayload, encryptWorkspacePayload } from "../internal/webportal/assets/workspace-crypto.mjs";
import { decodeWorkspaceEnvelope, encodeWorkspaceEnvelope } from "../internal/webportal/assets/workspace-wire.mjs";
import { createWorkspaceTerminalCore } from "../internal/webportal/assets/workspace-terminal-core.mjs";

const readVector = async (name) => JSON.parse(await readFile(new URL(`../../protocol/test-vectors/${name}.json`, import.meta.url)));
const [vector, keyVector] = await Promise.all([readVector("terminal-core-snapshot-v2"), readVector("e2ee-session-v1")]);
const hex = (value) => Buffer.from(value, "hex");
const idBytes = (id) => hex(id.replaceAll("-", ""));
const pcID = "322a3e56-910c-4223-b411-acb93865bd90";
const cursor = BigInt(vector.snapshot_sequence);
const wasmPath = process.env.TERMLINK_WORKSPACE_CORE_WASM;

function varint(input) {
  let value = BigInt(input);
  const encoded = [];
  while (value >= 128n) {
    encoded.push(Number(value & 127n) | 128);
    value >>= 7n;
  }
  return Buffer.from([...encoded, Number(value)]);
}

const number = (field, value) => Buffer.concat([varint(field * 8), varint(value)]);
const bytes = (field, value) => {
  const data = Buffer.from(value);
  return Buffer.concat([varint(field * 8 + 2), varint(data.length), data]);
};
const keyFrom = (value) => crypto.subtle.importKey("pkcs8", hex(`302e020100300506032b656e04220420${value}`), "X25519", false, ["deriveBits"]);

async function sampleSnapshot(wasm) {
  const core = await createWorkspaceTerminalCore(await WebAssembly.compile(wasm));
  let checkpoint;
  try {
    core.create(vector.columns, vector.rows, cursor);
    core.applyOutput(cursor, new TextEncoder().encode("initial"));
    checkpoint = core.captureSnapshot();
  } finally {
    core.close();
  }
  // Preserve the published fixture's identities and update its authenticated checkpoint length.
  const aad = hex(vector.associated_data);
  const nonce = hex(vector.nonce);
  aad.writeBigUInt64BE(BigInt(checkpoint.length), aad.length - nonce.length - 24);
  const cipher = createCipheriv("chacha20-poly1305", hex(vector.key), nonce);
  cipher.setAAD(aad, { plaintextLength: checkpoint.length });
  const ciphertext = Buffer.concat([cipher.update(checkpoint), cipher.final(), cipher.getAuthTag()]);
  return Buffer.concat([number(1, 2), bytes(2, idBytes(vector.session_id)), bytes(3, idBytes(vector.pc_device_id)),
    bytes(4, idBytes(vector.android_device_id)), number(5, vector.key_epoch), bytes(6, vector.key_id),
    number(7, cursor), number(8, vector.columns), number(9, vector.rows), bytes(10, "TERMLINK_TERMINAL_CORE_SNAPSHOT"),
    number(11, vector.format_version), number(12, 1), number(13, checkpoint.length), bytes(14, nonce),
    bytes(15, ciphertext), number(16, vector.initial_transcript_before_line_id), number(17, vector.observed_local_input_epoch)]);
}

for (const mode of ["portable", "windows", "archive", "corrupt snapshot", "host reconnect"]) {
  test(`live terminal restores WASM snapshot and fences ACKs (${mode})`, { skip: !wasmPath }, async (t) => {
    const wasm = await readFile(wasmPath);
    const object = await sampleSnapshot(wasm);
    const { pc_device_id: pcDevice, android_device_id: browserID, session_id: sessionID } = vector;
    const browserPublic = hex(keyVector.android_public_key);
    const device = { id: browserID, signing: await crypto.subtle.generateKey("Ed25519", false, ["sign", "verify"]),
      exchange: { privateKey: await keyFrom(keyVector.android_private_key),
        publicKey: await crypto.subtle.importKey("raw", browserPublic, "X25519", true, []) } };
    const hostKey = await keyFrom(keyVector.pc_private_key);
    const keyID = Buffer.from("epoch-00000007");
    const keyArgs = [hostKey, browserPublic, pcDevice, browserID, sessionID, BigInt(vector.key_epoch)];
    const [inbound, outbound] = await Promise.all([deriveWorkspaceSessionKey(...keyArgs, 2, keyID), deriveWorkspaceSessionKey(...keyArgs, 1, keyID)]);
    const controller = new AbortController();
    const requests = [], states = [], frames = [];
    const acks = [];
    let socket, fixtureError, chunkAck = false, opened = false, attempts = 0;
    t.mock.method(globalThis, "fetch", async (path, options) => {
      requests.push(path);
      if (path === "/assets/workspace-terminal-core.wasm") {
        return new Response(wasm, { headers: { "Content-Type": "application/wasm" } });
      }
      assert.equal(options.headers["X-TermLink-Device"], browserID);
      if (path === `/app/pcs/${pcID}/catalog-host`) {
        return Response.json({ device_id: pcDevice, exchange_public_key: hex(keyVector.pc_public_key).toString("base64"), key_epoch: "7" });
      }
      assert.equal(path, "/app/relay/ticket");
      return new Response(null, { status: 204 });
    });
    class HostSocket extends EventTarget {
      static OPEN = 1;
      readyState = 1;
      protocol = "termlink.realtime.v1";
      constructor(url) {
        super();
        assert.equal(url.href, "wss://fixture.invalid:9443/app/relay/connect");
        socket = this;
        attempts++;
        queueMicrotask(() => this.dispatchEvent(new Event("open")));
      }
      send(wire) {
        try {
          this.handle(wire);
        } catch (error) {
          fixtureError = error;
          controller.abort(error);
        }
      }
      handle(wire) {
        if (typeof wire === "string") {
          const hello = JSON.parse(wire);
          assert.ok(hello.capabilities.includes("host_history_v1"));
          this.deliver(JSON.stringify({ type: "welcome", protocol_version: 1, capabilities: hello.capabilities }));
          return;
        }
        const request = decodeWorkspaceEnvelope(wire);
        assert.equal(request.sessionID, sessionID);
        assert.equal(request.senderID, browserID);
        assert.equal(request.recipientID, pcDevice);
        const payload = decryptWorkspacePayload(inbound, request);
        const requestID = payload.subarray(2, 18);
        switch (request.type) {
          case 12:
            assert.equal(request.ack, 0n);
            assert.deepEqual(Array.from(payload.subarray(-18, -16)), [34, 16]);
            this.attach = [request.seq, Buffer.concat([bytes(1, payload.subarray(-16)), bytes(2, "terminal_state_2_21_v2")])];
            this.reply(94, ...this.attach);
            break;
          case 84:
            this.reply(85, mode === "windows" ? request.seq : cursor, Buffer.concat([
              bytes(1, requestID), number(2, 1), number(3, 1), bytes(4, idBytes(pcID)), number(5, cursor),
              number(6, vector.columns), number(7, vector.rows), number(8, vector.initial_transcript_before_line_id),
              bytes(17, vector.key_id), bytes(18, "TERMLINK_TERMINAL_CORE_SNAPSHOT"), number(19, vector.format_version),
              bytes(20, mode === "corrupt snapshot" ? Buffer.alloc(32) : createHash("sha256").update(object).digest()),
              number(21, object.length), number(23, 1), bytes(24, object),
            ]));
            break;
          case 86:
            chunkAck = true;
            break;
          case 22:
            if (request.ack !== 0n) {
              assert.equal(request.ack, cursor);
              assert.deepEqual(acks, Array(attempts).fill(cursor));
              if (mode === "host reconnect" && attempts === 1) {
                // The Relay replays the same signed SUBSCRIBE on an Agent replacement.
                this.reply(94, ...this.attach);
                break;
              }
              opened = true;
              this.reply(20, cursor + 1n, bytes(1, "\u001b[2J\u001b[H实时 <local>"));
              this.reply(41, cursor + 2n, Buffer.concat([number(1, 90), number(2, 12)]));
              this.reply(82, cursor + 3n, bytes(3, "EXITED"));
            }
            break;
          case 21:
            assert.ok(chunkAck);
            acks.push(request.ack);
            break;
          case 13:
            assert.equal(payload.length, 0);
            break;
          default:
            assert.fail(`unexpected browser message ${request.type}`);
        }
      }
      reply(type, seq, payload) {
        const frame = { type, direction: 1, sessionID, senderID: pcDevice, recipientID: browserID,
          seq, ack: 0n, sentAt: BigInt(Date.now()), keyID };
        this.deliver(encodeWorkspaceEnvelope({ ...frame, ...encryptWorkspacePayload(outbound, frame, payload) }).buffer);
      }
      deliver(data) { queueMicrotask(() => this.dispatchEvent(new MessageEvent("message", { data }))); }
      close() { this.readyState = 3; }
    }
    t.mock.property(globalThis, "WebSocket", HostSocket);
    Object.defineProperty(globalThis, "isSecureContext", { value: true, configurable: true });
    Object.defineProperty(globalThis, "window", { value: { location: { href: "https://fixture.invalid:9443/app/" } }, configurable: true });
    const stream = openWorkspaceTerminal(device, "fixture-csrf", pcID, sessionID, {
      signal: AbortSignal.any([controller.signal, AbortSignal.timeout(3000)]),
      snapshotOnly: mode === "archive",
      onStatus: (value) => states.push(value), onFrame: (value) => frames.push(value),
    });
    if (mode === "corrupt snapshot") {
      await assert.rejects(stream, /SHA-256/);
      assert.deepEqual(acks, []);
      assert.deepEqual(states, ["connecting", "restoring"]);
      assert.deepEqual(frames, []);
    } else if (mode === "archive") {
      assert.equal(await stream, "archived");
      assert.deepEqual(acks, [cursor]);
      assert.deepEqual(states, ["connecting", "restoring"]);
      assert.equal(frames.length, 1);
      assert.equal(frames[0].lines[0], "initial");
    } else {
      assert.equal(await stream, "ended");
      assert.ok(opened);
      const generations = mode === "host reconnect" ? 2 : 1;
      assert.equal(attempts, generations);
      assert.deepEqual(acks, [...Array(generations).fill(cursor), cursor + 1n, cursor + 2n, cursor + 3n]);
      assert.deepEqual(states, Array.from({ length: generations }, () => ["connecting", "restoring", "live"]).flat());
      assert.equal(frames[0].columns, vector.columns);
      assert.equal(frames[0].lines[0], "initial");
      assert.match(frames[generations].lines[0], /^实时 <local>/);
      assert.equal(frames[generations + 1].columns, 90);
      assert.equal(frames[generations + 1].rows, 12);
      assert.equal(frames[generations + 2].lines[0], frames[generations + 1].lines[0]);
    }
    assert.equal(fixtureError, undefined);
    assert.equal(socket.readyState, 3);
    const generation = [`/app/pcs/${pcID}/catalog-host`, "/app/relay/ticket"];
    assert.deepEqual(requests, ["/assets/workspace-terminal-core.wasm", ...generation, ...(attempts === 2 ? generation : [])]);
  });
}
