// SPDX-License-Identifier: GPL-3.0-only
import { deriveWorkspaceSessionKey, encryptWorkspacePayload, decryptWorkspacePayload } from "./workspace-crypto.mjs?v=1";
import { loadWorkspaceTerminalHost, workspaceRelayHello, workspaceRelayProtocol, workspaceRelayRequest, workspaceRelaySocket } from "./workspace-relay.mjs?v=3";
import { decodeAiResponse, decodeWorkspaceEnvelope, encodeAiRequest, encodeWorkspaceEnvelope } from "./workspace-wire.mjs?v=2";

const aiCapability = "ai_agent_v1";
const maxFrameBytes = 1 << 20;
const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const encoder = new TextEncoder();

export const workspaceAiAgents = [
  { id: "codex", name: "Codex", protocol: "codex" },
  { id: "claude", name: "Claude Code", protocol: "claude" },
  { id: "zcode", name: "ZCode", protocol: "zcode" },
  { id: "opencode", name: "OpenCode", protocol: "acp" },
  { id: "grok", name: "Grok Build", protocol: "acp" },
  { id: "agy", name: "Antigravity", protocol: "acp" },
  { id: "gemini", name: "Gemini CLI", protocol: "acp" },
  { id: "copilot", name: "GitHub Copilot", protocol: "acp" },
  { id: "qwen", name: "Qwen Code", protocol: "acp" },
  { id: "kimi", name: "Kimi CLI", protocol: "acp" },
  { id: "cursor", name: "Cursor Agent", protocol: "acp" },
  { id: "kiro", name: "Kiro CLI", protocol: "acp" },
];

const agentNameMap = new Map(workspaceAiAgents.map((a) => [a.id, a.name]));
export function workspaceAiAgentName(id, fallback = "") {
  return agentNameMap.get(String(id || "").toLowerCase()) || fallback || id || "AI Agent";
}

const statusLabels = {
  available: "可用",
  detected: "已检测到",
  missing: "未安装",
  incompatible: "版本不兼容",
  runtime_missing: "缺少运行时",
  probe_failed: "检测失败",
  desktop_only: "仅桌面应用",
};

const sessionStateLabels = {
  starting: "启动中",
  idle: "空闲",
  running: "执行中",
  interrupted: "已中断",
  suspended: "已挂起",
  exited: "已结束",
};

function toHex(buffer) {
  return Array.from(new Uint8Array(buffer), (b) => b.toString(16).padStart(2, "0")).join("");
}

function bytesToBase64(bytes) {
  let binary = "";
  const step = 0x8000;
  for (let i = 0; i < bytes.length; i += step) {
    binary += String.fromCharCode(...bytes.subarray(i, i + step));
  }
  return btoa(binary);
}

/**
 * Persistent E2EE Relay client for the AI_AGENT_REQUEST (92) / AI_AGENT_RESPONSE (93) lane.
 * Multiplexes concurrent watch/poll/mutate requests over one authenticated browser socket.
 */
