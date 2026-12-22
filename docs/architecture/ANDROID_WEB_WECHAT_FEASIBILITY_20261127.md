# Android 功能迁移至独立 Web 与微信小程序的可行性

评估日期为 2026-11-27。Android 产品基线取应用仓库 `405557950753`，核心以 Android 锁定的 `0d5b8d9fbdfc` 为准。下文的「全 Web」指用户在桌面或手机浏览器打开网页即可使用，PWA 安装可选；电脑继续运行现有 Agent 和终端宿主，CLI 与结构化 AI 均走 Relay Only。评估依据是产品源码、平台文档和一次桌面 Chrome 加密验证。微信真机、移动浏览器、生产 Relay 和提审结果均待验证。[架构分工][architecture] · [Android 核心锁][lock]

## 立项判断

| 候选产品 | 可以交付的价值 | 决定范围的限制 | 建议 |
| --- | --- | --- | --- |
| 独立 Web / PWA | 跨平台使用自己的电脑，前台完成设备管理、CLI、结构化 AI、审批和文件操作。用户从当前实例的门户进入同源工作台。 | 要新增受信浏览器设备、两条 WebSocket 握手、端侧密钥和终端 WASM。密钥保护、系统快捷键、后台运行和文件落盘体验随浏览器而异。 | **优先立项。** 以可验证的前台业务对等为目标，Android 继续承接原生系统体验。 |
| 微信原生小程序 | 在已配置服务上看设备与任务状态，收到提醒后打开待办，经端侧解密、复核并审批。前台短会话、目录浏览和小文件可以继续扩展。 | 任意自托管域名、5 GiB 级跨重启续传、任意第三方页面、后台长连接均有实质限制。完整 CLI 还要单独适配渲染和输入。 | **适合作为轻客户端。** 如果以上能力必须全部保留，不建议投入一套完整小程序。 |
| 小程序中嵌入 Web（`web-view`） | 符合主体、业务域名条件时，可直接复用独立 Web 的对话页或工作台。 | 个人类型小程序目前不能使用该组件。H5 到小程序的 `postMessage` 只在后退、销毁、分享等时机交付，无法接替 Android 的实时桥。 | 已有可独立运行的 Web 后再选。会话、解密和输入留在同一 H5 上下文，每个容器独立验证。 |

**如果「所有功能」包含任意服务器、原生安装更新、系统集成和大文件恢复体验，两条路线都不能逐项替代 Android。** 如果目标是让用户免装手机 App，在前台完成一次远程工作，独立 Web 值得做。微信的收益集中在少步骤、高频率的查看与处置。[WebSocket 标准][ws] · [微信网络][wx-net] · [微信网页容器][wx-view] · [微信文件系统][wx-fs]

## Web 工作台与 Server 的部署边界

**已确认的部署要求：工作台和管理后台共用当前 Server 的域名、协议和对外端口。** 用户打开已部署实例，在门户点击「工作台」进入 `/app/`。管理后台沿用该实例现有的管理路径。工作台自动使用浏览器地址栏中的实例，用户无需填写服务器地址。

HTTP API 使用当前站点。浏览器工作台通过 `/app/relay/connect` 进入现有实时 Relay，使用当前页面的主机和端口。原生客户端继续使用 `/v1/realtime` 与 `/v1/file-transfers`，浏览器文件代理的握手仍需接入。前端可随 Server 镜像部署到不同实例。

**开发进度（2026-12-02）。** NAS 上的 `0.3.19 / 149` 提供只读工作台 `/app/`，每表最多显示 50 条电脑或终端会话。工作树已接上浏览器设备登记和状态查询。用户在工作台完成密码或 MFA 验证后，浏览器生成当前账号专用的 Ed25519 和 X25519 密钥，并把不可导出的私钥保存在 IndexedDB。服务端校验同源、CSRF、账号绑定、签名和请求重放，登记结果可在个人中心查看或撤销。刷新页面会签名查询设备状态。已登记的浏览器可以从在线且支持目录功能的自有主机读取端到端加密的终端会话目录。目前只读终端的进展见 2026-12-03 记录。

