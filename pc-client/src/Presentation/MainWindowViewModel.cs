using System.Collections.ObjectModel;
using System.Diagnostics;
using System.Globalization;
using TermLink.Pc.Contracts;
using TermLink.Platform;

namespace TermLink.Presentation;

public abstract class PageViewModel(string key, string title) : ObservableObject
{
    public string Key { get; } = key;
    public string Title { get; } = title;
}

public readonly record struct NavigationMeasurement(
    string FromPage,
    string ToPage,
    TimeSpan Duration,
    DateTimeOffset ObservedAt);

public interface INavigationTelemetry
{
    void Record(NavigationMeasurement measurement);
}

public enum AppearancePreference
{
    System = 0,
    Light = 1,
    Dark = 2,
}

public interface IAppearanceController
{
    AppearancePreference Current { get; }
    void Apply(AppearancePreference preference);
}

public enum UiNoticeSeverity
{
    None = 0,
    Info = 1,
    Success = 2,
    Warning = 3,
    Error = 4,
}

public sealed class ConnectionPageViewModel : ObservableObject
{
    private string summary = PresentationText.ConnectingAgent;
    private string detail = string.Empty;
    private bool remoteAccessEnabled;
    private AgentConnectionState state = AgentConnectionState.Connecting;

    public string Summary { get => summary; internal set => SetProperty(ref summary, value); }
    public string Detail { get => detail; internal set => SetProperty(ref detail, value); }
    public bool RemoteAccessEnabled { get => remoteAccessEnabled; internal set => SetProperty(ref remoteAccessEnabled, value); }
    public AgentConnectionState State { get => state; internal set => SetProperty(ref state, value); }
}

public abstract record SessionRow
{
    internal abstract object Key { get; }
}

public sealed record SessionHeading(string Title) : SessionRow
{
    internal override object Key => (typeof(SessionHeading), Title);
}

public sealed record AiSessionRow(AiSessionSummary Session) : SessionRow
{
    internal override object Key => Session.Id;
    public bool IsRunning => Session.State == "running";
    public bool IsActive => Session.State is "starting" or "idle";
    public bool IsWarning => Session.State is "interrupted" or "suspended" or "approval";
    public bool IsError => Session.State is "error" or "failed" or "disconnected";
}

public sealed record SessionListItemViewModel(
    Guid SessionId,
    string Title,
    string ShellType,
    string StateText,
    string ViewerText,
    string LastActivityText,
    bool IsHealthy,
    bool IsWarning,
    bool IsError,
    bool CanStop) : SessionRow
{
    internal override object Key => SessionId;
    public SessionDataPlaneCarrier Carrier { get; init; }
    [System.Text.Json.Serialization.JsonIgnore]
    public string? TerminalDiagnostic { get; init; }
    public override string ToString() => $"SessionListItemViewModel {{ SessionId = {SessionId} }}";
    public bool HasTerminalDiagnostic => !string.IsNullOrEmpty(TerminalDiagnostic);
    public string CarrierText => PresentationText.SessionCarrier(Carrier);
    public string DetailText => $"{ShellType} · {CarrierText} · {LastActivityText}";
}

public sealed class SessionsPageViewModel : PageViewModel
{
    public SessionsPageViewModel() : base("sessions", PresentationText.Sessions) { }
    public ObservableCollection<ManagedSessionSnapshot> Sessions { get; } = new();
    public ObservableCollection<SessionListItemViewModel> Items { get; } = new();
    public ObservableCollection<SessionListItemViewModel> VisibleItems { get; } = new();
    public ObservableCollection<AiSessionSummary> AiSessions { get; } = new();
    public ObservableCollection<AiSessionSummary> VisibleAiSessions { get; } = new();
    public bool HasAiSessions => VisibleAiSessions.Count > 0;
    public bool HasTerminalSessions => VisibleItems.Count > 0;
    public ObservableCollection<SessionRow> VisibleRows { get; } = new();
    public bool HasVisibleRows => VisibleRows.Count > 0;
    private string search = "";
    public string Search { get => search; set { if (SetProperty(ref search, value)) Filter(); } }
    private string aiStatus = "";
    public string AiStatus { get => aiStatus; internal set => SetProperty(ref aiStatus, value); }
    public bool IsSearching => !string.IsNullOrWhiteSpace(Search);
    public bool HasNoSearchResults => IsSearching && !HasVisibleRows;
    internal void Filter() {
        bool Matches(string value) => value.Contains(Search.Trim(), StringComparison.CurrentCultureIgnoreCase);
        ObservableCollectionDiff.Apply(VisibleItems, Items.Where(item => Matches(item.Title + " " + item.ShellType)).ToArray(), item => item.SessionId);
        ObservableCollectionDiff.Apply(VisibleAiSessions, AiSessions.Where(item => Matches(item.Title + " " + item.Agent + " " + item.Directory)).ToArray(), item => item.Id);

        // A single virtualizing panel owns the scroll offset for both groups.
        var rows = new List<SessionRow>(VisibleAiSessions.Count + VisibleItems.Count + 2);
        if (HasAiSessions)
        {
            rows.Add(new SessionHeading(PresentationText.AiSessions));
            rows.AddRange(VisibleAiSessions.Select(item => new AiSessionRow(item)));
        }
        if (HasTerminalSessions)
        {
            rows.Add(new SessionHeading(PresentationText.TerminalSessions));
            rows.AddRange(VisibleItems);
        }
        ObservableCollectionDiff.Apply(VisibleRows, rows, row => row.Key);
        RaisePropertyChanged(nameof(HasAiSessions));
        RaisePropertyChanged(nameof(HasTerminalSessions));
        RaisePropertyChanged(nameof(HasVisibleRows));
        RaisePropertyChanged(nameof(IsSearching));
        RaisePropertyChanged(nameof(HasNoSearchResults));
    }
}

public sealed record DeviceListItemViewModel(
    Guid DeviceId,
    string Name,
    string DeviceType,
    string TrustState,
    string OnlineState,
    bool Online)
{
    public string DetailText => $"{DeviceType} · {TrustState}";
}

public sealed class DevicesPageViewModel : PageViewModel
{
    public DevicesPageViewModel() : base("devices", PresentationText.Devices) { }
    public ObservableCollection<AccountDeviceSnapshot> Devices { get; } = new();
    public ObservableCollection<DeviceListItemViewModel> Items { get; } = new();
}

public sealed class AccountPageViewModel : ObservableObject
{
    private const string DefaultServerUrl = "https://termlink.kget.cc:8910";
    private string pcName = Environment.MachineName;
    private bool accountLinked;
    private string currentUsername = string.Empty;
    private string currentNickname = string.Empty;
    private string serverUrl = DefaultServerUrl;
    private bool serverUrlDirty;

    public string PcName { get => pcName; set => SetProperty(ref pcName, value); }
    public string ServerUrl
    {
        get => serverUrl;
        set
        {
            if (SetProperty(ref serverUrl, value)) serverUrlDirty = true;
        }
    }
    internal void ApplyServerUrl(string value)
    {
        if (!serverUrlDirty) SetProperty(ref serverUrl, value, nameof(ServerUrl));
    }
    public bool AccountLinked { get => accountLinked; internal set => SetProperty(ref accountLinked, value); }
    public string CurrentUsername
    {
        get => currentUsername;
        internal set
        {
            if (!SetProperty(ref currentUsername, value)) return;
            RaiseAccountIdentityProperties();
        }
    }
    public string CurrentNickname
    {
        get => currentNickname;
        internal set
        {
            if (!SetProperty(ref currentNickname, value)) return;
            RaiseAccountIdentityProperties();
        }
    }
    public string AccountDisplayName => FirstNonEmpty(CurrentNickname, CurrentUsername, PresentationText.Account);
    public string AccountUsernameDisplay => string.IsNullOrWhiteSpace(CurrentUsername) ? string.Empty : $"@{CurrentUsername.Trim()}";
    public string AccountAvatarInitial
    {
        get
        {
            var source = FirstNonEmpty(CurrentNickname, CurrentUsername, PresentationText.Account);
            var initial = StringInfo.GetNextTextElement(source.Trim());
            return initial.Length == 1 ? initial.ToUpperInvariant() : initial;
        }
    }
    private void RaiseAccountIdentityProperties()
    {
        RaisePropertyChanged(nameof(AccountDisplayName));
        RaisePropertyChanged(nameof(AccountUsernameDisplay));
        RaisePropertyChanged(nameof(AccountAvatarInitial));
    }

    private static string FirstNonEmpty(params string[] values) =>
        values.First(value => !string.IsNullOrWhiteSpace(value)).Trim();
}

public sealed class SettingsPageViewModel : PageViewModel
{
    private string platform = string.Empty;
    private string version = string.Empty;
    private string newCommandName = string.Empty;
    private string newExecutable = string.Empty;
    private string newArguments = string.Empty;
    private string? editingCommandId;
    private bool commandEditorOpen;
    private bool newCommandEnabled = true;
    private bool hasUnsavedCommands;
    private string releaseNotes = string.Empty;
    private string releaseNotesTitle = PresentationText.ReleaseNotesHeading;
    private string updateStatusText = PresentationText.UpdateNotChecked;
    private bool terminalIntegrationEditorOpen;
    private bool terminalAddNoLogo = true;
    private bool terminalAddNoProfile;
    private bool canConfigureTerminalIntegration = true;

    public SettingsPageViewModel() : base("settings", PresentationText.Settings)
    {
        AiAgents.CollectionChanged += (_, _) => RefreshVisibleAiAgents();
    }
    public string Platform { get => platform; internal set => SetProperty(ref platform, value); }
    public string Version { get => version; internal set => SetProperty(ref version, value); }
    public string NewCommandName { get => newCommandName; set => SetProperty(ref newCommandName, value); }
    public string NewExecutable { get => newExecutable; set => SetProperty(ref newExecutable, value); }
    public string NewArguments { get => newArguments; set => SetProperty(ref newArguments, value); }
    public bool NewCommandEnabled { get => newCommandEnabled; set => SetProperty(ref newCommandEnabled, value); }
    public string ApplicationVersion { get; internal set; } = "1.0.0.0";
    public string Author { get; internal set; } = "清风惹尘丶";
    public string ReleaseNotes
    {
        get => releaseNotes;
        internal set
        {
            if (SetProperty(ref releaseNotes, value)) RaisePropertyChanged(nameof(HasReleaseNotes));
        }
    }
    public string ReleaseNotesTitle { get => releaseNotesTitle; internal set => SetProperty(ref releaseNotesTitle, value); }
    public string UpdateStatusText { get => updateStatusText; internal set => SetProperty(ref updateStatusText, value); }
    public bool HasReleaseNotes => !string.IsNullOrWhiteSpace(ReleaseNotes);
    public bool TerminalIntegrationEditorOpen
    {
        get => terminalIntegrationEditorOpen;
        internal set => SetProperty(ref terminalIntegrationEditorOpen, value);
    }
    public bool TerminalAddNoLogo
    {
        get => terminalAddNoLogo;
        set => SetProperty(ref terminalAddNoLogo, value);
    }
    public bool TerminalAddNoProfile
    {
        get => terminalAddNoProfile;
        set => SetProperty(ref terminalAddNoProfile, value);
    }
    public bool CanConfigureTerminalIntegration
    {
        get => canConfigureTerminalIntegration;
        internal set => SetProperty(ref canConfigureTerminalIntegration, value);
    }
    public string? EditingCommandId
    {
        get => editingCommandId;
        internal set
        {
            if (!SetProperty(ref editingCommandId, value)) return;
            RaisePropertyChanged(nameof(CommandEditorTitle));
            RaisePropertyChanged(nameof(CommandEditorActionText));
        }
    }
    public string CommandEditorTitle => EditingCommandId is null ? PresentationText.AddCustomCommand : PresentationText.EditCommand;
    public string CommandEditorActionText => EditingCommandId is null ? PresentationText.Add : PresentationText.ApplyCommand;
    public bool CommandEditorOpen { get => commandEditorOpen; internal set => SetProperty(ref commandEditorOpen, value); }
    public bool HasUnsavedCommands { get => hasUnsavedCommands; internal set => SetProperty(ref hasUnsavedCommands, value); }
    public ObservableCollection<AiAgentCapability> AiAgents { get; } = new();
    public ObservableCollection<AiAgentCapability> VisibleAiAgents { get; } = new();
    private string aiAgentSearch = string.Empty;
    private string aiAgentFilter = "all";
    public string AiAgentSearch
    {
        get => aiAgentSearch;
        set
        {
            if (SetProperty(ref aiAgentSearch, value ?? string.Empty))
                RefreshVisibleAiAgents();
        }
    }
    public string AiAgentFilter
    {
        get => aiAgentFilter;
        set
        {
            var normalized = value is "ready" or "missing" ? value : "all";
            if (SetProperty(ref aiAgentFilter, normalized))
            {
                RaisePropertyChanged(nameof(IsAllAiAgentsFilter));
                RaisePropertyChanged(nameof(IsReadyAiAgentsFilter));
                RaisePropertyChanged(nameof(IsMissingAiAgentsFilter));
                RefreshVisibleAiAgents();
            }
        }
    }
    public bool IsAllAiAgentsFilter => aiAgentFilter == "all";
    public bool IsReadyAiAgentsFilter => aiAgentFilter == "ready";
    public bool IsMissingAiAgentsFilter => aiAgentFilter == "missing";
    public bool HasAiAgents => AiAgents.Count > 0;
    public bool HasNoFilteredAiAgents => AiAgents.Count > 0 && VisibleAiAgents.Count == 0;
    public string AllAiAgentsFilterText => $"全部 ({AiAgents.Count})";
    public string ReadyAiAgentsFilterText => $"可用 ({AiAgents.Count(a => a.IsReady)})";
    public string MissingAiAgentsFilterText => $"未就绪 ({AiAgents.Count(a => !a.IsReady)})";
    public ObservableCollection<CapabilityCheck> CapabilityChecks { get; } = new();
    private string capabilityDetectionStatus = "尚未检测";
    public string CapabilityDetectionStatus { get => capabilityDetectionStatus; internal set => SetProperty(ref capabilityDetectionStatus, value); }
    private string agentDetectionStatus = PresentationText.AgentDetectionNotRun;
    public string AgentDetectionStatus { get => agentDetectionStatus; internal set => SetProperty(ref agentDetectionStatus, value); }
    public ObservableCollection<TerminalCommandCapability> TerminalCommands { get; } = new();
    internal List<TerminalCommandCapability> RemovedTerminalCommands { get; } = new();

