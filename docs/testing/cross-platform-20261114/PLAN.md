# Windows / Mac / iOS / Android 双机联测方案

日期：2026-11-14。状态：**待执行方案，不代表跨系统测试已通过**。
当前已知结果和阻塞见 [原生依赖补齐记录](../../development/NATIVE_COMPLETION_20261114.md)。

## 1. 目标、分工与边界

先验证当前候选，再验证修复；每项保留第一次失败，不能重复运行到绿灯后丢弃失败。
只使用 `https://termlink3.kget.cc:8910` 的 **Relay Only** 链路。

| 角色 | 负责内容 | 可独立进行 | 等待对端的工作 |
| --- | --- | --- | --- |
| Windows Codex | Windows 工具、候选 DLL 真实运行、原生 MSVC 对照构建、ConPTY/SessionHost、Windows Agent/桌面、Windows 主机日志 | W00–W07、受控夹具与本机构建 | X01–X20 的手机动作；共享服务重启 |
| Mac Codex | Mac Agent、iPhone 模拟器、Android 模拟器、测试服务观察、汇总证据 | M00–M04、准备测试身份与目录 | Windows 主机上报 READY、输出与进程操作 |
| 用户 / 双方交接 | 把 READY / STEP / RESULT 消息或脱敏文件转给另一侧 | 共享目录可用时用文件交接 | 不假设两个 Codex 会自动共享会话或远程控制对方 |

四条链路分别记录：`WIN-IOS`、`WIN-ANDROID`、`MAC-IOS`、`MAC-ANDROID`。
桌面端在本方案中作为电脑主机；**不把 Mac 桌面直接控制 Windows 桌面当成已存在的功能**。
Android 主要由 Mac 侧专用模拟器执行；Windows 若有专用 Android AVD 可承担本地补充验收，
但不能把它替代 `WIN-IOS`。iOS 先用模拟器；APNs、系统后台唤醒、物理键盘/真机性能不因此通过。

本轮不发布、不上传、不开 Direct、不做 LAN/NAT、不改 TLS 校验、不关闭防火墙/杀毒，
不打印密码、Token、私钥或授权回调 URL。仅删除本次 fixture 数据；故障注入只作用于
由本轮启动并核验路径/启动时间的进程和专用模拟器。共享服务的重启由 Mac 协调，双方停在检查点后执行。

## 2. 先冻结同一份候选：不能只 git pull

当前应用 Git 基线为 `2447aad0cdb977854de76d236aab8466b3cb52fd`，
core 为 `ef177a8d38ee3fe0b6747e75636a169de061038a`。
**2026-11-14 的修复仍在工作区，尚未提交；只拉主分支会漏掉代码、测试和原生库。**
以上只是制作本交接时的基线，后续变化必须新建候选 ID，不沿用旧结果。

交接包中提供：

- `application.patch` / `core.patch`：相对于上述两个基线的完整 tracked 差异，包含实际二进制差异。
- `application-new/` / `core-new/`：显式纳入本轮交接的新源码、测试和文档。
- `snapshot-manifest.json`：两个基线、所有变更文件的最终 SHA-256、删除项及 core 三份消费者锁哈希。
- `SHA256SUMS`：包内传输文件哈希；ZIP 自身哈希另附在同目录。该哈希用于传输核对，不代替签名认证。
- 本目录的方案、Windows 指令和两个记录模板。包不含账号材料、Local.xcconfig、环境凭据或构建缓存。

Windows 导入步骤：

1. 对照 Mac 发来的 ZIP SHA-256，使用 `Get-FileHash -Algorithm SHA256` 校验后解压。
2. 检查 Windows 自己的 `AGENTS.md` 和本机 `D:\Dev` 环境约束；记录现有工作区状态，**不 reset/clean/覆盖旧修改**。
3. 用本机已有仓库作源创建两个新的短路径检出；无本地仓库时从既有 remote 克隆。
   分别 detached checkout 到 manifest 的应用/core 基线；包不提供完整 Git 历史，两个基线对象必须能取得。
   新检出在 checkout 前设置仓库级 `core.autocrlf=false`（不改全局配置），避免 Windows 换行转换破坏逐字节哈希。
