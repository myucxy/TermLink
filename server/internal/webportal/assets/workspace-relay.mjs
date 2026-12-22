import { workspaceProof } from "./workspace-device.mjs?v=1";
import { deriveWorkspaceSessionKey, encryptWorkspacePayload, decryptWorkspacePayload } from "./workspace-crypto.mjs?v=1";
import { encodeWorkspaceEnvelope, decodeWorkspaceEnvelope, encodeCatalogRequest, decodeCatalogResponse,
  encodeCleanupRequest, decodeCleanupResponse, encodeTerminateRequest, decodeTerminateResponse } from "./workspace-wire.mjs?v=2";

export const workspaceRelayProtocol = "termlink.realtime.v1";
const catalogCapability = "host_session_catalog_v1";
export const workspaceRelayHello = {
  role: "android",
  protocol_versions: [1],
  capabilities: ["cumulative_ack", "e2ee_x25519_chacha20poly1305", "flow_control_v1", "lease_v1", catalogCapability],
};
const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const encoder = new TextEncoder();
const maxFrameBytes = 1024 * 1024;
const terminalStates = new Set(["RUNNING", "EXITED", "INTERRUPTED"]);
const maxSequence = (1n << 63n) - 1n;

export async function workspaceRelayRequest(device, csrf, path, signal) {
  return fetch(path, {
    method: "POST", credentials: "same-origin", cache: "no-store", redirect: "error", signal,
    headers: { Accept: "application/json", "X-TermLink-CSRF": csrf, ...await workspaceProof(device, "POST", path) },
  });
}

export function workspaceRelaySocket() {
  const endpoint = new URL("/app/relay/connect", window.location.href);
  endpoint.protocol = endpoint.protocol === "http:" ? "ws:" : "wss:";
  const socket = new WebSocket(endpoint, workspaceRelayProtocol);
  socket.binaryType = "arraybuffer";
  return socket;
}

async function exchangeViaMux({ mux, requiredCapability, envelope, frame, key, expectedType, decode, signal }) {
  const caps = await mux.ensureConnected(signal);
  if (requiredCapability && !caps.has(requiredCapability)) {
    throw new Error("当前服务器或主机尚未启用该工作台操作。");
  }
  return new Promise((resolve, reject) => {
    let completed = false;
    let unsubscribe = () => {};
    function finish(error, result) {
      if (completed) return;
      completed = true;
      signal.removeEventListener("abort", abort);
      unsubscribe();
      if (error) reject(error);
      else resolve(result);
    }
    function abort() { finish(new Error("主机请求超时，请检查电脑连接后重试。")); }
    unsubscribe = mux.subscribe({
      async onFrame(response) {
        if (completed) return;
        if (response.type !== expectedType || response.direction !== 1 || response.sessionID !== envelope.sessionID ||
            response.senderID !== envelope.recipientID || response.recipientID !== envelope.senderID || response.ack !== 0n ||
            response.seq !== envelope.seq || response.keyID.length !== envelope.keyID.length ||
            response.keyID.some((value, index) => value !== envelope.keyID[index])) {
          return;
        }
        try {
          const plaintext = await decryptWorkspacePayload(key, response);
          try { finish(null, decode(plaintext)); } finally { plaintext.fill(0); }
        } catch (error) {
          finish(error);
        }
      },
      onDisconnect() {
        finish(new Error("主机或 Relay 已离线，请检查设备授权和连接状态。"));
      },
    });
    if (signal.aborted) { abort(); return; }
    signal.addEventListener("abort", abort, { once: true });
    try {
      mux.send(frame);
    } catch (error) {
      finish(error);
    }
  });
}

