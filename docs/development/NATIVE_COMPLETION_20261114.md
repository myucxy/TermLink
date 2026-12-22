# 2026-11-14 Rust 环境与原生依赖补齐

本轮为本地 DEV 构建和验证，未执行上传、正式签名、发布或服务端部署。
应用基线为 `2447aad0cdb977854de76d236aab8466b3cb52fd` 加本轮工作区修改；
不能将它描述为已冻结的正式版本。所有新终端库编译自干净 core
`ef177a8d38ee3fe0b6747e75636a169de061038a`，包含 DEC 私有模式 12
光标闪烁兼容修复。C ABI、JNI 签名与公开头文件未改变。

## 构建环境

Rust/Cargo 固定为 1.97.1。已有 Mac arm64 和 iOS 三目标保留，补齐
Android 四目标、Windows MSVC x64、Mac x64，共十个标准库目标；下载使用官方
固定版本清单并校验 SHA-256。安装 Android NDK 27.0.12077973，沿用 API 26，
使用本机 CMake/Ninja/Xcode。环境清单记录在
`/Users/myucxy/Library/Developer/TermLink/DEV_ENV_MANIFEST.json`，未修改系统 PATH。

Core 的 Android CMake 工具后缀改为按宿主平台选择；独立 Python 驱动保留
源码指纹、宿主适配材料、ELF 导出和 16 KiB LOAD 对齐验证。
Mac x64 产物元数据修正为消费者所需的 `x64`，Mach-O 仍校验 `x86_64`；
未实际运行的架构保持 `smoke_executed=false`，消费者门禁继续拒绝它。

## 依赖导入与已完成验证

Windows DLL 和 Android 四 ABI 同批更新五库锁；Mac 与 iOS 使用独立锁。
未把旧 DLL 重标为新 core，也未用 iOS 锁覆盖五库锁。导入前备份保存在本机缓存，
导入后逐个复核长度和 SHA-256。

| 检查 | 结果与边界 |
| --- | --- |
| Rust workspace / all-targets / all-features | 843 项通过；fmt、Clippy `-D warnings` 通过 |
| Android arm64-v8a / armeabi-v7a / x86 / x86_64 | 四库编译，JNI 导出及全部 LOAD 的 16 KiB 对齐通过 |
| Android 实际 JNI | 专用 API 36 arm64 模拟器 48/48 通过；新增两项在旧库失败、新库通过 |
| Android 重复构建 | 最终驱动生成四库与已执行 JNI 测试的四库逐字节相同 |
| Mac arm64 | 原生 C legacy/graphics smoke 和 mode12、快照恢复、继续输出通过 |
| Mac x64 | 编译、导出、C 消费者链接通过；未执行，不能当 Intel 验收通过 |
| iOS device arm64 / sim arm64、x86_64 | XCFramework 三目标构建、6 个 C 链接、ObjC/Swift 模块检查通过 |
| iOS arm64 模拟器 | 原生 smoke 与应用定向 44 项通过；设备 unsigned Release 消费构建成功 |
| Windows x64 | PE32+ DLL、103 项 C ABI 导出、静态 CRT 检查通过；未在 Windows 执行 |

Android 新测试覆盖全部六种光标样式、开关闪烁、快照、分段输入和后续输出；
未知 `?9999h` 仍保留 fail-closed 诊断。iOS 新测试通过原有 Objective-C 桥接验证
同一行为，不增加客户端过滤、不丢弃不支持的协议字节来伪装兼容。

## 后台退出与异常终端

`disposed` 只用于禁止新工作，清理完成另行记录。失败的 AI/CLI/文件 owner
只在实际释放成功后移除；一次失败不会跳过其他资源，重试不会假报成功。
终端会等待读取任务和时钟结束、确认 PTY 停止后才释放 core 与密钥。
界面的 `PC_AGENT_CLEANUP_INCOMPLETE` 提示清理未完成，避免误报账号连接失败。

已 failed-closed 的 core 不再接受时间、恢复、输入回执或快照推进。
最后已提交的快照保留；仅此前从未向任何 reader 暴露的未提交尾部中性化，
已提交事件和序号不被改写。原始受限诊断仅随接收者加密 `SessionEnded` 发送，
生命周期为 `INTERRUPTED`，不合成 Shell 退出码；历史对象不携带该诊断字段。
这条故障路径不代表支持未知协议模式，未知参数仍 failed-closed。

