// SPDX-License-Identifier: GPL-3.0-only
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { registerHooks } from "node:module";
import { test } from "node:test";
import { createWorkspaceTabStore } from "../internal/webportal/assets/workspace-tabs.mjs";

const asset = (name) => readFile(new URL(`../internal/webportal/assets/${name}`, import.meta.url), "utf8");

test("workspace template uses scoped control sizes and a shared viewport height", async () => {
  const [html, css] = await Promise.all([asset("workspace.html"), asset("portal.css")]);
  assert.equal(html.match(/data-workspace-refresh href="\/app\/"/g)?.length, 2);
  assert.match(html, /class="workspace-pagination"/);
  assert.match(html, /aria-expanded="false" aria-controls="host-sessions-\{\{\.ID\}\}"/);
  assert.match(css, /--ws-header-h: 54px;/);
  assert.match(css, /--ws-tabbar-h: 40px;/);
  assert.match(css, /height: calc\(100dvh - var\(--ws-header-h\) - var\(--ws-tabbar-h\)\);/);
  assert.match(css, /top: var\(--ws-header-h\);/);
  assert.doesNotMatch(css, /100dvh - (58px|104px)|\.workspace-(catalog|terminal|ai)-dialog/);
  assert.match(css, /\.workspace-body \.portal-muted\s*\{\s*margin: 0 !important;/);
  assert.match(css, /\.workspace-body \.portal-table button:not\(\.button\)/);
  assert.match(css, /--ws-xs: 28px;\s*--ws-sm: 34px;\s*--ws-md: 40px;/);
});

test("trusted device collapses the card and both refresh links protect open workspace tabs", async (t) => {
  const links = [new EventTarget(), new EventTarget()];
  const form = new EventTarget();
  const cardClasses = new Set();
  const button = {};
  const deviceStatus = {};
  Object.assign(form, {
    dataset: { account: "fixture" },
    elements: { namedItem: () => ({ value: "fixture" }) },
    querySelector: () => button,
    closest: () => ({ classList: { add: (s) => cardClasses.add(s), remove: (s) => cardClasses.delete(s) } }),
  });
  const nodes = new Map([
    ["#workspace-device", form],
    ["#workspace-device-status", deviceStatus],
    [".workspace-shell", { dataset: {} }],
  ]);
  globalThis.document = Object.assign(new EventTarget(), {
    querySelector: (selector) => nodes.get(selector),
    querySelectorAll: (selector) => selector === "[data-workspace-refresh]" ? links : [],
  });
  let confirmations = 0;
  let answer = false;
  globalThis.window = Object.assign(new EventTarget(), {
    confirm() { confirmations++; return answer; },
  });
  t.mock.method(globalThis, "fetch", async () => Response.json({ state: "TRUSTED" }));
  const store = createWorkspaceTabStore();
  globalThis.testTabStore = store;
  const hooks = registerHooks({
    load(url, context, next) {
      if (url.includes("/workspace-tabs.mjs?")) {
        return { shortCircuit: true, format: "module", source: 'export const createWorkspaceTabStore = () => globalThis.testTabStore, WORKSPACE_OVERVIEW_TAB_ID = "overview";' };
      }
      if (url.includes("/workspace-device.mjs?")) {
        return { shortCircuit: true, format: "module", source: "export const loadWorkspaceDevice = async () => ({}), workspaceProof = () => ({}), createWorkspaceDevice = null, workspaceRegistration = null;" };
      }
      return next(url, context);
    },
  });
  t.after(() => {
    hooks.deregister();
    delete globalThis.testTabStore;
    delete globalThis.document;
    delete globalThis.window;
  });
  await import("../internal/webportal/assets/workspace.mjs");
  await t.waitFor(() => assert.ok(cardClasses.has("is-trusted")));
  assert.equal(button.disabled, true);
  const click = (link) => link.dispatchEvent(new Event("click", { cancelable: true }));
  assert.ok(links.every(click));
  assert.equal(confirmations, 0);
  store.open({ id: "ai-test", kind: "ai" });
  store.activate("overview");
  for (const link of links) assert.equal(click(link), false);
  assert.equal(confirmations, 2);
  assert.equal(store.closableCount(), 1);
  answer = true;
  assert.ok(links.every(click));
  assert.equal(confirmations, 4);
});