    internal void RefreshVisibleAiAgents()
    {
        var query = aiAgentSearch.Trim();
        var filtered = AiAgents.Where(a =>
            (aiAgentFilter == "all" || (aiAgentFilter == "ready" ? a.IsReady : !a.IsReady)) &&
            (query.Length == 0 ||
                a.Name.Contains(query, StringComparison.OrdinalIgnoreCase) ||
                a.Id.Contains(query, StringComparison.OrdinalIgnoreCase) ||
                a.Protocol.Contains(query, StringComparison.OrdinalIgnoreCase) ||
                a.StatusBadgeText.Contains(query, StringComparison.OrdinalIgnoreCase))).ToArray();
        ObservableCollectionDiff.Apply(VisibleAiAgents, filtered, item => item.Id);
        RaisePropertyChanged(nameof(HasAiAgents));
        RaisePropertyChanged(nameof(HasNoFilteredAiAgents));
        RaisePropertyChanged(nameof(AllAiAgentsFilterText));
        RaisePropertyChanged(nameof(ReadyAiAgentsFilterText));
        RaisePropertyChanged(nameof(MissingAiAgentsFilterText));
    }
}

public sealed class DiagnosticsPageViewModel : ObservableObject
{
    private string pcId = "-";
    private string revision = "-";
    private string observedAt = "-";
    private string serverOrigin = "-";
    private string capabilities = "-";
    private string lastError = "-";

    public string PcId { get => pcId; internal set => SetProperty(ref pcId, value); }
    public string Revision { get => revision; internal set => SetProperty(ref revision, value); }
    public string ObservedAt { get => observedAt; internal set => SetProperty(ref observedAt, value); }
    public string ServerOrigin { get => serverOrigin; internal set => SetProperty(ref serverOrigin, value); }
    public string Capabilities { get => capabilities; internal set => SetProperty(ref capabilities, value); }
    public string LastError { get => lastError; internal set => SetProperty(ref lastError, value); }
}

public sealed class MainWindowViewModel : ObservableObject, IAsyncDisposable
{
    public static TimeSpan DefaultUpdateCheckInterval => TimeSpan.FromMinutes(30);

    private static readonly string[] SettingsSections = ["general", "account", "capabilities", "agents", "commands", "integration", "diagnostics", "about"];
    private readonly AgentStateStore stateStore;
    private readonly IAgentClient client;
    private readonly IDesktopOperations? desktopOperations;
    private readonly PcPlatform platform;
    private readonly IAppearanceController? appearanceController;
    private readonly IUiDispatcher dispatcher;
    private readonly INavigationTelemetry? navigationTelemetry;
    private readonly CancellationTokenSource lifetimeCancellation = new();
    private readonly SemaphoreSlim updateCheckLock = new(1, 1);
    private readonly TimeSpan updateCheckInterval;
    private readonly TimeSpan noticeAutoDismissDelay;
    private readonly Dictionary<string, PageViewModel> pages;
    private PageViewModel currentPage;
    private string settingsSection = "general";
    private string agentName = "TermLink";
    private string statusText = PresentationText.Pick("正在连接", "Connecting");
    private string operationMessage = string.Empty;
    private UiNoticeSeverity noticeSeverity;
    private string noticeTitle = string.Empty;
    private string noticeDetail = string.Empty;
    private string noticeCode = string.Empty;
    private long noticeVersion;
    private bool confirmationVisible;
    private AiAgentCapability? selectedAgent;
    private string terminalDiagnosticText = string.Empty;
    private string confirmationTitle = string.Empty;
    private string confirmationDetail = string.Empty;
    private TaskCompletionSource<bool>? pendingConfirmation;
    private AppearancePreference appearancePreference;
    private bool accountStateKnown;
    private bool hasAvailableUpdate;
    private string availableUpdateText = string.Empty;
    private bool updateProgressVisible;
    private bool isInstallingUpdate;
    private double updateProgressPercent;
    private string updateProgressText = string.Empty;
    private CancellationTokenSource? updateDownloadCancellation;
    private Task? updatePolling;

