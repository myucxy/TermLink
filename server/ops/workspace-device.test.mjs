import assert from "node:assert/strict";
import { createHash, createPublicKey, verify } from "node:crypto";
import { before, test } from "node:test";
import {
  createWorkspaceDevice,
  loadWorkspaceDevice,
  workspaceProof,
  workspaceRegistration,
} from "../internal/webportal/assets/workspace-device.mjs";

Object.defineProperty(globalThis, "isSecureContext", { value: true, configurable: true });

const accountID = "bfeb533e-bf00-478e-b60f-9f0719c4f58a";
const otherAccountID = "cfeb533e-bf00-478e-b60f-9f0719c4f58a";
let device;
before(async () => {
  device = {
    id: "42dc42af-4022-4b65-9a67-9c0aebca824a",
    signing: await crypto.subtle.generateKey("Ed25519", false, ["sign", "verify"]),
    exchange: await crypto.subtle.generateKey("X25519", false, ["deriveBits"]),
  };
});

function verifyRawSignature(publicKey, canonical, signature) {
  const ed25519SPKIHeader = Buffer.from("302a300506032b6570032100", "hex");
  const key = createPublicKey({ key: Buffer.concat([ed25519SPKIHeader, publicKey]), format: "der", type: "spki" });
  return verify(null, Buffer.from(canonical), key, Buffer.from(signature, "base64url"));
}

test("enrollment contains only public material and binds the ordered fields to the authenticated account", async () => {
  const beforeProof = Date.now();
  const registration = await workspaceRegistration(device, accountID);
  const second = await workspaceRegistration(device, accountID);
  assert.deepEqual(Object.keys(registration).sort(), [
    "exchange_public_key", "id", "key_id", "name", "nonce", "signature", "signing_public_key", "timestamp_ms", "type",
  ]);
  assert.equal(registration.id, device.id);
  assert.equal(registration.type, "WEB");
  assert.equal(registration.name, "Web 浏览器");
  assert.equal(registration.key_id, `web-v1-${device.id}`);
  assert.equal(second.key_id, registration.key_id);
  const otherDevice = { ...device, id: "42dc42af-4022-4b65-9a67-9c0aebca824b" };
  assert.notEqual((await workspaceRegistration(otherDevice, accountID)).key_id, registration.key_id);
  assert.ok(Number.isInteger(registration.timestamp_ms));
  assert.ok(registration.timestamp_ms >= beforeProof && registration.timestamp_ms <= Date.now());
  assert.notEqual(registration.nonce, second.nonce);
  assert.match(registration.nonce, /^[\w-]{22}$/);
  assert.match(registration.signature, /^[\w-]{86}$/);

  const signingKey = Buffer.from(registration.signing_public_key, "base64url");
  const exchangeKey = Buffer.from(registration.exchange_public_key, "base64url");
  assert.equal(signingKey.length, 32);
  assert.equal(exchangeKey.length, 32);
  for (const [pair, publicKey] of [[device.signing, signingKey], [device.exchange, exchangeKey]]) {
    assert.deepEqual(publicKey, Buffer.from(await crypto.subtle.exportKey("raw", pair.publicKey)));
    assert.equal(pair.privateKey.extractable, false);
    await assert.rejects(crypto.subtle.exportKey("pkcs8", pair.privateKey), { name: /^InvalidAccess(Error|Exception)$/ });
  }
  const fields = `${device.id}\nWEB\nWeb 浏览器\n${registration.signing_public_key}\n${registration.exchange_public_key}\n${registration.key_id}\n${registration.timestamp_ms}\n${registration.nonce}`;
  const canonical = `TERMLINK-WORKSPACE-DEVICE-REGISTER-V1\n${fields}\n${accountID}`;
  assert.equal(verifyRawSignature(signingKey, canonical, registration.signature), true);
  assert.equal(verifyRawSignature(signingKey, `TERMLINK-WORKSPACE-DEVICE-REGISTER-V1\n${fields}\n${otherAccountID}`, registration.signature), false);
  assert.equal(verifyRawSignature(signingKey, `TERMLINK-DEVICE-REGISTER-V1\n${fields}\n${accountID}`, registration.signature), false);
  assert.equal(verifyRawSignature(signingKey, `${canonical}\n`, registration.signature), false);
});

