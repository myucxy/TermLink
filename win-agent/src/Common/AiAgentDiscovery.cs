using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Microsoft.Win32;

namespace TermLink.Ai;

public sealed record AiAgentInstallation(string Id, string Name, string Path, string RuntimePath,
    string Version, string Protocol, string Status, string Strategy = "native")
{
    [System.Text.Json.Serialization.JsonIgnore]
    public string SessionDataDirectory { get; init; } = "";
    [System.Text.Json.Serialization.JsonIgnore]
    public string ConfigurationDataDirectory { get; init; } = "";
#if TERMLINK_PORTABLE_AI
    // A verified POSIX launcher is injected only by the portable host. Windows
    // retains its existing RuntimePath/cmd handling and public record shape.
    [System.Text.Json.Serialization.JsonIgnore]
    public Func<string, string[], ProcessStartInfo> PortableStartInfo { get; init; }
#endif
}

/// <summary>Declarative official-protocol profile for each ACP v1 AI Agent.</summary>
public sealed record AcpAgentProfile(
    string Id,
    string DisplayName,
    string[] ProbeArguments,
    string ProbeToken,
    bool SupportsGrokMeta = false,
    bool SupportsInitializeModelState = false,
    bool SupportsNativeHistory = true,
    bool RequireSessionListCapability = true,
    bool RequiresUuidSessionId = false,
    bool RequiresOpenCodeSessionId = false);

public static class AcpAgentProfiles
{
    public static readonly AcpAgentProfile[] All = new[]
    {
        new AcpAgentProfile("opencode", "OpenCode", new[] { "acp", "--help" }, "ACP",
            SupportsNativeHistory: true, RequireSessionListCapability: false, RequiresOpenCodeSessionId: true),
        new AcpAgentProfile("grok", "Grok Build", new[] { "agent", "--help" }, "stdio",
            SupportsGrokMeta: true, SupportsInitializeModelState: true, SupportsNativeHistory: false),
        new AcpAgentProfile("agy", "Antigravity", new[] { "acp", "--help" }, "ACP",
            SupportsNativeHistory: true, RequireSessionListCapability: true, RequiresUuidSessionId: true),
        new AcpAgentProfile("gemini", "Gemini CLI", new[] { "--help" }, "--acp",
            SupportsNativeHistory: true, RequireSessionListCapability: true),
        new AcpAgentProfile("copilot", "GitHub Copilot", new[] { "--help" }, "--acp",
            SupportsNativeHistory: true, RequireSessionListCapability: true),
        new AcpAgentProfile("qwen", "Qwen Code", new[] { "--help" }, "--acp",
            SupportsNativeHistory: true, RequireSessionListCapability: true),
        new AcpAgentProfile("kimi", "Kimi CLI", new[] { "acp", "--help" }, "acp",
            SupportsNativeHistory: true, RequireSessionListCapability: true),
        new AcpAgentProfile("cursor", "Cursor Agent", new[] { "acp", "--help" }, "acp",
            SupportsNativeHistory: true, RequireSessionListCapability: true),
        new AcpAgentProfile("kiro", "Kiro CLI", new[] { "acp", "--help" }, "acp",
            SupportsNativeHistory: true, RequireSessionListCapability: true),
    };

    public static AcpAgentProfile Find(string id) =>
        All.FirstOrDefault(p => string.Equals(p.Id, id, StringComparison.Ordinal));

    public static bool IsValidSessionId(AcpAgentProfile profile, string id)
    {
        if (profile == null || string.IsNullOrWhiteSpace(id)) return false;
        if (profile.RequiresOpenCodeSessionId)
            return id.StartsWith("ses_", StringComparison.Ordinal) && id.Length is > 4 and <= 100 &&
                id.All(c => char.IsAsciiLetterOrDigit(c) || c == '_');
        if (profile.RequiresUuidSessionId)
            return Guid.TryParse(id, out _);
        return id.Length is >= 1 and <= 200 &&
            !id.Contains("..", StringComparison.Ordinal) &&
            id.All(c => char.IsAsciiLetterOrDigit(c) || c is '-' or '_' or '.' or ':');
    }

