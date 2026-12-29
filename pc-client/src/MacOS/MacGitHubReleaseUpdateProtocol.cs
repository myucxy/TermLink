// SPDX-License-Identifier: GPL-3.0-only
using System.Security.Cryptography;
using System.Text.Json;
using System.Text.RegularExpressions;
using TermLink.Platform;

namespace TermLink.Platform.MacOS;

internal static class MacGitHubReleaseUpdateProtocol
{
    internal const string Repository = "myucxy/TermLink";
    internal const string ApiBaseUrl = "https://api.github.com";
    internal const string MacOSSignerSha1 = "61f328ff9b12224607aac227cf76c115abe924be";
    internal const string MacOSSignerSha256 = "c472d20f36cc7968066e00a6a21f6d2170d47f5e46da3e8664121eb10494e81a";
    internal const string MacOSBundleId = "dev.termlink.desktop";
    internal const string ManifestName = "artifact-manifest.json";
    internal const string MetadataName = "github-release.json";
    internal const int MaximumRedirects = 3;
    internal const long MaximumReleaseResponseBytes = 512 * 1024;
    internal const long MaximumMetadataBytes = 2 * 1024 * 1024;
    internal const long MaximumPackageBytes = 2L * 1024 * 1024 * 1024;
    internal static readonly Uri LatestReleaseUri = new($"{ApiBaseUrl}/repos/{Repository}/releases/latest");

    internal sealed record Asset(Uri Url, long Size, string Sha256);
    internal sealed record Release(string Version, string? Target, string? Notes, IReadOnlyDictionary<string, Asset> Assets);
    internal sealed record Manifest(Release Release, long Build, string Revision, string? CoreRevision, IReadOnlySet<string> Types);

    internal static string MacOSRid(string architecture) => architecture switch
    {
        "arm64" => "osx-arm64",
        "x64" => "osx-x64",
        _ => throw new ArgumentException("Unsupported macOS architecture.", nameof(architecture)),
    };

    internal static string MacOSZipFileName(string version, long build, string rid)
    {
        ValidateVersion(version);
        if (build is < 1 or > ushort.MaxValue)
            throw new InvalidDataException("Invalid GitHub release build.");
        if (rid is not ("osx-arm64" or "osx-x64"))
            throw new InvalidDataException("Invalid macOS release architecture.");
        return $"TermLink-macOS-{version}-{build}-{rid}.zip";
    }

    internal static string MacOSVerificationFileName(string rid) =>
        rid is "osx-arm64" or "osx-x64"
            ? $"macos-{rid}-verification.json"
            : throw new InvalidDataException("Invalid macOS release architecture.");

    internal static void ValidateVersion(string version)
    {
        if (!Version.TryParse(version, out var parsed) || parsed.Build < 0 || parsed.Revision >= 0 ||
            parsed.Major > ushort.MaxValue || parsed.Minor > ushort.MaxValue || parsed.Build > ushort.MaxValue ||
            parsed.ToString() != version)
            throw new InvalidDataException("Invalid GitHub release version.");
    }