4. 先核对包内传输文件哈希；两个仓库分别 `git apply --check <对应 patch>`，成功后才 apply。
   将对应 `*-new/` 按相对路径复制到新检出；目标冲突先停，不在用户工作区强制覆盖。
5. 对照 `snapshot-manifest.json` 的每个最终文件重新计算 SHA-256，删除项必须不存在。
   同时核验三份 native lock 的来源、大小/哈希；`scripts/Verify-NativeArtifacts.ps1 -Platform All` 必须通过。
6. 回报 `SOURCE_READY`，包含候选 ID、两个 base revision、snapshot manifest SHA、三份 lock SHA。
   这是工作区候选，不能谎报为一个已提交的 clean app revision。

接下来两个角色均不写同一候选。修复使用各自独立分支/检出，提交或补丁交由协调者 review；
更新候选 manifest 和受影响包后，重跑受影响项及四链路 smoke，不悄悄修改对端依赖。
不能将旧 Windows DLL 重标为新 core；不能只覆盖共享五库锁中的某个库而不更新对应记录和来源证据。

## 3. 共享运行资料与交接协议

复制 [run.template.json](run.template.json) 为本次 `run.json`，填写唯一 `run_id`。
建议使用 `cross-20261114-01`，新的候选/修复批次使用新的 ID。
账号由 Mac 侧协调一个专用测试账号；同一账号下分别注册 Win、Mac、iOS、Android，
另用隔离测试身份做越权检查。凭据用双方已有的受保护渠道/本机安全输入取得，**不写入模板、Git 或返回报告**。

