// SPDX-License-Identifier: GPL-3.0-only
import { createWorkspaceTerminalCore } from "./workspace-terminal-core.mjs?v=1";
import { workspaceTerminalViewport } from "./workspace-terminal-frame.mjs?v=1";
import { createWorkspaceSnapshotCollector } from "./workspace-history.mjs?v=1";
import { deriveWorkspacePairwiseKey, deriveWorkspaceSessionKey, encryptWorkspacePayload, decryptWorkspacePayload } from "./workspace-crypto.mjs?v=1";
import { loadWorkspaceTerminalHost, workspaceRelayHello, workspaceRelayProtocol, workspaceRelayRequest, workspaceRelaySocket } from "./workspace-relay.mjs?v=3";
import { decodeInputResult, decodeLeasePayload, decodeOutputChunk, decodeResizeResponse, decodeTerminalAttachResult, decodeTerminateResponse,
  decodeWorkspaceEnvelope, decodeWorkspacePresentation, decodeWorkspaceResize,
  encodeFlowControl, encodeHostHistoryChunkAck, encodeInputEvent, encodeLatestSnapshotRequest, encodeOutputAck,
  encodeResizeRequest, encodeSubscribe, encodeTerminateRequest, encodeWorkspaceEnvelope } from "./workspace-wire.mjs?v=2";

const stateContract = "terminal_state_2_21_v2";
const relayCapabilities = ["host_history_v1", "terminal_attach_v1", "terminal_snapshot_v2"];
const subscriberCapabilities = [stateContract, ...relayCapabilities];
const ordered = new Set([10, 11, 20, 23, 31, 32, 41, 63, 70, 71, 72, 73, 74, 80, 81, 82]);
const maxFrameBytes = 1 << 20;
const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
let nextRequestSequence = 0n;
let cachedWasmModulePromise = null;
const sessionInputSequences = new Map();
const sessionLocalInputEpochs = new Map();
const inputSeqStoragePrefix = "termlink:input-seq:";

function loadPersistedInputSeq(sessionID) {
  let persisted = 0n;
  try {
    const raw = globalThis.localStorage?.getItem(inputSeqStoragePrefix + sessionID);
    if (raw && /^[1-9]\d{0,19}$/.test(raw)) persisted = BigInt(raw);
  } catch { /* storage unavailable */ }
  return persisted;
}

function savePersistedInputSeq(sessionID, seq) {
  try {
    globalThis.localStorage?.setItem(inputSeqStoragePrefix + sessionID, seq.toString());
  } catch { /* storage unavailable */ }
}

function loadCachedWasmModule(signal) {
  if (!cachedWasmModulePromise) {
    cachedWasmModulePromise = (async () => {
      const response = await fetch("/assets/workspace-terminal-core.wasm", {
        credentials: "same-origin", redirect: "error",
        signal: AbortSignal.any([signal, AbortSignal.timeout(15000)]),
      });
      if (!response.ok) throw new Error("服务端未提供浏览器终端核心。");
      return WebAssembly.compileStreaming(response);
    })().catch((err) => {
      cachedWasmModulePromise = null;
      throw err;
    });
  }
  return cachedWasmModulePromise;
}

class WorkspaceTerminalInterrupted extends Error {}

