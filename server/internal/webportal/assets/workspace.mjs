// SPDX-License-Identifier: GPL-3.0-only
import { createWorkspaceDevice, loadWorkspaceDevice, workspaceProof, workspaceRegistration } from "./workspace-device.mjs?v=1";
import { createWorkspaceTabStore, WORKSPACE_OVERVIEW_TAB_ID } from "./workspace-tabs.mjs?v=1";
import { createWorkspaceRelayMux } from "./workspace-relay-mux.mjs?v=1";

export const quickKeyMap = {
  "ctrl-c": "\x03",
  "ctrl-d": "\x04",
  "ctrl-a": "\x01",
  "ctrl-e": "\x05",
  "ctrl-l": "\x0c",
  "ctrl-r": "\x12",
  "shift-tab": "\x1b[Z",
  esc: "\x1b",
  tab: "\t",
  up: "\x1b[A",
  down: "\x1b[B",
  left: "\x1b[D",
  right: "\x1b[C",
};

const functionKeyMap = {
  F1: "\x1bOP",
  F2: "\x1bOQ",
  F3: "\x1bOR",
  F4: "\x1bOS",
  F5: "\x1b[15~",
  F6: "\x1b[17~",
  F7: "\x1b[18~",
  F8: "\x1b[19~",
  F9: "\x1b[20~",
  F10: "\x1b[21~",
  F11: "\x1b[23~",
  F12: "\x1b[24~",
};

const arrowLetterMap = {
  ArrowUp: "A",
  ArrowDown: "B",
  ArrowRight: "C",
  ArrowLeft: "D",
};

export function encodeKeyEvent(event) {
  if (event.metaKey) return null;
  if (event.ctrlKey) {
    const arrow = arrowLetterMap[event.key];
    if (arrow) {
      const mod = 5 + (event.shiftKey ? 1 : 0) + (event.altKey ? 2 : 0);
      return `\x1b[1;${mod}${arrow}`;
    }
    const key = event.key.toLowerCase();
    let ctrlChar = null;
    if (key.length === 1 && key >= "a" && key <= "z") {
      ctrlChar = String.fromCharCode(key.charCodeAt(0) - 96);
    } else if (key === " " || key === "@" || key === "2") {
      ctrlChar = "\x00";
    } else if (key === "[" || key === "escape") {
      ctrlChar = "\x1b";
    } else if (key === "\\") {
      ctrlChar = "\x1c";
    } else if (key === "]") {
      ctrlChar = "\x1d";
    } else if (key === "^" || key === "6") {
      ctrlChar = "\x1e";
    } else if (key === "/" || key === "_") {
      ctrlChar = "\x1f";
    }
    if (ctrlChar === null) return null;
    return event.altKey ? `\x1b${ctrlChar}` : ctrlChar;
  }
  if (event.altKey) {
    const arrow = arrowLetterMap[event.key];
    if (arrow) {
      const mod = 3 + (event.shiftKey ? 1 : 0);
      return `\x1b[1;${mod}${arrow}`;
    }
    if (event.key === "Backspace") return "\x1b\x7f";
    if (event.key === "Enter") return "\x1b\r";
    if (event.key === "Tab") return "\x1b\t";
    if (event.key.length === 1) return `\x1b${event.key}`;
    return null;
  }
  if (event.key === "Tab" && event.shiftKey) return "\x1b[Z";
  if (functionKeyMap[event.key]) return functionKeyMap[event.key];
  switch (event.key) {
    case "Enter": return "\r";
    case "Backspace": return "\x7f";
    case "Tab": return "\t";
    case "Escape": return "\x1b";
    case "ArrowUp": return "\x1b[A";
    case "ArrowDown": return "\x1b[B";
    case "ArrowRight": return "\x1b[C";
    case "ArrowLeft": return "\x1b[D";
    case "Home": return "\x1b[H";
    case "End": return "\x1b[F";
    case "Insert": return "\x1b[2~";
    case "Delete": return "\x1b[3~";
    case "PageUp": return "\x1b[5~";
    case "PageDown": return "\x1b[6~";
    default:
      return event.key.length === 1 ? event.key : null;
  }
}

const shell = document.querySelector(".workspace-shell");
const drawer = document.querySelector("#workspace-drawer");
const drawerToggle = document.querySelector("[data-workspace-drawer-toggle]");
const drawerBackdrop = document.querySelector("[data-workspace-drawer-backdrop]");
const drawerDevicePill = document.querySelector("#workspace-drawer-device-pill");
const overviewNavButton = document.querySelector("[data-workspace-nav-overview]");
const tabBar = document.querySelector("#workspace-tabbar");
const tabCountBadge = document.querySelector("#workspace-tab-count");
const closeAllTabsButton = document.querySelector("[data-workspace-close-all-tabs]");
const panelsRoot = document.querySelector("#workspace-panels");
const overviewPanel = document.querySelector('[data-tab-panel="overview"]');

const form = document.querySelector("#workspace-device");
const terminalEnabled = shell?.dataset.terminalEnabled === "true";
const drawerStorageKey = "termlink.workspace.drawer";
const narrowMedia = window.matchMedia?.("(max-width: 960px)");
const compactAiMedia = window.matchMedia?.("(max-width: 1279px)");

function setDrawerOpen(open, persist = true) {
  if (!shell) return;
  const value = Boolean(open);
  shell.dataset.drawerOpen = value ? "true" : "false";
  drawerToggle?.setAttribute("aria-expanded", value ? "true" : "false");
  if (drawer) drawer.inert = !value;
  if (drawerBackdrop) {
    drawerBackdrop.hidden = !(value && narrowMedia?.matches);
  }
  if (persist && !narrowMedia?.matches) {
    try { sessionStorage.setItem(drawerStorageKey, value ? "1" : "0"); } catch { /* ignore */ }
  }
}

function restoreDrawer() {
  let initialOpen = !narrowMedia?.matches;
  if (!narrowMedia?.matches) {
    try {
      const saved = sessionStorage.getItem(drawerStorageKey);
      if (saved === "0") initialOpen = false;
      if (saved === "1") initialOpen = true;
    } catch { /* ignore */ }
  }
  const compactAi = compactAiMedia?.matches && shell.dataset.activeKind === "ai";
  setDrawerOpen(initialOpen && !compactAi, false);
}