**浏览器登记验收。** 在本地 Docker 的独立 PostgreSQL 上使用 Chrome 和同址 HTTPS，跑通登录、安全验证取消及重试、登记、刷新恢复、320 px 窄屏、个人中心禁用和禁用后拒绝。`node --test server/ops/workspace-device.test.mjs` 验证签名格式和本地密钥边界，Go 的工作台测试另外覆盖跨账号、重放、CSRF、未登录及撤销。存储迁移版本为 `56`。

**加密会话目录验收。** 工作台的签名请求获得绑定登录会话、设备、来源及账号的 30 秒单次 Cookie，通过 `/app/relay/connect` 接到现有 Relay。浏览器用既有 X25519、HKDF 和 ChaCha20-Poly1305 协议请求主机目录，目录标题在浏览器解密。目录阶段的 PC Agent 获得该浏览器的 `VIEW` 公钥。Go 回归覆盖跨账号、撤销、过期、兑换重放以及原生客户端握手。最终使用独立 PostgreSQL 通过 1,500 项 Server 测试及子用例和 `go vet`；本次没有 Valkey 测试实例，依赖 Valkey 等外部环境的用例按既有条件跳过。Chrome 在本地 320 px HTTPS 页面通过实际 Go Relay 与独立主机测试端互通，确认密文解密和标题纯文本渲染。生产 NAS 仍运行只读版。

**终端核心 WASM 验收。** 同级 `terminal-core` 仓库用 Rust `1.97.1` 构建零导入浏览器模块。应用侧绑定已在 Node 中验证 UTF-8 跨事件、CSI、宽字符、Render Frame V5 文本投影、快照导入和续接。终端接入、快照分片、流控、输出 ACK、AI 和终止会话的封包已按现有协议写成浏览器模块。快照分片校验同一对象的顺序、元数据和摘要，再验证收件设备、主机、epoch 和状态契约；文本及两种图形状态均经 Rust WASM 导入验证。Server 可加载通过 SHA-256 校验的预编译 WASM，浏览器终端的阶段验收见下文。运行 `TERMLINK_WORKSPACE_CORE_WASM=/path/to/termlink_terminal_ffi.wasm node --test server/ops/workspace-*.test.mjs` 可同时验证浏览器协议与 WASM 绑定。

**只读终端验收（2026-12-03）。** 工作台从主机会话目录打开终端，通过同源 HTTPS 和现有加密 Relay 接收 `terminal_state_2_21_v2` 的主机快照，将其加载进 WASM 后继续应用实时输出和尺寸变化。浏览器以连续序号回复 ACK。连接中断、输出缺口或 Agent 恢复连接时重新请求快照。已结束或已中断的会话可查看主机仍保留的最后画面。文本视口按终端核心的单元格渲染 ANSI 调色板、真彩色、宽字符和光标。实时查看时可以冻结主机快照保留的滚动区域，分页后返回实时视口，也可主动复制当前画面。浏览器授权为 `VIEW`，控制租约、输入、终止会话和清理仍待接入。

本地验证使用独立 PostgreSQL、真实 Chromium、自定义 HTTPS 端口、Go Relay 和一个独立加密主机测试端。覆盖浏览器设备签名、订阅、快照恢复、实时输出、连续 ACK、取消订阅、320 px 页面及纯文本渲染。Node/WASM 通过 53 项测试，另覆盖主机重新订阅、已结束会话的最后画面、冻结画面的稳定性和错误快照不推进 ACK。Server 在隔离 PostgreSQL 和 Valkey 上通过 1,542 项测试及子用例，3 项依赖其他测试条件的用例跳过。以 `termlink-server:workspace-terminal-dev-20261203` 启动本地 `linux/arm64` 容器，验证健康检查、登录跳转、WASM 响应类型与摘要。Mac 和 Windows 正式 Agent 仍待实际设备联测。终端图形、主机完整历史分页、实时控制、AI 和文件操作仍有差距。

本地启用时，将 `TERMLINK_WORKSPACE_CORE_WASM` 指向独立核心仓库构建的 WASM，并用 `TERMLINK_WORKSPACE_CORE_SHA256` 指定对应的 SHA-256。两项为空时，工作台提供会话目录。用户从已部署站点打开 `/app/` 即可，浏览器沿用站点主机和端口。