async function runTerminal(module, device, csrf, pcID, sessionID, { signal, onStatus, onFrame, onHistory, onControl, onLeaseRevoked, snapshotOnly, mux }) {
  const requestSignal = AbortSignal.any([signal, AbortSignal.timeout(12000)]);
  const host = await loadWorkspaceTerminalHost(device, csrf, pcID, requestSignal);
  const terminal = await createWorkspaceTerminalCore(module);
  let pairwise, inbound, outbound;
  try {
    const keyArgs = [device.exchange.privateKey, host.publicKey, host.deviceID, device.id];
    pairwise = await deriveWorkspacePairwiseKey(...keyArgs, host.epoch);
    inbound = await deriveWorkspaceSessionKey(...keyArgs, sessionID, host.epoch, 1, host.keyID);
    outbound = await deriveWorkspaceSessionKey(...keyArgs, sessionID, host.epoch, 2, host.keyID);
    const publicKey = new Uint8Array(await crypto.subtle.exportKey("raw", device.exchange.publicKey));
    let socket = null;
    if (mux) {
      const caps = await mux.ensureConnected(requestSignal);
      if (!relayCapabilities.every((capability) => caps.has(capability))) {
        throw new Error("当前服务器未启用浏览器终端。");
      }
      signal.throwIfAborted();
    } else {
      const ticket = await workspaceRelayRequest(device, csrf, "/app/relay/ticket", requestSignal);
      if (ticket.status !== 204) throw new Error("浏览器设备的 Relay 授权已失效，请刷新后重试。");
      signal.throwIfAborted();
      socket = workspaceRelaySocket();
    }
    const attachID = crypto.randomUUID();
    const snapshotID = crypto.randomUUID();
    const snapshot = createWorkspaceSnapshotCollector(snapshotID);
    let queue = Promise.resolve();
    try {
      return await new Promise((resolve, reject) => {
        let stage = "welcome";
        let deadline;
        let queuedBytes = 0;
        let ack = 0n;
        let attachSequence, snapshotRequestSequence;
        let subscribed = false;
        const pendingInputs = new Map();
        const pendingResizes = new Map();
        const pendingTerminates = new Map();

        function nextSessionInputSeq() {
          const clockBase = BigInt(Date.now()) << 10n;
          const memPrev = sessionInputSequences.get(sessionID) || 0n;
          const storedPrev = memPrev === 0n ? loadPersistedInputSeq(sessionID) : 0n;
          const base = memPrev > storedPrev ? memPrev : storedPrev;
          const next = clockBase > base ? clockBase : base + 1n;
          sessionInputSequences.set(sessionID, next);
          savePersistedInputSeq(sessionID, next);
          return next;
        }

        function currentLocalInputEpoch() {
          return sessionLocalInputEpochs.get(sessionID) || 0n;
        }

        function rejectPending(reason) {
          for (const entry of pendingInputs.values()) entry.reject(reason);
          pendingInputs.clear();
          for (const entry of pendingResizes.values()) entry.reject(reason);
          pendingResizes.clear();
          for (const entry of pendingTerminates.values()) entry.reject(reason);
          pendingTerminates.clear();
        }

        function isTransportOpen() {
          return mux ? mux.isOpen() : Boolean(socket && socket.readyState === WebSocket.OPEN);
        }

        function createControl() {
          return {
            sendInput(lease, rawBytes) {
              if (stage !== "live" || !isTransportOpen()) return Promise.reject(new Error("终端未处于实时连接状态。"));
              if (!lease || !lease.lease_id || !lease.version) return Promise.reject(new Error("尚未获得终端控制租约。"));
              const inputID = crypto.randomUUID();
              const input = rawBytes instanceof Uint8Array ? rawBytes : new TextEncoder().encode(String(rawBytes));
              if (!input.length) return Promise.resolve({ accepted: true, reasonCode: "" });
              const inputSeq = nextSessionInputSeq();
              const observedLocalInputEpoch = currentLocalInputEpoch();
              return new Promise((resolve, reject) => {
                const timer = setTimeout(() => {
                  pendingInputs.delete(inputID);
                  reject(new Error("终端输入确认超时。"));
                }, 8000);
                pendingInputs.set(inputID, {
                  resolve(value) { clearTimeout(timer); resolve(value); },
                  reject(err) { clearTimeout(timer); reject(err); },
                });
                try {
                  send(30, encodeInputEvent({
                    inputID, leaseID: lease.lease_id, leaseVersion: BigInt(lease.version),
                    inputSeq, input, observedLocalInputEpoch,
                  }), 0n);
                } catch (err) {
                  clearTimeout(timer);
                  pendingInputs.delete(inputID);
                  reject(err);
                }
              });
            },
            sendResize(lease, columns, rows, restore = false) {
              if (stage !== "live" || !isTransportOpen()) return Promise.reject(new Error("终端未处于实时连接状态。"));
              if (!lease || !lease.lease_id || !lease.version) return Promise.reject(new Error("尚未获得终端控制租约。"));
              const requestID = crypto.randomUUID();
              const observedLocalInputEpoch = currentLocalInputEpoch();
              return new Promise((resolve, reject) => {
                const timer = setTimeout(() => {
                  pendingResizes.delete(requestID);
                  reject(new Error("调整终端尺寸超时。"));
                }, 8000);
                pendingResizes.set(requestID, {
                  resolve(value) { clearTimeout(timer); resolve(value); },
                  reject(err) { clearTimeout(timer); reject(err); },
                });
                try {
                  send(40, encodeResizeRequest({
                    columns, rows, leaseID: lease.lease_id, leaseVersion: BigInt(lease.version),
                    requestID, restore, observedLocalInputEpoch, expiresAtMs: BigInt(Date.now() + 10000),
                  }), 0n);
                } catch (err) {
                  clearTimeout(timer);
                  pendingResizes.delete(requestID);
                  reject(err);
                }
              });
            },
            terminate() {
              if (stage !== "live" || !isTransportOpen()) return Promise.reject(new Error("终端未处于实时连接状态。"));
              const requestID = crypto.randomUUID();
              return new Promise((resolve, reject) => {
                const timer = setTimeout(() => {
                  pendingTerminates.delete(requestID);
                  reject(new Error("结束终端会话超时。"));
                }, 10000);
                pendingTerminates.set(requestID, {
                  resolve(value) { clearTimeout(timer); resolve(value); },
                  reject(err) { clearTimeout(timer); reject(err); },
                });
                try {
                  send(83, encodeTerminateRequest(requestID, "USER_REQUESTED"), 0n);
                } catch (err) {
                  clearTimeout(timer);
                  pendingTerminates.delete(requestID);
                  reject(err);
                }
              });
            },
          };
        }

        function armTimeout(delay, message) {
          clearTimeout(deadline);
          deadline = setTimeout(() => finish(new WorkspaceTerminalInterrupted(message)), delay);
        }

        let ackPendingCount = 0;
        let ackFlushTimer = null;
        let unsubscribeMux = () => {};

        function flushAckNow() {
          clearTimeout(ackFlushTimer);
          ackFlushTimer = null;
          if (ackPendingCount > 0 && stage === "live" && isTransportOpen()) {
            ackPendingCount = 0;
            try { send(21, encodeOutputAck(ack), ack); } catch { /* ignore */ }
          }
        }

        function scheduleAck() {
          ackPendingCount += 1;
          if (ackPendingCount >= 16) {
            flushAckNow();
          } else if (!ackFlushTimer) {
            ackFlushTimer = setTimeout(flushAckNow, 80);
          }
        }

        function send(type, payload, cumulative = 0n) {
          try {
            const sentAt = BigInt(Date.now());
            let seq;
            if (mux) {
              seq = mux.nextSequence(sessionID);
            } else {
              const clockSequence = sentAt << 10n;
              nextRequestSequence = clockSequence > nextRequestSequence ? clockSequence : nextRequestSequence + 1n;
              seq = nextRequestSequence;
            }
            const envelope = { type, direction: 2, sessionID, senderID: device.id, recipientID: host.deviceID,
              seq, ack: cumulative, sentAt, keyID: host.keyID };
            const sealed = encryptWorkspacePayload(outbound, envelope, payload);
            const encoded = encodeWorkspaceEnvelope({ ...envelope, ...sealed });
            if (mux) mux.send(encoded);
            else socket.send(encoded);
            return envelope.seq;
          } finally {
            payload.fill(0);
          }
        }

        function flow(paused, epoch) {
          send(22, encodeFlowControl({ highestContiguousSeq: ack, maxUnackedEvents: paused ? 0 : 32,
            maxUnackedWireBytes: paused ? 0n : BigInt(maxFrameBytes), paused, controlEpoch: epoch }), ack);
        }

        function finish(error, reason) {
          if (stage === "closed") return;
          flushAckNow();
          stage = "closed";
          clearTimeout(deadline);
          clearTimeout(ackFlushTimer);
          ackFlushTimer = null;
          signal.removeEventListener("abort", abort);
          unsubscribeMux();
          rejectPending(error || new Error("终端连接已关闭。"));
          onControl?.(null);
          if (subscribed && isTransportOpen()) {
            try { send(13, new Uint8Array()); } catch { /* The socket may be closing. */ }
          }
          if (!mux && socket) socket.close();
          if (error) reject(error);
          else resolve(reason);
        }

        const abort = () => finish(signal.reason);
        const disconnected = () => finish(new WorkspaceTerminalInterrupted("主机或 Relay 连接已中断。"));

        async function receive(data) {
          if (stage === "closed") return;
          if (stage === "welcome") {
            if (typeof data !== "string" || data.length > 16384) throw new Error("Relay 握手响应无效。");
            const welcome = JSON.parse(data);
            if (welcome.type !== "welcome" || welcome.protocol_version !== 1 || !Array.isArray(welcome.capabilities) ||
                !relayCapabilities.every((capability) => welcome.capabilities.includes(capability))) {
              throw new Error("当前服务器未启用浏览器终端。");
            }
            stage = "attach";
            attachSequence = send(12, encodeSubscribe({ requestID: attachID, resumeFromSeq: 0n,
              subscriberExchangePublicKey: publicKey, subscriberCapabilities }));
            subscribed = true;
            return;
          }
          if (!(data instanceof ArrayBuffer) || data.byteLength > maxFrameBytes) throw new Error("无效的终端消息。");
          const frame = decodeWorkspaceEnvelope(new Uint8Array(data));
          if (frame.direction !== 1 || frame.sessionID !== sessionID || frame.senderID !== host.deviceID ||
              frame.recipientID !== device.id || frame.ack !== 0n || frame.keyID.length !== host.keyID.length ||
              frame.keyID.some((value, index) => value !== host.keyID[index])) {
            throw new Error("终端消息的主机、会话或密钥版本不匹配。");
          }
          if (frame.type !== 94 && frame.type !== 85 && frame.type !== 42 && frame.type !== 87 && !ordered.has(frame.type)) return;
          const plain = await decryptWorkspacePayload(inbound, frame);
          try {
            if (stage === "closed") return;
            if (frame.type === 42) {
              const res = decodeResizeResponse(plain);
              const pending = pendingResizes.get(res.requestID);
              if (pending) {
                pendingResizes.delete(res.requestID);
                if (res.errorCode) pending.reject(new Error(`调整尺寸失败（${res.errorCode}）。`));
                else pending.resolve(res);
              }
              return;
            }
            if (frame.type === 87) {
              const res = decodeTerminateResponse(plain);
              const pending = pendingTerminates.get(res.requestID);
              if (pending) {
                pendingTerminates.delete(res.requestID);
                if (!res.accepted) pending.reject(new Error(`结束会话失败（${res.errorCode || "REJECTED"}）。`));
                else pending.resolve(res);
              }
              return;
            }
            if (frame.type === 94) {
              const result = decodeTerminalAttachResult(plain);
              if (result.requestID !== attachID || frame.seq !== attachSequence) {
                if (stage === "attach") throw new Error("主机订阅响应与当前请求不匹配。");
                return;
              }
              if (result.errorCode === "SESSION_NOT_FOUND") throw new Error("主机已找不到此会话，请刷新会话列表。");
              if (result.errorCode || result.requiredState !== stateContract) {
                throw new Error("此主机的终端状态格式暂不支持浏览器查看。");
              }
              if (stage !== "attach") throw new WorkspaceTerminalInterrupted("主机恢复连接，正在重新获取终端快照。");
              stage = "snapshot";
              onStatus("restoring");
              armTimeout(90000, "恢复终端快照超时，请检查主机连接。");
              flow(true, 1n);
              snapshotRequestSequence = send(84, encodeLatestSnapshotRequest({ requestID: snapshotID, subscriberCapabilities }));
            } else if (frame.type === 85) {
              if (stage !== "snapshot") return;
              const receipt = snapshot.accept(plain);
              send(86, encodeHostHistoryChunkAck(receipt));
              if (!receipt.complete) return;
              const restored = await snapshot.restore(terminal, pairwise, { stateContract, sessionID,
                pcDeviceID: host.deviceID, recipientDeviceID: device.id, keyEpoch: host.epoch });
              if (stage === "closed") return;
              // Windows echoes the request sequence. Portable Agents use the snapshot cursor.
              if (frame.seq !== snapshotRequestSequence && frame.seq !== restored.snapshotSequence) {
                throw new Error("主机快照与请求序号不匹配。");
              }
              if (typeof restored.observedLocalInputEpoch === "bigint" && restored.observedLocalInputEpoch > currentLocalInputEpoch()) {
                sessionLocalInputEpochs.set(sessionID, restored.observedLocalInputEpoch);
              }
              onFrame(workspaceTerminalViewport(terminal.renderFrame()));
              ack = restored.snapshotSequence;
              send(21, encodeOutputAck(ack), ack);
              if (snapshotOnly) {
                finish(null, "archived");
                return;
              }
              flow(false, 2n);
              clearTimeout(deadline);
              stage = "live";
              onHistory?.({ begin: () => terminal.beginHistory(),
                read: (offset) => workspaceTerminalViewport(terminal.renderHistory(offset)),
                end: () => terminal.endHistory() });
              onControl?.(createControl());
              onStatus("live");
            } else if (stage === "live" && frame.seq > ack) {
              if (frame.type === 23 || frame.seq !== ack + 1n) {
                throw new WorkspaceTerminalInterrupted("检测到输出缺口，正在重新获取主机快照。");
              }
              if (frame.type === 20) {
                const { output } = decodeOutputChunk(plain, frame.seq);
                try { terminal.applyOutput(frame.seq, output); } finally { output.fill(0); }
              } else if (frame.type === 31 || frame.type === 32) {
                const res = decodeInputResult(plain);
                const pending = pendingInputs.get(res.inputID);
                if (pending) {
                  pendingInputs.delete(res.inputID);
                  if (res.accepted) pending.resolve(res);
                  else pending.reject(new Error(`输入被拒绝（${res.reasonCode || "REJECTED"}）。`));
                }
                terminal.advance(frame.seq);
              } else if (frame.type === 41) {
                const { columns, rows } = decodeWorkspaceResize(plain);
                terminal.applyResize(frame.seq, columns, rows);
              } else if (frame.type === 63) {
                const revoked = decodeLeasePayload(plain);
                if (revoked.localInputEpoch > currentLocalInputEpoch()) {
                  sessionLocalInputEpochs.set(sessionID, revoked.localInputEpoch);
                }
                terminal.advance(frame.seq);
                onLeaseRevoked?.(revoked);
              } else if (frame.type === 71 || frame.type === 72) {
                terminal.applyPresentation(frame.seq, frame.type === 71 ? 5 : 6, decodeWorkspacePresentation(plain));
              } else if (frame.type === 74) {
                throw new Error("此会话需要浏览器尚未支持的终端图形捕获。");
              } else {
                terminal.advance(frame.seq);
              }
              onFrame(workspaceTerminalViewport(terminal.renderFrame()));
              ack = frame.seq;
              if (frame.type === 81 || frame.type === 11 || frame.type === 82) {
                ackPendingCount += 1;
                flushAckNow();
              } else {
                scheduleAck();
              }
              if (frame.type === 81) finish(null, "interrupted");
              if (frame.type === 11 || frame.type === 82) finish(null, "ended");
            }
          } finally {
            plain.fill(0);
          }
        }

        if (mux) {
          stage = "attach";
          unsubscribeMux = mux.subscribe({
            onFrame(envelope, raw) {
              if (stage === "closed" || envelope.sessionID !== sessionID) return;
              const bytes = raw.byteLength;
              if (queuedBytes + bytes > 4 * maxFrameBytes) {
                finish(new WorkspaceTerminalInterrupted("浏览器终端接收队列超限。"));
                return;
              }
              queuedBytes += bytes;
              const copy = raw.buffer.slice(raw.byteOffset, raw.byteOffset + raw.byteLength);
              queue = queue.then(() => receive(copy)).catch(finish).finally(() => { queuedBytes -= bytes; });
            },
            onDisconnect: disconnected,
          });
          attachSequence = send(12, encodeSubscribe({ requestID: attachID, resumeFromSeq: 0n,
            subscriberExchangePublicKey: publicKey, subscriberCapabilities }));
          subscribed = true;
        } else {
          socket.addEventListener("open", () => {
            if (stage === "closed") return;
            if (socket.protocol !== workspaceRelayProtocol) {
              finish(new Error("Relay 协议版本不受支持。"));
              return;
            }
            socket.send(JSON.stringify({ ...workspaceRelayHello, capabilities: [...workspaceRelayHello.capabilities, ...relayCapabilities] }));
          });
          socket.addEventListener("close", disconnected);
          socket.addEventListener("error", disconnected);
          socket.addEventListener("message", ({ data }) => {
            if (stage === "closed") return;
            const bytes = typeof data === "string" ? data.length * 2 : data.byteLength;
            if (!Number.isInteger(bytes) || queuedBytes + bytes > 4 * maxFrameBytes) {
              finish(new WorkspaceTerminalInterrupted("浏览器终端接收队列超限。"));
              return;
            }
            queuedBytes += bytes;
            queue = queue.then(() => receive(data)).catch(finish).finally(() => { queuedBytes -= bytes; });
          });
        }
        armTimeout(12000, "主机终端订阅超时，请检查电脑连接。");
        if (signal.aborted) abort();
        else signal.addEventListener("abort", abort, { once: true });
      });
    } finally {
      await queue;
      snapshot.close();
    }
  } finally {
    pairwise?.fill(0);
    inbound?.fill(0);
    outbound?.fill(0);
    try { onHistory?.(null); } finally { terminal.close(); }
  }
}

