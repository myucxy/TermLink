// SPDX-License-Identifier: GPL-3.0-only
using System.Net;
using System.Security.Cryptography;
using TermLink.Platform;

namespace TermLink.Platform.MacOS;

/// <summary>GitHub Releases macOS ZIP channel with a locally pinned publisher and explicit installation approval.</summary>
public sealed class MacUpdateService
{
    private static readonly HttpClient DefaultClient = new(new HttpClientHandler { AllowAutoRedirect = false })
        { Timeout = TimeSpan.FromMinutes(30) };
    private readonly MacUpdateOptions options;
    private readonly string directory;
    private readonly IUpdateInstaller installer;
    private readonly HttpClient http;
    private readonly Func<CancellationToken, ValueTask> verifyCurrent;
    private readonly Func<CancellationToken, ValueTask> prepareInstall;
    private readonly Func<ValueTask> recoverInstall;
    private readonly SemaphoreSlim gate = new(1, 1);

    public MacUpdateService(
        MacUpdateOptions options,
        string directory,
        IUpdateInstaller installer,
        Func<CancellationToken, ValueTask> verifyCurrent,
        Func<CancellationToken, ValueTask> prepareInstall,
        Func<ValueTask> recoverInstall,
        HttpClient? http = null)
    {
        this.options = options ?? throw new ArgumentNullException(nameof(options));
        this.directory = Path.GetFullPath(directory);
        this.installer = installer ?? throw new ArgumentNullException(nameof(installer));
        this.verifyCurrent = verifyCurrent ?? throw new ArgumentNullException(nameof(verifyCurrent));
        this.prepareInstall = prepareInstall ?? throw new ArgumentNullException(nameof(prepareInstall));
        this.recoverInstall = recoverInstall ?? throw new ArgumentNullException(nameof(recoverInstall));
        this.http = http ?? DefaultClient;
        if (options.Architecture is not ("arm64" or "x64") ||
            options.CurrentBuild is < 1 or > 65535 ||
            string.IsNullOrWhiteSpace(options.BundleIdentifier) ||
            !Path.IsPathFullyQualified(options.ApplicationBundlePath))
            throw new ArgumentException("Invalid Mac update configuration.", nameof(options));
        MacUpdateTrust.NormalizeSignerSha256(options.TrustedSignerSha256);
    }

    public async ValueTask<DesktopUpdateStatus> CheckAsync(
        bool install,
        Func<DesktopUpdateStatus, CancellationToken, ValueTask<bool>>? confirm,
        IProgress<DesktopUpdateProgress>? progress,
        CancellationToken token)
    {
        await gate.WaitAsync(token).ConfigureAwait(false);
        try
        {
            await verifyCurrent(token).ConfigureAwait(false);
            (DesktopUpdateStatus Status, UpdatePackage? Package) candidate;
            using (var deadline = CancellationTokenSource.CreateLinkedTokenSource(token))
            {
                deadline.CancelAfter(TimeSpan.FromSeconds(30));
                candidate = await FetchGitHubUpdateAsync(deadline.Token).ConfigureAwait(false);
            }
            if (candidate.Package is null || !install || confirm is null ||
                !await confirm(candidate.Status, token).ConfigureAwait(false))
                return candidate.Status;

            var path = await DownloadAsync(candidate.Package, progress, token).ConfigureAwait(false);
            var ready = candidate.Status with
            {
                ReadyToInstall = true,
                Message = "已下载并验证 Mac 更新包，可稍后安装。",
                UsesSystemInstaller = true,
            };
            if (!await confirm(ready, token).ConfigureAwait(false)) return ready;
            // Verify again after the approval dialog, before stopping any sessions.
            await installer.VerifyAndStageAsync(candidate.Package, path, token).ConfigureAwait(false);
            var prepared = false;
            try
            {
                progress?.Report(new(candidate.Package.Size, candidate.Package.Size, Installing: true));
                prepared = true;
                await prepareInstall(token).ConfigureAwait(false);
                await installer.LaunchAsync(candidate.Package, path, token).ConfigureAwait(false);
                return candidate.Status with { Message = "Mac 更新已安装，正在重新启动。", ApplicationRestartRequired = true };
            }
            catch
            {
                if (prepared) await recoverInstall().ConfigureAwait(false);
                throw;
            }
        }
        finally { gate.Release(); }
    }

    private async Task<(DesktopUpdateStatus Status, UpdatePackage? Package)> FetchGitHubUpdateAsync(CancellationToken token)
    {
        using var response = await GetGitHubAsync(MacGitHubReleaseUpdateProtocol.LatestReleaseUri, allowApi: true, token)
            .ConfigureAwait(false);
        if (response.StatusCode == HttpStatusCode.NotFound)
            return (new DesktopUpdateStatus(DesktopUpdateDecision.NoUpdate, null, null, null, "current"), null);
        response.EnsureSuccessStatusCode();
        var release = MacGitHubReleaseUpdateProtocol.ParseRelease(
            await ReadBoundedAsync(response, MacGitHubReleaseUpdateProtocol.MaximumReleaseResponseBytes, token).ConfigureAwait(false));
        var manifest = MacGitHubReleaseUpdateProtocol.ParseManifest(release,
            await ReadAssetAsync(release.Assets[MacGitHubReleaseUpdateProtocol.ManifestName], token).ConfigureAwait(false));
        var metadata = await ReadAssetAsync(release.Assets[MacGitHubReleaseUpdateProtocol.MetadataName], token).ConfigureAwait(false);
        return await MacGitHubReleaseUpdateProtocol.ParseUpdateAsync(
            manifest, metadata, ReadAssetAsync, options, token).ConfigureAwait(false);

        async ValueTask<byte[]> ReadAssetAsync(MacGitHubReleaseUpdateProtocol.Asset asset, CancellationToken assetToken)
        {
            if (asset.Size > MacGitHubReleaseUpdateProtocol.MaximumMetadataBytes)
                throw new InvalidDataException("GitHub release metadata exceeds the size limit.");
            using var result = await GetGitHubAsync(asset.Url, allowApi: false, assetToken).ConfigureAwait(false);
            if (result.StatusCode == HttpStatusCode.NotFound)
                throw new InvalidDataException("A declared GitHub release metadata file is missing.");
            result.EnsureSuccessStatusCode();
            return await ReadBoundedAsync(result, asset.Size, assetToken).ConfigureAwait(false);
        }
    }

