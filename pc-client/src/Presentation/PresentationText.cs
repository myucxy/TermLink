using System.Globalization;
using TermLink.Pc.Contracts;
using TermLink.Platform;

namespace TermLink.Presentation;

/// <summary>
/// Startup-culture strings shared by the portable view model and Avalonia XAML.
/// Chinese and English are deliberately complete for the P4 Windows Preview;
/// additional cultures can replace this class with generated resources later.
/// </summary>
public static class PresentationText
{
    public static string PcDevice => Pick("电脑", "Computer");
    public static string ServerConnection => Pick("服务器连接", "Server connection");
    public static string RelayEnabled => Pick("Relay 已启用", "Relay enabled");
    public static string RelayDisabled => Pick("Relay 已关闭", "Relay disabled");
    public static string PauseAutoConnect => Pick("暂停自动连接", "Pause auto-connect");
    public static string ResumeAutoConnect => Pick("恢复自动连接", "Resume auto-connect");
    public static string PortableConnectionDetail => Pick("登录后可启用 Relay 在线连接。此版本尚未开放手机远程终端、文件和 AI 会话。", "Sign in to enable the Relay connection. Remote terminal, files and AI sessions are not available in this build.");
    public static string PortableSessionsDetail => Pick("此版本尚未开放远程终端和 AI 会话。", "Remote terminal and AI sessions are not available in this build.");
    public static string PortableCommandsDetail => Pick("检测本机已安装的 Shell，刷新可重新检测。远程终端尚未接通，暂不提供命令编辑。", "Shows installed local shells. Refresh to detect changes. Command editing requires the remote terminal integration.");
    public static string PortableDetectionDetail => Pick("检测本机 CLI 的安装和启动状态。模型授权需独立验证，其他 Agent 的检测结果不代表远程可用。", "Checks local CLI installation and startup. Model authorization requires separate validation; detection alone does not enable remote access.");
    public static string AgentDetectionDetail => Pick("自动识别本机安装与协议。认证由 Agent 本身处理，首次对话后确认。", "Detects local installations and protocols. Authentication is handled by each Agent.");
    public static string PortableCapabilitiesDetail => Pick("账号登录、设备注册与 Relay 在线连接；终端、文件及 AI 远程功能待接入。", "Account sign-in, device registration and Relay presence; remote terminal, files and AI are pending.");
    public static string AgentDetectionNotRun => Pick("尚未检测", "Not checked yet");
    public static string CapabilityDetection => Pick("能力与授权", "Capabilities and permissions");
    public static string CapabilityDetecting => Pick("正在检查本机能力、协议和授权状态…", "Checking local capabilities, protocols and permissions…");
    public static string CapabilityDetectionDetail => Pick("按当前安装检查可用范围。检测不会登录第三方账号、调用模型或申请系统权限；未知授权会保留为待确认。", "Checks this installation. Detection does not sign in, call models or request permissions; unverified authorization stays unknown.");
    public static string DetectingAgents => Pick("正在检测本机 CLI…", "Checking local CLIs…");
    public static string AgentDetectionFailed => Pick("检测未完成，请重试。", "Detection failed. Try again.");
    public static string AgentDetectionResult(int count, int available) => Pick($"已检查 {count} 项 · {available} 项可在本机启动", $"Checked {count} tools · {available} can start locally");
    public static string MacManualUpdateDetail => Pick("当前 macOS 开发版通过下载新应用包手动更新。", "Update this macOS development build by downloading a new application package.");
    public static string MacAutomaticUpdateDetail => Pick("自动检查 Mac 更新。下载后校验发布者签名与公证，确认安装后会停止任务，由 macOS 请求授权并在完成后重启。", "Checks for Mac updates automatically. Downloads are verified against the publisher and notarization; installation stops tasks, requests macOS authorization, then restarts the application.");
    public static string MacInstallerAuthorizationDetail => Pick("macOS 将请求安装授权。取消授权后后台可以重新启动；已结束的任务不会恢复。", "macOS will request installation authorization. Cancelling allows the Agent to start again; stopped tasks are not resumed.");
    public static string MacInstallerCancelled => Pick("已取消系统安装授权。当前客户端可继续运行，已结束的任务需要重新创建。", "System installation authorization was cancelled. The current client can keep running; stopped tasks must be recreated.");
    public static string MacInstallerFailed => Pick("Mac 更新安装或重启未完成，请查看本机诊断后重试。", "Mac update installation or restart did not complete. Check local diagnostics and retry.");
    public static string MacTerminal => Pick("macOS 终端", "macOS Terminal");
    public static string MacTerminalDetail => Pick("打开系统终端使用本机 Shell。", "Open Terminal to use a local shell.");
    public static string OpenTerminal => Pick("打开终端", "Open Terminal");
    public static string MacLoginItems => Pick("登录项与后台权限", "Login items and background permissions");
    public static string MacLoginItemsDetail => Pick("在 macOS 系统设置中管理。当前开发包需手动启动；关闭控制界面后 Agent 可继续运行。", "Manage permissions in System Settings. Start this development build manually; the Agent can keep running after the control UI closes.");
    public static string OpenSystemSettings => Pick("打开系统设置", "Open System Settings");
    public static string ApplicationLocation => Pick("应用位置", "Application location");
    public static string ApplicationLocationDetail => Pick("在 Finder 中定位当前运行的应用包。", "Locate the running application bundle in Finder.");
    public static string OpenFinder => Pick("在 Finder 中显示", "Show in Finder");
    public static string SignOutBeforeServerChange => Pick("请先退出当前账号，再更改服务器地址。", "Sign out before changing the server address.");
    public static string TerminalProtocolDiagnostic => Pick("协议错误详情", "Protocol error details");
    public static string CopyTerminalDiagnostic => Pick("复制诊断", "Copy diagnostic");
    public static string CloseTerminalDiagnostic => Pick("关闭", "Close");
    public static string DismissNotice => Pick("关闭通知", "Dismiss notification");
    public static string TerminalProtocolDiagnosticContext => Pick(
        "终端权威核心拒绝了输出，已请求停止该会话桥接。下方为首次错误；检测位置不一定是首个无效参数的位置。",
        "The terminal authority rejected output and requested this session bridge to stop. The first error is shown below; the detection position may differ from the first invalid parameter.");
    public static string AgentStateUnknown => Pick("暂时无法读取本机 Agent，账户与会话状态待确认。", "Local Agent unavailable. Account and session status are unconfirmed.");
    private static bool IsChinese =>
        CultureInfo.CurrentUICulture.TwoLetterISOLanguageName.Equals("zh", StringComparison.OrdinalIgnoreCase);

