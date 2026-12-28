using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Input;
using Avalonia.Threading;
using Avalonia.VisualTree;
using TermLink.Desktop;
using TermLink.Pc.Contracts;
using TermLink.Platform;
using TermLink.Platform.MacOS;
using TermLink.Presentation;

namespace TermLink.Desktop.HeadlessTests;

internal static class MacUsabilityValidation
{
    public static async Task ValidateAsync()
    {
        var client = new MacClient();
        await using var store = new AgentStateStore(client, TimeSpan.FromMilliseconds(250));
        var runner = new OpenRunner();
        var fixtureRoot = Path.Combine(Path.GetTempPath(), "termlink-mac-headless-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(fixtureRoot);
        var operations = new MacDesktopOperations(new MacPlatformOptions(
            Path.Combine(fixtureRoot, "TermLink.Agent"),
            Path.Combine(fixtureRoot, "agent.sock"),
            Path.Combine(fixtureRoot, "data"),
            Path.Combine(fixtureRoot, "LaunchAgents"),
            1), runner);
        await using var model = new MainWindowViewModel(store, client, new ImmediateUiDispatcher(),
            new PlatformDescriptor(PcPlatform.MacOS, PcArchitecture.Arm64, "macOS validation", "osx-arm64", false),
            desktopOperations: operations, updateCheckInterval: TimeSpan.FromMilliseconds(50));
        var window = new MainWindow { DataContext = model };
        window.Show();
        try
        {
            await store.RefreshAsync();
            await ValidateSessionEndingAsync(model, client, store, window);
            model.Navigate("devices");
            Dispatcher.UIThread.RunJobs();
            Require(model.CanEnableRemoteAccess, "A signed-in Mac with disabled Relay could not enable it while offline.");
            Require(!model.CanRetryConnection, "Disabled Relay offered an ineffective reconnect action.");
            Require(window.FindControl<Button>("ResumeConnectionButton") is { IsVisible: true } resume &&
                Equals(resume.Content, PresentationText.ResumeAutoConnect), "Paused Relay did not offer to resume auto-connect.");
            client.ConnectionState = AgentConnectionState.Reconnecting;
            await store.RefreshAsync(true);
            Dispatcher.UIThread.RunJobs();
            Require(model.IsConnectionBusy && window.FindControl<Button>("RetryConnectionButton")?.IsVisible == false &&
                window.FindControl<Button>("PauseConnectionButton")?.IsVisible == true, "Mac reconnect offered manual retry or could not be paused.");
            client.ConnectionState = AgentConnectionState.ReauthenticationRequired;
            await store.RefreshAsync(true);
            Dispatcher.UIThread.RunJobs();
            Require(window.FindControl<Button>("ConnectionSignInButton") is { IsVisible: true } signIn &&
                Equals(signIn.Content, PresentationText.SignInAgain), "An expired Mac authorization did not offer sign-in again.");
            client.ConnectionState = AgentConnectionState.Offline;
            await store.RefreshAsync(true);
            Require(!model.SupportsTerminalCommandEditing && !model.OpenTerminalCommandEditorCommand.CanExecute(null),
                "Mac exposed a command editor whose configuration cannot be used.");
            model.OpenTerminalCommandEditorCommand.Execute(null);
            Require(!model.Settings.CommandEditorOpen, "Disabled command editor still opened.");
            model.Navigate("settings");
            model.SelectSettingsSection("integration");
            Dispatcher.UIThread.RunJobs();
            Require(window.FindControl<Border>("WindowsTerminalIntegrationCard")?.IsVisible == false,
                "Windows Terminal card remained visible on macOS.");
            Require(window.FindControl<Border>("MacTerminalIntegrationCard")?.IsVisible == true,
                "macOS Terminal card was absent.");
            Require(!model.OpenTerminalIntegrationSettingsCommand.CanExecute(null) && !model.RepairTerminalIntegrationCommand.CanExecute(null),
                "Mac could execute a Windows integration command.");
            model.PerformPlatformActionCommand.Execute("OpenTerminal");
            await DrainAsync(model.PerformPlatformActionCommand);
            Require(runner.Calls == 1, "Mac integration did not reach its native operation.");
            model.SelectSettingsSection("agents");
            await DrainAsync(model.DetectAiAgentsCommand);
            Require(model.Settings.AiAgents.Count == 1 && model.Settings.AiAgents[0].Status == "detected" &&
                model.Settings.AiAgents[0].Detail.Contains("远程 AI 尚未接通"), "Mac detection silently returned empty or advertised remote AI.");
            Require(!model.Sessions.AiStatus.Contains("Windows", StringComparison.Ordinal), "Mac session status still required a Windows Agent upgrade.");
            model.SelectSettingsSection("capabilities");
            await DrainAsync(model.DetectCapabilitiesCommand);
            Require(model.IsCapabilitiesSettingsSelected && window.FindControl<StackPanel>("CapabilitiesSettingsRoot")?.IsVisible == true,
                "Mac capability page did not open.");
            Require(model.Settings.CapabilityChecks.Count >= 18 && model.Settings.CapabilityChecks.Single(x=>x.Id=="remote_cli").Status==CapabilityCheckStatus.NotIntegrated &&
                model.Settings.CapabilityChecks.Single(x=>x.Id=="mac_full_disk").Status==CapabilityCheckStatus.Unknown,
                "Capability page fabricated a remote feature or disk permission.");
            Require(model.Settings.AiAgents[0].ProtocolStatus=="available" && !model.Settings.AiAgents[0].RemoteExecutionAvailable &&
                model.Settings.AiAgents[0].AuthenticationStatus=="not_checked", "Protocol checks became login/remote availability.");
            model.OpenCapabilityActionCommand.Execute("OpenNotificationSettings");
            await DrainAsync(model.OpenCapabilityActionCommand);
            Require(runner.Calls==2,"Permission setting action was not wired.");
            model.OpenCapabilityActionCommand.Execute("account");
            await DrainAsync(model.OpenCapabilityActionCommand);
            Require(model.IsAccountSettingsSelected,"Authorization action did not navigate to account settings.");
            client.FailCapabilities=true;
            model.DetectCapabilitiesCommand.Execute(null);
            await DrainAsync(model.DetectCapabilitiesCommand);
            Require(model.Settings.CapabilityChecks.Any(x=>x.Id=="mac_full_disk") && model.Settings.CapabilityChecks.Single(x=>x.Id=="agent_status").Status==CapabilityCheckStatus.Unknown && model.Settings.AiAgents.Count==0 && model.Settings.AgentDetectionStatus==PresentationText.AgentDetectionFailed && model.Settings.CapabilityDetectionStatus.Contains("未完成"),
                "Failed detection left old permission results appearing current.");
            client.FailCapabilities=false;
            model.DetectCapabilitiesCommand.Execute(null);
            await DrainAsync(model.DetectCapabilitiesCommand);
            Require(model.Settings.CapabilityChecks.Count>=18,"A failed capability check prevented retry.");

            model.SelectSettingsSection("about");
            Dispatcher.UIThread.RunJobs();
            Require(!model.CheckForUpdatesCommand.CanExecute(null) && window.FindControl<Button>("AboutUpdateActionButton")?.IsVisible == false,
                "Mac could run the Windows updater.");
            var tray = DesktopTrayMenu.Create(() => { }, () => throw new Exception("Unexpected update"), () => { }, () => { }, null, model.SupportsAutomaticUpdates);
            Require(!tray.Items.OfType<NativeMenuItem>().Any(item => Equals(item.Header, PresentationText.CheckUpdates)),
                "macOS tray exposed an unsupported update command.");

            // A recoverable IPC failure must publish unavailable state and then
            // restore the same revision, without requiring an application restart.
            client.FailNext = true;
            model.Start();
            await UntilAsync(() => model.AgentUnavailable);
            await UntilAsync(() => !model.AgentUnavailable && model.IsAccountLinked);
            Require(model.CanEnableRemoteAccess, "Mac did not recover from a transient polling failure.");
            Console.WriteLine("PASS macOS UI: native integration, detection, offline Relay enable, update/edit isolation and polling recovery");
        }
        finally
        {
            window.Close();
            try { Directory.Delete(fixtureRoot, recursive: true); } catch { }
        }
    }

    private static async Task ValidateSessionEndingAsync(MainWindowViewModel model, MacClient client, AgentStateStore store, MainWindow window)
    {
        var session = new ManagedSessionSnapshot(Guid.NewGuid(), "Shell fixture", "zsh", ManagedSessionState.Connected,
            1, DateTimeOffset.UnixEpoch, 0);
        client.SetSession(session);
        await store.RefreshAsync(true);
        model.Navigate("sessions");
        Dispatcher.UIThread.RunJobs();
        Require(window.FindControl<ComboBox>("TerminalShellPicker")?.Bounds.Height == 38 &&
                window.FindControl<TextBox>("TerminalDirectoryInput")?.Bounds.Height == 38 &&
                window.FindControl<Button>("CreateTerminalButton")?.Bounds.Height == 38,
            "Shell, working directory and create action should be the same height.");
        var end = window.FindControl<ListBox>("SessionList")!.GetVisualDescendants().OfType<Button>()
            .Single(button => button.Command == model.StopSessionCommand);
        Require(Equals(end.Content, PresentationText.EndSession) && Equals(end.CommandParameter, session.SessionId),
            "The Mac session row did not show End session for the managed shell.");
        end.Command!.Execute(end.CommandParameter);
        await UntilAsync(() => model.ConfirmationVisible);
        Require(model.ConfirmationTitle == PresentationText.ConfirmEndSessionTitle &&
                model.ConfirmationDetail == PresentationText.ConfirmEndSessionDetail(session.Title) &&
                model.ConfirmationAction == PresentationText.EndSession && model.ConfirmationDanger,
            "Mac confirmation did not explain that ending the session closes its shell.");
        Require(client.StopSessionRequested is null, "The Mac session was stopped before confirmation.");
        model.CancelPendingActionCommand.Execute(null);
        await DrainAsync(model.StopSessionCommand);
        Require(client.StopSessionRequested is null && model.Sessions.Items.Single().CanStop,
            "Cancel still stopped the Mac session.");

        (Exception Error, string Code, string Detail)[] failures =
        [
            (new AgentClientOperationException("TERMINAL_SESSION_STOP_FAILED"), "TERMINAL_SESSION_STOP_FAILED", PresentationText.EndSessionFailed(session.Title)),
            (new AgentClientOperationException("TERMINAL_HOST_UNAVAILABLE"), "TERMINAL_HOST_UNAVAILABLE", PresentationText.TerminalHostUnavailable),
            (new AgentClientOperationException("ACCOUNT_CONNECTION_FAILED"), "ACCOUNT_CONNECTION_FAILED", PresentationText.EndSessionUnconfirmed(session.Title)),
            (new OperationCanceledException(), nameof(OperationCanceledException), PresentationText.EndSessionUnconfirmed(session.Title)),
            (new System.Net.Sockets.SocketException(), nameof(System.Net.Sockets.SocketException), PresentationText.EndSessionUnconfirmed(session.Title)),
        ];
        foreach (var (error, code, detail) in failures)
        {
            client.StopSessionFailure = error;
            await ConfirmEndAsync();
            Require(client.StopSessionRequested == session.SessionId && model.Sessions.Items.Single().CanStop &&
                    model.NoticeSeverity == UiNoticeSeverity.Error && model.NoticeCode == code && model.NoticeDetail == detail,
                $"The Mac end-session failure {code} did not surface its own notice and diagnostic code.");
        }

        client.StopSessionFailure = null;
        await ConfirmEndAsync();
        Require(!model.Sessions.Items.Single().CanStop && model.NoticeSeverity == UiNoticeSeverity.Success &&
                model.NoticeTitle == PresentationText.SessionEndedNotice,
            "A successful Mac stop did not show the ended session.");

        client.SetSession(session);
        await store.RefreshAsync(true);
        client.FailNext = true;
        await ConfirmEndAsync();
        Require(model.NoticeSeverity == UiNoticeSeverity.Error && model.NoticeCode == nameof(IOException) &&
                model.NoticeDetail == PresentationText.SessionEndedRefreshFailed,
            "A failed refresh was reported as an unconfirmed stop after the Agent acknowledged it.");
        await store.RefreshAsync(true);
        Require(!model.Sessions.Items.Single().CanStop, "Refreshing did not recover the ended Mac session state.");
        Console.WriteLine("PASS macOS session ending: button, confirmation, cancellation, refusal, success and refresh recovery");

        async Task ConfirmEndAsync()
        {
            model.StopSessionCommand.Execute(session.SessionId);
            await UntilAsync(() => model.ConfirmationVisible);
            model.ConfirmPendingActionCommand.Execute(null);
            await DrainAsync(model.StopSessionCommand);
        }
    }

    private static async Task DrainAsync(AsyncCommand command) => await UntilAsync(() => !command.IsRunning);

    public static async Task ValidateUpdaterAsync()
    {
        var client = new MacClient();
        await using var store = new AgentStateStore(client);
        var operations = new UpdateOperations();
        await using var model = new MainWindowViewModel(store, client, new AvaloniaUiDispatcher(),
            new PlatformDescriptor(PcPlatform.MacOS, PcArchitecture.Arm64, "macOS validation", "osx-arm64", true),
            desktopOperations: operations);
        var window = new MainWindow { DataContext = model };
        window.Show();
        try
        {
            await store.RefreshAsync();
            var restarts = 0;
            model.UpdateInstalled += (_, _) =>
            {
                Require(!model.IsInstallingUpdate && !model.UpdateProgressVisible,
                    "Restart was requested before the install overlay and exit guard were released.");
                restarts++;
            };
            Require(model.CheckForUpdatesCommand.CanExecute(null), "Configured Mac updates remained disabled.");
            model.CheckForUpdatesCommand.Execute(null);
            await UntilAsync(() => model.ConfirmationVisible);
            model.ConfirmPendingActionCommand.Execute(null);
            await UntilAsync(() => model.ConfirmationVisible && operations.Ready);
            Require(model.ConfirmationDetail.Contains(PresentationText.MacInstallerAuthorizationDetail, StringComparison.Ordinal),
                "The Mac installation confirmation did not explain system authorization and task interruption.");
            model.ConfirmPendingActionCommand.Execute(null);
            await UntilAsync(() => model.IsInstallingUpdate);
            Require(model.UpdateProgressVisible && window.FindControl<Button>("CancelUpdateDownloadButton")?.IsVisible == false,
                "System installation still offered download cancellation.");
            var underneath = model.RequestConfirmationAsync("Confirm", "Fixture", CancellationToken.None);
            Dispatcher.UIThread.RunJobs();
            Require(window.FindControl<ProgressBar>("UpdateProgressBar")?.IsFocused == true &&
                !model.CancelUpdateDownloadCommand.CanExecute(null),
                "Installation did not retain focus above confirmation or disable cancellation.");
            var escaped = false;
            void ObserveEscape(object? sender, KeyEventArgs e) => escaped = e.Key == Key.Escape;
            window.KeyDown += ObserveEscape;
            window.KeyPress(Key.Escape, RawInputModifiers.None, PhysicalKey.Escape, null);
            window.KeyRelease(Key.Escape, RawInputModifiers.None, PhysicalKey.Escape, null);
            window.KeyDown -= ObserveEscape;
            model.CancelUpdateDownloadCommand.Execute(null);
            Dispatcher.UIThread.RunJobs();
            Require(!escaped && model.ConfirmationVisible && !underneath.IsCompleted &&
                model.IsInstallingUpdate && !operations.InstallToken.IsCancellationRequested,
                "Escape reached the lower confirmation or cancellation interrupted system installation.");
            model.CancelPendingActionCommand.Execute(null);
            Require(!await underneath.WaitAsync(TimeSpan.FromSeconds(5)), "Lower confirmation was accepted unexpectedly.");
            operations.Installed.TrySetResult();
            await DrainAsync(model.CheckForUpdatesCommand);
            Require(restarts == 1 && !model.IsInstallingUpdate && !model.UpdateProgressVisible,
                "Successful Mac installation did not request one clean restart.");
            // Simulate a late report from a completed operation. It cannot
            // re-enable the install guard or block the relaunch path.
            operations.Progress!.Report(new(1, 1, Installing: true));
            await Task.Delay(20);
            Dispatcher.UIThread.RunJobs();
            Require(!model.IsInstallingUpdate && !model.UpdateProgressVisible, "Late progress restored a completed install overlay.");
            Console.WriteLine("PASS macOS update UI: two confirmations, system-install overlay, ordered restart and late-progress rejection (fixture)");
        }
        finally { window.Close(); }
    }

    private sealed class UpdateOperations : IDesktopOperations
    {
        public bool SupportsWindowsTerminalIntegration => false;
        public bool SupportsMacIntegration => true;
        public bool Ready { get; private set; }
        public IProgress<DesktopUpdateProgress>? Progress { get; private set; }
        public CancellationToken InstallToken { get; private set; }
        public TaskCompletionSource Installed { get; } = new(TaskCreationOptions.RunContinuationsAsynchronously);
        public async ValueTask<DesktopUpdateStatus> CheckForUpdatesAsync(bool install,
            Func<DesktopUpdateStatus, CancellationToken, ValueTask<bool>>? confirm,
            IProgress<DesktopUpdateProgress>? progress, CancellationToken token)
        {
            var status = new DesktopUpdateStatus(DesktopUpdateDecision.Optional, "0.3.17", 147, "Fixture", null);
            if (!install || confirm is null || !await confirm(status, token)) return status;
            progress?.Report(new(1, 1, Verifying: true));
            Ready = true;
            if (!await confirm(status with { ReadyToInstall = true, UsesSystemInstaller = true }, token)) return status;
            Progress = progress;
            InstallToken = token;
            progress?.Report(new(1, 1, Installing: true));
            await Installed.Task.WaitAsync(token);
            return status with { ApplicationRestartRequired = true };
        }
        public ValueTask<string> OpenDiagnosticsDirectoryAsync(CancellationToken token) => throw new NotSupportedException();
        public ValueTask<DesktopTerminalIntegrationSettings> GetTerminalIntegrationSettingsAsync(CancellationToken token) => throw new NotSupportedException();
        public ValueTask<string> ConfigureTerminalIntegrationAsync(bool logo, bool profile, CancellationToken token) => throw new NotSupportedException();
        public ValueTask<string> RepairTerminalIntegrationAsync(CancellationToken token) => throw new NotSupportedException();
    }

    private static async Task UntilAsync(Func<bool> condition)
    {
        var end = DateTime.UtcNow.AddSeconds(5);
        while (!condition())
        {
            Dispatcher.UIThread.RunJobs();
            if (DateTime.UtcNow >= end) throw new TimeoutException("macOS UI validation timed out.");
            await Task.Delay(5);
        }
        Dispatcher.UIThread.RunJobs();
    }
    private static void Require(bool value, string message) { if (!value) throw new InvalidOperationException(message); }

    private sealed class OpenRunner : IMacCommandRunner
    {
        public int Calls { get; private set; }
        public ValueTask<MacProcessResult> RunAsync(string executable, IReadOnlyList<string> arguments, CancellationToken cancellationToken)
        {
            Calls++;
            return ValueTask.FromResult(new MacProcessResult(0, "", ""));
        }
    }

    private sealed class MacClient : IAgentClient
    {
        public bool SupportsTerminalCreation => true;
        public bool FailNext { get; set; }
        public Exception? StopSessionFailure { get; set; }
        public Guid? StopSessionRequested { get; private set; }
        private ManagedSessionSnapshot? session;
        private int revision = 1;

        public void SetSession(ManagedSessionSnapshot value)
        {
            session = value;
            revision++;
        }

        private AgentConnectionState connectionState = AgentConnectionState.Offline;
        public AgentConnectionState ConnectionState
        {
            get => connectionState;
            set { connectionState = value; revision++; }
        }
        public bool FailCapabilities { get;set; }
        public bool SupportsCapabilityDetection=>true;
        public async ValueTask<CapabilityDetectionReport> DetectCapabilitiesAsync(CancellationToken token)
        {
            if(FailCapabilities)throw new IOException("Simulated detection outage");
            var state=await GetStatusAsync(true,token);
            var agents=(await DetectAiAgentsAsync(token)).Select(x=>x with{Protocol="codex",ProtocolStatus="available"}).ToArray();
            return CapabilityReportFactory.Create(state,agents,false,false);
        }
        public bool SupportsAiAgentDetection => true;
        public bool SupportsTerminalCommandEditing => false;
        public bool SupportsRemoteSessions => false;
        public bool SupportsBrowserAuthorizationCancellation => true;
        public ValueTask<IReadOnlyList<AiAgentCapability>> DetectAiAgentsAsync(CancellationToken token) =>
            ValueTask.FromResult<IReadOnlyList<AiAgentCapability>>([new("codex", "Codex", "/test/codex", "1.0", "detected", "local_cli")]);
        public ValueTask<AgentStatusSnapshot> GetStatusAsync(bool forceRefresh, CancellationToken token)
        {
            if (FailNext) { FailNext = false; throw new IOException("Simulated IPC outage"); }
            return ValueTask.FromResult(new AgentStatusSnapshot(revision, DateTimeOffset.UtcNow,
                new PcAgentIdentity(Guid.Parse("a87a387b-3730-4cba-9f25-c5251d34c028"), "Mac", PcPlatform.MacOS, PcArchitecture.Arm64, "macOS", "0.3.16.146"),
                ConnectionState, true, "user", "Mac user", "https://example.invalid", ConnectionState != AgentConnectionState.Offline, null, null,
                new HashSet<string>(), [], session is { } current ? [current] : [], []));
        }
        public ValueTask SetRemoteAccessAsync(bool enabled, CancellationToken token) => ValueTask.CompletedTask;
        public ValueTask RetryConnectionAsync(CancellationToken token) => ValueTask.CompletedTask;
        public ValueTask StopSessionAsync(Guid id, CancellationToken token)
        {
            if (session is not { } current || current.SessionId != id) throw new InvalidOperationException("Unexpected session ID.");
            StopSessionRequested = id;
            if (StopSessionFailure is { } failure) throw failure;
            SetSession(current with { State = ManagedSessionState.Ended });
            return ValueTask.CompletedTask;
        }
        public ValueTask GrantDeviceAsync(Guid id, string permission, CancellationToken token) => throw new NotSupportedException();
        public ValueTask RevokeDeviceAsync(Guid id, CancellationToken token) => throw new NotSupportedException();
        public ValueTask BeginAccountAuthorizationAsync(string name, CancellationToken token) => throw new NotSupportedException();
        public ValueTask LoginAsync(string user, string password, string name, CancellationToken token) => throw new NotSupportedException();
        public ValueTask RegisterAsync(string user, string nickname, string email, string password, string confirmation, string name, CancellationToken token) => throw new NotSupportedException();
        public ValueTask SignOutAsync(CancellationToken token) => throw new NotSupportedException();
        public ValueTask SaveTerminalCommandsAsync(IReadOnlyList<TerminalCommandCapability> commands, CancellationToken token) => throw new NotSupportedException();
    }
}
