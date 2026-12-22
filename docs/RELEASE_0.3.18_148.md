# TermLink 0.3.18 / 148

本批准备 Windows x64 Setup、Android APK 和完整对应源码。macOS 桌面客户端后续沿用 `0.3.18 / 148` 和本批应用提交，从各自架构的预编译核心依赖构建。

## Windows 与 Android

- 终端核心支持光标闪烁模式，切换时保留光标形状。识别固定 UTF-8 Meta 模式，未知模式仍以受限诊断安全中止。
- Android 在会话链路保留终端协议诊断，补齐相关在机回归。打包保留四种 Android ABI。
- 便携电脑端收紧 Relay 请求超时、AI 操作回执和 CLI 清理重试，补充传输与控制回归用例。
- Windows x64 采用 MSVC 原生编译的 terminal-core DLL。Windows 与 Android 核心源码均固定到 `0d5b8d9fbdfc9c6cbb21588b729eefa916d9d221`。

## macOS 同版交接

- 从本说明所在的发布提交构建，使用 `0.3.18`、build `148` 以及 `terminal-core.macos.lock.json` 中固定的 arm64 与 x64 库。
- 分架构完成 Developer ID 签名、公证与 stapler 校验。按正式轨道要求确认新装、覆盖升级、回滚和 Relay 验收后，发布到对应的 macOS 渠道。
- 若修改发布提交中的产品源文件或依赖，先与发布协调者安排新的候选。Mac 侧以签名包和线上核验结果确认补发完成。

## NAS Server 部署（2026-12-01）

- 11:18（北京时间），NAS `192.168.9.11:8914` 的 Server 从 `0.3.12 / 142` 升至 `0.3.18 / 148`（`linux/amd64`）。Server 源码 revision 为 `724c222ad5ab1a3edc91bf09be134d6333579e81`。
- Docker Hub 的 `0.3.18`、`0.3.18-build.148` 和 `latest` 共同指向 OCI index `sha256:039cce36d971b87605d20346f4d6176fd8f69b2cc7042eb76de0c49ff00fe530`，并通过原发布公钥的 Cosign 验签。NAS 直连仓库超时后，通过 SSH 导入与该 index 匹配的 amd64 镜像。Compose 固定使用校验后的本地镜像 ID `sha256:5b702fa5d2362cf36858f687e7f78b2bf844bd0a8d84c1200d310513c0bf6ae4`，同一行记录完整的仓库镜像引用。
- PostgreSQL 容器和数据卷原地保留。数据库 schema 从 50 升到 55。升级前后均有 2 个用户、17 个设备、5 台电脑和 2 个身份账号。Server 与 PostgreSQL 的健康状态均为 `healthy`，Server 重启计数为 0。
- 局域网和公网的 `/healthz`、`/readyz`、OIDC discovery 与 JWKS 均通过，两个入口的 JWKS 一致。公网登录表单正常打开，未登录访问 `/account` 和 `/admin` 跳转登录，公开页面和静态资源加载成功。`/app/` 在本版返回 404。验收覆盖了 HTTP 入口和登录页面，Android 与 Windows 真机登录、会话和 Relay 操作待实机验证。
- 升级前的数据库和配置备份使用 age 加密保存在维护 Mac 的 `~/Library/Application Support/TermLink/NAS Recovery/`，数据库解密后 SHA-256 为 `11252f95b5025cdd04fc538b02a3f81c2a5da13b28631fe88134dfe61af5d285`。已在隔离容器完整恢复备份，并验证 schema 50→55 和 55→50 两次迁移及对应 Server 的就绪状态。NAS 上已清理演练容器和临时数据库明文归档。
- 回滚资料在 NAS 的 `/volume1/docker/termlink/.upgrade-0.3.18-148-20261201T030254Z/`。旧版 Server 需要 schema 50，回滚前先核对 schema 和新增功能产生的数据。事务化回滚脚本会在检测到不兼容数据时终止，避免删除这些数据。