function exchangeCatalog(envelope, frame, key, requestID, signal) {
  const socket = workspaceRelaySocket();
  return new Promise((resolve, reject) => {
    let welcomed = false;
    let completed = false;
    function finish(error, result) {
      if (completed) return;
      completed = true;
      signal.removeEventListener("abort", abort);
      socket.close();
      if (error) reject(error);
      else resolve(result);
    }
    function abort() {
      finish(new Error("获取主机会话超时，请检查电脑连接后重试。"));
    }
    socket.addEventListener("open", () => {
      if (socket.protocol !== workspaceRelayProtocol) {
        finish(new Error("Relay 协议版本不受支持。"));
        return;
      }
      socket.send(JSON.stringify(workspaceRelayHello));
    });
    socket.addEventListener("error", () => finish(new Error("无法建立加密 Relay 连接，请刷新后重试。")));
    socket.addEventListener("close", () => finish(new Error("主机或 Relay 已离线，请检查设备授权和连接状态。")));
    socket.addEventListener("message", async ({ data }) => {
      if (completed) return;
      try {
        if (!welcomed) {
          if (typeof data !== "string" || data.length > 16384) throw new Error("Relay 握手响应无效。");
          const welcome = JSON.parse(data);
          if (welcome.type !== "welcome" || welcome.protocol_version !== 1 || !Array.isArray(welcome.capabilities) ||
              !welcome.capabilities.includes(catalogCapability)) throw new Error("当前服务器不支持加密会话列表。");
          welcomed = true;
          socket.send(frame);
          return;
        }
        if (!(data instanceof ArrayBuffer) || data.byteLength > maxFrameBytes) throw new Error("Relay 响应格式无效。");
        const response = decodeWorkspaceEnvelope(new Uint8Array(data));
        if (response.type !== 89 || response.direction !== 1 || response.sessionID !== envelope.sessionID ||
            response.senderID !== envelope.recipientID || response.recipientID !== envelope.senderID || response.ack !== 0n ||
            response.seq !== envelope.seq || response.keyID.length !== envelope.keyID.length ||
            response.keyID.some((value, index) => value !== envelope.keyID[index])) throw new Error("加密会话列表的主机或请求不匹配。");
        const plaintext = await decryptWorkspacePayload(key, response);
        try {
          const result = decodeCatalogResponse(plaintext);
          if (result.requestID !== requestID || result.errorCode) throw new Error("主机未返回完整的会话列表。");
          for (const item of result.sessions) {
            if (!terminalStates.has(item.lifecycle) || item.processAlive !== (item.lifecycle === "RUNNING") ||
                item.columns < 1 || item.columns > 65535 || item.rows < 1 || item.rows > 65535 ||
                item.lastOutputSeq > maxSequence || item.createdAt < 0n || item.title.length > 4096 ||
                item.shellType.length < 1 || item.shellType.length > 128) {
              throw new Error("主机返回了无效的终端会话状态。");
            }
          }
          finish(null, result.sessions);
        } finally {
          plaintext.fill(0);
        }
      } catch (error) {
        finish(error);
      }
    });
    if (signal.aborted) abort();
    else signal.addEventListener("abort", abort, { once: true });
  });
}

