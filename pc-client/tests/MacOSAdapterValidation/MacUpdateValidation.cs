// SPDX-License-Identifier: GPL-3.0-only
using System.IO.Compression;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using TermLink.Platform;
using TermLink.Platform.MacOS;

internal static class MacUpdateValidation
{
    private const string Version = "0.4.2";
    private const int Build = 152;
    private const string Commit = "1234567890abcdef1234567890abcdef12345678";
    private const string CoreCommit = "fedcba9876543210fedcba9876543210fedcba98";
    private const string SignerSha1 = "61f328ff9b12224607aac227cf76c115abe924be";
    private const string SignerSha256 = "c472d20f36cc7968066e00a6a21f6d2170d47f5e46da3e8664121eb10494e81a";
    private const string BundleId = "dev.termlink.desktop";
    private static readonly byte[] Payload = CreateFixtureZip("TermLink.app/Contents/Info.plist");
    private static readonly string Digest = Convert.ToHexString(SHA256.HashData(Payload)).ToLowerInvariant();

    private static byte[] CreateFixtureZip(params string[] entries)
    {
        using var stream = new MemoryStream();
        using (var archive = new ZipArchive(stream, ZipArchiveMode.Create, leaveOpen: true))
        {
            foreach (var name in entries)
            {
                var entry = archive.CreateEntry(name);
                using var writer = new StreamWriter(entry.Open(), Encoding.UTF8);
                writer.Write("fixture");
            }
        }
        return stream.ToArray();
    }
    private static readonly byte[] FixtureCertBytes = Encoding.UTF8.GetBytes("pinned-fixture-certificate-der");
    private static readonly string FixtureCertSha256 = Convert.ToHexString(SHA256.HashData(FixtureCertBytes)).ToLowerInvariant();
    private static readonly string Prefix = $"https://github.com/myucxy/TermLink/releases/download/v{Version}/";
    private static readonly string ZipName = $"TermLink-macOS-{Version}-{Build}-osx-arm64.zip";
    private static readonly string VerName = "macos-osx-arm64-verification.json";

    public static async Task RunAsync()
    {
        if (MacPlatformOptions.IsDevelopmentBuild)
            Require(MacUpdateOptions.CreateDefault() is null, "A DEV build enabled the production update trust anchor.");
        await ValidateConfigurationAndManifestAsync();
        await ValidateChecksAndConfirmationsAsync();
        await ValidateDownloadIntegrityAsync();
        await ValidateInstallLifecycleAsync();
        await ValidateCurrentApplicationTrustAsync();
        if (OperatingSystem.IsMacOS()) await ValidatePackageInstallerAsync();
        else Console.WriteLine("NOT APPLICABLE Mac package installer OS guard (macOS only)");
        Console.WriteLine("PASS offline Mac GitHub Releases updates: manifest, confirmations, integrity/cache/cancel, pinned signer trust, install lifecycle and recovery");
    }

    private static async Task ValidateConfigurationAndManifestAsync()
    {
        using (var fixture = new Fixture())
        {
            var invalidOptions = new (MacUpdateOptions Options, Type Error)[]
            {
                (fixture.Options with { Architecture = "arm32" }, typeof(ArgumentException)),
                (fixture.Options with { CurrentBuild = 0 }, typeof(ArgumentException)),
                (fixture.Options with { CurrentBuild = 65536 }, typeof(ArgumentException)),
                (fixture.Options with { TrustedSignerSha256 = "not-a-sha256" }, typeof(CryptographicException)),
                (fixture.Options with { BundleIdentifier = "" }, typeof(ArgumentException)),
                (fixture.Options with { ApplicationBundlePath = "relative/TermLink.app" }, typeof(ArgumentException)),
            };
            foreach (var (options, error) in invalidOptions)
                await RejectedAsync(() => Task.Run(() => fixture.CreateService(options)), error, "invalid local update configuration");
            Require(fixture.Http.Requests.Count == 0, "Invalid configuration made an HTTP request.");
        }

        var invalidReleases = new (string Name, Action<Fixture> Corrupt, Type Error)[]
        {
            ("draft release", f => f.Http.EditRelease = r => r["draft"] = true, typeof(InvalidDataException)),
            ("prerelease", f => f.Http.EditRelease = r => r["prerelease"] = true, typeof(InvalidDataException)),
            ("bad tag", f => f.Http.EditRelease = r => r["tag_name"] = "v0.4.2-beta", typeof(InvalidDataException)),
            ("non-canonical asset url", f => f.Http.EditRelease = r => r["assets"]![0]!["browser_download_url"] = "https://other.invalid/file", typeof(InvalidDataException)),
            ("dev manifest", f => f.Http.EditManifest = m => m["release_mode"] = "development", typeof(InvalidDataException)),
            ("wrong signer sha256", f => f.Http.EditMetadata = m => m["macos_signer_sha256"] = new string('0', 64), typeof(CryptographicException)),
            ("wrong signer sha1", f => f.Http.EditMetadata = m => m["macos_signer_sha1"] = new string('0', 40), typeof(CryptographicException)),
            ("wrong bundle id", f => f.Http.EditMetadata = m => m["macos_bundle_id"] = "dev.termlink.other", typeof(CryptographicException)),
            ("unverified macos json", f => f.Http.EditVerification = v => v["verified"] = false, typeof(InvalidDataException)),
            ("wrong verification signer", f => f.Http.EditVerification = v => v["signer_sha256"] = new string('0', 64), typeof(CryptographicException)),
            ("wrong verification sha", f => f.Http.EditVerification = v => v["sha256"] = new string('f', 64), typeof(InvalidDataException)),
            ("notes bound", f => f.Http.EditRelease = r => r["body"] = new string('x', 32769), typeof(InvalidDataException)),
        };
        foreach (var (name, corrupt, error) in invalidReleases)
        {
            using var fixture = new Fixture();
            corrupt(fixture);
            await RejectedAsync(() => fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None).AsTask(), error, name);
            Require(fixture.Http.Downloads == 0 && fixture.Installer.Verifications == 0 && fixture.Prepared == 0,
                "Rejected release reached download or installation: " + name);
        }