**首版复核。** 可信电脑使用数据库心跳和当前 Server 的实时连接判断在线，两条数据来源都按账号隔离。待登记、禁用或撤销的电脑显示远程访问不可用，已失去设备授权的会话也会停止显示为运行中。会话续期失败后结束请求，读取期间遇到账号停用则拒绝访问。回归覆盖登录、权限、查询上限和失败响应，以及实库通过自定义 HTTPS 端口的同域访问。 后续本地整机测试见 [Docker 复核记录](../testing/WEB_WORKSPACE_DOCKER_REVIEW_20261127.md)。

| 层次 | 建议如何接入 |
| --- | --- |
| 源码与打包 | 新工作台独立于门户模板，按需复用 `ai-web` 的对话组件。现有 Vite 输出指向 Android 资产目录，需为工作台单设构建目标。构建时将 JS、CSS 和已校验的 core WASM 交给 Go 的 `embed`。当前 Docker 构建上下文只放行有限目录，接入时需显式纳入所选构建输入与许可。 |
| 路由与权限 | `/app/` 已由 Go 门户提供，后续的前端页面刷新回退只作用于工作台前缀。原有门户处理账号、管理和登录，`/v1/` 处理产品 API。账号可复用 OIDC 单点登录，工作台独立登记浏览器公钥，并按用户、设备与控制租约授权。实时和文件入口目前都要求空 `Origin`，同镜像或同域均需下文所述的浏览器握手适配。 |
| 运行时与数据 | 浏览器生成和保管设备私钥、解密数据、渲染终端及 AI 对话。Go 负责提供网页、校验身份、授权和转发密文，远程命令及 AI 任务继续由用户电脑执行。静态资源可缓存，凭据、会话正文和下载内容不纳入公共缓存。 |

工作台与后台共享浏览器来源，各自的 URL 路径只标识功能入口。服务端逐请求校验管理角色和敏感操作权限。工作台使用已登记的浏览器设备身份，远程操作继续校验设备授权和控制租约。[Server 路由][server-mux] · [门户资源与会话][portal-code] · [镜像输入][server-build] · [构建上下文][server-context] · [AI 前端构建][ai-vite] · [浏览器来源定义][origin-spec]

## `/app/` 功能状态（2026-12-03）

| 功能 | 当前实现 | 仍需对齐的验收 |
| --- | --- | --- |
| 账号、浏览器设备和主机目录 | 同地址登录、登记、查询、撤销、主机在线状态、加密目录 | 主机的全部设置和活动入口 |
| CLI 查看 | `terminal_state_2_21_v2` 加密快照、实时输出、重连、ANSI 色彩、光标、局部滚动历史及画面复制 | 正式 Windows 和 Mac Agent 联测、图形协议及 Broker、历史全文、Shell 锚点 |
| CLI 控制 | 浏览器以 `VIEW` 权限订阅 | 新建与重开，多会话切换，取得和释放控制权，输入法、快捷键、调整大小、主动结束及批量清理 |
| AI 和文件 | 已有部分浏览器封包与主机接口 | 从 `/app/` 完成 AI 会话、流式输出、模型、审批、附件、远程浏览、上传、下载及续传 |
| 系统集成 | 页面可切换主题，浏览器权限允许时可主动复制终端画面 | 推送、后台恢复和浏览器内的安装/更新体验；Android APK 安装和系统级入口继续使用原生渠道 |

## Android 功能逐项对照

「可做」表示所需业务语义有实现路径，仍需开发与联测。「有条件」说明某些部署、设备或使用方式必须明确限定。