    public static string Pick(string chinese, string english) => IsChinese ? chinese : english;

    public static string ControlCenter => Pick("你的终端", "Your terminal");
    public static string Console => Pick("TermLink 桌面端", "TermLink Desktop");
    public static string DeviceOverview => Pick("设备", "Device");
    public static string ThisDevice => Pick("这台终端", "This terminal");
    public static string ThisDeviceDetail => Pick("管理本机 Agent、远程访问和活动会话。", "Manage this Agent, remote access, and active sessions.");
    public static string Connection => Pick("连接服务器", "Connection");
    public static string Sessions => Pick("会话", "Sessions");
    public static string Devices => Pick("设备", "Devices");
    public static string Account => Pick("账户", "Account");
    public static string Settings => Pick("设置", "Settings");
    public static string Diagnostics => Pick("诊断", "Diagnostics");
    public static string Refresh => Pick("刷新", "Refresh");
    public static string Refreshing => Pick("正在刷新状态…", "Refreshing status…");
    public static string ReopenBrowser => Pick("重新打开浏览器", "Reopen browser");
    public static string SessionSearch => Pick("搜索标题、Agent、工作目录", "Search titles, Agents and directories");
    public static string RemoteCliTitle => Pick("创建远程 CLI", "Create remote CLI");
    public static string RemoteCliDetail => Pick("选择本机 Shell 和工作目录，创建后从手机 CLI 页面连接。", "Choose a shell and directory, then connect from the phone CLI page.");
    public static string TerminalWorkingDirectory => Pick("工作目录的绝对路径", "Absolute working directory");
    public static string NewTerminal => Pick("新建终端", "New terminal");
    public static string DetectAgain => Pick("重新检测", "Rescan");
    public static string OpenRelatedSettings => Pick("打开相关设置", "Open settings");
    public static string OpenDirectory => Pick("目录", "Folder");
    public static string ViewSessions => Pick("查看会话", "View sessions");
    public static string ManageAgents => Pick("管理 AI Agent", "Manage AI Agents");
    public static string ProtocolStatus => Pick("协议状态", "Protocol");
    public static string ModelAuthentication => Pick("模型认证", "Authentication");
    public static string RemoteExecution => Pick("远程执行", "Remote execution");
    public static string OfficialGuide => Pick("官方说明", "Official guide");
    public static string AiSessions => Pick("AI 会话", "AI sessions");
    public static string TerminalSessions => Pick("终端会话", "Terminal sessions");
    public static string Browse => Pick("浏览…", "Browse…");
    public static string AgentDetails => Pick("详情", "Details");
    public static string AgentInstall => Pick("安装说明", "Setup");
    public static string AgentPath => Pick("可执行路径", "Executable path");
    public static string CopyPath => Pick("复制路径", "Copy path");
    public static string ShowFolder => Pick("定位目录", "Show folder");
    public static string AgentNoPath => Pick("未检测到可执行文件", "No executable found");
    public static string AgentSearch => Pick("搜索名称、协议或状态", "Name, protocol or status");
    public static string RemoteAvailable => Pick("远程已接入", "Remote available");
    public static string RemoteUnavailable => Pick("远程未接入", "No remote access");
    public static string CopyDiagnostics => Pick("复制诊断摘要", "Copy summary");
    public static string Copied => Pick("已复制", "Copied");
    public static string CopyFailed => Pick("复制失败，请手动选择文本", "Copy failed. Select the text manually.");
    public static string AgentSetupHelp => Pick("安装 / 登录说明", "Install / sign in");
    public static string CancelAuthorization => Pick("取消授权", "Cancel sign-in");
    public static string AuthorizationCancelled => Pick("已取消网页授权", "Browser sign-in cancelled");
    public static string AuthorizationNotWaiting => Pick("授权页面尚未就绪或等待已结束，请查看登录状态后重试。", "The page is not ready or sign-in has finished. Check the account status and retry.");
    public static string AuthorizationCommitting => Pick("授权已返回，正在保存账户，请稍候。", "Authorization received. Saving the account; please wait.");
    public static string RemoteAccess => Pick("允许远程访问", "Allow remote access");
    public static string RemoteAccessDetail => Pick("停止远程访问不会关闭本地终端。", "Stopping remote access does not close local terminals.");
    public static string Enable => Pick("启用", "Enable");
    public static string Stop => Pick("停止", "Stop");
    public static string RetryNow => Pick("立即重连", "Retry now");
    public static string RemoteAccessOn => Pick("远程访问已开启", "Remote access on");
    public static string RemoteAccessOff => Pick("远程访问已关闭", "Remote access off");
    public static string ActiveSessions => Pick("活动会话", "Active sessions");
    public static string OnlineDevices => Pick("在线设备", "Online devices");
    public static string SignedInDevices => Pick("已登录设备", "Signed-in devices");
    public static string AgentVersion => Pick("Agent 版本", "Agent version");
    public static string NoMatchingSessions => Pick("没有匹配的会话", "No matching sessions");
    public static string NoMatchingSessionsDetail => Pick("试试其他关键词，或清空搜索。", "Try a different search or clear the field.");
    public static string NoSessions => Pick("还没有终端会话", "No terminal sessions yet");
    public static string NoSessionsDetail => Pick("从 Android 端打开本机终端后，会话会安全地显示在这里。", "Sessions appear here after a terminal is opened from Android.");
    public static string NoDevices => Pick("没有其他已登录设备", "No other signed-in devices");
    public static string NoDevicesDetail => Pick("使用同一账户登录 Android 后，设备会显示在这里。", "Devices appear here after Android signs in with the same account.");
    public static string StopSession => Pick("停止远程访问", "Stop remote access");
    public static string EndSession => Pick("结束会话", "End session");
    public static string GrantControl => Pick("授予控制", "Grant control");
    public static string Revoke => Pick("撤销", "Revoke");
    public static string DeviceOnline => Pick("在线", "Online");
    public static string DeviceOffline => Pick("离线", "Offline");
    public static string TrustedDevice => Pick("可信设备", "Trusted device");
    public static string AndroidDevice => Pick("Android 设备", "Android device");
    public static string WindowsDevice => Pick("Windows PC", "Windows PC");
    public static string LinuxDevice => Pick("Linux PC", "Linux PC");
    public static string MacDevice => Pick("Mac", "Mac");
    public static string UnknownDevice => Pick("设备", "Device");
    public static string AccountPrivacy => Pick(
        "登录和注册在服务端托管网页中完成；客户端不接收密码、邀请码或验证码。",
        "Sign-in and registration use a server-hosted page; the client never receives passwords, invitation codes, or verification codes.");
    public static string PcName => Pick("PC 名称", "PC name");
    public static string Username => Pick("用户名", "Username");
    public static string Nickname => Pick("昵称", "Nickname");
    public static string RegistrationEmail => Pick("邮箱（注册）", "Email (registration)");
    public static string Password => Pick("密码", "Password");
    public static string ConfirmPassword => Pick("确认密码（注册）", "Confirm password (registration)");
    public static string Login => Pick("登录", "Sign in");
    public static string Register => Pick("注册", "Register");
    public static string SignOut => Pick("退出登录", "Sign out");
    public static string SignedIn => Pick("已登录", "Signed in");
    public static string AccountSignedOut => Pick("未登录", "Signed out");
    public static string AuthenticationExpired => Pick("登录已失效", "Sign-in expired");
    public static string AuthenticationExpiredDetail => Pick(
        "账号凭据已过期或被撤销，请重新登录。重新登录后 Agent 会自动恢复连接。",
        "The account credential expired or was revoked. Sign in again and the Agent will reconnect automatically.");
    public static string SignInAgain => Pick("立即重新登录", "Sign in again now");
    public static string SignInDetail => Pick("登录同一账户后，Android 可以发现并访问这台终端。", "Sign in with the same account so Android can discover this terminal.");
    public static string ServerUrl => Pick("服务端地址", "Server URL");
    public static string ServerUrlDetail => Pick(
        "所有账户、会话和文件请求都会使用此 HTTPS 地址。",
        "All account, session, and file requests use this HTTPS address.");
    public static string ServerUrlHint => Pick("https://example.com:8910", "https://example.com:8910");
    public static string ServerUrlRequired => Pick("请输入服务端地址。", "Enter a server URL.");
    public static string ServerUrlUnchanged => Pick("服务端地址未更改。", "The server URL is unchanged.");
    public static string ServerUrlUpdated => Pick("服务端地址已更新，请重新登录账户。", "The server URL was updated. Sign in to the account again.");
    public static string ConfirmServerChangeTitle => Pick("切换服务端地址？", "Change server URL?");
    public static string ConfirmServerChangeDetail => Pick(
        "当前账户凭据和远程同步会被清除，本地会话保持运行；切换后需要重新登录。",
        "Current account credentials and remote synchronization will be cleared. Local sessions stay open; sign in again after switching.");
    public static string BrowserAccountAuthorization => Pick("使用网页登录或注册", "Sign in or register on the web");
    public static string BrowserAccountAuthorizationDetail => Pick(
        "TermLink 将打开系统浏览器并通过安全回调完成授权。注册策略、邀请码和邮箱验证码均由服务端页面处理。",
        "TermLink opens your system browser and completes authorization through a secure callback. Registration policy, invitation codes, and email verification stay on the server-hosted page.");
    public static string BrowserAuthorizationStarted => Pick("正在等待网页授权", "Waiting for web authorization");
    public static string BrowserAuthorizationStartedDetail => Pick(
        "正在连接身份服务；连接成功后浏览器将自动打开，请在 5 分钟内完成登录或注册。",
        "Connecting to the identity service. Your browser will open automatically; complete sign-in or registration within 5 minutes.");
    public static string BrowserAuthorizationSucceeded => Pick(
        "网页授权成功，Agent 正在重新建立连接。",
        "Web authorization succeeded; the Agent is reconnecting.");
    public static string BrowserAuthorizationInProgressDetail => Pick(
        "已有网页授权正在进行，TermLink 已重新打开授权页面，请在页面中继续。",
        "A web authorization is already in progress. TermLink reopened the authorization page so you can continue.");
    public static string BrowserCallbackListenerFailedDetail => Pick(
        "无法启动本机授权回调监听。请检查 系统网络权限后重试；本地会话不会受到影响。",
        "The local authorization callback listener could not be started. Check system network permissions and try again; local sessions are unaffected.");
    public static string BrowserOpenFailedDetail => Pick(
        "系统无法打开默认浏览器。请在系统设置中为 HTTP 和 HTTPS 选择默认浏览器后重试。",
        "The system could not open the default browser. Choose a default browser for HTTP and HTTPS in system settings, then try again.");
    public static string BrowserAuthorizationTimeoutDetail => Pick(
        "网页授权已超时。请重新点击登录，并在 5 分钟内完成登录或注册。",
        "Web authorization timed out. Start sign-in again and complete it within 5 minutes.");
    public static string BrowserAuthorizationRejectedDetail => Pick(
        "网页授权被取消或返回内容无效，请重新发起登录。",
        "Web authorization was cancelled or returned an invalid response. Start sign-in again.");
    public static string BrowserAuthorizationFailedDetail => Pick(
        "Agent 未能启动网页授权。请检查默认浏览器和 系统网络权限后重试；本地会话不会受到影响。",
        "The Agent could not start web authorization. Check the default browser and system network permissions, then try again; local sessions are unaffected.");
    public static string IdentityServiceTimeoutDetail => Pick(
        "身份服务响应超时。请检查服务器连接后重试。",
        "The identity service timed out. Check the server connection and try again.");
    public static string TokenExchangeFailedDetail => Pick(
        "网页已返回，但登录凭据交换没有完成。请重新登录；若问题持续，请检查身份服务配置。",
        "The browser returned, but the credential exchange did not complete. Sign in again; if it persists, check the identity service configuration.");
    public static string SignInInputRequired => Pick("请输入登录信息", "Enter sign-in details");
    public static string LoginMode => Pick("登录", "Sign in");
    public static string RegisterMode => Pick("创建账户", "Create account");
    public static string Platform => Pick("平台", "Platform");
    public static string AvailableCommands => Pick("可用命令", "Available commands");
    public static string PosixCommandsDetail => Pick("名称会显示在手机的打开终端菜单中。使用绝对可执行路径；工作目录在每次创建时选择，命令以当前用户运行。", "Names appear in the phone's Open terminal menu. Use an absolute executable path; choose the working directory when creating a session. Commands run as the current user.");
    public static string PosixCommandArgumentsHelp => Pick("参数填写 JSON 字符串数组，例如 [\"--flag\", \"value with spaces\"]；每项按原值传递，不执行 Shell 字符串。", "Enter a JSON string array, for example [\"--flag\", \"value with spaces\"]. Each argument is passed literally, without evaluating a shell command.");
    public static string CommandArgumentsInvalid => Pick("参数必须是有效的 JSON 字符串数组。", "Arguments must be a valid JSON string array.");
    public static string CommandInvalid => Pick("启动项无效，请检查名称、绝对可执行路径及参数长度。", "Invalid command. Check the name, absolute executable path and argument limits.");
    public static string CommandEnabled => Pick("启用此启动项", "Enable this command");
    public static string CommandsDetail => Pick("这些名称会显示在 Android 文件页面的“打开终端”菜单中。", "These names appear in Android's Open terminal menu.");
    public static string CommandDisplayName => Pick("手机端显示名称", "Mobile display name");
    public static string CommandExecutable => Pick("可执行文件或绝对路径", "Executable or absolute path");
    public static string CommandArguments => Pick("参数组合", "Arguments");
    public static string Add => Pick("添加", "Add");
    public static string Save => Pick("保存", "Save");
    public static string AddCustomCommand => Pick("添加自定义命令", "Add custom command");
    public static string Edit => Pick("编辑", "Edit");
    public static string EditCommand => Pick("编辑启动命令", "Edit launch command");
    public static string ApplyCommand => Pick("应用", "Apply");
    public static string CommandDisabled => Pick("已停用", "Disabled");
    public static string Cancel => Pick("取消", "Cancel");
    public static string DiscardChanges => Pick("放弃更改", "Discard changes");
    public static string UnsavedChanges => Pick("命令配置有尚未保存的更改", "Command settings have unsaved changes");
    public static string AutomaticCommand => Pick("自动检测", "Auto-detected");
    public static string CustomCommand => Pick("自定义", "Custom");
    public static string DesktopAndUpdates => Pick("桌面更新", "Desktop updates");
    public static string UpdateSafetyDetail => Pick(
        "更新由保留的已签名组件执行；关闭控制 UI 不会关闭 Agent。",
        "Updates run through the retained signed component; closing the control UI does not stop the Agent.");
    public static string RepairTerminal => Pick("修复 Terminal 集成", "Repair Terminal integration");
    public static string Configure => Pick("配置", "Configure");
    public static string CheckUpdates => Pick("检查更新", "Check for updates");
    public static string StartUpdate => Pick("开始更新", "Start update");
    public static string ConfirmUpdateTitle => Pick("下载 TermLink 更新", "Download TermLink update");
    public static string ConfirmUpdateDetail(DesktopUpdateStatus status) => Pick(
        $"将下载并验证 {UpdateVersion(status.VersionName, status.BuildNumber)}。下载期间任务继续运行；完成后可选择立即安装或稍后安装。",
        $"Download and verify {UpdateVersion(status.VersionName, status.BuildNumber)}. Tasks continue during download. Choose whether to install after verification.");
    public static string DownloadingUpdate => Pick("正在下载更新", "Downloading update");
    public static string UpdateDownloadCanceled => Pick("已取消更新下载。", "The update download was cancelled.");
    public static string UpdateVerificationFailedDetail => Pick(
        "更新包下载完成，但完整性或发布者签名复核未通过；请重新检查更新。",
        "The update was downloaded, but its integrity or publisher signature could not be verified. Check for updates again.");
    public static string UpdateMetadataInvalidDetail => Pick(
        "更新服务返回的安装包信息无效，请稍后重试。",
        "The update service returned invalid installer metadata. Try again later.");
    public static string UpdateInstallerLaunchFailedDetail => Pick(
        "更新包已验证，但 Windows 未能启动安装程序；请从下载中心重新打开，或直接运行安装包。",
        "The update was verified, but Windows could not start the installer. Open it from the download center or run the package directly.");
    public static string UpdateDownloadProgress(long received, long total)
    {
        var percent = total <= 0 ? 0 : Math.Clamp(received * 100d / total, 0, 100);
        return $"{percent:F0}% · {received / 1048576d:F1} MB / {total / 1048576d:F1} MB";
    }
    public static string AccountLoading => Pick("正在读取账户…", "Loading account…");
    public static string Delete => Pick("删除", "Delete");
    public static string General => Pick("常规", "General");
    public static string Commands => Pick("命令", "Commands");
    public static string Integration => Pick("集成", "Integration");
    public static string About => Pick("关于", "About");
    public static string Author => Pick("作者", "Author");
    public static string ApplicationVersion => Pick("桌面端版本", "Desktop version");
    public static string AboutDetail => Pick("TermLink 桌面控制端和更新信息。", "TermLink desktop control UI and update information.");
    public static string ReleaseNotesHeading => Pick("版本说明", "Release notes");
    public static string UpdateNotChecked => Pick("正在等待 GitHub Releases 版本信息。", "Waiting for GitHub Releases version information.");
    public static string CheckingUpdates => Pick("正在检查 GitHub Releases 更新…", "Checking GitHub Releases for updates…");
    public static string Appearance => Pick("外观", "Appearance");
    public static string AppearanceDetail => Pick("与 Android 使用同一套品牌颜色。", "Uses the same brand colors as Android.");
    public static string FollowSystem => Pick("跟随系统", "System");
    public static string LightTheme => Pick("浅色", "Light");
    public static string DarkTheme => Pick("深色", "Dark");
    public static string TerminalIntegrationDetail => Pick(
        "配置 PowerShell 启动参数，并验证或修复 TermLink 管理的 Terminal Profile。",
        "Configure PowerShell startup flags and verify or repair TermLink-managed Terminal profiles.");
    public static string ConfigureTerminalIntegration => Pick("配置 Windows Terminal 集成", "Configure Windows Terminal integration");
    public static string RepairTerminalIntegration => Pick("修复 Windows Terminal 集成", "Repair Windows Terminal integration");
    public static string TerminalIntegrationOptions => Pick(
        "Windows Terminal 配置",
        "Windows Terminal configuration");
    public static string TerminalIntegrationOptionsDetail => Pick(
        "这些选项只修改 TermLink 自己的 PowerShell Profile。默认添加 -NoLogo，不添加 -NoProfile。",
        "These options only change TermLink's PowerShell profiles. By default, -NoLogo is added and -NoProfile is not.");
    public static string AddNoLogo => Pick("添加 -NoLogo", "Add -NoLogo");
    public static string AddNoLogoDetail => Pick(
        "隐藏 PowerShell 启动横幅；默认开启。",
        "Hide the PowerShell startup banner; enabled by default.");
    public static string AddNoProfile => Pick("添加 -NoProfile", "Add -NoProfile");
    public static string AddNoProfileDetail => Pick(
        "不加载 $PROFILE。开启后 Oh My Posh、别名、模块和用户启动脚本可能不会初始化。",
        "Do not load $PROFILE. Oh My Posh, aliases, modules, and user startup scripts may not initialize.");
    public static string PackageManagedTerminalIntegration => Pick(
        "当前 Profile 来自签名 MSIX 包，只能查看这些默认值；更改需随应用更新发布。",
        "These profiles come from the signed MSIX package. Defaults are read-only and changes require an app update.");
    public static string DiagnosticsDetail => Pick("仅在排查连接或兼容问题时需要这些信息。", "Use these details when troubleshooting connectivity or compatibility.");
    public static string Revision => Pick("状态修订号", "State revision");
    public static string ObservedAt => Pick("采样时间", "Observed at");
    public static string Capabilities => Pick("能力", "Capabilities");
    public static string LastError => Pick("最后错误", "Last error");
    public static string AdvancedDiagnostics => Pick("高级诊断", "Advanced diagnostics");
    public static string OpenLogs => Pick("打开日志目录", "Open log directory");
    public static string DiagnosticsDirectoryOpened => Pick("已打开诊断日志目录。", "The diagnostics log directory is open.");
    public static string ShellOpenFailedDetail => Pick(
        "无法打开请求的页面或目录。请检查默认应用和目录访问权限后重试。",
        "The requested page or directory could not be opened. Check default apps and directory permissions, then try again.");
    public static string RefreshStatus => Pick("刷新状态", "Refresh status");
    public static string OpenTermLink => Pick("打开 TermLink", "Open TermLink");
    public static string ExitControlUi => Pick("退出控制 UI（Agent 继续运行）", "Exit control UI (Agent keeps running)");
    public static string ExitTermLinkCompletely => Pick("完全退出 TermLink", "Exit TermLink completely");
    public static string ConnectingAgent => Pick("正在连接 Agent…", "Connecting to Agent…");
    public static string Processing => Pick("正在处理…", "Working…");
    public static string OperationCompleted => Pick("操作已完成。", "Operation completed.");
    public static string OperationFailed => Pick("操作失败：", "Operation failed: ");
    public static string OperationFailedTitle => Pick("操作没有完成", "The operation did not complete");
    public static string InvalidRequestDetail => Pick("当前状态不允许执行该操作。请刷新状态后重试。", "The action is not valid in the current state. Refresh and try again.");
    public static string AccessDeniedDetail => Pick("当前账户或系统权限不足，无法完成该操作。", "The current account or system permission is insufficient.");
    public static string TimeoutDetail => Pick("操作等待超时，请检查 Agent 和服务器连接后重试。", "The operation timed out. Check the Agent and server connection, then retry.");
    public static string ConnectionFailedDetail => Pick("暂时无法连接 Agent 或服务器，请稍后重试。", "The Agent or server is temporarily unavailable.");
    public static string MachineIdentityUnavailableDetail => Pick(
        "服务器版本不支持稳定机器标识。请先升级服务端，然后重试登录。",
        "The Server does not support stable machine identity. Upgrade the Server, then sign in again.");
    public static string UnexpectedFailureDetail => Pick("发生未预期错误。可在诊断页面查看原始错误信息。", "An unexpected error occurred. Open Diagnostics for the original detail.");
    public static string AgentMissingDetail => Pick(
        "未找到后台 Agent 程序，请重新安装或修复 TermLink。",
        "The background Agent is missing. Reinstall or repair TermLink.");
    public static string AgentStartFailedDetail => Pick(
        "后台 Agent 无法启动，请查看诊断日志后重试。",
        "The background Agent could not start. Check Diagnostics and try again.");
    public static string AgentStartingTimeoutDetail => Pick(
        "已有后台 Agent 正在启动，但未能及时就绪；TermLink 没有重复创建 Agent。请稍后重试。",
        "The existing background Agent is still starting and did not become ready in time. TermLink did not create a duplicate Agent. Try again shortly.");
    public static string AgentRestartTimeoutDetail => Pick(
        "旧的后台 Agent 尚未完成退出；为避免重复进程，TermLink 已取消本次重启。请稍后重试。",
        "The previous background Agent has not finished stopping. TermLink cancelled this restart to avoid a duplicate process. Try again shortly.");
    public static string AgentExitedDetail => Pick(
        "后台 Agent 启动后意外退出，请查看诊断日志后重试。",
        "The background Agent exited unexpectedly during startup. Check Diagnostics and try again.");
    public static string AgentExitingDetail => Pick(
        "TermLink 正在完全退出，当前操作已取消。",
        "TermLink is exiting completely, so the current action was cancelled.");
    public static string AgentProcessesStillRunningDetail => Pick(
        "部分 Agent 或命令行会话仍在运行，请稍后重试完全退出。",
        "Some Agent or command-line session processes are still running. Try the full exit again shortly.");
    public static string AgentCleanupIncompleteDetail => Pick(
        "部分后台资源尚未完成清理，请稍后重试完全退出。",
        "Some background resources have not finished cleaning up. Try the full exit again shortly.");
    public static string RemoteAccessUpdated => Pick("远程访问设置已更新。", "Remote access was updated.");
    public static string RetryRequested => Pick("已请求立即重连。", "An immediate reconnect was requested.");

