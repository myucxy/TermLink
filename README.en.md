<div align="center">
  <img src="server/internal/webportal/assets/termlink-app-icon.svg" width="76" height="76" alt="TermLink Logo">
  <h1>TermLink</h1>
  <p><strong>End-to-end encrypted remote CLI terminals, AI agent workspace, and file management</strong></p>
  <p>
    <a href="README.md">简体中文</a> · <strong>English</strong>
  </p>
  <p>
    <a href="https://github.com/myucxy/TermLink/releases/latest"><img src="https://img.shields.io/github/v/release/myucxy/TermLink?label=Release&color=2563eb" alt="GitHub Release"></a>
    <a href="https://hub.docker.com/r/myucxy/termlink"><img src="https://img.shields.io/docker/v/myucxy/termlink?sort=semver&label=Docker%20Hub&color=0ea5e9" alt="Docker Hub"></a>
    <a href="https://github.com/myucxy/TermLink/actions/workflows/checks.yml"><img src="https://img.shields.io/github/actions/workflow/status/myucxy/TermLink/checks.yml?branch=main&label=CI" alt="CI Status"></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0--only-10b981" alt="License: GPL-3.0-only"></a>
  </p>
  <p>
    <a href="#product-and-feature-demos">Demos</a> ·
    <a href="#platforms-and-quick-start">Download</a> ·
    <a href="#key-capabilities">Capabilities</a> ·
    <a href="#architecture-and-security-boundaries">Architecture</a> ·
    <a href="#repository-layout">Repository</a> ·
    <a href="#contributing-security-and-releases">Releases</a>
  </p>
</div>

---

TermLink lets you operate **managed CLI terminals, local AI agent conversations, and files on your computer** from **Android** or the built-in **Web browser workspace (`/app/`)**. Commands and agents run on your computer while the data plane stays end-to-end encrypted (E2EE) between clients; you can self-host the relay and identity server.

> [!NOTE]
> Project-owned code uses [GPL-3.0-only](LICENSE) (commercial use allowed). `terminal-core` also uses GPLv3 and is planned for publication in its separate repository; third-party materials retain their own terms. See [license and source delivery](LICENSE-STATUS.md).

## Key capabilities

- **Managed CLI terminals**: Full remote terminal sessions with keyboard shortcuts, mouse reporting, explicit window sizing, host-owned scrollback history, and seamless reconnect recovery.
- **12 official AI agents**: Create or resume conversations strictly from capabilities actually reported by your computer, with model selection, reasoning effort, file attachments, tool inspection, permission approvals, and interruption controls where supported by each agent protocol.
  - **Native adapters**: Claude Code, OpenAI Codex, ZCode
  - **ACP v1 adapters**: OpenCode, Grok, Gemini CLI, Cursor Agent, GitHub Copilot CLI, Kimi CLI, Kiro CLI, Qwen Code, AGY