export async function createWorkspaceAiClient(device, csrf, pcID, { signal, onClose, onReconnect, mux = null } = {}) {
  if (!uuidPattern.test(pcID)) throw new Error("电脑标识无效。");
  const deadline = AbortSignal.timeout(12000);
  const setupSignal = signal ? AbortSignal.any([signal, deadline]) : deadline;
  const host = await loadWorkspaceTerminalHost(device, csrf, pcID, setupSignal);
  const { keyID } = host;
  const keyArgs = [device.exchange.privateKey, host.publicKey, host.deviceID, device.id, pcID, host.epoch];
  let outbound, inbound;
  try {
    outbound = await deriveWorkspaceSessionKey(...keyArgs, 2, keyID);
    inbound = await deriveWorkspaceSessionKey(...keyArgs, 1, keyID);
  } catch (err) {
    outbound?.fill(0);
    inbound?.fill(0);
    throw err;
  }

  let socket;
  let unsubscribeMux = () => {};
  let hostId = "";
  let nextSeq = BigInt(Date.now()) << 10n;
  let closed = false;
  const pending = new Map();

  function cleanupKeys() {
    outbound.fill(0);
    inbound.fill(0);
  }

  function rejectPending(reason) {
    for (const item of pending.values()) item.reject(reason);
    pending.clear();
  }

  function closeAll(reason) {
    if (closed) return;
    closed = true;
    signal?.removeEventListener("abort", onAbort);
    unsubscribeMux();
    rejectPending(reason || new Error("AI 加密通道已关闭。"));
    try { socket?.close(); } catch { /* ignore */ }
    cleanupKeys();
    onClose?.(reason);
  }
  const onAbort = () => closeAll(signal?.reason || new Error("已取消连接。"));
  signal?.addEventListener("abort", onAbort, { once: true });

  async function handleInboundEnvelope(response) {
    if (closed) return;
    try {
      if (response.type !== 93 || response.direction !== 1 || response.sessionID !== pcID ||
          response.senderID !== host.deviceID || response.recipientID !== device.id || response.seq === 0n || response.ack !== 0n ||
          response.keyID.length !== keyID.length || response.keyID.some((v, i) => v !== keyID[i])) {
        return;
      }
      const plain = await decryptWorkspacePayload(inbound, response);
      let decoded;
      try { decoded = decodeAiResponse(plain); } finally { plain.fill(0); }
      const wait = pending.get(decoded.requestID);
      if (!wait) return;
      pending.delete(decoded.requestID);
      let parsed;
      try { parsed = JSON.parse(decoded.json); } catch {
        wait.reject(new Error("主机返回了无效的 AI 响应。"));
        return;
      }
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        wait.reject(new Error("主机返回了无效的 AI 响应。"));
        return;
      }
      if (typeof parsed.hostId === "string" && parsed.hostId) hostId = parsed.hostId;
      wait.resolve(parsed);
    } catch {
      /* Ignore malformed/unmatched frames to keep multiplexed lane healthy. */
    }
  }

  try {
    if (mux) {
      const caps = await mux.ensureConnected(setupSignal);
      if (!caps.has(aiCapability)) {
        throw new Error("当前服务器未对浏览器启用 AI 工作区能力。");
      }
      unsubscribeMux = mux.subscribe({
        onFrame(envelope) {
          handleInboundEnvelope(envelope);
        },
        onDisconnect(err) {
          rejectPending(err || new Error("共享 Relay 连接已中断，正在重连…"));
        },
        onReconnect() {
          onReconnect?.();
        },
      });
    } else {
      const ticket = await workspaceRelayRequest(device, csrf, "/app/relay/ticket", setupSignal);
      if (ticket.status !== 204) throw new Error("浏览器设备的 Relay 授权已失效，请刷新后重试。");
      setupSignal.throwIfAborted();
      socket = workspaceRelaySocket();
      await new Promise((resolve, reject) => {
        let settled = false;
        const done = (err) => {
          if (settled) return;
          settled = true;
          setupSignal.removeEventListener("abort", abortHandshake);
          if (err) reject(err);
          else resolve();
        };
        const abortHandshake = () => done(new Error("连接主机 AI 服务超时，请检查电脑是否在线。"));
        socket.addEventListener("open", () => {
          if (socket.protocol !== workspaceRelayProtocol) { done(new Error("Relay 协议版本不受支持。")); return; }
          socket.send(JSON.stringify({
            ...workspaceRelayHello,
            capabilities: [...workspaceRelayHello.capabilities, aiCapability],
          }));
        });
        socket.addEventListener("error", () => done(new Error("无法建立加密 Relay 连接。")));
        socket.addEventListener("close", () => {
          if (!settled) done(new Error("主机或 Relay 已离线。"));
          else closeAll(new Error("主机 AI 连接已断开。"));
        });
        socket.addEventListener("message", async ({ data }) => {
          if (!settled) {
            try {
              if (typeof data !== "string" || data.length > 16384) throw new Error("Relay 握手响应无效。");
              const welcome = JSON.parse(data);
              if (welcome.type !== "welcome" || welcome.protocol_version !== 1 || !Array.isArray(welcome.capabilities) ||
                  !welcome.capabilities.includes(aiCapability)) {
                throw new Error("当前服务器未对浏览器启用 AI 工作区能力。");
              }
              done();
            } catch (err) {
              done(err);
            }
            return;
          }
          if (closed || !(data instanceof ArrayBuffer) || data.byteLength > maxFrameBytes) return;
          try {
            await handleInboundEnvelope(decodeWorkspaceEnvelope(new Uint8Array(data)));
          } catch { /* ignore */ }
        });
        if (setupSignal.aborted) abortHandshake();
        else setupSignal.addEventListener("abort", abortHandshake, { once: true });
      });
    }
  } catch (err) {
    closeAll(err);
    throw err;
  }

  async function request(body, { timeoutMs = 25000, requestSignal } = {}) {
    if (requestSignal?.aborted) throw requestSignal.reason || new Error("请求已取消。");
    if (closed) throw new Error("AI 加密通道已关闭，请重新打开工作区。");
    if (mux) {
      if (!mux.isOpen()) await mux.ensureConnected(requestSignal);
    } else if (!socket || socket.readyState !== WebSocket.OPEN) {
      throw new Error("AI 加密通道已断开，请重新打开工作区。");
    }
    const requestID = crypto.randomUUID();
    const payloadObj = hostId && !body.hostId ? { hostId, ...body } : { ...body };
    const json = JSON.stringify(payloadObj);
    let seq;
    if (mux) {
      seq = mux.nextSequence(pcID);
    } else {
      const nowSeq = BigInt(Date.now()) << 10n;
      nextSeq = nowSeq > nextSeq ? nowSeq : nextSeq + 1n;
      seq = nextSeq;
    }
    const envelope = {
      type: 92, direction: 2, sessionID: pcID, senderID: device.id, recipientID: host.deviceID,
      seq, ack: 0n, sentAt: BigInt(Date.now()), keyID,
    };
    const rawPayload = encodeAiRequest(requestID, json);
    let frame;
    try {
      const sealed = encryptWorkspacePayload(outbound, envelope, rawPayload);
      frame = encodeWorkspaceEnvelope({ ...envelope, ...sealed });
    } finally {
      rawPayload.fill(0);
    }
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        pending.delete(requestID);
        reject(new Error("主机 AI 响应超时。"));
      }, timeoutMs);
      const onReqAbort = () => {
        clearTimeout(timer);
        pending.delete(requestID);
        reject(requestSignal?.reason || new Error("请求已取消。"));
      };
      requestSignal?.addEventListener("abort", onReqAbort, { once: true });
      pending.set(requestID, {
        resolve(value) {
          clearTimeout(timer);
          requestSignal?.removeEventListener("abort", onReqAbort);
          resolve(value);
        },
        reject(err) {
          clearTimeout(timer);
          requestSignal?.removeEventListener("abort", onReqAbort);
          reject(err);
        },
      });
      try {
        if (mux) mux.send(frame);
        else socket.send(frame);
      } catch (err) {
        clearTimeout(timer);
        requestSignal?.removeEventListener("abort", onReqAbort);
        pending.delete(requestID);
        reject(err);
      }
    });
  }

  function mutate(action, fields = {}, opts = {}) {
    return request({ action, operationId: crypto.randomUUID(), ...fields }, opts);
  }

  return {
    get hostId() { return hostId; },
    get closed() { return closed; },
    request,
    catalog: (opts) => request({ action: "catalog" }, opts),
    poll: (sessionId, opts) => request({ action: "poll", sessionId }, opts),
    changes: (sessionId, streamId, cursor, opts) => request({ action: "changes", sessionId, streamId, cursor }, opts),
    watch: (sessionId, streamId, cursor, opts) => request({ action: "watch", sessionId, streamId, cursor }, { timeoutMs: 35000, ...opts }),
    renew: (sessionId, controlVersion, opts) => request({ action: "renew", sessionId, controlVersion }, opts),
    models: (agentId, sessionId = "", opts) => request({ action: "models", agentId, sessionId }, opts),
    nativeHistory: (agentId, cursor = "", opts) => request({ action: "native-history", agentId, text: cursor }, opts),
    agentFeatures: (sessionId, opts) => request({ action: "agent.features", sessionId }, opts),
    directories: (directory = "", offset = 0, opts) => request({ action: "directories", directory, offset }, opts),
    files: (directory = "", offset = 0, opts) => request({ action: "files", directory, offset }, opts),
    artifacts: (sessionId, text = "", opts) => request({ action: "artifacts", sessionId, text }, opts),
    readArtifact: (sessionId, requestId, offset = 0, cursor = "", opts) => request({ action: "artifact.read", sessionId, requestId, offset, cursor }, opts),
    readDiff: (sessionId, offset = 0, text = "", opts) => request({ action: "diff.read", sessionId, offset, text }, opts),
    create: (params, opts) => mutate("create", params, { timeoutMs: 35000, ...opts }),
    send: (sessionId, controlVersion, { text = "", attachmentIds = [], fileReferences = [] }, opts) =>
      mutate("send", { sessionId, controlVersion, text, attachmentIds, fileReferences }, opts),
    takeControl: (sessionId, controlVersion, opts) => mutate("control", { sessionId, controlVersion }, opts),
    interrupt: (sessionId, controlVersion, opts) => mutate("interrupt", { sessionId, controlVersion }, opts),
    end: (sessionId, controlVersion, opts) => mutate("end", { sessionId, controlVersion }, opts),
    forget: (sessionId, controlVersion, opts) => mutate("forget", { sessionId, controlVersion }, opts),
    resume: (sessionId, controlVersion, opts) => mutate("resume", { sessionId, controlVersion }, { timeoutMs: 35000, ...opts }),
    fork: (sessionId, controlVersion, opts) => mutate("fork", { sessionId, controlVersion }, { timeoutMs: 35000, ...opts }),
    answer: (sessionId, controlVersion, requestId, decision, answers = null, opts) =>
      mutate("answer", { sessionId, controlVersion, requestId, decision, ...(answers ? { answers } : {}) }, opts),
    configure: (sessionId, controlVersion, expectedSettingsVersion, fields, opts) =>
      mutate("configure", { sessionId, controlVersion, expectedSettingsVersion, ...fields }, opts),
    importNative: (agentId, requestId, opts) => mutate("import-native", { agentId, requestId }, { timeoutMs: 35000, ...opts }),
    async uploadAttachment(sessionId, controlVersion, file, { chunkBytes = 24 * 1024, maxBytes = 20 * 1024 * 1024, requestSignal } = {}) {
      const hardMax = 20 * 1024 * 1024;
      const limit = Number.isInteger(maxBytes) && maxBytes > 0 ? Math.min(maxBytes, hardMax) : hardMax;
      if (file.size > limit) throw new Error(`附件超过 ${Math.floor(limit / (1024 * 1024))} MiB 浏览器上传上限。`);
      if (requestSignal?.aborted) throw requestSignal.reason || new Error("上传已取消。");
      const buffer = new Uint8Array(await file.arrayBuffer());
      if (requestSignal?.aborted) throw requestSignal.reason || new Error("上传已取消。");
      if (buffer.byteLength > limit) throw new Error(`附件超过 ${Math.floor(limit / (1024 * 1024))} MiB 浏览器上传上限。`);
      const sha256 = toHex(await crypto.subtle.digest("SHA-256", buffer));
      if (requestSignal?.aborted) throw requestSignal.reason || new Error("上传已取消。");
      const attachmentId = crypto.randomUUID();
      const mime = file.type || "application/octet-stream";
      const begin = await request({
        action: "attachment.begin", sessionId, controlVersion, attachmentId,
        fileName: file.name.slice(0, 180), mime: mime.slice(0, 120), size: buffer.byteLength, sha256,
      }, { requestSignal });
      if (begin.error) throw new Error(`上传初始化失败（${begin.error}）。`);
      const step = Math.max(4096, Math.min(chunkBytes, 24 * 1024));
      for (let offset = 0; offset < buffer.byteLength; offset += step) {
        if (requestSignal?.aborted) throw requestSignal.reason || new Error("上传已取消。");
        const chunk = buffer.subarray(offset, offset + step);
        const res = await request({
          action: "attachment.chunk", sessionId, controlVersion, attachmentId,
          offset, data: bytesToBase64(chunk),
        }, { requestSignal });
        if (res.error) throw new Error(`上传分块失败（${res.error}）。`);
      }
      if (requestSignal?.aborted) throw requestSignal.reason || new Error("上传已取消。");
      const commit = await request({ action: "attachment.commit", sessionId, controlVersion, attachmentId }, { requestSignal });
      if (commit.error) throw new Error(`上传校验失败（${commit.error}）。`);
      return { id: attachmentId, name: file.name, size: buffer.byteLength, mime };
    },
    close: () => closeAll(new Error("用户关闭了 AI 工作区。")),
  };
}

/**
 * Splits Markdown-like AI message text into safe prose and fenced code blocks
 * without using innerHTML or HTML parsing.
 */
export function parseAiRichBlocks(text) {
  const source = String(text || "");
  if (!source) return [];
  const blocks = [];
  const lines = source.split("\n");
  let prose = [];
  let inFence = false;
  let fenceLang = "";
  let fenceLines = [];

  const flushProse = () => {
    if (!prose.length) return;
    blocks.push({ type: "text", content: prose.join("\n") });
    prose = [];
  };

  for (const line of lines) {
    const match = /^```([a-zA-Z0-9_+#.-]{0,24})\s*$/.exec(line);
    if (match) {
      if (!inFence) {
        flushProse();
        inFence = true;
        fenceLang = match[1].toLowerCase();
        fenceLines = [];
      } else {
        blocks.push({ type: "code", lang: fenceLang, content: fenceLines.join("\n") });
        inFence = false;
        fenceLang = "";
        fenceLines = [];
      }
      continue;
    }
    if (inFence) fenceLines.push(line);
    else prose.push(line);
  }
  if (inFence) blocks.push({ type: "code", lang: fenceLang, content: fenceLines.join("\n") });
  flushProse();
  return blocks;
}

function renderInlineCodeNodes(text) {
  const fragment = document.createDocumentFragment();
  const parts = String(text || "").split(/(`[^`\n]{1,160}`)/g);
  for (const part of parts) {
    if (part.length >= 2 && part.startsWith("`") && part.endsWith("`")) {
      fragment.append(el("code", { class: "workspace-ai-inline-code", text: part.slice(1, -1) }));
    } else if (part) {
      fragment.append(document.createTextNode(part));
    }
  }
  return fragment;
}