| Android 用户操作 | 独立 Web / PWA | 微信原生小程序 |
| --- | --- | --- |
| 选择服务器、注册、登录、账号设置、退出并切换账号 | 注册、登录及账号切换可做。浏览器打开哪个实例就连接哪个实例；使用其他实例时直接访问其网址。设备身份按实例和账号隔离。 | 有条件。HTTPS 请求域名和 WSS 域名要预配置。可提供受管实例清单；普通用户临时输入任意公网自建服务器，无法保留 Android 的连接体验。微信登录如启用，还要绑定 TermLink 账号及该端公钥。 |
| 设备列表、在线状态、按主机能力提供入口、设备登记与撤销、活动和历史 | 可做。沿用服务器授权、主机目录和状态回执。Web Portal 已有账号和管理页面，新工作台需要自己的受信设备。 | 已配置实例可做。会话目录、最近活动、主机是否在线适合作为首版。已撤销设备不得因本地缓存继续读取内容。 |
| 新建或重开 CLI、多标签、查看或取得/释放控制权、显式窗口调整、停止进程、批量清理已结束会话 | 可做。创建按主机上报的 Shell 与工作目录，保留多端控制租约、确认和逐项回执。关闭标签只关闭本端视图。 | 前台可做。复用实时连接、按能力呈现操作。回到前台先重读主机和控制版本，再决定是否允许输入。 |
| 实时终端、TUI、中文宽字符、Unicode 16、图形、快照/增量、Broker 捕获、冻结历史分页、Shell 锚点 | 高难度。将同版核心制成 WASM，在 Worker 应用事件，用 Canvas 渲染网格、光标、字体和图形资源。保留主机选择的状态格式。 | 高难度。需 `WXWebAssembly`、小程序 Canvas 和独立渲染适配，受单包、内存及跨线程传输限制。建议只在真机验证过的状态格式上开放 CLI。 |
| 中文输入法、粘贴、Ctrl/Alt/功能键、触摸选区、鼠标模式和滚轮、快捷键 Dock 和排列 | 前台可做大部分。处理组合输入提交去重、键盘遮挡、鼠标报告和系统保留按键；为被拦截的组合键提供屏上按键。 | 基础输入和屏上快捷键可做。输入控件与网格焦点、外接键盘、连续触控和输入法组合事件需分别在微信 iOS/Android 验证。 |
| 终端剪贴板请求、响铃、进度及通知跳转 | 有条件。保留用户确认与租约检查，按权限读写剪贴板；音频激活或通知权限不足时在页面内展示。 | 有条件。以用户动作调用可用接口，进度可在页内显示。后台消息另走订阅渠道。 |
| 结构化 AI 会话、流式输出、工具、Diff、计划、用量、审批和多选问答；切模型、推理强度、权限与工作目录 | 可复用 React 对话呈现。补浏览器宿主处理草稿、排队、回执、控制权及重连；创建会话、原生输入和设备选择另接。 | 原生界面需重写。优先做摘要和审批表单，决定是否继续投入流式长列表、代码块、Diff。均按主机实际能力开放。 |
| AI 历史、搜索、续聊、分支/回退等 Agent 专属动作；模型运行时授权 | 前台可做。复用主机历史与操作 ID，按 Agent 能力显示。Codex 设备码可引导用户到官方授权页，其他 Agent 沿用实际设置提示。 | 历史与操作可移植。第三方授权页能否在容器内打开需逐域核实；可提示用户在电脑完成，再回小程序刷新状态。 |
| ZCode `desktop_remote` 官方远控页 | 可尝试顶层打开官方页，独立验证会话交接及返回。内嵌另受对方的嵌入策略、Cookie 等约束。 | 有条件。实际第三方地址、跳转链和业务域名需获支持；缺少域名控制权或主体资格时不承诺内嵌。官方页不应获得 TermLink 凭据或设备桥。 |
| AI 附件、拍照/选图、文件上传、产物保存、静态 HTML/图片预览、打开所在目录和返回草稿 | 可做。使用用户授权的文件和相机入口、端侧分块和隔离预览；目录跳转重新检查同一 PC、会话与工作区。 | 部分可做。选媒体和从聊天选文件有正式接口，本地文件来源、类型、保存和转发方式随宿主变化；首版可限定类型和大小。 |
| 远程盘符与目录、翻页、本目录名称搜索、收藏、从目录启动 CLI/AI | 可做。复用主机枚举、搜索和权限，网页无需取得本机整盘权限。 | 可做。目录与收藏比大文件更适合首版；分页和搜索结果绑定 PC、路径、查询和偏移。 |
| 文件或目录 ZIP 下载、下载中心、取消、重试、跨重启续传、校验和最终保存 | 有条件。优先按块写站点私有文件，再导出到用户选定目标。能取得可写文件句柄的平台可单独验证流式保存；配额不足或只有普通下载入口时要明确降级。 | 小文件可做；**5 GiB 跨重启续传无法按现有持久缓存设计对等**。动工前限定任务上限，预留剩余空间；大文件引导使用具备容量的桌面 Web 或 Android。 |
| 远程电脑 Agent 升级资格、发起、取消、跟踪结果；手机自身更新 | 电脑升级沿用服务器固定目标和 Agent 验签回执。网页端通过资源版本更新，PWA 需协调旧标签、缓存与协议版本。 | 电脑升级也可做，由原主机执行。小程序版本通过微信发布和更新机制交付。Android 的 APK 下载、验签、调用安装器只属于原生渠道。 |
| AI 本地通知、允许本次/拒绝、冷启动定位、切后台与弱网恢复 | 支持平台可增设 Web Push；iOS/iPadOS 的主屏幕 Web App 需用户主动订阅。所有通知只携带最小定位信息，打开后复核待办、控制权和有效期。 | 订阅消息需要模板、用户授权及适用资格。建议点击后进入审批页；后台 JS 会被挂起，按回前台补拉设计。两端都不能用一条常驻 WSS 承诺锁屏送达。 |
| 设置、深浅色、中英文、终端字体导入/颜色/行距、常亮、平板与折叠屏布局 | 主题、语言、快捷键和响应式布局可做；自定义字体、常亮与文件权限按浏览器能力启用。 | 主题、字号、配色、快捷键和宽屏布局可做。字体加载、软键盘避让、系统缩放和常亮按具体机型验证。 |

