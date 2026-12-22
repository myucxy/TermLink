// SPDX-License-Identifier: GPL-3.0-only
using System;
using System.IO;
using System.Linq;
using System.Security.Cryptography;

namespace TermLink.UpdateCore
{
    public static class GitHubReleaseDownloadPolicy
    {
        public const string Repository = "myucxy/TermLink";
        public const string ApiBaseUrl = "https://api.github.com";
        public const string WindowsSignerSha1 = "91ae60bc06d866628b8eb2c62f32bde9dab56466";
        public const int MaximumRedirects = 3;
        public static readonly Uri LatestRelease = new Uri($"{ApiBaseUrl}/repos/{Repository}/releases/latest");

        public static void ValidateVersion(string version)
        {
            if (!Version.TryParse(version, out var parsed) || parsed.Build < 0 || parsed.Revision >= 0 ||
                parsed.Major > ushort.MaxValue || parsed.Minor > ushort.MaxValue || parsed.Build > ushort.MaxValue ||
                parsed.ToString() != version)
                throw new InvalidDataException("Invalid GitHub release version.");
        }

        public static string SetupFileName(string version, long build)
        {
            ValidateVersion(version);
            if (build is < 1 or > ushort.MaxValue)
                throw new InvalidDataException("Invalid GitHub release build.");
            return $"TermLink-Setup-{version}.{build}-x64.exe";
        }

        public static void ValidateSigner(string signer)
        {
            if (!string.Equals(signer, WindowsSignerSha1, StringComparison.OrdinalIgnoreCase))
                throw new CryptographicException("Unexpected GitHub Windows release publisher.");
        }

        public static Uri ValidateSetupUrl(string url, string version, long build, string filename, string signer)
        {
            if (filename != SetupFileName(version, build))
                throw new InvalidDataException("Unexpected GitHub Setup filename.");
            ValidateSigner(signer);
            return ValidateAssetUrl(url, version, filename);
        }

        public static Uri ValidateAssetUrl(string url, string version, string filename)
        {
            ValidateVersion(version);
            if (string.IsNullOrEmpty(filename) || filename is "." or ".." ||
                filename.Any(c => !char.IsAsciiLetterOrDigit(c) && c is not ('.' or '_' or '-')))
                throw new InvalidDataException("Invalid GitHub asset name.");

            // Compare the original path too. Uri normalizes dot segments, escapes and backslashes.
            var path = $"/{Repository}/releases/download/v{version}/{filename}";
            if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) ||
                !(url.Equals("https://github.com" + path, StringComparison.Ordinal) ||
                  url.Equals("https://github.com:443" + path, StringComparison.Ordinal)))
                throw new InvalidDataException("Unexpected GitHub release asset URL.");
            return uri;
        }

        // The legacy claim wire format carries a URL, without a separate provider field.
        public static bool IsGitHubDownload(Uri uri)
        {
            var host = uri.IdnHost.TrimEnd('.');
            return host == "github.com" || host.EndsWith(".github.com", StringComparison.OrdinalIgnoreCase) ||
                host.EndsWith(".githubusercontent.com", StringComparison.OrdinalIgnoreCase) ||
                uri.AbsolutePath.Contains("/releases/download/", StringComparison.OrdinalIgnoreCase);
        }

        public static Uri ValidateTarget(Uri uri, bool allowApi = false)
        {
            if (uri == null || !uri.IsAbsoluteUri || uri.Scheme != Uri.UriSchemeHttps ||
                !uri.IsDefaultPort || uri.UserInfo.Length != 0 || uri.Fragment.Length != 0 ||
                uri.OriginalString.Contains('\\') || uri.GetLeftPart(UriPartial.Authority).Contains('@') ||
                !(uri.Host is "github.com" or "release-assets.githubusercontent.com" or "objects.githubusercontent.com" ||
                  (allowApi && uri.Host == "api.github.com")))
                throw new InvalidDataException("Invalid GitHub release download target.");
            return uri;
        }

        public static Uri ResolveRedirect(Uri current, Uri location, int redirects, bool allowApi = false)
        {
            if (redirects >= MaximumRedirects || location == null || string.IsNullOrWhiteSpace(location.OriginalString) ||
                !Uri.TryCreate(current, location, out var next))
                throw new InvalidDataException("Invalid or excessive GitHub release redirects.");
            return ValidateTarget(next, allowApi);
        }
    }
}