function renderDiffLines(diffText) {
  const pre = el("pre", { class: "workspace-ai-preview workspace-ai-diff" });
  const lines = String(diffText || "").split("\n");
  for (const [idx, line] of lines.entries()) {
    if (idx) pre.append("\n");
    const cls = line.startsWith("+") && !line.startsWith("+++")
      ? "workspace-ai-diff-add"
      : line.startsWith("-") && !line.startsWith("---")
        ? "workspace-ai-diff-del"
        : line.startsWith("@@")
          ? "workspace-ai-diff-hunk"
          : "";
    pre.append(cls ? el("span", { class: cls, text: line }) : document.createTextNode(line));
  }
  return pre;
}

function renderAiRichContent(text) {
  const wrap = el("div", { class: "workspace-ai-rich" });
  for (const block of parseAiRichBlocks(text)) {
    if (block.type === "code") {
      const copyBtn = el("button", {
        type: "button", class: "button button-quiet button-xs", text: "复制",
        async onClick() {
          try {
            await navigator.clipboard.writeText(block.content);
            copyBtn.textContent = "已复制";
            setTimeout(() => { copyBtn.textContent = "复制"; }, 1500);
          } catch { copyBtn.textContent = "复制失败"; }
        },
      });
      const body = block.lang === "diff"
        ? renderDiffLines(block.content)
        : el("pre", { text: block.content });
      wrap.append(el("div", { class: "workspace-ai-code" }, [
        el("div", { class: "workspace-ai-code-head" }, [
          el("span", { text: block.lang || "code" }),
          copyBtn,
        ]),
        body,
      ]));
    } else {
      const p = el("div", { class: "workspace-ai-prose" });
      p.append(renderInlineCodeNodes(block.content));
      wrap.append(p);
    }
  }
  return wrap;
}

/**
 * Merges an incremental changes/watch response into a local session snapshot.
 */
export function mergeWorkspaceAiSession(previous, incoming) {
  if (!incoming) return previous;
  if (!previous || incoming.reset || previous.id !== incoming.id || previous.streamId !== incoming.streamId) {
    return incoming;
  }
  const byId = new Map((previous.messages || []).map((m) => [m.id, m]));
  const order = (previous.messages || []).map((m) => m.id);
  for (const msg of incoming.messages || []) {
    if (!byId.has(msg.id)) order.push(msg.id);
    byId.set(msg.id, msg);
  }
  return { ...incoming, messages: order.map((id) => byId.get(id)).filter(Boolean) };
}

function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === undefined || v === null || v === false) continue;
    if (k === "class") node.className = v;
    else if (k === "text") node.textContent = String(v);
    else if (k.startsWith("on") && typeof v === "function") node.addEventListener(k.slice(2).toLowerCase(), v);
    else if (v === true) node.setAttribute(k, "");
    else node.setAttribute(k, String(v));
  }
  for (const child of Array.isArray(children) ? children : [children]) {
    if (child === undefined || child === null || child === false) continue;
    node.append(typeof child === "string" ? document.createTextNode(child) : child);
  }
  return node;
}

const featureStates = new Map([
  ["available", ["可用", "state-ACTIVE"]],
  ["requires_auth", ["待授权", "state-WARNING"]],
  ["unsupported", ["不支持", ""]],
  ["not-reported", ["未报告", ""]],
  ["error", ["错误", "state-ERROR"]],
  ["failed", ["失败", "state-ERROR"]],
]);

function buildFeatureRow(item) {
  const [label, tone] = featureStates.get(item.status) || [item.status || "未知", ""];
  return el("li", { class: "workspace-ai-feature" }, [
    el("strong", { text: item.label || item.name }),
    el("span", { class: `portal-state ${tone}`, text: label }),
    item.detail ? el("p", { class: "portal-muted", text: item.detail }) : null,
  ]);
}

/**
 * Mounts the full 12-Agent interactive AI Workspace inside any host container (tab panel or dialog).
 * Returns a controller handle `{ destroy(), focus() }` that tears down the E2EE Relay connection cleanly.
 */
