import assert from "node:assert/strict";
import { test } from "node:test";
import { loadWorkspaceCatalog } from "../internal/webportal/assets/workspace-relay.mjs";
import { deriveWorkspaceSessionKey, decryptWorkspacePayload, encryptWorkspacePayload } from "../internal/webportal/assets/workspace-crypto.mjs";
import { decodeWorkspaceEnvelope, encodeWorkspaceEnvelope } from "../internal/webportal/assets/workspace-wire.mjs";

const pcID = "322a3e56-910c-4223-b411-acb93865bd90";
const pcDeviceID = "7b8b7a5d-12b6-49eb-9c69-7655b2cb5d9d";
const browserID = "dfe1ec4d-b2da-4c92-b7d0-4764e791f173";
const terminalID = "21da0354-de89-439d-9358-fbfe1462973f";
const browser = {
  id: browserID,
  signing: await crypto.subtle.generateKey("Ed25519", false, ["sign", "verify"]),
  exchange: await crypto.subtle.generateKey("X25519", false, ["deriveBits"]),
};
const computer = await crypto.subtle.generateKey("X25519", false, ["deriveBits"]);
const browserPublicKey = new Uint8Array(await crypto.subtle.exportKey("raw", browser.exchange.publicKey));
const computerKeyB64 = Buffer.from(await crypto.subtle.exportKey("raw", computer.publicKey)).toString("base64");

Object.defineProperty(globalThis, "isSecureContext", { value: true, configurable: true });
Object.defineProperty(globalThis, "window", { value: { location: { href: "https://host.example:9443/app/" } }, configurable: true });

function setFixture(t, mode) {
  const requests = [];
  let closed = 0;
  let ticketIssued = false;
  t.mock.method(globalThis, "fetch", async (path, options) => {
    assert.equal(options.method, "POST");
    assert.equal(options.credentials, "same-origin");
    assert.equal(options.headers["X-TermLink-CSRF"], "fixture-csrf");
    assert.equal(options.headers["X-TermLink-Device"], browserID);
    assert.equal(typeof options.headers["X-TermLink-Signature"], "string");
    assert.equal(options.headers.Authorization, undefined);
    requests.push(path);
    if (path === `/app/pcs/${pcID}/catalog-host`) {
      if (mode === "host denied") return new Response(null, { status: 403 });
      return Response.json({ device_id: pcDeviceID, exchange_public_key: computerKeyB64, key_epoch: "7" });
    }
    assert.equal(path, "/app/relay/ticket");
    ticketIssued = true;
    return new Response(null, { status: 204 });
  });
  class FakeSocket extends EventTarget {
    protocol = "termlink.realtime.v1";
    constructor(url, protocol) {
      super();
      assert.equal(ticketIssued, true);
      assert.equal(url.href, "wss://host.example:9443/app/relay/connect");
      assert.equal(protocol, this.protocol);
      queueMicrotask(() => this.dispatchEvent(new Event("open")));
    }
    send(data) {
      if (typeof data === "string") {
        const hello = JSON.parse(data);
        assert.equal(hello.role, "android");
        assert.ok(hello.capabilities.includes("host_session_catalog_v1"));
        this.reply(JSON.stringify({ type: "welcome", protocol_version: 1, capabilities: hello.capabilities }));
        return;
      }
      this.replyCatalog(data).catch((error) => this.dispatchEvent(new ErrorEvent("error", { error })));
    }
    reply(data) { queueMicrotask(() => this.dispatchEvent(new MessageEvent("message", { data }))); }
    async replyCatalog(frame) {
      const request = decodeWorkspaceEnvelope(frame);
      assert.equal(request.type, 88);
      assert.equal(request.senderID, browserID);
      assert.equal(request.recipientID, pcDeviceID);
      assert.equal(request.sessionID, pcID);
      const base = [computer.privateKey, browserPublicKey, pcDeviceID, browserID, pcID, 7n];
      const requestKey = await deriveWorkspaceSessionKey(...base, 2, request.keyID);
      const plainRequest = decryptWorkspacePayload(requestKey, request);
      assert.deepEqual(Array.from(plainRequest.subarray(0, 2)), [10, 16]);
      const uuidBytes = (value) => Buffer.from(value.replaceAll("-", ""), "hex");
      const len = (tag, bytes) => Buffer.concat([Buffer.from([tag, bytes.length]), bytes]);
      const entry = Buffer.concat([len(10, uuidBytes(terminalID)), len(18, Buffer.from("zsh")),
        len(26, Buffer.from("会话标题 <local>")), len(34, Buffer.from("RUNNING")), Buffer.from([40, 80, 48, 24, 72, mode === "invalid lifecycle" ? 0 : 1])]);
      const plainResponse = Buffer.concat([len(10, plainRequest.subarray(2)), len(18, uuidBytes(pcDeviceID)), Buffer.from([24, 1]), len(34, entry)]);
      const outbound = { ...request, direction: 1, type: 89, senderID: pcDeviceID, recipientID: browserID };
      if (mode === "wrong sequence") outbound.seq++;
      const responseKey = await deriveWorkspaceSessionKey(...base, 1, request.keyID);
      const encrypted = encryptWorkspacePayload(responseKey, outbound, plainResponse);
      if (mode === "tamper") encrypted.ciphertext[0] ^= 1;
      this.reply(encodeWorkspaceEnvelope({ ...outbound, ...encrypted }).buffer);
    }
    close() { closed++; }
  }
  const originalWebSocket = Object.getOwnPropertyDescriptor(globalThis, "WebSocket");
  Object.defineProperty(globalThis, "WebSocket", { value: FakeSocket, configurable: true });
  t.after(() => Object.defineProperty(globalThis, "WebSocket", originalWebSocket));
  return { requests, get closed() { return closed; } };
}

test("browser opens same-port Relay and decrypts an Agent catalog reply", async (t) => {
  const fixture = setFixture(t, "normal");
  const sessions = await loadWorkspaceCatalog(browser, "fixture-csrf", pcID);
  assert.equal(sessions.length, 1);
  assert.equal(sessions[0].sessionID, terminalID);
  assert.equal(sessions[0].title, "会话标题 <local>");
  assert.deepEqual(fixture.requests, [`/app/pcs/${pcID}/catalog-host`, "/app/relay/ticket"]);
  assert.equal(fixture.closed, 1);
});

for (const mode of ["host denied", "wrong sequence", "tamper", "invalid lifecycle"]) {
  test(`catalog rejects ${mode}`, async (t) => {
    const fixture = setFixture(t, mode);
    await assert.rejects(loadWorkspaceCatalog(browser, "fixture-csrf", pcID));
    assert.equal(fixture.closed, mode === "host denied" ? 0 : 1);
  });
}