电脑名称示例 `TL-XTEST-<run>-WIN` / `TL-XTEST-<run>-MAC`。必须交换实际 `pc_id`、
移动设备 ID、fixture 根目录、capabilities、命令 ID 和包哈希；名称相同不能代替身份核验。
Win 目录为新建的短路径，例如 `<临时根>\TL-XTEST-<run>\`；Mac 为新的本机临时目录。
仅使用里面的文本/二进制 fixture；目录中建立 `中文 空格` 子目录用于路径验收。

步骤握手格式（可粘贴到另一侧 Codex，或放入用户已指定的共享目录）：

```json
{"run_id":"cross-20261114-01","candidate_id":"<双方一致>","sender":"WIN","case_id":"X03","pair":"WIN-IOS","step":1,"state":"READY","pc_id":"<actual UUID>","session_id":null,"fixture_root":"<test root>","expected_action":"从该目录新建CLI并发送本次marker","marker":"TL-XTEST-cross-20261114-01-X03-01","evidence":[]}
```

`state` 为 `READY`、`ACK`、`DONE`、`FAILED` 或 `BLOCKED`。对端先核对 run/candidate/pair/pc_id，
ACK 后才执行；完成后回传实际 session_id、UTC 起止时间、状态/错误码、marker、证据相对路径。
不同时对同一会话发送命令、申请控制或切换账号。每个有副作用步骤必须确认上一步 DONE；
超时先查原 request/operation ID 的回执，不能重建请求造成第二个 CLI 或重复文件写入。

等待对端时可继续不冲突的本地测试；不要擅自认为等待超时就是通过。
本地自动化不能看到对端 UI 时，记录 BLOCKED，而非靠 HTTP 200 或 ACK 推断用户界面正确。

## 4. Windows 必做操作

| ID | 操作 | 通过标准 / 需要交回的证据 |
| --- | --- | --- |
| W00 | 导入并核对候选快照 | 所有变更 SHA 与 manifest 一致；新五库/Apple lock 各自来源正确；无旧工作区覆盖 |
| W01 | 环境与现有进程盘点 | OS build/架构、PowerShell、.NET 8.0.303、Rust 1.97.1、MSVC/SDK、工具路径；已安装 TermLink 与测试进程分开 |
| W02 | **先运行当前候选 DLL** | 实际 Windows 加载、C ABI/PInvoke、native/graphics/snapshot/input/未知参数诊断回归；运行时 DLL SHA 等于候选锁 |
| W03 | 干净 core 的原生 Windows 对照构建 | clean ef177a8、MSVC 静态 CRT、103 项导出与完整依赖记录；用 `cursor_blink_smoke.c` 分别运行候选 DLL 和新 Win DLL，不能只 build |
| W04 | Agent / SessionHost / 桌面构建与 IPC | Release Agent/SessionHost 依赖备齐；命名管道、请求认证、错误/取消、进程身份检查不退化 |
| W05 | ConPTY 与 Shell | CMD、Windows PowerShell 必测；PS7/WSL 仅已安装时测，缺失明确不可用；输入、resize、Unicode、Ctrl+C、进程树与文件句柄释放正确 |
| W06 | 历史、连接与 AI/文件夹具 | 历史重试/排序/隔离、心跳与恢复、AI/文件/更新校验回归通过；fixture 与真实模型请求分开报告 |
| W07 | UI 与完整安装载荷 | 能力检测与实际安装对应；图标/托盘、命令设置、退出行为正确；完整目录内 DLL/ConPTY 载荷校验。无签名材料时 Setup 为 BLOCKED，继续已有本地程序测试 |

**候选 DLL 测试必须先于对照 DLL 替换**：否则只能证明新构建能用，不能证明 Mac 交来的 DLL 可用。
原生重建字节不必与 Mac 交叉构建字节相同，必须来源一致并各自保留哈希、构建资料和实测结果。
对照 DLL 只放到新的 test output/运行目录；不要替换当前候选 lock 或正在运行的安装。
微软外层 catalog 差异不能因原生编译成功自动消失；记录原生 MSVC/SDK 的安装与验证证据，另行审核是否满足发布要求。

### Windows 命令入口（先按现场清单解析路径，不照搬 Mac 路径）

在 PowerShell 7 中，先阅读 `D:\Dev\DEV_ENV_MANIFEST.json`、`D:\Dev\DEV_ENV_POLICY.md`，
查看 `D:\Dev\Scripts\Ensure-DevEnv.ps1` 支持的工具 ID，再按需执行检查。
没有该布局的机器使用自己的已安装工具，保持项目固定版本；不自动全局升级或改 PATH。

以下 `$app` / `$core` 为两个隔离检出，`$dotnet`、`$cargo`、`$protoc` 为已核验的 Windows 绝对路径。
`$cargo` 必须是支持 `+1.97.1` 的 rustup 入口；直接工具链 cargo 则使用 `cargo --version` 核验后去掉 `+`，不能忽略失败。
`$winDevVersion` / `$winDevBuild` 从 **Windows 自己**最后成功发布记录核验，不能借用 Mac/Android 的数字。

```powershell
Set-Location $app
& .\scripts\Verify-NativeArtifacts.ps1 -ApplicationRoot $app -Platform All
if (-not $?) { throw 'candidate native verification failed' }

