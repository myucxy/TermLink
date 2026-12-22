// SPDX-License-Identifier: GPL-3.0-only
// Browser binding to terminal-core's wasm32 C ABI. The module is supplied by
// the caller after artifact verification. Each terminal owns its own memory.
const abiVersion = 1;
const configSize = 64;
const eventSize = 56;
const bufferSize = 24;
const maxEventBytes = 1024 * 1024;
const maxUint64 = (1n << 64n) - 1n;

export async function createWorkspaceTerminalCore(module) {
  if (!(module instanceof WebAssembly.Module) || WebAssembly.Module.imports(module).length) {
    throw new TypeError("Expected a self-contained terminal-core WASM module");
  }
  const { exports: ffi } = await WebAssembly.instantiate(module);
  if (!(ffi.memory instanceof WebAssembly.Memory) || ffi.tl_terminal_abi_version() !== abiVersion ||
      ffi.tl_terminal_config_v2_struct_size() !== configSize || ffi.tl_terminal_event_struct_size() !== eventSize ||
      ffi.tl_terminal_buffer_struct_size() !== bufferSize || ffi.tl_terminal_render_frame_v5_format_version() !== 5) {
    throw new Error("Unsupported terminal-core WASM ABI");
  }
  let terminal = 0;
  let history = 0;
  let failed = false;

  function ok(status, operation) {
    if (status !== 0) throw new Error(`Terminal core ${operation} failed (${status})`);
  }

  function scratch(size, action) {
    const pointer = ffi.tl_terminal_wasm_alloc(size) >>> 0;
    if (!pointer) throw new Error("Could not allocate terminal-core memory");
    try {
      return action(pointer);
    } finally {
      ok(ffi.tl_terminal_wasm_free(pointer), "free scratch");
    }
  }

  function view(pointer, size) {
    return new DataView(ffi.memory.buffer, pointer, size);
  }

  function versioned(pointer, size) {
    const structure = view(pointer, size);
    structure.setUint32(0, abiVersion, true);
    structure.setUint32(4, size, true);
    return structure;
  }

  function bytesAt(pointer, size) {
    return new Uint8Array(ffi.memory.buffer, pointer, size);
  }

  function replaceTerminal(open) {
    if (failed) throw new Error("Terminal core is unavailable after a runtime failure");
    try {
      scratch(4, (handle) => {
        open(handle);
        const replacement = view(handle, 4).getUint32(0, true);
        if (!replacement) throw new Error("Terminal core returned an empty handle");
        releaseHistory();
        if (terminal) ffi.tl_terminal_destroy(terminal);
        terminal = replacement;
      });
    } catch (error) {
      if (error instanceof WebAssembly.RuntimeError) failed = true;
      throw error;
    }
  }

  function withTerminal(action) {
    if (failed || !terminal) throw new Error("Terminal core has no open session");
    try {
      return action();
    } catch (error) {
      if (error instanceof WebAssembly.RuntimeError) failed = true;
      throw error;
    }
  }

  function withCheckpoint(action) {
    return scratch(4, (handle) => {
      ok(ffi.tl_terminal_checkpoint_begin(terminal, handle), "create checkpoint");
      const checkpoint = view(handle, 4).getUint32(0, true);
      if (!checkpoint) throw new Error("Terminal core returned an empty checkpoint");
      return action(checkpoint);
    });
  }

  function readOwnedBuffer(exportBytes, limit, kind) {
    return scratch(bufferSize, (buffer) => {
      versioned(buffer, bufferSize);
      try {
        ok(exportBytes(buffer), `export ${kind}`);
        const data = view(buffer, bufferSize);
        const count = data.getBigUint64(16, true);
        const pointer = data.getUint32(8, true);
        if (!pointer || count === 0n || count > limit) throw new Error(`Terminal core returned an invalid ${kind}`);
        return bytesAt(pointer, Number(count)).slice();
      } finally {
        if (view(buffer, bufferSize).getUint32(8, true)) ok(ffi.tl_terminal_buffer_free(buffer), `free ${kind}`);
      }
    });
  }

  function checkpointBytes(exportBytes, limit, kind) {
    return withTerminal(() => withCheckpoint((checkpoint) => {
      try {
        return readOwnedBuffer((buffer) => exportBytes(checkpoint, buffer), limit, kind);
      } finally {
        ffi.tl_terminal_checkpoint_destroy(checkpoint);
      }
    }));
  }

  function releaseHistory() {
    if (history && !failed) ffi.tl_terminal_checkpoint_destroy(history);
    history = 0;
  }

  function apply(sequence, kind, payload, columns = 0, rows = 0) {
    if (typeof sequence !== "bigint" || sequence < 1n || sequence > maxUint64) {
      throw new TypeError("Invalid terminal event sequence");
    }
    withTerminal(() => scratch(eventSize, (event) => {
      const data = versioned(event, eventSize);
      data.setBigUint64(8, sequence, true);
      data.setUint32(16, kind, true);
      data.setUint32(40, columns, true);
      data.setUint32(44, rows, true);
      if (!payload) {
        ok(ffi.tl_terminal_apply_event(terminal, event), "apply terminal event");
        return;
      }
      scratch(payload.length, (input) => {
        bytesAt(input, payload.length).set(payload);
        const current = view(event, eventSize);
        current.setUint32(24, input, true);
        current.setBigUint64(32, BigInt(payload.length), true);
        try {
          ok(ffi.tl_terminal_apply_event(terminal, event), "apply terminal event");
        } finally {
          bytesAt(input, payload.length).fill(0);
        }
      });
    }));
  }

  return {
    create(columns, rows, firstSequence, historyCapacity = 0) {
      if (![columns, rows].every((value) => Number.isInteger(value) && value > 0 && value <= 65535) ||
          typeof firstSequence !== "bigint" || firstSequence < 1n || firstSequence > maxUint64 ||
          !Number.isInteger(historyCapacity) || historyCapacity < 0 || historyCapacity > 10000) {
        throw new TypeError("Invalid terminal dimensions or sequence");
      }
      replaceTerminal((handle) => scratch(configSize, (config) => {
        const data = versioned(config, configSize);
        data.setUint32(8, columns, true);
        data.setUint32(12, rows, true);
        data.setBigUint64(16, firstSequence, true);
        data.setBigUint64(40, BigInt(historyCapacity), true);
        ok(ffi.tl_terminal_create_v2(config, handle), "create");
      }));
    },

    importSnapshot(snapshot, graphics = false) {
      const maxBytes = graphics ? ffi.tl_terminal_max_graphics_snapshot_bytes() : ffi.tl_terminal_max_snapshot_bytes();
      if (!(snapshot instanceof Uint8Array) || snapshot.length === 0 || BigInt(snapshot.length) > maxBytes) {
        throw new TypeError("Invalid terminal snapshot size");
      }
      replaceTerminal((handle) => scratch(snapshot.length, (input) => {
        bytesAt(input, snapshot.length).set(snapshot);
        const read = graphics ? ffi.tl_terminal_import_snapshot_graphics_v1 : ffi.tl_terminal_import_snapshot;
        try {
          ok(read(input, BigInt(snapshot.length), handle), "import snapshot");
        } finally {
          bytesAt(input, snapshot.length).fill(0);
        }
      }));
    },

    applyOutput(sequence, output) {
      if (!(output instanceof Uint8Array) || output.length === 0 || output.length > maxEventBytes) {
        throw new TypeError("Invalid terminal output");
      }
      apply(sequence, 1, output);
    },

    applyResize(sequence, columns, rows) {
      if (![columns, rows].every((value) => Number.isInteger(value) && value > 0 && value <= 512)) {
        throw new TypeError("Invalid terminal resize dimensions");
      }
      apply(sequence, 2, null, columns, rows);
    },

    advance(sequence) {
      apply(sequence, 3, null);
    },

    applyPresentation(sequence, kind, payload) {
      if ((kind !== 5 && kind !== 6) || !(payload instanceof Uint8Array) || !payload.length || payload.length > 4096) {
        throw new TypeError("Invalid terminal presentation event");
      }
      apply(sequence, kind, payload);
    },

    renderFrame() {
      return checkpointBytes((handle, buffer) => ffi.tl_terminal_checkpoint_export_render_frame_v5(handle, 0, buffer),
        ffi.tl_terminal_render_frame_v5_max_bytes(), "render frame");
    },

    beginHistory() {
      releaseHistory();
      return withTerminal(() => withCheckpoint((checkpoint) => {
        history = checkpoint;
        try {
          return scratch(16, (counters) => {
            ok(ffi.tl_terminal_checkpoint_get_scrollback_info_v1(history, counters, counters + 8), "read history size");
            return view(counters, 16).getUint32(0, true);
          });
        } catch (error) {
          releaseHistory();
          throw error;
        }
      }));
    },

    renderHistory(offset) {
      if (!history || !Number.isInteger(offset) || offset < 0 || offset > 0xffffffff) {
        throw new TypeError("Invalid terminal history offset");
      }
      return withTerminal(() => readOwnedBuffer((buffer) =>
        ffi.tl_terminal_checkpoint_export_render_frame_v5_at_scrollback(history, offset, 0, buffer),
      ffi.tl_terminal_render_frame_v5_max_bytes(), "history frame"));
    },

    endHistory: releaseHistory,

    captureSnapshot(graphics = false) {
      const method = graphics ? ffi.tl_terminal_checkpoint_export_snapshot_graphics_v1 : ffi.tl_terminal_checkpoint_export_snapshot;
      const limit = graphics ? ffi.tl_terminal_max_graphics_snapshot_bytes() : ffi.tl_terminal_max_snapshot_bytes();
      return checkpointBytes(method, limit, "snapshot");
    },

    close() {
      releaseHistory();
      if (terminal && !failed) ffi.tl_terminal_destroy(terminal);
      terminal = 0;
    },
  };
}
