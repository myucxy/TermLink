# 发版前修复与验收 — 2026-11-14

本轮完成本机可执行的修复、构建与真实 Android→Mac Relay 复验，没有提交/推送、替换用户安装、
升级服务器、上传制品或分配正式版本。最终构建候选与证据见
`artifacts/release-readiness-20261114/candidate-manifest.json`、`REPORT.md`；该目录不提交 Git。
应用基线 `2447aad0cdb977854de76d236aab8466b3cb52fd` 加明确工作区输入，core 固定
clean `0d5b8d9fbdfc9c6cbb21588b729eefa916d9d221`。不能把 dirty 应用描述为正式提交产物。

## 本轮改动

- 审查并合入 Windows 回传四补丁：WindowsAdapter 的 ProtectedData 中央锁分类、ACP 夹具、
  Mac 模拟界面测试的平台条件和隔离目录、LocalProtocol 计划所需参数。
  未修改 Windows 产品权限策略。ACP 精确补丁与 Windows 报告 after 哈希不一致，已记录，
  最终 Windows ACP 运行不能借用旧报告；Mac 上两个 Windows-target 项目只验证了锁定恢复和构建。
- `RelayHttp.ReadJsonAsync` 对正文读取增加固定 20 秒总期限，覆盖停滞和持续滴流；
  内部超时为 `RELAY_TIMEOUT`，调用方取消仍为取消，保留 64KiB、MaxDepth24 和流释放。
  不把这个独立缺陷认作所有 AI 超时的首因。
- AI 连接允许严格增加接收人：所有已知设备的权限、epoch、交换密钥均不变时才接受新条目。
  移除、降权、换钥、换 epoch 或删除已接纳设备的并发旧快照，仍永久停止当前连接的旧授权工作。
  心跳、执行前/后检查统一使用最新集合，排队发送也受失效标志约束。
  MANAGE、AEAD、路由、request ID 和二次授权检查全部保留。
- Mac DEV 打包可按 SHA-1 精确选择已有开发证书，Agent 固定代码标识。
  已复现旧 ZIP 删除扩展属性导致 generic 签名丢失；修复嵌套文件签名和归档参数，
  ZIP 解压、bundle 复制和 PKG 展开均重新深度验签。正式 PKG 脚本同步修正了通用文件签名、
  复制和最终载荷校验，尚未执行真实 Developer ID 公证。

## 验证与边界

- 完整 Desktop.HeadlessTests 通过；WindowsAdapter、AiAgentValidation 的锁定恢复和 Release 构建通过。
  ARM64 Mac 无法运行固定 x64 的 Windows ACP 程序，首错保留，不能算 Windows 执行通过。
- 最终 RelayConnectionValidation 19/19 通过，包括 8 个授权集合场景、真实约 20 秒的正文期限、
  取消、大小/深度边界和真实自有 PTY 完整退出。新增设备用例先在旧代码失败再在修复后通过。
- 最终 FileRelayValidation 完整通过，包括加密文件/ZIP、续传、主连接重连、Token 刷新、撤权、
  禁用/登出/换账号及清理。首次隔离目录缺少本机辅助库的错误另存，没有改断言换取通过。
- Mac 签名测试 5/5 通过：同证书不同载荷的 UI/Agent 指定要求一致，ZIP 往返后仍能读取
  第一份代码创建的 UUID 私有测试钥匙串条目，随后删除。未读取已有用户登录项目。
  最终 app、ZIP 解压件、PKG 展开件的 UI/Agent 六处 deep/strict 校验通过，
  三处 Agent 入口实际启动通过，重签后的核心 C 行为检查通过。
- Android 使用既有 DEV APK，通过实际 Activity/repository、termlink3 和 Mac 生产组件完成
  首次 AI 元数据、文件列表/下载 SHA、指定目录创建 CLI、控权、输入、96×27 resize、
  手机断网后 Relay 恢复、关闭重开和限定会话清理。
  结构探针确认仅新增当前手机、原有映射零变化后首次目录约 1 秒返回；
  最终去掉探针的精确生产源码也以新设备完成首次目录查询。
  这是产品 API 链路，未自动点击完整 UI，未执行模型推理。
- iOS 模拟器使用最终 Mac 两处生产修改完成原有真实账号、Relay、CLI、文件和 AI 线程/附件/成果回归，
  XCTest 成功且自有 host 正常登出。应用侧和原生框架未改，模型请求仍为0。
- 服务端保持现有本机 Docker 镜像，8080 映射及 termlink3 health/ready 均正常；本轮不需要新协议或部署。

## 正式发布仍需完成

1. Windows 实际加载新 DLL 并对最终源码重跑受影响验证、真实手机交互与安装升级。
   最小操作提示在 `artifacts/release-readiness-20261114/WINDOWS_RETEST.md`。
2. 当前 Mac 包是 0.3.16/146 DEV，使用固定 Apple Development 代码签名，PKG 仍未签名/未公证，
   不能进入可信自动更新。现场缺 Developer ID Application / Installer；已有 Apple Development 不替代它们。
   本机也没有 Apple Distribution 身份，iOS 正式分发签名不由本轮模拟器构建代替。
3. 旧 ad-hoc 安装转证书身份、原登录 Keychain ACL、实际覆盖升级和可信安装/回滚尚未验收。
   本轮没有删除用户钥匙串条目、改 ACL 或覆盖 `/Applications`。
4. 正式发版需固定最终已提交源码，落实签名连续性、完整对应源码、版本/build、更新和回滚证据。
   物理 iPhone、Intel Mac、双手机同时操作以及真实模型推理按实际发布范围单列，不能由本次绿灯代替。
5. 早期未关联 sender/request 的 AI 超时及历史 Mac restore 偶发不全部追认同根。
   本轮已证明并修复的是新增接收人触发旧集合变化分支的具体路径。

所有测试仅 Relay；未恢复 Direct/LAN/NAT。测试账户副本、授权 URL 和临时测试设备进程均清理，
原 Mac 客户端和用户 iPhone 模拟器未变动。严格的撤权和未知诊断边界继续保留。
