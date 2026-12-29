// SPDX-License-Identifier: GPL-3.0-only
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text.RegularExpressions;
using TermLink.Platform;

namespace TermLink.Platform.MacOS;

public sealed class MacPackageUpdateInstaller : IUpdateInstaller
{
    private const int MaximumArchiveEntries = 4096;
    private readonly string stateDirectory;
    private readonly IMacCommandRunner runner;
    private readonly string? trustedSignerSha256;
    private readonly string bundleIdentifier;
    private readonly string applicationBundlePath;

    public MacPackageUpdateInstaller(
        string stateDirectory,
        IMacCommandRunner? runner = null,
        string? trustedSignerSha256 = null,
        string applicationBundlePath = "/Applications/TermLink.app",
        string bundleIdentifier = MacGitHubReleaseUpdateProtocol.MacOSBundleId)
    {
        if (!Path.IsPathFullyQualified(stateDirectory))
            throw new ArgumentException("An absolute update directory is required.", nameof(stateDirectory));
        if (string.IsNullOrWhiteSpace(applicationBundlePath) ||
            !Path.IsPathFullyQualified(applicationBundlePath) ||
            !applicationBundlePath.EndsWith(".app", StringComparison.Ordinal) ||
            applicationBundlePath.IndexOfAny(['\r', '\n', '\0']) >= 0)
            throw new ArgumentException("A valid absolute .app bundle path is required.", nameof(applicationBundlePath));
        this.stateDirectory = Path.GetFullPath(stateDirectory);
        this.runner = runner ?? new MacCommandRunner();
        this.trustedSignerSha256 = trustedSignerSha256?.Trim().ToLowerInvariant();
        this.bundleIdentifier = bundleIdentifier;
        this.applicationBundlePath = Path.GetFullPath(applicationBundlePath);
    }