范围取 Android 的「设备、CLI、AI、设置」四个产品入口及其子页。会员与可信设备独立页在当前 UI 已隐藏，仓库仍有 Play Billing 购买/恢复及设备管理接口。同账号设备仍使用既有信任策略。若以后开放付费，应另评估渠道收款及权益对账。Android 已有本地通知与操作票据，FCM/小米离线送达尚不能作为既有基线。[导航及隐藏页][product] · [客户端行为接口][state] · [AI 对话与桥][ai] · [文件操作][files] · [通知实现边界][alerts] · [屏幕适配][adaptive]

## 四个决定工作量的接口

### 1. 登录之后，浏览器还需要成为受信设备

Android 的常规登录读取账号密码，原生 OIDC 客户端使用 password grant。新 Web 端建议单独注册 OIDC 客户端，使用授权码与 PKCE、固定 HTTPS 回调和独立设备登记。小程序可采用已有账号在可信页面确认的一次性绑定流程，把挑战绑定到本次小程序端生成的公钥；`wx.login` 取得的微信身份本身不授予 PC 访问权。服务端目前只把 `ANDROID`、`IOS` 判为移动设备，文件、快照、控制租约和升级查询里也有类型过滤。应扩展设备类型、签发方与客户端校验、授权查询和撤销逻辑，参考 iOS 保留旧 wire role 的做法，并测试旧 Agent 的接收者列表。[Android 登录][login] · [移动设备定义][mobile] · [文件授权][fileauth] · [iOS 身份兼容先例][ios] · [OAuth 安全规范][oauth] · [微信登录][wx-login]

`/v1/realtime` 与 `/v1/file-transfers` 分别协商 `termlink.realtime.v1`、`termlink.file-transfer.v2`。Android 在升级请求上同时带 Bearer 和设备签名等请求头；两个 Go 入口均要求 `Origin` 为空。浏览器会发送 `Origin`，其标准 JS 构造器只接受 URL 和子协议。同源部署能简化 HTTP，但这两个握手仍需改。一条可行路径是由客户端先签名调用同源 HTTPS，服务端核验后下发短时、单次的 `Secure`、`HttpOnly`、`SameSite=Strict` Cookie，限定到相应升级入口。握手时核对精确来源，原子消费凭证并绑定账号、设备、通道和文件任务。并发文件任务需要可区分的兑换路径或连接标识。保留既有路由授权、撤销检查和旧端握手，长期令牌不进入 URL。微信 `wx.connectSocket` 支持 `header` 和 `protocols`，有望复用较多原认证逻辑，仍须观察真机实际握手与撤销结果。[Android 实时握手][realtime-android] · [Android 文件握手][file-android] · [实时 Relay][relay] · [文件 Relay][file-relay] · [WebSocket 标准][ws] · [微信 Socket][wx-socket]

### 2. 保留 E2EE 的同时，要重新说明客户端信任谁