export async function loadWorkspaceCatalog(device, csrf, pcID, cancel, { mux } = {}) {
  const operation = async () => {
    const deadline = AbortSignal.timeout(10000);
    const signal = cancel ? AbortSignal.any([deadline, cancel]) : deadline;
    const host = await loadWorkspaceTerminalHost(device, csrf, pcID, signal);
    const { keyID } = host;
    const keyArgs = [device.exchange.privateKey, host.publicKey, host.deviceID, device.id, pcID, host.epoch];
    let outbound;
    let inbound;
    const requestID = crypto.randomUUID();
    const timestamp = BigInt(Date.now());
    const seq = mux ? mux.nextSequence(pcID) : timestamp;
    const envelope = { type: 88, direction: 2, sessionID: pcID, senderID: device.id, recipientID: host.deviceID,
      seq, ack: 0n, sentAt: timestamp, keyID };
    try {
      outbound = await deriveWorkspaceSessionKey(...keyArgs, 2, keyID);
      inbound = await deriveWorkspaceSessionKey(...keyArgs, 1, keyID);
      const payload = encodeCatalogRequest(requestID);
      let frame;
      try {
        const encrypted = encryptWorkspacePayload(outbound, envelope, payload);
        frame = encodeWorkspaceEnvelope({ ...envelope, ...encrypted });
      } finally {
        payload.fill(0);
      }
      if (mux) {
        return await exchangeViaMux({
          mux, requiredCapability: catalogCapability, envelope, frame, key: inbound, expectedType: 89, signal,
          decode(plaintext) {
            const result = decodeCatalogResponse(plaintext);
            if (result.requestID !== requestID || result.errorCode) throw new Error("主机未返回完整的会话列表。");
            for (const item of result.sessions) {
              if (!terminalStates.has(item.lifecycle) || item.processAlive !== (item.lifecycle === "RUNNING") ||
                  item.columns < 1 || item.columns > 65535 || item.rows < 1 || item.rows > 65535 ||
                  item.lastOutputSeq > maxSequence || item.createdAt < 0n || item.title.length > 4096 ||
                  item.shellType.length < 1 || item.shellType.length > 128) {
                throw new Error("主机返回了无效的终端会话状态。");
              }
            }
            return result.sessions;
          },
        });
      }
      const ticket = await workspaceRelayRequest(device, csrf, "/app/relay/ticket", signal);
      if (ticket.status !== 204) throw new Error("浏览器设备的 Relay 授权已失效，请刷新后重试。");
      return await exchangeCatalog(envelope, frame, inbound, requestID, signal);
    } finally {
      outbound?.fill(0);
      inbound?.fill(0);
    }
  };
  // A browser identity may only own one Relay connection at a time unless using the shared mux.
  if (!mux && navigator.locks) {
    return navigator.locks.request(`termlink-catalog:${device.id}`, { ifAvailable: true }, (lock) => {
      if (!lock) throw new Error("另一个工作台正在读取会话，请稍后重试。");
      return operation();
    });
  }
  return operation();
}

export async function loadWorkspaceTerminalHost(device, csrf, pcID, signal) {
  if (!uuid.test(pcID)) throw new Error("电脑标识无效。");
  const response = await workspaceRelayRequest(device, csrf, `/app/pcs/${pcID}/catalog-host`, signal);
  if (!response.ok) throw new Error("无法获取已授权的电脑连接，请检查电脑是否在线、已启用远程访问并支持会话列表。");
  const host = await response.json();
  if (typeof host.key_epoch !== "string" || !/^[1-9]\d{0,18}$/.test(host.key_epoch) || BigInt(host.key_epoch) > maxSequence ||
      typeof host.device_id !== "string" || !uuid.test(host.device_id) ||
      typeof host.exchange_public_key !== "string" || !/^[A-Za-z0-9+/]{43}=$/.test(host.exchange_public_key)) {
    throw new Error("服务器返回的电脑公钥或密钥版本无效。");
  }
  return { deviceID: host.device_id, epoch: BigInt(host.key_epoch),
    publicKey: Uint8Array.from(atob(host.exchange_public_key), (value) => value.charCodeAt(0)),
    keyID: encoder.encode(`epoch-${host.key_epoch.padStart(8, "0")}`) };
}