$buildArgs = @(
  "-p:Version=$winDevVersion", "-p:AssemblyVersion=$winDevVersion.$winDevBuild",
  "-p:FileVersion=$winDevVersion.$winDevBuild", '-p:RestoreLockedMode=true',
  "-p:Protobuf_ProtocFullPath=$protoc"
)
# 应用内 network-core 仍需正常构建；编译它不等于启用 Direct。
& .\win-agent\scripts\Build-DirectCoreNative.ps1 -CargoPath $cargo
if (-not $?) { throw 'network native build failed' }
foreach ($project in @(
  'win-agent/src/Agent/TermLink.Agent.csproj',
  'win-agent/src/SessionHost/TermLink.SessionHost.csproj'
)) {
  Push-Location (Join-Path $app 'win-agent')
  try {
    & $dotnet build (Join-Path $app $project) -c Release @buildArgs
    if ($LASTEXITCODE -ne 0) { throw "build failed: $project" }
  } finally { Pop-Location }
}
Push-Location (Join-Path $app 'pc-client')
try {
  & $dotnet build src/Desktop/TermLink.Desktop.csproj -f net8.0-windows -c Release @buildArgs
  if ($LASTEXITCODE -ne 0) { throw 'desktop build failed' }
} finally { Pop-Location }
```

一些生产连接回归在程序内读取 `win-agent/src/{Agent,SessionHost}/bin/Release/net8.0-windows`，
所以先准备 Release 两目录；不是把当前仓库默认版本产物拿来充数。
按下面顺序运行现有项目：每项单独 log、exit code、耗时；失败先记录，后续独立项仍可继续。
在组件目录下 `dotnet run --project <绝对csproj> -c Release @buildArgs`，应用参数放在 `--` 后。

| 项目（路径相对 app） | 参数 / 作用 |
| --- | --- |
| `win-agent/tests/NativeTerminalCoreValidation/TermLink.NativeTerminalCore.Validation.csproj` | 无参数；当前候选 DLL 的 PInvoke/原生协议、snapshot/input/diagnostic |
| 同一项目 | `-- --delta`，独立记录 delta 结果 |
| `win-agent/tests/NativeGraphicsBindingValidation/TermLink.NativeGraphicsBinding.Validation.csproj` | 无参数；graphics 的构建/原生绑定，不等于所有移动 UI 支持 |
| `win-agent/tests/ProtocolValidation/TermLink.Protocol.Validation.csproj` | 无参数；协议与加密 |
| `win-agent/tests/LocalProtocolValidation/TermLink.LocalProtocol.Validation.csproj` | `-- <绝对路径TermLink.Agent.exe> <绝对路径TermLink.SessionHost.exe> <本轮隔离buffer-root>`；另以 `-- --profile-only <独立fixture-root>` 运行持久化专项 |
| `win-agent/tests/SessionHostValidation/TermLink.SessionHost.Validation.csproj` | 无参数；ConPTY/进程/输入/渲染；会创建自有窗口，隔离桌面执行 |
| `pc-client/tests/WindowsAdapterValidation/TermLink.Platform.Windows.Validation.csproj` | `-- <绝对路径TermLink.Agent.exe>`；必传 Release Agent，测试使用自己的数据根和管道 |
| `win-agent/tests/ProductionConnectionLivenessValidation/TermLink.ProductionConnectionLiveness.Validation.csproj` | 无参数；自有 loopback fixture，不等于 termlink3 实测 |
| `win-agent/tests/ProductionHistoryRetryValidation/TermLink.ProductionHistoryRetry.Validation.csproj` | 无参数 |
| `win-agent/tests/ProductionHistoryOrderingValidation/TermLink.ProductionHistoryOrdering.Validation.csproj` | 无参数 |
| `win-agent/tests/ProductionSessionFaultIsolationValidation/TermLink.ProductionSessionFaultIsolation.Validation.csproj` | 无参数 |
| `win-agent/tests/AiAgentValidation/TermLink.AiAgent.Validation.csproj` | 默认受控夹具；不加 `--real-*` 或已安装账号探针 |
| `win-agent/tests/FileOperationsValidation/TermLink.FileOperations.Validation.csproj` | 无参数；自有临时目录 |
| `win-agent/tests/AgentUpdateValidation/TermLink.AgentUpdate.Validation.csproj` | 无参数；更新验证/拒绝路径，不等于真正安装升级 |
| `pc-client/tests/Desktop.HeadlessTests/TermLink.Desktop.HeadlessTests.csproj` | 无参数；UI 模型与退出顺序 |

W03 在 **另一份 clean core ef177a8 检出**运行（交接 core 工具补丁不能冒充 clean ef177a8）：

```powershell
Push-Location $cleanCore
try {
  if ((& git rev-parse HEAD).Trim() -cne 'ef177a8d38ee3fe0b6747e75636a169de061038a') { throw 'wrong core revision' }
  if (@(& git status --porcelain --untracked-files=normal).Count -ne 0) { throw 'core is dirty' }
  & $cargo +1.97.1 test --workspace --all-targets --all-features --locked --offline
  if ($LASTEXITCODE -ne 0) { throw 'core tests failed' }
  & $cargo +1.97.1 build -p termlink-terminal-ffi --target x86_64-pc-windows-msvc --release --locked --offline
  if ($LASTEXITCODE -ne 0) { throw 'Windows core build failed' }
} finally { Pop-Location }
```

选用已安装 MSVC/Windows SDK（通过其 Developer Shell 的进程环境），记录 `cl /Bv`、
`dumpbin /headers /exports /dependents`。`scripts/cursor_blink_smoke.c` 从 core 仓库编译，
链接本次生成的 import lib；分别将候选 DLL 和新 DLL 放在两个新 smoke 可执行目录旁运行，
核对实际加载路径与 SHA。断言必须开启，不能定义 `NDEBUG`；无工具时记 BLOCKED，不换 GNU ABI 代替 MSVC 验收。

Setup 先看计划；`-Plan` 不生成包，也不算安装/升级通过：

```powershell
Set-Location $app
& .\scripts\Build-Release.ps1 -WindowsSetup -ReleaseMode Development `
  -Version $winDevVersion -BuildNumber $winDevBuild `
  -DotNetPath $dotnet -CargoPath $cargo `
  -OutputDirectory "artifacts/release/dev/$runId-win" -Plan
```