Android 用不可导出的 Keystore AES-GCM 包装设备私钥材料。协议的设备签名是 Ed25519，密钥协商是 X25519 + HKDF-SHA256，消息加密使用 ChaCha20-Poly1305。Web 或微信端需要字节级兼容，包括方向、序号、nonce、AAD 和接收设备。Web 可用 IndexedDB 保存不可导出包装密钥及密文，微信需验证安全随机数、持久密钥保护和清数据后的重新登记。缺少可接受的长期密钥保护时，先评估仅本次会话信任的模式。服务器继续只处理授权、元数据和密文。[密钥库][vault] · [会话向量说明][vector-doc] · [Web Crypto][crypto] · [微信安全随机数][wx-random]

**本次实测。** macOS 的 Google Chrome `158.0.8127.37`，临时浏览器配置，回环页面只读仓库测试向量。通过 `crypto.subtle` 生成 Ed25519 密钥并签名验签成功；导入向量手机侧 X25519 私钥和电脑公钥，执行两次 HKDF，得到的 `pairwise_key`、`session_key` 均与向量逐字节相同。按 `ChaCha20-Poly1305` 名称导入会话密钥时返回 `NotSupportedError`。该环境需要经过审查的端侧实现，再用向量的 nonce、AAD、明文和密文验证加解密及篡改拒绝。本次未测这段备用实现及真机。不能把 wire 算法换成 AES-GCM 后继续声明兼容。[本次测试向量][vector]

当前实例负责交付浏览器执行的代码。不可导出的私钥仍可被同源脚本调用，用户需信任该实例部署的前端版本。建议固定资源版本，按页面设置 CSP，使用禁止脚本的沙箱隔离第三方内容预览。发布 WASM 时按项目要求交付匹配 revision 的对应源码和许可。[Web Crypto][crypto] · [CSP][csp] · [项目发布要求][release]

### 3. 终端对等的验收单位是可恢复的会话

现有 `ai-web` 的 `window.TermLink.postMessage` 请求原生宿主处理动作，React 组件可复用；Server Web Portal 负责账号和管理。CLI 则依赖另一套状态机。Android 支持 `terminal_state_2_21_v2`、`terminal_state_2_22_v1` 和 `terminal_state_2_22_v2`。图形资源、字符宽度和光标必须与主机选定的 profile 一致，普通文本输出或仓库的 xterm.js 参考 Harness 只适合局部对照。独立 core 仓库应产出单独固定 revision、ABI、哈希的 WASM，再由应用引用。优先验证内存所有权、FFI 的单调时钟与历史对象寿命、64 位序号跨 JS 的无损表示，以及 Worker 至 Canvas 的帧传输成本。[AI 桥契约][bridge] · [Web Portal 边界][portal] · [终端状态协商][profile] · [xterm.js 参考环境][harness]

恢复时以主机为权威。端侧先解密并应用事件，持久化可恢复状态和游标后再累计 ACK；被冻结的历史视图不推进实时 ACK。浏览器额外处理同一身份的多个标签争抢写入、序号复用或重复审批。测试需主动冻结、关闭和重开页面，验证输入租约、回执及恢复后的画面。微信可在 Worker 使用 `WXWebAssembly`，但模块必须来自代码包；官方列出的普通主包/单分包上限为 2M，iOS 对导出 Global 另有限制。压缩后的核心、胶水和字体应实际打包测量，不能用 Android `.so` 体积推算。[Android ACK 恢复][session] · [冻结历史契约][frozen] · [浏览器生命周期][lifecycle] · [微信 WASM][wx-wasm] · [分包限制][wx-pack]

### 4. 文件「传完」与「用户已经保存」是两个状态

Android 单个远程传输的代码上限为 `5,368,709,120` 字节（5 GiB）。文件通道按 256 KiB 分块，接收端把连续字节写入私有 `.part` 并同步后才能确认偏移。最终核对长度和 SHA-256，提交用户选择的 SAF 文档，持久化完成状态后回 `COMPLETE_ACK`。电脑保留可续传源，Relay 不保存文件。Web 的站点私有文件系统（OPFS）可承担临时落盘，但受配额、存储压力与用户清理影响。浏览器只提供普通下载时，应区分「已校验、可导出」「已交给浏览器」与可验证的目标提交；刷新后无法确认最终目标时，不能报告与 Android 相同的保存保证。[Android 上限][file-model] · [文件协议][file-v2] · [Web 存储配额][storage] · [文件系统][fs]