    public static string[] LaunchArguments(AiAgentInstallation agent, string permissionMode)
    {
        var list = new List<string>();
        switch (agent.Id)
        {
            case "opencode":
            case "kimi":
            case "cursor":
            case "kiro":
                list.Add("acp");
                break;
            case "grok":
                list.AddRange(new[] { "--permission-mode", permissionMode == "full-access" ? "bypassPermissions" : "default", "agent", "--no-leader", "stdio" });
                break;
            case "agy":
                list.Add("acp");
                list.Add("--disable-telemetry");
                if (permissionMode == "sandbox") list.Add("--sandbox");
                else if (permissionMode == "full-access") list.Add("--dangerously-skip-permissions");
                if (!string.IsNullOrEmpty(agent.ConfigurationDataDirectory) && Path.IsPathFullyQualified(agent.ConfigurationDataDirectory))
                {
                    list.Add("--gemini-dir");
                    list.Add(agent.ConfigurationDataDirectory);
                    list.Add("--app-data-dir");
                    list.Add("antigravity-cli");
                }
                break;
            case "gemini":
            case "qwen":
                list.Add("--acp");
                break;
            case "copilot":
                list.Add("--acp");
                list.Add("--stdio");
                break;
            default:
                list.Add("acp");
                break;
        }
        return list.ToArray();
    }

    public static bool HasHelpToken(string output, string token)
    {
        if (string.IsNullOrEmpty(output) || string.IsNullOrEmpty(token)) return false;
        var at = 0;
        while ((at = output.IndexOf(token, at, StringComparison.OrdinalIgnoreCase)) >= 0)
        {
            static bool Word(char c) => char.IsLetterOrDigit(c) || c is '_' or '-';
            var end = at + token.Length;
            if ((at == 0 || !Word(output[at - 1])) && (end == output.Length || !Word(output[end]))) return true;
            at = end;
        }
        return false;
    }
}

/// <summary>Probes never start a conversation, read model credentials, or install software.</summary>
public static partial class AiAgentDiscovery
{
    private static readonly object Sync = new();
    private static Task<AiAgentInstallation[]> detection;
    private static DateTime detectedAt;
    public static Task<AiAgentInstallation[]> CatalogAsync(bool refresh = false)
    {
        lock (Sync) {
            if (detection == null || detection.IsCompleted && (refresh || DateTime.UtcNow - detectedAt > TimeSpan.FromMinutes(1))) {
                detectedAt = DateTime.UtcNow;
                detection = DetectAsync();
            }
            return detection;
        }
    }
    public static async Task<AiAgentInstallation[]> DetectAsync(CancellationToken token = default)
    {
        if (OperatingSystem.IsMacOS()) return new[] { await ZcodeDesktopRuntime.DetectMacAsync(token).ConfigureAwait(false) };
        if (!OperatingSystem.IsWindows()) return Array.Empty<AiAgentInstallation>();
        var home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        var localAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        var zcode = Find("zcode.exe");
        var script = FindZcodeScript();
        var candidates = new[] {
            new AiAgentInstallation("codex", "Codex", Find("codex.exe") ?? Find("codex.cmd") ?? Existing(System.IO.Path.Combine(home, ".local", "bin", "codex.exe")) ?? "", "", "", "codex", "missing"),
            new AiAgentInstallation("claude", "Claude Code", Find("claude.exe") ?? Find("claude.cmd") ?? Existing(System.IO.Path.Combine(home, ".local", "bin", "claude.exe")) ?? "", "", "", "claude", "missing"),
            new AiAgentInstallation("opencode", "OpenCode", Find("opencode.exe") ?? Find("opencode.cmd") ?? Existing(System.IO.Path.Combine(home, ".opencode", "bin", "opencode.exe")) ?? "", "", "", "acp", "missing"),
            new AiAgentInstallation("grok", "Grok Build", Find("grok.exe") ?? Find("grok.cmd") ?? Existing(System.IO.Path.Combine(home, ".grok", "bin", "grok.exe")) ?? "", "", "", "acp", "missing"),
            new AiAgentInstallation("zcode", "ZCode", script ?? zcode ?? "", script == null ? "" : Find("node.exe") ?? Existing(Path.GetFullPath(Path.Combine(Path.GetDirectoryName(script), "..", "..", "ZCode.exe"))) ?? "", "", "zcode", "missing"),
            new AiAgentInstallation("agy", "Antigravity", Find("agy.exe") ?? Find("agy.cmd") ?? Existing(System.IO.Path.Combine(localAppData, "agy", "bin", "agy.exe")) ?? Existing(System.IO.Path.Combine(home, ".local", "bin", "agy.exe")) ?? "", "", "", "acp", "missing"),
            new AiAgentInstallation("gemini", "Gemini CLI", Find("gemini.exe") ?? Find("gemini.cmd") ?? Existing(System.IO.Path.Combine(home, ".local", "bin", "gemini.exe")) ?? "", "", "", "acp", "missing"),
            new AiAgentInstallation("copilot", "GitHub Copilot", Find("copilot.exe") ?? Find("copilot.cmd") ?? Existing(System.IO.Path.Combine(home, ".local", "bin", "copilot.exe")) ?? "", "", "", "acp", "missing"),
            new AiAgentInstallation("qwen", "Qwen Code", Find("qwen.exe") ?? Find("qwen.cmd") ?? Existing(System.IO.Path.Combine(home, ".local", "bin", "qwen.exe")) ?? "", "", "", "acp", "missing"),
            new AiAgentInstallation("kimi", "Kimi CLI", Find("kimi.exe") ?? Find("kimi.cmd") ?? Existing(System.IO.Path.Combine(home, ".local", "bin", "kimi.exe")) ?? "", "", "", "acp", "missing"),
            new AiAgentInstallation("cursor", "Cursor Agent", Find("cursor-agent.exe") ?? Find("cursor-agent.cmd") ?? Existing(System.IO.Path.Combine(localAppData, "cursor-agent", "cursor-agent.exe")) ?? Existing(System.IO.Path.Combine(home, ".local", "bin", "cursor-agent.exe")) ?? "", "", "", "acp", "missing"),
            new AiAgentInstallation("kiro", "Kiro CLI", Find("kiro-cli.exe") ?? Find("kiro-cli.cmd") ?? Existing(System.IO.Path.Combine(home, ".local", "bin", "kiro-cli.exe")) ?? "", "", "", "acp", "missing"),
        };
        return await Task.WhenAll(candidates.Select(async candidate => {
            if (candidate.Id is "codex" or "claude") {
                var roots = InstalledDesktopRoots(candidate.Id).ToArray();
                var desktop = DesktopCandidates(candidate.Id, roots).ToArray();
                var fallback = DesktopFallback(candidate, roots);
                var local = candidate.Path.Length == 0 ? Array.Empty<AiAgentInstallation>() : new[] { candidate };
                return await ProbeCandidatesAsync(fallback, local.Concat(desktop), token).ConfigureAwait(false);
            }
            return await ProbeCandidatesAsync(candidate, new[] { candidate }, token).ConfigureAwait(false);
        })).ConfigureAwait(false);
    }