- **Web browser workspace (`/app/`)**: Built into the server with step-up browser device enrollment, E2EE live terminal control, and an encrypted AI workspace.
- **Remote file management**: Browse and transfer host files, launch AI conversations directly from a folder, and jump from AI file references back to the matching directory.
- **Unified GitHub Releases updates & self-hosting**: All client platforms check, verify SHA-256 digests and pinned publisher signatures, and download updates directly from [GitHub Releases](https://github.com/myucxy/TermLink/releases). The server ships as a multi-arch (`linux/amd64`, `linux/arm64`) Docker image with embedded identity, Web admin portal, and PostgreSQL metadata storage.

> [!TIP]
> Available models and controls vary by agent protocol. An installed CLI does not imply an authenticated vendor account or usable quota. ZCode desktop remote uses its official web entry point under a separate network boundary; see [current architecture](docs/architecture/CURRENT.md).

## Product and feature demos

| Windows Terminal & Android TUI Sync | CLI, AI & Files Feature Overview |
| :---: | :---: |
| <a href="docs/media/feature-demos/English/00_Full_demos/01_TUI_on_Windows_and_Android.mp4"><img src="docs/media/feature-demos/previews/tui.gif" width="420" alt="Windows Terminal and Android TUI preview"></a> | <a href="docs/media/feature-demos/English/00_Full_demos/02_Feature_overview.mp4"><img src="docs/media/feature-demos/中文/00_完整演示/02_功能总览.png" width="420" alt="CLI, AI and files feature overview"></a> |
| [English TUI demo (~1m 22s)](docs/media/feature-demos/English/00_Full_demos/01_TUI_on_Windows_and_Android.mp4) · [中文](docs/media/feature-demos/中文/00_完整演示/01_TUI双端同步.mp4) | [English overview (~1m 40s)](docs/media/feature-demos/English/00_Full_demos/02_Feature_overview.mp4) · [中文](docs/media/feature-demos/中文/00_完整演示/02_功能总览.mp4) |

- **More demos**: [English product videos](docs/media/feature-demos/English/06_Product_videos/README.md) · [English catalogue](docs/media/feature-demos/English/README.md) · [中文目录](docs/media/feature-demos/中文/README.md) · [Local HTML index](docs/media/feature-demos/index.html)

<details>
<summary>Expand recording and production notes</summary>

- **TUI demo**: Windows Terminal running `pwsh 7.6.6` with Codex, Claude Code, and OpenCode; Android sends real `hi` prompts and displays live responses.
- **Feature overview**: Demonstrates CLI, AI conversations, model/permission options, file operations, and dark theme.
- **Editing**: Screen activity runs at 2x speed while narration and subtitles keep normal pace; both terminal panels share one retimed source. Each language includes 2 full demos, 15 feature clips, and 5 product videos stored directly in `docs/media/feature-demos/`. See [recording notes](docs/media/feature-demos/README.en.md).

</details>

## Platforms and quick start

| Platform / Component | Deliverable | Update Channel | Status & Notes |
| --- | --- | --- | --- |
| **Android** | [GitHub Releases](https://github.com/myucxy/TermLink/releases) (signed APK) | In-app GitHub Releases check & signature verification | Production deliverable (Android 8.0 / API 26+) |
| **Windows x64** | [GitHub Releases](https://github.com/myucxy/TermLink/releases) (Setup installer) | In-app GitHub Releases check & Authenticode pinning | Production deliverable (Desktop UI, Agent, ConPTY SessionHost) |
| **macOS** | [GitHub Releases](https://github.com/myucxy/TermLink/releases) (`osx-arm64` / `osx-x64` ZIP) | In-app GitHub Releases check, leaf cert pinning & atomic swap | Self-signed Apple Silicon / Intel ZIPs; see [macOS guide](pc-client/MACOS.md) |
| **Web Workspace** | Built-in server route `/app/` | Upgraded with server image | Step-up browser enrollment, E2EE live terminal & AI workspace |
| **Server (Self-hosted)** | [Docker Hub `myucxy/termlink`](https://hub.docker.com/r/myucxy/termlink) (`amd64` / `arm64`) | Docker image upgrade | Production deliverable with embedded OIDC, admin portal & Relay; see [Server README](server/README.md) |
| **Linux Desktop** | Build from source | — | Desktop adapters in progress; not yet complete product acceptance |
| **iOS (iPhone / iPad)** | Source in [ios/](ios/README.md) | — | Under development; not yet built in Xcode or verified on devices |

### Quick links

- **Download latest clients & corresponding source**: [GitHub Releases (Latest)](https://github.com/myucxy/TermLink/releases/latest) · [Release records](docs/releases/README.md)
- **Self-host the server**: [Server README](server/README.md) (`docker.io/myucxy/termlink`)
- **First-time setup**: [Quick start](docs/guides/QUICK_START.md)
- **Build from source**: [Build guide](docs/development/BUILDING.md) · [Contributing](CONTRIBUTING.md)

> [!IMPORTANT]
> - **Signing trust boundaries**: Windows and macOS deliverables currently use TermLink's pinned self-signed publisher certificates. Cryptographic signature verification is distinct from public CA trust, Windows SmartScreen reputation, or Apple notarization.
> - **Transport scope**: Current CLI and AI usage and release acceptance scope is **Relay Only**. Retained LAN/NAT code is not a claim of verified deployment.

## Architecture and security boundaries

```mermaid
flowchart LR
    A["Android Client<br/>CLI / AI / Files"] <-->|HTTPS / WSS| P["External HTTPS Reverse Proxy"]
    B["Web Workspace /app/<br/>E2EE Terminal / AI"] <-->|HTTPS / WSS| P
    P <--> S["TermLink Server<br/>Identity / Metadata / Relay"]
    W["Windows / macOS<br/>Desktop UI / Agent / Local Tasks"] <-->|HTTPS / WSS| P
    S --> D[("PostgreSQL")]
```

- **End-to-end encryption (E2EE)**: Normal CLI sessions and structured TermLink AI conversations traverse an E2EE channel between clients. Server/PostgreSQL manage identity, authorization, device trust, metadata, and routing; they do not execute host commands or persist complete terminal/AI transcripts or file objects.
- **Separate boundaries**: Third-party AI agent APIs and ZCode's official web remote maintain their own network and authentication boundaries. See [current architecture](docs/architecture/CURRENT.md).

## Repository layout

| Directory | Role |
| --- | --- |
| [android](android/README.md) | Android UI, crypto/network integration, native terminal bindings, and view |
| [pc-client](pc-client/README.md) | Avalonia cross-platform desktop UI and Windows / macOS / Linux platform adapters |
| [win-agent](win-agent/README.md) | Windows Agent, AI adapters, ConPTY SessionHost, Setup installer, and updater |
| [server](server/README.md) | Go server, embedded identity, metadata, relay, `/app/` workspace, and administration |
| [ai-web](ai-web/README.md) | Application-owned AI conversation web UI embedded in clients |
| [protocol](protocol/README.md) | Versioned messages, Protobuf contracts, crypto envelopes, and shared test vectors |
| [ios](ios/README.md) | iPhone/iPad client source under development (not yet built or device-accepted) |
| [docs](docs/README.md) | User guides, development, architecture, release records, and provenance |

<details>
<summary>Expand auxiliary directories and core library details</summary>

| Directory | Role |
| --- | --- |
| `native/terminal-core` | Locked prebuilt terminal core libraries; source and builds live in the separate GPLv3 [core repository](https://github.com/myucxy/terminal-core) |
| [network-core](network-core/README.md) | Optional direct-transport experiment core; current acceptance uses Relay Only |
| `scripts/`, `release/` | Build, artifact verification, corresponding-source packaging, and release scripts |
| `testdata/`, `technical-validation/` | Shared test vectors, protocol fixtures, and cross-platform validation tools |

</details>

## Contributing, security and releases

- **Client releases (`vX.Y.Z` annotated tag with `build=N`)**: Triggers the [GitHub client release pipeline](docs/development/GITHUB_RELEASE.md) to build, sign, verify, and publish Android APK, Windows x64 Setup, macOS Apple Silicon / Intel ZIPs, and complete corresponding source to GitHub Releases.
- **Server releases (`server-vX.Y.Z` annotated tag with `build=N`)**: Builds and verifies the dual-architecture (`linux/amd64`, `linux/arm64`) Server OCI archive on GitHub Releases and automatically publishes the verified multi-arch index to Docker Hub (`docker.io/myucxy/termlink`).
- **Continuous verification**: `Repository checks` and `Docker server image checks` validate public docs, secret scanning, Go/Web/source-archive tests, and amd64 container startup, database migrations, readiness, and restart recovery.

[Contributing](CONTRIBUTING.md) · [Security reports](SECURITY.md) · [Release runbook](docs/RELEASE_RUNBOOK.md) · [Open-source readiness](docs/development/OPEN_SOURCE_READINESS.md)

## References and acknowledgements

Thanks to the open-source projects and maintainers whose public protocols, terminal specifications, UI research, and components informed or support TermLink (see [NOTICE](NOTICE), [license status](LICENSE-STATUS.md), and component notice files for complete attribution; project names and marks do not imply endorsement):

- **AI protocols & collaboration**: [Agent Client Protocol](https://github.com/agentclientprotocol/agent-client-protocol), [OpenAI Codex](https://github.com/openai/codex), [Happier](https://github.com/happier-dev/happier), [HAPI](https://github.com/tiann/hapi), [CC Pocket](https://github.com/K9i-0/ccpocket), [Happy](https://github.com/slopus/happy)
- **Terminal specifications & research**: [Microsoft Windows Terminal](https://github.com/microsoft/terminal), [xterm](https://invisible-island.net/xterm/), [kitty](https://github.com/kovidgoyal/kitty), [Termux](https://github.com/termux/termux-app), [xterm.js](https://github.com/xtermjs/xterm.js), [ConnectBot termlib](https://github.com/connectbot/termlib)
- **Shipped components & assets**: [Avalonia](https://github.com/AvaloniaUI/Avalonia), [React](https://github.com/facebook/react) / [react-markdown](https://github.com/remarkjs/react-markdown) / [React Virtuoso](https://github.com/petyosi/react-virtuoso), [CommonMark Java](https://github.com/commonmark/commonmark-java), [LobeHub Icons](https://github.com/lobehub/lobe-icons) / [ZCode](https://github.com/zai-org/ZCode), [Nerd Fonts](https://github.com/ryanoasis/nerd-fonts) / [Cascadia Code](https://github.com/microsoft/cascadia-code), [wcwidth](https://github.com/jquast/wcwidth)

<details>
<summary>Expand provenance and notice links</summary>

- Termux-derived Android modules were retired; Windows bundles Microsoft ConPTY components and retains documented legacy width provenance. `xterm.js` remains only in an independent reference harness. See [migration boundaries](docs/archive/TERMUX_CLEANUP_20261008.md).
- Detailed attribution tables and third-party notices: [full Chinese reference table](README.md#参考项目与致谢), [NOTICE](NOTICE), [dependency inventory](docs/licenses/dependency-inventory.json), [AI Web notices](ai-web/THIRD_PARTY.md), [server notices](server/THIRD_PARTY_NOTICES.md), [icon provenance](android/app/src/main/assets/licenses/ai-agent-icons-NOTICE.md), and [font provenance](android/terminal-engine-api/src/main/assets/termlink-fonts/NOTICE.txt).

</details>
