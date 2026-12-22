using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using TermLink.Ai;

namespace TermLink.Agent;

internal sealed partial class AiAgentSession
{
    internal sealed record EffortOption(string Value, string Description = "");
    internal sealed record ReasoningOptions(string Status, EffortOption[] Options, string DefaultValue = "");
    internal sealed record PermissionOption(string Id, string Label, string Description, bool RequiresConfirmation = false);
    internal sealed record ConfigurationOptions(bool ModelListing, bool ModelSwitch, bool ReasoningSwitch,
        bool PermissionSwitch, string ReasoningScope, PermissionOption[] PermissionModes);
    private ModelOption[] modelOptions = Array.Empty<ModelOption>();
    private string reasoningEffort = "", settingsNotice = "";
    private JsonElement codexRequirements;
    private bool requirementsKnown;
    private ReasoningOptions zcodeReasoning = UnknownReasoning();
    private long? zcodeRevision;

    internal static ReasoningOptions UnknownReasoning() => new("unknown", Array.Empty<EffortOption>());
    private static bool ValidOption(string value, int limit = 100) => !string.IsNullOrWhiteSpace(value) && value.Length <= limit && !value.Any(char.IsControl);
    // These protocol extensions are verified against the installed native versions, not a shared agent enum.
    private static bool AdvancedConfiguration(AiAgentInstallation installation)
    {
        var match = Regex.Match(installation.Version ?? "", @"\d+\.\d+\.\d+");
        if (!Version.TryParse(match.Value, out var version)) return false;
        return installation.Protocol switch {
            "codex" => version >= new Version(0, 160, 0),
            "claude" => version >= new Version(2, 1, 116),
            "zcode" => version >= new Version(0, 16, 9), _ => false };
    }
    internal static ConfigurationOptions ConfigurationFor(AiAgentInstallation installation)
    {
        if (installation.Strategy != "native" || installation.Status != "available")
            return new(false, false, false, false, "", Array.Empty<PermissionOption>());
        var protocol = installation.Protocol;
        if (protocol == "acp") {
            if (installation.Id == "grok") return new(true, true, true, true, "session", new[] {
                new PermissionOption("ask", "默认审批", "使用 Grok 默认权限规则，需要确认的工具交由手机批准或拒绝。"),
                new PermissionOption("full-access", "完全访问", "使用 Grok 原生 always-approve；拒绝规则和管理员限制仍生效。仅在新建会话时设置。", true),
            });
            if (installation.Id == "agy") return new(false, true, true, true, "session", new[] {
                new PermissionOption("ask", "默认审批", "使用 Antigravity 默认权限规则，需要确认的工具交由手机批准或拒绝。"),
                new PermissionOption("sandbox", "沙箱模式", "启用 Antigravity 终端沙箱（--sandbox）；越界操作仍需审批。仅在新建会话时设置。"),
                new PermissionOption("full-access", "跳过权限检查", "使用 Antigravity --dangerously-skip-permissions 自动批准工具请求；管理员策略仍生效。仅在新建会话时设置。", true),
            });
            if (AcpAgentProfiles.Find(installation.Id) != null) return new(false, true, false, false, "session", new[] {
                new PermissionOption("ask", "沿用原生规则", $"沿用 {installation.Name} 已有权限规则；新的审批请求由手机一次性批准或拒绝，不自动扩大授权。"),
            });
        }
        var advanced = AdvancedConfiguration(installation);
        var modes = new List<PermissionOption>();
        if (protocol == "codex") {
            modes.Add(new("ask", "按需确认", "在工作目录沙箱内执行，需要提升权限时由你确认。"));
            modes.Add(new("read-only", "只读沙箱", "使用 Codex 只读沙箱；提升权限仍需要审批。"));
            if (advanced) {
                modes.Add(new("auto-review", "帮我批准", "保留工作目录沙箱，由 Codex 原生自动审核决定批准或拒绝。仅此会话。", true));
                modes.Add(new("full-access", "完全访问", "关闭 Codex 沙箱限制并停止执行审批。可访问当前 Windows 用户有权限的文件和网络，不会获得管理员权限。仅此会话。", true));
            }
        } else if (protocol == "claude") {
            modes.Add(new("ask", "默认审批", "使用 Claude 原生默认工具审批规则。"));
            modes.Add(new("plan", "计划模式", "使用 Claude 原生计划模式，不等同于操作系统只读沙箱。"));
            modes.Add(new("accept-edits", "自动编辑", "自动批准 Claude 定义的文件编辑操作，其他工具仍按原生规则审批。"));
            if (advanced) {
                modes.Add(new("dont-ask", "不询问", "使用 Claude dontAsk：需要审批且未被规则允许的工具将被拒绝，不等同于全部允许。"));
                modes.Add(new("full-access", "跳过权限检查", "使用 Claude bypassPermissions，跳过其工具权限检查。仅此会话，不改变 Windows 用户权限。", true));
            }
        } else if (protocol == "zcode") {
            modes.Add(new("ask", "默认执行", "使用 ZCode build 模式及其原生审批规则。"));
            if (advanced) {
                modes.Add(new("edit", "自动编辑", "使用 ZCode edit 模式，编辑权限由 ZCode 原生规则控制。", true));
                // ZCode's independent plan state is not a permission mode: setMode(plan)
                // leaves settings.mode unchanged. Do not expose it as an applied grant.
                modes.Add(new("auto", "自动审批", "使用 ZCode auto 模式，由其原生审批机制决定操作。仅此会话。", true));
                modes.Add(new("full-access", "完全访问", "使用 ZCode yolo 模式，放开其执行审批。仅此会话，不改变 Windows 用户权限。", true));
            }
        }
        var configurable = protocol is "codex" or "claude" || protocol == "zcode" && advanced;
        return new(protocol is "codex" or "claude", configurable, protocol == "codex" || protocol == "zcode" && advanced,
            configurable, protocol == "claude" ? "new_session" : protocol == "codex" ? "next_turn" : "session", modes.ToArray());
    }
    private ConfigurationOptions CurrentConfiguration()
    {
        var config = ConfigurationFor(agent);
        // Grok ACP modes are reasoning settings, not permission grants. Until a
        // native permission-change ACK is available, keep live grants immutable.
        if (agent.Protocol == "acp") {
            var dynamicModes = (acpModeConfig || acpLegacyModes) && acpModes.Length > 0;
            config = config with {
                ModelListing = config.ModelListing || modelOptions.Length > 0,
                PermissionSwitch = dynamicModes,
                PermissionModes = dynamicModes ? acpModes : config.PermissionModes,
                ReasoningSwitch = acpEffortConfig,
                ModelSwitch = acpModelConfig,
            };
        }
        if (agent.Protocol == "zcode") {
            config = config with { ModelListing = config.ModelListing || modelOptions.Length > 0 };
        }
        if (agent.Protocol == "codex") config = config with { PermissionModes = config.PermissionModes.Where(m => CodexModeAllowed(m.Id)).ToArray() };
        if (nativePermissions != null) config = config with { PermissionModes = new[] { new PermissionOption("historical", "历史授权", "沿用 Codex 原生恢复返回的审批、沙箱和审核方式。") }.Concat(config.PermissionModes).ToArray() };
        return config;
    }
    private bool CodexModeAllowed(string mode)
    {
        if (!requirementsKnown) return mode is "ask" or "read-only";
        bool Allows(string field, string value) { var list = P(codexRequirements, field); return list.ValueKind is JsonValueKind.Null or JsonValueKind.Undefined || list.ValueKind == JsonValueKind.Array && list.EnumerateArray().Any(v => v.ValueKind == JsonValueKind.String && v.GetString() == value); }
        return Allows("allowedApprovalPolicies", CodexApproval(mode)) && Allows("allowedSandboxModes", CodexSandbox(mode)) &&
            Allows("allowedApprovalsReviewers", CodexReviewer(mode));
    }
    private static string CodexApproval(string mode) => mode == "full-access" ? "never" : "on-request";
    private static string CodexReviewer(string mode) => mode == "auto-review" ? "auto_review" : "user";
    private static string CodexSandbox(string mode) => mode == "full-access" ? "danger-full-access" : mode == "read-only" ? "read-only" : "workspace-write";
    private object CodexSandboxPolicy() => permissionMode == "full-access" ? new { type = "dangerFullAccess" } : permissionMode == "read-only" ? (object)new { type = "readOnly" } : new { type = "workspaceWrite", writableRoots = new[] { directory }, networkAccess = false };
    private static string ZcodeMode(string mode) => mode == "ask" ? "build" : mode == "full-access" ? "yolo" : mode;
    internal static string FromZcodeMode(string mode) => mode switch { "build" => "ask", "yolo" => "full-access", "edit" => "edit", "auto" => "auto", _ => "" };
    private object ZcodeModelSelection(string targetModel, string targetProvider, string targetEffort = "")
    {
        var level = targetEffort;
        if (string.IsNullOrEmpty(level))
            level = modelOptions.FirstOrDefault(m => m.ModelId == targetModel && m.ProviderId == targetProvider)?.Reasoning?.DefaultValue ?? "";
        return level.Length > 0
            ? new { modelId = targetModel, providerId = targetProvider, options = new { reasoningLevel = level } }
            : (object)new { modelId = targetModel, providerId = targetProvider };
    }

