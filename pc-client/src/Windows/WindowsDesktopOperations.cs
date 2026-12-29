using System.Diagnostics;
using System.Net;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using TermLink.Presentation;
using TermLink.UpdateCore;
using TermLink.WindowsIntegration;

namespace TermLink.Platform.Windows;

/// <summary>
/// Windows shell integration for the Avalonia control UI. The independent
/// Agent remains the owner of Relay and terminal state; these actions only
/// open a user-visible OS surface or rebuild TermLink's own Terminal fragment.
/// </summary>
public sealed class WindowsDesktopOperations : IDesktopOperations
{
    private const long MaximumGitHubReleaseResponseBytes = 512 * 1024;
    private const long MaximumGitHubMetadataBytes = 2 * 1024 * 1024;
    internal const long MaximumUpdateArtifactBytes = 2L * 1024 * 1024 * 1024;
    private static readonly HttpClient UpdateClient = new(
        new HttpClientHandler { AllowAutoRedirect = false }) { Timeout = TimeSpan.FromMinutes(30) };
    private readonly string installationRoot;
    private readonly string localApplicationData;

    public WindowsDesktopOperations(string installationRoot, string? localApplicationData = null)
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("Windows desktop operations require Windows.");
        this.installationRoot = NormalizeDirectory(installationRoot, nameof(installationRoot));
        this.localApplicationData = NormalizeDirectory(
            localApplicationData ?? Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            nameof(localApplicationData));
    }

    public static WindowsDesktopOperations CreateDefault() => new(AppContext.BaseDirectory);

    public async ValueTask<DesktopUpdateStatus> CheckForUpdatesAsync(
        bool install,
        Func<DesktopUpdateStatus, CancellationToken, ValueTask<bool>>? confirm,
        IProgress<DesktopUpdateProgress>? progress,
        CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var update = await FetchUpdateAsync(cancellationToken).ConfigureAwait(false);
        var status = update.Status;
        if (!install || update.DownloadUrl is null ||
            status.Decision is not (DesktopUpdateDecision.Optional or DesktopUpdateDecision.Required))
            return status;
        if (confirm is null || !await confirm(status, cancellationToken).ConfigureAwait(false))
            return status;

        var setup = await DownloadAndVerifyUpdateAsync(update, progress, cancellationToken).ConfigureAwait(false);
        var ready = status with { ReadyToInstall = true, Message = PresentationText.Pick("已下载并验证，可稍后安装。", "Downloaded and verified. Ready to install later.") };
        if (!await confirm(ready, cancellationToken).ConfigureAwait(false)) return ready;
        // Revalidate after the user has spent time reviewing the install impact.
        await VerifyCachedUpdateAsync(setup, update, cancellationToken).ConfigureAwait(false);
        cancellationToken.ThrowIfCancellationRequested();
        StartVerifiedInstaller(setup);
        return status with { Message = "已打开已验证的安装程序。" };
    }

    internal static void StartVerifiedInstaller(
        string path,
        Func<ProcessStartInfo, Process?>? startProcess = null)
    {
        if (string.IsNullOrWhiteSpace(path) || !Path.IsPathFullyQualified(path) ||
            !File.Exists(path) || !string.Equals(Path.GetExtension(path), ".exe", StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("已验证的更新安装程序路径无效。");

        var workingDirectory = Path.GetDirectoryName(path) ?? throw new InvalidDataException("更新安装程序目录无效。");
        var direct = new ProcessStartInfo
        {
            FileName = path,
            WorkingDirectory = workingDirectory,
            // The package is already authenticated. Starting the EXE directly
            // avoids Explorer/ShellExecute policy differences for packages in
            // LocalAppData while still displaying the WinForms installer.
            UseShellExecute = false,
            CreateNoWindow = false,
            WindowStyle = ProcessWindowStyle.Normal,
        };
        try
        {
            using var process = (startProcess ?? Process.Start)(direct);
            if (process != null) return;
        }
        catch (Exception error) when (error is InvalidOperationException or System.ComponentModel.Win32Exception)
        {
            // Fall through to ShellExecute for systems whose application
            // policy requires the shell to broker an EXE launch.
        }

        var shell = new ProcessStartInfo
        {
            FileName = path,
            WorkingDirectory = workingDirectory,
            UseShellExecute = true,
            Verb = "open",
            WindowStyle = ProcessWindowStyle.Normal,
        };
        try
        {
            using var process = (startProcess ?? Process.Start)(shell);
            if (process != null) return;
            // ShellExecute may hand the request to an existing broker and
            // return no process handle; that is still a successful dispatch.
            return;
        }
        catch (Exception error) when (error is InvalidOperationException or System.ComponentModel.Win32Exception)
        {
            throw new InvalidOperationException("无法启动已验证的 TermLink 安装程序。", error);
        }
    }

    private Task<UpdateCandidate> FetchUpdateAsync(CancellationToken cancellationToken) =>
        FetchFromGitHubAsync(UpdateClient, CurrentBuild(), cancellationToken);

    internal static async Task<UpdateCandidate> FetchFromGitHubAsync(
        HttpClient client,
        long currentBuild,
        CancellationToken cancellationToken)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TimeSpan.FromSeconds(20));
        var candidate = await FetchGitHubAsync(client, currentBuild, timeout.Token).ConfigureAwait(false);
        return candidate ?? new UpdateCandidate(
            new DesktopUpdateStatus(DesktopUpdateDecision.NoUpdate, null, null, null, "current"))
        {
            Source = UpdateSource.GitHub,
        };
    }

    private static async Task<UpdateCandidate?> FetchGitHubAsync(HttpClient client, long currentBuild, CancellationToken token)
    {
        using var response = await SendWithRedirectsAsync(client, GitHubReleaseDownloadPolicy.LatestRelease,
            token, allowApi: true).ConfigureAwait(false);
        if (response.StatusCode == HttpStatusCode.NotFound) return null;
        response.EnsureSuccessStatusCode();
        var release = GitHubReleaseUpdateProtocol.ParseRelease(
            await ReadBoundedAsync(response, MaximumGitHubReleaseResponseBytes, token).ConfigureAwait(false));
        var manifest = GitHubReleaseUpdateProtocol.ParseManifest(release,
            await ReadAssetAsync(GitHubReleaseUpdateProtocol.ManifestName).ConfigureAwait(false));
        var metadata = await ReadAssetAsync(GitHubReleaseUpdateProtocol.MetadataName).ConfigureAwait(false);
        return GitHubReleaseUpdateProtocol.ParseUpdate(manifest, metadata, currentBuild);

        async Task<byte[]> ReadAssetAsync(string name)
        {
            var asset = release.Assets[name];
            if (asset.Size > MaximumGitHubMetadataBytes)
                throw new InvalidDataException("GitHub manifest exceeds the size limit.");
            using var result = await SendWithRedirectsAsync(client, asset.Url, token)
                .ConfigureAwait(false);
            if (result.StatusCode == HttpStatusCode.NotFound)
                throw new InvalidDataException("A declared GitHub manifest is missing.");
            result.EnsureSuccessStatusCode();
            return await ReadBoundedAsync(result, asset.Size, token).ConfigureAwait(false);
        }
    }

    private async Task<string> DownloadAndVerifyUpdateAsync(
        UpdateCandidate update,
        IProgress<DesktopUpdateProgress>? progress,
        CancellationToken cancellationToken)
    {
        var filename = GitHubReleaseDownloadPolicy.SetupFileName(update.Status.VersionName!, update.Status.BuildNumber ?? 0);
        var initial = GitHubReleaseDownloadPolicy.ValidateSetupUrl(update.DownloadUrl!, update.Status.VersionName!,
            update.Status.BuildNumber!.Value, filename, update.SignerSha1);
        var root = Path.Combine(localApplicationData, "TermLink", "Updates");
        Directory.CreateDirectory(root);
        var finalPath = Path.Combine(root, filename);
        var temporaryPath = Path.Combine(root, $".download-{Guid.NewGuid():N}.tmp");
        if (File.Exists(finalPath)) {
            progress?.Report(new DesktopUpdateProgress(update.SizeBytes, update.SizeBytes, true));
            try { await VerifyCachedUpdateAsync(finalPath, update, cancellationToken).ConfigureAwait(false); return finalPath; }
            catch (Exception error) when (error is IOException or CryptographicException or UnauthorizedAccessException) { }
        }
        try
        {
            progress?.Report(new DesktopUpdateProgress(0, update.SizeBytes));
            using var response = await SendWithRedirectsAsync(UpdateClient, initial, cancellationToken)
                .ConfigureAwait(false);
            response.EnsureSuccessStatusCode();
            if (response.Content.Headers.ContentLength.HasValue &&
                response.Content.Headers.ContentLength.Value != update.SizeBytes)
                throw new InvalidDataException("下载长度与 GitHub Releases 元数据不一致。");
            await using var source = await response.Content.ReadAsStreamAsync(cancellationToken).ConfigureAwait(false);
            await using var destination = new FileStream(
                temporaryPath, FileMode.CreateNew, FileAccess.Write, FileShare.None,
                128 * 1024, FileOptions.Asynchronous | FileOptions.SequentialScan);
            using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            var buffer = new byte[128 * 1024];
            long received = 0;
            int count;
            while ((count = await source.ReadAsync(buffer, cancellationToken).ConfigureAwait(false)) != 0)
            {
                received = checked(received + count);
                if (received > update.SizeBytes) throw new InvalidDataException("下载超过 GitHub Releases 声明大小。");
                await destination.WriteAsync(buffer.AsMemory(0, count), cancellationToken).ConfigureAwait(false);
                hash.AppendData(buffer, 0, count);
                progress?.Report(new DesktopUpdateProgress(received, update.SizeBytes));
            }
            await destination.FlushAsync(cancellationToken).ConfigureAwait(false);
            if (received != update.SizeBytes || !CryptographicOperations.FixedTimeEquals(
                    hash.GetHashAndReset(), Convert.FromHexString(update.Sha256)))
                throw new CryptographicException("下载内容与 GitHub Releases SHA-256 不一致。");
            // WinTrust reopens the file; release the exclusive download handle first.
            await destination.DisposeAsync().ConfigureAwait(false);
            progress?.Report(new DesktopUpdateProgress(received, update.SizeBytes, true));
            cancellationToken.ThrowIfCancellationRequested();
            var expectedSigner = WindowsUpdateSecurity.ResolveExpectedSignerThumbprint(installationRoot);
            WindowsUpdateSecurity.ValidateAuthenticode(
                temporaryPath, expectedSigner, update.SignerSha1, installationRoot);
            File.Move(temporaryPath, finalPath, true);
            return finalPath;
        }
        finally
        {
            try { if (File.Exists(temporaryPath)) File.Delete(temporaryPath); }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
    }

    private async Task VerifyCachedUpdateAsync(string path, UpdateCandidate update, CancellationToken token)
    {
        await using (var stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read, 128 * 1024, FileOptions.Asynchronous)) {
            if (stream.Length != update.SizeBytes || !CryptographicOperations.FixedTimeEquals(
                await SHA256.HashDataAsync(stream, token).ConfigureAwait(false), Convert.FromHexString(update.Sha256)))
                throw new CryptographicException("安装包已变化，请重新下载。");
        }
        token.ThrowIfCancellationRequested();
        WindowsUpdateSecurity.ValidateAuthenticode(path, WindowsUpdateSecurity.ResolveExpectedSignerThumbprint(installationRoot), update.SignerSha1, installationRoot);
    }

    private static async Task<HttpResponseMessage> SendWithRedirectsAsync(
        HttpClient client, Uri initial, CancellationToken token, bool allowApi = false)
    {
        var current = GitHubReleaseDownloadPolicy.ValidateTarget(initial, allowApi);
        for (var redirects = 0; ; redirects++)
        {
            using var request = new HttpRequestMessage(HttpMethod.Get, current);
            request.Headers.UserAgent.ParseAdd("TermLink-Desktop");
            if (string.Equals(current.Host, "api.github.com", StringComparison.OrdinalIgnoreCase))
            {
                request.Headers.Accept.ParseAdd("application/vnd.github+json");
                request.Headers.TryAddWithoutValidation("X-GitHub-Api-Version", "2022-11-28");
            }
            var response = await client.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, token)
                .ConfigureAwait(false);
            if (response.StatusCode is not (HttpStatusCode.Moved or HttpStatusCode.Redirect or
                HttpStatusCode.RedirectMethod or HttpStatusCode.TemporaryRedirect or HttpStatusCode.PermanentRedirect))
                return response;
            using (response)
            {
                current = GitHubReleaseDownloadPolicy.ResolveRedirect(current, response.Headers.Location, redirects, allowApi);
            }
        }
    }

    private static async Task<byte[]> ReadBoundedAsync(
        HttpResponseMessage response, long maximum, CancellationToken token)
    {
        if (response.Content.Headers.ContentLength > maximum)
            throw new InvalidDataException("更新服务响应过大。");
        await using var input = await response.Content.ReadAsStreamAsync(token).ConfigureAwait(false);
        using var output = new MemoryStream();
        var buffer = new byte[16 * 1024];
        int count;
        while ((count = await input.ReadAsync(buffer, token).ConfigureAwait(false)) != 0)
        {
            if (output.Length + count > maximum) throw new InvalidDataException("更新服务响应过大。");
            output.Write(buffer, 0, count);
        }
        return output.ToArray();
    }

    private static long CurrentBuild()
    {
        var version = Assembly.GetEntryAssembly()?.GetName().Version;
        return version?.Revision >= 0 ? version.Revision : version?.Build ?? 0;
    }

    internal enum UpdateSource { GitHub }

    internal sealed record UpdateCandidate(
        DesktopUpdateStatus Status,
        string? DownloadUrl = null,
        long SizeBytes = 0,
        string Sha256 = "",
        string SignerSha1 = "")
    {
        public UpdateSource Source { get; init; } = UpdateSource.GitHub;
    }

    public ValueTask<string> OpenSessionDirectoryAsync(string directory, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        if (!Path.IsPathFullyQualified(directory) || directory.StartsWith(@"\\") || !Directory.Exists(directory))
            throw new DirectoryNotFoundException("工作目录不可用。");
        Process.Start(new ProcessStartInfo { FileName = directory, UseShellExecute = true });
        return ValueTask.FromResult(PresentationText.Pick("已打开工作目录", "Working directory opened"));
    }

    public ValueTask<string> OpenAgentHelpAsync(string agentId, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var url = agentId switch {
            "codex" => "https://developers.openai.com/codex/cli/",
            "claude" => "https://code.claude.com/docs/en/setup",
            "opencode" => "https://opencode.ai/docs/",
            "grok" => "https://grok.com/",
            "zcode" => "https://zcode.z.ai/",
            "agy" => "https://antigravity.google/docs/cli/reference",
            "gemini" => "https://geminicli.com/docs/get-started/installation/",
            "copilot" => "https://docs.github.com/en/copilot/how-tos/use-copilot-agents/use-copilot-cli",
            "qwen" => "https://github.com/QwenLM/qwen-code",
            "kimi" => "https://github.com/MoonshotAI/kimi-cli",
            "cursor" => "https://cursor.com/docs/cli/overview",
            "kiro" => "https://kiro.dev/docs/cli/",
            _ => throw new ArgumentException("Unsupported Agent.")
        };
        Process.Start(new ProcessStartInfo { FileName = url, UseShellExecute = true });
        return ValueTask.FromResult(PresentationText.Pick("已打开官方安装与登录说明", "Official installation and sign-in instructions opened"));
    }


    public ValueTask<string> OpenDiagnosticsDirectoryAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var directory = Path.Combine(localApplicationData, "TermLink", "logs");
        Directory.CreateDirectory(directory);
        OpenShellTarget(new ProcessStartInfo
        {
            FileName = directory,
            UseShellExecute = true,
        });
        return ValueTask.FromResult(PresentationText.DiagnosticsDirectoryOpened);
    }

    internal static void OpenShellTarget(
        ProcessStartInfo startInfo,
        Func<ProcessStartInfo, Process?>? startProcess = null)
    {
        ArgumentNullException.ThrowIfNull(startInfo);
        try
        {
            // ShellExecute commonly returns no process handle after handing a
            // directory or URL to an existing Explorer/browser instance. That
            // is a successful dispatch and must not be reported as a failure.
            using var process = (startProcess ?? Process.Start)(startInfo);
        }
        catch (Exception error) when (error is InvalidOperationException or System.ComponentModel.Win32Exception)
        {
            throw new AgentClientOperationException("PC_SHELL_OPEN_FAILED", error.Message, innerException: error);
        }
    }

    public ValueTask<DesktopTerminalIntegrationSettings> GetTerminalIntegrationSettingsAsync(
        CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var packageManaged = WindowsTerminalIntegration.IsCurrentProcessPackaged();
        var fragmentPath = packageManaged
            ? Path.Combine(installationRoot, "Terminal", "Fragments", WindowsTerminalIntegration.FragmentFileName)
            : WindowsTerminalIntegration.DefaultFragmentPath;
        var settings = WindowsTerminalIntegration.ReadPowerShellSettings(fragmentPath);
        return ValueTask.FromResult(new DesktopTerminalIntegrationSettings(
            settings.AddNoLogo,
            settings.AddNoProfile,
            CanConfigure: !packageManaged));
    }

    public ValueTask<string> ConfigureTerminalIntegrationAsync(
        bool addNoLogo,
        bool addNoProfile,
        CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        if (WindowsTerminalIntegration.IsCurrentProcessPackaged())
        {
            throw new NotSupportedException(
                "MSIX 安装的 Windows Terminal Profile 由签名包管理，当前版本不能在运行时修改参数。");
        }
        var result = WindowsTerminalIntegration.Reconfigure(
            installationRoot,
            WindowsTerminalIntegration.DefaultFragmentPath,
            addNoLogo,
            addNoProfile);
        WindowsTerminalIntegration.TryRefreshInstallMarker(installationRoot, result);
        return ValueTask.FromResult("Windows Terminal 启动参数已保存。");
    }

    public ValueTask<string> RepairTerminalIntegrationAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var result = WindowsTerminalIntegration.Reconfigure(installationRoot);
        var markerUpdated = WindowsTerminalIntegration.TryRefreshInstallMarker(installationRoot, result);
        var ownership = markerUpdated || result.PackageManaged
            ? string.Empty
            : " 安装标记不可用，但配置文件已安全重建。";
        return ValueTask.FromResult(
            $"已验证或重建 {result.ProfileCount} 个 Windows Terminal Profile。{ownership}");
    }

    private static string NormalizeDirectory(string? value, string parameterName)
    {
        if (string.IsNullOrWhiteSpace(value))
            throw new ArgumentException("Directory is required.", parameterName);
        return Path.GetFullPath(value).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar) +
            Path.DirectorySeparatorChar;
    }

    internal static DesktopUpdateStatus ParseUpdateStatus(string json)
    {
        UpdateResultDocument? document;
        try
        {
            document = JsonSerializer.Deserialize<UpdateResultDocument>(json, new JsonSerializerOptions
            {
                PropertyNameCaseInsensitive = true,
            });
        }
        catch (JsonException error)
        {
            throw new InvalidDataException("更新检查组件返回了无效 JSON。", error);
        }
        if (document is null || document.SchemaVersion != 1 ||
            !Enum.TryParse<DesktopUpdateDecision>(document.Decision, true, out var decision))
        {
            throw new InvalidDataException("更新检查组件返回了不支持的结果格式。");
        }
        if (document.BuildNumber is < 0)
            throw new InvalidDataException("更新检查组件返回了无效构建号。");
        return new DesktopUpdateStatus(
            decision,
            NormalizeField(document.VersionName),
            document.BuildNumber,
            NormalizeField(document.ReleaseNotes),
            NormalizeField(document.Message));
    }

    private static string? NormalizeField(string? value) =>
        string.IsNullOrWhiteSpace(value) ? null : value.Trim();

    private sealed class UpdateResultDocument
    {
        public int SchemaVersion { get; set; }
        public string? Decision { get; set; }
        public string? VersionName { get; set; }
        public long? BuildNumber { get; set; }
        public string? ReleaseNotes { get; set; }
        public string? Message { get; set; }
    }
}