实际 Setup 构建仍要求现有可用签名来源；使用既有证书，不新建/导入系统信任来绕过。
先确认 DEV 标识、安装/数据目录、管道和正式版是否隔离；**Development 参数不自动证明隔离**。
安装/更新只在专用 Windows 用户/VM/测试安装中做，不覆盖用户日常客户端；无隔离环境则该项 BLOCKED。

## 5. Mac 侧预备与配合

| ID | 操作 | 交接/验收 |
| --- | --- | --- |
| M00 | 核对同候选，确认本地 Docker 8080 和公网 termlink3 | 保存 UTC、镜像 ID/revision、healthz/readyz/client-config 的安全字段；不能只凭源码认定在线版本 |
| M01 | 准备独立测试身份、四端设备与数据目录 | pc_id、device_id、权限、实际 capabilities；凭据不交到报告 |
| M02 | 在专用 iPhone/Android 模拟器安装候选 | 版本、包名、包 SHA 与 native lock；保留现有用户模拟器/账户 |
| M03 | Mac 本地回归和恢复故障调查 | 首次失败日志、reader 原因、序号/checkpoint/lifecycle；偶发 state restore 未定位前不能写已关闭 |
| M04 | Mac 授权与退出 | Keychain 首次授权/取消/恢复，CLI/AI/文件权限状态，完整退出确认真实进程结束、不重复启动 ZCode/Terminal |

iOS 当前有独立终端协议诊断展示缺口；X07 若只有终态没有用户可见的原始受限错误说明，
记 feature gap / FAIL 或 BLOCKED，不能以 framework 单测通过代替 UI。
AI archive/独立 SessionHost、远程 Agent 更新、APNs、平台高级渲染等按实际声明单列，
不要因为 Windows 有而自动让 Mac 上报；功能不存在应列差异而非伪造成功。

## 6. 四链路交互用例

以下每项在四条链路各自记录。Win 侧负责 Win 主机步骤，Mac 侧负责手机和 Mac 主机步骤。
`X12` 需要两个手机观察者，`X19` 需要两台主机同时在线；其余同一时间只操作一个 pair。
P0 是基础可用与数据/权限正确性；P1 是相关增强体验。明确发布范围后决定 P1 是否可延期。