export function mountWorkspaceAiView(root, { statusEl, titleEl, summary, toggleSessions, device, csrf, pcID, computerName, onStateChange, mux = null } = {}) {
  const controller = new AbortController();
  const { signal } = controller;
  let client = null;
  let catalog = null;
  let activeSessionId = "";
  let activeSession = null;
  let cachedModels = new Map();
  let pendingAttachments = [];
  let pendingFileRefs = [];
  let syncAbort = null;
  let renewTimer = null;
  let rightDrawerTab = "";
  let draftText = "";
  let liveView = null;

  if (titleEl) titleEl.textContent = `AI 工作区 · ${computerName}`;
  if (statusEl) statusEl.textContent = "正在通过端到端加密 Relay 连接主机 AI 服务…";
  root.replaceChildren();
  onStateChange?.("connecting");

  function setStatus(msg, state) {
    if (!signal.aborted) {
      if (statusEl) {
        statusEl.textContent = msg;
        if (state) statusEl.dataset.state = state;
      }
      if (state) onStateChange?.(state, msg);
    }
  }

  function stopSync() {
    syncAbort?.abort();
    syncAbort = null;
    clearInterval(renewTimer);
    renewTimer = null;
  }

  function destroy() {
    if (signal.aborted) return;
    stopSync();
    controller.abort();
    client?.close();
    client = null;
    root.replaceChildren();
  }

  function abortableDelay(ms, abortSignal) {
    if (abortSignal?.aborted) return Promise.resolve(false);
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        abortSignal?.removeEventListener("abort", onAbort);
        resolve(true);
      }, ms);
      const onAbort = () => {
        clearTimeout(timer);
        resolve(false);
      };
      abortSignal?.addEventListener("abort", onAbort, { once: true });
    });
  }

  let selectGeneration = 0;
  let lastCatalogHostId = "";
  let viewMode = "conversation";
  let sendingSessionId = "";

  function isCurrentSession(sessionId, gen) {
    return gen === selectGeneration && activeSessionId === sessionId && !signal.aborted;
  }

  function applySessionUpdate(sessionId, gen, incoming, { livePatch = false } = {}) {
    if (!isCurrentSession(sessionId, gen) || !incoming || incoming.id !== sessionId) return false;
    activeSession = mergeWorkspaceAiSession(activeSession, incoming);
    if (viewMode !== "conversation") return true;
    if (livePatch) patchConversationLive();
    else renderConversationOnly();
    return true;
  }

  async function refreshCatalog() {
    const res = await client.catalog({ requestSignal: signal });
    if (res.error) throw new Error(`读取 AI 目录失败（${res.error}）。`);
    if (res.hostId && lastCatalogHostId && res.hostId !== lastCatalogHostId) {
      cachedModels.clear();
    }
    if (res.hostId) lastCatalogHostId = res.hostId;
    catalog = res;
    viewMode = "conversation";
    if (activeSessionId) {
      const still = (catalog.sessions || []).find((s) => s.id === activeSessionId);
      if (!still) { activeSessionId = ""; activeSession = null; draftText = ""; stopSync(); }
    }
    render();
  }

  async function selectSession(sessionId) {
    stopSync();
    viewMode = "conversation";
    const mySelectGen = ++selectGeneration;
    if (activeSessionId !== sessionId) draftText = "";
    activeSessionId = sessionId;
    activeSession = null;
    if (liveView) {
      if (liveView.drawer) liveView.drawer.hidden = true;
      if (liveView.input) liveView.input.disabled = true;
      if (liveView.sendBtn) liveView.sendBtn.disabled = true;
      if (liveView.attachBtn) liveView.attachBtn.hidden = true;
      liveView = null;
    }
    pendingAttachments = [];
    pendingFileRefs = [];
    rightDrawerTab = "";
    setStatus("正在读取会话内容…");
    const res = await client.poll(sessionId, { requestSignal: signal });
    if (mySelectGen !== selectGeneration || activeSessionId !== sessionId || signal.aborted) return;
    if (res.error) { setStatus(`读取会话失败（${res.error}）。`); return; }
    activeSession = res.session;
    setStatus(computerName ? `已连接 · ${computerName}` : "已连接");
    toggleSessions?.(false);
    render();
    startSyncLoop(sessionId);
  }

  function startSyncLoop(sessionId) {
    stopSync();
    const localAbort = new AbortController();
    syncAbort = localAbort;
    const loopSignal = AbortSignal.any([signal, localAbort.signal]);
    let lastRenewAt = Date.now();

    renewTimer = setInterval(async () => {
      if (loopSignal.aborted || !activeSession || activeSession.id !== sessionId || !activeSession.canControl) return;
      if (Date.now() - lastRenewAt < 40000) return;
      lastRenewAt = Date.now();
      try { await client.renew(sessionId, activeSession.controlVersion, { requestSignal: loopSignal }); } catch { /* next sync recovers */ }
    }, 15000);

    (async () => {
      while (!loopSignal.aborted && activeSessionId === sessionId) {
        try {
          const canWatch = Boolean(activeSession?.capabilities?.watch);
          const streamId = activeSession?.streamId || "";
          const cursor = activeSession?.cursor || "";
          let res;
          if (canWatch && streamId && cursor) {
            res = await client.watch(sessionId, streamId, cursor, { requestSignal: loopSignal });
          } else {
            const ok = await abortableDelay(1200, loopSignal);
            if (!ok || loopSignal.aborted || activeSessionId !== sessionId) break;
            res = await client.poll(sessionId, { requestSignal: loopSignal });
          }
          if (loopSignal.aborted || activeSessionId !== sessionId) break;
          if (res?.session) {
            activeSession = mergeWorkspaceAiSession(activeSession, res.session);
            patchConversationLive();
          }
          if (!canWatch) {
            const ok = await abortableDelay(900, loopSignal);
            if (!ok) break;
          }
        } catch {
          if (loopSignal.aborted) break;
          const ok = await abortableDelay(1500, loopSignal);
          if (!ok) break;
        }
      }
    })();
  }

  async function openCreateModal() {
    const available = (catalog?.agents || []).filter((a) => a.status === "available" && a.strategy === "native");
    if (!available.length) {
      setStatus("主机暂无可用的原生 AI Agent，请先在电脑端安装并刷新。");
      return;
    }
    viewMode = "create";
    liveView = null;
    summary?.replaceChildren(titleEl);
    toggleSessions?.(false);
    let chosenAgent = available[0];
    let dirMode = "managed";
    let customDir = "";
    let chosenMode = chosenAgent.configuration?.permissionModes?.[0]?.id || "ask";
    let confirmedMode = "";
    let manualModel = false;
    let chosenModel = "";
    let chosenProvider = "";
    let chosenEffort = "";

    const body = el("div", { class: "workspace-ai-form" });
    const renderForm = () => {
      body.replaceChildren();
      const modes = chosenAgent.configuration?.permissionModes || [{ id: "ask", label: "默认审批", description: "" }];
      if (!modes.some((m) => m.id === chosenMode)) chosenMode = modes[0]?.id || "ask";
      const activeModeObj = modes.find((m) => m.id === chosenMode);

      const agentSelect = el("select", {
        onChange(e) {
          chosenAgent = available.find((a) => a.id === e.target.value) || available[0];
          manualModel = false;
          chosenModel = chosenProvider = chosenEffort = "";
          chosenMode = chosenAgent.configuration?.permissionModes?.[0]?.id || "ask";
          confirmedMode = "";
          renderForm();
        },
      }, available.map((a) => el("option", { value: a.id, selected: a.id === chosenAgent.id, text: `${workspaceAiAgentName(a.id, a.name)}${a.version ? ` (${a.version})` : ""}` })));

      const modeSelect = el("select", {
        onChange(e) { chosenMode = e.target.value; confirmedMode = ""; renderForm(); },
      }, modes.map((m) => el("option", { value: m.id, selected: m.id === chosenMode, text: m.label || m.id })));

      const dirModeSelect = el("select", {
        onChange(e) { dirMode = e.target.value; renderForm(); },
      }, [
        el("option", { value: "managed", selected: dirMode === "managed", text: "托管隔离工作区（推荐）" }),
        el("option", { value: "custom", selected: dirMode === "custom", text: "选择电脑已有目录" }),
      ]);

      body.append(
        el("label", {}, ["AI Agent：", agentSelect]),
        el("label", {}, ["工作目录：", dirModeSelect]),
      );

      if (dirMode === "custom") {
        const dirInput = el("input", { type: "text", value: customDir, placeholder: "输入或浏览电脑目录路径", onInput(e) { customDir = e.target.value; } });
        const browseBtn = el("button", {
          type: "button", class: "button button-quiet", text: "浏览电脑目录",
          async onClick() {
            const picked = await pickRemoteDirectory(customDir);
            if (picked) { customDir = picked; renderForm(); }
          },
        });
        body.append(el("div", { class: "workspace-ai-row" }, [dirInput, browseBtn]));
      }

      body.append(el("label", {}, ["权限模式：", modeSelect]));
      if (activeModeObj?.description) body.append(el("p", { class: "portal-muted", text: activeModeObj.description }));
      if (activeModeObj?.requiresConfirmation) {
        const chk = el("input", {
          type: "checkbox", checked: confirmedMode === chosenMode,
          onChange(e) { confirmedMode = e.target.checked ? chosenMode : ""; },
        });
        body.append(el("label", { class: "workspace-ai-confirm" }, [chk, ` 我确认在此会话启用「${activeModeObj.label || chosenMode}」权限`]));
      }

      const models = cachedModels.get(chosenAgent.id) || [];
      const selected = models.find((m) => chosenModel
        ? m.modelId === chosenModel && (m.providerId || "") === chosenProvider : m.isDefault);
      const custom = manualModel || Boolean(chosenModel && !selected);
      const modelInput = el("input", {
        type: "text", value: chosenModel, placeholder: "留空使用 Agent 默认模型",
        onInput(e) { chosenModel = e.target.value.trim(); manualModel = Boolean(chosenModel); },
      });
      const modelSelect = el("select", {
        onChange(e) {
          const option = models[e.target.selectedIndex - 1];
          manualModel = e.target.value === "custom";
          chosenModel = option?.modelId || "";
          chosenProvider = option?.providerId || "";
          chosenEffort = "";
          renderForm();
        },
      }, [
        el("option", { text: "使用 Agent 默认模型", value: "" }),
        ...models.map((m, index) => el("option", {
          text: m.providerId ? `${m.providerId} · ${m.name || m.modelId}` : m.name || m.modelId,
          selected: !custom && Boolean(chosenModel) && m === selected, value: String(index),
        })),
        el("option", { text: "自定义模型", value: "custom", selected: custom }),
      ]);
      const modelRow = el("div", { class: "workspace-ai-row" }, [
        el("label", {}, ["模型（可选）：", models.length ? modelSelect : modelInput]),
      ]);
      if (chosenAgent.configuration?.modelListing) {
        const loadModels = el("button", {
          type: "button", class: "button button-quiet button-md", text: models.length ? "刷新模型" : "加载模型列表",
          async onClick() {
            const agentId = chosenAgent.id;
            loadModels.disabled = true;
            try {
              const res = await client.models(agentId, "", { requestSignal: signal });
              if (!loadModels.isConnected || chosenAgent.id !== agentId) return;
              if (res.error) throw new Error(res.error);
              cachedModels.set(agentId, res.models || []);
              setStatus(res.models?.length ? "已加载可选模型。" : "主机未返回模型列表，可手动填写。");
              renderForm();
            } catch (error) {
              if (loadModels.isConnected) setStatus(`读取模型失败（${error.message}），可手动填写。`);
            } finally {
              loadModels.disabled = false;
            }
          },
        });
        modelRow.append(loadModels);
      }
      body.append(modelRow);
      if (models.length && custom) body.append(el("label", {}, ["模型 ID：", modelInput]));
      if (chosenAgent.protocol === "zcode" && (!models.length || custom)) {
        body.append(el("label", {}, ["ZCode Provider ID（选填）：", el("input", { type: "text", value: chosenProvider, placeholder: "切换 ZCode 模型时与 Model ID 配对填写", onInput(e) { chosenProvider = e.target.value.trim(); } })]));
      }
      const efforts = custom ? [] : selected?.reasoning?.options || [];
      if (efforts.length && !efforts.some((option) => option.value === chosenEffort)) chosenEffort = "";
      const effortInput = el("input", { type: "text", value: chosenEffort, placeholder: "可选：推理档位（如 low/medium/high）", onInput(e) { chosenEffort = e.target.value.trim(); } });
      const effortSelect = efforts.length ? el("select", {
        onChange(e) { chosenEffort = e.target.value; },
      }, [
        el("option", { value: "", text: "使用 Agent 默认档位" }),
        ...efforts.map((option) => el("option", { value: option.value, text: option.value, selected: chosenEffort === option.value })),
      ]) : effortInput;
      body.append(el("label", {}, ["推理档位（可选）：", effortSelect]));

      const createBtn = el("button", {
        type: "button", class: "button button-primary button-md", text: "创建并进入会话",
        async onClick() {
          if (activeModeObj?.requiresConfirmation && confirmedMode !== chosenMode) {
            setStatus("请先勾选确认高权限模式后再创建。");
            return;
          }
          if (dirMode === "custom" && !customDir.trim()) {
            setStatus("请填写或选择电脑本地目录。");
            return;
          }
          createBtn.disabled = true;
          const createGen = selectGeneration;
          setStatus(`正在启动 ${workspaceAiAgentName(chosenAgent.id, chosenAgent.name)} 会话…`);
          try {
            const res = await client.create({
              agentId: chosenAgent.id,
              directoryMode: dirMode,
              directory: dirMode === "custom" ? customDir.trim() : "",
              permissionMode: chosenMode,
              confirmedPermissionMode: confirmedMode,
              modelId: chosenModel,
              providerId: chosenProvider,
              reasoningEffort: chosenEffort,
            }, { requestSignal: signal });
            if (res.error) throw new Error(`创建失败（${res.error}）。`);
            await refreshCatalog();
            if (res.session?.id && selectGeneration === createGen && !signal.aborted) {
              await selectSession(res.session.id);
            }
          } catch (err) {
            setStatus(err.message || "创建会话失败。");
            createBtn.disabled = false;
          }
        },
      });
      body.append(el("div", { class: "workspace-ai-row" }, [
        createBtn,
        el("button", { type: "button", class: "button button-quiet button-md", text: "返回", onClick: () => {
          viewMode = "conversation";
          render();
        } }),
      ]));
    };
    renderForm();
    const main = root.querySelector(".workspace-ai-main");
    if (main) { main.replaceChildren(el("h3", { text: "新建 AI 会话" }), body); }
  }

  async function pickRemoteDirectory(initialPath = "") {
    return new Promise((resolve) => {
      const box = el("div", { class: "workspace-ai-picker" });
      let currentPath = initialPath;
      const load = async (dir) => {
        box.replaceChildren(el("p", { class: "portal-muted", text: "正在读取电脑目录…" }));
        try {
          const res = await client.directories(dir, 0, { requestSignal: signal });
          if (res.error) throw new Error(res.error);
          const listing = res.directories || {};
          currentPath = listing.currentPath || dir;
          box.replaceChildren(
            el("div", { class: "workspace-ai-row" }, [
              el("strong", { text: currentPath || "电脑根目录" }),
              listing.parentPath ? el("button", { type: "button", class: "button button-quiet", text: "上级目录", onClick: () => load(listing.parentPath) }) : null,
              currentPath ? el("button", { type: "button", class: "button button-primary", text: "选择此目录", onClick: () => { box.remove(); resolve(currentPath); } }) : null,
              el("button", { type: "button", class: "button button-quiet", text: "取消", onClick: () => { box.remove(); resolve(""); } }),
            ]),
            el("ul", { class: "workspace-ai-dir-list" }, (listing.entries || []).map((entry) =>
              el("li", {}, [el("button", { type: "button", class: "button button-quiet", text: `📁 ${entry.name}`, onClick: () => load(entry.path) })]))),
          );
        } catch (err) {
          box.replaceChildren(el("p", { class: "portal-muted", text: `读取目录失败：${err.message}` }),
            el("button", { type: "button", class: "button button-quiet", text: "关闭", onClick: () => { box.remove(); resolve(""); } }));
        }
      };
      const main = root.querySelector(".workspace-ai-main");
      main?.prepend(box);
      if (main) main.scrollTop = 0;
      load(currentPath);
    });
  }

  async function openNativeHistory(agent, cursor = "", accumulated = []) {
    stopSync();
    viewMode = "native-history";
    summary?.replaceChildren(titleEl);
    toggleSessions?.(false);
    liveView = null;
    const historyGen = selectGeneration;
    const main = root.querySelector(".workspace-ai-main");
    if (!main) return;
    if (!accumulated.length) {
      main.replaceChildren(el("h3", { text: `电脑原生历史 · ${workspaceAiAgentName(agent.id, agent.name)}` }),
        el("p", { class: "portal-muted", text: "正在通过加密通道读取电脑历史会话…" }));
    }
    try {
      const res = await client.nativeHistory(agent.id, cursor, { requestSignal: signal });
      if (viewMode !== "native-history" || selectGeneration !== historyGen || signal.aborted) return;
      if (res.error) throw new Error(res.error);
      const page = res.nativeHistory || {};
      const seen = new Set(accumulated.map((item) => item.nativeId));
      const merged = [...accumulated];
      for (const entry of page.sessions || []) {
        if (!seen.has(entry.nativeId)) {
          seen.add(entry.nativeId);
          merged.push(entry);
        }
      }
      const nextCursor = typeof page.nextCursor === "string" ? page.nextCursor : "";
      const truncated = Boolean(page.truncated);
      const list = el("div", { class: "workspace-ai-list" }, merged.length ? merged.map((entry) =>
        el("div", { class: "workspace-ai-card" }, [
          el("div", {}, [
            el("strong", { text: entry.title || entry.nativeId }),
            el("p", { class: "portal-muted", text: `${entry.directory || ""}${entry.model ? ` · ${entry.model}` : ""}` }),
          ]),
          el("button", {
            type: "button", class: "button button-primary", text: "导入并接续",
            async onClick(e) {
              const importGen = selectGeneration;
              e.target.disabled = true;
              setStatus("正在导入电脑历史会话…");
              const imported = await client.importNative(agent.id, entry.nativeId, { requestSignal: signal });
              if (imported.error) { setStatus(`导入失败（${imported.error}）。`); e.target.disabled = false; return; }
              await refreshCatalog();
              if (imported.session?.id && selectGeneration === importGen && !signal.aborted) {
                await selectSession(imported.session.id);
              }
            },
          }),
        ])) : [el("p", { class: "portal-muted", text: "电脑端暂无可导入的原生历史会话。" })]);
      const footer = [];
      if (nextCursor) {
        footer.push(el("button", {
          type: "button", class: "button button-quiet", text: "加载更多历史",
          onClick() { openNativeHistory(agent, nextCursor, merged); },
        }));
      }
      if (truncated) {
        footer.push(el("p", { class: "portal-muted", text: "主机历史记录数量达到本次单页上限，更早会话可能未完整列出。" }));
      }
      main.replaceChildren(
        el("div", { class: "workspace-ai-row" }, [
          el("h3", { text: `电脑原生历史 · ${workspaceAiAgentName(agent.id, agent.name)}` }),
          el("button", { type: "button", class: "button button-quiet", text: "返回", onClick: () => {
            viewMode = "conversation";
            render();
            if (activeSessionId) startSyncLoop(activeSessionId);
          } }),
        ]),
        list,
        ...footer,
      );
    } catch (err) {
      if (viewMode !== "native-history" || selectGeneration !== historyGen || signal.aborted) return;
      main.replaceChildren(
        el("p", { class: "portal-muted", text: `读取原生历史失败：${err.message}` }),
        el("button", { type: "button", class: "button button-quiet", text: "返回", onClick: () => {
          viewMode = "conversation";
          render();
          if (activeSessionId) startSyncLoop(activeSessionId);
        } }),
      );
    }
  }

  function updateChips() {
    if (!liveView || liveView.sessionId !== activeSessionId) return;
    liveView.chips.replaceChildren(
      ...pendingAttachments.map((a) => el("span", { class: "portal-state", text: `📎 ${a.name}` })),
      ...pendingFileRefs.map((path) => el("span", { class: "portal-state", text: `📄 ${path}` })),
    );
  }

  function referenceFile(path) {
    if (!path || pendingFileRefs.includes(path) || liveView?.sessionId !== activeSessionId) return;
    pendingFileRefs.push(path);
    updateChips();
  }

  function renderDrawerContent(container) {
    const sessionId = activeSession?.id;
    const gen = selectGeneration;
    const isCurrentDrawer = () => container.isConnected && isCurrentSession(sessionId, gen);
    if (!sessionId || !rightDrawerTab) return;
    if (rightDrawerTab === "features") {
      container.replaceChildren(el("p", { class: "portal-muted", text: "正在读取 Agent 能力与 Skills / MCP…" }));
      client.agentFeatures(sessionId, { requestSignal: signal }).then((res) => {
        if (!isCurrentDrawer()) return;
        if (res.error) { container.replaceChildren(el("p", { class: "portal-muted", text: `读取失败：${res.error}` })); return; }
        const f = res.agentFeatures || {};
        container.replaceChildren(...[
          el("h4", { text: "协议能力" }),
          el("ul", { class: "workspace-ai-meta-list" }, (f.features || []).map(buildFeatureRow)),
          f.tools?.length ? el("h4", { text: `工具清单 (${f.tools.length})` }) : null,
          f.tools?.length ? el("ul", { class: "workspace-ai-meta-list" }, f.tools.map(buildFeatureRow)) : null,
          (f.skills || []).length ? el("h4", { text: `技能清单 (${f.skills.length})` }) : null,
          (f.skills || []).length ? el("ul", { class: "workspace-ai-meta-list" }, f.skills.map((s) => el("li", { text: `${s.name}${s.description ? ` — ${s.description}` : ""}` }))) : null,
          (f.commands || []).length ? el("h4", { text: `命令 (${f.commands.length})` }) : null,
          (f.commands || []).length ? el("ul", { class: "workspace-ai-meta-list" }, f.commands.map((c) => el("li", { text: `/${c.name}${c.description ? ` — ${c.description}` : ""}` }))) : null,
        ].filter(Boolean));
      }).catch((err) => {
        if (isCurrentDrawer()) container.replaceChildren(el("p", { class: "portal-muted", text: err.message }));
      });
    } else if (rightDrawerTab === "files") {
      const loadDir = async (dir) => {
        container.replaceChildren(el("p", { class: "portal-muted", text: "正在读取工作区与电脑文件…" }));
        try {
          const [artRes, fileRes] = await Promise.all([
            client.artifacts(sessionId, "", { requestSignal: signal }).catch(() => ({})),
            client.files(dir, 0, { requestSignal: signal }).catch(() => ({})),
          ]);
          if (!isCurrentDrawer()) return;
          const listing = fileRes.directories || {};
          const artifacts = artRes.artifacts?.items || [];
          const previewBox = el("pre", { class: "workspace-ai-preview", hidden: true });
          let previewRevision = 0;
          const openPreview = async (path, version = "") => {
            if (!isCurrentDrawer()) return;
            const revision = ++previewRevision;
            previewBox.hidden = false;
            previewBox.textContent = "正在读取文件内容…";
            try {
              const read = await client.readArtifact(sessionId, path, 0, version, { requestSignal: signal });
              if (!isCurrentDrawer() || revision !== previewRevision) return;
              if (read.error) throw new Error(read.error);
              previewBox.textContent = read.artifacts?.text ?? read.artifacts?.content ?? "(空文件或二进制文件)";
            } catch (error) {
              if (isCurrentDrawer() && revision === previewRevision) previewBox.textContent = `无法读取文件（${error.message}）。`;
            }
          };
          container.replaceChildren(...[
            el("h4", { text: "工作区文件 & 变更" }),
            activeSession.diff ? el("button", {
              type: "button", class: "button button-quiet button-xs", text: "查看当前 Diff",
              async onClick() {
                if (!isCurrentDrawer()) return;
                previewRevision += 1;
                previewBox.hidden = false;
                previewBox.replaceChildren(renderDiffLines(activeSession.diff));
              },
            }) : null,
            artifacts.length ? el("ul", { class: "workspace-ai-dir-list" }, artifacts.slice(0, 40).map((a) =>
              el("li", {}, [
                el("button", { type: "button", class: "button button-quiet button-xs", text: `📄 ${a.relativePath || a.path}`, title: a.relativePath || a.path, onClick: () => openPreview(a.path, a.version || "") }),
                el("button", { type: "button", class: "button button-quiet button-xs", text: "引用", onClick: () => referenceFile(a.path) }),
              ]))) : null,
            el("h4", { text: `目录浏览：${listing.currentPath || dir}` }),
            listing.parentPath ? el("button", { type: "button", class: "button button-quiet button-xs", text: "上级目录", onClick: () => loadDir(listing.parentPath) }) : null,
            el("ul", { class: "workspace-ai-dir-list" }, (listing.entries || []).slice(0, 60).map((entry) =>
              el("li", {}, entry.isDirectory
                ? [el("button", { type: "button", class: "button button-quiet button-xs", text: `📁 ${entry.name}`, title: entry.name, onClick: () => loadDir(entry.path) })]
                : [
                    el("span", { text: `📄 ${entry.name}`, title: entry.name }),
                    el("button", { type: "button", class: "button button-quiet button-xs", text: "引用", onClick: () => referenceFile(entry.path) }),
                  ]))),
            previewBox,
          ].filter(Boolean));
        } catch (err) {
          if (isCurrentDrawer()) container.replaceChildren(el("p", { class: "portal-muted", text: `加载文件失败：${err.message}` }));
        }
      };
      loadDir(activeSession.directory || "");
    }
  }

  function buildMessageNode(s, msg, existingOpen = false) {
    const roleClass = msg.role === "user" ? "msg-user" : msg.kind === "reasoning" ? "msg-reasoning" : msg.role === "tool" ? "msg-tool" : "msg-assistant";
    let node;
    if (msg.kind === "reasoning") {
      node = el("details", { class: `workspace-ai-msg ${roleClass}` }, [
        el("summary", { text: `思考过程${msg.status === "running" ? "（进行中…）" : ""}` }),
        el("pre", { text: msg.text || "" }),
      ]);
      if (existingOpen) node.open = true;
    } else if (msg.role === "tool") {
      node = el("details", { class: `workspace-ai-msg ${roleClass}` }, [
        el("summary", { text: `工具：${msg.title || msg.kind || "执行"}${msg.status ? ` [${msg.status}]` : ""}` }),
        msg.summary ? el("p", { class: "portal-muted", text: msg.summary }) : null,
        el("pre", { text: msg.text || "" }),
      ]);
      if (existingOpen) node.open = true;
    } else {
      node = el("article", { class: `workspace-ai-msg ${roleClass}` }, [
        el("header", { class: "portal-muted", text: msg.role === "user" ? "我" : workspaceAiAgentName(s.agentId, s.agentName) }),
        msg.role === "user" ? el("div", { class: "workspace-ai-prose", text: msg.text || "" }) : renderAiRichContent(msg.text || ""),
      ]);
    }
    node.dataset.msgId = String(msg.id || "");
    node.dataset.msgSig = `${msg.role}|${msg.kind}|${msg.status}|${msg.title || ""}|${msg.summary || ""}|${(msg.text || "").length}|${(msg.text || "").slice(-32)}`;
    return node;
  }

  function buildPendingNodes(s) {
    const nodes = [];
    for (const p of s.pending || []) {
      const answersState = {};
      const qNodes = (p.questions || []).map((q) => {
        const input = q.options?.length
          ? el("select", { onChange(e) { answersState[q.id] = [e.target.value]; } }, q.options.map((opt) => el("option", { value: opt, text: opt })))
          : el("input", { type: "text", placeholder: "输入回答", onInput(e) { answersState[q.id] = [e.target.value]; } });
        if (q.options?.length) answersState[q.id] = [q.options[0]];
        return el("label", {}, [q.text || q.id, input]);
      });
      nodes.push(el("section", { class: "workspace-ai-approval-card" }, [
        el("strong", { text: p.kind === "question" ? `需要回答：${p.title || "问题"}` : `需要审批：${p.title || "工具权限"}` }),
        p.summary ? el("p", { class: "portal-muted", text: p.summary }) : null,
        ...qNodes,
        el("div", { class: "workspace-ai-row" }, [
          p.canApprove !== false ? el("button", {
            type: "button", class: "button button-primary", text: p.kind === "question" ? "提交回答" : "批准一次",
            async onClick() {
              const myGen = selectGeneration;
              const targetId = s.id;
              const res = await client.answer(targetId, s.controlVersion, p.id, "allow", p.kind === "question" ? answersState : null, { requestSignal: signal });
              if (!isCurrentSession(targetId, myGen)) return;
              if (res.error) setStatus(`审批操作失败（${res.error}）。`);
              else if (res.session) applySessionUpdate(targetId, myGen, res.session, { livePatch: true });
            },
          }) : null,
          el("button", {
            type: "button", class: "button button-quiet", text: "拒绝",
            async onClick() {
              const myGen = selectGeneration;
              const targetId = s.id;
              const res = await client.answer(targetId, s.controlVersion, p.id, "deny", null, { requestSignal: signal });
              if (!isCurrentSession(targetId, myGen)) return;
              if (res.error) setStatus(`拒绝操作失败（${res.error}）。`);
              else if (res.session) applySessionUpdate(targetId, myGen, res.session, { livePatch: true });
            },
          }),
        ]),
      ]));
    }
    return nodes;
  }

  function patchConversationLive() {
    if (viewMode !== "conversation") return;
    if (!activeSession || !liveView || !liveView.messagesBox.isConnected || liveView.sessionId !== activeSession.id) {
      renderConversationOnly();
      return;
    }
    const s = activeSession;
    const { headerTitle, headerSub, planBox, messagesBox, pendingBox, input, sendBtn, attachBtn } = liveView;
    headerTitle.textContent = s.title || s.directory || s.id.slice(0, 8);
    headerSub.textContent = `${workspaceAiAgentName(s.agentId, s.agentName)} · ${sessionStateLabels[s.state] || s.state}${s.modelId ? ` · ${s.modelId}` : ""}${s.permissionMode ? ` · ${s.permissionMode}` : ""}`;

    if (Array.isArray(s.plan) && s.plan.length) {
      planBox.hidden = false;
      planBox.replaceChildren(...s.plan.map((step) => el("span", { class: "portal-state", text: `${step.status === "completed" ? "✓" : step.status === "in_progress" ? "▶" : "○"} ${step.step}` })));
    } else {
      planBox.hidden = true;
      planBox.replaceChildren();
    }

    const wasNearBottom = messagesBox.scrollHeight - messagesBox.scrollTop - messagesBox.clientHeight < 48;
    const existingById = new Map();
    for (const child of Array.from(messagesBox.children)) {
      if (child.dataset?.msgId) existingById.set(child.dataset.msgId, child);
    }
    const nextNodes = [];
    for (const msg of s.messages || []) {
      const id = String(msg.id || "");
      const sig = `${msg.role}|${msg.kind}|${msg.status}|${msg.title || ""}|${msg.summary || ""}|${(msg.text || "").length}|${(msg.text || "").slice(-32)}`;
      const existing = id ? existingById.get(id) : null;
      if (existing && existing.dataset.msgSig === sig) {
        nextNodes.push(existing);
      } else {
        const keepOpen = existing?.tagName === "DETAILS" ? Boolean(existing.open) : false;
        nextNodes.push(buildMessageNode(s, msg, keepOpen));
      }
    }
    if (nextNodes.length !== messagesBox.children.length ||
        nextNodes.some((node, index) => messagesBox.children[index] !== node)) {
      messagesBox.replaceChildren(...nextNodes);
      if (wasNearBottom) messagesBox.scrollTop = messagesBox.scrollHeight;
    }

    const pendingSig = JSON.stringify((s.pending || []).map((p) => [p.id, p.kind, p.title, p.summary, p.canApprove]));
    if (pendingSig !== liveView.pendingSig) {
      liveView.pendingSig = pendingSig;
      pendingBox.replaceChildren(...buildPendingNodes(s));
    }

    const canSend = Boolean(s.canControl && s.state === "idle" && sendingSessionId !== s.id);
    if (input) {
      input.disabled = !canSend;
      input.placeholder = s.canControl ? "输入消息…（Ctrl/Cmd + Enter 发送）" : "当前为只读状态，请先点击「接管控制权」";
    }
    if (sendBtn) sendBtn.disabled = !canSend;
    if (attachBtn) attachBtn.hidden = !(s.capabilities?.attachments && canSend);
  }

  function renderConversationOnly() {
    if (viewMode !== "conversation") return;
    const main = root.querySelector(".workspace-ai-main");
    if (!main || !activeSession) return;
    const s = activeSession;
    const cfg = s.capabilities?.configuration || {};
    const previousMessages = liveView?.sessionId === s.id ? liveView.messagesBox : null;
    const previousOffset = previousMessages && previousMessages.scrollHeight - previousMessages.scrollTop - previousMessages.clientHeight >= 48
      ? previousMessages.scrollTop : null;
    const messagesBox = el("div", { class: "workspace-ai-messages" });
    for (const msg of s.messages || []) {
      messagesBox.append(buildMessageNode(s, msg, false));
    }

    // Pending approvals / questions
    const pendingBox = el("div", { class: "workspace-ai-pending" }, buildPendingNodes(s));
    const pendingSig = JSON.stringify((s.pending || []).map((p) => [p.id, p.kind, p.title, p.summary, p.canApprove]));

    // Live configuration bar (Model / Effort / Permission Mode)
    const configBar = document.createDocumentFragment();
    const renderGen = selectGeneration;
    const modelCacheKey = `${s.agentId}\0${s.id}`;
    if (cfg.modelListing && s.canControl && s.state === "idle") {
      const models = cachedModels.get(modelCacheKey) || [];
      configBar.append(el("button", {
        type: "button", class: "button button-quiet", text: models.length ? `模型：${s.modelId || "默认"} (${models.length})` : "加载模型列表",
        async onClick() {
          setStatus("正在读取可用模型列表…");
          const res = await client.models(s.agentId, s.id, { requestSignal: signal });
          if (!isCurrentSession(s.id, renderGen)) return;
          if (res.error) { setStatus(`读取模型失败（${res.error}）。`); return; }
          cachedModels.set(modelCacheKey, res.models || []);
          setStatus(`已加载 ${(res.models || []).length} 个模型。`);
          renderConversationOnly();
        },
      }));
      if (models.length) {
        const modelSel = el("select", {
          "aria-label": "切换模型",
          async onChange(e) {
            const chosen = models.find((m) => `${m.providerId || ""}\0${m.modelId}` === e.target.value);
            if (!chosen) return;
            const res = await client.configure(s.id, s.controlVersion, s.settingsVersion, {
              modelId: chosen.modelId, providerId: chosen.providerId || "", permissionMode: s.permissionMode,
            }, { requestSignal: signal });
            if (!isCurrentSession(s.id, renderGen)) return;
            if (res.error) setStatus(`切换模型失败（${res.error}）。`);
            else if (res.session) { cachedModels.delete(modelCacheKey); applySessionUpdate(s.id, renderGen, res.session); }
          },
        }, models.map((m) => el("option", {
          value: `${m.providerId || ""}\0${m.modelId}`,
          selected: m.modelId === s.modelId && (m.providerId || "") === (s.providerId || ""),
          text: m.name || m.modelId,
        })));
        configBar.append(modelSel);
      }
    }
    if (cfg.permissionSwitch && (cfg.permissionModes || []).length > 1 && s.canControl && s.state === "idle") {
      const permSel = el("select", {
        "aria-label": "切换权限模式",
        async onChange(e) {
          const nextMode = e.target.value;
          const opt = cfg.permissionModes.find((m) => m.id === nextMode);
          let confirmed = "";
          if (opt?.requiresConfirmation) {
            if (!window.confirm(`确认切换为高权限模式「${opt.label || nextMode}」？`)) { renderConversationOnly(); return; }
            confirmed = nextMode;
          }
          const res = await client.configure(s.id, s.controlVersion, s.settingsVersion, {
            modelId: s.modelId || "", providerId: s.providerId || "", permissionMode: nextMode, confirmedPermissionMode: confirmed,
          }, { requestSignal: signal });
          if (!isCurrentSession(s.id, renderGen)) return;
          if (res.error) setStatus(`切换权限模式失败（${res.error}）。`);
          else if (res.session) applySessionUpdate(s.id, renderGen, res.session);
        },
      }, cfg.permissionModes.map((m) => el("option", { value: m.id, selected: m.id === s.permissionMode, text: `权限：${m.label || m.id}` })));
      configBar.append(permSel);
    }
    if (cfg.reasoningSwitch && (s.reasoning?.options || []).length > 0 && s.canControl && s.state === "idle") {
      const effSel = el("select", {
        "aria-label": "切换推理档位",
        async onChange(e) {
          const res = await client.configure(s.id, s.controlVersion, s.settingsVersion, {
            modelId: s.modelId || "", providerId: s.providerId || "", permissionMode: s.permissionMode, reasoningEffort: e.target.value,
          }, { requestSignal: signal });
          if (!isCurrentSession(s.id, renderGen)) return;
          if (res.error) setStatus(`切换推理档位失败（${res.error}）。`);
          else if (res.session) applySessionUpdate(s.id, renderGen, res.session);
        },
      }, s.reasoning.options.map((o) => el("option", { value: o.value, selected: o.value === s.reasoningEffort, text: `推理：${o.value}` })));
      configBar.append(effSel);
    }

    // Only replace the drawer contents. Late responses stay in the detached view.
    const drawer = el("aside", { class: "workspace-ai-drawer", "aria-label": "会话辅助面板" });
    const drawerButtons = new Map();
    function drawerToggle(tab, openText, closeText) {
      const button = el("button", {
        type: "button", class: "button button-quiet",
        onClick() {
          if (!isCurrentSession(s.id, renderGen)) return;
          rightDrawerTab = rightDrawerTab === tab ? "" : tab;
          updateDrawer();
        },
      });
      drawerButtons.set(tab, { button, openText, closeText });
      return button;
    }
    function updateDrawer() {
      drawer.hidden = !rightDrawerTab;
      for (const [tab, { button, openText, closeText }] of drawerButtons) {
        button.setAttribute("aria-expanded", String(rightDrawerTab === tab));
        button.textContent = rightDrawerTab === tab ? closeText : openText;
      }
      const content = el("div");
      drawer.replaceChildren(content);
      drawer.scrollTop = 0;
      if (rightDrawerTab) renderDrawerContent(content);
    }

    // Session actions
    const actionBar = el("div", { class: "workspace-ai-toolbar" }, [
      !s.canControl && (s.state === "idle" || s.state === "running") ? el("button", {
        type: "button", class: "button button-primary", text: "接管控制权",
        async onClick() {
          const res = await client.takeControl(s.id, s.controlVersion, { requestSignal: signal });
          if (!isCurrentSession(s.id, renderGen)) return;
          if (res.error) setStatus(`接管控制权失败（${res.error}）。`);
          else if (res.session) applySessionUpdate(s.id, renderGen, res.session);
        },
      }) : null,
      s.state === "running" && s.canControl ? el("button", {
        type: "button", class: "button button-quiet", text: "停止生成",
        async onClick() {
          const res = await client.interrupt(s.id, s.controlVersion, { requestSignal: signal });
          if (!isCurrentSession(s.id, renderGen)) return;
          if (res.error) setStatus(`停止生成失败（${res.error}）。`);
          else if (res.session) applySessionUpdate(s.id, renderGen, res.session);
        },
      }) : null,
      (s.state === "suspended" || s.state === "exited") && s.capabilities?.resume ? el("button", {
        type: "button", class: "button button-primary", text: "恢复会话",
        async onClick() {
          setStatus("正在恢复会话…");
          const res = await client.resume(s.id, s.controlVersion, { requestSignal: signal });
          if (!isCurrentSession(s.id, renderGen)) return;
          if (res.error) setStatus(`恢复失败（${res.error}）。`);
          else if (res.session) { await refreshCatalog(); if (isCurrentSession(s.id, renderGen)) await selectSession(res.session.id); }
        },
      }) : null,
      s.state === "idle" && s.canControl && s.capabilities?.fork ? el("button", {
        type: "button", class: "button button-quiet", text: "分叉会话",
        async onClick() {
          const res = await client.fork(s.id, s.controlVersion, { requestSignal: signal });
          if (!isCurrentSession(s.id, renderGen)) return;
          if (res.error) setStatus(`分叉失败（${res.error}）。`);
          else if (res.session) { await refreshCatalog(); if (isCurrentSession(s.id, renderGen)) await selectSession(res.session.id); }
        },
      }) : null,
      drawerToggle("files", "文件与 Diff", "收起文件"),
      drawerToggle("features", "能力/MCP/Skills", "收起能力"),
      (s.state === "idle" || s.state === "running") && s.canControl ? el("button", {
        type: "button", class: "button button-danger", text: "结束会话",
        async onClick() {
          if (!window.confirm("确认结束电脑上的此 AI 会话进程？")) return;
          const res = await client.end(s.id, s.controlVersion, { requestSignal: signal });
          if (!isCurrentSession(s.id, renderGen)) return;
          if (res.error) setStatus(`结束失败（${res.error}）。`);
          else { await refreshCatalog(); if (isCurrentSession(s.id, renderGen) && res.session) applySessionUpdate(s.id, renderGen, res.session); }
        },
      }) : null,
    ]);

    // Composer
    const input = el("textarea", { rows: 3, placeholder: s.canControl ? "输入消息…（Ctrl/Cmd + Enter 发送）" : "当前为只读状态，请先点击「接管控制权」" });
    const isSending = sendingSessionId === s.id;
    input.disabled = !s.canControl || s.state !== "idle" || isSending;
    const sendPrompt = async () => {
      if (!isCurrentSession(s.id, renderGen) || sendingSessionId === s.id) return;
      const text = input.value.trim();
      if (!text && !pendingAttachments.length && !pendingFileRefs.length) return;
      sendingSessionId = s.id;
      input.disabled = true;
      if (liveView?.sendBtn) liveView.sendBtn.disabled = true;
      try {
        const res = await client.send(s.id, s.controlVersion, {
          text,
          attachmentIds: pendingAttachments.map((a) => a.id),
          fileReferences: [...pendingFileRefs],
        }, { requestSignal: signal });
        if (sendingSessionId === s.id) sendingSessionId = "";
        if (!isCurrentSession(s.id, renderGen)) return;
        if (res.error) { setStatus(`发送失败（${res.error}）。`); input.disabled = false; if (liveView?.sendBtn) liveView.sendBtn.disabled = false; return; }
        input.value = draftText = "";
        pendingAttachments = [];
        pendingFileRefs = [];
        if (res.session) applySessionUpdate(s.id, renderGen, res.session);
        else renderConversationOnly();
      } catch (err) {
        if (sendingSessionId === s.id) sendingSessionId = "";
        if (!isCurrentSession(s.id, renderGen)) return;
        setStatus(err.message || "发送失败。");
        input.disabled = false;
        if (liveView?.sendBtn) liveView.sendBtn.disabled = false;
      }
    };
    input.addEventListener("keydown", (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key === "Enter") { e.preventDefault(); sendPrompt(); }
    });

    const fileInput = el("input", {
      type: "file", hidden: true,
      async onChange(e) {
        const file = e.target.files?.[0];
        if (!file) return;
        e.target.value = "";
        setStatus(`正在加密上传附件 ${file.name}…`);
        try {
          const uploadSignal = syncAbort ? AbortSignal.any([signal, syncAbort.signal]) : signal;
          const uploaded = await client.uploadAttachment(s.id, s.controlVersion, file, {
            chunkBytes: s.capabilities?.chunkBytes || 24 * 1024,
            maxBytes: s.capabilities?.maxFileBytes || s.capabilities?.maxAttachmentBytes || 20 * 1024 * 1024,
            requestSignal: uploadSignal,
          });
          if (!isCurrentSession(s.id, renderGen) || uploadSignal.aborted) return;
          pendingAttachments.push(uploaded);
          setStatus(`附件 ${uploaded.name} 已上传，等待随消息发送。`);
          updateChips();
        } catch (err) {
          if (!isCurrentSession(s.id, renderGen)) return;
          setStatus(err.message || "上传附件失败。");
        }
      },
    });

    updateDrawer();
    const chips = el("div", { class: "workspace-ai-chips" });

    const headerSummary = `${workspaceAiAgentName(s.agentId, s.agentName)} · ${sessionStateLabels[s.state] || s.state}${s.modelId ? ` · ${s.modelId}` : ""}${s.permissionMode ? ` · ${s.permissionMode}` : ""}`;
    const headerTitle = el("strong", { text: s.title || s.directory || s.id.slice(0, 8) });
    const headerSub = el("p", { class: "portal-muted", text: headerSummary });
    const planBox = el("div", { class: "workspace-ai-plan" });
    if (Array.isArray(s.plan) && s.plan.length) {
      planBox.append(...s.plan.map((step) => el("span", { class: "portal-state", text: `${step.status === "completed" ? "✓" : step.status === "in_progress" ? "▶" : "○"} ${step.step}` })));
    } else {
      planBox.hidden = true;
    }
    input.value = draftText;
    input.addEventListener("input", () => { draftText = input.value; });
    const attachBtn = el("button", { type: "button", class: "button button-quiet", text: "添加附件", onClick: () => fileInput.click() });
    attachBtn.hidden = !(s.capabilities?.attachments && s.canControl && s.state === "idle" && !isSending);
    const sendBtn = el("button", { type: "button", class: "button button-primary", text: "发送", disabled: !s.canControl || s.state !== "idle" || isSending, onClick: sendPrompt });
    liveView = { sessionId: s.id, headerTitle, headerSub, planBox, messagesBox, pendingBox, pendingSig, input, sendBtn, attachBtn, chips, drawer };
    updateChips();

    const heading = summary || el("div", { class: "workspace-ai-conv-header" });
    heading.replaceChildren(headerTitle, headerSub);
    const composer = el("div", { class: "workspace-ai-composer" }, [
      input,
      el("div", { class: "workspace-ai-row" }, [attachBtn, fileInput, sendBtn]),
    ]);
    const thread = el("div", { class: "workspace-ai-thread" }, [messagesBox, pendingBox, chips, composer]);
    actionBar.append(configBar);
    main.replaceChildren(actionBar, planBox, el("div", { class: "workspace-ai-body" }, [thread, drawer]));
    if (!summary) main.prepend(heading);
    messagesBox.scrollTop = previousOffset ?? messagesBox.scrollHeight;
  }

  function render() {
    const agents = catalog?.agents || [];
    const sessions = catalog?.sessions || [];
    const sidebar = el("aside", { class: "workspace-ai-sidebar" }, [
      el("div", { class: "workspace-ai-row" }, [
        el("button", { type: "button", class: "button button-primary", text: "新建 AI 会话", onClick: openCreateModal }),
        el("button", { type: "button", class: "button button-quiet", text: "刷新", onClick: () => refreshCatalog().catch((e) => setStatus(e.message)) }),
      ]),
      el("h3", { text: `AI 会话 (${sessions.length})` }),
      el("div", { class: "workspace-ai-list" }, sessions.length ? sessions.map((s) =>
        el("button", {
          type: "button",
          class: `workspace-ai-session-item${s.id === activeSessionId ? " is-active" : ""}`,
          onClick: () => selectSession(s.id),
        }, [
          el("strong", { text: s.title || `${workspaceAiAgentName(s.agentId, s.agentName)} · ${s.id.slice(0, 6)}` }),
          el("span", { class: "portal-muted", text: `${workspaceAiAgentName(s.agentId, s.agentName)} · ${sessionStateLabels[s.state] || s.state}${s.pendingCount ? ` · 待审批 ${s.pendingCount}` : ""}` }),
        ])) : [el("p", { class: "portal-muted", text: "暂无 AI 会话，点击上方新建或导入电脑历史。" })]),
      el("h3", { text: `全部 AI Agent (${agents.length || workspaceAiAgents.length})` }),
      el("div", { class: "workspace-ai-agents" }, (agents.length ? agents : workspaceAiAgents.map((a) => ({ ...a, status: "missing" }))).map((a) =>
        el("div", { class: "workspace-ai-agent-row" }, [
          el("span", { text: `${workspaceAiAgentName(a.id, a.name)}${a.version ? ` v${a.version}` : ""}` }),
          el("div", { class: "workspace-ai-row" }, [
            el("span", { class: `portal-state${a.status === "available" ? " state-ACTIVE" : ""}`, text: statusLabels[a.status] || a.status }),
            a.nativeHistory && a.status === "available" ? el("button", { type: "button", class: "button button-quiet", text: "历史", onClick: () => openNativeHistory(a) }) : null,
          ]),
        ]))),
    ]);

    const main = el("section", { class: "workspace-ai-main" });
    root.replaceChildren(sidebar, main);
    if (activeSession) {
      renderConversationOnly();
    } else {
      summary?.replaceChildren(titleEl);
      toggleSessions?.(true);
      main.replaceChildren(el("div", { class: "portal-empty-state", text: "从会话列表中选择已有会话，或点击「新建 AI 会话」或「历史」开始端到端加密对话。" }));
    }
  }

  const ready = (async () => {
    try {
      client = await createWorkspaceAiClient(device, csrf, pcID, {
        signal,
        mux,
        onClose() { if (!signal.aborted) setStatus("AI 加密连接已断开，请关闭标签后重新进入。", "disconnected"); },
        onReconnect() {
          if (signal.aborted) return;
          setStatus("共享 Relay 已重新连接，正在同步 AI 状态…", "live");
          refreshCatalog().catch(() => {});
        },
      });
      await refreshCatalog();
      const availableCount = (catalog?.agents || []).filter((a) => a.status === "available").length;
      setStatus(`已连接 · 检测到 ${availableCount} 个可用 AI Agent，共 ${(catalog?.sessions || []).length} 个会话。`, "live");
    } catch (err) {
      setStatus(err.message || "无法连接主机 AI 服务。", "error");
    }
  })();

  return {
    ready,
    destroy,
    focus() {
      const textarea = root.querySelector(".workspace-ai-composer textarea");
      if (textarea && !textarea.disabled) textarea.focus({ preventScroll: true });
    },
  };
}

/**
 * Legacy modal wrapper around mountWorkspaceAiView for backwards compatibility.
 */
export async function openWorkspaceAiDialog(dialog, { device, csrf, pcID, computerName, trigger }) {
  if (dialog.open) return;
  const titleEl = dialog.querySelector("#workspace-ai-title");
  const statusEl = dialog.querySelector("#workspace-ai-status");
  const root = dialog.querySelector("#workspace-ai-root");
  const closeBtn = dialog.querySelector("[data-workspace-ai-close]");
  const view = mountWorkspaceAiView(root, { statusEl, titleEl, device, csrf, pcID, computerName });
  const onCloseBtn = () => dialog.close();
  const onDialogClose = () => {
    closeBtn?.removeEventListener("click", onCloseBtn);
    dialog.removeEventListener("close", onDialogClose);
    view.destroy();
    if (trigger?.isConnected && !trigger.disabled) trigger.focus({ preventScroll: true });
  };
  closeBtn?.addEventListener("click", onCloseBtn);
  dialog.addEventListener("close", onDialogClose);
  dialog.showModal();
  await view.ready;
}
