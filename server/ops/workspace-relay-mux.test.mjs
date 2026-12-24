// SPDX-License-Identifier: GPL-3.0-only
import assert from "node:assert/strict";
import test from "node:test";
import { createWorkspaceRelayMux, workspaceMuxCapabilities } from "../internal/webportal/assets/workspace-relay-mux.mjs";
import { encodeWorkspaceEnvelope } from "../internal/webportal/assets/workspace-wire.mjs";

class FakeMuxSocket extends EventTarget {
  constructor() {
    super();
    this.protocol = "termlink.realtime.v1";
    this.readyState = 0;
    this.sent = [];
    queueMicrotask(() => {
      if (this.readyState !== 0) return;
      this.readyState = 1;
      this.dispatchEvent(new Event("open"));
    });
  }
  send(data) {
    this.sent.push(data);
    if (typeof data === "string") {
      queueMicrotask(() => {
        if (this.readyState !== 1) return;
        this.dispatchEvent(new MessageEvent("message", {
          data: JSON.stringify({ type: "welcome", protocol_version: 1, capabilities: workspaceMuxCapabilities }),
        }));
      });
    }
  }
  emitBinary(bytes) {
    const ab = bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength);
    this.dispatchEvent(new MessageEvent("message", { data: ab }));
  }
  close() {
    if (this.readyState === 3) return;
    this.readyState = 3;
    this.dispatchEvent(new Event("close"));
  }
}

test("workspace relay mux shares one WebSocket across routes, tracks per-route monotonic seq, and reconnects", async () => {
  const sockets = [];
  let tickets = 0;
  const mux = createWorkspaceRelayMux({ id: "11111111-1111-4111-8111-111111111111" }, "csrf", {
    rotateAfterMs: 0,
    async requestTicket() { tickets += 1; return { status: 204 }; },
    createSocket() { const ws = new FakeMuxSocket(); sockets.push(ws); return ws; },
  });

  const [capsA, capsB] = await Promise.all([mux.ensureConnected(), mux.ensureConnected()]);
  assert.equal(sockets.length, 1);
  assert.equal(tickets, 1);
  assert.equal(capsA.has("ai_agent_v1"), true);
  assert.equal(capsB.has("terminal_attach_v1"), true);

  const s1a = mux.nextSequence("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
  const s1b = mux.nextSequence("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
  const s2a = mux.nextSequence("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
  assert.ok(s1b > s1a);
  assert.ok(s2a > 0n);

  const got = [];
  let disconnected = 0;
  const reconnected = new Promise((resolve) => {
    mux.subscribe({
      onFrame(env) { got.push({ type: env.type, sessionID: env.sessionID }); },
      onDisconnect() { disconnected += 1; },
      onReconnect(caps) { resolve(caps); },
    });
  });

  const frame = encodeWorkspaceEnvelope({
    type: 93, direction: 1,
    sessionID: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
    senderID: "22222222-2222-4222-8222-222222222222",
    recipientID: "11111111-1111-4111-8111-111111111111",
    seq: 1n, ack: 0n, sentAt: 1n,
    keyID: new TextEncoder().encode("epoch-00000001"),
    nonce: new Uint8Array(12),
    ciphertext: new Uint8Array(20),
  });
  sockets[0].emitBinary(frame);
  assert.equal(got.length, 1);
  assert.equal(got[0].type, 93);
  assert.equal(got[0].sessionID, "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");

  // Simulate unexpected socket drop -> mux automatically reconnects and notifies subscriber.
  sockets[0].close();
  assert.equal(disconnected, 1);
  const newCaps = await reconnected;
  assert.equal(sockets.length, 2);
  assert.equal(tickets, 2);
  assert.equal(newCaps.has("ai_agent_v1"), true);

  mux.destroy();
  assert.equal(mux.isOpen(), false);
});

test("workspace relay mux decouples caller abort from shared connection and enforces device lock", async () => {
  let resolveTicket;
  const mux = createWorkspaceRelayMux({ id: "11111111-1111-4111-8111-111111111111" }, "csrf", {
    rotateAfterMs: 0,
    locks: null,
    requestTicket() {
      return new Promise((resolve) => { resolveTicket = resolve; });
    },
    createSocket() { return new FakeMuxSocket(); },
  });

  const abortA = new AbortController();
  const waitA = mux.ensureConnected(abortA.signal);
  const waitB = mux.ensureConnected();
  abortA.abort(new Error("caller A cancelled"));
  await assert.rejects(waitA, /caller A cancelled/);
  resolveTicket({ status: 204 });
  const capsB = await waitB;
  assert.equal(capsB.has("terminal_attach_v1"), true);
  mux.destroy();

  // Contended browser device lock rejects a competing page cleanly.
  const lockedMux = createWorkspaceRelayMux({ id: "11111111-1111-4111-8111-111111111111" }, "csrf", {
    rotateAfterMs: 0,
    locks: {
      async request(_name, _opts, cb) { return cb(null); },
    },
    async requestTicket() { return { status: 204 }; },
    createSocket() { return new FakeMuxSocket(); },
  });
  await assert.rejects(lockedMux.ensureConnected(), /另一个标签页或窗口/);
  lockedMux.destroy();

  // Failed setup must release the device lock so a subsequent attempt succeeds.
  let held = false;
  let attempts = 0;
  const fakeLocks = {
    async request(_name, _opts, cb) {
      if (held) return cb(null);
      held = true;
      try {
        return await cb({ name: _name });
      } finally {
        held = false;
      }
    },
  };
  const recoveringMux = createWorkspaceRelayMux({ id: "11111111-1111-4111-8111-111111111111" }, "csrf", {
    rotateAfterMs: 0,
    locks: fakeLocks,
    async requestTicket() {
      attempts += 1;
      return attempts === 1 ? { status: 401 } : { status: 204 };
    },
    createSocket() { return new FakeMuxSocket(); },
  });
  await assert.rejects(recoveringMux.ensureConnected(), /授权已失效/);
  assert.equal(held, false);
  const recoveredCaps = await recoveringMux.ensureConnected();
  assert.equal(recoveredCaps.has("terminal_attach_v1"), true);
  assert.equal(held, true);
  const unsub = recoveringMux.subscribe({});
  unsub();
  await Promise.resolve();
  assert.equal(recoveringMux.isOpen(), false);
  assert.equal(held, false);
  recoveringMux.destroy();
});