| ID / 优先级 | 主机侧操作 | 手机侧操作 | 通过标准与关键证据 |
| --- | --- | --- | --- |
| X01 / P0 | Win/Mac 登录测试账号并启用远程访问 | iOS/Android 登录同账号，刷新电脑列表 | 正确 pc_id 在线；签名注册/握手成功，稳定在线至少 2 分钟；错误码不被 UI 隐藏 |
| X02 / P0 | 运行能力检测，记录平台/架构/CLI/AI/文件可用与授权原因 | 看同一电脑能力、可创建 Shell/Agent 入口 | capabilities 与真实主机相符；Mac 无无效 Win 设置；未安装/未授权必须明确，刷新不启动应用/弹 Terminal |
| X03 / P0 | 新建 `中文 空格`，设定一个明确命令 ID | 首页卡片新建 CLI、目录页新建 CLI | 目录/命令信息一致；不默认跳另一主机；超时查询原回执不重复创建；不存在目录明确失败 |
| X04 / P0 | 观察对应 PTY/SessionHost 创建 | 新 CLI 立即输入、切换多标签与关闭标签 | 与 Android 基线相同的控制获取流程；可用即有反馈，租约不足有提示；关标签不误杀会话/清历史 |
| X05 / P0 | 执行本轮 marker、中文、emoji、空格路径和固定彩色文本 | 键入、粘贴多行、退格、Enter、Ctrl+C，调整窗口 | 不空白、不重输、不丢序；Ctrl+C 中止测试长任务后 Shell 仍可输入；不出现 tr-h116 等未处理错误 |
| X06 / P0 | 运行受控 mode12 fixture，关闭/开启闪烁、分段输出，再输出 marker | 观察文本继续显示，重开会话触发快照恢复 | `?12l/h` 不再不支持；形状不变，blink 状态正确；重开后的状态/marker 一致；无法观察动画时只记录核心状态证据 |
| X07 / P0 | 只在一次性会话发送 `?9999h` | 查看失败信息/会话终态，然后新建正常会话 | 原未知模式仍 fail-closed；原始 TL-DIAG 受限且可见；不把故障套用到其他会话，不伪造 exitCode；主机能停止故障进程并完全退出 |
| X08 / P0 | 连续输出 5,200 行带编号 marker；保留主机权威序号/快照摘要 | 关闭/重开、拉历史、回到尾部 | 最后 marker 与编号正确；不重复/缺段，ACK 不回退；历史浏览禁止输入，回实时后复核控制权；部分平台未实现的深度历史单列差异 |
| X09 / P0 | 保持会话和长任务存活；记录进程身份 | 只断开该专用手机 Relay 约 10 秒，再恢复 | 原 session 恢复、输出/序号继续；不重建 PTY；未知输入写入结果不自动重发；失败状态可重试 |
| X10 / P0 | 记录会话 ID、进程路径/启动时间、last committed checkpoint | 在协调点关闭手机 UI，等待主机 UI-only 退出/重开与 Agent 重启 | UI-only/断网不杀 Shell；完整退出应真正停止主机自有后台；重启后历史恢复正确、旧活进程不被猜测接管，退出/中断原因准确 |
| X11 / P0 | 在专用测试根准备 UTF-8 文本与 1 MiB 二进制，计算 SHA-256 | 浏览/下载；上传新 fixture；取消及恢复传输 | 双向哈希一致；原 PC/session/文件版本绑定，恢复不换主机，不产生无回执的重复写入；不可读目录返回明确错误 |
| X12 / P0 | 两手机同账号，按实际 VIEW/CONTROL/MANAGE 能力授予并撤销 | 两观察者同步看；轮流申请/释放控制，旧控制者再输入 | 单一权威租约；旧版本/撤销后无输入/文件/审批权限；VIEW 不写；MANAGE 操作不向 CONTROL 越权 |
| X13 / P0 | 运行能力检测确认 Codex CLI 已装且本机已授权 | 从目录新建 CLI 输入 `codex`；另走原生 Codex Agent 入口 | 两条入口分别验收；不是仅发现二进制；最小真实请求有输出/可取消，工作目录正确，Tool/审批状态不假完成 |
| X14 / P1 | 在一次性 AI workspace 提供可用 Agent、最小任务及审批请求 | 流式输出、拒绝/允许审批、断线后读取历史，上传/引用/下载成果 | 只用已授权模型；有权才审批；迟到事件不复活终态；文件不跨会话/主机；无 Agent/账号为 BLOCKED，不以夹具当实测 |
| X15 / P1 | 逐个检查已安装 Claude/ZCode/OpenCode/Grok（如存在） | 检查品牌入口、能力说明并执行最小请求 | 探测不拉起终端窗口；ZCode 原生授权链路不填网页 URL、不复制凭据；每种 Agent 分行记录，缺失不记通过 |
| X16 / P0 | 保留运行中的测试会话和一个已结束会话 | 执行清理历史/终止请求（按实际能力） | 活跃会话保护、MANAGE 校验；仅权威回执后移除；离线/未知结果保持待确认，重试同操作 ID，不复活被删历史 |
| X17 / P0 | 保持 Win/Mac 两主机上不同 marker 和相同相对文件名 | 在两电脑间切换、恢复下载/待确认CLI/AI引用 | Win 路径/盘符与 Mac POSIX 不混淆；不回退到另一在线电脑，不将旧文件/输入发到新电脑 |
| X18 / P1 | 电脑睡眠/唤醒；手机专用模拟器前后台切换 | 回前台重连、查看当前任务和历史 | Relay 恢复且状态准确；不假称 iOS 后台常连/APNs 可用；只影响测试主机时协调执行 |
| X19 / P0 | 双方到检查点后由 Mac 重启专用测试服务/容器一次 | 保留两主机列表和选中会话，观察恢复 | 无账号/设备重复注册；服务就绪、两主机恢复、旧租约不误复用；未获协调窗口则 BLOCKED |
| X20 / P0 | 正常退出一次、重复退出、故障会话后退出；查看自有进程树 | 验证断开/离线提示，然后重启主机再连接 | 首次成功应实际完成清理；失败保持真实可重试状态；不清登录、不返回假成功、不杀其他用户进程 |