    private async Task<string> DownloadAsync(UpdatePackage package, IProgress<DesktopUpdateProgress>? progress, CancellationToken token)
    {
        Directory.CreateDirectory(directory);
        if (OperatingSystem.IsMacOS() || OperatingSystem.IsLinux())
            File.SetUnixFileMode(directory, UnixFileMode.UserRead | UnixFileMode.UserWrite | UnixFileMode.UserExecute);
        var rid = MacGitHubReleaseUpdateProtocol.MacOSRid(options.Architecture);
        var path = Path.Combine(directory, $"TermLink-macOS-{package.Version}-{package.BuildNumber}-{rid}-{package.Sha256[..16].ToLowerInvariant()}.zip");
        if (File.Exists(path))
        {
            try
            {
                await installer.VerifyAndStageAsync(package, path, token).ConfigureAwait(false);
                return path;
            }
            catch (Exception error) when (error is IOException or CryptographicException or InvalidDataException)
            {
                SafeDelete(path);
            }
        }
        var temporary = Path.Combine(directory, ".download-" + Guid.NewGuid().ToString("N") + ".zip");
        try
        {
            using var response = await GetGitHubAsync(package.DownloadUri, allowApi: false, token).ConfigureAwait(false);
            response.EnsureSuccessStatusCode();
            if (response.Content.Headers.ContentLength is long length && length != package.Size)
                throw new InvalidDataException("Mac package Content-Length differs from its GitHub release manifest.");
            await using var input = await response.Content.ReadAsStreamAsync(token).ConfigureAwait(false);
            await using (var output = new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None, 64 * 1024, FileOptions.Asynchronous))
            {
                using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
                var buffer = new byte[64 * 1024];
                long received = 0;
                int count;
                progress?.Report(new(0, package.Size));
                while ((count = await input.ReadAsync(buffer, token).ConfigureAwait(false)) != 0)
                {
                    received += count;
                    if (received > package.Size) throw new InvalidDataException("Mac package exceeds its declared size.");
                    await output.WriteAsync(buffer.AsMemory(0, count), token).ConfigureAwait(false);
                    hash.AppendData(buffer, 0, count);
                    progress?.Report(new(received, package.Size));
                }
                await output.FlushAsync(token).ConfigureAwait(false);
                if (received != package.Size || !CryptographicOperations.FixedTimeEquals(hash.GetHashAndReset(), Convert.FromHexString(package.Sha256)))
                    throw new CryptographicException("Mac update download failed its SHA-256 integrity check.");
            }
            progress?.Report(new(package.Size, package.Size, true));
            await installer.VerifyAndStageAsync(package, temporary, token).ConfigureAwait(false);
            File.Move(temporary, path, overwrite: true);
            return path;
        }
        finally
        {
            SafeDelete(temporary);
        }
    }

    private static void SafeDelete(string filePath)
    {
        try
        {
            if (File.Exists(filePath)) File.Delete(filePath);
        }
        catch (IOException) { }
        catch (UnauthorizedAccessException) { }
    }

    private async Task<HttpResponseMessage> GetGitHubAsync(Uri initial, bool allowApi, CancellationToken token)
    {
        var current = MacGitHubReleaseUpdateProtocol.ValidateTarget(initial, allowApi);
        for (var redirects = 0; ; redirects++)
        {
            using var request = new HttpRequestMessage(HttpMethod.Get, current);
            request.Headers.UserAgent.ParseAdd("TermLink-Desktop");
            if (string.Equals(current.Host, "api.github.com", StringComparison.OrdinalIgnoreCase))
            {
                request.Headers.Accept.ParseAdd("application/vnd.github+json");
                request.Headers.TryAddWithoutValidation("X-GitHub-Api-Version", "2022-11-28");
            }
            var response = await http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, token).ConfigureAwait(false);
            if (response.StatusCode is not (HttpStatusCode.Moved or HttpStatusCode.Redirect or HttpStatusCode.RedirectMethod or
                HttpStatusCode.TemporaryRedirect or HttpStatusCode.PermanentRedirect))
                return response;
            using (response)
            {
                current = MacGitHubReleaseUpdateProtocol.ResolveRedirect(current, response.Headers.Location, redirects, allowApi);
            }
        }
    }

    private static async Task<byte[]> ReadBoundedAsync(HttpResponseMessage response, long maximum, CancellationToken token)
    {
        if (response.Content.Headers.ContentLength > maximum)
            throw new InvalidDataException("Mac update response is too large.");
        await using var input = await response.Content.ReadAsStreamAsync(token).ConfigureAwait(false);
        using var output = new MemoryStream();
        var buffer = new byte[16 * 1024];
        int count;
        while ((count = await input.ReadAsync(buffer, token).ConfigureAwait(false)) > 0)
        {
            if (output.Length + count > maximum) throw new InvalidDataException("Mac update response is too large.");
            output.Write(buffer, 0, count);
        }
        return output.ToArray();
    }
}
