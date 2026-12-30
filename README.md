<div align="center">
  <img src="server/internal/webportal/assets/termlink-app-icon.svg" width="76" height="76" alt="TermLink Logo">
  <h1>TermLink</h1>
  <p><strong>端到端加密的跨设备远程终端、AI Agent 工作区与文件管理工具</strong></p>
  <p>
    <strong>简体中文</strong> · <a href="README.en.md">English</a>
  </p>
  <p>
    <a href="https://github.com/myucxy/TermLink/releases/latest"><img src="https://img.shields.io/github/v/release/myucxy/TermLink?label=Release&color=2563eb" alt="GitHub Release"></a>
    <a href="https://hub.docker.com/r/myucxy/termlink"><img src="https://img.shields.io/docker/v/myucxy/termlink?sort=semver&label=Docker%20Hub&color=0ea5e9" alt="Docker Hub"></a>
    <a href="https://github.com/myucxy/TermLink/actions/workflows/checks.yml"><img src="https://img.shields.io/github/actions/workflow/status/myucxy/TermLink/checks.yml?branch=main&label=CI" alt="CI Status"></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0--only-10b981" alt="License: GPL-3.0-only"></a>
  </p>
  <p>
    <a href="#产品与功能演示">功能演示</a> ·
    <a href="#平台支持与快速开始">下载安装</a> ·
    <a href="#核心能力">核心能力</a> ·
    <a href="#系统架构与安全边界">系统架构</a> ·
    <a href="#仓库导航">仓库导航</a> ·
    <a href="#开发贡献与发布">开发与发布</a>
  </p>
</div>

---

TermLink 让你通过 **Android 客户端** 或 **Web 浏览器工作台（`/app/`）**，安全操作电脑上的 **受管 CLI 终端、本地 AI Agent 对话与文件系统**。所有命令与任务均在你的电脑本机执行，数据面采用客户端间端到端加密（E2EE），你可以完全自部署自己的中继与身份服务端。

> [!NOTE]
> 自有代码采用 [GNU GPLv3（仅第 3 版）](LICENSE)（`GPL-3.0-only`），允许商用。`terminal-core` 同样采用 GPLv3，独立仓库计划后续公开；第三方组件与素材保留各自许可。详见 [授权范围与源码交付说明](LICENSE-STATUS.md)。

## 核心能力

- **受管 CLI 终端**：在手机或浏览器中直接操作电脑终端，支持完整键盘快捷键、鼠标报告、显式窗口尺寸同步、主机历史翻页与断线无感恢复。
- **12 个官方 AI Agent 集成**：按本机实际检测与上报能力创建或恢复对话，按协议能力提供模型切换、推理强度、文件附件、工具调用详情、权限审批与中断控制。
  - **原生协议适配器**：Claude Code、OpenAI Codex、ZCode
  - **ACP v1 协议适配器**：OpenCode、Grok、Gemini CLI、Cursor Agent、GitHub Copilot CLI、Kimi CLI、Kiro CLI、Qwen Code、AGY