function exchangeSingleFrame({ capabilities, requiredCapability, envelope, frame, key, expectedType, decode, signal }) {
  const socket = workspaceRelaySocket();
  return new Promise((resolve, reject) => {
    let welcomed = false;
    let completed = false;
    function finish(error, result) {
      if (completed) return;
      completed = true;
      signal.removeEventListener("abort", abort);
      socket.close();
      if (error) reject(error);
      else resolve(result);
    }
    function abort() { finish(new Error("主机请求超时，请检查电脑连接后重试。")); }
    socket.addEventListener("open", () => {
      if (socket.protocol !== workspaceRelayProtocol) { finish(new Error("Relay 协议版本不受支持。")); return; }
      socket.send(JSON.stringify({ ...workspaceRelayHello, capabilities }));
    });
    socket.addEventListener("error", () => finish(new Error("无法建立加密 Relay 连接，请刷新后重试。")));
    socket.addEventListener("close", () => finish(new Error("主机或 Relay 已离线，请检查设备授权和连接状态。")));
    socket.addEventListener("message", async ({ data }) => {
      if (completed) return;
      try {
        if (!welcomed) {
          if (typeof data !== "string" || data.length > 16384) throw new Error("Relay 握手响应无效。");
          const welcome = JSON.parse(data);
          if (welcome.type !== "welcome" || welcome.protocol_version !== 1 || !Array.isArray(welcome.capabilities) ||
              (requiredCapability && !welcome.capabilities.includes(requiredCapability))) {
            throw new Error("当前服务器或主机尚未启用该工作台操作。");
          }
          welcomed = true;
          socket.send(frame);
          return;
        }
        if (!(data instanceof ArrayBuffer) || data.byteLength > maxFrameBytes) throw new Error("Relay 响应格式无效。");
        const response = decodeWorkspaceEnvelope(new Uint8Array(data));
        if (response.type !== expectedType || response.direction !== 1 || response.sessionID !== envelope.sessionID ||
            response.senderID !== envelope.recipientID || response.recipientID !== envelope.senderID || response.ack !== 0n ||
            response.seq !== envelope.seq || response.keyID.length !== envelope.keyID.length ||
            response.keyID.some((value, index) => value !== envelope.keyID[index])) {
          throw new Error("主机响应的身份、会话或请求序号不匹配。");
        }
        const plaintext = await decryptWorkspacePayload(key, response);
        try {
          finish(null, decode(plaintext));
        } finally {
          plaintext.fill(0);
        }
      } catch (error) {
        finish(error);
      }
    });
    if (signal.aborted) abort();
    else signal.addEventListener("abort", abort, { once: true });
  });
}

export async function cleanupWorkspaceSessions(device, csrf, pcID, sessionIDs, cancel, { mux } = {}) {
  const operation = async () => {
    const deadline = AbortSignal.timeout(12000);
    const signal = cancel ? AbortSignal.any([deadline, cancel]) : deadline;
    const host = await loadWorkspaceTerminalHost(device, csrf, pcID, signal);
    const { keyID } = host;
    const keyArgs = [device.exchange.privateKey, host.publicKey, host.deviceID, device.id, pcID, host.epoch];
    let outbound, inbound;
    const requestID = crypto.randomUUID();
    const timestamp = BigInt(Date.now());
    const seq = mux ? mux.nextSequence(pcID) : timestamp;
    const envelope = { type: 90, direction: 2, sessionID: pcID, senderID: device.id, recipientID: host.deviceID,
      seq, ack: 0n, sentAt: timestamp, keyID };
    try {
      outbound = await deriveWorkspaceSessionKey(...keyArgs, 2, keyID);
      inbound = await deriveWorkspaceSessionKey(...keyArgs, 1, keyID);
      const payload = encodeCleanupRequest(requestID, sessionIDs);
      let frame;
      try {
        const encrypted = encryptWorkspacePayload(outbound, envelope, payload);
        frame = encodeWorkspaceEnvelope({ ...envelope, ...encrypted });
      } finally {
        payload.fill(0);
      }
      const decode = (plain) => {
        const decoded = decodeCleanupResponse(plain);
        if (decoded.requestID !== requestID) throw new Error("清理会话响应不匹配。");
        if (decoded.errorCode) throw new Error(`清理会话失败（${decoded.errorCode}）。`);
        return decoded.results;
      };
      if (mux) {
        return await exchangeViaMux({
          mux, requiredCapability: "host_session_cleanup_v1", envelope, frame, key: inbound, expectedType: 91, signal, decode,
        });
      }
      const ticket = await workspaceRelayRequest(device, csrf, "/app/relay/ticket", signal);
      if (ticket.status !== 204) throw new Error("浏览器设备的 Relay 授权已失效，请刷新后重试。");
      const result = await exchangeSingleFrame({
        capabilities: [...workspaceRelayHello.capabilities, "host_session_cleanup_v1"],
        requiredCapability: "host_session_cleanup_v1",
        envelope, frame, key: inbound, expectedType: 91, signal, decode,
      });
      return result;
    } finally {
      outbound?.fill(0);
      inbound?.fill(0);
    }
  };
  if (!mux && navigator.locks) {
    return navigator.locks.request(`termlink-catalog:${device.id}`, { ifAvailable: true }, (lock) => {
      if (!lock) throw new Error("另一个工作台连接正在运行，请稍后重试。");
      return operation();
    });
  }
  return operation();
}

