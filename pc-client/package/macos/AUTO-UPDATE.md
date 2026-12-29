# macOS 安装与自动更新

2026-12-29：macOS 正式客户端已接入基于 GitHub Releases（`myucxy/TermLink`）的自签名 ZIP 自动更新流程。DEV 构建不会开启正式自动更新。

## 自有签名应用

GitHub Releases 提供 Apple Silicon (`osx-arm64`) 和 Intel (`osx-x64`) 两种 `TermLink.app` ZIP。先核对发布页 `SHA256SUMS`，再解压，将应用移到 `/Applications`。覆盖安装前从托盘选择“完全退出 TermLink”。

应用使用 TermLink 自有证书签名。首次启动若 macOS 提示开发者无法验证，核对可信来源后，在“系统设置 → 隐私与安全性”里点“仍要打开”。设备策略可能禁止此操作。更新时从 GitHub 下载新版本并手动覆盖应用。

签名验证及 SHA-1 证书固定要求如下，指纹见 `release/github-macos-signing-policy.json`：

```bash
codesign --verify --deep --strict \
  -R '=identifier "dev.termlink.desktop" and certificate leaf = H"<signer_sha1>"' \
  /Applications/TermLink.app
```

## 首次安装和 DEV 包

DEV `.app` 可直接运行，也可使用 [DEV PKG 脚本](DEV-PKG.md)生成安装包，手动安装至 `/Applications/TermLink DEV.app`。沿用原始图标及独立 DEV 数据、Keychain 和 IPC。手动覆盖前，应从托盘选择“完全退出 TermLink”，确保 Agent 和受管任务结束。

DEV PKG 没有 Developer ID Installer 签名和公证，不能进入受信的自动更新流程。DEV 构建不会因环境变量或更新服务器返回的身份而开启正式更新。

## 正式客户端更新流程

正式构建默认开启基于 GitHub Releases 的自动更新并将叶证书 SHA-256 指纹与 Bundle ID (`dev.termlink.desktop`) 固定在客户端中。客户端仅在标准 `.app` 包布局（`Contents/MacOS` 或 `Contents/Resources/dotnet`）运行时接入，启动及此后每 30 分钟自动检查；设置与托盘也可手动检查。

1. 验证当前应用的 `codesign --verify --deep --strict`、叶证书 DER SHA-256 及 Bundle ID。
2. 从 GitHub Releases（`https://github.com/myucxy/TermLink/releases/latest`）查询对应 Mac 架构的发布清单与验签元数据；仅接受更高 build、匹配架构且 `verified: true` 的 ZIP 制品、官方 GitHub HTTPS 下载链接、有效大小／SHA-256 及固定叶证书 SHA-256。
3. 用户确认后下载，支持进度、下载取消及已验证缓存复用。解压后在隔离临时目录执行 `codesign --verify --deep --strict`、叶证书 DER SHA-256 校验及 `Info.plist` Bundle ID / 版本 / Build 核验。
4. 再次确认安装并提示活动任务会中断。确认后通过认证 IPC 完整停止 Agent 与会话。
5. 以原子目录交换覆盖当前 `.app`（保留备份，失败时尝试回滚）；核验安装后的签名、bundle ID、version 和 build，旧 UI 退出后重启应用。安装取消或失败则解除后台启动限制，可重试；被停止的任务不会自动恢复。

## GitHub Releases 渠道契约

- 仓库：`https://github.com/myucxy/TermLink`。
- 查询入口：`/releases/latest` -> `artifact-manifest.json`、`github-release.json`、`macos-osx-{arm64|x64}-verification.json`。
- 无更新：当前版本 build 不低于远端发布，或远端发布不含当前架构的 macOS 制品。
- 有更新：校验 `verified: true`、`rid`、`bundle_id == dev.termlink.desktop`、`size`、`sha256`、`signer_sha1`、`signer_sha256` 均与本地固定证书指纹匹配。
- 下载仅允许官方 GitHub 发布域名及固定重定向白名单，最多 3 次 HTTPS 重定向；禁止降级或跨架构更新。

元数据最大 512 KiB、查询限时 30 秒、包最大 2 GiB。禁止降级或跨架构更新。

## 正式包构建

需同一 Team 的 **Developer ID Application** 与 **Developer ID Installer** 证书，以及 Keychain 中配置好的 notarytool profile。Apple Development 证书不足以用于此分发流程。脚本只支持与构建主机一致的 arm64 或 Intel 架构，版本／build 必须按发布运行手册从已发布状态计算。

```bash
TERMLINK_PROTOC="$protoc_path" bash pc-client/package/macos/build-notarized-pkg.sh \
  "$version" "$build" "$rid" "$dotnet_path" \
  "$application_identity" "$installer_identity" "$team_id" "$notary_profile" "$new_output_pkg"
```

此脚本会上传到 Apple 公证服务，正式执行属于发布操作。它启用更新编译元数据，签署所有 Mach-O 和含 JIT entitlement 的 .NET 入口，先公证并 staple `.app`，再构建、公证并 staple PKG。固定安装到 `/Applications/TermLink.app`，不重定位。输出必须是新绝对路径，不覆盖旧包。没有安装前后脚本，不自动安装、启动或上传。

发布前仍须按 [发布运行手册](../../../docs/RELEASE_RUNBOOK.md)提供匹配源码，完成真实两版本升级、管理员授权取消、安装失败、活动任务停止、重启与登录保留验收；分别记录 arm64 和 Intel 的证据。离线 HTTP／命令夹具通过不能替代 Apple 签名、公证和真实系统安装验收。
