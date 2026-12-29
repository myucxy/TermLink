// SPDX-License-Identifier: GPL-3.0-only
using System.Security.Cryptography;
using TermLink.Platform;

namespace TermLink.Platform.MacOS;

internal static class MacUpdateTrust
{
    public static string NormalizeSignerSha256(string identity)
    {
        var normalized = identity?.Trim().ToLowerInvariant() ?? "";
        if (!MacGitHubReleaseUpdateProtocol.IsHex(normalized, 64))
            throw new CryptographicException("Invalid macOS signer SHA-256 identity.");
        return normalized;
    }

    public static async ValueTask VerifyApplicationAsync(
        IMacCommandRunner runner,
        string path,
        string expectedSignerSha256,
        string expectedBundleId,
        UpdatePackage? expected,
        CancellationToken token)
    {
        var pinned = NormalizeSignerSha256(expectedSignerSha256);
        var verify = await runner.RunAsync("/usr/bin/codesign", ["--verify", "--deep", "--strict", path], token).ConfigureAwait(false);
        if (verify.ExitCode != 0)
            throw new CryptographicException("The macOS application bundle failed codesign verification.");

        var certDir = Path.Combine(Path.GetTempPath(), "termlink-mac-cert-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(certDir);
        if (OperatingSystem.IsMacOS() || OperatingSystem.IsLinux())
            File.SetUnixFileMode(certDir, UnixFileMode.UserRead | UnixFileMode.UserWrite | UnixFileMode.UserExecute);
        try
        {
            var prefix = Path.Combine(certDir, "cert-");
            var extract = await runner.RunAsync("/usr/bin/codesign", ["-dv", $"--extract-certificates={prefix}", path], token).ConfigureAwait(false);
            var leafPath = prefix + "0";
            if (extract.ExitCode != 0 || !File.Exists(leafPath))
                throw new CryptographicException("Unable to extract the macOS signing certificate.");
            var leafBytes = await File.ReadAllBytesAsync(leafPath, token).ConfigureAwait(false);
            var actualDigest = Convert.ToHexString(SHA256.HashData(leafBytes)).ToLowerInvariant();
            if (!CryptographicOperations.FixedTimeEquals(
                    Convert.FromHexString(actualDigest), Convert.FromHexString(pinned)))
                throw new CryptographicException("The macOS application signer differs from the pinned GitHub Releases publisher.");
        }
        finally
        {
            try { if (Directory.Exists(certDir)) Directory.Delete(certDir, recursive: true); }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }

        foreach (var (key, value) in new[]
        {
            ("CFBundleIdentifier", expectedBundleId),
            ("CFBundleShortVersionString", expected?.Version),
            ("CFBundleVersion", expected?.BuildNumber.ToString(System.Globalization.CultureInfo.InvariantCulture)),
        })
        {
            if (value is null) continue;
            var result = await runner.RunAsync("/usr/bin/plutil", ["-extract", key, "raw", "-o", "-", Path.Combine(path, "Contents", "Info.plist")], token).ConfigureAwait(false);
            if (result.ExitCode != 0 || result.StandardOutput.Trim() != value)
                throw new CryptographicException("The macOS application bundle metadata does not match the verified update.");
        }
    }
}