    public async ValueTask VerifyAndStageAsync(UpdatePackage package, string localPath, CancellationToken cancellationToken)
    {
        Validate(package, localPath);
        await VerifyHashAsync(package, localPath, cancellationToken).ConfigureAwait(false);
        InspectZipArchive(localPath);
        var extractDir = Path.Combine(stateDirectory, ".verify-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(extractDir);
        if (OperatingSystem.IsMacOS() || OperatingSystem.IsLinux())
            File.SetUnixFileMode(extractDir, UnixFileMode.UserRead | UnixFileMode.UserWrite | UnixFileMode.UserExecute);
        try
        {
            using var deadline = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            deadline.CancelAfter(TimeSpan.FromSeconds(120));
            var extract = await runner.RunAsync("/usr/bin/ditto", ["-x", "-k", localPath, extractDir], deadline.Token).ConfigureAwait(false);
            if (extract.ExitCode != 0)
                throw new CryptographicException("Unable to extract the macOS update archive.");
            var stagedApp = Path.Combine(extractDir, "TermLink.app");
            if (!Directory.Exists(stagedApp) || (File.GetAttributes(stagedApp) & FileAttributes.ReparsePoint) != 0)
                throw new CryptographicException("Extracted macOS update bundle is missing or unsafe.");
            var topLevelApps = Directory.EnumerateFileSystemEntries(extractDir, "*.app").ToArray();
            if (topLevelApps.Length != 1 || !string.Equals(Path.GetFileName(topLevelApps[0]), "TermLink.app", StringComparison.Ordinal))
                throw new CryptographicException("Extracted macOS update archive has an unexpected bundle layout.");
            await MacUpdateTrust.VerifyApplicationAsync(
                runner, stagedApp, trustedSignerSha256!, bundleIdentifier, package, deadline.Token).ConfigureAwait(false);
            await VerifyHashAsync(package, localPath, cancellationToken).ConfigureAwait(false);
        }
        finally
        {
            try { if (Directory.Exists(extractDir)) Directory.Delete(extractDir, recursive: true); }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
    }

    public async ValueTask LaunchAsync(UpdatePackage package, string localPath, CancellationToken cancellationToken)
    {
        await VerifyAndStageAsync(package, localPath, cancellationToken).ConfigureAwait(false);
        cancellationToken.ThrowIfCancellationRequested();
        // Stage on the target's parent directory so mv is an atomic same-volume rename,
        // verify SHA-256 again, extract and swap TermLink.app, verify codesign + pinned
        // leaf certificate + Info.plist before removing previous.app, and roll back on any failure.
        var quotedLocal = ShellQuote(localPath);
        var quotedTarget = ShellQuote(applicationBundlePath);
        var quotedSha = ShellQuote(package.Sha256.ToLowerInvariant());
        var quotedCertSha = ShellQuote(trustedSignerSha256!);
        var quotedBundleId = ShellQuote(bundleIdentifier);
        var quotedVersion = ShellQuote(package.Version);
        var quotedBuild = ShellQuote(package.BuildNumber.ToString(System.Globalization.CultureInfo.InvariantCulture));
        var command =
            "set -eu; target=" + quotedTarget + "; parent=$(/usr/bin/dirname \"$target\"); " +
            "stage=$(/usr/bin/mktemp -d \"$parent/.termlink-update.XXXXXX\"); " +
            "trap '/bin/rm -rf \"$stage\"' EXIT; /bin/chmod 700 \"$stage\"; " +
            "/bin/cp -X " + quotedLocal + " \"$stage/update.zip\"; " +
            "actual=$(/usr/bin/shasum -a 256 \"$stage/update.zip\"); " +
            "[ \"${actual%% *}\" = " + quotedSha + " ]; " +
            "/bin/mkdir -p \"$stage/extract\" \"$stage/cert\"; /bin/chmod 700 \"$stage/cert\"; " +
            "/usr/bin/ditto -x -k \"$stage/update.zip\" \"$stage/extract\"; " +
            "[ -d \"$stage/extract/TermLink.app\" ] && [ ! -L \"$stage/extract/TermLink.app\" ]; " +
            "rollback() { /bin/rm -rf \"$target\" || true; if [ -e \"$stage/previous.app\" ] || [ -L \"$stage/previous.app\" ]; then /bin/mv \"$stage/previous.app\" \"$target\" || true; fi; exit 1; }; " +
            "if [ -e \"$target\" ] || [ -L \"$target\" ]; then /bin/mv \"$target\" \"$stage/previous.app\"; fi; " +
            "if ! /bin/mv \"$stage/extract/TermLink.app\" \"$target\"; then rollback; fi; " +
            "if ! /usr/bin/codesign --verify --deep --strict \"$target\"; then rollback; fi; " +
            "if ! /usr/bin/codesign -dv --extract-certificates=\"$stage/cert/leaf-\" \"$target\" 2>/dev/null || [ ! -f \"$stage/cert/leaf-0\" ]; then rollback; fi; " +
            "leaf=$(/usr/bin/shasum -a 256 \"$stage/cert/leaf-0\"); " +
            "if [ \"${leaf%% *}\" != " + quotedCertSha + " ]; then rollback; fi; " +
            "if [ \"$(/usr/bin/plutil -extract CFBundleIdentifier raw -o - \"$target/Contents/Info.plist\")\" != " + quotedBundleId + " ] || " +
            "[ \"$(/usr/bin/plutil -extract CFBundleShortVersionString raw -o - \"$target/Contents/Info.plist\")\" != " + quotedVersion + " ] || " +
            "[ \"$(/usr/bin/plutil -extract CFBundleVersion raw -o - \"$target/Contents/Info.plist\")\" != " + quotedBuild + " ]; then rollback; fi";
        var script = "do shell script \"" + command.Replace("\\", "\\\\", StringComparison.Ordinal)
            .Replace("\"", "\\\"", StringComparison.Ordinal) + "\" with administrator privileges";
        // The OS owns the authorization dialog. Never receive or store an admin
        // password, and do not interrupt a running system installation on UI cancel.
        var result = await runner.RunAsync("/usr/bin/osascript", ["-e", script], CancellationToken.None).ConfigureAwait(false);
        if (result.ExitCode != 0)
            throw new InvalidOperationException(result.StandardError.Contains("(-128)", StringComparison.Ordinal)
                ? "UPDATE_INSTALLER_CANCELLED" : "UPDATE_INSTALLER_FAILED");
        using var verification = new CancellationTokenSource(TimeSpan.FromSeconds(60));
        await MacUpdateTrust.VerifyApplicationAsync(
            runner, applicationBundlePath, trustedSignerSha256!, bundleIdentifier, package, verification.Token).ConfigureAwait(false);
    }

    private static void InspectZipArchive(string path)
    {
        try
        {
            using var archive = ZipFile.OpenRead(path);
            if (archive.Entries.Count == 0 || archive.Entries.Count > MaximumArchiveEntries)
                throw new InvalidDataException("Invalid macOS update archive entry count.");
            var hasAppEntry = false;
            foreach (var entry in archive.Entries)
            {
                var name = entry.FullName;
                if (string.IsNullOrEmpty(name) || name.StartsWith('/') || name.Contains('\\') ||
                    name.IndexOfAny(['\r', '\n', '\0']) >= 0)
                    throw new InvalidDataException("Unsafe entry path in macOS update archive.");
                var segments = name.Split('/', StringSplitOptions.RemoveEmptyEntries);
                if (segments.Length == 0 || segments.Any(s => s is "." or ".."))
                    throw new InvalidDataException("Path traversal entry in macOS update archive.");
                var top = segments[0];
                if (top is not ("TermLink.app" or "__MACOSX"))
                    throw new InvalidDataException("Unexpected top-level entry in macOS update archive.");
                var unixMode = (entry.ExternalAttributes >> 16) & 0xF000;
                if (top == "TermLink.app" && segments.Length == 1 && unixMode == 0xA000)
                    throw new InvalidDataException("Symlink bundle root is forbidden in macOS update archive.");
                if (top == "TermLink.app") hasAppEntry = true;
            }
            if (!hasAppEntry)
                throw new InvalidDataException("macOS update archive does not contain TermLink.app.");
        }
        catch (InvalidDataException) { throw; }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            throw new InvalidDataException("Unable to inspect macOS update archive.", error);
        }
    }

    public ValueTask RollbackAsync(CancellationToken cancellationToken) =>
        ValueTask.FromException(new NotSupportedException("An unconfirmed or unverified previous package cannot be used for rollback."));

    private void Validate(UpdatePackage package, string path)
    {
        ArgumentNullException.ThrowIfNull(package);
        if (!OperatingSystem.IsMacOS()) throw new PlatformNotSupportedException("macOS package updates require macOS.");
        if (trustedSignerSha256 is null || !MacGitHubReleaseUpdateProtocol.IsHex(trustedSignerSha256, 64) ||
            MacUpdateTrust.NormalizeSignerSha256(package.SignatureIdentity) != trustedSignerSha256)
            throw new CryptographicException("A locally pinned GitHub Releases macOS publisher is required.");
        if (!Path.IsPathFullyQualified(path) || !File.Exists(path))
            throw new FileNotFoundException("The Mac update archive is missing.", path);
        if ((File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0 ||
            !Path.GetExtension(path).Equals(".zip", StringComparison.OrdinalIgnoreCase) || package.PackageKind != "zip" ||
            !Regex.IsMatch(package.Sha256, "^[a-fA-F0-9]{64}$") || package.Size is <= 0 or > MacGitHubReleaseUpdateProtocol.MaximumPackageBytes ||
            package.BuildNumber is < 1 or > 65535)
            throw new InvalidDataException("Invalid Mac ZIP update metadata.");
    }

    private static async Task VerifyHashAsync(UpdatePackage package, string path, CancellationToken token)
    {
        await using var input = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read, 64 * 1024, FileOptions.Asynchronous);
        if (input.Length != package.Size || !CryptographicOperations.FixedTimeEquals(
            await SHA256.HashDataAsync(input, token).ConfigureAwait(false), Convert.FromHexString(package.Sha256)))
            throw new CryptographicException("The Mac update size or SHA-256 is invalid.");
    }

    private static string ShellQuote(string value) => "'" + value.Replace("'", "'\\''", StringComparison.Ordinal) + "'";
}