新清理回归覆盖实际 native core、签名 IPC、多 owner 失败/取消、并发重试、
存储/非存储会话、已 faulted Reader 和超过 350ms 的慢 PTY 停止。
Mac PTY 原生适配器同时明确最低 macOS 13.0，避免在新 SDK 上意外只支持新系统。

## Windows 构建依赖的已知限制

使用 cargo-xwin 0.23.1、Rust 自带 LLD 22.1.6 和微软官方 SDK/CRT 包完成本地
交叉构建。40 个实际使用的原始包逐个 SHA-256 匹配 catalog，独立解包后全部
484 个本地库与包成员匹配。微软 channel 所声明的外层 vsman 大小/哈希与其官方
URL 实际返回内容仍不一致，另有三个 CRT VSIX 的声明大小不准确（其 SHA 匹配）。
直连与代理复核结果一致；未改写声明值或把差异判为通过。

因此该 DLL 可用于本地 DEV 消费验证，**不能宣称完整正式发布依赖链校验通过**。
原始包、声明、原始响应、库匹配证据保留在
`/Users/myucxy/Library/Caches/termlink-windows-core-ef177a8/`。

## 本机证据与未完成的发布门禁

主构建缓存：
`/Users/myucxy/Library/Caches/termlink-native-completion-20261114-60u4umml`。
iOS 与 Android 独立验收记录分别位于 `termlink-ios-core-ef177a8-20261114-jfbgvio0`
和 `termlink-android-jni-mode12-20261114-n2ieyujm` 缓存。

本轮未验证 Windows 实机、Intel Mac、物理 iPhone、旧版 macOS 或跨设备全功能 Relay；
未推进客户端/服务器正式版本号，未改变线上服务。正式发布仍需冻结并提交应用源码、
按发布手册完成平台运行与签名、公证/分发、对应源码交付及本页记录的依赖完整性复核。
客户端 native 构建通过不代表所有 Android/Windows 功能均已对齐。

## 最终开发包与回归记录

本地开发包（未安装/发布）保存在 `artifacts/native-completion-20261114/`：
Mac arm64 PKG 为 `0.3.16 / 146`，保留原图标和已修改源码指纹，ad-hoc 签名通过；
Android DEV APK 为 `0.3.17 / 147`，连接 termlink3，Direct shadow/data plane 均关闭。
均沿用各自核验的 DEV 基线，未自增正式版本。

- Android 完整 `:app:assembleDebug --offline` 通过，无任务排除，四 ABI 终端库入包哈希一致；
  network-core 宿主工具适配的 3 个测试通过（仅构建/导出验收，不开启 Direct 网络）。
- Android 无退出码中断诊断兼容及保留/解码回归共 159 项通过；旧 Windows 125 逻辑保留。
  只有明确 `INTERRUPTED` 且退出码缺失时允许读取有效诊断。文案的两个相关键改为电脑主机，
  不再把 Mac 错标 Windows。未伪造 Shell 退出码。
- 最终 Mac 组合的 CleanupRetryValidation 11 组、RelayConnectionValidation 17 场景、
  FileRelayValidation 10 组、PortableAgentValidation 5 组及 Desktop.HeadlessTests 通过。
- TerminalRelayValidation 曾失败：第一轮缺 PTY 测试动态库已补齐；后续暴露的 failed-core
  清理卡死已修复并新增专门回归。最终组合仍出现过一次 `state restore` 断言失败；
  三次单项和一次带自有观测的完整套件均通过（完整 5 组、15.71s），但未复现其首因。
  **该间歇性终态恢复风险仍未关闭，不能用后续绿灯抹去失败或宣称发布就绪。**
- 未将 iOS 独立终端协议诊断展示或其他未实现的功能宣称为本轮完成。

本机签名身份复核：Developer ID Application 0、Apple Distribution 0、Apple Development 1。
Mac PKG 是本地 unsigned/ad-hoc DEV 包，iOS 设备消费构建未签名；正式分发与可信自动更新
仍须按发布手册完成正式签名和公证等门禁。当前客户端、服务端均未正式发布。