    public MainWindowViewModel(
        AgentStateStore stateStore,
        IAgentClient client,
        IUiDispatcher dispatcher,
        PlatformDescriptor descriptor,
        INavigationTelemetry? navigationTelemetry = null,
        IDesktopOperations? desktopOperations = null,
        IAppearanceController? appearanceController = null,
        string applicationVersion = "1.0.0.0",
        string author = "清风惹尘丶",
        TimeSpan? updateCheckInterval = null,
        TimeSpan? noticeAutoDismissDelay = null)
    {
        this.stateStore = stateStore ?? throw new ArgumentNullException(nameof(stateStore));
        this.client = client ?? throw new ArgumentNullException(nameof(client));
        this.dispatcher = dispatcher ?? throw new ArgumentNullException(nameof(dispatcher));
        this.navigationTelemetry = navigationTelemetry;
        this.desktopOperations = desktopOperations;
        this.appearanceController = appearanceController;
        this.updateCheckInterval = updateCheckInterval ?? DefaultUpdateCheckInterval;
        if (this.updateCheckInterval <= TimeSpan.Zero)
            throw new ArgumentOutOfRangeException(nameof(updateCheckInterval));
        this.noticeAutoDismissDelay = noticeAutoDismissDelay ?? TimeSpan.FromSeconds(5);
        if (this.noticeAutoDismissDelay <= TimeSpan.Zero)
            throw new ArgumentOutOfRangeException(nameof(noticeAutoDismissDelay));
        appearancePreference = appearanceController?.Current ?? AppearancePreference.System;
        ArgumentNullException.ThrowIfNull(descriptor);
        platform = descriptor.Platform;

        Connection = new ConnectionPageViewModel();
        Sessions = new SessionsPageViewModel();
        Devices = new DevicesPageViewModel();
        Account = new AccountPageViewModel();
        Diagnostics = new DiagnosticsPageViewModel();
        Settings = new SettingsPageViewModel
        {
            Platform = $"{descriptor.Platform} · {descriptor.Architecture} · {descriptor.PlatformVersion}",
            ApplicationVersion = applicationVersion,
            Author = author,
        };
        Settings.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName is nameof(SettingsPageViewModel.CommandEditorOpen) or
                nameof(SettingsPageViewModel.TerminalIntegrationEditorOpen))
                RaisePropertyChanged(nameof(BlockingOverlayVisible));
        };
        if (platform == PcPlatform.MacOS && !SupportsAutomaticUpdates) Settings.UpdateStatusText = PresentationText.MacManualUpdateDetail;
        pages = new PageViewModel[] { Devices, Sessions, Settings }
            .ToDictionary(page => page.Key, StringComparer.Ordinal);
        currentPage = Devices;

        NavigateCommand = new AsyncCommand((parameter, _) =>
        {
            Navigate(parameter as string);
            return Task.CompletedTask;
        });
        SelectSettingsSectionCommand = new AsyncCommand((parameter, _) =>
        {
            SelectSettingsSection(parameter as string);
            return Task.CompletedTask;
        });
        SelectAiAgentFilterCommand = new AsyncCommand((parameter, _) =>
        {
            Settings.AiAgentFilter = parameter as string ?? "all";
            return Task.CompletedTask;
        });
        SetAppearanceCommand = new AsyncCommand((parameter, _) =>
        {
            if (Enum.TryParse<AppearancePreference>(parameter as string, true, out var preference))
                SetAppearance(preference);
            return Task.CompletedTask;
        });
        DetectAiAgentsCommand = new AsyncCommand((_, token) => DetectAiAgentsAsync(token), _ => client.SupportsAiAgentDetection && DetectCapabilitiesCommand?.IsRunning != true);
        DetectCapabilitiesCommand = new AsyncCommand((_, token) => DetectCapabilitiesAsync(token), _ => client.SupportsCapabilityDetection && !DetectAiAgentsCommand.IsRunning);
        OpenCapabilityActionCommand = new AsyncCommand(async (parameter, token) =>
        {
            if (parameter is not string action) return;
            if (action == "account") { Navigate("settings"); SelectSettingsSection("account"); return; }
            if (SupportsMacIntegration && Enum.TryParse<DesktopPlatformAction>(action, out var target) && Enum.IsDefined(target))
                await RunDesktopOperationAsync(t => RequireDesktopOperations().PerformPlatformActionAsync(target, t), token).ConfigureAwait(false);
        });
        RefreshCommand = new AsyncCommand((_, cancellationToken) => RefreshAsync(cancellationToken));
        SetRemoteAccessCommand = new AsyncCommand((parameter, cancellationToken) =>
            SetRemoteAccessAsync(ParseBoolean(parameter), cancellationToken));
        RetryConnectionCommand = new AsyncCommand((_, cancellationToken) =>
            MutateAsync(client.RetryConnectionAsync, PresentationText.RetryRequested, cancellationToken));
        OpenAccountSettingsCommand = new AsyncCommand((_, _) =>
        {
            Navigate("settings");
            SelectSettingsSection("account");
            return Task.CompletedTask;
        });
        OpenAboutUpdatesCommand = new AsyncCommand((_, _) =>
        {
            Navigate("settings");
            SelectSettingsSection("about");
            return Task.CompletedTask;
        });
        StartTerminalCommand = new AsyncCommand((_, token) => MutateAsync(async ct => {
            await client.StartTerminalAsync(TerminalShell, TerminalDirectory, ct);
        }, PresentationText.Pick("终端已创建，可从手机连接。", "Terminal created. Connect from your phone."), token));
        StopSessionCommand = new AsyncCommand((parameter, cancellationToken) =>
            parameter is Guid sessionId ? StopSessionAsync(sessionId, cancellationToken) : Task.CompletedTask);
        GrantDeviceCommand = new AsyncCommand((parameter, cancellationToken) =>
            parameter is Guid deviceId
                ? MutateAsync(token => client.GrantDeviceAsync(deviceId, "CONTROL", token), PresentationText.DeviceGranted, cancellationToken)
                : Task.CompletedTask);
        RevokeDeviceCommand = new AsyncCommand((parameter, cancellationToken) =>
            parameter is Guid deviceId ? RevokeDeviceAsync(deviceId, cancellationToken) : Task.CompletedTask);
        BeginAccountAuthorizationCommand = new AsyncCommand((_, cancellationToken) =>
            BeginAccountAuthorizationAsync(cancellationToken));
        CancelAccountAuthorizationCommand = new AsyncCommand((_, token) => ControlBrowserAuthorizationAsync(true, token));
        ReopenAccountAuthorizationCommand = new AsyncCommand((_, token) => ControlBrowserAuthorizationAsync(false, token));
        ConfigureServerCommand = new AsyncCommand((_, cancellationToken) =>
            ConfigureServerAsync(cancellationToken));
        SignOutCommand = new AsyncCommand((_, cancellationToken) => SignOutAsync(cancellationToken));
        OpenTerminalCommandEditorCommand = new AsyncCommand((parameter, _) =>
        {
            OpenTerminalCommandEditor(parameter as TerminalCommandCapability);
            return Task.CompletedTask;
        }, _ => SupportsTerminalCommandEditing);
        AddTerminalCommandCommand = new AsyncCommand((_, _) =>
        {
            CommitTerminalCommandEditor();
            return Task.CompletedTask;
        }, _ => SupportsTerminalCommandEditing);
        CancelTerminalCommandEditorCommand = new AsyncCommand((_, _) =>
        {
            CloseTerminalCommandEditor();
            return Task.CompletedTask;
        });
        RemoveTerminalCommandCommand = new AsyncCommand((parameter, _) =>
        {
            RemoveTerminalCommand(parameter as TerminalCommandCapability);
            return Task.CompletedTask;
        }, _ => SupportsTerminalCommandEditing);
        SaveTerminalCommandsCommand = new AsyncCommand((_, cancellationToken) => SaveTerminalCommandsAsync(cancellationToken), _ => SupportsTerminalCommandEditing);
        CheckForUpdatesCommand = new AsyncCommand((_, cancellationToken) =>
            CheckForUpdatesAsync(interactive: true, showNotice: true, cancellationToken), _ => SupportsAutomaticUpdates);
        UpdateActionCommand = new AsyncCommand((_, cancellationToken) =>
            CheckForUpdatesAsync(interactive: true, showNotice: true, cancellationToken), _ => SupportsAutomaticUpdates);
        OpenDiagnosticsDirectoryCommand = new AsyncCommand((_, cancellationToken) =>
            RunDesktopOperationAsync(token => RequireDesktopOperations().OpenDiagnosticsDirectoryAsync(token), cancellationToken));
        ShowTerminalDiagnosticCommand = new AsyncCommand((parameter, _) => {
            if (parameter is SessionListItemViewModel item && item.HasTerminalDiagnostic && !BlockingOverlayVisible)
                TerminalDiagnosticText = item.TerminalDiagnostic!;
            return Task.CompletedTask;
        });
        CloseTerminalDiagnosticCommand = new AsyncCommand((_, _) => { TerminalDiagnosticText = string.Empty; return Task.CompletedTask; });
        OpenSessionDirectoryCommand = new AsyncCommand((path, token) => RunDesktopOperationAsync(t => RequireDesktopOperations().OpenSessionDirectoryAsync(path as string ?? "", t), token));
        ShowAgentDetailsCommand = new AsyncCommand((parameter, _) =>
        {
            if (!BlockingOverlayVisible && parameter is AiAgentCapability agent)
            {
                ClearNotice();
                SelectedAgent = agent;
            }
            return Task.CompletedTask;
        });
        CloseAgentDetailsCommand = new AsyncCommand((_, _) =>
        {
            SelectedAgent = null;
            return Task.CompletedTask;
        });
        OpenAgentHelpCommand = new AsyncCommand((id, token) => RunDesktopOperationAsync(t => RequireDesktopOperations().OpenAgentHelpAsync(id as string ?? "", t), token));
        RepairTerminalIntegrationCommand = new AsyncCommand((_, cancellationToken) =>
            RunDesktopOperationAsync(token => RequireDesktopOperations().RepairTerminalIntegrationAsync(token), cancellationToken), _ => SupportsWindowsTerminalIntegration);
        OpenTerminalIntegrationSettingsCommand = new AsyncCommand((_, cancellationToken) =>
            OpenTerminalIntegrationSettingsAsync(cancellationToken), _ => SupportsWindowsTerminalIntegration);
        PerformPlatformActionCommand = new AsyncCommand((parameter, token) =>
            Enum.TryParse<DesktopPlatformAction>(parameter as string, out var action)
                ? RunDesktopOperationAsync(t => RequireDesktopOperations().PerformPlatformActionAsync(action, t), token)
                : Task.CompletedTask, _ => SupportsMacIntegration);
        SaveTerminalIntegrationSettingsCommand = new AsyncCommand((_, cancellationToken) =>
            SaveTerminalIntegrationSettingsAsync(cancellationToken));
        CancelTerminalIntegrationSettingsCommand = new AsyncCommand((_, _) =>
        {
            Settings.TerminalIntegrationEditorOpen = false;
            return Task.CompletedTask;
        });
        DismissNoticeCommand = new AsyncCommand((_, _) =>
        {
            ClearNotice();
            return Task.CompletedTask;
        });
        ConfirmPendingActionCommand = new AsyncCommand((_, _) =>
        {
            pendingConfirmation?.TrySetResult(true);
            return Task.CompletedTask;
        });
        CancelPendingActionCommand = new AsyncCommand((_, _) =>
        {
            pendingConfirmation?.TrySetResult(false);
            return Task.CompletedTask;
        });
        CancelUpdateDownloadCommand = new AsyncCommand((_, _) =>
        {
            try { Volatile.Read(ref updateDownloadCancellation)?.Cancel(); }
            catch (ObjectDisposedException) { }
            return Task.CompletedTask;
        }, _ => !IsInstallingUpdate);
        stateStore.Changed += StateChanged;
        stateStore.RefreshFailed += RefreshFailed;
    }

    public ConnectionPageViewModel Connection { get; }
    public SessionsPageViewModel Sessions { get; }
    public DevicesPageViewModel Devices { get; }
    public AccountPageViewModel Account { get; }
    public SettingsPageViewModel Settings { get; }
    public DiagnosticsPageViewModel Diagnostics { get; }
    public AsyncCommand NavigateCommand { get; }
    public AsyncCommand SelectSettingsSectionCommand { get; }
    public AsyncCommand SelectAiAgentFilterCommand { get; }
    public AsyncCommand SetAppearanceCommand { get; }
    public AsyncCommand DetectAiAgentsCommand { get; }
    public AsyncCommand DetectCapabilitiesCommand { get; }
    public AsyncCommand OpenCapabilityActionCommand { get; }
    public bool SupportsCapabilityDetection => client.SupportsCapabilityDetection;
    public bool SupportsTerminalCommandEditing => client.SupportsTerminalCommandEditing;
    public bool UsesPosixCommandArguments => platform == PcPlatform.MacOS;
    public string StopSessionText => platform == PcPlatform.MacOS ? PresentationText.EndSession : PresentationText.StopSession;
    public string CommandArgumentsHelp => PresentationText.PosixCommandArgumentsHelp;
    public bool SupportsAutomaticUpdates => desktopOperations?.SupportsAutomaticUpdates == true;
    public bool SupportsWindowsTerminalIntegration => platform == PcPlatform.Windows && desktopOperations?.SupportsWindowsTerminalIntegration == true;
    public bool SupportsMacIntegration => platform == PcPlatform.MacOS && desktopOperations?.SupportsMacIntegration == true;
    public bool IsPortableHost => platform is PcPlatform.MacOS or PcPlatform.Linux;
    public string RemoteAccessTitle => IsPortableHost ? PresentationText.ServerConnection : PresentationText.RemoteAccess;
    public string RemoteAccessDetail => platform == PcPlatform.MacOS
        ? PresentationText.Pick("登录后自动通过 Relay 连接，网络恢复时会自动重试。", "Connects through Relay after sign-in and retries automatically when the network returns.")
        : IsPortableHost ? PresentationText.PortableConnectionDetail : PresentationText.RemoteAccessDetail;
    public string EnableRemoteAccessText => platform == PcPlatform.MacOS ? PresentationText.ResumeAutoConnect : PresentationText.Enable;
    public string DisableRemoteAccessText => platform == PcPlatform.MacOS ? PresentationText.PauseAutoConnect : PresentationText.Stop;
    public bool CanOpenConnectionSignIn => platform == PcPlatform.MacOS ? IsAccountSignedOut : RequiresReauthentication;
    public string ConnectionSignInText => platform == PcPlatform.MacOS ? AccountActionText : PresentationText.SignInAgain;
    public string EmptySessionsDetail => platform == PcPlatform.MacOS
        ? PresentationText.Pick("创建终端后从手机 CLI 页面连接；AI 会话可在手机 AI 页面创建和管理。", "Create a terminal here, then connect from the phone CLI page. Create and manage AI sessions on the phone AI page.")
        : IsPortableHost ? PresentationText.PortableSessionsDetail : PresentationText.NoSessionsDetail;
    public string CommandsDetail => UsesPosixCommandArguments && SupportsTerminalCommandEditing ? PresentationText.PosixCommandsDetail :
        SupportsTerminalCommandEditing ? PresentationText.CommandsDetail : PresentationText.PortableCommandsDetail;
    public string AiDetectionDetail => platform == PcPlatform.MacOS
        ? PresentationText.Pick("检测本机已安装的原生协议与 ACP AI Agent。各 Agent 使用独立账号运行时目录（部分依赖系统钥匙串的 CLI 受系统登录态约束）；程序已安装不等于模型已授权。", "Detects locally installed native and ACP AI Agents. Each Agent uses an account-isolated runtime directory (CLIs using the OS keychain remain bound to the local sign-in); installation does not verify model authorization.")
        : IsPortableHost ? PresentationText.PortableDetectionDetail : PresentationText.AgentDetectionDetail;
    public string UpdateSafetyDetail => platform == PcPlatform.MacOS
        ? SupportsAutomaticUpdates ? PresentationText.MacAutomaticUpdateDetail : PresentationText.MacManualUpdateDetail
        : PresentationText.UpdateSafetyDetail;
    public event EventHandler? UpdateInstalled;
    public AsyncCommand RefreshCommand { get; }
    public AsyncCommand SetRemoteAccessCommand { get; }
    public AsyncCommand RetryConnectionCommand { get; }
    public AsyncCommand OpenAccountSettingsCommand { get; }
    public AsyncCommand OpenAboutUpdatesCommand { get; }
    public AsyncCommand StopSessionCommand { get; }
    public AsyncCommand StartTerminalCommand { get; }
    public bool SupportsTerminalCreation => platform == PcPlatform.MacOS && client.SupportsTerminalCreation;
    public ObservableCollection<TerminalCommandCapability> AvailableTerminalCommands { get; } = new();
    private string terminalShell = "zsh";
    public string TerminalShell { get => terminalShell; set => SetProperty(ref terminalShell, value); }
    private string terminalDirectory = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
    public string TerminalDirectory { get => terminalDirectory; set => SetProperty(ref terminalDirectory, value); }
    public AsyncCommand ShowTerminalDiagnosticCommand { get; }
    public AsyncCommand CloseTerminalDiagnosticCommand { get; }
    public AsyncCommand GrantDeviceCommand { get; }
    public AsyncCommand RevokeDeviceCommand { get; }
    public AsyncCommand BeginAccountAuthorizationCommand { get; }
    public AsyncCommand CancelAccountAuthorizationCommand { get; }
    public AsyncCommand ReopenAccountAuthorizationCommand { get; }
    public bool SupportsBrowserAuthorizationControls => client.SupportsBrowserAuthorizationControls;
    public bool SupportsBrowserAuthorizationCancellation => client.SupportsBrowserAuthorizationCancellation;
    public AsyncCommand ConfigureServerCommand { get; }
    public AsyncCommand SignOutCommand { get; }
    public AsyncCommand OpenTerminalCommandEditorCommand { get; }
    public AsyncCommand AddTerminalCommandCommand { get; }
    public AsyncCommand CancelTerminalCommandEditorCommand { get; }
    public AsyncCommand RemoveTerminalCommandCommand { get; }
    public AsyncCommand SaveTerminalCommandsCommand { get; }
    public AsyncCommand CheckForUpdatesCommand { get; }
    public AsyncCommand UpdateActionCommand { get; }
    public AsyncCommand OpenDiagnosticsDirectoryCommand { get; }
    public AsyncCommand OpenSessionDirectoryCommand { get; }
    public AsyncCommand ShowAgentDetailsCommand { get; }
    public AsyncCommand CloseAgentDetailsCommand { get; }
    public AsyncCommand OpenAgentHelpCommand { get; }
    public AsyncCommand RepairTerminalIntegrationCommand { get; }
    public AsyncCommand OpenTerminalIntegrationSettingsCommand { get; }
    public AsyncCommand PerformPlatformActionCommand { get; }
    public AsyncCommand SaveTerminalIntegrationSettingsCommand { get; }
    public AsyncCommand CancelTerminalIntegrationSettingsCommand { get; }
    public AsyncCommand DismissNoticeCommand { get; }
    public AsyncCommand ConfirmPendingActionCommand { get; }
    public AsyncCommand CancelPendingActionCommand { get; }
    public AsyncCommand CancelUpdateDownloadCommand { get; }
    public IReadOnlyCollection<PageViewModel> Pages => pages.Values;
    public PageViewModel CurrentPage { get => currentPage; private set => SetProperty(ref currentPage, value); }
    public bool IsConnectionPageSelected => IsDevicesPageSelected;
    public bool IsDevicesPageSelected => ReferenceEquals(CurrentPage, Devices);
    public bool IsSessionsPageSelected => ReferenceEquals(CurrentPage, Sessions);
    public bool IsSettingsPageSelected => ReferenceEquals(CurrentPage, Settings);
    public bool IsAccountPageSelected => IsSettingsPageSelected && IsAccountSettingsSelected;
    public bool IsDiagnosticsPageSelected => IsSettingsPageSelected && IsDiagnosticsSettingsSelected;
    public string SettingsSection => settingsSection;
    public bool IsGeneralSettingsSelected => settingsSection == "general";
    public bool IsAccountSettingsSelected => settingsSection == "account";
    public bool IsAgentsSettingsSelected => settingsSection == "agents";
    public bool IsCapabilitiesSettingsSelected => settingsSection == "capabilities";
    public bool IsCommandsSettingsSelected => settingsSection == "commands";
    public bool IsIntegrationSettingsSelected => settingsSection == "integration";
    public bool IsDiagnosticsSettingsSelected => settingsSection == "diagnostics";
    public bool IsAboutSettingsSelected => settingsSection == "about";
    public string CurrentSettingsSectionTitle => settingsSection switch
    {
        "account" => PresentationText.Account,
        "agents" => "AI Agent",
        "capabilities" => PresentationText.CapabilityDetection,
        "commands" => PresentationText.Commands,
        "integration" => PresentationText.Integration,
        "diagnostics" => PresentationText.Diagnostics,
        "about" => PresentationText.About,
        _ => PresentationText.General,
    };
    public string CurrentPageSubtitle => AgentUnavailable ? PresentationText.AgentStateUnknown : CurrentPage.Key switch
    {
        "devices" => PresentationText.DeviceHeaderSummary(RemoteAccessStatusText, ActiveSessionCount),
        "sessions" => SessionCountText,
        "settings" => CurrentSettingsSectionTitle,
        _ => PresentationText.Console,
    };
    public string AgentName { get => agentName; private set => SetProperty(ref agentName, value); }
    public string StatusText { get => statusText; private set => SetProperty(ref statusText, value); }
    public string OperationMessage { get => operationMessage; private set => SetProperty(ref operationMessage, value); }
    public UiNoticeSeverity NoticeSeverity { get => noticeSeverity; private set => SetProperty(ref noticeSeverity, value); }
    public string NoticeTitle { get => noticeTitle; private set => SetProperty(ref noticeTitle, value); }
    public string NoticeDetail { get => noticeDetail; private set => SetProperty(ref noticeDetail, value); }
    public string NoticeCode { get => noticeCode; private set => SetProperty(ref noticeCode, value); }
    public bool HasNotice => NoticeSeverity != UiNoticeSeverity.None;
    public bool IsInfoNotice => NoticeSeverity == UiNoticeSeverity.Info;
    public bool IsSuccessNotice => NoticeSeverity == UiNoticeSeverity.Success;
    public bool IsWarningNotice => NoticeSeverity == UiNoticeSeverity.Warning;
    public bool IsErrorNotice => NoticeSeverity == UiNoticeSeverity.Error;
    public bool ConfirmationVisible { get => confirmationVisible; private set { if (SetProperty(ref confirmationVisible, value)) RaisePropertyChanged(nameof(BlockingOverlayVisible)); } }
    public AiAgentCapability? SelectedAgent
    {
        get => selectedAgent;
        private set
        {
            if (!SetProperty(ref selectedAgent, value)) return;
            RaisePropertyChanged(nameof(AgentDetailsVisible));
            RaisePropertyChanged(nameof(AgentDirectory));
            RaisePropertyChanged(nameof(BlockingOverlayVisible));
        }
    }
    public bool AgentDetailsVisible => SelectedAgent is not null;
    public string? AgentDirectory => SelectedAgent is { HasPath: true } agent ? Path.GetDirectoryName(agent.Path) : null;
    public bool BlockingOverlayVisible => AgentDetailsVisible || ConfirmationVisible || UpdateProgressVisible || TerminalDiagnosticVisible || Settings.CommandEditorOpen || Settings.TerminalIntegrationEditorOpen;
    public string TerminalDiagnosticText {
        get => terminalDiagnosticText;
        private set { if (SetProperty(ref terminalDiagnosticText, value)) {
            RaisePropertyChanged(nameof(TerminalDiagnosticVisible)); RaisePropertyChanged(nameof(BlockingOverlayVisible));
        } }
    }
    public bool TerminalDiagnosticVisible => TerminalDiagnosticText.Length > 0;
    public string ConfirmationTitle { get => confirmationTitle; private set => SetProperty(ref confirmationTitle, value); }
    public string ConfirmationDetail { get => confirmationDetail; private set => SetProperty(ref confirmationDetail, value); }
    public bool ConfirmationDanger { get; private set; } = true;
    public string ConfirmationAction { get; private set; } = PresentationText.ConfirmAction;
    public string ConfirmationCancel { get; private set; } = PresentationText.Cancel;
    public AppearancePreference AppearancePreference { get => appearancePreference; private set => SetProperty(ref appearancePreference, value); }
    public bool IsSystemAppearance => AppearancePreference == AppearancePreference.System;
    public bool IsLightAppearance => AppearancePreference == AppearancePreference.Light;
    public bool IsDarkAppearance => AppearancePreference == AppearancePreference.Dark;
    public bool IsConnected => Connection.State == AgentConnectionState.Connected;
    public bool IsConnectionBusy => Connection.State is AgentConnectionState.Connecting or AgentConnectionState.Reconnecting;
    public bool IsServerDisconnected => !IsConnected && !IsConnectionBusy;
    public string ServerConnectionToolTip => string.IsNullOrWhiteSpace(Connection.Detail)
        ? StatusText
        : $"{StatusText} · {Connection.Detail}";
    public bool CanRetryConnection => platform != PcPlatform.MacOS && (!IsPortableHost || Connection.RemoteAccessEnabled) &&
        Connection.State is AgentConnectionState.Offline or AgentConnectionState.Faulted;
    public bool CanEnableRemoteAccess => !Connection.RemoteAccessEnabled && Account.AccountLinked &&
        !RequiresReauthentication && !AgentUnavailable && (IsConnected || IsPortableHost);
    public bool CanDisableRemoteAccess => Connection.RemoteAccessEnabled && !RequiresReauthentication;
    public string RemoteAccessStatusText => IsPortableHost
        ? (Connection.RemoteAccessEnabled ? PresentationText.RelayEnabled : PresentationText.RelayDisabled)
        : Connection.RemoteAccessEnabled ? PresentationText.RemoteAccessOn : PresentationText.RemoteAccessOff;
    public int ActiveSessionCount => Sessions.Sessions.Count(session => session.State is ManagedSessionState.Starting or ManagedSessionState.Connected or ManagedSessionState.Disconnected);
    public string SessionCountText => Sessions.AiSessions.Count > 0
        ? PresentationText.SessionTypeCounts(Sessions.Items.Count, Sessions.AiSessions.Count)
        : PresentationText.SessionCount(Sessions.Items.Count);
    public int OnlineDeviceCount => Devices.Devices.Count(device => device.Online);
    public bool HasSessions => Sessions.Items.Count > 0 || Sessions.AiSessions.Count > 0;
    public bool HasNoSessions => !AgentUnavailable && !HasSessions;
    public bool HasDevices => Devices.Items.Count > 0;
    public bool HasNoDevices => !HasDevices;
    public bool RequiresReauthentication => Connection.State == AgentConnectionState.ReauthenticationRequired;
    public bool IsAccountStateKnown => accountStateKnown;
    private bool agentUnavailable;
    public bool AgentUnavailable => agentUnavailable;
    public bool IsAccountStateLoading => !IsAccountStateKnown && !AgentUnavailable;
    public bool HasMacAuthorizationGuidance => platform == PcPlatform.MacOS;
    public string AccountLoadingDetail => PresentationText.Pick(
        "正在建立安全的本机连接。如 macOS 要求钥匙串授权，请在系统弹窗中确认。刷新会等待当前请求，授权完成前账户与会话状态待确认。",
        "Establishing a secure local connection. If macOS requests Keychain access, respond in the system dialog. Refresh waits for the current request; account and session status remain unconfirmed.");
    public bool IsAccountLinked => IsAccountStateKnown && Account.AccountLinked && !RequiresReauthentication;
    public bool IsAccountSignedOut => IsAccountStateKnown && !IsAccountLinked;
    public string AccountStateTitle => RequiresReauthentication
        ? PresentationText.AuthenticationExpired
        : PresentationText.AccountSignedOut;
    public string AccountStateDetail => RequiresReauthentication
        ? PresentationText.AuthenticationExpiredDetail
        : PresentationText.SignInDetail;
    public string AccountActionText => RequiresReauthentication ? PresentationText.SignInAgain : PresentationText.Login;
    public bool HasAvailableUpdate
    {
        get => hasAvailableUpdate;
        private set
        {
            if (!SetProperty(ref hasAvailableUpdate, value)) return;
            RaisePropertyChanged(nameof(UpdateActionText));
        }
    }
    public string AvailableUpdateText { get => availableUpdateText; private set => SetProperty(ref availableUpdateText, value); }
    public string UpdateActionText => HasAvailableUpdate ? PresentationText.StartUpdate : PresentationText.CheckUpdates;
    public bool UpdateProgressVisible { get => updateProgressVisible; private set { if (SetProperty(ref updateProgressVisible, value)) RaisePropertyChanged(nameof(BlockingOverlayVisible)); } }
    public bool IsInstallingUpdate { get => isInstallingUpdate; private set => SetProperty(ref isInstallingUpdate, value); }
    public double UpdateProgressPercent { get => updateProgressPercent; private set => SetProperty(ref updateProgressPercent, value); }
    public string UpdateProgressText { get => updateProgressText; private set => SetProperty(ref updateProgressText, value); }

    public void Start()
    {
        stateStore.Start();
        if (SupportsAutomaticUpdates)
            updatePolling ??= PollForUpdatesAsync(lifetimeCancellation.Token);
    }

    public void Navigate(string? key)
    {
        if (key is "connection") key = "devices";
        if (key is "account" or "diagnostics" or "agents")
        {
            SelectSettingsSection(key);
            key = "settings";
        }
        if (key is null || !pages.TryGetValue(key, out var page) || ReferenceEquals(page, CurrentPage)) return;
        var fromPage = CurrentPage.Key;
        var startedAt = Stopwatch.GetTimestamp();
        CurrentPage = page;
        RaiseNavigationProperties();
        navigationTelemetry?.Record(new NavigationMeasurement(
            fromPage,
            page.Key,
            Stopwatch.GetElapsedTime(startedAt),
            DateTimeOffset.UtcNow));
    }

    public void SelectSettingsSection(string? key)
    {
        if (key is null || !SettingsSections.Contains(key, StringComparer.Ordinal) || settingsSection == key) return;
        settingsSection = key;
        RaisePropertyChanged(nameof(SettingsSection));
        RaisePropertyChanged(nameof(IsGeneralSettingsSelected));
        RaisePropertyChanged(nameof(IsAccountSettingsSelected));
        RaisePropertyChanged(nameof(IsCommandsSettingsSelected));
        RaisePropertyChanged(nameof(IsAgentsSettingsSelected));
        RaisePropertyChanged(nameof(IsCapabilitiesSettingsSelected));
        if (IsCapabilitiesSettingsSelected && Settings.CapabilityChecks.Count == 0) DetectCapabilitiesCommand.Execute(null);
        if (IsAgentsSettingsSelected && Settings.AiAgents.Count == 0) DetectAiAgentsCommand.Execute(null);
        RaisePropertyChanged(nameof(IsIntegrationSettingsSelected));
        RaisePropertyChanged(nameof(IsDiagnosticsSettingsSelected));
        RaisePropertyChanged(nameof(IsAboutSettingsSelected));
        RaisePropertyChanged(nameof(IsAccountPageSelected));
        RaisePropertyChanged(nameof(IsDiagnosticsPageSelected));
        RaisePropertyChanged(nameof(CurrentSettingsSectionTitle));
        RaisePropertyChanged(nameof(CurrentPageSubtitle));
    }

    private void SetAppearance(AppearancePreference preference)
    {
        appearanceController?.Apply(preference);
        AppearancePreference = preference;
        RaisePropertyChanged(nameof(IsSystemAppearance));
        RaisePropertyChanged(nameof(IsLightAppearance));
        RaisePropertyChanged(nameof(IsDarkAppearance));
    }

    private bool CanLaunchCommand(TerminalCommandCapability command)
    {
        if (!command.Enabled) return false;
        if (platform == PcPlatform.Windows) return true;
        if (!Path.IsPathFullyQualified(command.Executable) || !File.Exists(command.Executable)) return false;
        if (OperatingSystem.IsWindows()) return false;
        try { return (File.GetUnixFileMode(command.Executable) &
            (UnixFileMode.UserExecute | UnixFileMode.GroupExecute | UnixFileMode.OtherExecute)) != 0; }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or ArgumentException) { return false; }
    }

    private void StateChanged(object? sender, AgentStatusSnapshot snapshot) =>
        _ = dispatcher.InvokeAsync(() => Apply(snapshot));

    private void RefreshFailed(object? sender, Exception error) => _ = dispatcher.InvokeAsync(() =>
    {
        agentUnavailable = true;
        accountStateKnown = false;
        Connection.State = AgentConnectionState.Offline;
        Connection.RemoteAccessEnabled = false;
        Connection.Detail = LocalizeFailure(ErrorCode(error), error.Message).Detail;
        StatusText = PresentationText.AgentStateUnknown;
        RaisePropertyChanged(nameof(AgentUnavailable));
        RaiseStatusProperties();
        RaiseAccountStateProperties();
    });

    private void Apply(AgentStatusSnapshot snapshot)
    {
        agentUnavailable = !snapshot.StatusKnown;
        RaisePropertyChanged(nameof(AgentUnavailable));
        if (agentUnavailable)
        {
            Connection.State = AgentConnectionState.Offline;
            Connection.RemoteAccessEnabled = false;
            Connection.Detail = LocalizeFailure(snapshot.LastErrorCode, snapshot.LastErrorDetail).Detail;
            StatusText = PresentationText.Pick("本机 Agent 状态待确认", "Local Agent status unavailable");
            accountStateKnown = false;
            ObservableCollectionDiff.Apply(Sessions.Items, Sessions.Items.Select(item => item with {
                StateText = PresentationText.Pick("待确认", "Unknown"), CanStop = false, IsHealthy = false, IsWarning = true
            }).ToArray(), item => item.SessionId);
            Sessions.AiSessions.Clear(); Sessions.AiStatus = PresentationText.AgentStateUnknown; Sessions.Filter();
            RaiseStatusProperties(); RaiseAccountStateProperties();
            return;
        }
        AgentName = snapshot.Identity.Name;
        StatusText = LocalizeConnectionState(snapshot.ConnectionState);
        Connection.State = snapshot.ConnectionState;
        Connection.Summary = StatusText;
        Connection.Detail = string.IsNullOrWhiteSpace(snapshot.LastErrorDetail)
            ? snapshot.ServerOrigin
            : LocalizeFailure(snapshot.LastErrorCode, snapshot.LastErrorDetail).Detail;
        Connection.RemoteAccessEnabled = snapshot.RemoteAccessEnabled;
        Settings.Version = snapshot.Identity.AgentVersion;
        Account.AccountLinked = snapshot.AccountLinked;
        Account.CurrentUsername = snapshot.AccountUsername;
        Account.CurrentNickname = snapshot.AccountNickname;
        if (!string.IsNullOrWhiteSpace(snapshot.ServerOrigin))
            Account.ApplyServerUrl(snapshot.ServerOrigin);
        accountStateKnown = true;
        Account.PcName = snapshot.Identity.Name;
        ObservableCollectionDiff.Apply(Sessions.Sessions, snapshot.Sessions, item => item.SessionId);
        ObservableCollectionDiff.Apply(Devices.Devices, snapshot.Devices, item => item.DeviceId);
        var sessionItems = snapshot.Sessions.Select(CreateSessionItem).ToArray();
        ObservableCollectionDiff.Apply(Sessions.Items, sessionItems, item => item.SessionId);
        ObservableCollectionDiff.Apply(Sessions.AiSessions, snapshot.AiSessions, item => item.Id);
        Sessions.AiStatus = !snapshot.SessionDetailsAvailable ? (IsPortableHost ? PresentationText.PortableSessionsDetail : PresentationText.Pick("升级 Windows Agent 后显示 AI 任务。", "Update the Windows Agent to view AI tasks.")) :
            PresentationText.Pick($"本机已加载 AI 会话 · {snapshot.ObservedAt.LocalDateTime:HH:mm:ss}" + (snapshot.AiSessionsTruncated ? " · 列表已截断" : ""),
                $"AI sessions loaded on this PC · {snapshot.ObservedAt.LocalDateTime:HH:mm:ss}" + (snapshot.AiSessionsTruncated ? " · list truncated" : ""));
        Sessions.Filter();
        var deviceItems = snapshot.Devices.Select(CreateDeviceItem).ToArray();
        ObservableCollectionDiff.Apply(Devices.Items, deviceItems, item => item.DeviceId);
        ObservableCollectionDiff.Apply(AvailableTerminalCommands, snapshot.TerminalCommands.Where(CanLaunchCommand).ToArray(), item => item.Id);
        if (!AvailableTerminalCommands.Any(command => command.Id == TerminalShell))
            TerminalShell = AvailableTerminalCommands.FirstOrDefault()?.Id ?? string.Empty;
        if (!Settings.HasUnsavedCommands && !Settings.CommandEditorOpen)
            ObservableCollectionDiff.Apply(
                Settings.TerminalCommands,
                snapshot.TerminalCommands.ToArray(),
                item => item.Id);
        Diagnostics.PcId = snapshot.Identity.PcId.ToString("D");
        Diagnostics.Revision = snapshot.Revision.ToString(System.Globalization.CultureInfo.InvariantCulture);
        Diagnostics.ObservedAt = snapshot.ObservedAt.ToLocalTime().ToString("yyyy-MM-dd HH:mm:ss zzz");
        Diagnostics.ServerOrigin = string.IsNullOrWhiteSpace(snapshot.ServerOrigin) ? "-" : snapshot.ServerOrigin;
        Diagnostics.Capabilities = snapshot.Capabilities.Count == 0
            ? "-"
            : string.Join(", ", snapshot.Capabilities.Order(StringComparer.Ordinal));
        if (IsPortableHost && snapshot.Capabilities.Count == 0) Diagnostics.Capabilities = PresentationText.PortableCapabilitiesDetail;
        Diagnostics.LastError = string.IsNullOrWhiteSpace(snapshot.LastErrorCode)
            ? PresentationText.Pick("无", "None")
            : snapshot.LastErrorCode + ": " +
                LocalizeFailure(snapshot.LastErrorCode, snapshot.LastErrorDetail).Detail;
        RaiseStatusProperties();
        RaiseAccountStateProperties();
    }

    private async Task DetectAiAgentsAsync(CancellationToken cancellationToken)
    {
        try {
            await dispatcher.InvokeAsync(() => Settings.AgentDetectionStatus = PresentationText.DetectingAgents, cancellationToken);
            var agents = await client.DetectAiAgentsAsync(cancellationToken).ConfigureAwait(false);
            await dispatcher.InvokeAsync(() => {
                Settings.AiAgents.Clear();
                foreach (var agent in agents) Settings.AiAgents.Add(agent);
                Settings.AgentDetectionStatus = PresentationText.AgentDetectionResult(agents.Count, agents.Count(a => a.Status is "available" or "detected"));
            }, cancellationToken);
        } catch (Exception error) when (error is not OperationCanceledException) {
            await dispatcher.InvokeAsync(() => Settings.AgentDetectionStatus = PresentationText.AgentDetectionFailed);
            await ShowFailureAsync(error);
        }
    }

    private async Task DetectCapabilitiesAsync(CancellationToken token)
    {
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(token, lifetimeCancellation.Token);
        linked.CancelAfter(TimeSpan.FromSeconds(40));
        try
        {
            await dispatcher.InvokeAsync(() => Settings.CapabilityDetectionStatus = PresentationText.CapabilityDetecting, linked.Token);
            // Local permission status is independent of IPC/Keychain availability.
            IReadOnlyList<CapabilityCheck> authorizations = Array.Empty<CapabilityCheck>();
            if (desktopOperations?.SupportsAuthorizationDetection == true)
            {
                try { authorizations = await desktopOperations.DetectAuthorizationsAsync(linked.Token).ConfigureAwait(false); }
                catch (Exception error) when (error is not OperationCanceledException)
                { authorizations = new[]{new CapabilityCheck("mac_authorization","macOS 授权","系统权限检测",CapabilityCheckStatus.Unknown,"系统权限未能确认，请重新检测；未自动申请或更改权限。")}; }
            }
            CapabilityDetectionReport report;
            try { report = await client.DetectCapabilitiesAsync(linked.Token).ConfigureAwait(false); }
            catch (Exception error) when (error is not OperationCanceledException)
            {
                await dispatcher.InvokeAsync(() => {
                    Settings.CapabilityChecks.Clear();
                    foreach(var check in authorizations) Settings.CapabilityChecks.Add(check);
                    Settings.CapabilityChecks.Add(new("agent_status","本机能力","后台能力状态",CapabilityCheckStatus.Unknown,
                        error is AgentClientOperationException {Code:"CAPABILITY_AGENT_AUTH_REQUIRED"}
                            ? "尚未建立已授权的本机连接。请完成 TermLink 登录 / 钥匙串授权后重试；检测不会为此读取密钥或启动后台。"
                            : "后台检测未完成或版本不支持。请确认后台已运行并更新到同一版本，再重新检测。"));
                    Settings.AiAgents.Clear(); Settings.AgentDetectionStatus=PresentationText.AgentDetectionFailed;
                    Settings.CapabilityDetectionStatus="本机授权已检查；后台能力未完成，状态待确认。";
                },linked.Token);
                return;
            }
            CapabilityDetectionValidator.Validate(report);
            var checks = report.Checks.Concat(authorizations).ToList();
            var combined = report with { Checks = checks };
            CapabilityDetectionValidator.Validate(combined);
            await dispatcher.InvokeAsync(() =>
            {
                ObservableCollectionDiff.Apply(Settings.CapabilityChecks, checks, check => check.Id);
                ObservableCollectionDiff.Apply(Settings.AiAgents, report.Agents, agent => agent.Id);
                Settings.AgentDetectionStatus = PresentationText.AgentDetectionResult(report.Agents.Count, report.Agents.Count(x => x.Status is "available" or "detected"));
                Settings.CapabilityDetectionStatus = $"{report.ObservedAt.LocalDateTime:yyyy-MM-dd HH:mm:ss} · 已检查 {checks.Count} 项能力与授权、{report.Agents.Count} 项 Agent";
            }, linked.Token);
        }
        catch (OperationCanceledException)
        {
            if (lifetimeCancellation.IsCancellationRequested) return;
            await dispatcher.InvokeAsync(() =>
            {
                Settings.CapabilityChecks.Clear();
                Settings.AiAgents.Clear();
                Settings.AgentDetectionStatus = PresentationText.AgentDetectionNotRun;
                Settings.CapabilityDetectionStatus = "检测已取消或超时，请重新检测。";
            });
        }
        catch (Exception error) when (error is not OperationCanceledException)
        {
            await dispatcher.InvokeAsync(() =>
            {
                Settings.CapabilityChecks.Clear();
                Settings.AiAgents.Clear();
                Settings.AgentDetectionStatus = PresentationText.AgentDetectionFailed;
                Settings.CapabilityDetectionStatus = error is AgentClientOperationException { Code: "LOCAL_AGENT_COMMAND_UNSUPPORTED" }
                    ? "当前后台版本不支持能力报告，请更新并完全重启 TermLink。"
                    : "能力检测未完成，状态待确认，请重试。";
            });
            await ShowFailureAsync(error);
        }
    }

    private async Task RefreshAsync(CancellationToken cancellationToken)
    {
        try
        {
            ShowNotice(UiNoticeSeverity.Info, PresentationText.Refreshing, string.Empty);
            await stateStore.RefreshAsync(true, cancellationToken).ConfigureAwait(false);
            await dispatcher.InvokeAsync(
                () => {
                    var current = stateStore.Current;
                    if (current?.StatusKnown != true)
                        ShowNotice(UiNoticeSeverity.Warning, PresentationText.Pick("状态尚未恢复", "Status unavailable"), Connection.Detail);
                    else if (string.Equals(current.LastErrorCode, "AI_ARCHIVE_UNAVAILABLE", StringComparison.Ordinal))
                        ShowNotice(UiNoticeSeverity.Warning, PresentationText.Pick("AI 历史归档受限", "AI archive unavailable"), Connection.Detail);
                    else if (!string.IsNullOrEmpty(current.LastErrorCode))
                        ShowNotice(UiNoticeSeverity.Warning, PresentationText.Pick("状态尚未恢复", "Status unavailable"), Connection.Detail);
                    else ShowNotice(UiNoticeSeverity.Success, PresentationText.Pick("状态已刷新", "Status refreshed"), StatusText);
                },
                cancellationToken);
        }
        catch (Exception error) when (error is not OperationCanceledException)
        {
            await ShowFailureAsync(error);
        }
    }

    private async Task SetRemoteAccessAsync(bool enabled, CancellationToken cancellationToken)
    {
        if (enabled == Connection.RemoteAccessEnabled) return;
        if (!enabled && !await RequestConfirmationAsync(
                PresentationText.ConfirmStopRemoteTitle,
                platform == PcPlatform.MacOS
                    ? PresentationText.MacConfirmStopRemoteDetail
                    : PresentationText.ConfirmStopRemoteDetail,
                cancellationToken)) return;
        await MutateAsync(
            token => client.SetRemoteAccessAsync(enabled, token),
            PresentationText.RemoteAccessUpdated,
            cancellationToken).ConfigureAwait(false);
    }

    private async Task StopSessionAsync(Guid sessionId, CancellationToken cancellationToken)
    {
        var session = Sessions.Items.FirstOrDefault(item => item.SessionId == sessionId);
        if (session is null || !session.CanStop) return;
        var endsShell = platform == PcPlatform.MacOS;
        if (!await RequestConfirmationAsync(
                endsShell ? PresentationText.ConfirmEndSessionTitle : PresentationText.ConfirmStopSessionTitle,
                endsShell ? PresentationText.ConfirmEndSessionDetail(session.Title) : PresentationText.ConfirmStopSessionDetail(session.Title),
                cancellationToken,
                action: endsShell ? StopSessionText : null)) return;
        await MutateAsync(
            token => client.StopSessionAsync(sessionId, token),
            endsShell ? PresentationText.SessionEndedNotice : PresentationText.SessionStopped,
            cancellationToken,
            describeFailure: endsShell
                ? (code, ended) => ended ? PresentationText.SessionEndedRefreshFailed : code switch
                {
                    "TERMINAL_SESSION_STOP_FAILED" => PresentationText.EndSessionFailed(session.Title),
                    "TERMINAL_HOST_UNAVAILABLE" => PresentationText.TerminalHostUnavailable,
                    _ => PresentationText.EndSessionUnconfirmed(session.Title),
                }
                : null).ConfigureAwait(false);
    }

    private async Task RevokeDeviceAsync(Guid deviceId, CancellationToken cancellationToken)
    {
        var device = Devices.Items.FirstOrDefault(item => item.DeviceId == deviceId);
        if (device is null) return;
        if (!await RequestConfirmationAsync(
                PresentationText.ConfirmRevokeDeviceTitle,
                PresentationText.ConfirmRevokeDeviceDetail(device.Name),
                cancellationToken)) return;
        await MutateAsync(
            token => client.RevokeDeviceAsync(deviceId, token),
            PresentationText.DeviceRevoked,
            cancellationToken).ConfigureAwait(false);
    }

    private async Task ControlBrowserAuthorizationAsync(bool cancel, CancellationToken token)
    {
        try { await client.ControlBrowserAuthorizationAsync(cancel, token).ConfigureAwait(false); }
        catch (Exception error) when (error is not OperationCanceledException) { await ShowFailureAsync(error); }
    }

    private async Task BeginAccountAuthorizationAsync(CancellationToken cancellationToken)
    {
        try
        {
            ShowNotice(
                UiNoticeSeverity.Info,
                PresentationText.BrowserAuthorizationStarted,
                PresentationText.BrowserAuthorizationStartedDetail);
            await client.BeginAccountAuthorizationAsync(Account.PcName, cancellationToken).ConfigureAwait(false);
            await stateStore.RefreshAsync(true, cancellationToken).ConfigureAwait(false);
            await dispatcher.InvokeAsync(
                () => ShowNotice(
                    UiNoticeSeverity.Success,
                    PresentationText.BrowserAuthorizationSucceeded,
                    string.Empty),
                cancellationToken);
        }
        catch (AgentClientOperationException error) when (error.Code == "ACCOUNT_AUTHORIZATION_CANCELLED")
        {
            await dispatcher.InvokeAsync(() => ShowNotice(UiNoticeSeverity.Info, PresentationText.AuthorizationCancelled, string.Empty));
        }
        catch (Exception error) when (error is not OperationCanceledException)
        {
            await ShowFailureAsync(error);
        }
    }

    private async Task ConfigureServerAsync(CancellationToken cancellationToken)
    {
        var serverUrl = Account.ServerUrl.Trim();
        if (serverUrl.Length == 0)
        {
            ShowNotice(UiNoticeSeverity.Warning, PresentationText.ServerUrlRequired, string.Empty);
            return;
        }
        if (string.Equals(
                serverUrl.TrimEnd('/'),
                Diagnostics.ServerOrigin.TrimEnd('/'),
                StringComparison.OrdinalIgnoreCase))
        {
            ShowNotice(UiNoticeSeverity.Info, PresentationText.ServerUrlUnchanged, string.Empty);
            return;
        }
        if (!await RequestConfirmationAsync(
                PresentationText.ConfirmServerChangeTitle,
                PresentationText.ConfirmServerChangeDetail,
                cancellationToken).ConfigureAwait(true)) return;
        await MutateAsync(
            token => client.ConfigureServerAsync(serverUrl, token),
            PresentationText.ServerUrlUpdated,
            cancellationToken).ConfigureAwait(false);
    }

    private async Task SignOutAsync(CancellationToken cancellationToken)
    {
        if (!Account.AccountLinked) return;
        if (!await RequestConfirmationAsync(
                PresentationText.ConfirmSignOutTitle,
                PresentationText.ConfirmSignOutDetail,
                cancellationToken)) return;
        await MutateAsync(client.SignOutAsync, PresentationText.SignedOut, cancellationToken)
            .ConfigureAwait(false);
    }

    private async Task RunDesktopOperationAsync(
        Func<CancellationToken, ValueTask<string>> operation,
        CancellationToken cancellationToken)
    {
        try
        {
            ShowNotice(UiNoticeSeverity.Info, PresentationText.Processing, string.Empty);
            var message = await operation(cancellationToken).ConfigureAwait(false);
            await dispatcher.InvokeAsync(
                () => ShowNotice(
                    UiNoticeSeverity.Success,
                    string.IsNullOrWhiteSpace(message) ? PresentationText.OperationCompleted : message,
                    string.Empty),
                cancellationToken);
        }
        catch (Exception error) when (error is not OperationCanceledException)
        {
            await ShowFailureAsync(error);
        }
    }

    private async Task OpenTerminalIntegrationSettingsAsync(CancellationToken cancellationToken)
    {
        try
        {
            var settings = await RequireDesktopOperations()
                .GetTerminalIntegrationSettingsAsync(cancellationToken)
                .ConfigureAwait(false);
            await dispatcher.InvokeAsync(() =>
            {
                Settings.TerminalAddNoLogo = settings.AddNoLogo;
                Settings.TerminalAddNoProfile = settings.AddNoProfile;
                Settings.CanConfigureTerminalIntegration = settings.CanConfigure;
                Settings.TerminalIntegrationEditorOpen = true;
            }, cancellationToken);
        }
        catch (Exception error) when (error is not OperationCanceledException)
        {
            await ShowFailureAsync(error);
        }
    }

    private async Task SaveTerminalIntegrationSettingsAsync(CancellationToken cancellationToken)
    {
        if (!Settings.CanConfigureTerminalIntegration) return;
        await RunDesktopOperationAsync(
            token => RequireDesktopOperations().ConfigureTerminalIntegrationAsync(
                Settings.TerminalAddNoLogo,
                Settings.TerminalAddNoProfile,
                token),
            cancellationToken).ConfigureAwait(false);
        if (NoticeSeverity == UiNoticeSeverity.Success)
        {
            await dispatcher.InvokeAsync(
                () => Settings.TerminalIntegrationEditorOpen = false,
                cancellationToken);
        }
    }

    private async Task CheckForUpdatesAsync(
        bool interactive,
        bool showNotice,
        CancellationToken cancellationToken)
    {
        using var checkLifetime = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, lifetimeCancellation.Token);
        cancellationToken = checkLifetime.Token;
        var entered = false;
        var restartRequired = false;
        var progressActive = 1;
        CancellationTokenSource? downloadCancellation = null;
        try
        {
            await updateCheckLock.WaitAsync(cancellationToken).ConfigureAwait(false);
            entered = true;
            if (showNotice)
            {
                await dispatcher.InvokeAsync(
                    () => ShowNotice(UiNoticeSeverity.Info, PresentationText.CheckingUpdates, string.Empty),
                    cancellationToken);
            }
            if (interactive)
            {
                downloadCancellation = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
                Volatile.Write(ref updateDownloadCancellation, downloadCancellation);
            }
            var progress = interactive
                ? new UpdateProgressReporter(value => _ = DispatchProgressAsync(value))
                : null;
            var status = await RequireDesktopOperations()
                .CheckForUpdatesAsync(
                    install: interactive,
                    confirm: interactive ? ConfirmUpdateAsync : null,
                    progress,
                    downloadCancellation?.Token ?? cancellationToken)
                .ConfigureAwait(false);
            restartRequired = status.ApplicationRestartRequired;
            await dispatcher.InvokeAsync(() =>
            {
                ApplyUpdateStatus(status);
                if (!showNotice) return;
                var severity = status.Decision switch
                {
                    DesktopUpdateDecision.Error => UiNoticeSeverity.Error,
                    DesktopUpdateDecision.NotConfigured => UiNoticeSeverity.Warning,
                    _ => UiNoticeSeverity.Success,
                };
                ShowNotice(
                    severity,
                    PresentationText.UpdateStatus(status),
                    string.Empty);
            }, cancellationToken);
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            // App shutdown or command cancellation owns this outcome.
        }
        catch (OperationCanceledException) when (downloadCancellation?.IsCancellationRequested == true)
        {
            await dispatcher.InvokeAsync(
                () => ShowNotice(UiNoticeSeverity.Info, PresentationText.UpdateDownloadCanceled, string.Empty),
                cancellationToken);
        }
        catch (Exception error)
        {
            var failure = LocalizeFailure(ErrorCode(error), error.Message);
            await dispatcher.InvokeAsync(() =>
            {
                ClearUpdateStatus(PresentationText.UpdateCheckFailed(failure.Detail));
                if (showNotice)
                {
                    ShowNotice(
                        UiNoticeSeverity.Error,
                        PresentationText.OperationFailedTitle,
                        failure.Detail,
                        failure.Code);
                }
            }, cancellationToken);
        }
        finally
        {
            Volatile.Write(ref progressActive, 0);
            Volatile.Write(ref updateDownloadCancellation, null);
            downloadCancellation?.Dispose();
            try
            {
                await dispatcher.InvokeAsync(() =>
                {
                    UpdateProgressVisible = false;
                    IsInstallingUpdate = false;
                    UpdateProgressPercent = 0;
                    UpdateProgressText = string.Empty;
                }, lifetimeCancellation.Token);
            }
            catch (OperationCanceledException) when (lifetimeCancellation.IsCancellationRequested) { }
            if (entered) updateCheckLock.Release();
        }
        if (restartRequired) await dispatcher.InvokeAsync(() => UpdateInstalled?.Invoke(this, EventArgs.Empty), lifetimeCancellation.Token);

        async Task DispatchProgressAsync(DesktopUpdateProgress value)
        {
            try
            {
                await dispatcher.InvokeAsync(() =>
                {
                    if (Volatile.Read(ref progressActive) != 0) ApplyUpdateProgress(value);
                }, cancellationToken);
            }
            catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested) { }
        }
    }

    // Report queues directly on the UI dispatcher. Progress<T> first queues on
    // a captured context, allowing a late installation report after completion.
    private sealed class UpdateProgressReporter(Action<DesktopUpdateProgress> report) : IProgress<DesktopUpdateProgress>
    {
        public void Report(DesktopUpdateProgress value) => report(value);
    }

    private async ValueTask<bool> ConfirmUpdateAsync(
        DesktopUpdateStatus status,
        CancellationToken cancellationToken)
    {
        if (status.ReadyToInstall) await stateStore.RefreshAsync(false, cancellationToken).ConfigureAwait(false);
        Task<bool>? confirmation = null;
        await dispatcher.InvokeAsync(() =>
        {
            UpdateProgressVisible = false;
            ApplyUpdateStatus(status);
            var current = stateStore.Current;
            var impact = current?.StatusKnown == true ? PresentationText.Pick(
                $"当前活动 CLI {ActiveSessionCount} 个，AI 任务 {(current.SessionDetailsAvailable ? current.ActiveAiSessions.ToString() : "待确认")} 个。安装会中断这些任务。",
                $"Active CLI sessions: {ActiveSessionCount}; AI tasks: {(current.SessionDetailsAvailable ? current.ActiveAiSessions.ToString() : "unknown")}. Installing interrupts these tasks.") : PresentationText.AgentStateUnknown;
            confirmation = RequestConfirmationAsync(
                status.ReadyToInstall ? PresentationText.Pick("安装已验证的更新", "Install verified update") : PresentationText.ConfirmUpdateTitle,
                status.ReadyToInstall ? impact + (status.UsesSystemInstaller ? "\n" + PresentationText.MacInstallerAuthorizationDetail : "") : PresentationText.ConfirmUpdateDetail(status),
                cancellationToken, danger: status.ReadyToInstall,
                action: status.ReadyToInstall ? PresentationText.Pick("安装并重启", "Install and restart") : PresentationText.Pick("下载", "Download"),
                cancel: status.ReadyToInstall ? PresentationText.Pick("稍后安装", "Install later") : null);
        }, cancellationToken);
        if (!await confirmation!.ConfigureAwait(false)) return false;
        if (status.ReadyToInstall) return true;
        await dispatcher.InvokeAsync(() =>
        {
            UpdateProgressPercent = 0;
            UpdateProgressText = PresentationText.UpdateDownloadProgress(0, 0);
            UpdateProgressVisible = true;
        }, cancellationToken);
        return true;
    }

    private void ApplyUpdateProgress(DesktopUpdateProgress progress)
    {
        if (progress.Installing)
        {
            IsInstallingUpdate = true;
            UpdateProgressVisible = true;
            UpdateProgressPercent = 100;
            UpdateProgressText = PresentationText.Pick("正在等待系统安装授权并安装…", "Waiting for system authorization and installation…");
            return;
        }
        if (!UpdateProgressVisible) return;
        UpdateProgressPercent = progress.TotalBytes <= 0
            ? 0
            : Math.Clamp(progress.BytesReceived * 100d / progress.TotalBytes, 0, 100);
        UpdateProgressText = progress.Verifying ? PresentationText.Pick("正在验证安装包和发布者签名…", "Verifying the installer and publisher signature…") : PresentationText.UpdateDownloadProgress(progress.BytesReceived, progress.TotalBytes);
    }

    private async Task PollForUpdatesAsync(CancellationToken cancellationToken)
    {
        try
        {
            await CheckForUpdatesAsync(
                interactive: false,
                showNotice: false,
                cancellationToken).ConfigureAwait(false);
            using var timer = new PeriodicTimer(updateCheckInterval);
            while (await timer.WaitForNextTickAsync(cancellationToken).ConfigureAwait(false))
            {
                await CheckForUpdatesAsync(
                    interactive: false,
                    showNotice: false,
                    cancellationToken).ConfigureAwait(false);
            }
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
        }
    }

    private void ApplyUpdateStatus(DesktopUpdateStatus status)
    {
        Settings.UpdateStatusText = status.ReadyToInstall ? status.Message ?? "" : PresentationText.UpdateStatus(status);
        Settings.ReleaseNotes = status.ReleaseNotes?.Trim() ?? string.Empty;
        Settings.ReleaseNotesTitle = PresentationText.UpdateReleaseNotesTitle(
            status.VersionName,
            status.BuildNumber);
        HasAvailableUpdate = status.Decision is DesktopUpdateDecision.Optional or DesktopUpdateDecision.Required;
        AvailableUpdateText = HasAvailableUpdate ? PresentationText.AvailableUpdate(status) : string.Empty;
    }

    private void ClearUpdateStatus(string statusText)
    {
        Settings.UpdateStatusText = statusText;
        Settings.ReleaseNotes = string.Empty;
        Settings.ReleaseNotesTitle = PresentationText.ReleaseNotesHeading;
    }

    private IDesktopOperations RequireDesktopOperations() =>
        desktopOperations ?? throw new PlatformNotSupportedException(PresentationText.UnsupportedDesktopOperation);

    private async Task MutateAsync(
        Func<CancellationToken, ValueTask> mutation,
        string successMessage,
        CancellationToken cancellationToken,
        Func<string, bool, string>? describeFailure = null)
    {
        var mutationCompleted = false;
        try
        {
            ShowNotice(UiNoticeSeverity.Info, PresentationText.Processing, string.Empty);
            await mutation(cancellationToken).ConfigureAwait(false);
            mutationCompleted = true;
            await stateStore.RefreshAsync(true, cancellationToken).ConfigureAwait(false);
            await dispatcher.InvokeAsync(
                () => ShowNotice(UiNoticeSeverity.Success, successMessage, string.Empty),
                cancellationToken);
        }
        // A portable socket connect timeout can cancel its own token while the command is still active.
        catch (Exception error) when (error is not OperationCanceledException ||
            (describeFailure is not null && !cancellationToken.IsCancellationRequested))
        {
            if (describeFailure is null)
            {
                await ShowFailureAsync(error);
                return;
            }
            var code = error is AgentClientOperationException agentError ? agentError.Code : error.GetType().Name;
            await ShowFailureAsync((code, describeFailure(code, mutationCompleted)));
        }
    }

    private void OpenTerminalCommandEditor(TerminalCommandCapability? command)
    {
        ClearNotice();
        Settings.EditingCommandId = command?.Id;
        Settings.NewCommandName = command?.DisplayName ?? string.Empty;
        Settings.NewExecutable = command?.Executable ?? string.Empty;
        Settings.NewArguments = command is null ? (UsesPosixCommandArguments ? "[]" : string.Empty) :
            UsesPosixCommandArguments ? PosixTerminalCommandRules.FormatArguments(command.Arguments) : string.Join(' ', command.Arguments);
        Settings.NewCommandEnabled = command?.Enabled ?? true;
        Settings.CommandEditorOpen = true;
    }

    private void CommitTerminalCommandEditor()
    {
        var name = Settings.NewCommandName.Trim();
        var executable = UsesPosixCommandArguments ? Settings.NewExecutable : Settings.NewExecutable.Trim();
        if (name.Length == 0 || executable.Length == 0)
        {
            ShowNotice(UiNoticeSeverity.Warning, PresentationText.CommandRequired, PresentationText.CommandsDetail);
            return;
        }
        IReadOnlyList<string> arguments;
        try { arguments = UsesPosixCommandArguments ? PosixTerminalCommandRules.ParseArguments(Settings.NewArguments) :
            string.IsNullOrWhiteSpace(Settings.NewArguments) ? Array.Empty<string>() : new[] { Settings.NewArguments.Trim() }; }
        catch (InvalidDataException) { ShowNotice(UiNoticeSeverity.Warning, PresentationText.CommandArgumentsInvalid, PresentationText.PosixCommandArgumentsHelp); return; }
        var editingIndex = Settings.EditingCommandId is null ? -1 : FindCommandIndex(Settings.EditingCommandId);
        if (UsesPosixCommandArguments)
        {
            try { _ = PosixTerminalCommandRules.Validate(new TerminalCommandCapability(
                editingIndex >= 0 ? Settings.TerminalCommands[editingIndex].Id : "custom-validation", name, executable, arguments,
                editingIndex >= 0 && Settings.TerminalCommands[editingIndex].Detected, false, Settings.NewCommandEnabled)); }
            catch (InvalidDataException) { ShowNotice(UiNoticeSeverity.Warning, PresentationText.CommandInvalid, PresentationText.PosixCommandsDetail); return; }
        }
        if (editingIndex >= 0)
        {
            var existing = Settings.TerminalCommands[editingIndex];
            Settings.TerminalCommands[editingIndex] = existing with
            {
                DisplayName = name,
                Executable = executable,
                Arguments = arguments,
                RunAsAdministrator = UsesPosixCommandArguments ? false : existing.RunAsAdministrator,
                Enabled = UsesPosixCommandArguments ? Settings.NewCommandEnabled : existing.Enabled,
            };
            ShowNotice(UiNoticeSeverity.Info, PresentationText.CommandUpdated, string.Empty);
        }
        else
        {
            Settings.TerminalCommands.Add(new TerminalCommandCapability(
                "custom-" + Guid.NewGuid().ToString("N"),
                name,
                executable,
                arguments,
                false,
                !UsesPosixCommandArguments,
                UsesPosixCommandArguments ? Settings.NewCommandEnabled : true));
            ShowNotice(UiNoticeSeverity.Info, PresentationText.CommandAdded, string.Empty);
        }
        Settings.HasUnsavedCommands = true;
        CloseTerminalCommandEditor();
    }

    private void RemoveTerminalCommand(TerminalCommandCapability? command)
    {
        if (command is null) return;
        Settings.TerminalCommands.Remove(command);
        Settings.RemovedTerminalCommands.RemoveAll(item => item.Id == command.Id);
        Settings.RemovedTerminalCommands.Add(command with { Enabled = false });
        Settings.HasUnsavedCommands = true;
        ShowNotice(UiNoticeSeverity.Info, PresentationText.CommandRemoved, string.Empty);
    }

    private async Task SaveTerminalCommandsAsync(CancellationToken cancellationToken)
    {
        if (!Settings.HasUnsavedCommands) return;
        await MutateAsync(
            token => client.SaveTerminalCommandsAsync(
                Settings.TerminalCommands
                    .Concat(Settings.RemovedTerminalCommands.Where(command => !UsesPosixCommandArguments || command.Detected))
                    .ToArray(),
                token),
            PresentationText.CommandsSaved,
            cancellationToken).ConfigureAwait(false);
        if (NoticeSeverity == UiNoticeSeverity.Success)
        {
            await dispatcher.InvokeAsync(
                () =>
                {
                    Settings.HasUnsavedCommands = false;
                    Settings.RemovedTerminalCommands.Clear();
                },
                cancellationToken);
        }
    }

    private void CloseTerminalCommandEditor()
    {
        Settings.EditingCommandId = null;
        Settings.NewCommandName = string.Empty;
        Settings.NewExecutable = string.Empty;
        Settings.NewArguments = string.Empty;
        Settings.NewCommandEnabled = true;
        Settings.CommandEditorOpen = false;
    }

    private int FindCommandIndex(string id)
    {
        for (var index = 0; index < Settings.TerminalCommands.Count; index++)
            if (string.Equals(Settings.TerminalCommands[index].Id, id, StringComparison.Ordinal)) return index;
        return -1;
    }

    public async Task<bool> RequestConfirmationAsync(string title, string detail, CancellationToken cancellationToken,
        bool danger = true, string? action = null, string? cancel = null)
    {
        if (pendingConfirmation is not null) return false;
        var completion = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        pendingConfirmation = completion;
        ConfirmationTitle = title;
        ConfirmationDetail = detail;
        ConfirmationDanger = danger; ConfirmationAction = action ?? title; ConfirmationCancel = cancel ?? PresentationText.Cancel;
        RaisePropertyChanged(nameof(ConfirmationDanger)); RaisePropertyChanged(nameof(ConfirmationAction)); RaisePropertyChanged(nameof(ConfirmationCancel));
        ConfirmationVisible = true;
        try
        {
            return await completion.Task.WaitAsync(cancellationToken).ConfigureAwait(true);
        }
        finally
        {
            pendingConfirmation = null;
            ConfirmationVisible = false;
            ConfirmationTitle = string.Empty;
            ConfirmationDetail = string.Empty;
        }
    }

    public Task ReportFailureAsync(Exception error)
    {
        ArgumentNullException.ThrowIfNull(error);
        return ShowFailureAsync(error);
    }

    private Task ShowFailureAsync(Exception error) => ShowFailureAsync(LocalizeFailure(ErrorCode(error), error.Message));

    private async Task ShowFailureAsync((string Code, string Detail) failure)
    {
        if (lifetimeCancellation.IsCancellationRequested) return;
        try
        {
            await dispatcher.InvokeAsync(
                () => ShowNotice(UiNoticeSeverity.Error, PresentationText.OperationFailedTitle, failure.Detail, failure.Code),
                lifetimeCancellation.Token);
        }
        catch (OperationCanceledException) { }
    }

    private void ShowNotice(UiNoticeSeverity severity, string title, string detail, string code = "")
    {
        NoticeSeverity = severity;
        NoticeTitle = title;
        NoticeDetail = detail;
        NoticeCode = code;
        OperationMessage = string.IsNullOrWhiteSpace(detail) ? title : $"{title}: {detail}";
        RaiseNoticeProperties();
        var version = Interlocked.Increment(ref noticeVersion);
        if (severity is UiNoticeSeverity.Info or UiNoticeSeverity.Success) _ = DismissNoticeAfterDelayAsync(version);
    }

    private void ClearNotice()
    {
        Interlocked.Increment(ref noticeVersion);
        NoticeSeverity = UiNoticeSeverity.None;
        NoticeTitle = string.Empty;
        NoticeDetail = string.Empty;
        NoticeCode = string.Empty;
        OperationMessage = string.Empty;
        RaiseNoticeProperties();
    }

    private async Task DismissNoticeAfterDelayAsync(long version)
    {
        try
        {
            await Task.Delay(noticeAutoDismissDelay, lifetimeCancellation.Token).ConfigureAwait(false);
            await dispatcher.InvokeAsync(() =>
            {
                if (Volatile.Read(ref noticeVersion) == version) ClearNotice();
            }, lifetimeCancellation.Token).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (lifetimeCancellation.IsCancellationRequested)
        {
        }
    }

    private void RaiseNoticeProperties()
    {
        RaisePropertyChanged(nameof(HasNotice));
        RaisePropertyChanged(nameof(IsInfoNotice));
        RaisePropertyChanged(nameof(IsSuccessNotice));
        RaisePropertyChanged(nameof(IsWarningNotice));
        RaisePropertyChanged(nameof(IsErrorNotice));
    }

    private void RaiseNavigationProperties()
    {
        RaisePropertyChanged(nameof(IsConnectionPageSelected));
        RaisePropertyChanged(nameof(IsDevicesPageSelected));
        RaisePropertyChanged(nameof(IsSessionsPageSelected));
        RaisePropertyChanged(nameof(IsSettingsPageSelected));
        RaisePropertyChanged(nameof(IsAccountPageSelected));
        RaisePropertyChanged(nameof(IsDiagnosticsPageSelected));
        RaisePropertyChanged(nameof(CurrentPageSubtitle));
    }

    private void RaiseStatusProperties()
    {
        RaisePropertyChanged(nameof(IsConnected));
        RaisePropertyChanged(nameof(IsConnectionBusy));
        RaisePropertyChanged(nameof(IsServerDisconnected));
        RaisePropertyChanged(nameof(ServerConnectionToolTip));
        RaisePropertyChanged(nameof(CanRetryConnection));
        RaisePropertyChanged(nameof(RequiresReauthentication));
        RaisePropertyChanged(nameof(CanEnableRemoteAccess));
        RaisePropertyChanged(nameof(CanDisableRemoteAccess));
        RaisePropertyChanged(nameof(RemoteAccessStatusText));
        RaisePropertyChanged(nameof(ActiveSessionCount));
        RaisePropertyChanged(nameof(SessionCountText));
        RaisePropertyChanged(nameof(OnlineDeviceCount));
        RaisePropertyChanged(nameof(HasSessions));
        RaisePropertyChanged(nameof(HasNoSessions));
        RaisePropertyChanged(nameof(HasDevices));
        RaisePropertyChanged(nameof(HasNoDevices));
        RaisePropertyChanged(nameof(AccountActionText));
        RaisePropertyChanged(nameof(CurrentPageSubtitle));
    }

    private void RaiseAccountStateProperties()
    {
        RaisePropertyChanged(nameof(IsAccountStateKnown));
        RaisePropertyChanged(nameof(IsAccountStateLoading));
        RaisePropertyChanged(nameof(IsAccountLinked));
        RaisePropertyChanged(nameof(IsAccountSignedOut));
        RaisePropertyChanged(nameof(CanOpenConnectionSignIn));
        RaisePropertyChanged(nameof(ConnectionSignInText));
        RaisePropertyChanged(nameof(AccountStateTitle));
        RaisePropertyChanged(nameof(AccountStateDetail));
        RaisePropertyChanged(nameof(AccountActionText));
        RaisePropertyChanged(nameof(CanEnableRemoteAccess));
    }

    private static bool ParseBoolean(object? value) =>
        value is bool boolean || bool.TryParse(value as string, out boolean) && boolean;

    private static string LocalizeConnectionState(AgentConnectionState state) => state switch
    {
        AgentConnectionState.NotConfigured => PresentationText.RelayNotConfigured,
        AgentConnectionState.Connecting => PresentationText.RelayConnecting,
        AgentConnectionState.Connected => PresentationText.RelayConnected,
        AgentConnectionState.Reconnecting => PresentationText.RelayReconnecting,
        AgentConnectionState.ReauthenticationRequired => PresentationText.RelaySignInRequired,
        AgentConnectionState.Offline => PresentationText.RelayOffline,
        AgentConnectionState.Faulted => PresentationText.RelayFaulted,
        _ => state.ToString(),
    };

    private static SessionListItemViewModel CreateSessionItem(ManagedSessionSnapshot session)
    {
        var stateText = session.State switch
        {
            ManagedSessionState.Starting => PresentationText.SessionStarting,
            ManagedSessionState.Connected => PresentationText.SessionConnected,
            ManagedSessionState.Disconnected => PresentationText.SessionDisconnected,
            ManagedSessionState.Ended => PresentationText.SessionEnded,
            ManagedSessionState.Interrupted => PresentationText.SessionInterrupted,
            _ => PresentationText.SessionFaulted,
        };
        var local = session.LastActivityAt.ToLocalTime();
        return new SessionListItemViewModel(
            session.SessionId,
            session.Title,
            session.ShellType,
            stateText,
            PresentationText.Viewers(session.ViewerCount),
            PresentationText.LastActive(local.ToString("MM-dd HH:mm")),
            session.State == ManagedSessionState.Connected,
            session.State is ManagedSessionState.Starting or ManagedSessionState.Disconnected,
            session.State is ManagedSessionState.Interrupted or ManagedSessionState.Faulted,
            session.State is not ManagedSessionState.Ended)
        {
            Carrier = SessionDataPlaneCarrierContract.Normalize(session.Carrier),
            TerminalDiagnostic = session.TerminalDiagnostic,
        };
    }

    private static DeviceListItemViewModel CreateDeviceItem(AccountDeviceSnapshot device) => new(
        device.DeviceId,
        device.Name,
        LocalizeDeviceType(device.DeviceType),
        string.Equals(device.TrustState, "TRUSTED", StringComparison.OrdinalIgnoreCase)
            ? PresentationText.TrustedDevice
            : device.TrustState.Replace('_', ' '),
        device.Online ? PresentationText.DeviceOnline : PresentationText.DeviceOffline,
        device.Online);

    private static string LocalizeDeviceType(string type) => type.ToUpperInvariant() switch
    {
        "ANDROID" => PresentationText.AndroidDevice,
        "WINDOWS_PC" => PresentationText.WindowsDevice,
        "PC_AGENT" => PresentationText.PcDevice,
        "IOS" => "iPhone / iPad",
        "LINUX_PC" => PresentationText.LinuxDevice,
        "MACOS_PC" => PresentationText.MacDevice,
        _ => PresentationText.UnknownDevice,
    };

    private static string ErrorCode(Exception error)
    {
        if (error is AgentClientOperationException agentError) return agentError.Code;
        if (error is System.Security.Cryptography.CryptographicException) return "UPDATE_VERIFICATION_FAILED";
        if (error is InvalidDataException) return "UPDATE_METADATA_INVALID";
        if (error is System.ComponentModel.Win32Exception) return "UPDATE_INSTALLER_LAUNCH_FAILED";
        if (error is InvalidOperationException &&
            (error.Message.Contains("安装程序", StringComparison.OrdinalIgnoreCase) ||
             error.Message.Contains("installer", StringComparison.OrdinalIgnoreCase)))
            return "UPDATE_INSTALLER_LAUNCH_FAILED";
        if (error is FileNotFoundException) return "PC_AGENT_MISSING";
        if (error is UnauthorizedAccessException) return "ACCESS_DENIED";
        if (error is TimeoutException) return "TIMEOUT";
        if (error is IOException) return "CONNECTION_FAILED";
        var text = error.Message ?? string.Empty;
        foreach (var code in new[]
        {
            "PRODUCTION_REQUEST_FAILED",
            "PRODUCTION_REQUEST_CANCELLED",
            "OPERATION_TIMEOUT",
            "INVALID_REQUEST",
            "ACCESS_DENIED",
            "UNAUTHORIZED",
            "TIMEOUT",
            "CONNECTION_FAILED",
            "PC_SHELL_OPEN_FAILED",
            "UPDATE_INSTALLER_CANCELLED",
            "UPDATE_INSTALLER_FAILED",
            "UPDATE_RELAUNCH_FAILED",
            "RELAY_DISCONNECTED"
        })
            if (text.Contains(code, StringComparison.OrdinalIgnoreCase)) return code;
        return error.GetType().Name;
    }

    private static (string Code, string Detail) LocalizeFailure(string? code, string? rawDetail)
    {
        code ??= string.Empty;
        var normalized = code.Trim().ToUpperInvariant();
        var detail = normalized switch
        {
            "INVALID_REQUEST" => PresentationText.InvalidRequestDetail,
            "ACCESS_DENIED" or "UNAUTHORIZED" => PresentationText.AccessDeniedDetail,
            "TIMEOUT" or "TIMEOUTEXCEPTION" or "TASKCANCELEDEXCEPTION" or
                "PRODUCTION_REQUEST_CANCELLED" or "OPERATION_TIMEOUT" => PresentationText.TimeoutDetail,
            "CONNECTION_FAILED" or "RELAY_DISCONNECTED" or "IOEXCEPTION" or
                "PRODUCTION_REQUEST_FAILED" => PresentationText.ConnectionFailedDetail,
            "PC_AGENT_MISSING" or "PC-AGENT-MISSING" => PresentationText.AgentMissingDetail,
            "PC_AGENT_START_FAILED" => PresentationText.AgentStartFailedDetail,
            "PC_AGENT_STARTING_TIMEOUT" => PresentationText.AgentStartingTimeoutDetail,
            "PC_AGENT_RESTART_TIMEOUT" => PresentationText.AgentRestartTimeoutDetail,
            "PC_AGENT_EXITED" => PresentationText.AgentExitedDetail,
            "PC_AGENT_EXITING" => PresentationText.AgentExitingDetail,
            "PC_AGENT_PROCESSES_STILL_RUNNING" => PresentationText.AgentProcessesStillRunningDetail,
            "PC_AGENT_CLEANUP_INCOMPLETE" => PresentationText.AgentCleanupIncompleteDetail,
            "ACCOUNT_AUTHORIZATION_IN_PROGRESS" => PresentationText.BrowserAuthorizationInProgressDetail,
            "ACCOUNT_AUTHORIZATION_NOT_WAITING" => PresentationText.AuthorizationNotWaiting,
            "ACCOUNT_AUTHORIZATION_COMMITTING" => PresentationText.AuthorizationCommitting,
            "ACCOUNT_CALLBACK_LISTENER_FAILED" => PresentationText.BrowserCallbackListenerFailedDetail,
            "ACCOUNT_BROWSER_OPEN_FAILED" => PresentationText.BrowserOpenFailedDetail,
            "ACCOUNT_AUTHORIZATION_TIMEOUT" => PresentationText.BrowserAuthorizationTimeoutDetail,
            "ACCOUNT_AUTHORIZATION_REJECTED" => PresentationText.BrowserAuthorizationRejectedDetail,
            "ACCOUNT_AUTHORIZATION_FAILED" => PresentationText.BrowserAuthorizationFailedDetail,
            "ACCOUNT_IDENTITY_SERVICE_TIMEOUT" => PresentationText.IdentityServiceTimeoutDetail,
            "ACCOUNT_TOKEN_EXCHANGE_TIMEOUT" or "ACCOUNT_TOKEN_EXCHANGE_FAILED" => PresentationText.TokenExchangeFailedDetail,
            "ACCOUNT_MACHINE_IDENTITY_UNAVAILABLE" => PresentationText.MachineIdentityUnavailableDetail,
            "PC_SHELL_OPEN_FAILED" => PresentationText.ShellOpenFailedDetail,
            "PORTABLE_COMMAND_EDITING_UNAVAILABLE" => PresentationText.PortableCommandsDetail,
            "ACCOUNT_LOGIN_REQUIRED" => PresentationText.SignInDetail,
            "ACCOUNT_SIGN_OUT_REQUIRED" => PresentationText.SignOutBeforeServerChange,
            "ACCOUNT_CONNECTION_FAILED" => PresentationText.ConnectionFailedDetail,
            "PC-AGENT-IPC-UNAVAILABLE" or "PC-AGENT-IPC-AUTHENTICATION" or
                "PC-AGENT-CREDENTIAL-ERROR" or "PC-AGENT-ACCESS-DENIED" or
                "PC-AGENT-TIMEOUT" or "PC-AGENT-UNAVAILABLE" => PresentationText.ConnectionFailedDetail,
            "UPDATE_VERIFICATION_FAILED" => PresentationText.UpdateVerificationFailedDetail,
            "UPDATE_METADATA_INVALID" => PresentationText.UpdateMetadataInvalidDetail,
            "UPDATE_INSTALLER_LAUNCH_FAILED" => PresentationText.UpdateInstallerLaunchFailedDetail,
            "UPDATE_INSTALLER_CANCELLED" => PresentationText.MacInstallerCancelled,
            "UPDATE_INSTALLER_FAILED" or "UPDATE_RELAUNCH_FAILED" => PresentationText.MacInstallerFailed,
            "AI_ARCHIVE_UNAVAILABLE" => PresentationText.Pick(
                "AI 加密历史归档密钥暂不可用，当前实时连接不受影响，但离线会话归档已停用。请检查系统钥匙串权限。",
                "The AI encrypted archive key could not be verified. Live connections continue to work, but offline AI archive persistence is disabled."),
            _ => PresentationText.UnexpectedFailureDetail,
        };
        return (string.IsNullOrWhiteSpace(code) ? "UNEXPECTED" : code, detail);
    }

    public async ValueTask DisposeAsync()
    {
        DetectCapabilitiesCommand.Cancel();
        DetectAiAgentsCommand.Cancel();
        lifetimeCancellation.Cancel();
        try { Volatile.Read(ref updateDownloadCancellation)?.Cancel(); }
        catch (ObjectDisposedException) { }
        pendingConfirmation?.TrySetResult(false);
        stateStore.Changed -= StateChanged;
        stateStore.RefreshFailed -= RefreshFailed;
        if (updatePolling is not null)
        {
            try { await updatePolling.ConfigureAwait(false); }
            catch (OperationCanceledException) { }
        }
        await stateStore.DisposeAsync().ConfigureAwait(false);
        updateCheckLock.Dispose();
        lifetimeCancellation.Dispose();
    }
}