微信文档给出的本地用户文件与缓存文件共享上限为 200 MB，临时文件另有清理规则。小程序即便能分块接收更大的任务，也不能用临时文件保证整份 5 GiB 文件跨重启可恢复。应在创建任务前核对大小与可用空间，明确超限出口，覆盖目录 ZIP 压缩后才知道大小的情况。大文件接收期间还须给实时终端保留连接、心跳和背压预算。微信公开接口列出的并发 WebSocket 上限为 5，按设备/会话复用实时连接并限制并行文件任务。[微信文件系统][wx-fs] · [微信 Socket][wx-socket]

## 微信立项前的两个外部条件

- **部署方式。** 原生小程序的服务器域名与 H5 的业务域名是两套配置。官方网络文档对公网 HTTPS/WSS 域名有备案、TLS 等要求；开发者工具跳过校验的结果不能代表正式包。固定业务域名可以服务受管实例；如果另建统一网关，要说明它可见的元数据、租户隔离和运维责任，保留端侧解密。任意自托管用户优先打开该实例自己的 Web 地址。[微信网络][wx-net] · [微信网页容器][wx-view]
- **主体与审核。** 按实际的「控制本人电脑、使用远程 Shell、显示 Agent 回答、浏览和传输文件」申报，分别核实适用服务类目、AI 展示要求、隐私说明和订阅模板资格。如果后续出售数字权益，还需单独核对虚拟支付规则。立项时应取得对应主体的类目、模板与审核反馈。远程 Shell 或 AI 问答能否过审仍待平台确认。[服务类目][wx-categories] · [运营规范][wx-policy] · [订阅消息][wx-sub]

## 建议投入顺序与通过条件

| 顺序 | 最小可验证交付 | 何时继续投入 |
| --- | --- | --- |
| 1 · Web 身份与密文链路 | 使用同一份工作台资源分别访问标准 HTTPS 端口和自定义对外端口的测试实例。直接从门户打开工作台，核对 API 和两条 WSS 的主机与端口均来自当前实例；管理入口也位于同一来源。对新浏览器设备完成签名登记，并用两个账号验证授权。 | 对齐现有加密向量；跨账号及已撤销设备被拒绝；一次性凭证重用失败；Relay 中仅有允许的元数据及密文；旧 Android 仍可连接。 |
| 2 · 前台 Web 工作台 | 设备目录、一个真实 AI 会话、一次审批、基础 CLI、一个可续传文件。 | 实际发送、收回执，刷新后不重复审批或输入；中文 IME 一次上屏，TUI 恢复后与 Android 同一向量一致；中断下载后 SHA-256 相同，终端仍可交互。 |
| 3 · 进阶对等 | 在桌面 Chromium、Firefox、Safari 和手机 Chrome/Safari 分别跑高级图形、冻结历史、键鼠、附件与大文件。 | 比对既有 golden streams 与快照；断网、抢占、标签冻结、存储不足与文件导出均得到可解释的状态。记录支持的浏览器、保存保证和性能边界后再开放对应能力。 |
| 4 · 微信轻客户端 | 先确认目标主体与域名，用体验版在 iPhone、Android 各完成「订阅提醒 → 打开待办 → 复核 → 审批 → 主机回执」；另测一次后台挂起恢复和文件超限。 | 正式域名校验开启，账号/公钥绑定正确，拒绝或过期不执行，回前台不丢待办。只有包体、内存、输入及文件边界都能接受，才追加原生 CLI 或更多 AI 界面。 |

如需求方坚持「任意自托管域名」或「与 Android 相同的大文件保存和恢复」，可直接选择独立 Web 加 Android 的组合，微信只承接已配置实例的提醒与待办。若当前目标只是先让电脑浏览器也能审批并操作 CLI，应把第一轮资源投向接入协议与核心移植，已有 AI 页面可以随后接上。[终端测试流][golden] · [微信生命周期][wx-life] · [WebKit 推送条件][push] · [剪贴板权限模型][clipboard]