    internal static Uri ValidateAssetUrl(string url, string version, string filename)
    {
        ValidateVersion(version);
        if (string.IsNullOrEmpty(filename) || filename is "." or ".." ||
            filename.Any(c => !char.IsAsciiLetterOrDigit(c) && c is not ('.' or '_' or '-')))
            throw new InvalidDataException("Invalid GitHub asset name.");
        var path = $"/{Repository}/releases/download/v{version}/{filename}";
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) ||
            !(url.Equals("https://github.com" + path, StringComparison.Ordinal) ||
              url.Equals("https://github.com:443" + path, StringComparison.Ordinal)))
            throw new InvalidDataException("Unexpected GitHub release asset URL.");
        return uri;
    }

    internal static Uri ValidateTarget(Uri uri, bool allowApi = false)
    {
        if (uri == null || !uri.IsAbsoluteUri || uri.Scheme != Uri.UriSchemeHttps ||
            !uri.IsDefaultPort || uri.UserInfo.Length != 0 || uri.Fragment.Length != 0 ||
            uri.OriginalString.Contains('\\') || uri.GetLeftPart(UriPartial.Authority).Contains('@') ||
            !(uri.Host is "github.com" or "release-assets.githubusercontent.com" or "objects.githubusercontent.com" ||
              (allowApi && uri.Host == "api.github.com")))
            throw new InvalidDataException("Invalid GitHub release download target.");
        return uri;
    }

    internal static Uri ResolveRedirect(Uri current, Uri? location, int redirects, bool allowApi = false)
    {
        if (redirects >= MaximumRedirects || location == null || string.IsNullOrWhiteSpace(location.OriginalString) ||
            !Uri.TryCreate(current, location, out var next))
            throw new InvalidDataException("Invalid or excessive GitHub release redirects.");
        return ValidateTarget(next, allowApi);
    }

    internal static Release ParseRelease(ReadOnlyMemory<byte> json)
    {
        using var document = ParseDocument(json);
        var root = document.RootElement;
        var tag = Text(root, "tag_name");
        if (!tag.StartsWith('v') || Field(root, "draft").ValueKind != JsonValueKind.False ||
            Field(root, "prerelease").ValueKind != JsonValueKind.False)
            throw new InvalidDataException("Expected a published stable GitHub release.");
        var version = tag[1..];
        ValidateVersion(version);

        var assets = new Dictionary<string, Asset>(StringComparer.Ordinal);
        foreach (var row in Rows(root, "assets"))
        {
            var name = Text(row, "name");
            var url = ValidateAssetUrl(Text(row, "browser_download_url"), version, name);
            var digest = Text(row, "digest");
            var size = Number(row, "size");
            if (Text(row, "state") != "uploaded" || size <= 0 ||
                !digest.StartsWith("sha256:", StringComparison.Ordinal) || !IsHex(digest[7..], 64) ||
                !assets.TryAdd(name, new Asset(url, size, digest[7..].ToLowerInvariant())))
                throw new InvalidDataException("Invalid or duplicate GitHub release asset.");
        }
        if (!assets.ContainsKey(ManifestName) || !assets.ContainsKey(MetadataName))
            throw new InvalidDataException("GitHub release manifests are missing.");
        var notes = root.TryGetProperty("body", out var body) && body.ValueKind == JsonValueKind.String
            ? body.GetString()?.Trim()
            : null;
        if (notes is { Length: > 32 * 1024 } || (notes is not null && notes.Contains('\0')))
            throw new InvalidDataException("GitHub release notes are invalid.");
        return new Release(version, root.TryGetProperty("target_commitish", out _) ? Text(root, "target_commitish") : null,
            string.IsNullOrEmpty(notes) ? null : notes, assets);
    }

    internal static Manifest ParseManifest(Release release, ReadOnlyMemory<byte> bytes)
    {
        using var document = VerifyDocument(release.Assets[ManifestName], bytes);
        var manifest = document.RootElement;
        var version = release.Version;
        var build = Number(manifest, "build_number");
        if (build is < 1 or > ushort.MaxValue)
            throw new InvalidDataException("Invalid GitHub release build.");
        var revision = Text(manifest, "source_revision");
        var core = manifest.TryGetProperty("core_revision", out _) ? Text(manifest, "core_revision") : null;
        if (Number(manifest, "schema_version") != 1 || Text(manifest, "release_mode") != "production" ||
            Text(manifest, "version") != version || !IsHex(revision, 40) ||
            (release.Target != null && release.Target != revision) || (core != null && !IsHex(core, 40)))
            throw new InvalidDataException("Inconsistent GitHub artifact manifest identity.");

        var types = new HashSet<string>(StringComparer.Ordinal);
        var paths = new HashSet<string>(StringComparer.Ordinal);
        foreach (var row in Rows(manifest, "artifacts"))
        {
            var type = Text(row, "type");
            var platform = Text(row, "platform");
            var name = (type, platform) switch
            {
                ("setup", "windows-x64") => $"TermLink-Setup-{version}.{build}-x64.exe",
                ("apk", "android") => $"TermLink-Android-{version}-{build}.apk",
                ("macos-zip", "macos") when Text(row, "rid") is "osx-arm64" or "osx-x64" =>
                    MacOSZipFileName(version, build, Text(row, "rid")),
                _ => throw new InvalidDataException("Invalid GitHub client artifact type.")
            };
            if (!paths.Add(name) || Text(row, "path") != $"artifacts/release/{version}-{build}/{name}" ||
                Text(row, "version") != version)
                throw new InvalidDataException("Invalid GitHub client artifact path or version.");
            MatchAsset(release, row, name);
            types.Add(type);
        }
        if (types.Count == 0)
            throw new InvalidDataException("GitHub artifact manifest has no artifacts.");
        return new Manifest(release, build, revision, core, types);
    }

    internal static async ValueTask<(DesktopUpdateStatus Status, UpdatePackage? Package)> ParseUpdateAsync(
        Manifest manifest,
        ReadOnlyMemory<byte> metadataBytes,
        Func<Asset, CancellationToken, ValueTask<byte[]>> fetchAssetAsync,
        MacUpdateOptions options,
        CancellationToken token)
    {
        var (release, build, revision, core, types) = manifest;
        var version = release.Version;
        using var document = VerifyDocument(release.Assets[MetadataName], metadataBytes);
        var metadata = document.RootElement;
        if (Number(metadata, "schema_version") != 1 || Text(metadata, "version") != version ||
            Number(metadata, "build_number") != build || Text(metadata, "source_revision") != revision ||
            (metadata.TryGetProperty("core_revision", out _) ? Text(metadata, "core_revision") : null) != core ||
            (metadata.TryGetProperty("release_mode", out _) && Text(metadata, "release_mode") != "production"))
            throw new InvalidDataException("Inconsistent GitHub release identity.");

        var files = new HashSet<string>(StringComparer.Ordinal);
        foreach (var row in Rows(metadata, "files"))
        {
            var name = Text(row, "name");
            if (name == MetadataName || !files.Add(name))
                throw new InvalidDataException("Invalid GitHub release file inventory.");
            MatchAsset(release, row, name);
        }
        if (files.Count != release.Assets.Count - 1)
            throw new InvalidDataException("GitHub release file inventory is incomplete.");

        if (metadata.TryGetProperty("artifact_types", out _))
        {
            var declared = new HashSet<string>(StringComparer.Ordinal);
            foreach (var item in Rows(metadata, "artifact_types"))
                if (item.ValueKind != JsonValueKind.String || !declared.Add(item.GetString()!))
                    throw new InvalidDataException("Invalid GitHub artifact declaration.");
            if (!types.SetEquals(declared))
                throw new InvalidDataException("GitHub release artifact types disagree.");
        }

        if (!metadata.TryGetProperty("macos", out var macosFlag) || macosFlag.ValueKind == JsonValueKind.False)
        {
            return (new DesktopUpdateStatus(DesktopUpdateDecision.NoUpdate, null, null, null, "current"), null);
        }
        if (macosFlag.ValueKind != JsonValueKind.True)
            throw new InvalidDataException("Invalid GitHub macOS release flag.");

        var metadataBundleId = Text(metadata, "macos_bundle_id");
        var metadataSignerSha256 = Text(metadata, "macos_signer_sha256").ToLowerInvariant();
        var metadataSignerSha1 = Text(metadata, "macos_signer_sha1").ToLowerInvariant();
        if (!string.Equals(metadataBundleId, options.BundleIdentifier, StringComparison.Ordinal) ||
            !string.Equals(metadataSignerSha256, options.TrustedSignerSha256, StringComparison.OrdinalIgnoreCase) ||
            !string.Equals(metadataSignerSha1, MacOSSignerSha1, StringComparison.OrdinalIgnoreCase))
            throw new CryptographicException("GitHub macOS release publisher differs from the installed application's publisher.");

        var rid = MacOSRid(options.Architecture);
        var zipName = MacOSZipFileName(version, build, rid);
        var verName = MacOSVerificationFileName(rid);
        if (!release.Assets.TryGetValue(zipName, out var zipAsset) ||
            !release.Assets.TryGetValue(verName, out var verAsset))
            throw new InvalidDataException("GitHub macOS release asset or verification metadata is missing.");
        if (zipAsset.Size <= 0 || zipAsset.Size > MaximumPackageBytes)
            throw new InvalidDataException("GitHub macOS package exceeds the update size limit.");
        if (verAsset.Size <= 0 || verAsset.Size > MaximumMetadataBytes)
            throw new InvalidDataException("GitHub macOS verification metadata exceeds the size limit.");

        var verBytes = await fetchAssetAsync(verAsset, token).ConfigureAwait(false);
        using var verDoc = VerifyDocument(verAsset, verBytes);
        var ver = verDoc.RootElement;
        if (Number(ver, "schema_version") != 1 ||
            Field(ver, "verified").ValueKind != JsonValueKind.True ||
            Text(ver, "rid") != rid ||
            Text(ver, "bundle_id") != options.BundleIdentifier ||
            Text(ver, "source_revision") != revision ||
            (core != null && Text(ver, "core_revision") != core) ||
            Text(ver, "version") != version ||
            Number(ver, "build_number") != build ||
            Text(ver, "filename") != zipName ||
            Number(ver, "size") != zipAsset.Size ||
            !Text(ver, "sha256").Equals(zipAsset.Sha256, StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("GitHub macOS verification metadata does not match the release.");
        if (!Text(ver, "signer_sha256").Equals(options.TrustedSignerSha256, StringComparison.OrdinalIgnoreCase) ||
            !Text(ver, "signer_sha1").Equals(MacOSSignerSha1, StringComparison.OrdinalIgnoreCase))
            throw new CryptographicException("GitHub macOS verification signer differs from the pinned publisher.");

        var current = build <= options.CurrentBuild;
        var status = new DesktopUpdateStatus(
            current ? DesktopUpdateDecision.NoUpdate : DesktopUpdateDecision.Optional,
            version, build, release.Notes, current ? "current" : null);
        if (current) return (status, null);

        return (status, new UpdatePackage(
            version, build, zipAsset.Url, zipAsset.Size, zipAsset.Sha256,
            options.TrustedSignerSha256.ToLowerInvariant(), "zip"));
    }

    private static void MatchAsset(Release release, JsonElement row, string name)
    {
        if (!release.Assets.TryGetValue(name, out var asset) || asset.Size != Number(row, "size") ||
            !asset.Sha256.Equals(Text(row, "sha256"), StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("GitHub release asset does not match the manifest.");
    }

    private static JsonDocument VerifyDocument(Asset asset, ReadOnlyMemory<byte> bytes)
    {
        if (asset.Size != bytes.Length || !CryptographicOperations.FixedTimeEquals(
                SHA256.HashData(bytes.Span), Convert.FromHexString(asset.Sha256)))
            throw new InvalidDataException("GitHub release manifest size or SHA-256 mismatch.");
        return ParseDocument(bytes);
    }

    private static JsonDocument ParseDocument(ReadOnlyMemory<byte> bytes)
    {
        try
        {
            var document = JsonDocument.Parse(bytes, new JsonDocumentOptions { MaxDepth = 16 });
            try { RejectDuplicateFields(document.RootElement); }
            catch { document.Dispose(); throw; }
            return document;
        }
        catch (JsonException error) { throw new InvalidDataException("Invalid GitHub release JSON.", error); }
    }

    private static void RejectDuplicateFields(JsonElement element)
    {
        if (element.ValueKind == JsonValueKind.Array)
        {
            foreach (var item in element.EnumerateArray()) RejectDuplicateFields(item);
        }
        else if (element.ValueKind == JsonValueKind.Object)
        {
            var names = new HashSet<string>(StringComparer.Ordinal);
            foreach (var field in element.EnumerateObject())
            {
                if (!names.Add(field.Name)) throw new InvalidDataException("Duplicate GitHub release field.");
                RejectDuplicateFields(field.Value);
            }
        }
    }

    internal static bool IsHex(string value, int length) => value.Length == length && value.All(Uri.IsHexDigit);
    private static JsonElement Field(JsonElement row, string key) =>
        row.ValueKind == JsonValueKind.Object && row.TryGetProperty(key, out var field)
            ? field : throw new InvalidDataException($"Missing GitHub release field {key}.");
    private static string Text(JsonElement row, string key) =>
        Field(row, key) is { ValueKind: JsonValueKind.String } field
            ? field.GetString()! : throw new InvalidDataException($"Invalid GitHub release string {key}.");
    private static long Number(JsonElement row, string key) =>
        Field(row, key) is { ValueKind: JsonValueKind.Number } field && field.TryGetInt64(out var number)
            ? number : throw new InvalidDataException($"Invalid GitHub release number {key}.");
    private static JsonElement.ArrayEnumerator Rows(JsonElement row, string key) =>
        Field(row, key) is { ValueKind: JsonValueKind.Array } field
            ? field.EnumerateArray() : throw new InvalidDataException($"Invalid GitHub release array {key}.");
}
