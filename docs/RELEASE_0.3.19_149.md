# TermLink 0.3.19 / 149

## macOS

- macOS 登录后自动连接 Relay。用户可以暂停远程访问，系统会保留暂停状态。
- 调整会话列表的对齐、窄窗口布局和长文本显示。
- 结束终端会话后刷新会话列表。主机不可用、结束失败和结束后刷新失败有各自的提示。
- 改善终端粘贴及重连后的输入连续性。
- 提供 Apple Silicon 和 Intel 版本。GitHub ZIP 采用项目证书签名，需要手动安装。操作见 [macOS 安装说明](../pc-client/package/macos/AUTO-UPDATE.md)。

## Server

- 新增只读工作台 `/app/`，与 `/admin` 管理后台和 `/account` 个人中心共用 Server 地址。登录后可查看当前账号的电脑和会话状态。
- 修复窄窗口的页面溢出、浏览器确认弹窗及同时提交多个敏感操作的问题。
- 浏览器交互式终端、AI 对话与审批、文件传输仍由原生客户端提供。
- 发布 `linux/amd64` 和 `linux/arm64`。GitHub Server Release 附带对应源码、OCI 归档和校验清单。
