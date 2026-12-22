// SPDX-License-Identifier: GPL-3.0-only
import { workspaceRelayProtocol, workspaceRelayRequest, workspaceRelaySocket } from "./workspace-relay.mjs?v=4";
import { decodeWorkspaceEnvelope } from "./workspace-wire.mjs?v=2";

const maxFrameBytes = 1 << 20;
const defaultRotateAfterMs = 25 * 60 * 1000;

export const workspaceMuxCapabilities = [
  "cumulative_ack",
  "e2ee_x25519_chacha20poly1305",
  "flow_control_v1",
  "lease_v1",
  "host_session_catalog_v1",
  "host_session_cleanup_v1",
  "ai_agent_v1",
  "host_history_v1",
  "terminal_attach_v1",
  "terminal_snapshot_v2",
];

/**
 * Shared single-WebSocket Relay multiplexer for one browser workspace page.
 *
 * Server Relay enforces one active WebSocket per registered device.id, so all
 * concurrent terminal tabs, AI workspace tabs, and host catalog/cleanup/terminate
 * calls on the same page MUST share one connection and maintain strictly monotonic
 * per-route (sessionID/pcID) sequence numbers.
 */
export function createWorkspaceRelayMux(device, csrf, {
  requestTicket = (signal) => workspaceRelayRequest(device, csrf, "/app/relay/ticket", signal),
  createSocket = () => workspaceRelaySocket(),
  rotateAfterMs = defaultRotateAfterMs,
} = {}) {
  let socket = null;
  let capabilities = new Set();
  let connectPromise = null;
  let destroyed = false;
  let rotateTimer = null;
  let reconnectTimer = null;
  let reconnectAttempt = 0;
  let generation = 0;

  /** @type {Set<{ onFrame?: (envelope: any, raw: Uint8Array) => void, onDisconnect?: (reason: Error) => void, onReconnect?: (caps: Set<string>) => void }>} */
  const subscribers = new Set();
  /** @type {Map<string, bigint>} */
  const routeSequences = new Map();

  function clearTimers() {
    clearTimeout(rotateTimer);
    rotateTimer = null;
    clearTimeout(reconnectTimer);
    reconnectTimer = null;
  }

  function nextSequence(routeID) {
    const key = String(routeID || "");
    const now = BigInt(Date.now()) << 10n;
    const prev = routeSequences.get(key) || 0n;
    const next = now > prev ? now : prev + 1n;
    routeSequences.set(key, next);
    return next;
  }

  function scheduleRotation(expectedGen) {
    clearTimeout(rotateTimer);
    if (!rotateAfterMs || rotateAfterMs <= 0) return;
    rotateTimer = setTimeout(() => {
      if (destroyed || generation !== expectedGen || !socket) return;
      try { socket.close(1000, "session rotation"); } catch { /* ignore */ }
    }, rotateAfterMs);
  }

  function scheduleReconnect() {
    if (destroyed || subscribers.size === 0 || reconnectTimer || connectPromise) return;
    const delayMs = Math.min(8000, 400 * Math.pow(2, Math.min(reconnectAttempt, 4)));
    reconnectAttempt += 1;
    reconnectTimer = setTimeout(() => {
      reconnectTimer = null;
      if (destroyed || subscribers.size === 0) return;
      ensureConnected().then(() => {
        reconnectAttempt = 0;
        for (const sub of Array.from(subscribers)) {
          try { sub.onReconnect?.(capabilities); } catch { /* isolate */ }
        }
      }).catch(() => {
        scheduleReconnect();
      });
    }, delayMs);
  }

  async function openConnection(signal) {
    const setupSignal = signal ? AbortSignal.any([signal, AbortSignal.timeout(12000)]) : AbortSignal.timeout(12000);
    const ticket = await requestTicket(setupSignal);
    if (ticket.status !== 204) {
      throw new Error("浏览器设备的 Relay 授权已失效，请刷新后重试。");
    }
    setupSignal.throwIfAborted();
    if (destroyed) throw new Error("工作台连接已关闭。");

    const ws = createSocket();
    const myGen = ++generation;
    const negotiatedCaps = await new Promise((resolve, reject) => {
      let settled = false;
      const done = (err, caps) => {
        if (settled) return;
        settled = true;
        setupSignal.removeEventListener("abort", onAbort);
        if (err) {
          try { ws.close(); } catch { /* ignore */ }
          reject(err);
        } else {
          resolve(caps);
        }
      };
      const onAbort = () => done(new Error("建立共享 Relay 连接超时，请检查网络或电脑状态。"));
      ws.addEventListener("open", () => {
        if (ws.protocol && ws.protocol !== workspaceRelayProtocol) {
          done(new Error("Relay 协议版本不受支持。"));
          return;
        }
        ws.send(JSON.stringify({
          role: "android",
          protocol_versions: [1],
          capabilities: workspaceMuxCapabilities,
        }));
      });
      ws.addEventListener("error", () => {
        if (!settled) done(new Error("无法建立加密 Relay 连接，请刷新后重试。"));
      });
      ws.addEventListener("close", () => {
        if (!settled) {
          done(new Error("主机或 Relay 已离线，请检查设备授权和连接状态。"));
          return;
        }
        if (socket === ws) {
          socket = null;
          capabilities = new Set();
          clearTimeout(rotateTimer);
          rotateTimer = null;
          const err = new Error("共享 Relay 连接已断开，正在重连…");
          for (const sub of Array.from(subscribers)) {
            try { sub.onDisconnect?.(err); } catch { /* isolate */ }
          }
          if (!destroyed && subscribers.size > 0) scheduleReconnect();
        }
      });
      ws.addEventListener("message", ({ data }) => {
        if (!settled) {
          try {
            if (typeof data !== "string" || data.length > 16384) throw new Error("Relay 握手响应无效。");
            const welcome = JSON.parse(data);
            if (welcome.type !== "welcome" || welcome.protocol_version !== 1 || !Array.isArray(welcome.capabilities)) {
              throw new Error("Relay 握手响应无效。");
            }
            done(null, new Set(welcome.capabilities));
          } catch (err) {
            done(err);
          }
          return;
        }
        if (destroyed || socket !== ws) return;
        if (!(data instanceof ArrayBuffer) || data.byteLength > maxFrameBytes) return;
        const raw = new Uint8Array(data);
        let envelope;
        try {
          envelope = decodeWorkspaceEnvelope(raw);
        } catch {
          return;
        }
        for (const sub of Array.from(subscribers)) {
          try { sub.onFrame?.(envelope, raw); } catch { /* isolate subscriber errors */ }
        }
      });
      if (setupSignal.aborted) onAbort();
      else setupSignal.addEventListener("abort", onAbort, { once: true });
    });

    if (destroyed) {
      try { ws.close(); } catch { /* ignore */ }
      throw new Error("工作台连接已关闭。");
    }
    socket = ws;
    capabilities = negotiatedCaps;
    reconnectAttempt = 0;
    scheduleRotation(myGen);
    return negotiatedCaps;
  }

  async function ensureConnected(signal) {
    if (destroyed) throw new Error("工作台连接已关闭。");
    if (socket && socket.readyState === 1) return capabilities;
    if (!connectPromise) {
      connectPromise = openConnection(signal).finally(() => { connectPromise = null; });
    }
    return connectPromise;
  }

  return {
    nextSequence,
    ensureConnected,

    isOpen() {
      return Boolean(socket && socket.readyState === 1);
    },

    hasCapability(name) {
      return capabilities.has(name);
    },

    send(frame) {
      if (!socket || socket.readyState !== 1) {
        throw new Error("共享 Relay 连接尚未就绪。");
      }
      socket.send(frame);
    },

    subscribe(listener) {
      subscribers.add(listener);
      return () => {
        subscribers.delete(listener);
      };
    },

    destroy() {
      if (destroyed) return;
      destroyed = true;
      clearTimers();
      subscribers.clear();
      const ws = socket;
      socket = null;
      capabilities = new Set();
      try { ws?.close(1000, "workspace closing"); } catch { /* ignore */ }
    },
  };
}
