// SPDX-License-Identifier: GPL-3.0-only
import assert from "node:assert/strict";
import { test } from "node:test";
import {
  createWorkspaceAiClient,
  mergeWorkspaceAiSession,
  parseAiRichBlocks,
  workspaceAiAgentName,
  workspaceAiAgents,
} from "../internal/webportal/assets/workspace-ai.mjs";
import {
  decryptWorkspacePayload,
  deriveWorkspaceSessionKey,
  encryptWorkspacePayload,
} from "../internal/webportal/assets/workspace-crypto.mjs";
import {
  decodeAiResponse,
  decodeWorkspaceEnvelope,
  encodeAiRequest,
  encodeWorkspaceEnvelope,
} from "../internal/webportal/assets/workspace-wire.mjs";

const pcID = "322a3e56-910c-4223-b411-acb93865bd90";
const pcDeviceID = "7b8b7a5d-12b6-49eb-9c69-7655b2cb5d9d";
const browserID = "dfe1ec4d-b2da-4c92-b7d0-4764e791f173";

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

test("exposes all 12 official AI agents and resolves display names", () => {
  assert.deepEqual(
    workspaceAiAgents.map((a) => a.id),
    ["codex", "claude", "zcode", "opencode", "grok", "agy", "gemini", "copilot", "qwen", "kimi", "cursor", "kiro"],
  );
  assert.equal(workspaceAiAgentName("agy"), "Antigravity");
  assert.equal(workspaceAiAgentName("ZCODE"), "ZCode");
  assert.equal(workspaceAiAgentName("unknown", "Custom"), "Custom");
});

test("parseAiRichBlocks splits prose, fenced code blocks, and unclosed streaming fences safely", () => {
  const blocks = parseAiRichBlocks("前言\n```ts\nconst x = 1;\n```\n结尾\n```diff\n+added");
  assert.deepEqual(blocks, [
    { type: "text", content: "前言" },
    { type: "code", lang: "ts", content: "const x = 1;" },
    { type: "text", content: "结尾" },
    { type: "code", lang: "diff", content: "+added" },
  ]);
});

test("merges incremental AI session changes in order and resets on stream change", () => {
  const base = {
    id: "s1",
    streamId: "st1",
    cursor: 2,
    messages: [
      { id: "m1", role: "user", text: "hi" },
      { id: "m2", role: "assistant", text: "hel" },
    ],
  };
  const merged = mergeWorkspaceAiSession(base, {
    id: "s1",
    streamId: "st1",
    cursor: 4,
    messages: [
      { id: "m2", role: "assistant", text: "hello" },
      { id: "m3", role: "assistant", text: "done" },
    ],
  });
  assert.deepEqual(merged.messages.map((m) => [m.id, m.text]), [
    ["m1", "hi"],
    ["m2", "hello"],
    ["m3", "done"],
  ]);

  const reset = mergeWorkspaceAiSession(merged, {
    id: "s1",
    streamId: "st2",
    cursor: 1,
    messages: [{ id: "m9", role: "assistant", text: "fresh" }],
  });
  assert.deepEqual(reset.messages.map((m) => m.id), ["m9"]);
});