export async function acquireWorkspaceLease(device, csrf, sessionID, signal) {
  if (!uuid.test(sessionID)) throw new Error("会话标识无效。");
  const response = await workspaceRelayRequest(device, csrf, `/app/sessions/${sessionID}/lease`, signal);
  if (!response.ok) {
    const err = await response.json().catch(() => ({}));
    throw new Error(err.state === "LEASE_CONFLICT" ? "其他设备正持有此会话控制权。" : "无法申请终端控制权。");
  }
  return response.json();
}

export async function renewWorkspaceLease(device, csrf, sessionID, leaseID, signal) {
  if (!uuid.test(sessionID) || !uuid.test(leaseID)) throw new Error("租约标识无效。");
  const response = await workspaceRelayRequest(device, csrf, `/app/sessions/${sessionID}/lease/${leaseID}/renew`, signal);
  if (!response.ok) throw new Error("终端控制租约已失效，请重新申请控制权。");
  return response.json();
}

export async function releaseWorkspaceLease(device, csrf, sessionID, leaseID, signal) {
  if (!uuid.test(sessionID) || !uuid.test(leaseID)) return;
  try { await workspaceRelayRequest(device, csrf, `/app/sessions/${sessionID}/lease/${leaseID}/release`, signal); } catch { /* Best-effort release. */ }
}