    internal static async Task<AiAgentInstallation> ProbeCandidatesAsync(AiAgentInstallation fallback,
        IEnumerable<AiAgentInstallation> candidates, CancellationToken token, string runtimeCacheRoot = null)
    {
        token.ThrowIfCancellationRequested();
        using var budget = CancellationTokenSource.CreateLinkedTokenSource(token);
        budget.CancelAfter(TimeSpan.FromSeconds(24));
        AiAgentInstallation failure = null;
        foreach (var candidate in candidates.DistinctBy(a => a.Path, StringComparer.OrdinalIgnoreCase).Take(4)) {
            if (budget.IsCancellationRequested) { token.ThrowIfCancellationRequested(); break; }
            if (candidate.Path.Length == 0) continue;
            if (candidate.Path.EndsWith(".cjs", StringComparison.OrdinalIgnoreCase) && candidate.RuntimePath.Length == 0) {
                failure ??= candidate with { Status = "runtime_missing" }; continue;
            }
            try {
                var acpProfile = candidate.Protocol == "acp" ? AcpAgentProfiles.Find(candidate.Id) : null;
                var probeArgs = acpProfile != null ? acpProfile.ProbeArguments : new[] { "--help" };
                var output = await ProbeAsync(candidate, budget.Token, probeArgs).ConfigureAwait(false);
                var supported = candidate.Protocol switch {
                    "codex" or "zcode" => output.Contains("app-server", StringComparison.Ordinal),
                    "claude" => output.Contains("stream-json", StringComparison.Ordinal),
                    "acp" => acpProfile != null && AcpAgentProfiles.HasHelpToken(output, acpProfile.ProbeToken),
                    _ => false,
                };
                var version = await ProbeAsync(candidate, budget.Token, "--version").ConfigureAwait(false);
                version = version.Trim().Split('\n')[0].Trim();
                var detected = candidate with { Version = version[..Math.Min(version.Length, 120)],
                    Status = supported ? "available" : "incompatible" };
                if (supported) return detected;
                failure ??= detected;
            } catch (OperationCanceledException) when (token.IsCancellationRequested) { throw; }
            catch (System.ComponentModel.Win32Exception error) when (error.NativeErrorCode == 5) {
#if TERMLINK_PORTABLE_AI
                failure ??= candidate with { Status = "runtime_blocked" };
#else
                if (candidate.Id == "codex" && candidate.Name.Contains("桌面内置", StringComparison.Ordinal)) {
                    try {
                        var path = await CodexDesktopRuntime.PrepareAsync(candidate.Path, budget.Token, runtimeCacheRoot).ConfigureAwait(false);
                        var cached = candidate with { Path = path, Name = "Codex（桌面引擎缓存）" };
                        var ready = await ProbeCandidatesAsync(cached, new[] { cached }, budget.Token).ConfigureAwait(false);
                        if (ready.Status == "available") return ready;
                        failure ??= ready;
                    } catch (OperationCanceledException) when (token.IsCancellationRequested) { throw; }
                    catch (Exception e) when (e is IOException or UnauthorizedAccessException or System.Security.Cryptography.CryptographicException or OperationCanceledException or System.ComponentModel.Win32Exception) {
                        failure ??= candidate with { Status = "runtime_blocked" };
                    }
                } else failure ??= candidate with { Status = "runtime_blocked" };
#endif
            }
            catch (Exception error) when (error is IOException or InvalidOperationException or System.ComponentModel.Win32Exception or OperationCanceledException) {
                failure ??= candidate with { Status = "probe_failed" };
            }
        }
        token.ThrowIfCancellationRequested();
        return failure ?? fallback;
    }

