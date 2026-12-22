// SPDX-License-Identifier: GPL-3.0-only
import assert from "node:assert/strict";
import test from "node:test";
import { createWorkspaceTabStore, WORKSPACE_OVERVIEW_TAB_ID } from "../internal/webportal/assets/workspace-tabs.mjs";

test("workspace tab store starts with pinned overview tab and refuses closing it", () => {
  const store = createWorkspaceTabStore({ maxTabs: 4 });
  assert.equal(store.activeId(), WORKSPACE_OVERVIEW_TAB_ID);
  assert.equal(store.closableCount(), 0);
  assert.equal(store.close(WORKSPACE_OVERVIEW_TAB_ID), null);
  assert.equal(store.list().length, 1);
});

test("workspace tab store opens, deduplicates, updates status, and enforces maxTabs", () => {
  const store = createWorkspaceTabStore({ maxTabs: 3 });

  const first = store.open({ id: "term-1", kind: "terminal", title: "zsh", pcID: "pc-1", sessionID: "s-1" });
  assert.equal(first.created, true);
  assert.equal(store.activeId(), "term-1");

  const dup = store.open({ id: "term-1", kind: "terminal", title: "zsh (main)" });
  assert.equal(dup.created, false);
  assert.equal(store.get("term-1").title, "zsh (main)");

  const second = store.open({ id: "ai-pc1", kind: "ai", title: "AI · MacBook", pcID: "pc-1" });
  assert.equal(second.created, true);
  assert.equal(store.closableCount(), 2);

  store.update("ai-pc1", { status: "live" });
  assert.equal(store.get("ai-pc1").status, "live");

  assert.throws(
    () => store.open({ id: "term-2", kind: "terminal", title: "bash" }),
    /最多同时打开 2 个会话标签/,
  );
});

test("workspace tab store restores MRU tab on close and cycles tabs cleanly", () => {
  const store = createWorkspaceTabStore({ maxTabs: 6 });
  store.open({ id: "term-1", kind: "terminal", title: "t1" });
  store.open({ id: "ai-1", kind: "ai", title: "AI 1" });
  store.open({ id: "term-2", kind: "terminal", title: "t2" });

  // Activate term-1 then term-2 so MRU order is [term-2, term-1, ai-1, overview].
  store.activate("term-1");
  store.activate("term-2");
  const closed = store.close("term-2");
  assert.equal(closed.id, "term-2");
  assert.equal(store.activeId(), "term-1");

  // Cycle forward wraps around overview -> term-1 -> ai-1 -> overview.
  assert.equal(store.cycle(1).id, "ai-1");
  assert.equal(store.cycle(1).id, WORKSPACE_OVERVIEW_TAB_ID);
  assert.equal(store.cycle(-1).id, "ai-1");
  assert.equal(store.activateIndex(0).id, WORKSPACE_OVERVIEW_TAB_ID);

  const removedAll = store.closeAllClosable();
  assert.equal(removedAll.length, 2);
  assert.equal(store.list().length, 1);
  assert.equal(store.activeId(), WORKSPACE_OVERVIEW_TAB_ID);
});