if (shell) {
  restoreDrawer();
  drawerToggle?.addEventListener("click", () => {
    setDrawerOpen(shell.dataset.drawerOpen !== "true", true);
  });
  drawerBackdrop?.addEventListener("click", () => setDrawerOpen(false, false));
  narrowMedia?.addEventListener("change", restoreDrawer);
  compactAiMedia?.addEventListener("change", () => {
    if (shell.dataset.activeKind === "ai") restoreDrawer();
  });
  if (!form) {
    overviewNavButton?.addEventListener("click", () => {
      if (narrowMedia?.matches) setDrawerOpen(false, false);
    });
  }
}

if (form) {
  const status = document.querySelector("#workspace-device-status");
  const deviceCard = form.closest(".workspace-device-card");
  const button = form.querySelector("button[type=submit]");
  const csrf = form.elements.namedItem("csrf").value;
  const account = form.dataset.account;
  let pending = false;
  let device;
  let relayMux = null;

  function ensureRelayMux() {
    if (!relayMux && device) {
      relayMux = createWorkspaceRelayMux(device, csrf);
    }
    return relayMux;
  }

  const catalogButtons = document.querySelectorAll("[data-workspace-catalog]");
  const drawerSessionButtons = document.querySelectorAll("[data-drawer-host-sessions]");
  const aiButtons = document.querySelectorAll("[data-workspace-ai]");

  const tabStore = createWorkspaceTabStore({ maxTabs: 12 });
  for (const link of document.querySelectorAll("[data-workspace-refresh]")) {
    link.addEventListener("click", (event) => {
      if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
      const count = tabStore.closableCount();
      if (count > 0 && !window.confirm(`刷新将关闭当前的 ${count} 个会话标签并断开连接。要继续吗？`)) {
        event.preventDefault();
      }
    });
  }

  /** @type {Map<string, { panel: HTMLElement, destroy: () => void, focus?: () => void }>} */
  const mountedTabs = new Map();
  /** @type {Map<string, { controller?: AbortController, sessions: Array<any>, loaded: boolean }>} */
  const drawerHosts = new Map();

  function setRelayActionsEnabled(enabled) {
    for (const item of catalogButtons) item.disabled = !enabled;
    for (const item of drawerSessionButtons) item.disabled = !enabled;
    for (const item of aiButtons) item.disabled = !enabled;
  }

  function show(message, canRegister = false, pillText = "") {
    deviceCard.classList.remove("is-trusted");
    status.textContent = message;
    button.disabled = !canRegister;
    setRelayActionsEnabled(false);
    if (drawerDevicePill) drawerDevicePill.textContent = pillText || (canRegister ? "待登记浏览器" : "状态待确认");
  }

  async function request(path, headers, body) {
    const response = await fetch(path, {
      method: "POST", body, redirect: "error", cache: "no-store", credentials: "same-origin",
      headers: { "Accept": "application/json", "X-TermLink-CSRF": csrf, ...headers },
      signal: AbortSignal.timeout(15000),
    });
    const result = await response.json();
    if (typeof result.state !== "string") throw new Error("服务器返回了无法识别的设备状态。");
    return result.state;
  }

  function statusDotClass(state) {
    if (state === "controlling") return "is-controlling";
    if (state === "live") return "is-live";
    if (state === "error" || state === "disconnected") return "is-error";
    if (state === "ended" || state === "interrupted" || state === "archived") return "is-ended";
    return "is-connecting";
  }

  function renderTabs() {
    if (!tabBar || !panelsRoot) return;
    const tabs = tabStore.list();
    const activeId = tabStore.activeId();
    const kind = tabStore.active().kind;
    const switchingTab = tabBar.dataset.activeTab !== activeId;
    const previousKind = shell.dataset.activeKind;
    shell.dataset.activeKind = kind;
    if (switchingTab && compactAiMedia?.matches && (kind === "ai" || previousKind === "ai")) restoreDrawer();
    const frag = document.createDocumentFragment();
    for (const tab of tabs) {
      const isActive = tab.id === activeId;
      const item = document.createElement("div");
      item.className = `workspace-tab-item${isActive ? " is-active" : ""}`;
      item.dataset.tabId = tab.id;
      item.dataset.tabKind = tab.kind;

      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = `workspace-tab${isActive ? " is-active" : ""}`;
      btn.setAttribute("role", "tab");
      btn.id = `tab-${tab.id}`;
      btn.dataset.tabId = tab.id;
      btn.setAttribute("aria-selected", isActive ? "true" : "false");
      btn.setAttribute("aria-controls", `panel-${tab.id}`);
      if (tab.subtitle) btn.title = `${tab.title} · ${tab.subtitle}`;

      if (tab.kind === "overview") {
        const icon = document.createElement("span");
        icon.className = "workspace-tab-icon";
        icon.setAttribute("aria-hidden", "true");
        icon.textContent = "⊞";
        btn.append(icon);
      } else {
        const dot = document.createElement("span");
        dot.className = `workspace-status-dot ${statusDotClass(tab.status)}`;
        dot.setAttribute("aria-hidden", "true");
        const icon = document.createElement("span");
        icon.className = "workspace-tab-icon";
        icon.setAttribute("aria-hidden", "true");
        icon.textContent = tab.kind === "ai" ? "✦" : ">_";
        btn.append(dot, icon);
      }

      const label = document.createElement("span");
      label.className = "workspace-tab-label";
      label.textContent = tab.title;
      btn.append(label);

      btn.addEventListener("click", () => activateTab(tab.id));
      btn.addEventListener("auxclick", (ev) => {
        if (ev.button === 1 && tab.closable) {
          ev.preventDefault();
          closeTab(tab.id);
        }
      });
      item.append(btn);

      if (tab.closable) {
        const closeBtn = document.createElement("button");
        closeBtn.type = "button";
        closeBtn.className = "workspace-tab-close";
        closeBtn.setAttribute("aria-label", `关闭标签 ${tab.title}`);
        closeBtn.textContent = "×";
        closeBtn.addEventListener("click", (ev) => {
          ev.stopPropagation();
          closeTab(tab.id);
        });
        item.append(closeBtn);
      }
      frag.append(item);
    }
    tabBar.replaceChildren(frag);

    if (overviewPanel) overviewPanel.hidden = activeId !== WORKSPACE_OVERVIEW_TAB_ID;
    for (const [id, entry] of mountedTabs.entries()) {
      entry.panel.hidden = id !== activeId;
    }

    overviewNavButton?.classList.toggle("is-active", activeId === WORKSPACE_OVERVIEW_TAB_ID);
    const openCount = tabStore.closableCount();
    if (tabCountBadge) {
      tabCountBadge.hidden = openCount === 0;
      tabCountBadge.textContent = `${openCount} 个活动标签`;
    }
    if (closeAllTabsButton) closeAllTabsButton.hidden = openCount === 0;
    if (switchingTab) {
      tabBar.dataset.activeTab = activeId;
      tabBar.querySelector(".workspace-tab-item.is-active")?.scrollIntoView({ inline: "nearest", block: "nearest" });
    }
  }

  function activateTab(id) {
    if (!tabStore.activate(id)) return;
    renderTabs();
    const mounted = mountedTabs.get(id);
    if (mounted?.focus) {
      requestAnimationFrame(() => mounted.focus());
    }
    if ((narrowMedia?.matches && id !== WORKSPACE_OVERVIEW_TAB_ID) ||
        (compactAiMedia?.matches && tabStore.active().kind === "ai")) {
      setDrawerOpen(false, false);
    }
  }

  function closeTab(id) {
    const closed = tabStore.close(id);
    if (!closed) return;
    const mounted = mountedTabs.get(id);
    if (mounted) {
      mountedTabs.delete(id);
      try { mounted.destroy(); } catch { /* ignore */ }
      mounted.panel.remove();
    }
    renderTabs();
  }

  function closeAllTabs() {
    const closed = tabStore.closeAllClosable();
    for (const tab of closed) {
      const mounted = mountedTabs.get(tab.id);
      if (mounted) {
        mountedTabs.delete(tab.id);
        try { mounted.destroy(); } catch { /* ignore */ }
        mounted.panel.remove();
      }
    }
    renderTabs();
  }

  overviewNavButton?.addEventListener("click", () => {
    activateTab(WORKSPACE_OVERVIEW_TAB_ID);
    if (narrowMedia?.matches) setDrawerOpen(false, false);
  });
  closeAllTabsButton?.addEventListener("click", () => closeAllTabs());

  document.addEventListener("keydown", (event) => {
    if (event.altKey && !event.ctrlKey && !event.metaKey) {
      if (event.key >= "1" && event.key <= "9") {
        const target = tabStore.activateIndex(Number(event.key) - 1);
        if (target) {
          event.preventDefault();
          activateTab(target.id);
        }
      } else if (event.key.toLowerCase() === "w") {
        const active = tabStore.active();
        if (active?.closable) {
          event.preventDefault();
          closeTab(active.id);
        }
      }
    }
  });

  const terminalLabels = {
    connecting: "正在连接终端…",
    restoring: "正在恢复终端画面…",
    live: "已连接 · 只读",
    controlling: "已获取控制权",
    ended: "主机已结束会话，画面仍可查看。",
    interrupted: "主机会话已中断，画面仍可查看。",
    archived: "正在查看主机保存的最后画面。",
    disconnected: "终端连接已断开。",
    error: "无法查看终端，请关闭标签后重试。",
  };

  function createTerminalTabPanel({ tabID, pcID, computerName, session, label }) {
    const panel = document.createElement("section");
    panel.id = `panel-${tabID}`;
    panel.className = "workspace-panel workspace-terminal-panel";
    panel.setAttribute("role", "tabpanel");
    panel.setAttribute("aria-labelledby", `tab-${tabID}`);
    panel.dataset.tabPanel = tabID;

    const header = document.createElement("header");
    header.className = "workspace-terminal-header";
    const titleEl = document.createElement("h2");
    titleEl.textContent = `终端 · ${computerName} · ${label}`;
    titleEl.title = titleEl.textContent;
    const controlButton = document.createElement("button");
    controlButton.type = "button";
    controlButton.className = "button button-primary";
    controlButton.textContent = "获取控制权";
    controlButton.hidden = true;
    const terminateButton = document.createElement("button");
    terminateButton.type = "button";
    terminateButton.className = "button button-danger";
    terminateButton.textContent = "结束会话";
    terminateButton.hidden = true;
    const closeButton = document.createElement("button");
    closeButton.type = "button";
    closeButton.className = "button button-quiet";
    closeButton.textContent = "关闭标签";
    closeButton.addEventListener("click", () => closeTab(tabID));
    const actions = document.createElement("div");
    actions.className = "workspace-terminal-actions";

    const terminalStatus = document.createElement("p");
    terminalStatus.className = "workspace-terminal-status";
    terminalStatus.setAttribute("role", "status");

    const historyBar = document.createElement("div");
    historyBar.className = "workspace-terminal-history";
    historyBar.setAttribute("aria-label", "终端历史");
    historyBar.hidden = true;
    const historyButtons = {};
    for (const [key, text, disabled] of [["older", "上一屏", false], ["newer", "下一屏", true], ["live", "返回实时", true]]) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "button button-quiet button-xs";
      btn.textContent = text;
      btn.disabled = disabled;
      historyButtons[key] = btn;
      historyBar.append(btn);
    }
    const historyNote = document.createElement("span");
    historyNote.setAttribute("role", "status");
    historyBar.append(historyNote);

    const terminalViewport = document.createElement("div");
    terminalViewport.className = "workspace-terminal-viewport";
    terminalViewport.setAttribute("role", "region");
    terminalViewport.setAttribute("aria-label", `终端输出 · ${label}`);
    terminalViewport.tabIndex = 0;
    const terminalOutput = document.createElement("pre");
    terminalOutput.dir = "ltr";
    terminalViewport.append(terminalOutput);

    const keysBar = document.createElement("div");
    keysBar.className = "workspace-terminal-keys";
    keysBar.setAttribute("aria-label", "终端交互控制");
    keysBar.hidden = true;
    for (const [key, text, aria] of [
      ["ctrl-c", "Ctrl+C", ""], ["ctrl-d", "Ctrl+D", ""], ["ctrl-a", "Ctrl+A", ""], ["ctrl-l", "Ctrl+L", ""],
      ["ctrl-r", "Ctrl+R", ""], ["shift-tab", "Shift+Tab", ""], ["esc", "Esc", ""], ["tab", "Tab", ""],
      ["up", "↑", "方向上"], ["down", "↓", "方向下"], ["left", "←", "方向左"], ["right", "→", "方向右"],
    ]) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "button button-quiet button-xs";
      btn.dataset.terminalKey = key;
      btn.textContent = text;
      if (aria) {
        btn.setAttribute("aria-label", aria);
        btn.classList.add("workspace-terminal-arrow");
      }
      keysBar.append(btn);
    }
    const resizeButton = document.createElement("button");
    resizeButton.type = "button";
    resizeButton.className = "button button-quiet button-xs";
    resizeButton.textContent = "同步尺寸";
    keysBar.append(resizeButton);

    const inputForm = document.createElement("form");
    inputForm.className = "workspace-terminal-input-form";
    const inputField = document.createElement("input");
    inputField.type = "text";
    inputField.className = "workspace-terminal-input";
    inputField.placeholder = "输入文本或中文指令后回车发送…";
    inputField.autocomplete = "off";
    inputField.spellcheck = false;
    const sendBtn = document.createElement("button");
    sendBtn.type = "submit";
    sendBtn.className = "button button-primary";
    sendBtn.textContent = "发送";
    inputForm.append(inputField, sendBtn);
    keysBar.append(inputForm);

    const copyButton = document.createElement("button");
    copyButton.type = "button";
    copyButton.className = "button button-quiet";
    copyButton.hidden = true;
    copyButton.textContent = "复制画面";
    copyButton.title = "复制当前画面";
    const copyStatus = document.createElement("span");
    copyStatus.setAttribute("role", "status");
    actions.append(controlButton, copyButton, terminateButton, closeButton);
    header.append(titleEl, terminalStatus, actions, copyStatus);
    panel.append(header, historyBar, terminalViewport, keysBar);

    const controller = new AbortController();
    const { signal } = controller;
    let terminalControl = null;
    let terminalLease = null;
    let terminalLeaseTimer = null;
    let terminalHelpers = null;
    let pendingFrame;
    let frameCallback;
    let liveFrame;
    let visibleFrame;
    let history;
    let historyRows = 0;
    let historyOffset = 0;
    let historyPageRows = 0;
    let isComposing = false;
    let lastSyncedCols = 0;
    let lastSyncedRows = 0;
    let copyTimer;
    let autoResizeTimer = null;
    let resizeObserver = null;

    function isActiveMounted() {
      return !signal.aborted && mountedTabs.has(tabID);
    }

    function showTerminalStatus(state, customMessage) {
      terminalStatus.dataset.state = state;
      terminalStatus.textContent = customMessage || terminalLabels[state] || "";
      tabStore.update(tabID, { status: state });
      renderTabs();
    }

    function updateControlUI() {
      const canControl = Boolean(terminalControl && session.lifecycle === "RUNNING");
      const hasLease = Boolean(terminalLease && terminalLease.lease_id);
      controlButton.hidden = !canControl;
      controlButton.textContent = hasLease ? "释放控制权" : "获取控制权";
      terminateButton.hidden = !canControl;
      keysBar.hidden = !(canControl && hasLease);
    }

    let controlGeneration = 0;

    async function releaseLeaseNow() {
      controlGeneration += 1;
      clearInterval(terminalLeaseTimer);
      terminalLeaseTimer = null;
      const lease = terminalLease;
      terminalLease = null;
      updateControlUI();
      if (lease?.lease_id && session?.sessionID && terminalHelpers) {
        await terminalHelpers.releaseWorkspaceLease(device, csrf, session.sessionID, lease.lease_id, AbortSignal.timeout(5000));
      }
    }

    async function acquireLeaseNow() {
      if (!terminalControl || !terminalHelpers) return;
      const myGen = controlGeneration;
      controlButton.disabled = true;
      try {
        const lease = await terminalHelpers.acquireWorkspaceLease(device, csrf, session.sessionID, AbortSignal.timeout(10000));
        if (myGen !== controlGeneration || !terminalControl || signal.aborted || !isActiveMounted()) {
          if (terminalLease?.lease_id !== lease.lease_id) {
            terminalHelpers.releaseWorkspaceLease(device, csrf, session.sessionID, lease.lease_id, AbortSignal.timeout(4000)).catch(() => {});
          }
          return;
        }
        terminalLease = lease;
        updateControlUI();
        showTerminalStatus("controlling");
        terminalViewport.focus({ preventScroll: true });
        clearInterval(terminalLeaseTimer);
        terminalLeaseTimer = setInterval(async () => {
          if (myGen !== controlGeneration || !terminalControl || !terminalLease?.lease_id || signal.aborted || !isActiveMounted()) {
            clearInterval(terminalLeaseTimer);
            terminalLeaseTimer = null;
            return;
          }
          const currentLeaseId = terminalLease.lease_id;
          try {
            const renewed = await terminalHelpers.renewWorkspaceLease(
              device, csrf, session.sessionID, currentLeaseId, AbortSignal.timeout(8000));
            if (myGen !== controlGeneration || !terminalControl || terminalLease?.lease_id !== currentLeaseId || signal.aborted || !isActiveMounted()) {
              if (terminalLease?.lease_id !== renewed.lease_id) {
                terminalHelpers.releaseWorkspaceLease(device, csrf, session.sessionID, renewed.lease_id, AbortSignal.timeout(4000)).catch(() => {});
              }
              return;
            }
            terminalLease = renewed;
          } catch (error) {
            if (myGen !== controlGeneration || terminalLease?.lease_id !== currentLeaseId) return;
            await releaseLeaseNow();
            showTerminalStatus("error", error instanceof Error ? error.message : "终端控制租约已失效。");
          }
        }, 20000);
      } catch (error) {
        if (myGen === controlGeneration) {
          showTerminalStatus("error", error instanceof Error ? error.message : "无法申请终端控制权。");
        }
      } finally {
        controlButton.disabled = false;
      }
    }

    async function sendTerminalInput(text) {
      if (!terminalControl || !terminalLease || !text) return;
      try {
        const result = await terminalControl.sendInput(terminalLease, text);
        if (result && result.accepted === false) {
          showTerminalStatus("error", `终端拒绝输入（${result.reasonCode || "REJECTED"}）。`);
          if (result.reasonCode === "LEASE_INVALID" || result.reasonCode === "LEASE_EXPIRED") {
            await releaseLeaseNow();
          }
        }
      } catch (error) {
        showTerminalStatus("error", error instanceof Error ? error.message : "发送输入失败。");
      }
    }

    function updateHistoryBar(message = "") {
      historyBar.hidden = !history;
      historyButtons.older.disabled = !history || (historyOffset > 0 && historyOffset >= historyRows);
      historyButtons.newer.disabled = !historyOffset;
      historyButtons.live.disabled = !historyOffset;
      historyNote.textContent = message;
    }

    function renderTerminal({ columns, rows, runs, styles, background }) {
      const content = document.createDocumentFragment();
      for (const [index, row] of runs.entries()) {
        if (index) content.append("\n");
        for (const run of row) {
          const style = styles[run.rendition];
          const span = document.createElement("span");
          span.textContent = run.text;
          span.style.color = style.conceal ? style.background : style.color;
          span.style.backgroundColor = style.background;
          if (run.width > 1) {
            span.style.display = "inline-block";
            span.style.inlineSize = `${run.width}ch`;
          }
          if (style.bold) span.style.fontWeight = "bold";
          if (style.italic) span.style.fontStyle = "italic";
          if (style.faint) span.style.color = `color-mix(in srgb, ${style.color} 60%, ${style.background})`;
          if (style.line && !style.conceal) {
            span.style.textDecoration = `${style.line} ${style.lineStyle} ${style.lineColor}`;
          }
          if (run.cursor) {
            const { shape, color } = run.cursor;
            span.style.boxShadow = shape === 1 ? `inset 0 -2px ${color}` : shape === 2 ? `inset 2px 0 ${color}` : `inset 0 0 0 1px ${color}`;
          }
          content.append(span);
        }
      }
      terminalOutput.style.setProperty("--terminal-columns", columns);
      terminalOutput.style.setProperty("--terminal-rows", rows);
      terminalOutput.style.backgroundColor = background;
      terminalOutput.replaceChildren(content);
    }

    function queueFrame(frame) {
      pendingFrame = frame;
      if (frameCallback === undefined) {
        frameCallback = requestAnimationFrame(() => {
          frameCallback = undefined;
          if (isActiveMounted() && pendingFrame) {
            renderTerminal(pendingFrame);
            visibleFrame = pendingFrame;
            copyButton.hidden = !navigator.clipboard?.writeText;
          }
          pendingFrame = undefined;
        });
      }
    }

    function returnToLive(message = "") {
      history?.end();
      historyOffset = 0;
      historyRows = 0;
      historyPageRows = 0;
      if (liveFrame) queueFrame(liveFrame);
      updateHistoryBar(message);
    }

    function pageHistory(direction) {
      if (!history || !liveFrame) return;
      try {
        if (!historyOffset) {
          historyRows = history.begin();
          historyPageRows = Math.max(1, liveFrame.rows - 1);
        }
        if (!historyRows) {
          returnToLive("主机快照暂无可回看的滚动历史。");
          return;
        }
        historyOffset = Math.max(0, Math.min(historyRows, historyOffset + direction * historyPageRows));
        if (!historyOffset) {
          returnToLive();
          return;
        }
        queueFrame(history.read(historyOffset));
        updateHistoryBar(`距实时画面 ${historyOffset} 行`);
      } catch {
        returnToLive("无法读取当前历史，已返回实时画面。");
      }
    }

    async function syncTerminalSize(silent = false) {
      if (!terminalControl || !terminalLease || panel.hidden || signal.aborted) return;
      const rect = terminalViewport.getBoundingClientRect();
      if (rect.width < 120 || rect.height < 80) return;
      const style = getComputedStyle(terminalOutput);
      const fontSize = parseFloat(style.fontSize) || 14;
      const charWidth = fontSize * 0.6;
      const lineHeight = parseFloat(style.lineHeight) || fontSize * 1.4;
      const cols = Math.max(40, Math.min(240, Math.floor((rect.width - 28) / charWidth)));
      const rows = Math.max(12, Math.min(100, Math.floor((rect.height - 28) / lineHeight)));
      if (silent && cols === lastSyncedCols && rows === lastSyncedRows) return;
      try {
        const res = await terminalControl.sendResize(terminalLease, cols, rows, false);
        if (res?.errorCode) {
          if (!silent) showTerminalStatus("error", `尺寸调整被拒绝（${res.errorCode}）。`);
        } else {
          lastSyncedCols = res?.columns || cols;
          lastSyncedRows = res?.rows || rows;
          if (!silent) showTerminalStatus("controlling", `已同步终端尺寸为 ${lastSyncedCols}×${lastSyncedRows}。`);
        }
      } catch (error) {
        if (!silent) showTerminalStatus("error", error instanceof Error ? error.message : "调整终端尺寸失败。");
      }
    }

    controlButton.addEventListener("click", () => {
      if (terminalLease) {
        releaseLeaseNow().then(() => showTerminalStatus("live")).catch(() => {});
      } else {
        acquireLeaseNow();
      }
    });

    terminateButton.addEventListener("click", async () => {
      if (!terminalControl) return;
      if (!window.confirm(`确定结束会话“${label}”？主机上的终端进程将被终止。`)) return;
      terminateButton.disabled = true;
      try {
        const res = await terminalControl.terminate();
        if (res?.accepted === false) {
          showTerminalStatus("error", `结束会话被拒绝（${res.errorCode || "REJECTED"}）。`);
        } else {
          await releaseLeaseNow();
          showTerminalStatus("ended");
          refreshDrawerHostIfOpen(pcID);
        }
      } catch (error) {
        showTerminalStatus("error", error instanceof Error ? error.message : "结束会话失败。");
      } finally {
        terminateButton.disabled = false;
      }
    });

    keysBar.querySelectorAll("[data-terminal-key]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const seq = quickKeyMap[btn.dataset.terminalKey];
        if (seq) sendTerminalInput(seq);
        terminalViewport.focus({ preventScroll: true });
      });
    });

    resizeButton.addEventListener("click", () => syncTerminalSize(false));
    if (typeof ResizeObserver === "function") {
      resizeObserver = new ResizeObserver(() => {
        if (!terminalLease || !terminalControl || panel.hidden || signal.aborted) return;
        clearTimeout(autoResizeTimer);
        autoResizeTimer = setTimeout(() => syncTerminalSize(true), 280);
      });
      resizeObserver.observe(terminalViewport);
    }

    terminalViewport.addEventListener("wheel", (event) => {
      if (!history || panel.hidden) return;
      if (event.deltaY < -20 && terminalViewport.scrollTop <= 0) {
        event.preventDefault();
        pageHistory(1);
      } else if (event.deltaY > 20 && historyOffset > 0 &&
          terminalViewport.scrollTop + terminalViewport.clientHeight >= terminalViewport.scrollHeight - 2) {
        event.preventDefault();
        pageHistory(-1);
      }
    }, { passive: false });

    inputForm.addEventListener("submit", async (event) => {
      event.preventDefault();
      const text = inputField.value;
      if (!text) return;
      inputField.value = "";
      await sendTerminalInput(`${text}\r`);
    });
    terminalViewport.addEventListener("compositionstart", () => { isComposing = true; });
    terminalViewport.addEventListener("compositionend", () => { isComposing = false; });
    terminalViewport.addEventListener("keydown", (event) => {
      if (!terminalLease || !terminalControl || isComposing || event.isComposing) return;
      const encoded = encodeKeyEvent(event);
      if (encoded === null) return;
      event.preventDefault();
      sendTerminalInput(encoded);
    });
    terminalViewport.addEventListener("paste", (event) => {
      if (!terminalLease || !terminalControl) return;
      const text = event.clipboardData?.getData("text");
      if (!text) return;
      event.preventDefault();
      sendTerminalInput(text.replace(/\r?\n/g, "\r"));
    });

    copyButton.addEventListener("click", async () => {
      if (!visibleFrame) return;
      let notice;
      try {
        await navigator.clipboard.writeText(visibleFrame.lines.join("\n"));
        notice = "已复制当前画面。";
      } catch {
        notice = "剪贴板不可用，可直接选中并复制文字。";
      }
      if (isActiveMounted()) {
        copyStatus.textContent = notice;
        clearTimeout(copyTimer);
        copyTimer = setTimeout(() => { copyStatus.textContent = ""; }, 3000);
      }
    });
    historyButtons.older.addEventListener("click", () => pageHistory(1));
    historyButtons.newer.addEventListener("click", () => pageHistory(-1));
    historyButtons.live.addEventListener("click", () => returnToLive());

    showTerminalStatus("connecting");
    (async () => {
      try {
        const mod = await import("./workspace-live-terminal.mjs?v=3");
        terminalHelpers = mod;
        if (!isActiveMounted()) return;
        const reason = await mod.openWorkspaceTerminal(device, csrf, pcID, session.sessionID, {
          signal,
          mux: ensureRelayMux(),
          snapshotOnly: session.lifecycle !== "RUNNING",
          onStatus(state) {
            if (!isActiveMounted()) return;
            if (state === "ended" || state === "interrupted" || state === "disconnected") {
              releaseLeaseNow().catch(() => {});
            }
            if (Object.hasOwn(terminalLabels, state)) {
              showTerminalStatus(state === "live" && terminalLease ? "controlling" : state);
            }
          },
          onFrame(frame) {
            if (!isActiveMounted()) return;
            liveFrame = frame;
            if (!historyOffset) queueFrame(frame);
          },
          onHistory(view) {
            if (!isActiveMounted()) return;
            if (!view && historyOffset) returnToLive();
            history = view;
            updateHistoryBar();
          },
          onControl(control) {
            if (!isActiveMounted()) return;
            if (!control) {
              controlGeneration += 1;
              releaseLeaseNow().catch(() => {});
            }
            terminalControl = control;
            updateControlUI();
          },
          onLeaseRevoked() {
            if (!isActiveMounted()) return;
            controlGeneration += 1;
            clearInterval(terminalLeaseTimer);
            terminalLeaseTimer = null;
            terminalLease = null;
            updateControlUI();
            showTerminalStatus("live");
          },
        });
        controlGeneration += 1;
        releaseLeaseNow().catch(() => {});
        if (isActiveMounted()) showTerminalStatus(reason || "disconnected");
      } catch {
        controlGeneration += 1;
        releaseLeaseNow().catch(() => {});
        if (isActiveMounted()) showTerminalStatus("error");
      }
    })();

    return {
      panel,
      getControl() { return terminalControl; },
      focus() {
        terminalViewport.focus({ preventScroll: true });
      },
      destroy() {
        controlGeneration += 1;
        clearTimeout(autoResizeTimer);
        clearTimeout(copyTimer);
        resizeObserver?.disconnect();
        cancelAnimationFrame(frameCallback);
        releaseLeaseNow().catch(() => {});
        controller.abort();
      },
    };
  }

  const terminatingSessions = new Set();

  function openTerminalTab(pcID, computerName, session, label) {
    if (!device || !terminalEnabled || !panelsRoot) return;
    if (terminatingSessions.has(session.sessionID)) {
      status.textContent = "该会话正在结束中，请稍候。";
      return;
    }
    const tabID = `term-${pcID.slice(0, 8)}-${session.sessionID.slice(0, 8)}`;
    try {
      const { created } = tabStore.open({
        id: tabID,
        kind: "terminal",
        title: label,
        subtitle: computerName,
        pcID,
        sessionID: session.sessionID,
        status: "connecting",
      });
      if (created) {
        const entry = createTerminalTabPanel({ tabID, pcID, computerName, session, label });
        mountedTabs.set(tabID, entry);
        panelsRoot.append(entry.panel);
      }
      activateTab(tabID);
    } catch (error) {
      status.textContent = error instanceof Error ? error.message : "无法打开新的终端标签。";
    }
  }

  async function openAiTab(pcID, computerName) {
    if (!device || !panelsRoot) return;
    const tabID = `ai-${pcID.slice(0, 8)}`;
    try {
      const { created } = tabStore.open({
        id: tabID,
        kind: "ai",
        title: `AI · ${computerName || pcID.slice(0, 8)}`,
        subtitle: computerName,
        pcID,
        status: "connecting",
      });
      if (!created) {
        activateTab(tabID);
        return;
      }

      const panel = document.createElement("section");
      panel.id = `panel-${tabID}`;
      panel.className = "workspace-panel workspace-ai-panel";
      panel.setAttribute("role", "tabpanel");
      panel.setAttribute("aria-labelledby", `tab-${tabID}`);
      panel.dataset.tabPanel = tabID;

      const header = document.createElement("header");
      header.className = "workspace-ai-header";
      const titleEl = document.createElement("h2");
      titleEl.textContent = `AI 工作区 · ${computerName}`;
      const closeButton = document.createElement("button");
      closeButton.type = "button";
      closeButton.className = "button button-quiet";
      closeButton.textContent = "关闭标签";
      closeButton.addEventListener("click", () => closeTab(tabID));
      const sessionsButton = document.createElement("button");
      sessionsButton.type = "button";
      sessionsButton.className = "button button-quiet workspace-ai-sessions-toggle";
      sessionsButton.textContent = "会话";
      sessionsButton.setAttribute("aria-controls", `sessions-${tabID}`);

      const statusEl = document.createElement("p");
      statusEl.className = "workspace-terminal-status";
      statusEl.setAttribute("role", "status");
      statusEl.textContent = "正在加载 AI 工作区模块…";

      const root = document.createElement("div");
      root.id = `sessions-${tabID}`;
      root.className = "workspace-ai-root";
      const summary = document.createElement("div");
      summary.className = "workspace-ai-conv-header";
      summary.append(titleEl);
      header.append(sessionsButton, summary, statusEl, closeButton);
      panel.append(header, root);
      const toggleSessions = (open) => {
        root.dataset.sessionsOpen = String(open);
        sessionsButton.textContent = open ? "收起列表" : "会话列表";
        sessionsButton.setAttribute("aria-expanded", String(open));
      };
      toggleSessions(true);
      sessionsButton.addEventListener("click", () => toggleSessions(root.dataset.sessionsOpen !== "true"));

      let destroyed = false;
      let aiView = null;
      const entry = {
        panel,
        focus() { aiView?.focus?.(); },
        destroy() {
          destroyed = true;
          aiView?.destroy?.();
        },
      };
      mountedTabs.set(tabID, entry);
      panelsRoot.append(panel);
      activateTab(tabID);

      const { mountWorkspaceAiView } = await import("./workspace-ai.mjs?v=4");
      if (destroyed) return;
      aiView = mountWorkspaceAiView(root, {
        statusEl,
        titleEl,
        summary,
        toggleSessions,
        device,
        csrf,
        pcID,
        computerName,
        mux: ensureRelayMux(),
        onStateChange(state) {
          if (!destroyed) {
            tabStore.update(tabID, { status: state });
            renderTabs();
          }
        },
      });
    } catch (error) {
      status.textContent = error instanceof Error ? error.message : "无法打开 AI 工作区标签。";
    }
  }

  function findDrawerHostCard(pcID) {
    return drawer?.querySelector(`[data-drawer-host="${CSS.escape(pcID)}"]`) || null;
  }

  async function loadDrawerHostSessions(pcID, computerName) {
    const hostCard = findDrawerHostCard(pcID);
    if (!hostCard || !device) return;
    const listWrap = hostCard.querySelector(`[data-drawer-host-list]`);
    const statusEl = hostCard.querySelector("[data-drawer-host-status]");
    const itemsEl = hostCard.querySelector("[data-drawer-host-items]");
    const cleanupBtn = hostCard.querySelector("[data-drawer-host-cleanup]");
    const toggleBtn = hostCard.querySelector("[data-drawer-host-sessions]");
    if (!listWrap || !statusEl || !itemsEl) return;

    listWrap.hidden = false;
    toggleBtn?.setAttribute("aria-expanded", "true");

    let state = drawerHosts.get(pcID);
    if (!state) {
      state = { sessions: [], loaded: false };
      drawerHosts.set(pcID, state);
    }
    state.controller?.abort();
    const current = new AbortController();
    state.controller = current;
    statusEl.textContent = "正在读取主机会话…";
    if (cleanupBtn) cleanupBtn.hidden = true;

    try {
      const { loadWorkspaceCatalog, terminateWorkspaceSession } = await import("./workspace-relay.mjs?v=4");
      const sessions = await loadWorkspaceCatalog(device, csrf, pcID, current.signal, { mux: ensureRelayMux() });
      if (state.controller !== current || current.signal.aborted) return;
      state.sessions = sessions;
      state.loaded = true;

      const lifecycleLabels = { RUNNING: "运行中", EXITED: "已结束", INTERRUPTED: "已中断" };
      let nonRunningCount = 0;
      const frag = document.createDocumentFragment();
      for (const session of sessions) {
        if (session.lifecycle !== "RUNNING") nonRunningCount += 1;
        const label = session.title || session.sessionID.slice(0, 8);
        const row = document.createElement("div");
        row.className = "workspace-drawer-session-row";

        const openBtn = document.createElement("button");
        openBtn.type = "button";
        openBtn.className = "workspace-drawer-session-btn";
        openBtn.disabled = !terminalEnabled;
        const mainTitle = document.createElement("span");
        mainTitle.className = "workspace-drawer-session-title";
        mainTitle.textContent = label;
        const sub = document.createElement("span");
        sub.className = "workspace-drawer-session-sub";
        sub.textContent = `${session.shellType} · ${lifecycleLabels[session.lifecycle] || session.lifecycle}`;
        openBtn.append(mainTitle, sub);
        openBtn.addEventListener("click", () => openTerminalTab(pcID, computerName, session, label));
        row.append(openBtn);

        if (session.lifecycle === "RUNNING") {
          const stopBtn = document.createElement("button");
          stopBtn.type = "button";
          stopBtn.className = "workspace-drawer-session-stop";
          stopBtn.setAttribute("aria-label", `结束会话 ${label}`);
          stopBtn.title = "结束会话";
          stopBtn.textContent = "■";
          stopBtn.addEventListener("click", async (ev) => {
            ev.stopPropagation();
            if (!window.confirm(`确定结束会话“${label}”？主机上的终端进程将被终止。`)) return;
            stopBtn.disabled = true;
            terminatingSessions.add(session.sessionID);
            try {
              const tabID = `term-${pcID.slice(0, 8)}-${session.sessionID.slice(0, 8)}`;
              const existingTab = mountedTabs.get(tabID);
              const openControl = existingTab?.getControl?.();
              if (existingTab && !openControl) {
                // Close attaching tab first so its in-flight SUBSCRIBE/UNSUBSCRIBE never races with drawer termination.
                closeTab(tabID);
              }
              const res = openControl
                ? await openControl.terminate()
                : await terminateWorkspaceSession(device, csrf, pcID, session.sessionID, current.signal, { mux: ensureRelayMux() });
              if (!res.accepted) {
                statusEl.textContent = `结束被拒绝（${res.errorCode || "REJECTED"}）。`;
                stopBtn.disabled = false;
              } else {
                await loadDrawerHostSessions(pcID, computerName);
              }
            } catch (err) {
              statusEl.textContent = err instanceof Error ? err.message : "结束会话失败。";
              stopBtn.disabled = false;
            } finally {
              terminatingSessions.delete(session.sessionID);
            }
          });
          row.append(stopBtn);
        }
        frag.append(row);
      }
      itemsEl.replaceChildren(frag);
      statusEl.textContent = sessions.length ? `共 ${sessions.length} 条会话` : "暂无保留会话";
      if (cleanupBtn) cleanupBtn.hidden = nonRunningCount === 0;
    } catch (error) {
      if (state.controller === current && !current.signal.aborted) {
        statusEl.textContent = error instanceof Error ? error.message : "读取会话失败，请重试。";
      }
    }
  }

  function refreshDrawerHostIfOpen(pcID) {
    const hostCard = findDrawerHostCard(pcID);
    const listWrap = hostCard?.querySelector("[data-drawer-host-list]");
    if (hostCard && listWrap && !listWrap.hidden) {
      loadDrawerHostSessions(pcID, hostCard.dataset.computer || "");
    }
  }

  for (const hostCard of drawer?.querySelectorAll("[data-drawer-host]") ?? []) {
    const pcID = hostCard.dataset.drawerHost;
    const computerName = hostCard.dataset.computer || "";
    const toggleBtn = hostCard.querySelector("[data-drawer-host-sessions]");
    const listWrap = hostCard.querySelector("[data-drawer-host-list]");
    const refreshBtn = hostCard.querySelector("[data-drawer-host-refresh]");
    const cleanupBtn = hostCard.querySelector("[data-drawer-host-cleanup]");
    const statusEl = hostCard.querySelector("[data-drawer-host-status]");

    toggleBtn?.addEventListener("click", async () => {
      if (!device || toggleBtn.disabled || !listWrap) return;
      if (!listWrap.hidden) {
        listWrap.hidden = true;
        toggleBtn.setAttribute("aria-expanded", "false");
        return;
      }
      await loadDrawerHostSessions(pcID, computerName);
    });

    refreshBtn?.addEventListener("click", () => loadDrawerHostSessions(pcID, computerName));

    cleanupBtn?.addEventListener("click", async () => {
      const state = drawerHosts.get(pcID);
      const ids = (state?.sessions || []).filter((s) => s.lifecycle !== "RUNNING").map((s) => s.sessionID);
      if (!ids.length) return;
      if (!window.confirm(`确定清理 ${ids.length} 条非运行主机会话记录？`)) return;
      cleanupBtn.disabled = true;
      if (statusEl) statusEl.textContent = "正在清理…";
      try {
        const { cleanupWorkspaceSessions } = await import("./workspace-relay.mjs?v=4");
        const results = await cleanupWorkspaceSessions(device, csrf, pcID, ids, AbortSignal.timeout(15000), { mux: ensureRelayMux() });
        const deletedCount = results.filter((item) => item.status === "DELETED").length;
        const failedCount = results.filter((item) => item.status === "FAILED").length;
        await loadDrawerHostSessions(pcID, computerName);
        if (statusEl) statusEl.textContent = `已清理 ${deletedCount} 条${failedCount ? `，${failedCount} 条失败` : ""}`;
      } catch (error) {
        if (statusEl) statusEl.textContent = error instanceof Error ? error.message : "清理失败。";
      } finally {
        cleanupBtn.disabled = false;
      }
    });
  }

  for (const item of catalogButtons) {
    item.addEventListener("click", async () => {
      if (!device || item.disabled) return;
      setDrawerOpen(true, !narrowMedia?.matches);
      const card = findDrawerHostCard(item.dataset.workspaceCatalog);
      card?.querySelector("[data-drawer-host-sessions]")?.focus({ preventScroll: true });
      card?.scrollIntoView({ block: "nearest", behavior: "smooth" });
      await loadDrawerHostSessions(item.dataset.workspaceCatalog, item.dataset.computer || "");
    });
  }

  for (const item of aiButtons) {
    item.addEventListener("click", async () => {
      if (!device || item.disabled) return;
      await openAiTab(item.dataset.workspaceAi, item.dataset.computer || "");
    });
  }

  async function refresh() {
    device = await loadWorkspaceDevice(account);
    if (!device) {
      show("当前浏览器尚未登记。", true, "待登记浏览器");
      return;
    }
    const path = "/app/device/status";
    const state = await request(path, await workspaceProof(device, "POST", path));
    switch (state) {
      case "TRUSTED":
        show("此浏览器已授权", false, "浏览器已授权");
        deviceCard.classList.add("is-trusted");
        setRelayActionsEnabled(true);
        break;
      case "UNREGISTERED": show("当前账号没有此浏览器的登记记录。", true, "待登记浏览器"); break;
      case "DEVICE_UNAVAILABLE": show("此浏览器的设备授权已撤销或禁用。请在个人中心核对。", false, "设备授权已停用"); break;
      case "SIGN_IN_REQUIRED":
      case "ACCOUNT_UNAVAILABLE": show("登录状态已变化，请刷新页面并重新登录。", false, "需要重新登录"); break;
      default: show("暂时无法确认浏览器设备状态，请刷新后重试。", false, "状态待确认");
    }
  }

  form.addEventListener("termlink:sensitive-form-verified", async () => {
    if (pending || button.disabled) return;
    pending = true;
    show("正在登记浏览器设备…", false, "登记中…");
    try {
      device = await createWorkspaceDevice(account);
      const data = JSON.stringify(await workspaceRegistration(device, account));
      const state = await request("/app/device/register", { "Content-Type": "application/json" }, data);
      if (state === "TRUSTED" || state === "ALREADY_REGISTERED") {
        await refresh();
      } else if (state === "STEP_UP_REQUIRED") {
        show("安全验证已过期，请重新验证。", true, "安全验证已过期");
      } else if (state === "SIGN_IN_REQUIRED" || state === "ACCOUNT_UNAVAILABLE") {
        show("登录状态已变化，请刷新页面并重新登录。", false, "需要重新登录");
      } else {
        show("登记未完成，请确认设备时间准确后重试。", true, "登记未完成");
      }
    } catch {
      show("登记结果暂时无法确认。刷新可检查当前状态，重试会使用同一浏览器密钥。", true, "登记待确认");
    } finally {
      pending = false;
    }
  });

  window.addEventListener("pagehide", () => {
    for (const host of drawerHosts.values()) host.controller?.abort();
    closeAllTabs();
    relayMux?.destroy();
    relayMux = null;
  });

  renderTabs();
  refresh().catch((error) => show(error instanceof Error ? error.message : "暂时无法检查浏览器设备状态。"));
}