    public static ProcessStartInfo StartInfo(AiAgentInstallation agent, string directory, params string[] arguments)
    {
#if TERMLINK_PORTABLE_AI
        if (!OperatingSystem.IsWindows() && agent.PortableStartInfo != null)
            return agent.PortableStartInfo(directory, arguments);
#endif
        var start = new ProcessStartInfo {
            FileName = agent.RuntimePath.Length > 0 ? agent.RuntimePath : agent.Path,
            WorkingDirectory = directory, UseShellExecute = false, CreateNoWindow = true,
            RedirectStandardInput = true, RedirectStandardOutput = true, RedirectStandardError = true,
            StandardInputEncoding = new System.Text.UTF8Encoding(encoderShouldEmitUTF8Identifier: false),
            StandardOutputEncoding = System.Text.Encoding.UTF8, StandardErrorEncoding = System.Text.Encoding.UTF8,
        };
        if (agent.Id == "grok") start.Environment["GROK_DISABLE_AUTOUPDATER"] = "1";
        if (agent.Id == "zcode" && agent.RuntimePath.Length > 0) ZcodeDesktopRuntime.Configure(start, agent, arguments);
        if (agent.RuntimePath.Length > 0) start.ArgumentList.Add(agent.Path);
        else if (agent.Path.EndsWith(".cmd", StringComparison.OrdinalIgnoreCase)) {
            if (TryResolveNpmCmdShim(agent.Path, out var nodeExe, out var scriptPath)) {
                start.FileName = nodeExe;
                start.ArgumentList.Add(scriptPath);
            } else {
                // Only fixed probe/app-server switches reach cmd. All user text travels through stdin.
                if (agent.Path.IndexOfAny("\"&|<>^%!\r\n".ToCharArray()) >= 0 || arguments.Any(a => a.Any(c => !char.IsAsciiLetterOrDigit(c) && c != '-')))
                    throw new InvalidDataException("Unsupported executable shim path.");
                start.FileName = System.IO.Path.Combine(Environment.SystemDirectory, "cmd.exe");
                start.Arguments = "/d /s /c \"\"" + agent.Path + "\" " + string.Join(" ", arguments) + "\"";
                return start;
            }
        }
        foreach (var argument in arguments) start.ArgumentList.Add(argument);
        return start;
    }