export async function terminateWorkspaceSession(device, csrf, pcID, sessionID, cancel, { mux } = {}) {
  if (!uuid.test(sessionID)) throw new Error("会话标识无效。");
  const operation = async () => {
    const deadline = AbortSignal.timeout(12000);
    const signal = cancel ? AbortSignal.any([deadline, cancel]) : deadline;
    const host = await loadWorkspaceTerminalHost(device, csrf, pcID, signal);
    const { keyID } = host;
    const keyArgs = [device.exchange.privateKey, host.publicKey, host.deviceID, device.id, sessionID, host.epoch];
    let outbound, inbound;
    const requestID = crypto.randomUUID();
    const timestamp = BigInt(Date.now());
    const seq = mux ? mux.nextSequence(sessionID) : timestamp;
    const envelope = { type: 83, direction: 2, sessionID, senderID: device.id, recipientID: host.deviceID,
      seq, ack: 0n, sentAt: timestamp, keyID };
    try {
      outbound = await deriveWorkspaceSessionKey(...keyArgs, 2, keyID);
      inbound = await deriveWorkspaceSessionKey(...keyArgs, 1, keyID);
      const payload = encodeTerminateRequest(requestID, "USER_REQUESTED");
      let frame;
      try {
        const encrypted = encryptWorkspacePayload(outbound, envelope, payload);
        frame = encodeWorkspaceEnvelope({ ...envelope, ...encrypted });
      } finally {
        payload.fill(0);
      }
      const decode = (plain) => {
        const decoded = decodeTerminateResponse(plain);
        if (decoded.requestID !== requestID) throw new Error("结束会话响应不匹配。");
        if (!decoded.accepted) throw new Error(`无法结束会话（${decoded.errorCode || "REJECTED"}）。`);
        return decoded;
      };
      if (mux) {
        return await exchangeViaMux({
          mux, requiredCapability: "host_history_v1", envelope, frame, key: inbound, expectedType: 87, signal, decode,
        });
      }
      const ticket = await workspaceRelayRequest(device, csrf, "/app/relay/ticket", signal);
      if (ticket.status !== 204) throw new Error("浏览器设备的 Relay 授权已失效，请刷新后重试。");
      return await exchangeSingleFrame({
        capabilities: [...workspaceRelayHello.capabilities, "host_history_v1", "terminal_attach_v1"],
        requiredCapability: "host_history_v1",
        envelope, frame, key: inbound, expectedType: 87, signal, decode,
      });
    } finally {
      outbound?.fill(0);
      inbound?.fill(0);
    }
  };
  if (!mux && navigator.locks) {
    return navigator.locks.request(`termlink-catalog:${device.id}`, { ifAvailable: true }, (lock) => {
      if (!lock) throw new Error("另一个工作台连接正在运行，请稍后重试。");
      return operation();
    });
  }
  return operation();
}
