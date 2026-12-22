// SPDX-License-Identifier: GPL-3.0-only
using System.Security.Cryptography;
using System.Text.Json;
using TermLink.UpdateCore;
using static TermLink.Platform.Windows.WindowsDesktopOperations;

namespace TermLink.Platform.Windows;

internal static class GitHubReleaseUpdateProtocol
{
    internal const string ManifestName = "artifact-manifest.json";
    internal const string MetadataName = "github-release.json";

    internal sealed record Asset(Uri Url, long Size, string Sha256);
    internal sealed record Release(string Version, string? Target, string? Notes, IReadOnlyDictionary<string, Asset> Assets);

    internal static Release ParseRelease(ReadOnlyMemory<byte> json)
    {
        using var document = ParseDocument(json);
        var root = document.RootElement;
        var tag = Text(root, "tag_name");
        if (!tag.StartsWith('v') || Field(root, "draft").ValueKind != JsonValueKind.False ||
            Field(root, "prerelease").ValueKind != JsonValueKind.False)
            throw new InvalidDataException("Expected a published stable GitHub release.");
        var version = tag[1..];
        GitHubReleaseDownloadPolicy.ValidateVersion(version);

        var assets = new Dictionary<string, Asset>(StringComparer.Ordinal);
        foreach (var row in Rows(root, "assets"))
        {
            var name = Text(row, "name");
            var url = GitHubReleaseDownloadPolicy.ValidateAssetUrl(Text(row, "browser_download_url"), version, name);
            var digest = Text(row, "digest");
            var size = Number(row, "size");
            if (Text(row, "state") != "uploaded" || size <= 0 ||
                !digest.StartsWith("sha256:", StringComparison.Ordinal) || !IsHex(digest[7..], 64) ||
                !assets.TryAdd(name, new Asset(url, size, digest[7..].ToLowerInvariant())))
                throw new InvalidDataException("Invalid or duplicate GitHub release asset.");
        }
        if (!assets.ContainsKey(ManifestName) || !assets.ContainsKey(MetadataName))
            throw new InvalidDataException("GitHub release manifests are missing.");
        return new Release(version, root.TryGetProperty("target_commitish", out _) ? Text(root, "target_commitish") : null,
            root.TryGetProperty("body", out var body) && body.ValueKind == JsonValueKind.String ? body.GetString() : null, assets);
    }

    internal sealed record Manifest(Release Release, long Build, string Revision, string? CoreRevision,
        IReadOnlySet<string> Types);

    // Validate the first response before making another request. A later transport error
    // must never turn a rejected manifest into an AppShip fallback.
    internal static Manifest ParseManifest(Release release, ReadOnlyMemory<byte> bytes)
    {
        using var document = VerifyDocument(release.Assets[ManifestName], bytes);
        var manifest = document.RootElement;
        var version = release.Version;
        var build = Number(manifest, "build_number");
        var setupName = GitHubReleaseDownloadPolicy.SetupFileName(version, build);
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
                ("setup", "windows-x64") => setupName,
                ("apk", "android") => $"TermLink-Android-{version}-{build}.apk",
                ("macos-zip", "macos") when Text(row, "rid") is "osx-arm64" or "osx-x64" =>
                    $"TermLink-macOS-{version}-{build}-{Text(row, "rid")}.zip",
                _ => throw new InvalidDataException("Invalid GitHub client artifact type.")
            };
            if (!paths.Add(name) || Text(row, "path") != $"artifacts/release/{version}-{build}/{name}" ||
                Text(row, "version") != version)
                throw new InvalidDataException("Invalid GitHub client artifact path or version.");
            MatchAsset(release, row, name);
            types.Add(type);
        }
        if (types.Count == 0 || release.Assets.Keys.Any(name => name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) &&
            !paths.Contains(name)))
            throw new InvalidDataException("GitHub Windows artifact inventory is inconsistent.");

        if (types.Contains("setup") && release.Assets[setupName].Size > MaximumUpdateArtifactBytes)
            throw new InvalidDataException("GitHub Setup exceeds the update size limit.");
        return new Manifest(release, build, revision, core, types);
    }

    // Null denotes a validated release for another platform. NoUpdate is authoritative.
    internal static UpdateCandidate? ParseUpdate(Manifest manifest, ReadOnlyMemory<byte> bytes, long currentBuild)
    {
        var (release, build, revision, core, types) = manifest;
        var version = release.Version;
        using var document = VerifyDocument(release.Assets[MetadataName], bytes);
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

        // Earlier releases did not carry artifact_types. When present it must match the manifest exactly.
        if (metadata.TryGetProperty("artifact_types", out _))
        {
            var declared = new HashSet<string>(StringComparer.Ordinal);
            foreach (var item in Rows(metadata, "artifact_types"))
                if (item.ValueKind != JsonValueKind.String || !declared.Add(item.GetString()!))
                    throw new InvalidDataException("Invalid GitHub artifact declaration.");
            if (!types.SetEquals(declared))
                throw new InvalidDataException("GitHub release artifact types disagree.");
        }
        if (!types.Contains("setup")) return null;

        var setup = release.Assets[GitHubReleaseDownloadPolicy.SetupFileName(version, build)];
        var signer = Text(Field(metadata, "signers"), "windows_signer_sha1");
        GitHubReleaseDownloadPolicy.ValidateSigner(signer);
        var current = build <= currentBuild;
        var status = new DesktopUpdateStatus(current ? DesktopUpdateDecision.NoUpdate : DesktopUpdateDecision.Optional,
            version, build, release.Notes, current ? "current" : null);
        return current
            ? new UpdateCandidate(status) { Source = UpdateSource.GitHub }
            : new UpdateCandidate(status, setup.Url.AbsoluteUri, setup.Size, setup.Sha256,
                GitHubReleaseDownloadPolicy.WindowsSignerSha1) { Source = UpdateSource.GitHub };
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

    private static bool IsHex(string value, int length) => value.Length == length && value.All(Uri.IsHexDigit);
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
