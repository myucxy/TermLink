// SPDX-License-Identifier: GPL-3.0-only
import assert from "node:assert/strict";
import { test } from "node:test";
import {
  createWorkspaceAiClient,
  mergeWorkspaceAiSession,
  mountWorkspaceAiView,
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

function installAiFixture(t, responses = {}) {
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
      if (Object.hasOwn(responses, payload.action)) {
        replyObj = await responses[payload.action](payload);
      } else if (payload.action === "catalog") {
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

  return () => closed;
}

test("createWorkspaceAiClient multiplexes E2EE AI_AGENT_REQUEST (92) / AI_AGENT_RESPONSE (93)", async (t) => {
  const closedCount = installAiFixture(t);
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
  assert.equal(closedCount(), 1);
});

// Node runs this suite before the browser dependencies are installed. Keep a
// small element tree so the actual view handlers, parentage and identity run.
class Element {
  constructor(tag) { this.tagName = tag.toUpperCase(); }
  className = "";
  dataset = {};
  children = [];
  listeners = new Map();
  setAttribute(name, value) { this[name] = value; }
  addEventListener(type, listener) { this.listeners.set(type, listener); }
  trigger(type, fields = {}) { return this.listeners.get(type)({ target: Object.assign(this, fields) }); }
  append(...items) {
    for (const child of items) {
      if (child.tagName === "FRAGMENT") this.append(...child.children);
      else {
        this.children.push(child);
        child.parent = this;
      }
    }
  }
  replaceChildren(...items) {
    for (const child of this.children) child.parent = null;
    this.children = [];
    this.append(...items);
  }
  get isConnected() { return this.tagName === "ROOT" || Boolean(this.parent?.isConnected); }
  find(predicate) {
    if (predicate(this)) return this;
    for (const child of this.children) {
      const match = child.find(predicate);
      if (match) return match;
    }
  }
  querySelector(selector) { return this.find((node) => node.className.split(" ").includes(selector.slice(1))); }
  button(text) { return this.find((node) => node.tagName === "BUTTON" && node.textContent === text); }
}

test("AI drawer, references and uploads preserve the reading position, draft and expanded tools", async (t) => {
  const agent = { id: "codex", strategy: "native", status: "available", configuration: { modelListing: true } };
  const session = {
    id: "s1", agentId: agent.id, canControl: true, state: "idle", capabilities: { attachments: true },
    messages: [
      { id: "m1", role: "user", text: "查看示例" },
      { id: "m2", role: "tool", text: "工具详情" },
      { id: "m3", role: "assistant", text: "```js\nconst a = 1;\n```" },
    ],
  };
  const delayed = Promise.withResolvers();
  let featuresCalls = 0;
  installAiFixture(t, {
    catalog: () => ({ agents: [agent], sessions: [session, { ...session, id: "s2", title: "另一个会话" }] }),
    poll: ({ sessionId }) => ({ session: { ...session, id: sessionId } }),
    "agent.features": () => ++featuresCalls === 1 ? delayed.promise : ({
      agentFeatures: { features: [{ label: "MCP", status: "requires_auth", detail: "需要登录" }] },
    }),
    artifacts: () => ({ artifacts: { items: [{ path: "src/main.js" }] } }),
    files: () => ({ directories: { entries: [] } }),
    models: () => ({ models: [{ modelId: "model-1", name: "Model 1", reasoning: { options: [{ value: "high" }] } }] }),
  });
  globalThis.document = {
    createElement: (tag) => new Element(tag),
    createDocumentFragment: () => new Element("fragment"),
    createTextNode: (text) => Object.assign(new Element("text"), { textContent: text }),
  };
  const root = new Element("root");
  const summary = new Element("header");
  const view = mountWorkspaceAiView(root, { device: browser, csrf: "fixture-csrf", pcID, summary, titleEl: new Element("h2") });
  t.after(() => { view.destroy(); delete globalThis.document; });
  await view.ready;
  await root.querySelector(".workspace-ai-session-item").trigger("click");
  const messages = root.querySelector(".workspace-ai-messages");
  const tool = messages.querySelector(".msg-tool");
  const input = root.find((node) => node.tagName === "TEXTAREA");
  messages.scrollTop = 218;
  tool.open = true;
  input.trigger("input", { value: "未发送草稿" });
  assert.ok(messages.querySelector(".msg-user"));
  assert.ok(messages.querySelector(".msg-assistant"));
  assert.match(messages.button("复制").className, /button-xs/);

  const features = root.button("能力/MCP/Skills");
  features.trigger("click");
  await t.waitFor(() => assert.equal(featuresCalls, 1));
  root.button("文件与 Diff").trigger("click");
  await t.waitFor(() => assert.ok(root.button("引用")));
  delayed.resolve({ agentFeatures: { features: [{ label: "过时结果", status: "available" }] } });
  const reference = root.button("引用");
  reference.trigger("click");
  reference.trigger("click");
  const chips = root.querySelector(".workspace-ai-chips");
  assert.equal(chips.children.length, 1);
  await root.find((node) => node.type === "file").trigger("change", {
    files: [{ name: "notes.txt", size: 1, arrayBuffer: async () => Uint8Array.of(42).buffer }],
  });
  assert.equal(chips.children.length, 2);
  assert.equal(root.button("引用"), reference);
  features.trigger("click");
  await t.waitFor(() => assert.ok(root.querySelector(".state-WARNING")));
  assert.equal(root.querySelector(".state-WARNING").textContent, "待授权");
  assert.equal(features["aria-expanded"], "true");
  features.trigger("click");
  assert.equal(root.querySelector(".workspace-ai-drawer").hidden, true);
  assert.equal(root.querySelector(".workspace-ai-messages"), messages);
  assert.equal(messages.scrollTop, 218);
  assert.equal(messages.querySelector(".msg-tool").open, true);
  assert.equal(input.isConnected, true);
  assert.equal(input.value, "未发送草稿");

  root.button("新建 AI 会话").trigger("click");
  await root.button("加载模型列表").trigger("click");
  const option = root.find((node) => node.textContent === "Model 1");
  option.parent.trigger("change", { selectedIndex: 1, value: "0" });
  assert.ok(root.find((node) => node.tagName === "OPTION" && node.value === "high"));
  root.button("返回").trigger("click");
  assert.equal(root.find((node) => node.tagName === "TEXTAREA").value, "未发送草稿");
  await root.find((node) => node.textContent === "另一个会话").parent.trigger("click");
  assert.equal(root.find((node) => node.tagName === "TEXTAREA").value, "");
  assert.equal(root.querySelector(".workspace-ai-chips").children.length, 0);
});
