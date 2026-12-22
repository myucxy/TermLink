// SPDX-License-Identifier: GPL-3.0-only
import { decodeHostHistoryResponse } from "./workspace-wire.mjs";
import { restoreWorkspaceSnapshot } from "./workspace-snapshot.mjs";

const constantFields = ["requestID", "objectID", "status", "kind", "snapshotSeq", "columns", "rows",
  "initialTranscriptBeforeLineID", "formatName", "formatVersion", "keyID", "objectBytes", "chunkCount"];

// A collector belongs to one authenticated snapshot request for one attached
// session. The transport must authenticate each Envelope before accepting it.
export function createWorkspaceSnapshotCollector(requestID) {
  let header;
  let sealed;
  let receivedBytes = 0;
  let index = 0;
  let closed = false;
  function close() {
    closed = true;
    sealed?.fill(0);
    sealed = undefined;
    header = undefined;
  }
  return {
    accept(plaintext) {
      if (closed) throw new Error("Snapshot collector is closed");
      try {
        const { objectChunk, ...chunk } = decodeHostHistoryResponse(plaintext);
        if (chunk.requestID !== requestID) throw new Error("Snapshot response belongs to a different request");
        if (chunk.status !== 1) throw new Error(`Host snapshot unavailable (${chunk.errorCode || chunk.status})`);
        if (chunk.chunkIndex !== index || index >= chunk.chunkCount) throw new Error("Snapshot chunk is missing or out of order");
        if (!header) {
          header = chunk;
          sealed = new Uint8Array(Number(chunk.objectBytes));
        } else if (constantFields.some((field) => chunk[field] !== header[field]) ||
            chunk.objectSha256.some((value, i) => value !== header.objectSha256[i])) {
          throw new Error("Snapshot metadata changed during transfer");
        }
        try {
          sealed.set(objectChunk, receivedBytes);
          receivedBytes += objectChunk.length;
          index++;
          return { requestID, objectID: chunk.objectID, chunkIndex: chunk.chunkIndex, complete: receivedBytes === sealed.length };
        } finally {
          objectChunk.fill(0);
        }
      } catch (error) {
        close();
        throw error;
      }
    },
    async restore(terminal, pairwiseKey, attachment) {
      if (closed || !header || receivedBytes !== sealed.length || index !== header.chunkCount) {
        throw new Error("Snapshot object is incomplete");
      }
      try {
        return await restoreWorkspaceSnapshot(terminal, pairwiseKey, sealed, {
          ...attachment, keyID: header.keyID, snapshotSequence: header.snapshotSeq,
          columns: header.columns, rows: header.rows, objectBytes: Number(header.objectBytes),
          objectSHA256: header.objectSha256,
        });
      } finally {
        close();
      }
    },
    close,
  };
}
