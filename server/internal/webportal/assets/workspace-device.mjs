const databaseName = "termlink-workspace-device";
const deviceStore = "devices";
const canonicalUUID = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const encoder = new TextEncoder();

function workspaceCrypto() {
  if (globalThis.isSecureContext !== true) {
    throw new Error("浏览器设备功能需要安全连接，请通过 HTTPS 打开工作台。");
  }
  if (!globalThis.crypto?.subtle || typeof globalThis.crypto.randomUUID !== "function" ||
      typeof globalThis.CryptoKey !== "function") {
    throw new Error("当前浏览器不支持设备所需的加密功能，请更新浏览器后重试。");
  }
  return globalThis.crypto;
}

function storageError(cause) {
  return new Error("无法读取或保存浏览器设备，请检查此站点的本地存储权限后重试。", { cause });
}

function checkAccountID(accountID) {
  if (typeof accountID !== "string" || !canonicalUUID.test(accountID)) {
    throw new Error("账号标识无效，请刷新工作台后重试。");
  }
}

function openDatabase(accountID) {
  checkAccountID(accountID);
  return new Promise((resolve, reject) => {
    let request;
    try {
      const indexedDB = globalThis.indexedDB;
      if (!indexedDB) {
        reject(new Error("当前浏览器不支持浏览器设备存储，请更新浏览器后重试。"));
        return;
      }
      request = indexedDB.open(databaseName, 1);
    } catch (cause) {
      reject(storageError(cause));
      return;
    }
    let blocked = false;
    request.onupgradeneeded = () => request.result.createObjectStore(deviceStore);
    request.onerror = () => reject(storageError(request.error));
    request.onblocked = () => {
      blocked = true;
      reject(new Error("浏览器设备存储正在被其他标签页占用，请关闭其他工作台标签页后重试。"));
    };
    request.onsuccess = () => {
      const database = request.result;
      database.onversionchange = () => database.close();
      if (blocked) database.close();
      else resolve(database);
    };
  });
}

function readOrAddDevice(database, accountID, candidate) {
  return new Promise((resolve, reject) => {
    const transaction = candidate
      ? database.transaction(deviceStore, "readwrite", { durability: "strict" })
      : database.transaction(deviceStore, "readonly");
    let device;
    let abortCause;
    transaction.oncomplete = () => resolve(device);
    transaction.onabort = () => reject(abortCause ?? transaction.error);
    if (candidate && transaction.durability !== "strict") {
      abortCause = new DOMException("Strict IndexedDB durability is unavailable", "NotSupportedError");
      transaction.abort();
      return;
    }
    const store = transaction.objectStore(deviceStore);
    const request = store.get(accountID);
    request.onsuccess = () => {
      device = request.result;
      if (device !== undefined || !candidate) return;
      // Readwrite transactions serialize this second check and insert across tabs.
      try {
        store.add(candidate, accountID);
        device = candidate;
      } catch (cause) {
        abortCause = cause;
        transaction.abort();
      }
    };
  }).catch((cause) => {
    if (cause?.name === "NotSupportedError") {
      throw new Error("当前浏览器不支持可靠保存设备密钥，请更新浏览器后重试。", { cause });
    }
    throw storageError(cause);
  });
}

function checkDevice(device) {
  const validPair = (pair, algorithm) =>
    pair?.privateKey instanceof CryptoKey && pair.privateKey.type === "private" &&
    pair.privateKey.algorithm.name === algorithm && !pair.privateKey.extractable &&
    pair.publicKey instanceof CryptoKey && pair.publicKey.type === "public" &&
    pair.publicKey.algorithm.name === algorithm && pair.publicKey.extractable;
  if (typeof device?.id !== "string" || !canonicalUUID.test(device.id) ||
      !validPair(device.signing, "Ed25519") || !validPair(device.exchange, "X25519")) {
    throw new Error("浏览器设备身份或密钥无效，请检查此站点的本地存储。");
  }
  return device;
}

export async function loadWorkspaceDevice(accountID) {
  workspaceCrypto();
  const database = await openDatabase(accountID);
  try {
    const device = await readOrAddDevice(database, accountID);
    return device === undefined ? null : checkDevice(device);
  } finally {
    database.close();
  }
}

