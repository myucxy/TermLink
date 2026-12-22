// SPDX-License-Identifier: GPL-3.0-only
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using TermLink.Ai;
using TermLink.Pc.Contracts;
using TermLink.Platform.Unix;

namespace TermLink.Agent.AI;

/// <summary>
/// Discovers public Claude Code and official ACP CLIs (OpenCode, Grok Build,
/// Antigravity, Gemini CLI, GitHub Copilot, Qwen Code, Kimi CLI, Cursor Agent,
/// Kiro CLI). An available protocol is not verified authentication: each account
/// uses an isolated runtime directory (OS keychain sign-in scope still applies
/// where the CLI relies on native OS credential stores).
/// </summary>
internal sealed class PortableAdditionalAiDiscovery
{
    // Documented directory contracts:
    // https://code.claude.com/docs/en/authentication#log-in-with-multiple-accounts
    // https://platform.claude.com/docs/en/manage-claude/wif-reference#configuration-directory
    // https://github.com/anomalyco/opencode/blob/dev/packages/util/src/global-roots.ts
    // https://docs.x.ai/build/settings/reference#paths-and-auth
    // https://antigravity.google/docs/cli/reference (--gemini-dir / --app-data-dir)
    // https://geminicli.com/docs/get-started/installation/ (GEMINI_CLI_HOME)
    // https://docs.github.com/en/copilot/how-tos/use-copilot-agents/use-copilot-cli (XDG)
    // https://github.com/QwenLM/qwen-code (XDG)
    // https://github.com/MoonshotAI/kimi-cli (KIMI_CODE_HOME / KIMI_HOME)
    // https://cursor.com/docs/cli/overview (XDG)
    // https://kiro.dev/docs/cli/ (KIRO_HOME / KIRO_AGENT_CONFIG_DIR / KIRO_RUNTIME_DIR)
    private static readonly (string Id, string Name, string Protocol, string Executable)[] Agents =
    {
        ("claude", "Claude Code", "claude", "claude"),
        ("opencode", "OpenCode", "acp", "opencode"),
        ("grok", "Grok Build", "acp", "grok"),
        ("agy", "Antigravity", "acp", "agy"),
        ("gemini", "Gemini CLI", "acp", "gemini"),
        ("copilot", "GitHub Copilot", "acp", "copilot"),
        ("qwen", "Qwen Code", "acp", "qwen"),
        ("kimi", "Kimi CLI", "acp", "kimi"),
        ("cursor", "Cursor Agent", "acp", "cursor-agent"),
        ("kiro", "Kiro CLI", "acp", "kiro-cli"),
    };
    private static readonly HashSet<string> ProcessEnvironment = new(StringComparer.Ordinal)
    {
        "HOME", "USER", "LOGNAME", "SHELL", "PATH", "TMPDIR", "TMP", "TEMP",
        "LANG", "LANGUAGE", "LC_ALL", "LC_CTYPE", "LC_MESSAGES", "LC_TIME",
        "LC_NUMERIC", "LC_COLLATE", "LC_MONETARY", "TZ", "TERM", "COLORTERM",
    };
    private readonly string accountDirectory;
    private readonly Func<string, string> find;
    private readonly bool supportedPlatform;

    internal PortableAdditionalAiDiscovery(string accountDirectory, Func<string, string> executableLookup = null,
        bool? supportedPlatform = null)
    {
        if (!Path.IsPathFullyQualified(accountDirectory)) throw new ArgumentException("AI_DIRECTORY_INVALID");
        this.accountDirectory = Path.GetFullPath(accountDirectory);
        PrivateDirectory(this.accountDirectory);
        find = executableLookup ?? (name => ExecutableLocator.Find(name));
        this.supportedPlatform = supportedPlatform ?? OperatingSystem.IsMacOS();
    }

    internal async Task<AiAgentInstallation[]> DiscoverAsync(CancellationToken token)
    {
        token.ThrowIfCancellationRequested();
        return await Task.WhenAll(Agents.Select(agent => DiscoverAsync(agent.Id, agent.Name, agent.Protocol, agent.Executable, token)))
            .ConfigureAwait(false);
    }

    private async Task<AiAgentInstallation> DiscoverAsync(string id, string name, string protocol, string executableName, CancellationToken token)
    {
        var candidate = new AiAgentInstallation(id, name, "", "", "", protocol, "missing", "native");
        if (!supportedPlatform) return candidate;
        var runtime = Path.Combine(accountDirectory, id + "-runtime");
        var configuration = id switch
        {
            "opencode" => Path.Combine(runtime, "config", "opencode"),
            "gemini" => Path.Combine(runtime, ".gemini"),
            "copilot" => Path.Combine(runtime, "config", "copilot"),
            "qwen" => Path.Combine(runtime, "config", "qwen"),
            "cursor" => Path.Combine(runtime, "config", "cursor"),
            _ => runtime,
        };
        var data = id switch
        {
            "opencode" => Path.Combine(runtime, "data", "opencode"),
            "copilot" => Path.Combine(runtime, "data", "copilot"),
            "qwen" => Path.Combine(runtime, "data", "qwen"),
            "cursor" => Path.Combine(runtime, "data", "cursor"),
            _ => runtime,
        };
        candidate = candidate with { ConfigurationDataDirectory = configuration, SessionDataDirectory = data };
        try
        {
            // One provider per discovery gives probes the same isolated environment
            // as the later launcher, without inspecting another provider's files.
            var local = new PosixAiAgentDiscovery(
                executableLookup: executable => executable == executableName || executable is "node" or "nodejs" or "bun" ? find(executable) : null,
                desktopApplicationExists: _ => false,
                configureStartInfo: start => Configure(start, id, runtime));
            var capability = (await local.DiscoverAsync(token).ConfigureAwait(false)).Single(agent => agent.Id == id);
            candidate = candidate with { Path = capability.Path, Version = capability.Version, Status = Status(capability) };
            if (candidate.Status != "available") return candidate;
            var launch = PosixCliLaunchDescriptor.Resolve(capability.Path, find);
            if (!launch.NativeAgentCompatible) return candidate with { Status = "incompatible" };
            return candidate with
            {
                RuntimePath = launch.ExecutablePath == launch.CliPath ? "" : launch.ExecutablePath,
                PortableStartInfo = (directory, arguments) =>
                {
                    var start = launch.CreateStartInfo(directory, arguments, disableGrokUpdater: id == "grok");
                    Configure(start, id, runtime);
                    return start;
                },
            };
        }
        catch (UnauthorizedAccessException) { return candidate with { Status = "runtime_blocked" }; }
        catch (Exception error) when (error is IOException or ArgumentException)
        {
            // Resolution can fail if an executable/runtime disappears after the
            // help probe. Never retain an available entry without its launcher.
            return candidate with { Status = "runtime_missing" };
        }
    }

