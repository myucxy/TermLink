// SPDX-License-Identifier: GPL-3.0-only
using System.Reflection;
using System.Runtime.InteropServices;

namespace TermLink.Platform.MacOS;

public sealed record MacUpdateOptions(
    string Architecture,
    long CurrentBuild,
    string TrustedSignerSha256,
    string BundleIdentifier,
    string ApplicationBundlePath)
{
    public static MacUpdateOptions? CreateDefault()
    {
        // Ad-hoc DEV builds have no publisher trust anchor and cannot silently
        // become a production update client through a process environment variable.
        if (MacPlatformOptions.IsDevelopmentBuild) return null;
        var version = Assembly.GetEntryAssembly()?.GetName().Version
            ?? typeof(MacUpdateOptions).Assembly.GetName().Version;
        var build = version?.Revision > 0 ? version.Revision : 0;
        if (build is < 1 or > 65535) return null;
        var architecture = RuntimeInformation.OSArchitecture == System.Runtime.InteropServices.Architecture.Arm64 ? "arm64" : "x64";
        var bundlePath = FindEnclosingBundle(AppContext.BaseDirectory) ?? "/Applications/TermLink.app";
        return new MacUpdateOptions(
            architecture,
            build,
            MacGitHubReleaseUpdateProtocol.MacOSSignerSha256,
            MacGitHubReleaseUpdateProtocol.MacOSBundleId,
            bundlePath);
    }

    private static string? FindEnclosingBundle(string path)
    {
        for (var directory = new DirectoryInfo(path); directory is not null; directory = directory.Parent)
            if (directory.Name.EndsWith(".app", StringComparison.OrdinalIgnoreCase)) return directory.FullName;
        return null;
    }
}