export async function openWorkspaceTerminal(device, csrf, pcID, sessionID, { signal, onStatus, onFrame, onHistory, onControl, onLeaseRevoked, snapshotOnly = false, mux = null }) {
  if (!uuid.test(sessionID)) throw new Error("会话标识无效。");
  const operation = async () => {
    onStatus("connecting");
    const module = mux ? await loadCachedWasmModule(signal) : await (async () => {
      const response = await fetch("/assets/workspace-terminal-core.wasm", { credentials: "same-origin", redirect: "error",
        signal: AbortSignal.any([signal, AbortSignal.timeout(15000)]) });
      if (!response.ok) throw new Error("服务端未提供浏览器终端核心。");
      return WebAssembly.compileStreaming(response);
    })();
    let consecutiveFailures = 0;
    for (;;) {
      signal.throwIfAborted();
      let liveSince;
      try {
        return await runTerminal(module, device, csrf, pcID, sessionID, { signal, onFrame, onHistory, onControl, onLeaseRevoked, snapshotOnly, mux, onStatus(status) {
          if (status === "live") liveSince = performance.now();
          onStatus(status);
        } });
      } catch (error) {
        if (liveSince !== undefined && performance.now() - liveSince > 30000) consecutiveFailures = 0;
        if (signal.aborted || !(error instanceof WorkspaceTerminalInterrupted) || ++consecutiveFailures > 3) throw error;
        onStatus("connecting");
        await new Promise((resolve) => setTimeout(resolve, 500 * consecutiveFailures));
      }
    }
  };
  if (mux || !navigator.locks) return operation();
  return navigator.locks.request(`termlink-catalog:${device.id}`, { ifAvailable: true }, (lock) => {
    if (!lock) throw new Error("另一个工作台正在使用当前浏览器设备，请先关闭该连接。");
    return operation();
  });
}