    private static string Status(AiAgentCapability capability)
    {
        if (capability.Status != "detected") return capability.Status;
        // Help may fail after a successful version probe; keep runtime failures
        // distinct from protocol incompatibility and other probe failures.
        return capability.DetectionCode switch
        {
            "AI_RUNTIME_MISSING" => "runtime_missing",
            "AI_RUNTIME_BLOCKED" => "runtime_blocked",
            _ => capability.ProtocolStatus switch
            {
                "available" => "available",
                "incompatible" => "incompatible",
                _ => "probe_failed",
            },
        };
    }

    private void Configure(ProcessStartInfo start, string id, string runtime)
    {
        // Retain only ordinary process settings, including the descriptor's safe
        // PATH and the unchanged HOME. Provider credentials, config overrides,
        // launch injection variables and TermLink access tokens are not inherited.
        // This also excludes arbitrary provider API-key variable names.
        foreach (var key in start.Environment.Keys.Where(key => !ProcessEnvironment.Contains(key)).ToArray())
            start.Environment.Remove(key);
        PrivateDirectory(accountDirectory);
        PrivateDirectory(runtime);
        switch (id)
        {
            case "claude":
                start.Environment["CLAUDE_CONFIG_DIR"] = runtime;
                // Console OAuth/WIF profiles live outside CLAUDE_CONFIG_DIR on
                // newer CLIs; the documented SDK directory must be isolated too.
                start.Environment["ANTHROPIC_CONFIG_DIR"] = PrivateDirectory(Path.Combine(runtime, "anthropic"));
                break;
            case "opencode":
            case "copilot":
            case "qwen":
            case "cursor":
                foreach (var (variable, child) in new[]
                {
                    ("XDG_CONFIG_HOME", "config"), ("XDG_DATA_HOME", "data"),
                    ("XDG_STATE_HOME", "state"), ("XDG_CACHE_HOME", "cache"),
                })
                {
                    var directory = PrivateDirectory(Path.Combine(runtime, child));
                    PrivateDirectory(Path.Combine(directory, id));
                    start.Environment[variable] = directory;
                }
                break;
            case "grok":
                // GROK_HOME is documented to include auth and sessions as well
                // as configuration. Do not invent a separate auth-path override.
                start.Environment["GROK_HOME"] = runtime;
                start.Environment["GROK_DISABLE_AUTOUPDATER"] = "1";
                // Those compatibility scanners otherwise load another product's
                // user settings/hooks/MCP definitions despite GROK_HOME isolation.
                foreach (var product in new[] { "CURSOR", "CLAUDE" })
                    foreach (var kind in new[] { "SKILLS", "RULES", "AGENTS", "MCPS", "HOOKS" })
                        start.Environment["GROK_" + product + "_" + kind + "_ENABLED"] = "false";
                break;
            case "agy":
                // Antigravity CLI isolates trajectories/settings/logs via --gemini-dir
                // and --app-data-dir passed by AcpAgentProfiles.LaunchArguments.
                PrivateDirectory(Path.Combine(runtime, "antigravity-cli"));
                foreach (var (variable, child) in new[]
                {
                    ("XDG_CONFIG_HOME", "config"), ("XDG_DATA_HOME", "data"),
                    ("XDG_STATE_HOME", "state"), ("XDG_CACHE_HOME", "cache"),
                })
                    start.Environment[variable] = PrivateDirectory(Path.Combine(runtime, child));
                break;
            case "gemini":
                PrivateDirectory(Path.Combine(runtime, ".gemini"));
                start.Environment["GEMINI_CLI_HOME"] = runtime;
                break;
            case "kimi":
                start.Environment["KIMI_CODE_HOME"] = runtime;
                start.Environment["KIMI_HOME"] = runtime;
                start.Environment["KIMI_DISABLE_TELEMETRY"] = "1";
                break;
            case "kiro":
                start.Environment["KIRO_HOME"] = runtime;
                start.Environment["KIRO_AGENT_CONFIG_DIR"] = PrivateDirectory(Path.Combine(runtime, "agents"));
                start.Environment["KIRO_RUNTIME_DIR"] = PrivateDirectory(Path.Combine(runtime, "runtime"));
                break;
        }
    }

    private static string PrivateDirectory(string path) => PortableAiRuntimeDirectory.Ensure(path);
}