test("createWorkspaceAiClient multiplexes E2EE AI_AGENT_REQUEST (92) / AI_AGENT_RESPONSE (93)", async (t) => {
  let closed = 0;
  t.mock.method(globalThis, "fetch", async (path) => {
    if (path === `/app/pcs/${pcID}/catalog-host`) {
      return Response.json({ device_id: pcDeviceID, exchange_public_key: computerKeyB64, key_epoch: "7" });
    }
    assert.equal(path, "/app/relay/ticket");
    return new Response(null, { status: 204 });
  });

  class FakeAiSocket extends EventTarget {
    static OPEN = 1;
    static CLOSED = 3;
    protocol = "termlink.realtime.v1";
    readyState = 1;
    constructor() {
      super();
      queueMicrotask(() => this.dispatchEvent(new Event("open")));
    }
    send(data) {
      if (typeof data === "string") {
        const hello = JSON.parse(data);
        assert.ok(hello.capabilities.includes("ai_agent_v1"));
        queueMicrotask(() => this.dispatchEvent(new MessageEvent("message", {
          data: JSON.stringify({ type: "welcome", protocol_version: 1, capabilities: hello.capabilities }),
        })));
        return;
      }
      this.handleFrame(data).catch((error) => this.dispatchEvent(new ErrorEvent("error", { error })));
    }
    async handleFrame(frame) {
      const env = decodeWorkspaceEnvelope(frame);
      assert.equal(env.type, 92);
      assert.equal(env.sessionID, pcID);
      const base = [computer.privateKey, browserPublicKey, pcDeviceID, browserID, pcID, 7n];
      const reqKey = await deriveWorkspaceSessionKey(...base, 2, env.keyID);
      const plain = decryptWorkspacePayload(reqKey, env);
      const decoded = decodeAiResponse(plain);
      const payload = JSON.parse(decoded.json);
      let replyObj;
      if (payload.action === "catalog") {
        replyObj = {
          hostId: "host-1",
          agents: workspaceAiAgents.map((a) => ({ id: a.id, name: a.name, status: "available" })),
          sessions: [],
        };
      } else if (payload.action === "models") {
        replyObj = {
          agentId: payload.agentId,
          models: [{ id: "glm-5", displayName: "GLM-5" }],
        };
      } else if (payload.action === "control") {
        replyObj = { session: { id: payload.sessionId, canControl: true, controlVersion: payload.controlVersion + 1 } };
      } else if (payload.action === "attachment.begin") {
        replyObj = { attachmentId: payload.attachmentId };
      } else if (payload.action === "attachment.chunk") {
        assert.equal(typeof payload.data, "string");
        assert.equal(payload.dataBase64, undefined);
        replyObj = { ok: true };
      } else if (payload.action === "attachment.commit") {
        replyObj = { attachmentId: payload.attachmentId };
      } else if (payload.action === "native-history") {
        assert.equal(payload.text, "30");
        assert.equal(payload.cursor, undefined);
        replyObj = { nativeHistory: { sessions: [], nextCursor: "", truncated: false } };
      } else {
        replyObj = { error: "UNEXPECTED" };
      }
      const replyPlain = encodeAiRequest(decoded.requestID, JSON.stringify(replyObj));
      const outbound = { ...env, type: 93, direction: 1, senderID: pcDeviceID, recipientID: browserID };
      const respKey = await deriveWorkspaceSessionKey(...base, 1, env.keyID);
      const sealed = encryptWorkspacePayload(respKey, outbound, replyPlain);
      queueMicrotask(() => this.dispatchEvent(new MessageEvent("message", {
        data: encodeWorkspaceEnvelope({ ...outbound, ...sealed }).buffer,
      })));
    }
    close() {
      this.readyState = 3;
      closed += 1;
    }
  }

  const originalWebSocket = Object.getOwnPropertyDescriptor(globalThis, "WebSocket");
  Object.defineProperty(globalThis, "WebSocket", { value: FakeAiSocket, configurable: true });
  t.after(() => Object.defineProperty(globalThis, "WebSocket", originalWebSocket));

  const client = await createWorkspaceAiClient(browser, "fixture-csrf", pcID);
  const [cat, mods] = await Promise.all([client.catalog(), client.models("zcode")]);
  assert.equal(cat.agents.length, 12);
  assert.equal(cat.hostId, "host-1");
  assert.equal(mods.agentId, "zcode");
  assert.equal(mods.models[0].id, "glm-5");
  const taken = await client.takeControl("s1", 2);
  assert.equal(taken.session.canControl, true);
  const file = {
    name: "notes.txt",
    type: "text/plain",
    size: 5,
    async arrayBuffer() { return new TextEncoder().encode("hello").buffer; },
  };
  const uploaded = await client.uploadAttachment("s1", 3, file);
  assert.equal(uploaded.name, "notes.txt");
  assert.equal(uploaded.size, 5);
  await assert.rejects(
    client.uploadAttachment("s1", 3, { ...file, size: 21 * 1024 * 1024 }),
    /20 MiB/,
  );
  const hist = await client.nativeHistory("zcode", "30");
  assert.deepEqual(hist.nativeHistory.sessions, []);
  client.close();
  assert.equal(closed, 1);
});