    public static string UpdateStatus(DesktopUpdateStatus status)
    {
        ArgumentNullException.ThrowIfNull(status);
        var version = UpdateVersion(status.VersionName, status.BuildNumber);
        if (status.ReadyToInstall) return Pick($"已验证，等待安装 · {version}", $"Verified, ready to install · {version}");
        return status.Decision switch
        {
            DesktopUpdateDecision.NoUpdate => Pick($"当前已是最新版本 · {version}", $"Up to date · {version}"),
            DesktopUpdateDecision.Optional => Pick($"发现可选更新 · {version}", $"Optional update available · {version}"),
            DesktopUpdateDecision.Required => Pick($"发现必要更新 · {version}", $"Required update available · {version}"),
            DesktopUpdateDecision.NotConfigured => Pick("更新服务未配置。", "Update service is not configured."),
            _ => Pick("GitHub Releases 更新检查失败。", "GitHub Releases update check failed."),
        };
    }

    public static string UpdateReleaseNotesTitle(string? versionName, long? buildNumber) =>
        Pick($"{UpdateVersion(versionName, buildNumber)} · 更新内容", $"{UpdateVersion(versionName, buildNumber)} · What's new");

    public static string AvailableUpdate(DesktopUpdateStatus status)
    {
        ArgumentNullException.ThrowIfNull(status);
        var version = UpdateVersion(status.VersionName, status.BuildNumber);
        return Pick($"发现新版本 · {version}", $"New version available · {version}");
    }