- **Web 浏览器工作台（`/app/`）**：服务端内置浏览器工作台，经强认证登记浏览器设备后即可通过 E2EE Relay 查看电脑状态、交互主机终端并使用加密 AI 工作区。
- **远程文件管理**：浏览与传输电脑文件，支持从目录一键发起 AI 会话，或从 AI 输出的文件引用直接跳转至对应目录。
- **统一 GitHub Releases 自动更新与自部署**：客户端全端统一使用 [GitHub Releases](https://github.com/myucxy/TermLink/releases) 检测更新、校验 SHA-256 与固定发布者签名；服务端提供双架构 Docker 镜像（`linux/amd64` / `linux/arm64`），内置身份服务、Web 管理后台与 PostgreSQL 持久化。

> [!TIP]
> 各 AI Agent 支持的模型与交互能力取决于其实际协议实现；电脑上“已安装 CLI”不代表已登录供应商账号或拥有可用额度。ZCode 桌面远控使用其官方独立网页入口，具体边界见 [当前架构](docs/architecture/CURRENT.md)。

## 产品与功能演示

| Windows Terminal 与安卓 TUI 双端同步 | CLI、AI 对话与文件功能总览 |
| :---: | :---: |
| <a href="docs/media/feature-demos/中文/00_完整演示/01_TUI双端同步.mp4"><img src="docs/media/feature-demos/previews/tui.gif" width="420" alt="Windows Terminal 与安卓同屏动态预览，点击观看视频"></a> | <a href="docs/media/feature-demos/中文/00_完整演示/02_功能总览.mp4"><img src="docs/media/feature-demos/中文/00_完整演示/02_功能总览.png" width="420" alt="CLI、AI 对话与文件操作，点击观看视频"></a> |
| [中文 TUI 演示（约 1 分 27 秒）](docs/media/feature-demos/中文/00_完整演示/01_TUI双端同步.mp4) · [English](docs/media/feature-demos/English/00_Full_demos/01_TUI_on_Windows_and_Android.mp4) | [中文功能总览（约 1 分 40 秒）](docs/media/feature-demos/中文/00_完整演示/02_功能总览.mp4) · [English](docs/media/feature-demos/English/00_Full_demos/02_Feature_overview.mp4) |

- **更多演示**：[竖屏产品介绍（中文）](docs/media/feature-demos/中文/06_产品视频/README.md) · [English product videos](docs/media/feature-demos/English/06_Product_videos/README.md) · [中文完整目录](docs/media/feature-demos/中文/README.md) · [English catalogue](docs/media/feature-demos/English/README.md) · [本地网页目录](docs/media/feature-demos/index.html)

<details>
<summary>展开查看视频录制与演示说明</summary>

- **TUI 双端同步**：在 Windows Terminal 的 `pwsh 7.6.6` 中运行 Codex、Claude Code 和 OpenCode，由安卓输入 `hi` 并查看真实回复。
- **功能总览**：完整展示 CLI、AI 对话、模型与授权控制、文件操作和深色主题。
- **剪辑与资源**：操作画面按 2 倍速剪辑，旁白和字幕保持正常速度；两端共用同一加速时间轴。每种语言包含 2 部完整演示、15 段功能介绍和 5 部产品视频，全部文件均在本仓库 `docs/media/feature-demos/` 目录内。点击封面或文字链接可打开或下载 MP4（GIF 预览无声音；网页目录需下载仓库后在浏览器打开）。详见 [录制与制作说明](docs/media/feature-demos/README.md)。

</details>

## 平台支持与快速开始

| 平台 / 组件 | 交付形态与入口 | 更新渠道 | 当前状态与说明 |
| --- | --- | --- | --- |
| **Android** | [GitHub Releases](https://github.com/myucxy/TermLink/releases)（签名 APK） | GitHub Releases 应用内检测与验签更新 | 正式交付，要求 Android 8.0（API 26）+ |
| **Windows x64** | [GitHub Releases](https://github.com/myucxy/TermLink/releases)（Setup 安装器） | GitHub Releases 应用内检测与验签更新 | 正式交付，含桌面 UI、Agent 与 ConPTY SessionHost |
| **macOS** | [GitHub Releases](https://github.com/myucxy/TermLink/releases)（`osx-arm64` / `osx-x64` ZIP） | GitHub Releases 应用内检测、叶证书验签与原子替换 | 提供自有证书签名的 Apple Silicon / Intel ZIP，详情见 [macOS 说明](pc-client/MACOS.md) |
| **Web 工作台** | 服务端内置 `/app/` | 随服务端镜像升级 | 浏览器设备强认证登记、E2EE 主机终端与 AI 工作区 |
| **Server（自部署）** | [Docker Hub `myucxy/termlink`](https://hub.docker.com/r/myucxy/termlink)（`amd64` / `arm64`） | Docker 镜像升级 | 正式交付，含内置身份服务、Web 管理后台与 Relay，见 [Server README](server/README.md) |
| **Linux 桌面** | 源码构建 | — | 桌面适配代码持续完善中，尚未完成完整产品验收 |
| **iOS（iPhone / iPad）** | 源码见 [ios/](ios/README.md) | — | 开发中，尚未经 Xcode 编译与真机验收，不等同于已正式交付产品 |

### 快速入口

- **下载客户端与完整对应源码**：[GitHub Releases（最新版本）](https://github.com/myucxy/TermLink/releases/latest) · [发布记录索引](docs/releases/README.md)
- **部署服务端**：查看 [Server README](server/README.md) 获取 Docker Compose 与单节点生产部署脚本（镜像 `docker.io/myucxy/termlink`）
- **首次配置指南**：[快速开始](docs/guides/QUICK_START.md)
- **本地开发与构建**：[开发与构建指南](docs/development/BUILDING.md) · [贡献指南](CONTRIBUTING.md)

> [!IMPORTANT]
> - **签名与信任边界**：下载包均有独立的完整性与固定签名指纹校验。当前 Windows 与 macOS 发布包使用 TermLink 自有签名证书，不应将“GitHub 构建”或“签名校验通过”等同于公开 CA 商业证书信任或 Apple 公证。
> - **传输验收范围**：当前 CLI 与 AI 运行及发布验收范围为 **Relay Only**。仓库保留直连实验代码，但 LAN/NAT 不记为已验证能力。

## 系统架构与安全边界

```mermaid
flowchart LR
    A["Android 客户端<br/>CLI / AI / 文件"] <-->|HTTPS / WSS| P["外部 HTTPS 反向代理"]
    B["Web 工作台 /app/<br/>E2EE 终端 / AI"] <-->|HTTPS / WSS| P
    P <--> S["TermLink Server<br/>认证 / 元数据 / Relay"]
    W["Windows / macOS<br/>桌面 UI / Agent / 本地任务"] <-->|HTTPS / WSS| P
    S --> D[("PostgreSQL")]
```

- **端到端加密（E2EE）**：正常 CLI 终端与 TermLink 结构化 AI 内容通过客户端间的 E2EE 通道传输；Server 仅负责身份认证、设备管理、会话元数据与消息中继，不执行电脑命令，也不持久化完整终端历史或文件对象。
- **独立网络边界**：第三方 AI Agent 自身的模型服务通信及 ZCode 官方网页远控遵循各自的网络与鉴权边界。详细设计见 [当前架构](docs/architecture/CURRENT.md)。

## 仓库导航

| 目录 | 用途 |
| --- | --- |
| [android/](android/README.md) | Android 产品 UI、网络、加密、预编译 JNI 调用与原生终端 View |
| [pc-client/](pc-client/README.md) | Avalonia 跨平台桌面 UI、本机 Agent 控制接口及 Windows / macOS / Linux 适配 |
| [win-agent/](win-agent/README.md) | Windows Agent、AI 协议适配器、ConPTY SessionHost、Setup 安装器与更新器 |
| [server/](server/README.md) | Go 服务端、数据库迁移、Web 门户 / `/app/` 工作台与部署脚本 |
| [ai-web/](ai-web/README.md) | 内嵌于客户端的 AI 对话 Web 界面 |
| [protocol/](protocol/README.md) | 实时消息、Protobuf 契约与 E2EE 加密信封规范 |
| [ios/](ios/README.md) | 开发中的 iPhone / iPad 原生客户端源码（尚未构建与设备验收） |
| [docs/](docs/README.md) | 使用指南、开发构建、系统架构、发布记录与历史文档导航 |

<details>
<summary>展开查看辅助目录与核心依赖说明</summary>

| 目录 | 用途 |
| --- | --- |
| `native/terminal-core/` | 预编译终端核心动态库；实现与编译在独立 GPLv3 `terminal-core` 仓库（计划后续公开），见 [双仓库说明](docs/development/REPOSITORY_LAYOUT.md) |
| [network-core/](network-core/README.md) | 可选直连实验核心；当前运行及验收使用 Relay Only |
| `scripts/`、`release/` | 构建、制品校验、对应源码打包与发布脚本 |
| `testdata/`、`technical-validation/` | 测试向量、协议夹具与跨端验收工具 |
| `terminal-reference/`、`prototypes/`、`ui-prototypes/` | 保留的独立参考工具与原型；第三方来源见 [归档索引](docs/archive/README.md) |

</details>

## 开发、贡献与发布

请先阅读 [开发与构建](docs/development/BUILDING.md)，其中说明了固定工具链、AI Web 资源生成、原生终端核心依赖与 DEV 构建参数。

- **客户端发布（`vX.Y.Z` 附注标签，注释 `build=N`）**：触发 [GitHub 客户端发布管道](docs/development/GITHUB_RELEASE.md)，由 GitHub Actions 自动构建、签名、验签并发布 Android APK、Windows x64 Setup、macOS Apple Silicon / Intel ZIP 及完整对应源码至 GitHub Releases。
- **服务端发布（`server-vX.Y.Z` 附注标签，注释 `build=N`）**：自动构建并验证 `linux/amd64` + `linux/arm64` 双架构 OCI 归档，发布到 GitHub Releases 并自动将已校验的多架构镜像推送至 Docker Hub（`docker.io/myucxy/termlink`）。
- **持续集成**：`Repository checks` 与 `Docker server image checks` 自动验证文档链接、敏感信息扫描、Go/Web/源码包测试，以及 amd64 容器的数据库迁移、就绪与重启恢复。

更多流程请参考：[发布运行手册](docs/RELEASE_RUNBOOK.md) · [发布构建说明](docs/RELEASE.md) · [贡献指南](CONTRIBUTING.md) · [安全漏洞报告](SECURITY.md) · [授权说明](LICENSE-STATUS.md) · [开源准备清单](docs/development/OPEN_SOURCE_READINESS.md)

## 参考项目与致谢

感谢以下开源项目与维护者。TermLink 在协议适配、终端还原、移动端交互及组件选型上参考或使用了其公开设计、规范与组件（完整依赖与许可声明以 [NOTICE](NOTICE)、[授权说明](LICENSE-STATUS.md) 及各组件第三方声明为准；提及项目名与产品图标不表示上游背书）：

- **AI 协议与交互参考**：[Agent Client Protocol](https://github.com/agentclientprotocol/agent-client-protocol)、[OpenAI Codex](https://github.com/openai/codex)、[Happier](https://github.com/happier-dev/happier)、[HAPI](https://github.com/tiann/hapi)、[CC Pocket](https://github.com/K9i-0/ccpocket)、[Happy](https://github.com/slopus/happy)
- **终端规范与行为对照**：[Microsoft Windows Terminal](https://github.com/microsoft/terminal)、[xterm](https://invisible-island.net/xterm/)、[kitty](https://github.com/kovidgoyal/kitty)、[Termux](https://github.com/termux/termux-app)、[xterm.js](https://github.com/xtermjs/xterm.js)
- **核心开源组件与素材**：[Avalonia](https://github.com/AvaloniaUI/Avalonia)、[React](https://github.com/facebook/react) / [react-markdown](https://github.com/remarkjs/react-markdown) / [React Virtuoso](https://github.com/petyosi/react-virtuoso)、[CommonMark Java](https://github.com/commonmark/commonmark-java)、[LobeHub Icons](https://github.com/lobehub/lobe-icons) / [ZCode](https://github.com/zai-org/ZCode)、[Nerd Fonts](https://github.com/ryanoasis/nerd-fonts) / [Cascadia Code](https://github.com/microsoft/cascadia-code)、[wcwidth](https://github.com/jquast/wcwidth)

<details>
<summary>展开查看完整参考范围、历史调研记录与组件许可来源表</summary>

### AI 对话与远程协作

| 项目 | 参考范围 |
| --- | --- |
| [Happier](https://github.com/happier-dev/happier) | Agent 能力目录、按 runtime 区分支持范围、模型/权限/恢复能力描述，以及 ACP 接入边界。 |
| [HAPI](https://github.com/tiann/hapi) | 移动聊天分块、工具分组、审批、历史翻页与阅读位置、Agent 配置描述，以及 Web/原生客户端共用会话服务的设计。仅参考行为和架构，未移植其产品源码。 |
| [CC Pocket](https://github.com/K9i-0/ccpocket) | 电脑为会话权威、增量历史、输入回执、断线恢复、简洁聊天投影，以及文件/HTML 预览的隔离边界。 |
| [Happy](https://github.com/slopus/happy) | 消息 ID 与回执归并、工具结果和审批关联、跨设备加密同步的交互与一致性规则。 |
| [Agent Client Protocol](https://github.com/agentclientprotocol/agent-client-protocol) | Agent 初始化、会话、能力协商与动态配置等协议定义；实际支持范围按 TermLink 各适配器实现和已验证能力解释。 |
| [OpenAI Codex](https://github.com/openai/codex) | Codex 原生协议接入与 Windows 终端颜色查询、输入记录和探测时限等兼容行为；终端适配来源见 [显示还原修复记录](docs/TERMINAL_FIDELITY.md)。 |

移动端调研还比较过 [Agmente](https://github.com/rebornix/Agmente)、[AionUi](https://github.com/iOfficeAI/AionUi)、[Lody](https://github.com/LodyAI/Lody)、[CloudCLI / Claude Code UI](https://github.com/siteboon/claudecodeui) 和 [AgentAPI](https://github.com/coder/agentapi)，详见 [手机客户端调研](docs/AI_MOBILE_CLIENT_RESEARCH_20261003.md)、[聊天功能对照](docs/AI_CHAT_GAP_ANALYSIS_20261004.md) 和 [Web/Host 架构评估](docs/AI_WEB_HOST_ARCHITECTURE_FEASIBILITY_20261004.md)。

### 终端与移动端交互

| 项目 | 参考范围与当前关系 |
| --- | --- |
| [Microsoft Windows Terminal](https://github.com/microsoft/terminal) | Windows 终端宿主、ConPTY、窗口尺寸、颜色、查询回复和输入行为对照。应用随包使用微软 ConPTY 原生组件，保留其 [许可声明](win-agent/src/SessionHost/ConPTY-NOTICE.txt)。`terminal-core` 中固定字符映射数据的来源另见 [许可文本](docs/licenses/Legacy-Charsets-MIT-LICENSE.txt)。 |
| [Termux](https://github.com/termux/termux-app) | 早期 Android 终端引擎、IME、触控选择、键盘和滚动交互研究。旧派生模块已退役并迁出，当前 Android 产品与测试使用自有 native core/JNI/View；Windows 旧快照兼容路径保留有来源记录的字宽数据，详见 [迁出与保留边界](docs/archive/TERMUX_CLEANUP_20261008.md)。 |
| [xterm.js](https://github.com/xtermjs/xterm.js) | 早期 WebView 方案、终端能力与主题对照。仓库保留独立 [离线参考 Harness](terminal-reference/xterm-harness/README.md) 及其 [第三方声明](terminal-reference/xterm-harness/THIRD_PARTY_NOTICES.md)，不作为当前 Android 产品的终端引擎。 |
| [ConnectBot termlib](https://github.com/connectbot/termlib) | 早期 Android 原生终端与 libvterm 适配方案评估，未接入当前 native core 主链。 |
| [xterm](https://invisible-island.net/xterm/) / [kitty](https://github.com/kovidgoyal/kitty) | [xterm 控制序列](https://invisible-island.net/xterm/ctlseqs/ctlseqs.html)、[Kitty 键盘](https://sw.kovidgoyal.net/kitty/keyboard-protocol/) 与 [图形协议](https://sw.kovidgoyal.net/kitty/graphics-protocol/) 用于终端语义参考；具体实现和限制由自有 core 的 profile 与资源契约定义。 |

早期选型还比较过 [xterm.dart](https://github.com/TerminalStudio/xterm.dart)、[hterm](https://github.com/libapps/libapps-mirror)、[Android Terminal Emulator](https://github.com/jackpal/Android-Terminal-Emulator) 和 [WezTerm](https://github.com/wezterm/wezterm)，详见 [Android 引擎调研](docs/ANDROID_TERMINAL_ENGINE_RESEARCH.md)。

### 实际使用的部分组件与资源

| 来源 | 用途与声明 |
| --- | --- |
| [Avalonia](https://github.com/AvaloniaUI/Avalonia) | 桌面客户端 UI 框架，见 [PC 客户端说明](pc-client/README.md)。 |
| [React](https://github.com/facebook/react)、[react-markdown](https://github.com/remarkjs/react-markdown)、[React Virtuoso](https://github.com/petyosi/react-virtuoso) 等 | 自有 AI Web UI 的运行依赖，见 [AI Web 第三方说明](ai-web/THIRD_PARTY.md) 与 [package-lock.json](ai-web/package-lock.json)。 |
| [CommonMark Java](https://github.com/commonmark/commonmark-java) | Android 原生 Markdown 解析依赖，随包保留 [CommonMark 许可](android/app/src/main/assets/licenses/commonmark-LICENSE.txt)。 |
| [LobeHub Icons](https://github.com/lobehub/lobe-icons) / [ZCode](https://github.com/zai-org/ZCode) | Agent 图标来源、哈希、转换方式及许可见 [Agent 图标声明](android/app/src/main/assets/licenses/ai-agent-icons-NOTICE.md)。ZCode 官方远控网页由其官方加载，不复制或重分发其网页资源。 |
| [Nerd Fonts](https://github.com/ryanoasis/nerd-fonts) / [Cascadia Code](https://github.com/microsoft/cascadia-code) | Android 终端内置 CaskaydiaCove Nerd Font Mono；固定版本、哈希与 OFL 声明见 [字体来源](android/terminal-engine-api/src/main/assets/termlink-fonts/NOTICE.txt)。 |
| [wcwidth](https://github.com/jquast/wcwidth) | Windows 旧 V1 快照兼容字宽数据的上游来源，经 Termux `WcWidth.java` 引入；保留 [固定 revision 与 MIT/原始声明](win-agent/src/Agent/WcWidth-NOTICE.txt)。 |

自有终端核心的更多参考与数据来源见 [terminal-core 致谢](https://github.com/myucxy/terminal-core#参考项目与致谢)。

</details>