    private static bool TryResolveNpmCmdShim(string cmdPath, out string nodeExe, out string scriptPath)
    {
        nodeExe = ""; scriptPath = "";
        try {
            var dir = System.IO.Path.GetDirectoryName(cmdPath);
            if (string.IsNullOrEmpty(dir) || !File.Exists(cmdPath)) return false;
            var content = File.ReadAllText(cmdPath);
            // Standard npm .cmd shim line: "%_prog%"  "%dp0%\node_modules\...\cli.js" %*
            var match = System.Text.RegularExpressions.Regex.Match(content, "\"%dp0%\\\\([^\"\\r\\n]+\\.(?:m?c?js))\"", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
            if (!match.Success) return false;
            var candidate = System.IO.Path.GetFullPath(System.IO.Path.Combine(dir, match.Groups[1].Value));
            if (!File.Exists(candidate)) return false;
            var resolvedNode = Existing(System.IO.Path.Combine(dir, "node.exe")) ?? Find("node.exe");
            if (string.IsNullOrEmpty(resolvedNode)) return false;
            nodeExe = resolvedNode;
            scriptPath = candidate;
            return true;
        } catch (Exception e) when (e is IOException or UnauthorizedAccessException or ArgumentException) {
            return false;
        }
    }

    private static async Task<string> ProbeAsync(AiAgentInstallation agent, CancellationToken token, params string[] arguments)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
        timeout.CancelAfter(TimeSpan.FromSeconds(8));
        using var process = Process.Start(StartInfo(agent, System.IO.Path.GetTempPath(), arguments))
            ?? throw new IOException("Agent probe failed.");
        try {
            var stdout = ReadBoundedAsync(process.StandardOutput, 64 * 1024, timeout.Token);
            var stderr = ReadBoundedAsync(process.StandardError, 64 * 1024, timeout.Token);
            process.StandardInput.Close();
            await Task.WhenAll(stdout, stderr, process.WaitForExitAsync(timeout.Token)).ConfigureAwait(false);
            if (process.ExitCode != 0) throw new IOException("Agent probe failed.");
            var result = await stdout.ConfigureAwait(false);
            return result.Length > 0 ? result : await stderr.ConfigureAwait(false);
        } finally { try { if (!process.HasExited) process.Kill(true); } catch (InvalidOperationException) { } }
    }

    internal static async Task<string> ReadBoundedAsync(StreamReader reader, int maximum, CancellationToken token)
    {
        var result = new System.Text.StringBuilder();
        var buffer = new char[2048];
        int count;
        while ((count = await reader.ReadAsync(buffer.AsMemory(), token).ConfigureAwait(false)) > 0) {
            if (result.Length + count > maximum) throw new IOException("Agent output exceeds its bound.");
            result.Append(buffer, 0, count);
        }
        return result.ToString();
    }

    private static string Existing(string path) => File.Exists(path) ? System.IO.Path.GetFullPath(path) : null;
    private static string Find(string name) => (Environment.GetEnvironmentVariable("PATH") ?? "")
        .Split(System.IO.Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries).Select(p => {
            try { return Existing(System.IO.Path.Combine(p.Trim().Trim('"'), name)); }
            catch (Exception e) when (e is ArgumentException or NotSupportedException or PathTooLongException) { return null; }
        }).FirstOrDefault(p => p != null);

    private static string FindZcodeScript()
    {
        var roots = new List<string>();
        foreach (var process in Process.GetProcessesByName("ZCode")) {
            using (process) { try { if (process.MainModule?.FileName is string executable) roots.Add(System.IO.Path.GetDirectoryName(executable)); }
                catch (Exception e) when (e is System.ComponentModel.Win32Exception or InvalidOperationException) { } }
        }
        foreach (var hive in new[] { Registry.CurrentUser, Registry.LocalMachine }) {
            try {
            using var uninstall = hive.OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall");
            if (uninstall == null) continue;
            foreach (var name in uninstall.GetSubKeyNames()) {
                using var entry = uninstall.OpenSubKey(name);
                if ((entry?.GetValue("DisplayName") as string)?.Contains("ZCode", StringComparison.OrdinalIgnoreCase) == true &&
                    entry.GetValue("InstallLocation") is string location && location.Length > 0) roots.Add(location);
            }
            } catch (Exception e) when (e is System.Security.SecurityException or UnauthorizedAccessException or IOException) { }
        }
        roots.Add(System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs", "ZCode"));
        roots.Add(System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "ZCode"));
        return roots.Where(p => !string.IsNullOrWhiteSpace(p)).Distinct(StringComparer.OrdinalIgnoreCase)
            .Select(p => Existing(System.IO.Path.Combine(p, "resources", "glm", "zcode.cjs"))).FirstOrDefault(p => p != null);
    }
}