    public static string UpdateCheckFailed(string detail) =>
        Pick($"GitHub Releases 更新检查失败 · {detail}", $"GitHub Releases update check failed · {detail}");

    private static string UpdateVersion(string? versionName, long? buildNumber)
    {
        var version = string.IsNullOrWhiteSpace(versionName) ? "-" : $"v{versionName.Trim()}";
        return buildNumber.HasValue
            ? Pick($"{version}（构建 {buildNumber.Value}）", $"{version} (build {buildNumber.Value})")
            : version;
    }
    public static string SessionStopped => Pick("会话的远程访问已停止。", "Remote access to the session was stopped.");
    public static string SessionEndedNotice => Pick("会话已结束。", "The session ended.");
    public static string EndSessionFailed(string title) => Pick(
        $"未能关闭“{title}”的本机 Shell。请刷新状态，如果会话仍在运行，再试一次。",
        $"The local Agent couldn’t finish closing the shell for “{title}”. Refresh the status and try again if the session is still running.");
    public static string TerminalHostUnavailable => Pick(
        "Mac 上的终端服务暂不可用。请刷新状态，等服务恢复后再试。",
        "The terminal service on this Mac is unavailable. Refresh the status and try again once the service is available.");
    public static string EndSessionUnconfirmed(string title) => Pick(
        $"无法确认“{title}”是否已结束。请先刷新状态，如果会话仍在运行，再试一次。",
        $"TermLink couldn’t confirm whether “{title}” ended. Refresh the status and try again if the session is still running.");
    public static string SessionEndedRefreshFailed => Pick(
        "会话已结束，但无法刷新会话列表。请稍后刷新状态。",
        "The session ended, but the session list couldn’t be refreshed. Try refreshing the status again shortly.");
    public static string DeviceGranted => Pick("设备控制权限已更新。", "Device control permission was updated.");
    public static string DeviceRevoked => Pick("设备授权已撤销。", "Device authorization was revoked.");
    public static string LoginSucceeded => Pick("登录成功，Agent 正在重新建立连接。", "Signed in; the Agent is reconnecting.");
    public static string RegistrationSucceeded => Pick("注册成功，Agent 正在重新建立连接。", "Registered; the Agent is reconnecting.");
    public static string SignedOut => Pick("已退出此 PC 上的 TermLink 账户。", "Signed out of the TermLink account on this PC.");
    public static string CommandsSaved => Pick("命令配置已保存并同步。", "Command settings were saved and synchronized.");
    public static string CommandRequired => Pick("命令名称和可执行文件不能为空。", "Command name and executable are required.");
    public static string CommandAdded => Pick("已添加本地命令；保存后生效。", "Local command added; save to apply it.");
    public static string CommandUpdated => Pick("命令已更新；保存后生效。", "Command updated; save to apply it.");
    public static string CommandRemoved => Pick("命令已移除；保存后生效。", "Command removed; save to apply it.");
    public static string UnsupportedDesktopOperation => Pick("当前平台不支持此桌面操作。", "This desktop operation is unsupported on the current platform.");
    public static string CurrentAccount => Pick("当前账户：", "Current account: ");
    public static string SessionCount(int count) => Pick($"{count} 个会话", count == 1 ? "1 session" : $"{count} sessions");
    public static string SessionTypeCounts(int terminals, int agents) => Pick(
        $"终端 {terminals} · AI {agents}", $"Terminal {terminals} · AI {agents}");
    public static string DeviceHeaderSummary(string remoteAccessStatus, int activeSessionCount) => Pick(
        $"{remoteAccessStatus} · {activeSessionCount} 个活动会话",
        $"{remoteAccessStatus} · {activeSessionCount} active {(activeSessionCount == 1 ? "session" : "sessions")}");
    public static string AutoDetected => Pick("自动检测：", "Auto-detected: ");
    public static string SessionStarting => Pick("正在建立", "Starting");
    public static string SessionConnected => Pick("运行中", "Running");
    public static string SessionDisconnected => Pick("已断开", "Disconnected");
    public static string SessionEnded => Pick("已结束", "Ended");
    public static string SessionInterrupted => Pick("已中断", "Interrupted");
    public static string SessionFaulted => Pick("异常", "Faulted");
    public static string Viewers(int count) => Pick($"{count} 个查看者", count == 1 ? "1 viewer" : $"{count} viewers");
    public static string LastActive(string value) => Pick($"最后活动 {value}", $"Last active {value}");
    public static string SessionCarrier(SessionDataPlaneCarrier carrier) =>
        SessionDataPlaneCarrierContract.Normalize(carrier) switch
        {
            SessionDataPlaneCarrier.Negotiating => Pick("协商中", "Negotiating"),
            SessionDataPlaneCarrier.LanDirect => Pick("局域网直连", "LAN direct"),
            SessionDataPlaneCarrier.NatDirect => Pick("NAT 直连", "NAT direct"),
            _ => Pick("服务器中转", "Relay"),
        };
    public static string RelayNotConfigured => Pick("服务器未连接", "Server disconnected");
    public static string RelayConnecting => Pick("正在连接服务器", "Connecting to server");
    public static string RelayConnected => Pick("服务器已连接", "Server connected");
    public static string RelayReconnecting => Pick("正在重连服务器", "Reconnecting to server");
    public static string RelaySignInRequired => Pick("需要重新登录", "Sign-in required");
    public static string RelayOffline => Pick("服务器已断开", "Server disconnected");
    public static string RelayFaulted => Pick("服务器连接失败", "Server connection failed");
    public static string ConfirmAction => Pick("确认操作", "Confirm action");
    public static string ConfirmStopRemoteTitle => Pick("停止远程访问？", "Stop remote access?");
    public static string MacConfirmStopRemoteDetail => Pick(
        "手机将无法控制这台 Mac，当前 ZCode 原生会话会结束，需要重新创建。",
        "Your phone will lose access to this Mac. Current native ZCode sessions will end and must be created again.");
    public static string ConfirmStopRemoteDetail => Pick("Android 将无法新建或控制会话，但本地终端不会关闭。", "Android will no longer create or control sessions. Local terminals stay open.");
    public static string ConfirmStopSessionTitle => Pick("停止此会话的远程访问？", "Stop remote access to this session?");
    public static string ConfirmStopSessionDetail(string title) => Pick($"“{title}”将从远程会话列表中关闭，本地 Shell 生命周期按 Agent 策略处理。", $"Remote access to “{title}” will stop. The Agent retains ownership of the local shell lifecycle.");
    public static string ConfirmEndSessionTitle => Pick("结束此会话？", "End this session?");
    public static string ConfirmEndSessionDetail(string title) => Pick(
        $"这会关闭“{title}”的本机 Shell。正在运行的命令可能会中断，已连接的设备会退出此会话。",
        $"This closes the local shell for “{title}”. Running commands may be interrupted, and connected devices will be disconnected from this session.");
    public static string ConfirmRevokeDeviceTitle => Pick("撤销此设备？", "Revoke this device?");
    public static string ConfirmRevokeDeviceDetail(string name) => Pick($"“{name}”需要重新登录才能再次访问这台终端。", $"“{name}” must sign in again before accessing this terminal.");
    public static string ConfirmSignOutTitle => Pick("退出 TermLink 账户？", "Sign out of TermLink?");
    public static string ConfirmSignOutDetail => Pick(
        "此 PC 将停止向当前账户同步；本地终端保持运行，登录其他账户后会继续同步。",
        "This PC will stop syncing to the current account. Local terminals stay open and resume syncing after another account signs in.");
    public static string ConfirmFullExitTitle => Pick("完全退出 TermLink？", "Exit TermLink completely?");
    public static string ConfirmFullExitDetail => Pick(
        "这将停止后台 Agent、断开所有远程连接，并结束 TermLink 管理的命令行会话。未保存的会话工作可能丢失；本机登录信息会保留。",
        "This stops the background Agent, disconnects every remote connection, and ends command-line sessions managed by TermLink. Unsaved session work may be lost; your local sign-in is retained.");
}