test("request proof binds method, encoded path, raw query order and exact sent bytes", async () => {
  const registration = await workspaceRegistration(device, accountID);
  const publicKey = Buffer.from(registration.signing_public_key, "base64url");
  const path = "/app/api/%E8%AF%B7%E6%B1%82?b=%2f&a=one+two&a=?";
  const body = '{"message": "界"}\n';
  const proof = await workspaceProof(device, "post", path, body);
  assert.deepEqual(Object.keys(proof).sort(), ["X-TermLink-Device", "X-TermLink-Nonce", "X-TermLink-Signature", "X-TermLink-Timestamp"]);
  assert.equal(proof["X-TermLink-Device"], device.id);
  assert.match(proof["X-TermLink-Timestamp"], /^\d+$/);
  assert.match(proof["X-TermLink-Nonce"], /^[\w-]{22}$/);
  assert.match(proof["X-TermLink-Signature"], /^[\w-]{86}$/);

  const verifyProof = (headers, method, target, rawBody) => {
    const hash = createHash("sha256").update(rawBody).digest("hex");
    const canonical = `TERMLINK-DEVICE-PROOF-V1\n${method}\n${target}\n${headers["X-TermLink-Timestamp"]}\n${headers["X-TermLink-Nonce"]}\n${hash}`;
    return verifyRawSignature(publicKey, canonical, headers["X-TermLink-Signature"]);
  };
  assert.equal(verifyProof(proof, "POST", path, body), true);
  assert.equal(verifyProof(proof, "GET", path, body), false);
  assert.equal(verifyProof(proof, "POST", path.replace("%2f", "%2F"), body), false);
  assert.equal(verifyProof(proof, "POST", path, body.trimEnd()), false);
  const empty = await workspaceProof(device, "m-search", "/app/api?");
  assert.equal(verifyProof(empty, "M-SEARCH", "/app/api", ""), true);
  assert.notEqual(empty["X-TermLink-Nonce"], proof["X-TermLink-Nonce"]);

  const binary = Uint8Array.of(99, 0, 128, 255, 100);
  const view = new DataView(binary.buffer, 1, 3);
  const binaryProof = await workspaceProof(device, "PUT", path, view);
  assert.equal(verifyProof(binaryProof, "PUT", path, binary.subarray(1, 4)), true);
  assert.equal(verifyProof(binaryProof, "PUT", path, binary), false);
  await assert.rejects(workspaceProof(device, "POST", path, { message: "界" }), /JSON 请先序列化/);
  await assert.rejects(workspaceProof(device, "POST", "/app/api#fragment"), /已编码的请求路径/);
});

test("device storage and enrollment require a canonical account UUID", async () => {
  for (const invalid of [undefined, null, "", "account", accountID.toUpperCase(), `{${accountID}}`, `${accountID}\n`, accountID.replaceAll("-", "")]) {
    await assert.rejects(loadWorkspaceDevice(invalid), /账号标识无效/);
    await assert.rejects(createWorkspaceDevice(invalid), /账号标识无效/);
    await assert.rejects(workspaceRegistration(device, invalid), /账号标识无效/);
  }
});

test("all entry points require a secure context", async (t) => {
  Object.defineProperty(globalThis, "isSecureContext", { value: false });
  t.after(() => Object.defineProperty(globalThis, "isSecureContext", { value: true }));
  await assert.rejects(loadWorkspaceDevice(accountID), /HTTPS/);
  await assert.rejects(createWorkspaceDevice(accountID), /HTTPS/);
  await assert.rejects(workspaceRegistration(device, accountID), /HTTPS/);
  await assert.rejects(workspaceProof(device, "GET", "/app/api"), /HTTPS/);
});

test("missing account, unavailable IndexedDB and denied storage report useful errors", async (t) => {
  const original = Object.getOwnPropertyDescriptor(globalThis, "indexedDB");
  t.after(() => {
    if (original) Object.defineProperty(globalThis, "indexedDB", original);
    else delete globalThis.indexedDB;
  });
  await assert.rejects(loadWorkspaceDevice("  "), /账号标识/);
  Object.defineProperty(globalThis, "indexedDB", { value: undefined, configurable: true });
  await assert.rejects(loadWorkspaceDevice(accountID), /浏览器不支持浏览器设备存储/);
  Object.defineProperty(globalThis, "indexedDB", {
    configurable: true,
    get() { throw new DOMException("Storage blocked", "SecurityError"); },
  });
  await assert.rejects(loadWorkspaceDevice(accountID), /本地存储权限/);
  await assert.rejects(createWorkspaceDevice(accountID), /本地存储权限/);
});
