import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { test } from "node:test";
import { workspaceTerminalTextFrame, workspaceTerminalViewport } from "../internal/webportal/assets/workspace-terminal-frame.mjs";
import { createWorkspaceTerminalCore } from "../internal/webportal/assets/workspace-terminal-core.mjs";

const wasmPath = process.env.TERMLINK_WORKSPACE_CORE_WASM;
const utf8 = new TextEncoder();
function inspectLiveFrame(bytes) {
  const frame = workspaceTerminalTextFrame(bytes);
  assert.equal(frame.columns, 12);
  assert.equal(frame.rows, 3);
  assert.equal(frame.images, 0);
  return { cell: (row, column) => frame.lines[row].cells[column].grapheme.text || null, revision: frame.revision };
}

test("the WASM core applies terminal output and resumes from an owned snapshot", { skip: !wasmPath }, async () => {
  const module = await WebAssembly.compile(await readFile(wasmPath));
  const first = await createWorkspaceTerminalCore(module);
  const second = await createWorkspaceTerminalCore(module);
  try {
    first.create(12, 3, 1n);
    const raw = utf8.encode("old text\x1b[2J\x1b[2;3Hé\x1b[1;1H界");
    first.applyOutput(1n, raw.subarray(0, -1));
    first.applyOutput(2n, raw.subarray(-1));
    const frame = first.renderFrame();
    const snapshot = first.captureSnapshot();
    const initial = inspectLiveFrame(frame);
    assert.throws(() => workspaceTerminalTextFrame(frame.subarray(0,-1)), /Invalid terminal render frame/);
    const corrupted = frame.slice();
    new DataView(corrupted.buffer).setUint32(24, 1024, true);
    assert.throws(() => workspaceTerminalTextFrame(corrupted), /Invalid terminal render frame/);
    assert.equal(initial.cell(0, 0), "界");
    assert.equal(initial.cell(0, 1), null);
    assert.equal(initial.cell(0, 2), " ");
    assert.equal(initial.cell(1, 2), "é");
    second.importSnapshot(snapshot);
    assert.deepEqual(second.renderFrame(), frame);
    const event = utf8.encode("\x1b[3;1Hresume");
    first.applyOutput(3n, event);
    second.applyOutput(3n, event);
    assert.deepEqual(second.renderFrame(), first.renderFrame());
    assert.equal(inspectLiveFrame(second.renderFrame()).cell(2, 0), "r");
    assert.equal(inspectLiveFrame(frame).revision, initial.revision);
    assert.throws(() => second.importSnapshot(Uint8Array.of(0, 1, 2)), /snapshot/);
    assert.deepEqual(second.renderFrame(), first.renderFrame());
  } finally {
    first.close();
    second.close();
  }
  assert.throws(() => first.renderFrame(), /no open session/);
});

test("viewport preserves color, wide characters, styled blanks, conceal and cursor", { skip: !wasmPath }, async () => {
  const terminal = await createWorkspaceTerminalCore(await WebAssembly.compile(await readFile(wasmPath)));
  try {
    terminal.create(12, 3, 1n);
    terminal.applyOutput(1n, utf8.encode("\x1b[31;48;2;1;2;3;1;4m界 \x1b[0;8ms\x1b[0m\x1b[5 q"));
    const { lines, runs, styles } = workspaceTerminalViewport(terminal.renderFrame());
    assert.equal(lines[0], "界  ");
    const [wide, blank, hidden, cursor] = runs[0];
    assert.equal(wide.width, 2);
    assert.equal(wide.text, "界");
    assert.equal(styles[wide.rendition].color, "#cd0000");
    assert.equal(styles[wide.rendition].background, "#010203");
    assert.equal(styles[wide.rendition].line, "underline");
    assert.equal(styles[wide.rendition].bold, true);
    assert.equal(blank.rendition, wide.rendition);
    assert.equal(hidden.text, " ");
    assert.equal(styles[hidden.rendition].conceal, true);
    assert.equal(cursor.cursor.shape, 2);
  } finally {
    terminal.close();
  }
});

test("scrollback is frozen while live output continues", { skip: !wasmPath }, async () => {
  const terminal = await createWorkspaceTerminalCore(await WebAssembly.compile(await readFile(wasmPath)));
  try {
    terminal.create(12, 3, 1n, 20);
    terminal.applyOutput(1n, utf8.encode("first\r\nsecond\r\nthird\r\nfourth\r\nfifth"));
    assert.equal(terminal.beginHistory(), 2);
    const frozen = terminal.renderHistory(2);
    assert.deepEqual(workspaceTerminalViewport(frozen).lines, ["first", "second", "third"]);
    terminal.applyOutput(2n, utf8.encode("\r\nsixth"));
    assert.deepEqual(terminal.renderHistory(2), frozen);
    assert.deepEqual(workspaceTerminalViewport(terminal.renderFrame()).lines, ["fourth", "fifth", "sixth"]);
    terminal.endHistory();
    assert.throws(() => terminal.renderHistory(1), /Invalid terminal history offset/);
    assert.equal(terminal.beginHistory(), 3);
  } finally {
    terminal.close();
  }
});