        using (var fixture = new Fixture())
        {
            fixture.Http.RawLatest = "{";
            await RejectedAsync(() => fixture.Service.CheckAsync(false, null, null, CancellationToken.None).AsTask(),
                typeof(InvalidDataException), "malformed JSON");
        }
        using (var fixture = new Fixture())
        {
            fixture.Http.RawLatest = new string('x', 512 * 1024 + 1);
            await RejectedAsync(() => fixture.Service.CheckAsync(false, null, null, CancellationToken.None).AsTask(),
                typeof(InvalidDataException), "release response bound");
        }
        using (var fixture = new Fixture())
        {
            fixture.Http.LatestRedirect = new Uri("https://outside.invalid/latest");
            await RejectedAsync(() => fixture.Service.CheckAsync(false, null, null, CancellationToken.None).AsTask(),
                typeof(InvalidDataException), "untrusted latest redirect");
            Require(fixture.Http.Requests.Count == 1, "An untrusted redirect was followed.");
        }
        using (var fixture = new Fixture())
        {
            fixture.Http.DownloadRedirect = new Uri("http://objects.githubusercontent.com/update.zip");
            await RejectedAsync(() => fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None).AsTask(),
                typeof(InvalidDataException), "download HTTPS downgrade");
            Require(fixture.Http.Requests.All(uri => uri.Scheme == "https"), "An HTTP download redirect was followed.");
        }
    }

    private static async Task ValidateChecksAndConfirmationsAsync()
    {
        using (var fixture = new Fixture(currentBuild: Build))
        {
            var status = await fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None);
            Require(status.Decision == DesktopUpdateDecision.NoUpdate && fixture.Confirmations.Count == 0 && fixture.Http.Downloads == 0,
                "A current release downloaded or prompted for an installation.");
        }
        using (var fixture = new Fixture())
        {
            fixture.Http.EditMetadata = m => m["macos"] = false;
            var status = await fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None);
            Require(status.Decision == DesktopUpdateDecision.NoUpdate && fixture.Http.Downloads == 0,
                "A release without macOS packages prompted for installation.");
        }
        using (var fixture = new Fixture())
        {
            fixture.Http.LatestStatus = HttpStatusCode.NotFound;
            var status = await fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None);
            Require(status.Decision == DesktopUpdateDecision.NoUpdate && fixture.Http.Downloads == 0,
                "A 404 from GitHub Releases was treated as an update.");
        }
        using (var fixture = new Fixture())
        {
            var status = await fixture.Service.CheckAsync(false, (_, _) => throw new InvalidOperationException("Check-only prompted"), null, CancellationToken.None);
            Require(status is { Decision: DesktopUpdateDecision.Optional, VersionName: Version, BuildNumber: Build, ReadyToInstall: false, ApplicationRestartRequired: false } &&
                fixture.Http.Downloads == 0 && fixture.Installer.Verifications == 0 && fixture.Prepared == 0,
                "A check-only request downloaded or prepared an update.");
            Require(fixture.Events[0] == "current" &&
                fixture.Http.Requests[0].AbsoluteUri == "https://api.github.com/repos/myucxy/TermLink/releases/latest",
                "The installed trust anchor was not checked before querying GitHub Releases.");
            await fixture.Service.CheckAsync(true, null, null, CancellationToken.None);
            Require(fixture.Http.Downloads == 0, "Installation without an approval callback downloaded a package.");
        }
        using (var fixture = new Fixture())
        {
            fixture.Answers.Enqueue(false);
            var status = await fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None);
            Require(!status.ReadyToInstall && fixture.Confirmations.Count == 1 && fixture.Http.Downloads == 0 && fixture.Prepared == 0,
                "Canceling the download approval caused a download or stopped the Agent.");
        }
        using (var fixture = new Fixture())
        {
            fixture.Answers.Enqueue(true);
            fixture.Answers.Enqueue(false);
            var progress = new RecordedProgress();
            var status = await fixture.Service.CheckAsync(true, fixture.Approve, progress, CancellationToken.None);
            Require(status is { ReadyToInstall: true, UsesSystemInstaller: true, ApplicationRestartRequired: false } &&
                fixture.Confirmations.Count == 2 && !fixture.Confirmations[0].ReadyToInstall && fixture.Confirmations[1].ReadyToInstall &&
                fixture.Installer.Verifications == 1 && fixture.Prepared == 0 && fixture.Installer.Launches == 0,
                "Canceling the install approval did not retain a verified package without stopping the Agent.");
            Require(progress.Values.Any(value => value.BytesReceived == Payload.Length && value.Verifying) &&
                progress.Values.All(value => !value.Installing), "Download progress advertised installation before its approval.");
            fixture.Answers.Enqueue(true);
            fixture.Answers.Enqueue(false);
            await fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None);
            Require(fixture.Http.Downloads == 1 && fixture.Installer.Verifications == 2, "A valid cached package was downloaded again or used without reverification.");
            await File.WriteAllTextAsync(fixture.CachedPackage, "corrupt cache");
            fixture.Answers.Enqueue(true);
            fixture.Answers.Enqueue(false);
            await fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None);
            Require(fixture.Http.Downloads == 2 && fixture.Installer.Verifications == 4 &&
                (await File.ReadAllBytesAsync(fixture.CachedPackage)).SequenceEqual(Payload), "A corrupt cached package was not discarded and downloaded again.");
            fixture.RequireNoTemporaryFiles();
        }
    }

    private static async Task ValidateDownloadIntegrityAsync()
    {
        var changed = Payload.ToArray();
        changed[0] ^= 1;
        var cases = new (string Name, Func<HttpContent> Content, Type Error)[]
        {
            ("SHA mismatch", () => new ByteArrayContent(changed), typeof(CryptographicException)),
            ("Content-Length mismatch", () => new ByteArrayContent([.. Payload, 0]), typeof(InvalidDataException)),
            ("truncated body", () => StreamingContent(Payload[..^1]), typeof(CryptographicException)),
            ("oversized body", () => StreamingContent([.. Payload, 0]), typeof(InvalidDataException)),
        };
        foreach (var (name, content, error) in cases)
        {
            using var fixture = new Fixture();
            fixture.Http.DownloadContent = content;
            await RejectedAsync(() => fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None).AsTask(), error, name);
            fixture.RequireNoTemporaryFiles();
            Require(!File.Exists(fixture.CachedPackage) && fixture.Installer.Verifications == 0 && fixture.Prepared == 0,
                "An invalid download reached signature verification or installation: " + name);
        }
        using (var fixture = new Fixture())
        {
            using var cancellation = new CancellationTokenSource();
            var stream = new BlockingReadStream();
            fixture.Http.DownloadContent = () => new StreamContent(stream);
            var progress = new RecordedProgress(value => { if (value.BytesReceived > 0) cancellation.Cancel(); });
            await RejectedAsync(() => fixture.Service.CheckAsync(true, fixture.Approve, progress, cancellation.Token).AsTask(),
                typeof(OperationCanceledException), "download cancellation");
            Require(stream.Started && fixture.Installer.Verifications == 0 && fixture.Prepared == 0 && !File.Exists(fixture.CachedPackage),
                "Canceled download proceeded to verification or installation.");
            fixture.RequireNoTemporaryFiles();
        }
    }

    private static async Task ValidateInstallLifecycleAsync()
    {
        using (var fixture = new Fixture())
        {
            fixture.CurrentFailure = new CryptographicException("untrusted installed application");
            await RejectedAsync(() => fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None).AsTask(),
                typeof(CryptographicException), "current application trust");
            Require(fixture.Http.Requests.Count == 0 && fixture.Prepared == 0, "An untrusted installed application queried or installed updates.");
        }
        foreach (var verification in new[] { 1, 2 })
        {
            using var fixture = new Fixture();
            fixture.Installer.RejectVerification = verification;
            await RejectedAsync(() => fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None).AsTask(),
                typeof(CryptographicException), "package signature rejection " + verification);
            Require(fixture.Prepared == 0 && fixture.Recovered == 0 && fixture.Installer.Launches == 0,
                "A signature rejected before/after final approval stopped the Agent.");
            fixture.RequireNoTemporaryFiles();
        }
        using (var fixture = new Fixture())
        {
            var status = await fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None);
            Require(status.ApplicationRestartRequired && !status.ReadyToInstall && fixture.Prepared == 1 && fixture.Installer.Launches == 1 && fixture.Recovered == 0,
                "Successful installation did not request exactly one application restart.");
            Require(fixture.Events.IndexOf("verify:2") < fixture.Events.IndexOf("prepare") &&
                fixture.Events.IndexOf("prepare") < fixture.Events.IndexOf("launch"), "Agent stop, final verification and installer launch were ordered incorrectly.");
        }
        foreach (var reason in new[] { "UPDATE_INSTALLER_FAILED", "UPDATE_INSTALLER_CANCELLED" })
        {
            using var fixture = new Fixture();
            fixture.Installer.LaunchFailure = new InvalidOperationException(reason);
            var failure = await RejectedAsync(() => fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None).AsTask(),
                typeof(InvalidOperationException), reason);
            Require(failure.Message == reason && fixture.Prepared == 1 && fixture.Recovered == 1 && fixture.Installer.Launches == 1 &&
                fixture.Events.IndexOf("launch") < fixture.Events.IndexOf("recover"), "Failed/canceled system installation did not restore the Agent.");
        }
        using (var fixture = new Fixture())
        {
            fixture.PrepareFailure = new IOException("Agent stopped, preparation then failed");
            await RejectedAsync(() => fixture.Service.CheckAsync(true, fixture.Approve, null, CancellationToken.None).AsTask(),
                typeof(IOException), "partial preparation");
            Require(fixture.Prepared == 1 && fixture.Recovered == 1 && fixture.Installer.Launches == 0,
                "Partially failed preparation left the Agent stopped or launched an installer.");
        }
    }

    private static async Task ValidateCurrentApplicationTrustAsync()
    {
        using var fixture = new Fixture();
        var options = fixture.Options with { TrustedSignerSha256 = FixtureCertSha256 };
        var runner = new FixtureRunner();
        await MacUpdateTrustBridge.VerifyCurrentAsync(runner, options, CancellationToken.None);
        Require(runner.Calls.All(call => call.Executable != "/usr/bin/osascript") &&
            runner.Calls.Any(call => call.Executable == "/usr/bin/plutil" && call.Arguments[1] == "CFBundleIdentifier"),
            "Checking the installed publisher skipped the production bundle identifier or invoked installation.");
        foreach (var fault in new[] { "application-signature", "application-cert-extract", "application-cert-mismatch", "application-id" })
        {
            runner = new FixtureRunner { Fault = fault };
            await RejectedAsync(() => MacUpdateTrustBridge.VerifyCurrentAsync(runner, options, CancellationToken.None).AsTask(),
                typeof(CryptographicException), fault);
        }
    }

    private static async Task ValidatePackageInstallerAsync()
    {
        using var fixture = new Fixture();
        var path = Path.Combine(fixture.Root, "update ' $HOME `id` \"quoted\" \\name.zip");
        await File.WriteAllBytesAsync(path, Payload);
        var package = new UpdatePackage(Version, Build, new(Prefix + ZipName), Payload.Length, Digest, FixtureCertSha256, "zip");
        foreach (var fault in new[] { "ditto-fail", "application-signature", "application-cert-mismatch", "application-id", "installed-version", "installed-build" })
        {
            var runner = new FixtureRunner { Fault = fault };
            var installer = new MacPackageUpdateInstaller(fixture.Root, runner, FixtureCertSha256, fixture.Options.ApplicationBundlePath, BundleId);
            await RejectedAsync(() => installer.VerifyAndStageAsync(package, path, CancellationToken.None).AsTask(), typeof(CryptographicException), fault);
            Require(runner.Calls.All(call => call.Executable != "/usr/bin/osascript"), "Rejected archive invoked the privileged installer.");
        }
        var metadataCases = new (UpdatePackage Package, Type Error)[]
        {
            (package with { SignatureIdentity = new string('0', 64) }, typeof(CryptographicException)),
            (package with { PackageKind = "pkg" }, typeof(InvalidDataException)),
            (package with { BuildNumber = 0 }, typeof(InvalidDataException)),
            (package with { Sha256 = "invalid" }, typeof(InvalidDataException)),
            (package with { Size = Payload.Length + 1 }, typeof(CryptographicException)),
            (package with { Sha256 = new string('0', 64) }, typeof(CryptographicException)),
        };
        foreach (var (invalid, error) in metadataCases)
        {
            var runner = new FixtureRunner();
            await RejectedAsync(() => new MacPackageUpdateInstaller(fixture.Root, runner, FixtureCertSha256)
                .VerifyAndStageAsync(invalid, path, CancellationToken.None).AsTask(), error, "installer metadata/hash");
            Require(runner.Calls.Count == 0, "Invalid local metadata or file integrity invoked native trust commands.");
        }
        var link = Path.Combine(fixture.Root, "linked.zip");
        File.CreateSymbolicLink(link, path);
        await RejectedAsync(() => new MacPackageUpdateInstaller(fixture.Root, new FixtureRunner(), FixtureCertSha256)
            .VerifyAndStageAsync(package, link, CancellationToken.None).AsTask(), typeof(InvalidDataException), "symlink archive");
        var mutatedRunner = new FixtureRunner
        {
            AfterCall = call =>
            {
                if (call.Executable == "/usr/bin/ditto")
                {
                    var changed = Payload.ToArray(); changed[0] ^= 1;
                    File.WriteAllBytes(path, changed);
                }
            }
        };
        await RejectedAsync(() => new MacPackageUpdateInstaller(fixture.Root, mutatedRunner, FixtureCertSha256)
            .VerifyAndStageAsync(package, path, CancellationToken.None).AsTask(), typeof(CryptographicException), "file replaced during native verification");
        await File.WriteAllBytesAsync(path, Payload);

        var success = new FixtureRunner();
        await new MacPackageUpdateInstaller(fixture.Root, success, FixtureCertSha256, fixture.Options.ApplicationBundlePath, BundleId)
            .LaunchAsync(package, path, CancellationToken.None);
        var authorization = success.Calls.Single(call => call.Executable == "/usr/bin/osascript");
        Require(authorization.Arguments.Count == 2 && authorization.Arguments[0] == "-e" && !authorization.CanBeCanceled,
            "System authorization was split into extra arguments or could interrupt a running installer.");
        var command = DecodeAppleScript(authorization.Arguments[1]);
        var copyIndex = command.IndexOf("/bin/cp -X ", StringComparison.Ordinal);
        var digestIndex = command.IndexOf("/usr/bin/shasum -a 256", StringComparison.Ordinal);
        var extractIndex = command.IndexOf("/usr/bin/ditto -x -k", StringComparison.Ordinal);
        Require(command.Contains("/usr/bin/mktemp -d \"$parent/.termlink-update.", StringComparison.Ordinal) &&
            command.Contains("/bin/chmod 700", StringComparison.Ordinal) && command.Contains(Digest, StringComparison.Ordinal) &&
            command.Contains("[ ! -L \"$stage/extract/TermLink.app\" ]", StringComparison.Ordinal) &&
            command.Contains("rollback()", StringComparison.Ordinal) &&
            command.Contains(FixtureCertSha256, StringComparison.Ordinal) &&
            copyIndex >= 0 && copyIndex < digestIndex && digestIndex < extractIndex,
            "Privileged installation skipped same-volume staging, repeated SHA-256, symlink guards, or atomic rollback verification.");
        var traversalZip = CreateFixtureZip("../escape.txt");
        var traversalPath = Path.Combine(fixture.Root, "traversal.zip");
        await File.WriteAllBytesAsync(traversalPath, traversalZip);
        var traversalPackage = package with { Size = traversalZip.Length, Sha256 = Convert.ToHexString(SHA256.HashData(traversalZip)).ToLowerInvariant() };
        var traversalRunner = new FixtureRunner();
        await RejectedAsync(() => new MacPackageUpdateInstaller(fixture.Root, traversalRunner, FixtureCertSha256)
            .VerifyAndStageAsync(traversalPackage, traversalPath, CancellationToken.None).AsTask(), typeof(InvalidDataException), "ZIP path traversal");
        Require(traversalRunner.Calls.Count == 0, "ZIP path traversal invoked ditto.");
        await RejectedAsync(() => Task.Run(() => new MacPackageUpdateInstaller(fixture.Root, new FixtureRunner(), FixtureCertSha256, "/Applications/Bad\nPath.app")),
            typeof(ArgumentException), "newline in application bundle path");
        var argumentStart = copyIndex + "/bin/cp -X ".Length;
        var argumentEnd = command.IndexOf(" \"$stage/update.zip\"", argumentStart, StringComparison.Ordinal);
        Require(argumentEnd > argumentStart && DecodeShellWord(command[argumentStart..argumentEnd]) == path,
            "The archive path was not safely preserved through AppleScript and shell quoting.");
        Require(success.Calls.FindLastIndex(call => call.Executable == "/usr/bin/plutil") > success.Calls.IndexOf(authorization),
            "The installed application's version/build was not verified after installation.");
        foreach (var fault in new[] { "authorization-cancel", "installer-failure" })
        {
            var runner = new FixtureRunner { Fault = fault };
            var error = await RejectedAsync(() => new MacPackageUpdateInstaller(fixture.Root, runner, FixtureCertSha256, fixture.Options.ApplicationBundlePath, BundleId)
                .LaunchAsync(package, path, CancellationToken.None).AsTask(), typeof(InvalidOperationException), fault);
            if (fault == "authorization-cancel") Require(error.Message == "UPDATE_INSTALLER_CANCELLED", "System authorization cancellation was not distinguished.");
            if (fault == "installer-failure") Require(error.Message == "UPDATE_INSTALLER_FAILED", "Installer failure exposed raw system output.");
        }
    }

    private static string DecodeAppleScript(string script)
    {
        const string prefix = "do shell script \"";
        const string suffix = "\" with administrator privileges";
        Require(script.StartsWith(prefix, StringComparison.Ordinal) && script.EndsWith(suffix, StringComparison.Ordinal), "Unexpected authorization script shape.");
        var encoded = script[prefix.Length..^suffix.Length];
        var result = new StringBuilder();
        for (var index = 0; index < encoded.Length; index++)
        {
            var value = encoded[index];
            if (value == '\\')
            {
                Require(++index < encoded.Length && encoded[index] is '\\' or '"', "Invalid AppleScript string escaping.");
                value = encoded[index];
            }
            else Require(value != '"', "Unescaped quote broke the AppleScript argument.");
            result.Append(value);
        }
        return result.ToString();
    }

    private static string DecodeShellWord(string word)
    {
        var result = new StringBuilder();
        for (var index = 0; index < word.Length;)
        {
            if (word[index] == '\'')
            {
                var end = word.IndexOf('\'', ++index);
                Require(end >= index, "Unclosed shell quote.");
                result.Append(word[index..end]); index = end + 1;
            }
            else
            {
                Require(index + 1 < word.Length && word[index] == '\\' && word[index + 1] == '\'', "Package path contains unquoted shell expansion.");
                result.Append('\''); index += 2;
            }
        }
        return result.ToString();
    }

    private static HttpContent StreamingContent(byte[] bytes) => new StreamContent(new NonSeekableReadStream(bytes));

    private static async Task<Exception> RejectedAsync(Func<Task> action, Type type, string name)
    {
        try { await action(); }
        catch (Exception error) when (type.IsInstanceOfType(error)) { return error; }
        throw new InvalidOperationException("Expected rejection: " + name + " (" + type.Name + ").");
    }

    private static void Require(bool value, string message) { if (!value) throw new InvalidOperationException(message); }

    private sealed class Fixture : IDisposable
    {
        public string Root { get; } = Path.Combine(Path.GetTempPath(), "termlink mac update " + Guid.NewGuid().ToString("N"));
        public List<string> Events { get; } = [];
        public Queue<bool> Answers { get; } = new();
        public List<DesktopUpdateStatus> Confirmations { get; } = [];
        public FakeGitHubHttp Http { get; }
        public RecordingInstaller Installer { get; }
        public MacUpdateOptions Options { get; }
        public MacUpdateService Service { get; }
        public Exception? CurrentFailure { get; set; }
        public Exception? PrepareFailure { get; set; }
        public int Prepared { get; private set; }
        public int Recovered { get; private set; }
        private readonly HttpClient client;
        public string Cache => Path.Combine(Root, "updates");
        public string CachedPackage => Path.Combine(Cache, $"TermLink-macOS-{Version}-{Build}-osx-arm64-{Digest[..16]}.zip");

        public Fixture(long currentBuild = Build - 1)
        {
            Directory.CreateDirectory(Root);
            Http = new FakeGitHubHttp(Events); client = new HttpClient(Http);
            Installer = new RecordingInstaller(Events);
            Options = new("arm64", currentBuild, SignerSha256, BundleId, Path.Combine(Root, "TermLink.app"));
            Service = CreateService(Options);
        }

        public MacUpdateService CreateService(MacUpdateOptions options) => new(options, Cache, Installer,
            token => { token.ThrowIfCancellationRequested(); Events.Add("current"); if (CurrentFailure is not null) throw CurrentFailure; return ValueTask.CompletedTask; },
            token => { token.ThrowIfCancellationRequested(); Prepared++; Events.Add("prepare"); if (PrepareFailure is not null) throw PrepareFailure; return ValueTask.CompletedTask; },
            () => { Recovered++; Events.Add("recover"); return ValueTask.CompletedTask; }, client);

        public ValueTask<bool> Approve(DesktopUpdateStatus status, CancellationToken token)
        {
            token.ThrowIfCancellationRequested(); Confirmations.Add(status); Events.Add("confirm");
            return ValueTask.FromResult(Answers.Count == 0 || Answers.Dequeue());
        }

        public void RequireNoTemporaryFiles() => Require(!Directory.Exists(Cache) || !Directory.EnumerateFiles(Cache, ".download-*").Any(), "A failed/canceled download left a temporary file.");
        public void Dispose() { client.Dispose(); Directory.Delete(Root, true); }
    }

    private sealed class FakeGitHubHttp(List<string> events) : HttpMessageHandler
    {
        public HttpStatusCode LatestStatus { get; set; } = HttpStatusCode.OK;
        public string? RawLatest { get; set; }
        public Action<JsonNode>? EditRelease { get; set; }
        public Action<JsonNode>? EditManifest { get; set; }
        public Action<JsonNode>? EditMetadata { get; set; }
        public Action<JsonNode>? EditVerification { get; set; }
        public Func<HttpContent> DownloadContent { get; set; } = () => new ByteArrayContent(Payload);
        public Uri? LatestRedirect { get; set; }
        public Uri? DownloadRedirect { get; set; }
        public List<Uri> Requests { get; } = [];
        public int Downloads { get; private set; }
        private Dictionary<string, byte[]>? publishedAssets;

        private byte[] BuildLatest()
        {
            var apkName = $"TermLink-Android-{Version}-{Build}.apk";
            var apkBytes = Encoding.UTF8.GetBytes("apk");
            var verNode = JsonSerializer.SerializeToNode(new
            {
                schema_version = 1, verified = true, notarized = false, rid = "osx-arm64", bundle_id = BundleId,
                source_revision = Commit, core_revision = CoreCommit, version = Version, build_number = Build,
                filename = ZipName, size = Payload.Length, sha256 = Digest, signer_sha1 = SignerSha1, signer_sha256 = SignerSha256,
            })!;
            EditVerification?.Invoke(verNode);
            var verBytes = JsonSerializer.SerializeToUtf8Bytes(verNode);

            var manifestNode = JsonSerializer.SerializeToNode(new
            {
                schema_version = 1, release_mode = "production", version = Version, build_number = Build,
                source_revision = Commit, core_revision = CoreCommit,
                artifacts = new[]
                {
                    new { path = $"artifacts/release/{Version}-{Build}/{apkName}", type = "apk", platform = "android", version = Version, size = apkBytes.Length, sha256 = Hash(apkBytes) },
                },
            })!;
            EditManifest?.Invoke(manifestNode);
            var manifestBytes = JsonSerializer.SerializeToUtf8Bytes(manifestNode);

            publishedAssets = new Dictionary<string, byte[]>(StringComparer.Ordinal)
            {
                [apkName] = apkBytes,
                [ZipName] = Payload,
                [VerName] = verBytes,
                ["artifact-manifest.json"] = manifestBytes,
            };

            var metadataNode = JsonSerializer.SerializeToNode(new
            {
                schema_version = 1, version = Version, build_number = Build, source_revision = Commit, core_revision = CoreCommit,
                artifact_types = new[] { "apk" }, macos = true, macos_signer_sha1 = SignerSha1, macos_signer_sha256 = SignerSha256,
                macos_bundle_id = BundleId,
                signers = new { android_signer_sha256 = "f374794c07dbc34299d6c141cba4eee034849efc625a031eb893dc5748df021b" },
                files = publishedAssets.Select(pair => new { name = pair.Key, size = pair.Value.Length, sha256 = Hash(pair.Value) }),
            })!;
            EditMetadata?.Invoke(metadataNode);
            var metadataBytes = JsonSerializer.SerializeToUtf8Bytes(metadataNode);
            publishedAssets["github-release.json"] = metadataBytes;

            var releaseNode = JsonSerializer.SerializeToNode(new
            {
                tag_name = "v" + Version, draft = false, prerelease = false, target_commitish = Commit, body = "Offline GitHub fixture notes",
                assets = publishedAssets.Select(pair => new
                {
                    name = pair.Key, state = "uploaded", size = pair.Value.Length, digest = "sha256:" + Hash(pair.Value),
                    browser_download_url = Prefix + pair.Key,
                }),
            })!;
            EditRelease?.Invoke(releaseNode);
            return JsonSerializer.SerializeToUtf8Bytes(releaseNode);
        }

        private static string Hash(byte[] bytes) => Convert.ToHexString(SHA256.HashData(bytes)).ToLowerInvariant();

        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken token)
        {
            token.ThrowIfCancellationRequested();
            Require(request.Method == HttpMethod.Get && request.RequestUri is not null, "Unexpected update HTTP request.");
            var uri = request.RequestUri!;
            Requests.Add(uri);
            Require(request.Headers.UserAgent.Count > 0, "Missing GitHub User-Agent.");
            if (uri.Host == "api.github.com")
            {
                events.Add("latest");
                if (LatestRedirect is not null)
                {
                    var redirect = new HttpResponseMessage(HttpStatusCode.Redirect);
                    redirect.Headers.Location = LatestRedirect;
                    return Task.FromResult(redirect);
                }
                if (LatestStatus != HttpStatusCode.OK)
                    return Task.FromResult(new HttpResponseMessage(LatestStatus));
                var body = RawLatest is not null ? Encoding.UTF8.GetBytes(RawLatest) : BuildLatest();
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) { Content = new ByteArrayContent(body) });
            }
            if (uri.AbsoluteUri == Prefix + ZipName)
            {
                events.Add("download");
                Downloads++;
                if (DownloadRedirect is not null)
                {
                    var redirect = new HttpResponseMessage(HttpStatusCode.Redirect);
                    redirect.Headers.Location = DownloadRedirect;
                    return Task.FromResult(redirect);
                }
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) { Content = DownloadContent() });
            }
            var name = uri.AbsoluteUri.StartsWith(Prefix, StringComparison.Ordinal) ? uri.AbsoluteUri[Prefix.Length..] : "";
            byte[]? data = null;
            Require(publishedAssets is not null && publishedAssets.TryGetValue(name, out data), "Unexpected GitHub asset request: " + uri);
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) { Content = new ByteArrayContent(data!) });
        }
    }

    private sealed class RecordingInstaller(List<string> events) : IUpdateInstaller
    {
        public int Verifications { get; private set; }
        public int Launches { get; private set; }
        public int RejectVerification { get; set; }
        public Exception? LaunchFailure { get; set; }
        public async ValueTask VerifyAndStageAsync(UpdatePackage package, string localPath, CancellationToken token)
        {
            events.Add("verify:" + ++Verifications);
            var bytes = await File.ReadAllBytesAsync(localPath, token);
            if (bytes.LongLength != package.Size || Convert.ToHexString(SHA256.HashData(bytes)).ToLowerInvariant() != package.Sha256.ToLowerInvariant())
                throw new CryptographicException("Invalid cached fixture bytes");
            if (Verifications == RejectVerification) throw new CryptographicException("Rejected package signature fixture");
        }
        public ValueTask LaunchAsync(UpdatePackage package, string localPath, CancellationToken token)
        {
            token.ThrowIfCancellationRequested(); events.Add("launch"); Launches++;
            if (LaunchFailure is not null) throw LaunchFailure;
            Require(File.Exists(localPath), "The staged package was missing at launch.");
            return ValueTask.CompletedTask;
        }
        public ValueTask RollbackAsync(CancellationToken token) => throw new InvalidOperationException("Unverified rollback was attempted");
    }

    private sealed class RecordedProgress(Action<DesktopUpdateProgress>? callback = null) : IProgress<DesktopUpdateProgress>
    {
        public List<DesktopUpdateProgress> Values { get; } = [];
        public void Report(DesktopUpdateProgress value) { Values.Add(value); callback?.Invoke(value); }
    }

    private sealed class NonSeekableReadStream(byte[] bytes) : MemoryStream(bytes, writable: false)
    {
        public override bool CanSeek => false;
    }

    private sealed class BlockingReadStream : Stream
    {
        public bool Started { get; private set; }
        public override bool CanRead => true;
        public override bool CanSeek => false;
        public override bool CanWrite => false;
        public override long Length => throw new NotSupportedException();
        public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }
        public override async ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken token = default)
        {
            token.ThrowIfCancellationRequested();
            if (!Started) { Started = true; Payload.AsMemory(0, 4).CopyTo(buffer); return 4; }
            await Task.Delay(Timeout.Infinite, token); return 0;
        }
        public override int Read(byte[] buffer, int offset, int count) => throw new NotSupportedException();
        public override void Flush() => throw new NotSupportedException();
        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
        public override void SetLength(long value) => throw new NotSupportedException();
        public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
    }

    private sealed record CommandCall(string Executable, IReadOnlyList<string> Arguments, bool CanBeCanceled);

    private sealed class FixtureRunner : IMacCommandRunner
    {
        public string? Fault { get; init; }
        public Action<CommandCall>? AfterCall { get; init; }
        public List<CommandCall> Calls { get; } = [];
        public ValueTask<MacProcessResult> RunAsync(string executable, IReadOnlyList<string> arguments, CancellationToken token)
        {
            token.ThrowIfCancellationRequested();
            var call = new CommandCall(executable, arguments.ToArray(), token.CanBeCanceled); Calls.Add(call);
            var result = Result(call); AfterCall?.Invoke(call); return ValueTask.FromResult(result);
        }

        private MacProcessResult Result(CommandCall call)
        {
            if (call.Executable == "/usr/bin/ditto")
            {
                if (Fault == "ditto-fail") return new(1, "", "ditto failed");
                Directory.CreateDirectory(Path.Combine(call.Arguments[3], "TermLink.app", "Contents"));
                return new(0, "", "");
            }
            if (call.Executable == "/usr/bin/codesign")
            {
                if (call.Arguments[0] == "--verify") return new(Fault == "application-signature" ? 1 : 0, "", "");
                Require(call.Arguments[0] == "-dv" && call.Arguments[1].StartsWith("--extract-certificates=", StringComparison.Ordinal),
                    "Unexpected codesign certificate extraction command.");
                if (Fault == "application-cert-extract") return new(1, "", "no cert");
                var prefix = call.Arguments[1]["--extract-certificates=".Length..];
                var certBytes = Fault == "application-cert-mismatch"
                    ? Encoding.UTF8.GetBytes("wrong-certificate")
                    : FixtureCertBytes;
                File.WriteAllBytes(prefix + "0", certBytes);
                return new(0, "", "");
            }
            if (call.Executable == "/usr/bin/plutil")
            {
                var output = call.Arguments[1] switch
                {
                    "CFBundleIdentifier" => Fault == "application-id" ? "dev.termlink.desktop.dev" : BundleId,
                    "CFBundleShortVersionString" => Fault == "installed-version" ? "0.4.1" : Version,
                    "CFBundleVersion" => Fault == "installed-build" ? "151" : Build.ToString(System.Globalization.CultureInfo.InvariantCulture),
                    _ => throw new InvalidOperationException("Unexpected installed metadata key"),
                };
                return new(0, output + "\n", "");
            }
            if (call.Executable == "/usr/bin/osascript")
                return Fault switch
                {
                    "authorization-cancel" => new(1, "", "User canceled. (-128)"),
                    "installer-failure" => new(1, "", "sensitive native installer output"),
                    _ => new(0, "", ""),
                };
            throw new InvalidOperationException("Real command execution is forbidden in offline update validation: " + call.Executable);
        }
    }
}
