// SPDX-License-Identifier: GPL-3.0-only

export const WORKSPACE_OVERVIEW_TAB_ID = "overview";

/**
 * Pure state manager for the Web /app/ multi-session desktop workspace tab strip.
 * Keeps a pinned non-closable overview tab plus dynamic terminal and AI workspace tabs
 * with deduplication by tab id and MRU focus fallback when closing the active tab.
 */
export function createWorkspaceTabStore({ maxTabs = 12 } = {}) {
  const limit = Math.max(2, Number(maxTabs) || 12);
  const overviewTab = {
    id: WORKSPACE_OVERVIEW_TAB_ID,
    kind: "overview",
    title: "总览",
    subtitle: "",
    status: "idle",
    closable: false,
  };
  /** @type {Array<Record<string, any>>} */
  const tabs = [overviewTab];
  /** @type {Array<string>} */
  const mru = [WORKSPACE_OVERVIEW_TAB_ID];
  let activeId = WORKSPACE_OVERVIEW_TAB_ID;

  function touchMru(id) {
    const idx = mru.indexOf(id);
    if (idx !== -1) mru.splice(idx, 1);
    mru.unshift(id);
  }

  function findIndex(id) {
    return tabs.findIndex((t) => t.id === id);
  }

  return {
    list() {
      return tabs.map((t) => ({ ...t }));
    },

    get(id) {
      const found = tabs.find((t) => t.id === id);
      return found ? { ...found } : null;
    },

    activeId() {
      return activeId;
    },

    active() {
      return this.get(activeId) || { ...overviewTab };
    },

    closableCount() {
      return tabs.filter((t) => t.closable).length;
    },

    open(spec) {
      if (!spec || typeof spec.id !== "string" || !spec.id) {
        throw new Error("tab id is required");
      }
      const existing = tabs.find((t) => t.id === spec.id);
      if (existing) {
        if (spec.title) existing.title = spec.title;
        if (spec.subtitle !== undefined) existing.subtitle = spec.subtitle;
        activeId = existing.id;
        touchMru(existing.id);
        return { tab: { ...existing }, created: false };
      }
      if (tabs.length >= limit) {
        throw new Error(`最多同时打开 ${limit - 1} 个会话标签，请先关闭闲置标签。`);
      }
      const tab = {
        id: spec.id,
        kind: spec.kind || "terminal",
        title: spec.title || spec.id,
        subtitle: spec.subtitle || "",
        pcID: spec.pcID || "",
        sessionID: spec.sessionID || "",
        status: spec.status || "connecting",
        closable: spec.closable !== false,
      };
      tabs.push(tab);
      activeId = tab.id;
      touchMru(tab.id);
      return { tab: { ...tab }, created: true };
    },

    activate(id) {
      if (findIndex(id) === -1) return null;
      activeId = id;
      touchMru(id);
      return this.get(id);
    },

    update(id, patch = {}) {
      const tab = tabs.find((t) => t.id === id);
      if (!tab) return null;
      for (const key of ["title", "subtitle", "status"]) {
        if (patch[key] !== undefined) tab[key] = patch[key];
      }
      return { ...tab };
    },

    close(id) {
      const idx = findIndex(id);
      if (idx === -1) return null;
      const tab = tabs[idx];
      if (!tab.closable) return null;
      tabs.splice(idx, 1);
      const mruIdx = mru.indexOf(id);
      if (mruIdx !== -1) mru.splice(mruIdx, 1);
      if (activeId === id) {
        const nextMru = mru.find((candidate) => findIndex(candidate) !== -1);
        const fallback = nextMru || tabs[Math.min(idx, tabs.length - 1)]?.id || WORKSPACE_OVERVIEW_TAB_ID;
        activeId = fallback;
        touchMru(fallback);
      }
      return { ...tab };
    },

    closeAllClosable() {
      const closed = [];
      for (let i = tabs.length - 1; i >= 0; i -= 1) {
        if (tabs[i].closable) {
          closed.push({ ...tabs[i] });
          tabs.splice(i, 1);
        }
      }
      mru.length = 0;
      mru.push(WORKSPACE_OVERVIEW_TAB_ID);
      activeId = WORKSPACE_OVERVIEW_TAB_ID;
      return closed;
    },

    cycle(delta = 1) {
      if (tabs.length <= 1) return this.active();
      const idx = findIndex(activeId);
      const step = delta < 0 ? -1 : 1;
      const nextIdx = (idx + step + tabs.length) % tabs.length;
      return this.activate(tabs[nextIdx].id);
    },

    activateIndex(zeroBasedIndex) {
      if (zeroBasedIndex < 0 || zeroBasedIndex >= tabs.length) return null;
      return this.activate(tabs[zeroBasedIndex].id);
    },
  };
}