    internal static void ValidatePermissionSelection(AiAgentInstallation installation, string mode, string confirmed, bool changing = true)
    {
        var option = ConfigurationFor(installation).PermissionModes.FirstOrDefault(m => m.Id == mode) ?? throw new AiOperationException("INVALID_PERMISSION_MODE");
        if (changing && option.RequiresConfirmation && confirmed != mode) throw new AiOperationException("PERMISSION_CONFIRMATION_REQUIRED");
    }
    private ReasoningOptions ReasoningFor(string model, string provider = "") =>
        agent.Protocol == "zcode" ? zcodeReasoning : modelOptions.FirstOrDefault(m => m.ModelId == model && m.ProviderId == provider)?.Reasoning
            ?? (model.Length == 0 ? modelOptions.FirstOrDefault(m => m.IsDefault || m.ModelId == "default")?.Reasoning : null)
            ?? (agent.Protocol == "acp" && acpEffortConfig ? acpReasoning : UnknownReasoning());
    private string EffectiveEffort() => reasoningEffort.Length > 0 ? reasoningEffort : ReasoningFor(modelId, providerId).DefaultValue is { Length: > 0 } value ? value : null;
    internal static ReasoningOptions ParseReasoning(JsonElement model, bool claude)
    {
        var values = P(model, claude ? "supportedEffortLevels" : "supportedReasoningEfforts");
        if (claude && P(model, "supportsEffort").ValueKind == JsonValueKind.False) return new("unsupported", Array.Empty<EffortOption>());
        if (values.ValueKind != JsonValueKind.Array) return UnknownReasoning();
        var options = values.EnumerateArray().Select(v => new EffortOption(claude && v.ValueKind == JsonValueKind.String ? v.GetString() : S(v, "reasoningEffort"), claude ? "" : Clip(S(v, "description"), 300)))
            .Where(v => ValidOption(v.Value)).DistinctBy(v => v.Value).Take(20).ToArray();
        var defaultValue = S(model, "defaultReasoningEffort");
        return new(options.Length > 0 ? "available" : "unsupported", options, options.Any(o => o.Value == defaultValue) ? defaultValue : "");
    }
    private async Task InitializeConfigurationAsync(JsonElement initialized)
    {
        if (agent.Protocol is "codex" or "claude") {
            try { var listed = await ReadModelsAsync(initialized); lock (sync) modelOptions = listed.Models; }
            catch (AiOperationException) { settingsNotice = "模型能力暂时不可用，可重试读取；未套用其他模型的推理档位。"; }
        }
        if (agent.Protocol == "codex") {
            try {
                var result = await RpcAsync("configRequirements/read", new { });
                var requirements = P(result, "requirements");
                requirementsKnown = requirements.ValueKind is JsonValueKind.Object or JsonValueKind.Null;
                if (requirementsKnown) codexRequirements = requirements.Clone();
            } catch (AiOperationException) { requirementsKnown = false; }
            if (!importNative && nativePermissions == null && !CodexModeAllowed(permissionMode)) throw new AiOperationException("PERMISSION_MODE_UNAVAILABLE");
        }
        // ACP session/new reports the authoritative options; initialize metadata
        // can be incomplete or differ from the session's current model catalog.
        if (!importNative && nativePermissions == null && reasoningEffort.Length > 0 && agent.Protocol is not ("zcode" or "acp") && !ReasoningFor(modelId, providerId).Options.Any(o => o.Value == reasoningEffort))
            throw new AiOperationException("INVALID_REASONING_EFFORT");
        if (agent.Protocol == "zcode" && reasoningEffort.Length > 0 && !AdvancedConfiguration(agent))
            throw new AiOperationException("INVALID_REASONING_EFFORT");
    }
    internal void UpdateModelOptions(string agentId, ModelList list)
    {
        if (agent.Id == agentId) lock (sync) modelOptions = list.Models;
    }
    internal ModelOption[] CachedModels(string expectedAgentId)
    {
        lock (sync) return agent.Id == expectedAgentId && modelOptions.Length > 0 ? modelOptions.ToArray() : Array.Empty<ModelOption>();
    }
    private void ReadZcodeConfiguration(JsonElement value)
    {
        var settings = P(value, "settings");
        if (settings.ValueKind != JsonValueKind.Object) throw new AiOperationException("SETTINGS_OUTCOME_UNKNOWN");
        var modelContainer = P(settings, "model");
        var model = P(modelContainer, "current");
        var thought = P(settings, "thoughtLevel");
        var available = P(thought, "available");
        var mode = S(P(settings, "mode"), "current");
        var permission = ConfigurationFor(agent).PermissionModes.FirstOrDefault(m => ZcodeMode(m.Id) == mode)?.Id;
        var revisionValue = P(P(value, "runtime"), "stateRevision");
        if (permission == null || available.ValueKind != JsonValueKind.Array ||
            revisionValue.ValueKind != JsonValueKind.Number || !revisionValue.TryGetInt64(out var revision))
            throw new AiOperationException("SETTINGS_OUTCOME_UNKNOWN");
        var options = available.EnumerateArray().Select(o => new EffortOption(S(o, "value"), Clip(S(o, "description"), 300)))
            .Where(o => ValidOption(o.Value)).DistinctBy(o => o.Value).Take(20).ToArray();
        var enabled = P(thought, "enabled").ValueKind == JsonValueKind.True;
        var current = S(thought, "current"); var defaultValue = S(thought, "defaultLevel");
        if (current.Length > 0 && !options.Any(o => o.Value == current)) throw new AiOperationException("SETTINGS_OUTCOME_UNKNOWN");

        // Parse settings.model.available (official ZCode ModelOption schema) when present.
        var currentModelId = S(model, "modelId"); var currentProviderId = S(model, "providerId");
        ModelOption[] parsedModels = null;
        var availableModels = P(modelContainer, "available");
        if (availableModels.ValueKind == JsonValueKind.Array) {
            var rows = new List<ModelOption>(); var keys = new HashSet<string>(StringComparer.Ordinal);
            foreach (var entry in availableModels.EnumerateArray()) {
                if (S(entry, "disabledReason").Length > 0) continue;
                var reference = P(entry, "ref");
                var mid = S(reference, "modelId"); var pid = S(reference, "providerId");
                if (!ValidOption(mid, 200) || !ValidOption(pid, 200) || !keys.Add(pid + "\0" + mid)) continue;
                var label = S(entry, "label"); var providerLabel = S(entry, "providerLabel");
                var display = ValidOption(label, 200) ? label : mid;
                if (ValidOption(providerLabel, 80) && !display.Contains(providerLabel, StringComparison.Ordinal))
                    display = Clip(display + " (" + providerLabel + ")", 200);
                var reasoning = UnknownReasoning();
                var rObj = P(entry, "reasoning");
                var rLevels = P(rObj, "levels");
                if (rLevels.ValueKind == JsonValueKind.Array) {
                    var rOpts = rLevels.EnumerateArray().Select(l => new EffortOption(S(l, "value"), Clip(S(l, "description").Length > 0 ? S(l, "description") : S(l, "label"), 300)))
                        .Where(l => ValidOption(l.Value)).DistinctBy(l => l.Value).Take(20).ToArray();
                    var rDef = S(rObj, "defaultLevel");
                    reasoning = new(rOpts.Length > 0 ? "available" : "unsupported", rOpts, rOpts.Any(o => o.Value == rDef) ? rDef : "");
                }
                rows.Add(new(mid, display, pid, mid == currentModelId && pid == currentProviderId, reasoning));
                if (rows.Count >= 200) break;
            }
            parsedModels = rows.ToArray();
        }
        var commands = P(value, "slashCommands");
        string[] parsedCommands = null;
        if (commands.ValueKind == JsonValueKind.Array) {
            parsedCommands = commands.EnumerateArray().Select(c => S(c, "name")).Where(c => c.Length is > 0 and < 80 && !c.Any(char.IsControl)).Distinct(StringComparer.Ordinal).Take(100).ToArray();
            CaptureAgentCapabilities(value);
        }
        var todos = P(value, "todos");
        var projection = P(value, "projection");
        var sessionTitle = S(P(value, "session"), "title");

        lock (sync) {
            modelId = currentModelId; providerId = currentProviderId; permissionMode = permission;
            zcodeReasoning = new(enabled && options.Length > 0 ? "available" : "unsupported", enabled ? options : Array.Empty<EffortOption>(),
                enabled && options.Any(o => o.Value == defaultValue) ? defaultValue : "");
            reasoningEffort = enabled ? current : "";
            zcodeRevision = revision;
            if (parsedModels != null && parsedModels.Length > 0) modelOptions = parsedModels;
            if (parsedCommands != null) slashCommands = parsedCommands;
            if (todos.ValueKind == JsonValueKind.Array) {
                plan = JsonSerializer.SerializeToElement(todos.EnumerateArray().Take(64).Select(t => new {
                    step = Clip(S(t, "content"), 1000),
                    status = S(t, "status") is "completed" or "in_progress" ? S(t, "status") : "pending"
                }).ToArray());
            }
            if (projection.ValueKind == JsonValueKind.Object) {
                var total = P(projection, "totalTokenCount").TryGetInt64Safe();
                var used = P(projection, "contextUsed").TryGetInt64Safe();
                var window = P(projection, "contextWindow").TryGetInt64Safe();
                if (total > 0 || used > 0 || window > 0)
                    usage = JsonSerializer.SerializeToElement(new { total = new { totalTokens = total > 0 ? total : used }, modelContextWindow = window > 0 ? window : (long?)null });
            }
            if (title.Length == 0 && !string.IsNullOrWhiteSpace(sessionTitle))
                title = Clip(sessionTitle.Replace('\r', ' ').Replace('\n', ' ').Trim(), 80);
        }
    }
}
