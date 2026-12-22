# 给 Windows Codex 的执行指令

将下面内容连同交接 ZIP 一起交给 Windows 上的 Codex。先做准备和本地回归，
等 Mac 侧 READY 后再执行跨系统交互；本文件不是要求现在发布或部署。

---

你在 Windows 侧与 Mac 侧 Codex 协同验证 TermLink。请读取交接包中的
`docs/testing/cross-platform-20261114/PLAN.md`（解压顶层也有一份便于阅读），按编号执行并留下证据。
当前只验收 Relay Only，服务地址为 `https://termlink3.kget.cc:8910`。
Mac 侧负责 Mac 主机、iPhone/Android 专用模拟器、测试服务观察；你负责 Windows 主机与原生运行。
两个桌面都是主机，不假设 Mac 桌面有控制 Windows 桌面的功能。

### 先同步同一份候选

1. 读取本机工作区的 AGENTS.md，以及存在时的 `D:\Dev\DEV_ENV_MANIFEST.json`、
   `D:\Dev\DEV_ENV_POLICY.md`；按 `Ensure-DevEnv.ps1` 的真实参数/工具 ID 检查环境。
2. 校验用户转来的 ZIP SHA-256 和包内 `SHA256SUMS`。本轮改动尚未提交，**不能只 git pull main**。
   不清空、不 reset 用户现有工作区。创建两个新的短路径检出，在 manifest 指定的 base commit 上导入
   `application.patch` / `core.patch` 及各自 `*-new/`；checkout 前设仓库级 core.autocrlf=false；先 git apply --check，复制前检查目标冲突。
3. 核验 `snapshot-manifest.json` 中每个变更文件的最终 SHA。应用为工作区候选，保留 dirty 身份。
   `scripts/Verify-NativeArtifacts.ps1 -Platform All` 必须通过。源代码不够/基线不可得先 BLOCKED，不能重标旧库。
4. 复制 run/results 模板到本轮 artifacts，填写候选 ID、两个 base commit、snapshot manifest SHA、
   三个 lock SHA、实际运行 DLL SHA、工具和设备信息。所有测试结果初始 NOT_RUN，不能复制旧 PASS。

### 先独立完成 W00–W06

- 优先测试包内当前 `ef177a8` Windows DLL：在实际 Windows 执行 NativeTerminalCoreValidation、
  graphics、snapshot/delta、输入/协议诊断；确认程序输出目录和实际运行加载的 DLL SHA 等于候选锁。
- 再在另一份 **clean core ef177a8** 检出，使用 Rust 1.97.1 + 原生 MSVC/Windows SDK 对照重建，
  验证静态 CRT/PE x64/103 导出，执行 core 的 `cursor_blink_smoke.c`。
  候选 DLL 与本次重建 DLL 分别运行；不预设二进制哈希相同，不覆盖候选五库或正在运行的客户端。
  微软 catalog 的历史差异保留，原生重建成功不自动证明依赖完整性问题关闭。
- 应用先正常构建 network-core，再以已核验 Windows DEV 版本构建 Release Agent/SessionHost 和桌面。
  项目路径、测试参数和 `global.json` 目录要求以 PLAN 表为准；不要用组件旧默认版本。
- 运行 SessionHost、LocalProtocol、WindowsAdapter、ConnectionLiveness、HistoryRetry/Ordering、
  SessionFaultIsolation、AiAgent、FileOperations、AgentUpdate 和 Desktop.HeadlessTests 等受影响回归。
  WindowsAdapter 必传真实 Agent.exe 路径；loopback/AI夹具成功单独标记，不冒充线上或真实模型通过。
- CMD、Windows PowerShell 必测；PS7、WSL、Codex及其他Agent按实际安装/授权状态列能力，
  缺失明确 BLOCKED/差异，不临时伪造能力、不复制用户凭据。
- Setup 先用 Build-Release.ps1 的 Development + Plan；该计划不是构建/安装通过。
  实际构建仍要求既有签名来源；缺签名则 BLOCKED 安装项，继续独立测试。
  先核对安装、数据、管道隔离，不能认为 Development 就会自动隔离正式安装。

### READY 时回报，等待对端 ACK

请输出以下信息（无密码/Token/私钥），用户会转给 Mac Codex：

```text
SOURCE_READY / WINDOWS_READY
run_id:
candidate_id:
application_base_revision:
application_dirty: true
core_compiled_revision:
snapshot_manifest_sha256:
terminal_core_lock_sha256:
macos_lock_sha256:
ios_lock_sha256:
windows_loaded_dll_path / sha256:
Windows / .NET / Rust / MSVC / SDK versions:
Windows DEV version / build / package hash:
server_origin: https://termlink3.kget.cc:8910
pc_id / device_id / test_name:
capabilities / shell command IDs / installed and authenticated Agents:
fixture_root:
W00-W07 PASS / FAIL / BLOCKED:
next_case: WIN-IOS X01
```

登录使用协调者提供的专用账号，通过本机安全输入/既有安全渠道取得；不要把密码写进上述信息、
日志或源码。若还没有测试账号，先完成不依赖账号的检查，再报告缺少的前提。

### 联测步骤

收到 Mac READY 后按 PLAN 执行 WIN-IOS、WIN-ANDROID；每个步骤用
`run_id + candidate_id + case_id + pair + step + pc_id/session_id + marker` 对齐。
你负责主机输出/文件/进程观察，Mac 侧执行手机打开会话、输入、恢复和文件操作。
每步 READY→ACK→DONE，再进下一步；等待时可做不冲突的本地回归，不自动当对方已完成。

至少覆盖：首页/目录创建CLI、目录和命令信息、自动控制、标签切换、Unicode/粘贴/Ctrl+C、
`?12l/h` 与快照、一次性未知模式失败、历史和断线恢复、双设备控制/撤销、文件双向哈希与续传、
Codex CLI和原生Agent两种入口、AI审批/工具/文件/历史、清理回执、跨主机切换、完全退出与重开。
遇到“未确认请求”先查原 request/operation ID，不能重建请求造成重复 CLI 或重复写入。
共享服务重启、电脑睡眠、升级回滚必须先与 Mac 侧约定检查点，不能打断另一边测试或用户工作。

不要执行 Direct/LAN/NAT 验收，不全局关网络/防火墙，不覆盖用户生产安装；只处置本轮自有进程。
不上传/发布、不推 tag、不部署。普通本地测试和明确隔离范围内的必要修复可继续推进；
修复写独立分支/检出，交回 patch/commit、SHA 和复现测试，由协调者合并后更新候选再测。

### 结束交付

返回 results.json、逐项命令/退出码/耗时、对应主机/手机证据、日志和包的 SHA256SUMS、
失败的首个错误和最小复现、尚未实现/未授权/未覆盖的能力差异，以及停止测试资源后的状态。
保留每次尝试，不能把重跑成功覆盖首次失败。20轮退出恢复是回归预算，不等于首因已关闭。
不要只说“能运行”或“全部通过”；明确区分编译、夹具、真实Windows运行、真实Relay/手机交互和正式安装。
