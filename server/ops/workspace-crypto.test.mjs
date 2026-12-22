// SPDX-License-Identifier: GPL-3.0-only
import assert from "node:assert/strict";
import { createCipheriv, createHash, createPrivateKey, createPublicKey, diffieHellman, hkdfSync } from "node:crypto";
import { readFile } from "node:fs/promises";
import { test } from "node:test";
import { decryptWorkspacePayload, deriveWorkspaceSessionKey, encryptWorkspacePayload } from "../internal/webportal/assets/workspace-crypto.mjs";

const vector = JSON.parse(await readFile(new URL("../../protocol/test-vectors/e2ee-session-v1.json", import.meta.url), "utf8"));
const bytes = hex => Buffer.from(hex, "hex");
const hex = value => Buffer.from(value).toString("hex");
const privateDER = hexKey => bytes(`302e020100300506032b656e04220420${hexKey}`);
const importPrivate = hexKey => crypto.subtle.importKey("pkcs8", privateDER(hexKey), "X25519", false, ["deriveBits"]);
const keyID = Buffer.from(vector.key_id_utf8, "utf8");
const expectedKey = bytes(vector.session_key);
const plaintext = bytes(vector.plaintext);
const envelope = {
  protocolVersion: 1,
  type: 20,
  direction: vector.direction,
  sessionID: vector.session_id,
  senderID: vector.pc_device_id,
  seq: BigInt(vector.sequence),
  ack: 7n,
  sentAt: 1800000000123n,
  keyID,
  nonce: bytes(vector.nonce),
};

function referenceSeal(key, nonce, aad, plain) {
  const cipher = createCipheriv("chacha20-poly1305", key, nonce, { authTagLength: 16 });
  cipher.setAAD(aad, { plaintextLength: plain.length });
  return Buffer.concat([cipher.update(plain), cipher.final(), cipher.getAuthTag()]);
}

test("published E2EE Session V1 vector agrees on both peers and the full ciphertext", async () => {
  const [pcPrivate, browserPrivate] = await Promise.all([
    importPrivate(vector.pc_private_key), importPrivate(vector.android_private_key),
  ]);
  const args = [vector.pc_device_id, vector.android_device_id, vector.session_id,
    BigInt(vector.key_epoch), vector.direction, keyID];
  const [pcKey, browserKey] = await Promise.all([
    deriveWorkspaceSessionKey(pcPrivate, bytes(vector.android_public_key), ...args),
    deriveWorkspaceSessionKey(browserPrivate, bytes(vector.pc_public_key), ...args),
  ]);
  assert.equal(hex(pcKey), vector.session_key);
  assert.deepEqual(browserKey, pcKey);

  const pcNative = createPrivateKey({ key: privateDER(vector.pc_private_key), type: "pkcs8", format: "der" });
  const browserNative = createPrivateKey({ key: privateDER(vector.android_private_key), type: "pkcs8", format: "der" });
  const pcPublic = createPublicKey(pcNative);
  const browserPublic = createPublicKey(browserNative);
  assert.equal(hex(pcPublic.export({ type: "spki", format: "der" }).subarray(-32)), vector.pc_public_key);
  assert.equal(hex(browserPublic.export({ type: "spki", format: "der" }).subarray(-32)), vector.android_public_key);
  const shared = diffieHellman({ privateKey: pcNative, publicKey: browserPublic });
  const salt = createHash("sha256").update("TERMLINK-E2EE-V1").digest();
  const pairInfo = Buffer.concat([Buffer.from("TERMLINK-PAIRWISE-V1\0"),
    bytes(vector.pc_device_id.replaceAll("-", "")), bytes(vector.android_device_id.replaceAll("-", "")),
    bytes("0000000000000007")]);
  assert.equal(hex(hkdfSync("sha256", shared, salt, pairInfo, 32)), vector.pairwise_key);

  const sealed = encryptWorkspacePayload(pcKey, envelope, plaintext);
  assert.equal(hex(sealed.nonce), vector.nonce);
  assert.notStrictEqual(sealed.nonce, envelope.nonce);
  assert.equal(hex(sealed.ciphertext), vector.ciphertext);
  assert.equal(hex(referenceSeal(pcKey, sealed.nonce, bytes(vector.associated_data), plaintext)), vector.ciphertext);
  assert.equal(hex(decryptWorkspacePayload(browserKey, { ...envelope, ...sealed })), vector.plaintext);
});

test("session derivation binds the direction, raw key ID, epoch and UUIDs", async () => {
  const privateKey = await importPrivate(vector.android_private_key);
  const derive = (pc, browser, session, epoch, direction, id) =>
    deriveWorkspaceSessionKey(privateKey, bytes(vector.pc_public_key), pc, browser, session, epoch, direction, id);
  const [pc, browser, session, epoch, direction] = [vector.pc_device_id, vector.android_device_id,
    vector.session_id, BigInt(vector.key_epoch), vector.direction];
  const binaryKeyID = Uint8Array.from(keyID, byte => byte ^ 0x80);
  const reverseInfo = Buffer.concat([Buffer.from("TERMLINK-SESSION-KEY-V1\0"),
    bytes(session.replaceAll("-", "")), Uint8Array.of(2), binaryKeyID]);
  const salt = createHash("sha256").update("TERMLINK-E2EE-V1").digest();
  assert.equal(hex(await derive(pc, browser, session, epoch, 2, binaryKeyID)),
    hex(hkdfSync("sha256", bytes(vector.pairwise_key), salt, reverseInfo, 32)));
  for (const args of [
    [pc, browser, session, epoch, 2, keyID],
    [pc, browser, session, epoch, direction, binaryKeyID],
    [pc, browser, session, epoch + (1n << 56n), direction, keyID],
    [pc, browser, pc, epoch, direction, keyID],
    [browser, pc, session, epoch, direction, keyID],
  ]) {
    assert.notEqual(hex(await derive(...args)), vector.session_key);
  }
  await assert.rejects(derive(pc, browser, session, 0n, direction, keyID), /epoch/);
  await assert.rejects(derive(pc, browser, session, epoch, 0, keyID), /direction/);
  await assert.rejects(derive(pc, browser, session, epoch, direction, "epoch-00000007"), /key ID/);
  await assert.rejects(deriveWorkspaceSessionKey(privateKey, new Uint8Array(32), pc, browser,
    session, epoch, direction, keyID));
});

