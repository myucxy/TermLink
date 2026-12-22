// SPDX-License-Identifier: GPL-3.0-only
using System.Net;
using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Nodes;
using TermLink.Platform.Windows;
using static TermLink.Platform.Windows.WindowsDesktopOperations;

internal sealed class GitHubUpdateFixture : HttpMessageHandler
{
    private const string Version = "0.3.9";
    private const int Build = 139;
    private const string Commit = "1234567890abcdef1234567890abcdef12345678";
    private const string Prefix = "https://github.com/myucxy/TermLink/releases/download/v0.3.9/";
    internal const string Setup = "TermLink-Setup-0.3.9.139-x64.exe";
    private const string Apk = "TermLink-Android-0.3.9-139.apk";
    private const string ManifestName = "artifact-manifest.json";
    private const string MetadataName = "github-release.json";

    internal JsonNode Manifest { get; }
    internal JsonNode Metadata { get; }
    internal Action<JsonNode>? EditRelease { get; set; }
    internal Func<Uri, HttpResponseMessage?>? Intercept { get; set; }
    internal List<Uri> Requests { get; } = new();
    private readonly Dictionary<string, byte[]> assets = new() { [Apk] = [1, 2, 3] };

    internal GitHubUpdateFixture(bool windows = true)
    {
        if (windows) assets.Add(Setup, [4, 5, 6, 7]);
        Manifest = JsonSerializer.SerializeToNode(new
        {
            schema_version = 1, release_mode = "production", version = Version, build_number = Build,
            source_revision = Commit, core_revision = new string('c', 40),
            artifacts = assets.Select(pair => new
            {
                path = $"artifacts/release/{Version}-{Build}/{pair.Key}",
                type = pair.Key == Apk ? "apk" : "setup", platform = pair.Key == Apk ? "android" : "windows-x64",
                version = Version, size = pair.Value.Length, sha256 = Hash(pair.Value)
            })
        })!;
        Metadata = JsonSerializer.SerializeToNode(new
        {
            schema_version = 1, version = Version, build_number = Build, source_revision = Commit,
            core_revision = new string('c', 40), artifact_types = windows ? new[] { "apk", "setup" } : ["apk"],
            signers = new { windows_signer_sha1 = "91AE60BC06D866628B8EB2C62F32BDE9DAB56466" },
            files = assets.Select(pair => new { name = pair.Key, size = pair.Value.Length, sha256 = Hash(pair.Value) })
        })!;
    }

    internal async Task<UpdateCandidate> FetchAsync(long current = Build - 1, string? appShip = null,
        string slug = "termlink-win64", string channel = "stable", CancellationToken token = default)
    {
        using var client = new HttpClient(this, disposeHandler: false);
        return await WindowsDesktopOperations.FetchFromSourcesAsync(client, appShip, slug, channel, current, token);
    }

    private static string Hash(byte[] bytes) => Convert.ToHexString(SHA256.HashData(bytes)).ToLowerInvariant();

    private byte[] Publish()
    {
        // Recompute outer digests after changing a manifest, so semantic tests reach the inner checks.
        var manifest = JsonSerializer.SerializeToUtf8Bytes(Manifest);
        assets[ManifestName] = manifest;
        Metadata["files"]!.AsArray().Add(new { name = ManifestName, size = manifest.Length, sha256 = Hash(manifest) });
        assets[MetadataName] = JsonSerializer.SerializeToUtf8Bytes(Metadata);
        var release = JsonSerializer.SerializeToNode(new
        {
            tag_name = "v" + Version, draft = false, prerelease = false, target_commitish = Commit, body = "fixture notes",
            assets = assets.Select(pair => new
            {
                name = pair.Key, state = "uploaded", size = pair.Value.Length, digest = "sha256:" + Hash(pair.Value),
                browser_download_url = Prefix + pair.Key
            })
        })!;
        EditRelease?.Invoke(release);
        return JsonSerializer.SerializeToUtf8Bytes(release);
    }

    protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken token)
    {
        token.ThrowIfCancellationRequested();
        var url = request.RequestUri!;
        Requests.Add(url);
        if (Intercept?.Invoke(url) is { } intercepted) return Task.FromResult(intercepted);
        if (url.AbsolutePath.Contains("/api/v1/apps/", StringComparison.Ordinal))
            return Task.FromResult(new HttpResponseMessage { Content = new StringContent("""{"status":"current"}""") });
        if (request.Headers.UserAgent.Count == 0) throw new InvalidOperationException("Missing GitHub User-Agent.");
        byte[] data = url.AbsoluteUri switch
        {
            "https://api.github.com/repos/myucxy/TermLink/releases/latest" => Publish(),
            Prefix + ManifestName => assets[ManifestName],
            Prefix + MetadataName => assets[MetadataName],
            _ => throw new InvalidOperationException("Unexpected request: " + url)
        };
        return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) { Content = new ByteArrayContent(data) });
    }
}