export async function createWorkspaceDevice(accountID) {
  const crypto = workspaceCrypto();
  const database = await openDatabase(accountID);
  try {
    const existing = await readOrAddDevice(database, accountID);
    if (existing !== undefined) return checkDevice(existing);

    let signing;
    let exchange;
    try {
      [signing, exchange] = await Promise.all([
        crypto.subtle.generateKey("Ed25519", false, ["sign", "verify"]),
        crypto.subtle.generateKey("X25519", false, ["deriveBits"]),
      ]);
    } catch (cause) {
      throw new Error("无法生成浏览器设备密钥，请使用支持 Ed25519 和 X25519 的新版浏览器。", { cause });
    }
    const candidate = checkDevice({ id: crypto.randomUUID(), signing, exchange });
    return checkDevice(await readOrAddDevice(database, accountID, candidate));
  } finally {
    database.close();
  }
}

function base64url(data) {
  return btoa(String.fromCharCode(...new Uint8Array(data))).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
}

async function sign(crypto, key, fields) {
  try {
    return base64url(await crypto.subtle.sign("Ed25519", key, encoder.encode(fields.join("\n"))));
  } catch (cause) {
    throw new Error("无法使用浏览器设备密钥签名，请检查浏览器设备状态后重试。", { cause });
  }
}

export async function workspaceRegistration(device, accountID) {
  const crypto = workspaceCrypto();
  checkAccountID(accountID);
  checkDevice(device);
  const [signingPublicKey, exchangePublicKey] = await Promise.all([
    crypto.subtle.exportKey("raw", device.signing.publicKey),
    crypto.subtle.exportKey("raw", device.exchange.publicKey),
  ]);
  const registration = {
    id: device.id,
    type: "WEB",
    name: "Web 浏览器",
    signing_public_key: base64url(signingPublicKey),
    exchange_public_key: base64url(exchangePublicKey),
    key_id: `web-v1-${device.id}`,
    timestamp_ms: Date.now(),
    nonce: base64url(crypto.getRandomValues(new Uint8Array(16))),
  };
  registration.signature = await sign(crypto, device.signing.privateKey, [
    "TERMLINK-WORKSPACE-DEVICE-REGISTER-V1", registration.id, registration.type, registration.name,
    registration.signing_public_key, registration.exchange_public_key, registration.key_id,
    registration.timestamp_ms, registration.nonce, accountID,
  ]);
  return registration;
}

function requestBody(body) {
  if (body == null) return new Uint8Array(0);
  if (typeof body === "string" || body instanceof URLSearchParams) return encoder.encode(String(body));
  if (body instanceof ArrayBuffer || ArrayBuffer.isView(body)) return body;
  if (body instanceof Blob) return body.arrayBuffer();
  throw new Error("请求正文必须是发往服务端的原始文本或字节。JSON 请先序列化再签名。");
}

// Use pathname + search from the same-origin fetch URL, and the same serialized body.
export async function workspaceProof(device, method, path, body) {
  const crypto = workspaceCrypto();
  checkDevice(device);
  if (typeof method !== "string" || !/^[!#$%&'*+.^_`|~0-9A-Za-z-]+$/.test(method) ||
      typeof path !== "string" || !path.startsWith("/") || /[^\x21-\x7e]|#/.test(path)) {
    throw new Error("请求签名需要有效的 HTTP 方法和已编码的请求路径及查询参数。");
  }
  // Go omits the query delimiter when RawQuery is empty.
  const target = path.indexOf("?") === path.length - 1 ? path.slice(0, -1) : path;
  const hash = await crypto.subtle.digest("SHA-256", await requestBody(body));
  const hex = Array.from(new Uint8Array(hash), (byte) => byte.toString(16).padStart(2, "0")).join("");
  const timestamp = String(Date.now());
  const nonce = base64url(crypto.getRandomValues(new Uint8Array(16)));
  return {
    "X-TermLink-Device": device.id,
    "X-TermLink-Timestamp": timestamp,
    "X-TermLink-Nonce": nonce,
    "X-TermLink-Signature": await sign(crypto, device.signing.privateKey, [
      "TERMLINK-DEVICE-PROOF-V1", method.toUpperCase(), target, timestamp, nonce, hex,
    ]),
  };
}