test("recipient, zero ACK and full-width BigInt fields produce canonical AAD", () => {
  const metadata = { ...envelope, protocolVersion: undefined, recipientID: vector.android_device_id,
    seq: (1n << 64n) - 1n, ack: 0n, sentAt: (1n << 63n) - 1n };
  const aad = bytes("080110141a10fedcba9876543210ffffeeeeeeeeeeee221000112233445566778899aabbccddeeff" +
    "280130ffffffffffffffffff0140ffffffffffffffff7f4a0e65706f63682d3030303030303037520caabbccdd000000000000002a" +
    "6210102132435465768798a9bacbdcedfe0f");
  const { nonce, ciphertext } = encryptWorkspacePayload(expectedKey, metadata, plaintext);
  assert.equal(hex(ciphertext), hex(referenceSeal(expectedKey, nonce, aad, plaintext)));
  assert.equal(hex(decryptWorkspacePayload(expectedKey, { ...metadata, nonce, ciphertext })), vector.plaintext);
});

test("tampering with the key, ciphertext, tag or any authenticated field fails closed", () => {
  const metadata = { ...envelope, recipientID: vector.android_device_id };
  const sealed = { ...metadata, ...encryptWorkspacePayload(expectedKey, metadata, plaintext) };
  const flip = (value, i = 0) => {
    const copy = new Uint8Array(value);
    copy[i] ^= 1;
    return copy;
  };
  for (const [field, value] of Object.entries({
    type: 21, direction: 2, sessionID: vector.pc_device_id, senderID: vector.session_id,
    recipientID: undefined, seq: 43n, ack: 0n, sentAt: envelope.sentAt + 1n,
    keyID: flip(keyID), nonce: flip(sealed.nonce), ciphertext: flip(sealed.ciphertext),
  })) {
    assert.throws(() => decryptWorkspacePayload(expectedKey, { ...sealed, [field]: value }), /tag/i, field);
  }
  assert.throws(() => decryptWorkspacePayload(expectedKey,
    { ...sealed, ciphertext: flip(sealed.ciphertext, sealed.ciphertext.length - 1) }), /tag/i);
  assert.throws(() => decryptWorkspacePayload(flip(expectedKey), sealed), /tag/i);
  assert.throws(() => decryptWorkspacePayload(expectedKey, { ...sealed, protocolVersion: 2 }), /protocol version/);
});

test("default nonce is fresh and invalid envelope inputs are rejected", () => {
  const metadata = { ...envelope, nonce: undefined };
  const nonces = new Set();
  for (let i = 0; i < 8; i++) {
    const seal = encryptWorkspacePayload(expectedKey, metadata, new Uint8Array());
    assert.equal(seal.nonce.length, 12);
    assert.equal(seal.ciphertext.length, 16);
    assert.equal(decryptWorkspacePayload(expectedKey, { ...metadata, ...seal }).length, 0);
    nonces.add(hex(seal.nonce));
  }
  assert.equal(nonces.size, 8);
  for (const [patch, error] of [
    [{ nonce: new Uint8Array(11) }, /nonce/],
    [{ sessionID: "z0123233-4455-6677-8899-aabbccddeeff" }, /UUID/],
    [{ seq: 1 }, /sequence/],
    [{ seq: 1n << 64n }, /sequence/],
    [{ ack: -1n }, /acknowledgement/],
    [{ sentAt: 0n }, /timestamp/],
    [{ keyID: new Uint8Array(129) }, /key ID/],
  ]) {
    assert.throws(() => encryptWorkspacePayload(expectedKey, { ...metadata, ...patch }, plaintext), error);
  }
  assert.throws(() => decryptWorkspacePayload(expectedKey,
    { ...envelope, ciphertext: new Uint8Array(15) }), /ciphertext/);
  assert.throws(() => encryptWorkspacePayload(expectedKey, envelope, new Uint8Array(1024 * 1024)), /plaintext/);
});

test("vendored noble-ciphers bundle and MIT license match pinned digests", async () => {
  const asset = await readFile(new URL("../internal/webportal/assets/workspace-crypto-vendor-noble-ciphers.mjs", import.meta.url));
  assert.match(asset.toString("utf8", 0, 60), /^\/\* @noble\/ciphers 2\.4\.0 \(MIT\)/);
  const licenseStart = asset.indexOf("The MIT License (MIT)");
  const licenseEnd = asset.indexOf("\n*/", licenseStart);
  assert.ok(licenseStart > 0 && licenseEnd > licenseStart);
  const hash = value => createHash("sha256").update(value).digest("hex");
  assert.equal(hash(asset.subarray(licenseEnd + 4)), "ec539f2cf3d986ea3ce0f50c2734513d225ec74921e5ee8dfedca3ecfd280631");
  assert.equal(hash(asset.subarray(licenseStart, licenseEnd)), "f36671a5487c9c5050efacb58011c37c24c55a889803cb036cf9d9a6347c1e2d");
});