[architecture]: CURRENT.md
[lock]: ../../terminal-core.lock.json
[product]: ../../android/app/src/main/kotlin/dev/termlink/product/ProductActivity.kt
[state]: ../../android/app/src/main/kotlin/dev/termlink/product/ProductState.kt
[ai]: ../../ai-web/README.md
[files]: ../REMOTE_FILE_OPERATIONS_E2E.md
[alerts]: ../AI_PUSH_INTEGRATION.md
[adaptive]: ../development/ANDROID_ADAPTIVE_SCREENS.md
[login]: ../../android/app/src/main/kotlin/dev/termlink/product/NativeOidcAuth.kt
[mobile]: ../../server/internal/store/mobile_devices.go
[fileauth]: ../../server/internal/store/file_transfer_routes.go
[ios]: ../../server/IOS_ACCESS.md
[realtime-android]: ../../android/core-network/src/main/kotlin/dev/termlink/network/production/ProductionRealtimeClient.kt
[file-android]: ../../android/app/src/main/kotlin/dev/termlink/product/ProductionFileTransferClient.kt
[relay]: ../../server/internal/realtime/relay.go
[file-relay]: ../../server/internal/filetransfer/hub.go
[vault]: ../../android/core-crypto/src/main/kotlin/dev/termlink/crypto/DeviceKeyVault.kt
[vector-doc]: ../../protocol/test-vectors/E2EE_SESSION_V1.md
[vector]: ../../protocol/test-vectors/e2ee-session-v1.json
[release]: ../RELEASE_RUNBOOK.md
[bridge]: ../../ai-web/src/bridge.ts
[portal]: ../SERVER_WEB_CURRENT_FUNCTION_AUDIT_AND_OPTIMIZATION_2026-08-27.md
[profile]: ../../android/core-network/src/main/kotlin/dev/termlink/network/production/ProductionTerminalStateContract.kt
[harness]: ../../terminal-reference/xterm-harness/README.md
[session]: ../../android/core-session/src/main/kotlin/dev/termlink/session/RemoteTerminalSession.kt
[frozen]: ../../protocol/protobuf/FROZEN_HOST_HISTORY_V1.md
[file-model]: ../../android/app/src/main/kotlin/dev/termlink/product/RemoteFileModels.kt
[file-v2]: ../REALTIME_FILE_TRANSFER_V2.md
[golden]: ../../testdata/terminal-golden-streams/README.md
[ws]: https://websockets.spec.whatwg.org/
[oauth]: https://www.rfc-editor.org/rfc/rfc9700.html
[crypto]: https://www.w3.org/TR/webcrypto-2/
[csp]: https://www.w3.org/TR/CSP3/
[lifecycle]: https://developer.chrome.com/docs/web-platform/page-lifecycle-api
[storage]: https://storage.spec.whatwg.org/
[fs]: https://fs.spec.whatwg.org/
[push]: https://webkit.org/blog/13878/web-push-for-web-apps-on-ios-and-ipados/
[clipboard]: https://www.w3.org/TR/clipboard-apis/
[wx-net]: https://developers.weixin.qq.com/miniprogram/dev/framework/ability/network.html
[wx-view]: https://developers.weixin.qq.com/miniprogram/dev/component/web-view.html
[wx-login]: https://developers.weixin.qq.com/miniprogram/dev/api/open-api/login/wx.login.html
[wx-socket]: https://developers.weixin.qq.com/miniprogram/dev/api/network/websocket/wx.connectSocket.html
[wx-random]: https://developers.weixin.qq.com/miniprogram/dev/api/device/crypto/wx.getRandomValues.html
[wx-wasm]: https://developers.weixin.qq.com/miniprogram/dev/framework/performance/wasm.html
[wx-pack]: https://developers.weixin.qq.com/miniprogram/dev/framework/subpackages.html
[wx-fs]: https://developers.weixin.qq.com/miniprogram/dev/framework/ability/file-system.html
[wx-life]: https://developers.weixin.qq.com/miniprogram/dev/framework/runtime/operating-mechanism.html
[wx-sub]: https://developers.weixin.qq.com/miniprogram/dev/framework/open-ability/subscribe-message.html
[wx-categories]: https://developers.weixin.qq.com/miniprogram/product/material/
[wx-policy]: https://developers.weixin.qq.com/miniprogram/product/
[server-mux]: ../../server/cmd/termlink-server/main.go
[portal-code]: ../../server/internal/webportal/portal.go
[server-build]: ../../server/Dockerfile
[server-context]: ../../server/Dockerfile.dockerignore
[ai-vite]: ../../ai-web/vite.config.ts
[origin-spec]: https://www.rfc-editor.org/rfc/rfc6454.html