X06 / X07 的受控输出示例（仅自己创建的一次性 CLI，不发给用户工作会话）：

```powershell
# Windows PowerShell / PowerShell 7，避免 Write-Host 自身格式掩盖字节。
$esc = [char]27
[Console]::Write("${esc}[3 q${esc}[?12lTL-BLINK-OFF`r`n")
[Console]::Write("${esc}[?12hTL-BLINK-ON`r`n")
# 未知模式单独新建会话：预期失败，不能接着用这个 core。
# [Console]::Write("${esc}[?9999h")
```

```sh
# macOS 一次性 CLI
printf '\033[3 q\033[?12lTL-BLINK-OFF\r\n\033[?12hTL-BLINK-ON\r\n'
# 未知模式另建会话，预期失败：printf '\033[?9999h'
```

长输出/大小文件使用本轮 run_id 的 marker；不要执行破坏工程、修改系统配置或读取用户凭据的命令。
Win native mode12 C smoke 以及移动 JNI/framework 的自动化测试仍需保留，肉眼看到了文字不能代替 blink/快照状态断言。

## 7. 分批调度与通过规则

1. **准备批**：两边核对候选 → W00/W01 与 M00–M02 → 交换 `SOURCE_READY`。
2. **独立批**：Windows 跑 W02–W06；Mac 跑 M03/M04、手机本地回归。失败修复分开，READY 前不联测。
3. **Windows 主机批**：先 `WIN-IOS` X01–X11，再 `WIN-ANDROID` 同用例；X12/X17 双手机/双主机协同。
4. **Mac 对照批**：`MAC-IOS` / `MAC-ANDROID` 同用例；每项对照 Android+Win 已有体验，差异明确记账。
5. **AI 与故障批**：X13–X20；共享服务重启最后做，不打断另一边采集。完全退出后重启再次 smoke。
6. **安装与更新批**：W07、Mac PKG安装及回滚仅专用安装；无正式签名时只做 DEV 验证，实际可信升级标 BLOCKED。
7. **交付批**：两侧结果/日志 SHA 汇总，列 P0 未过、P1 差异、需要修复的文件；提交、发布、部署另行执行。

使用 [results.template.json](results.template.json)。状态：`NOT_RUN` / `RUNNING` / `PASS` / `FAIL` /
`BLOCKED` / `NOT_APPLICABLE`。缺模型账号、Windows环境、系统授权、对端证据、未实现功能均不能记 PASS。
`NOT_APPLICABLE` 需要已确认的范围理由；必需能力缺失仍是功能差距，不因为 UI 隐藏就免责。
每条 PASS 必须有两侧同一 pc/session/marker 的证据，或明确该项是单机自动化；fixture/静态检查/编译/真实产品分层。

对正常退出/重启恢复做 **20 轮**有编号的定向循环，输出/恢复/进程结束逐轮断言，任何一次失败保留并停止该故障组排查。
这是复现与回归预算，**20 轮全绿也不能自动关闭已知首因不明的 state restore 问题**；须解释根因并有定向回归。
初步终端输出保活观察至少 10 分钟；不要将这段测试称为长时间稳定性验收。
已知风险必须显式保留：Mac 偶发终态恢复、微软 catalog 外层完整性、iOS 诊断 UI、正式签名、Windows/Intel/真机范围。

每个失败条目最少记录：`case_id/pair/step`、时间、候选哈希、主机/手机/会话 ID、前置权限、命令/目录（测试数据）、
预期/实际、脱敏错误码、原 request_id、最后提交序号/恢复序号、是否停止进程、最小复现及日志/截图 SHA。
日志不上传用户会话内容；TL-DIAG 仅本轮 fixture 输出的受限证据，不能把含其正文的错误送入服务器通用遥测。

## 8. 现有 E2E 脚本如何复用

- [Tail-first](../../../scripts/Invoke-TailFirstProductE2E.ps1)：有 `-TargetMode ExternalHttps`、`-AcceptanceOrigin`、
  `-PreflightOnly`；但仍有专用 Android AVD、Debug hook、Windows SessionHost 和各阶段副作用。
  先阅读其参数/自检，填写实际 package/pipe/session；不能直接用默认 `ManagedAcceptanceCompose` 改写另一侧服务。
- [恢复验收](../../../scripts/Invoke-RestoreProductE2E.ps1)：只附着已 armed 的 Android Debug hook/Windows 会话，
  base/target hash 必须来自独立 Windows 权威证据；iOS 不支持这个 hook，不能换个设备名冒用。
- [文件操作](../../../scripts/Invoke-FileOperationsE2E.ps1)：可显式 HTTPS origin/pc_id；默认路径面向受控 acceptance 账号/CA。
  用真实测试配置前核对前提；不复制生产密码、不跳 TLS 检查。`-FixtureOnly` 不是线上功能通过。
- `scripts/Invoke-SameAccountE2EGate.ps1` 实际运行的是 `TestSameAccountDirectUseE2EGate`，**当前 Relay Only 不执行该 Direct 门禁**。
- `scripts/Test-*` 多为 runner 的受控自检；命令成功不自动代表四条真实链路通过。

方案交接包和生成时校验放在应用 `artifacts/cross-platform-test-handoff-20261114/`（本机忽略目录）。
传输由用户选用已有共享目录/安全文件渠道，不自动开放远程端口或发送给外部联系人。
