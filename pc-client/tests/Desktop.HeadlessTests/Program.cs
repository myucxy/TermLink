using System.Diagnostics;
using System.Globalization;
using Avalonia;
using Avalonia.Automation;
using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Controls.Primitives;
using Avalonia.Styling;
using Avalonia.VisualTree;
using Avalonia.Input;
using Avalonia.Input.Platform;
using Avalonia.Interactivity;
using Avalonia.LogicalTree;
using Avalonia.Threading;
using TermLink.Desktop;
using TermLink.Pc.Contracts;
using TermLink.Platform;
using TermLink.Presentation;

namespace TermLink.Desktop.HeadlessTests;

public static class Program
{
    [STAThread]
    public static void Main(string[] args)
    {
        if (args.Length != 0 && args is not ["--ui-only"])
            throw new ArgumentException("Usage: Desktop.HeadlessTests [--ui-only]");
        AppBuilder.Configure<App>()
            .UseHeadless(new AvaloniaHeadlessPlatformOptions())
            .SetupWithoutStarting();

        // SetupWithoutStarting has no running dispatcher loop. Keep pumping
        // the UI thread while awaited command continuations are queued to it.
        var validation = ValidateAsync(uiOnly: args.Length != 0);
        var deadline = Stopwatch.StartNew();
        while (!validation.IsCompleted && deadline.Elapsed < TimeSpan.FromSeconds(90))
        {
            Dispatcher.UIThread.RunJobs();
            Thread.Sleep(1);
        }
        if (!validation.IsCompleted) throw new TimeoutException("Headless UI validation did not complete.");
        validation.GetAwaiter().GetResult();
    }

    private static async Task ValidateAsync(bool uiOnly)
    {
        await StartupAuthorizationValidation.RunAsync();

        Require(MainWindowViewModel.DefaultUpdateCheckInterval == TimeSpan.FromMinutes(30),
            "The default update-check interval is not 30 minutes.");

        var identity = new PcAgentIdentity(
            Guid.Parse("f77bd947-015a-49b5-9f93-df8397983209"),
            "headless-pc-with-a-name-that-must-not-expand-the-sidebar",
            PcPlatform.Windows,
            PcArchitecture.X64,
            "Windows headless",
            "0.2.0-preview.1");
        var sessions = Enumerable.Range(0, 100)
            .Select(index => new ManagedSessionSnapshot(
                Guid.Parse($"00000000-0000-0000-0000-{index + 1:000000000000}"),
                $"session-{index:000}",
                "pwsh",
                ManagedSessionState.Connected,
                index % 3,
                DateTimeOffset.UnixEpoch.AddSeconds(index),
                (ulong)index))
            .ToArray();
        var devices = Enumerable.Range(0, 100)
            .Select(index => new AccountDeviceSnapshot(
                Guid.Parse($"10000000-0000-0000-0000-{index + 1:000000000000}"),
                $"android-{index:000}",
                "ANDROID",
                index % 2 == 0 ? "CONTROL" : "VIEW",
                index % 3 != 0))
            .ToArray();
        var terminalCommands = new[]
        {
            new TerminalCommandCapability("pwsh", "PowerShell 7", "pwsh.exe", Array.Empty<string>(), true),
            new TerminalCommandCapability("custom-existing", "Existing", "cmd.exe", new[] { "/k" }, false),
        };
        var snapshot = new AgentStatusSnapshot(
            1,
            DateTimeOffset.UnixEpoch,
            identity,
            AgentConnectionState.Connected,
            true,
            "headless-user-with-a-very-long-account-name",
            "清风惹尘丶的超长昵称用于验证侧栏省略",
            "https://example.invalid",
            true,
            null,
            null,
            new HashSet<string> { PcCapabilityIds.RealtimeTerminalV1 },
            terminalCommands,
            sessions,
            devices);
        var client = new StaticAgentClient(snapshot);
        var desktopOperations = new FixtureDesktopOperations();
        await using var stateStore = new AgentStateStore(client, TimeSpan.FromMinutes(1));
        var telemetry = new CapturingNavigationTelemetry();
        var viewModel = new MainWindowViewModel(
            stateStore,
            client,
            new ImmediateUiDispatcher(),
            new PlatformDescriptor(PcPlatform.Windows, PcArchitecture.X64, "Windows headless", "win-x64", false),
            telemetry,
            desktopOperations,
            noticeAutoDismissDelay: TimeSpan.FromMilliseconds(250));
        var window = new MainWindow { DataContext = viewModel };
        window.Show();
        await stateStore.RefreshAsync();
        Dispatcher.UIThread.RunJobs();

        var connectionRoot = RequireControl<Control>(window, "ConnectionPageRoot");
        var sessionsRoot = RequireControl<Grid>(window, "SessionsPageRoot");
        var settingsRoot = RequireControl<Grid>(window, "SettingsPageRoot");
        var devicesRoot = RequireControl<Control>(window, "DevicesPageRoot");
        var accountRoot = RequireControl<Control>(window, "AccountPageRoot");
        var diagnosticsRoot = RequireControl<Control>(window, "DiagnosticsPageRoot");
        var integrationRoot = RequireControl<Control>(window, "IntegrationSettingsRoot");
        var aboutRoot = RequireControl<Control>(window, "AboutSettingsRoot");
        var sessionList = RequireControl<ListBox>(window, "SessionList");
        var commandList = RequireControl<ListBox>(window, "CommandList");
        var devicesContentRoot = RequireControl<StackPanel>(window, "DevicesContentRoot");
        var settingsContentScroll = RequireControl<ScrollViewer>(window, "SettingsContentScroll");
        var settingsContentRoot = RequireControl<Grid>(window, "SettingsContentRoot");
        var noticeOverlay = RequireControl<Grid>(window, "NoticeOverlay");
        var currentPageTitle = RequireControl<TextBlock>(window, "CurrentPageTitleText");
        var currentPageSubtitle = RequireControl<TextBlock>(window, "CurrentPageSubtitleText");
        var serverStatusPill = RequireControl<Border>(window, "ServerStatusPill");
        var serverStatusDot = RequireControl<Border>(window, "ServerStatusDot");
        var sidebarComputerCard = RequireControl<Border>(window, "SidebarComputerCard");
        var sidebarAccountButton = RequireControl<Button>(window, "SidebarAccountButton");
        var sidebarLoginButton = RequireControl<Button>(window, "SidebarLoginButton");
        var sidebarUpdateButton = RequireControl<Button>(window, "SidebarUpdateButton");
        var sidebarComputerName = RequireControl<TextBlock>(window, "SidebarComputerNameText");
        var sidebarNickname = RequireControl<TextBlock>(window, "SidebarNicknameText");
        var sidebarUsername = RequireControl<TextBlock>(window, "SidebarUsernameText");
        var sidebarAvatarInitial = RequireControl<TextBlock>(window, "SidebarAvatarInitialText");
        var aboutUpdateAction = RequireControl<Button>(window, "AboutUpdateActionButton");
        var confirmationOverlay = RequireControl<Control>(window, "ConfirmationOverlay");
        var updateProgressOverlay = RequireControl<Control>(window, "UpdateProgressOverlay");
        var cancelUpdateDownload = RequireControl<Button>(window, "CancelUpdateDownloadButton");
        var configureTerminalIntegration = RequireControl<Button>(window, "ConfigureTerminalIntegrationButton");
        var terminalIntegrationEditor = RequireControl<Control>(window, "TerminalIntegrationEditor");
        var terminalAddNoLogo = RequireControl<CheckBox>(window, "TerminalAddNoLogoCheckBox");
        var terminalAddNoProfile = RequireControl<CheckBox>(window, "TerminalAddNoProfileCheckBox");
        Require(viewModel.Sessions.Sessions.Count == 100, "The 100-session snapshot was not applied.");
        var diagnosticItem = viewModel.Sessions.Items[0] with { TerminalDiagnostic = "TL-DIAG/2\nsequence=<ESC>[?9999h\n" };
        var diagnosticSnapshot = viewModel.Sessions.Sessions[0] with { TerminalDiagnostic = diagnosticItem.TerminalDiagnostic };
        Require(!diagnosticItem.ToString().Contains("9999", StringComparison.Ordinal) &&
            !diagnosticSnapshot.ToString().Contains("9999", StringComparison.Ordinal) &&
            !System.Text.Json.JsonSerializer.Serialize(diagnosticItem).Contains("9999", StringComparison.Ordinal) &&
            !System.Text.Json.JsonSerializer.Serialize(diagnosticSnapshot).Contains("9999", StringComparison.Ordinal),
            "Terminal evidence escaped into general record logging or serialization.");
        viewModel.ShowTerminalDiagnosticCommand.Execute(diagnosticItem);
        await DrainCommandAsync(viewModel.ShowTerminalDiagnosticCommand);
        Dispatcher.UIThread.RunJobs();
        Require(viewModel.TerminalDiagnosticVisible && viewModel.BlockingOverlayVisible &&
            RequireControl<Control>(window, "TerminalDiagnosticOverlay").IsVisible,
            "The protocol diagnostic overlay did not open and block underlying actions.");
        Require(RequireControl<TextBox>(window, "TerminalDiagnosticTextBox").Text == diagnosticItem.TerminalDiagnostic &&
            RequireControl<TextBox>(window, "TerminalDiagnosticTextBox").IsReadOnly,
            "Protocol evidence must remain selectable, read-only, and unchanged.");
        Require(RequireControl<Button>(window, "CloseTerminalDiagnosticButton").IsFocused,
            "Terminal diagnostics did not receive keyboard focus.");
        PressEscape(window);
        await DrainCommandAsync(viewModel.CloseTerminalDiagnosticCommand);
        Dispatcher.UIThread.RunJobs();
        Require(!viewModel.TerminalDiagnosticVisible && !viewModel.BlockingOverlayVisible && viewModel.TerminalDiagnosticText.Length == 0,
            "Closing protocol details retained sensitive text or blocked normal actions.");
        Require(viewModel.Devices.Devices.Count == 100, "The 100-device snapshot was not applied.");
        Require(viewModel.Settings.TerminalCommands.Count == 2, "Terminal commands were not applied.");
        Require(viewModel.SessionCountText == PresentationText.SessionCount(100),
            "The localized session-count display text was not composed by the presentation layer.");
        Require(viewModel.Sessions.Items[0].DetailText.Contains(" · ", StringComparison.Ordinal)
                && viewModel.Devices.Items[0].DetailText.Contains(" · ", StringComparison.Ordinal),
            "Theme-safe session and device detail text was not composed by the presentation layer.");
        Require(viewModel.CurrentPage.Key == "devices" && viewModel.Pages.Count == 3,
            "The Android-aligned three-destination desktop shell was not selected by default.");
        Require(viewModel.IsConnected && !viewModel.IsConnectionBusy && !viewModel.IsServerDisconnected &&
                viewModel.StatusText == PresentationText.RelayConnected &&
                serverStatusPill.Classes.Contains("positive") &&
                serverStatusDot.Classes.Contains("online") &&
                !serverStatusDot.Classes.Contains("warning") &&
                !serverStatusDot.Classes.Contains("error"),
            "The top-right server indicator did not show green only for a connected server.");
        Require(currentPageTitle.Text == PresentationText.Devices &&
                currentPageSubtitle.Text == PresentationText.DeviceHeaderSummary(
                    viewModel.RemoteAccessStatusText,
                    viewModel.ActiveSessionCount) &&
                !devicesContentRoot.GetLogicalDescendants().OfType<TextBlock>()
                    .Any(text => text.Text == identity.Name ||
                                 (text.Text?.Contains("Relay", StringComparison.OrdinalIgnoreCase) ?? false)),
            "The device page did not move its summary into the shared header or still repeated the PC name/Relay state.");
        Require(sidebarAccountButton.IsVisible && !sidebarLoginButton.IsVisible &&
                sidebarNickname.Text == snapshot.AccountNickname &&
                sidebarUsername.Text == $"@{snapshot.AccountUsername}" &&
                sidebarAvatarInitial.Text == "清",
            "The sidebar did not show the signed-in nickname, username, and Unicode avatar initial.");
        Require(sidebarComputerName.TextTrimming.ToString() == "CharacterEllipsis" &&
                sidebarNickname.TextTrimming.ToString() == "CharacterEllipsis" &&
                sidebarUsername.TextTrimming.ToString() == "CharacterEllipsis" &&
                sidebarComputerName.TextWrapping.ToString() == "NoWrap",
            "Long sidebar identity labels are not constrained to one ellipsized line.");
        var navigationButtons = window.GetLogicalDescendants()
            .OfType<Button>()
            .Where(button => button.Classes.Contains("nav"))
            .ToArray();
        var computerNameOrigin = sidebarComputerName.TranslatePoint(new Point(0, 0), window);
        var nicknameOrigin = sidebarNickname.TranslatePoint(new Point(0, 0), window);
        Require(navigationButtons.Length == 3 &&
                navigationButtons.All(button =>
                    button.HorizontalAlignment == Avalonia.Layout.HorizontalAlignment.Stretch &&
                    Math.Abs(button.Bounds.Width - sidebarComputerCard.Bounds.Width) < 0.5),
            "The primary navigation selection area does not fill the available sidebar width.");
        Require(sidebarAccountButton.HorizontalAlignment == Avalonia.Layout.HorizontalAlignment.Stretch &&
                Math.Abs(sidebarComputerCard.Bounds.Width - sidebarAccountButton.Bounds.Width) < 0.5 &&
                computerNameOrigin.HasValue && nicknameOrigin.HasValue &&
                Math.Abs(computerNameOrigin.Value.X - nicknameOrigin.Value.X) < 0.5,
            "The sidebar computer and account cards do not share the same width and text baseline. " +
            $"computerWidth={sidebarComputerCard.Bounds.Width}, " +
            $"accountWidth={sidebarAccountButton.Bounds.Width}, " +
            $"computerX={computerNameOrigin?.X}, nicknameX={nicknameOrigin?.X}, " +
            $"accountAlignment={sidebarAccountButton.HorizontalAlignment}");
        Require(noticeOverlay.HorizontalAlignment == Avalonia.Layout.HorizontalAlignment.Right &&
                noticeOverlay.VerticalAlignment == Avalonia.Layout.VerticalAlignment.Bottom &&
                Grid.GetRow(noticeOverlay) == 1 && noticeOverlay.GetValue(Panel.ZIndexProperty) > 0,
            "Notices are not rendered as a bottom-right overlay above page content.");
        Require(devicesContentRoot.Margin.Right == 0 && settingsContentRoot.Margin.Right == 0 &&
                settingsContentScroll.AllowAutoHide && ScrollViewer.GetAllowAutoHide(sessionList) &&
                ScrollViewer.GetVerticalScrollBarVisibility(sessionList) == ScrollBarVisibility.Auto,
            "Content has a redundant scrollbar gutter or an always-visible scrollbar.");
        Require(window.Width == 980 && window.Height == 680 && window.MinWidth == 820 && window.MinHeight == 600,
            "The main window lost the compact layout or its new default size.");

        viewModel.Navigate("sessions");
        Dispatcher.UIThread.RunJobs();
        Require(currentPageTitle.Text == PresentationText.Sessions &&
                currentPageSubtitle.Text == viewModel.SessionCountText,
            "The session page did not move its count into the shared header.");
        Require(sessionList.ItemsPanelRoot is VirtualizingStackPanel, "The session list is not virtualized.");
        viewModel.Sessions.AiSessions.Add(new AiSessionSummary("a", "Task", "ZCode", "/tmp", "interrupted"));
        viewModel.Sessions.AiSessions.Add(new AiSessionSummary("b", "Task", "Codex", "/tmp", "exited"));
        viewModel.Sessions.Search = "Task";
        Dispatcher.UIThread.RunJobs();
        var dots = sessionList.GetVisualDescendants().OfType<Border>()
            .Where(b => b.Classes.Contains("status-dot") && b.DataContext is AiSessionRow).ToArray();
        Require(dots.Length == 2 && dots[0].Classes.Contains("warning") && !dots[1].Classes.Contains("warning") &&
                dots.All(b => !b.Classes.Contains("online")), "Stopped AI sessions were marked online.");
        viewModel.Sessions.AiSessions.Clear();
        viewModel.Sessions.Search = "";
        viewModel.Navigate("settings");
        viewModel.SelectSettingsSection("agents");
        await DrainCommandAsync(viewModel.DetectAiAgentsCommand);
        Dispatcher.UIThread.RunJobs();
        Require(viewModel.IsAgentsSettingsSelected && viewModel.Settings.AiAgents.Single().Id == "zcode", "AI settings did not discover and display ZCode.");
        Require(viewModel.CurrentPageSubtitle == "AI Agent", "AI settings header still shows General.");
        viewModel.DetectAiAgentsCommand.Execute(null);
        await DrainCommandAsync(viewModel.DetectAiAgentsCommand);
        Require(viewModel.Settings.AiAgents.Count == 1, "AI rescan duplicated entries.");
        Require(viewModel.Settings.AiAgents.Single().Strategy == "native", "ZCode must use the native session strategy.");
        Require(typeof(MainWindowViewModel).GetProperty("SaveZcodeRemoteCommand") == null &&
            typeof(SettingsPageViewModel).GetProperty("ZcodeRemoteUrl") == null, "Retired URL entry point remained exposed.");
        await ValidateAgentLayoutAsync(window, viewModel, settingsContentScroll);
        viewModel.SelectSettingsSection("commands");
        Dispatcher.UIThread.RunJobs();
        Require(!commandList.GetVisualAncestors().Contains(settingsContentScroll) && settingsContentScroll.Offset == Vector.Zero,
            "Commands share a nested scroll container or retained the previous settings offset.");
        Require(currentPageTitle.Text == PresentationText.Settings &&
                currentPageSubtitle.Text == PresentationText.Commands,
            "The settings page did not move its selected section into the shared header.");
        Require(commandList.ItemsPanelRoot is VirtualizingStackPanel, "The command list is not virtualized.");

        viewModel.OpenTerminalCommandEditorCommand.Execute(null);
        await DrainCommandAsync(viewModel.OpenTerminalCommandEditorCommand);
        Require(viewModel.Settings.CommandEditorOpen, "The custom-command editor did not open explicitly.");
        viewModel.Settings.NewCommandName = "Custom shell";
        viewModel.Settings.NewExecutable = "custom-shell.exe";
        viewModel.Settings.NewArguments = "--login";
        viewModel.AddTerminalCommandCommand.Execute(null);
        await DrainCommandAsync(viewModel.AddTerminalCommandCommand);
        Require(viewModel.Settings.TerminalCommands.Count == 3, "A manual command was not added.");
        Require(viewModel.Settings.HasUnsavedCommands && !viewModel.Settings.CommandEditorOpen,
            "A custom command did not enter the explicit unsaved state.");
        var added = viewModel.Settings.TerminalCommands.Single(command => command.DisplayName == "Custom shell");
        Require(added.RunAsAdministrator,
            "A custom command did not enforce administrator launch after the UI option was removed.");
        viewModel.RemoveTerminalCommandCommand.Execute(added);
        await DrainCommandAsync(viewModel.RemoveTerminalCommandCommand);
        Require(viewModel.Settings.TerminalCommands.Count == 2, "A manual command was not removed.");
        var detected = viewModel.Settings.TerminalCommands[0];
        viewModel.OpenTerminalCommandEditorCommand.Execute(detected);
        await DrainCommandAsync(viewModel.OpenTerminalCommandEditorCommand);
        Require(viewModel.Settings.CommandEditorOpen && viewModel.Settings.EditingCommandId == detected.Id,
            "An auto-detected command was not editable.");
        viewModel.Settings.NewCommandName = "PowerShell edited";
        viewModel.AddTerminalCommandCommand.Execute(null);
        await DrainCommandAsync(viewModel.AddTerminalCommandCommand);
        detected = viewModel.Settings.TerminalCommands.Single(command => command.Id == detected.Id);
        Require(detected.DisplayName == "PowerShell edited",
            "Editing an auto-detected command did not update its display name.");
        viewModel.RemoveTerminalCommandCommand.Execute(detected);
        await DrainCommandAsync(viewModel.RemoveTerminalCommandCommand);
        Require(viewModel.Settings.TerminalCommands.Count == 1, "An auto-detected command was not removable.");
        viewModel.SaveTerminalCommandsCommand.Execute(null);
        await DrainCommandAsync(viewModel.SaveTerminalCommandsCommand);
        Require(client.SavedTerminalCommands.Any(command =>
                command.Id == "pwsh" && command.Detected && !command.Enabled),
            "Deleting an auto-detected command did not persist a disabled override.");

        var enhancedCommand = new TerminalCommandCapability(
            "powershell-7-enhanced", "PowerShell 7（增强终端）", "pwsh.exe",
            new[] { "-NoLogo" }, true, false);
        client.CurrentSnapshot = snapshot with
        {
            Revision = 2,
            TerminalCommands = terminalCommands.Append(enhancedCommand).ToArray()
        };
        await stateStore.RefreshAsync(true);
        Dispatcher.UIThread.RunJobs();
        var enhancedSetting = viewModel.Settings.TerminalCommands.Single(command =>
            command.Id == enhancedCommand.Id);
        Require(!enhancedSetting.RunAsAdministrator,
            "Refreshing Windows settings changed the enhanced terminal to administrator launch.");
        viewModel.OpenTerminalCommandEditorCommand.Execute(enhancedSetting);
        await DrainCommandAsync(viewModel.OpenTerminalCommandEditorCommand);
        viewModel.Settings.NewCommandName = "Enhanced edited";
        viewModel.AddTerminalCommandCommand.Execute(null);
        await DrainCommandAsync(viewModel.AddTerminalCommandCommand);
        viewModel.SaveTerminalCommandsCommand.Execute(null);
        await DrainCommandAsync(viewModel.SaveTerminalCommandsCommand);
        Require(client.SavedTerminalCommands.Single(command => command.Id == enhancedCommand.Id)
                .RunAsAdministrator == false,
            "Editing or saving Windows settings changed the enhanced terminal to administrator launch.");

        viewModel.SelectSettingsSection("about");
        Dispatcher.UIThread.RunJobs();
        Require(viewModel.IsAboutSettingsSelected && aboutRoot.IsVisible &&
                viewModel.Settings.Author == "清风惹尘丶" &&
                !viewModel.Settings.HasReleaseNotes,
            "The About section did not expose the author or started with hard-coded release notes.");
        viewModel.CheckForUpdatesCommand.Execute(null);
        await DrainCommandAsync(viewModel.CheckForUpdatesCommand);
        Require(viewModel.Settings.HasReleaseNotes &&
                viewModel.Settings.ReleaseNotes == "GitHub Releases fixture" &&
                viewModel.Settings.ReleaseNotesTitle.Contains("45", StringComparison.Ordinal),
            "The About section did not render the structured GitHub Releases notes fixture.");
        desktopOperations.Status = new DesktopUpdateStatus(
            DesktopUpdateDecision.Optional,
            "0.3.0",
            52,
            "New version fixture",
            "fixture update available");
        viewModel.CheckForUpdatesCommand.Execute(null);
        await WaitForAsync(() => viewModel.ConfirmationVisible,
            "An available update did not open the main-window confirmation overlay.");
        Dispatcher.UIThread.RunJobs();
        Require(confirmationOverlay.IsVisible && viewModel.HasAvailableUpdate && sidebarUpdateButton.IsVisible &&
                viewModel.UpdateActionText == PresentationText.StartUpdate &&
                Equals(aboutUpdateAction.Content, PresentationText.StartUpdate),
            "An available update was not confirmed inside the main window.");
        viewModel.ConfirmPendingActionCommand.Execute(null);
        await DrainCommandAsync(viewModel.ConfirmPendingActionCommand);
        await WaitForAsync(
            () => desktopOperations.InstallRequested && viewModel.UpdateProgressVisible &&
                  viewModel.UpdateProgressPercent == 50,
            "A confirmed update did not expose live download progress.");
        Require(updateProgressOverlay.IsVisible && cancelUpdateDownload.IsVisible &&
                viewModel.UpdateProgressText.Contains("50%", StringComparison.Ordinal) &&
                viewModel.UpdateProgressText.Contains("5.0 MB", StringComparison.Ordinal),
            "The update progress overlay did not render progress and cancellation inside the main window.");
        Require(cancelUpdateDownload.IsFocused && cancelUpdateDownload.Command == viewModel.CancelUpdateDownloadCommand,
            "Download progress did not focus the active cancellation control.");
        PressEscape(window);
        await DrainCommandAsync(viewModel.CancelUpdateDownloadCommand);
        await DrainCommandAsync(viewModel.CheckForUpdatesCommand);
        Require(desktopOperations.InstallCanceled && !viewModel.UpdateProgressVisible,
            "Cancelling the main-window update progress did not cancel and close the download.");
        desktopOperations.CompleteDownload = true;
        viewModel.CheckForUpdatesCommand.Execute(null);
        await WaitForAsync(() => viewModel.ConfirmationVisible, "Download confirmation missing.");
        viewModel.ConfirmPendingActionCommand.Execute(null);
        await DrainCommandAsync(viewModel.ConfirmPendingActionCommand);
        await WaitForAsync(() => viewModel.ConfirmationVisible && desktopOperations.VerifiedConfirmationRequested,
            "A verified download did not request separate installation confirmation.");
        Require(!viewModel.UpdateProgressVisible && viewModel.ConfirmationDetail.Contains("AI", StringComparison.Ordinal),
            "Install confirmation overlapped download progress or omitted active tasks.");
        viewModel.CancelPendingActionCommand.Execute(null);
        await DrainCommandAsync(viewModel.CancelPendingActionCommand);
        await DrainCommandAsync(viewModel.CheckForUpdatesCommand);
        Require(!desktopOperations.InstallerStarted && viewModel.Settings.UpdateStatusText.Contains("verified", StringComparison.OrdinalIgnoreCase),
            "Install later launched the installer or lost verified status.");
        viewModel.Navigate("devices");
        viewModel.OpenAboutUpdatesCommand.Execute(null);
        await DrainCommandAsync(viewModel.OpenAboutUpdatesCommand);
        Require(viewModel.IsSettingsPageSelected && viewModel.IsAboutSettingsSelected && aboutRoot.IsVisible,
            "The sidebar update entry did not navigate directly to About updates.");
        viewModel.SelectSettingsSection("integration");
        Dispatcher.UIThread.RunJobs();
        Require(viewModel.IsIntegrationSettingsSelected && integrationRoot.IsVisible,
            "The update action was not separated from the integration section.");
        Require(configureTerminalIntegration.Focus(), "Could not focus Terminal settings.");
        var receivedEscape = false;
        void ObserveEscape(object? sender, KeyEventArgs e) => receivedEscape = e.Key == Key.Escape;
        configureTerminalIntegration.KeyDown += ObserveEscape;
        PressEscape(window);
        configureTerminalIntegration.KeyDown -= ObserveEscape;
        Require(receivedEscape, "The window intercepted Escape without a blocking overlay.");

        configureTerminalIntegration.Command!.Execute(null);
        await DrainCommandAsync(viewModel.OpenTerminalIntegrationSettingsCommand);
        Require(viewModel.BlockingOverlayVisible && !configureTerminalIntegration.IsEffectivelyEnabled &&
                terminalAddNoLogo.IsFocused && KeyboardNavigation.GetTabNavigation(terminalIntegrationEditor) == KeyboardNavigationMode.Cycle,
            "Terminal settings did not block background actions, focus the first option or confine Tab navigation.");
        Require(AutomationProperties.GetName(terminalAddNoLogo) == PresentationText.AddNoLogo &&
                AutomationProperties.GetName(terminalAddNoProfile) == PresentationText.AddNoProfile,
            "Terminal option names do not match their localized labels.");
        viewModel.Settings.TerminalAddNoLogo = false;
        PressEscape(window);
        await DrainCommandAsync(viewModel.CancelTerminalIntegrationSettingsCommand);
        Require(!viewModel.BlockingOverlayVisible && !terminalIntegrationEditor.IsVisible &&
                configureTerminalIntegration.IsFocused && desktopOperations.ConfiguredTerminalSettings is null,
            "Escape saved the Terminal draft or failed to restore focus to the opener.");

        // With multiple overlays, one Escape dismisses only the highest ZIndex.
        viewModel.OpenTerminalCommandEditorCommand.Execute(null);
        await DrainCommandAsync(viewModel.OpenTerminalCommandEditorCommand);
        desktopOperations.CanConfigureTerminal = false;
        viewModel.OpenTerminalIntegrationSettingsCommand.Execute(null);
        await DrainCommandAsync(viewModel.OpenTerminalIntegrationSettingsCommand);
        var nestedConfirmation = viewModel.RequestConfirmationAsync("Confirm", "Fixture", CancellationToken.None);
        Dispatcher.UIThread.RunJobs();
        PressEscape(window);
        Require(!await nestedConfirmation.WaitAsync(TimeSpan.FromSeconds(5)), "Escape accepted a nested confirmation.");
        Dispatcher.UIThread.RunJobs();
        Require(terminalIntegrationEditor.IsVisible && RequireControl<Button>(window, "CancelTerminalIntegrationButton").IsFocused,
            "Read-only Terminal settings did not focus the enabled Cancel button after confirmation.");
        PressEscape(window);
        await DrainCommandAsync(viewModel.CancelTerminalIntegrationSettingsCommand);
        Require(!terminalIntegrationEditor.IsVisible && viewModel.Settings.CommandEditorOpen &&
                RequireControl<TextBox>(window, "NewCommandName").IsFocused,
            "Closing Terminal settings also dismissed the underlying command editor or lost focus.");
        PressEscape(window);
        await DrainCommandAsync(viewModel.CancelTerminalCommandEditorCommand);
        Require(!viewModel.BlockingOverlayVisible && configureTerminalIntegration.IsFocused,
            "Closing the last overlay did not return focus to the page.");
        desktopOperations.CanConfigureTerminal = true;
        configureTerminalIntegration.Command!.Execute(null);
        await DrainCommandAsync(viewModel.OpenTerminalIntegrationSettingsCommand);
        Dispatcher.UIThread.RunJobs();
        Require(terminalIntegrationEditor.IsVisible && terminalAddNoLogo.IsChecked == true &&
                terminalAddNoProfile.IsChecked == false,
            "The Terminal integration editor did not expose the requested parameter defaults.");
        viewModel.Settings.TerminalAddNoLogo = false;
        viewModel.Settings.TerminalAddNoProfile = true;
        viewModel.SaveTerminalIntegrationSettingsCommand.Execute(null);
        await DrainCommandAsync(viewModel.SaveTerminalIntegrationSettingsCommand);
        Dispatcher.UIThread.RunJobs();
        Require(!terminalIntegrationEditor.IsVisible && !viewModel.BlockingOverlayVisible && configureTerminalIntegration.IsFocused &&
                desktopOperations.ConfiguredTerminalSettings == (false, true),
            "The Terminal integration editor did not save the two independent parameter switches. " +
            $"visible={terminalIntegrationEditor.IsVisible}, " +
            $"saved={desktopOperations.ConfiguredTerminalSettings}");

        viewModel.Navigate("sessions");
        var firstSessionId = viewModel.Sessions.Items[0].SessionId;
        viewModel.StopSessionCommand.Execute(firstSessionId);
        await WaitForAsync(() => viewModel.ConfirmationVisible, "A destructive session action did not request confirmation.");
        Require(!client.StopSessionCalled, "The session was stopped before confirmation.");
        Require(viewModel.StopSessionText == PresentationText.StopSession &&
                viewModel.ConfirmationTitle == PresentationText.ConfirmStopSessionTitle &&
                viewModel.ConfirmationAction == PresentationText.ConfirmStopSessionTitle &&
                viewModel.ConfirmationDetail == PresentationText.ConfirmStopSessionDetail(viewModel.Sessions.Items[0].Title),
            "Windows session confirmation changed from stopping remote access.");
        Dispatcher.UIThread.RunJobs();
        Require(RequireControl<Button>(window, "CancelConfirmationButton").IsFocused,
            "Confirmation did not focus Cancel.");
        PressEscape(window);
        await DrainCommandAsync(viewModel.CancelPendingActionCommand);
        await DrainCommandAsync(viewModel.StopSessionCommand);
        Require(!client.StopSessionCalled, "Cancelling the confirmation still stopped the session.");

        desktopOperations.FailUpdateChecks = true;
        viewModel.CheckForUpdatesCommand.Execute(null);
        await DrainCommandAsync(viewModel.CheckForUpdatesCommand);
        Require(viewModel.OperationMessage.Contains(PresentationText.UnexpectedFailureDetail, StringComparison.Ordinal) &&
                !viewModel.Settings.HasReleaseNotes &&
                viewModel.Settings.UpdateStatusText.Contains("GitHub Releases", StringComparison.Ordinal),
            "A GitHub Releases failure was not localized or isolated from previously loaded release notes.");
        viewModel.OpenDiagnosticsDirectoryCommand.Execute(null);
        await DrainCommandAsync(viewModel.OpenDiagnosticsDirectoryCommand);
        Require(viewModel.NoticeCode == "ACCESS_DENIED" && viewModel.NoticeDetail == PresentationText.AccessDeniedDetail,
            "A path-access failure was not classified as ACCESS_DENIED.");
        await viewModel.ReportFailureAsync(new InvalidOperationException("PRODUCTION_REQUEST_FAILED"));
        Require(viewModel.NoticeCode == "PRODUCTION_REQUEST_FAILED" &&
                viewModel.NoticeDetail == PresentationText.ConnectionFailedDetail,
            "An unavailable production identity service was not shown as a connection failure.");
        await viewModel.ReportFailureAsync(new System.Security.Cryptography.CryptographicException("signature fixture"));
        Require(viewModel.NoticeCode == "UPDATE_VERIFICATION_FAILED" &&
                viewModel.NoticeDetail == PresentationText.UpdateVerificationFailedDetail,
            "A failed update signature check was not shown as an update verification failure.");
        await viewModel.ReportFailureAsync(new InvalidOperationException("无法启动已验证的 TermLink 安装程序。"));
        Require(viewModel.NoticeCode == "UPDATE_INSTALLER_LAUNCH_FAILED" &&
                viewModel.NoticeDetail == PresentationText.UpdateInstallerLaunchFailedDetail,
            "A failed installer launch was not shown as an installer launch failure.");
        var originalUiCulture = CultureInfo.CurrentUICulture;
        try
        {
            foreach (var culture in new[] { "zh-CN", "en-US" })
            {
                CultureInfo.CurrentUICulture = CultureInfo.GetCultureInfo(culture);
                await viewModel.ReportFailureAsync(new AgentClientOperationException("PC_AGENT_CLEANUP_INCOMPLETE"));
                Require(viewModel.NoticeCode == "PC_AGENT_CLEANUP_INCOMPLETE" &&
                        viewModel.NoticeDetail == PresentationText.AgentCleanupIncompleteDetail,
                    "Cleanup failure was shown as an unrelated account error.");
            }
            CultureInfo.CurrentUICulture = CultureInfo.GetCultureInfo("zh-CN");
            await viewModel.ReportFailureAsync(new AgentClientOperationException(
                "PC_AGENT_EXITED",
                "TermLink Agent failed: raw English diagnostic",
                125));
            Require(viewModel.NoticeCode == "PC_AGENT_EXITED" &&
                    viewModel.NoticeDetail == PresentationText.AgentExitedDetail &&
                    !viewModel.NoticeDetail.Contains("raw English", StringComparison.Ordinal),
                "A Chinese Agent failure exposed the raw English diagnostic.");
            CultureInfo.CurrentUICulture = CultureInfo.GetCultureInfo("en-US");
            await viewModel.ReportFailureAsync(new AgentClientOperationException("PC_AGENT_RESTART_TIMEOUT"));
            Require(viewModel.NoticeCode == "PC_AGENT_RESTART_TIMEOUT" &&
                    viewModel.NoticeDetail == PresentationText.AgentRestartTimeoutDetail,
                "The English Agent restart failure was not localized.");
            await viewModel.ReportFailureAsync(new AgentClientOperationException("ACCOUNT_CALLBACK_LISTENER_FAILED"));
            Require(viewModel.NoticeCode == "ACCOUNT_CALLBACK_LISTENER_FAILED" &&
                    viewModel.NoticeDetail == PresentationText.BrowserCallbackListenerFailedDetail,
                "A browser callback listener failure was not localized.");
            await viewModel.ReportFailureAsync(new AgentClientOperationException("ACCOUNT_BROWSER_OPEN_FAILED"));
            Require(viewModel.NoticeCode == "ACCOUNT_BROWSER_OPEN_FAILED" &&
                    viewModel.NoticeDetail == PresentationText.BrowserOpenFailedDetail,
                "A browser launch failure was not localized.");
            await viewModel.ReportFailureAsync(new AgentClientOperationException("ACCOUNT_AUTHORIZATION_FAILED"));
            Require(viewModel.NoticeCode == "ACCOUNT_AUTHORIZATION_FAILED" &&
                    viewModel.NoticeDetail == PresentationText.BrowserAuthorizationFailedDetail,
                "A legacy Agent browser-authorization failure was not localized.");
            await viewModel.ReportFailureAsync(new AgentClientOperationException("ACCOUNT_MACHINE_IDENTITY_UNAVAILABLE"));
            Require(viewModel.NoticeCode == "ACCOUNT_MACHINE_IDENTITY_UNAVAILABLE" &&
                    viewModel.NoticeDetail == PresentationText.MachineIdentityUnavailableDetail,
                "A stable-machine Server compatibility failure was not localized.");
        }
        finally
        {
            CultureInfo.CurrentUICulture = originalUiCulture;
        }
        Thread.Sleep(150);
        await viewModel.ReportFailureAsync(new TimeoutException("notice timer reset fixture"));
        Thread.Sleep(150);
        Dispatcher.UIThread.RunJobs();
        Require(viewModel.HasNotice && viewModel.NoticeCode == "TIMEOUT",
            "A newer notice did not reset the five-second auto-dismiss countdown.");
        Thread.Sleep(350); Dispatcher.UIThread.RunJobs();
        Require(viewModel.HasNotice && viewModel.NoticeCode == "TIMEOUT", "An actionable failure disappeared automatically.");

        client.CurrentSnapshot = AgentStatusSnapshot.Disconnected(identity, "PC-AGENT-TIMEOUT", "fixture") with { Revision = 100 };
        await stateStore.RefreshAsync(); Dispatcher.UIThread.RunJobs();
        Require(viewModel.AgentUnavailable && !viewModel.IsAccountSignedOut && !viewModel.HasNoSessions &&
            viewModel.Account.CurrentUsername == snapshot.AccountUsername && viewModel.Sessions.Items.All(s => !s.CanStop),
            "Unavailable IPC was misrepresented as sign-out/empty sessions or left destructive controls enabled.");
        client.CurrentSnapshot = snapshot with { Revision = 101 };
        await stateStore.RefreshAsync(); Dispatcher.UIThread.RunJobs();
        Require(!viewModel.AgentUnavailable && viewModel.Account.PcName == identity.Name, "Recovery did not restore the real registered identity.");
        viewModel.Navigate("sessions");
        viewModel.Sessions.Search = "session-099";
        Require(viewModel.Sessions.VisibleItems.Count == 1, "Session search did not filter real titles.");
        viewModel.Sessions.Search = "no-matching-session";
        Dispatcher.UIThread.RunJobs();
        Require(!sessionList.IsVisible && RequireControl<Border>(window, "SessionSearchEmpty").IsVisible,
            "Session search left a blank list instead of the no-results message.");
        viewModel.Sessions.Search = "";
        Dispatcher.UIThread.RunJobs();
        Require(sessionList.IsVisible && !RequireControl<Border>(window, "SessionSearchEmpty").IsVisible,
            "Clearing session search did not restore the session list.");

        var reauthenticationSnapshot = snapshot with
        {
            Revision = 2,
            ConnectionState = AgentConnectionState.ReauthenticationRequired,
            LastErrorCode = "ACCOUNT_REAUTH_REQUIRED",
            LastErrorDetail = "Authentication expired",
        };
        var reauthenticationClient = new StaticAgentClient(reauthenticationSnapshot);
        var reauthenticationStore = new AgentStateStore(reauthenticationClient, TimeSpan.FromMinutes(1));
        await using var reauthenticationViewModel = new MainWindowViewModel(
            reauthenticationStore,
            reauthenticationClient,
            new ImmediateUiDispatcher(),
            new PlatformDescriptor(PcPlatform.Windows, PcArchitecture.X64, "Windows headless", "win-x64", false));
        var reauthenticationWindow = new MainWindow { DataContext = reauthenticationViewModel };
        reauthenticationWindow.Show();
        await reauthenticationStore.RefreshAsync();
        Dispatcher.UIThread.RunJobs();
        reauthenticationViewModel.Navigate("settings");
        reauthenticationViewModel.SelectSettingsSection("account");
        Dispatcher.UIThread.RunJobs();
        Require(reauthenticationViewModel.Account.AccountLinked &&
                reauthenticationViewModel.RequiresReauthentication &&
                !reauthenticationViewModel.IsAccountLinked &&
                reauthenticationViewModel.IsAccountSignedOut &&
                !reauthenticationViewModel.CanRetryConnection &&
                !reauthenticationViewModel.CanDisableRemoteAccess,
            "Expired Windows credentials still appeared as a usable signed-in account.");
        var accountSignInCard = RequireControl<Control>(reauthenticationWindow, "AccountSignInCard");
        var browserAuthorizationButton = RequireControl<Button>(reauthenticationWindow, "BrowserAccountAuthorizationButton");
        Require(!RequireControl<Control>(reauthenticationWindow, "LinkedAccountCard").IsVisible &&
                accountSignInCard.IsVisible &&
                !RequireControl<Button>(reauthenticationWindow, "SidebarAccountButton").IsVisible &&
                RequireControl<Button>(reauthenticationWindow, "SidebarLoginButton").IsVisible &&
                reauthenticationViewModel.AccountActionText == PresentationText.SignInAgain &&
                reauthenticationViewModel.AccountStateTitle == PresentationText.AuthenticationExpired,
            "The account page did not replace Sign out with the web reauthorization entry.");
        Require(!accountSignInCard.GetLogicalDescendants().OfType<TextBox>().Any() &&
                browserAuthorizationButton.IsVisible &&
                Equals(browserAuthorizationButton.Content, PresentationText.BrowserAccountAuthorization),
            "The account page still exposed native credential fields or omitted the web authorization action.");
        browserAuthorizationButton.Command!.Execute(null);
        await DrainCommandAsync(reauthenticationViewModel.BeginAccountAuthorizationCommand);
        Require(reauthenticationClient.BeginAccountAuthorizationCalled &&
                reauthenticationClient.AuthorizedPcName == reauthenticationViewModel.Account.PcName,
            "The web authorization action did not send the current PC name to the Agent.");
        reauthenticationViewModel.Navigate("devices");
        reauthenticationViewModel.OpenAccountSettingsCommand.Execute(null);
        await DrainCommandAsync(reauthenticationViewModel.OpenAccountSettingsCommand);
        Require(reauthenticationViewModel.IsSettingsPageSelected &&
                reauthenticationViewModel.IsAccountSettingsSelected,
            "The sign-in-expired action did not navigate directly to web account authorization.");
        reauthenticationWindow.Close();

        var durations = new List<double>(300);
        var keys = new[] { "connection", "settings", "sessions" };
        for (var index = 0; index < 300; index++)
        {
            var startedAt = Stopwatch.GetTimestamp();
            viewModel.Navigate(keys[index % keys.Length]);
            Dispatcher.UIThread.RunJobs();
            durations.Add(Stopwatch.GetElapsedTime(startedAt).TotalMilliseconds);
        }

        Require(ReferenceEquals(connectionRoot, RequireControl<Control>(window, "ConnectionPageRoot")),
            "The connection page was reconstructed during navigation.");
        Require(ReferenceEquals(sessionsRoot, RequireControl<Grid>(window, "SessionsPageRoot")),
            "The sessions page was reconstructed during navigation.");
        Require(ReferenceEquals(settingsRoot, RequireControl<Grid>(window, "SettingsPageRoot")),
            "The settings page was reconstructed during navigation.");
        Require(ReferenceEquals(devicesRoot, RequireControl<Control>(window, "DevicesPageRoot")),
            "The devices page was reconstructed during navigation.");
        Require(ReferenceEquals(accountRoot, RequireControl<Control>(window, "AccountPageRoot")),
            "The account page was reconstructed during navigation.");
        Require(ReferenceEquals(diagnosticsRoot, RequireControl<Control>(window, "DiagnosticsPageRoot")),
            "The diagnostics page was reconstructed during navigation.");
        var p95 = Percentile(durations, 0.95);
        Require(p95 <= 100, $"Headless navigation P95 exceeded 100 ms: {p95:F3} ms.");
        Require(telemetry.Measurements.Count >= 299, "Navigation telemetry did not capture page transitions.");

        var controlLifetime = new ControlUiWindowLifetime();
        var closeProbe = new Window();
        closeProbe.Closing += controlLifetime.HandleClosing;
        closeProbe.Show();
        closeProbe.Close();
        Dispatcher.UIThread.RunJobs();
        Require(!closeProbe.IsVisible && !controlLifetime.ExitRequested,
            "Closing the control window did not hide it while keeping the UI lifetime active.");
        closeProbe.Show();
        controlLifetime.RequestExit();
        closeProbe.Close();
        Dispatcher.UIThread.RunJobs();
        Require(!closeProbe.IsVisible && controlLifetime.ExitRequested,
            "Explicit control-UI exit did not allow the window to close.");

        var terminal = new NativeTerminalWindow("termlink-display-" + Guid.NewGuid().ToString("N"), Environment.ProcessId);
        try
        {
            // Inspect the actual toolbar without connecting to a SessionHost.
            var toolbar = ((DockPanel)terminal.Content!).Children.OfType<WrapPanel>().Single();
            var buttons = toolbar.GetLogicalDescendants().OfType<Button>().ToArray();
            Require(buttons.Length >= 8 && buttons.All(b => b.Classes.Contains("toolbar") && double.IsNaN(b.Width)),
                "Native terminal actions no longer share the compact auto-width toolbar style.");
        }
        finally { terminal.Close(); }

        VerifyHiddenStartupBehavior(snapshot);
        if (uiOnly) Console.WriteLine("SKIP single-instance activation (--ui-only, requires a named pipe).");
        else VerifySingleInstanceActivation();
        await MacCommandEditingValidation.RunAsync();
        await CompleteExitValidation.ValidateAsync();
        await MacUsabilityValidation.ValidateAsync();
        await MacUsabilityValidation.ValidateUpdaterAsync();

        var periodicOperations = new FixtureDesktopOperations();
        var periodicClient = new StaticAgentClient(snapshot);
        var periodicStore = new AgentStateStore(periodicClient, TimeSpan.FromMinutes(1));
        var periodicViewModel = new MainWindowViewModel(
            periodicStore,
            periodicClient,
            new ImmediateUiDispatcher(),
            new PlatformDescriptor(PcPlatform.Windows, PcArchitecture.X64, "Windows headless", "win-x64", false),
            desktopOperations: periodicOperations,
            updateCheckInterval: TimeSpan.FromMilliseconds(20));
        try
        {
            periodicViewModel.Start();
            Require(
                SpinWait.SpinUntil(() => periodicOperations.CheckCount >= 2, TimeSpan.FromSeconds(5)),
                "The lifecycle update monitor did not perform periodic silent checks.");
        }
        finally
        {
            periodicViewModel.DisposeAsync().AsTask().GetAwaiter().GetResult();
            periodicStore.DisposeAsync().AsTask().GetAwaiter().GetResult();
        }

        Console.WriteLine(
            $"Avalonia headless shell passed: cached pages, virtualized 100-session list, About/integration, commands, overlay focus and Escape, tray-window lifecycle and failure isolation, navigation P95={p95:F3} ms.");
        window.Close();
    }

    private static async Task ValidateAgentLayoutAsync(MainWindow window, MainWindowViewModel model, ScrollViewer scroll)
    {
        var items = RequireControl<ItemsControl>(window, "AgentCards");
        var search = RequireControl<TextBox>(window, "AgentSearch");
        for (var i = 1; i < 12; i++)
            model.Settings.AiAgents.Add(new AiAgentCapability($"cli{i}", $"CLI {i}", "", "1", i % 2 == 0 ? "missing" : "runtime_blocked")
                { Protocol = "acp", DetectionCode = "AI_RUNTIME_BLOCKED" });

        foreach (var theme in new[] { ThemeVariant.Light, ThemeVariant.Dark })
        foreach (var (width, height, columns) in new[] { (820, 600, 2), (980, 680, 2), (1440, 900, 3) })
        {
            window.RequestedThemeVariant = theme;
            window.Width = width;
            window.Height = height;
            Dispatcher.UIThread.RunJobs();
            var cards = items.GetVisualDescendants().OfType<Border>().Where(b => b.Classes.Contains("agent-card")).ToArray();
            Require(items.ItemsPanelRoot is UniformGrid grid && grid.Columns == columns && cards.Length == 12 &&
                    cards[0].Bounds.Width >= 245 && cards.All(c => Math.Abs(c.Bounds.Height - cards[0].Bounds.Height) < 1),
                $"Agent grid failed at {width} ({theme}), width {items.Bounds.Width}, columns {(items.ItemsPanelRoot as UniformGrid)?.Columns}.");
            var actions = cards.Take(columns).Select(c => c.GetVisualDescendants().OfType<Button>().First()).ToArray();
            Require(actions.All(b => b.Bounds.Height == 32 && b.TranslatePoint(default, items)?.Y == actions[0].TranslatePoint(default, items)?.Y),
                "Card actions have different heights or baselines.");
            Require(search.Bounds.Width >= 205 && search.Bounds.Height == 38 && !items.GetVisualDescendants().OfType<Expander>().Any(),
                $"Search or card density regressed at {width} ({search.Bounds}).");
            var thumb = scroll.GetVisualDescendants().OfType<ScrollBar>()
                .Single(b => b.IsVisible && b.Orientation == Avalonia.Layout.Orientation.Vertical)
                .GetVisualDescendants().OfType<Thumb>().Single();
            Require(thumb.Bounds.Width == 6 && (thumb.RenderTransform?.Value.M11 ?? 1) == 1 &&
                    thumb.TranslatePoint(default, items)?.X >= items.Bounds.Width,
                "The scrollbar thumb is hidden by the Fluent transform or overlaps the card edge.");
            var top = search.TranslatePoint(default, window);
            scroll.Offset = new Vector(0, 120);
            Dispatcher.UIThread.RunJobs();
            Require(scroll.Offset.Y > 0 && search.TranslatePoint(default, window) == top, "Agent search scrolled with the cards.");
            scroll.Offset = Vector.Zero;
        }
        window.Width = 980;
        window.Height = 680;
        window.RequestedThemeVariant = ThemeVariant.Default;
        Dispatcher.UIThread.RunJobs();
        items.MaxWidth = 500;
        Dispatcher.UIThread.RunJobs();
        Require(items.ItemsPanelRoot is UniformGrid { Columns: 1 }, "A narrow card area must switch to one column.");
        items.ClearValue(Control.MaxWidthProperty);
        model.Settings.AiAgentFilter = "missing";
        model.Settings.AiAgentSearch = "ACP";
        Dispatcher.UIThread.RunJobs();
        Require(items.ItemCount == 11, "Filtering by protocol and readiness returned the wrong cards.");
        model.Settings.AiAgentFilter = "ready";
        model.Settings.AiAgentSearch = "";
        Dispatcher.UIThread.RunJobs();
        Require(items.ItemCount == 1, "The ready filter did not remove missing tools.");
        model.Settings.AiAgentFilter = "all";
        Dispatcher.UIThread.RunJobs();
        var details = items.GetVisualDescendants().OfType<Button>().First(b => b.Command == model.ShowAgentDetailsCommand);
        details.Focus();
        details.Command!.Execute(details.CommandParameter);
        await DrainCommandAsync(model.ShowAgentDetailsCommand);
        Require(model.BlockingOverlayVisible && RequireControl<Button>(window, "CloseAgentDetailsButton").IsFocused &&
                RequireControl<SelectableTextBlock>(window, "AgentPathText").Text == model.Settings.AiAgents[0].Path,
            "Agent details did not receive focus or display the selected path.");
        var copy = RequireControl<Button>(window, "CopyAgentPathButton");
        copy.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Dispatcher.UIThread.RunJobs();
        Require(window.Clipboard is not null && await window.Clipboard.TryGetTextAsync() == model.SelectedAgent!.Path,
            "Copy path did not put the unmodified executable path on the headless clipboard.");
        PressEscape(window);
        await DrainCommandAsync(model.CloseAgentDetailsCommand);
        Require(!model.BlockingOverlayVisible && model.SelectedAgent == null && details.IsFocused,
            "Agent details did not clear selection and return focus on Escape.");
        var missing = model.Settings.AiAgents[1];
        model.ShowAgentDetailsCommand.Execute(missing);
        await DrainCommandAsync(model.ShowAgentDetailsCommand);
        Require(!copy.IsEffectivelyVisible && RequireControl<Border>(window, "AgentDetailsOverlay")
                .GetVisualDescendants().OfType<SelectableTextBlock>().Any(t => t.IsEffectivelyVisible && t.Text == missing.DetectionSummary),
            "An absent executable showed a copy action or hid the detection warning.");
        PressEscape(window);
        await DrainCommandAsync(model.CloseAgentDetailsCommand);
        scroll.Offset = new Vector(0, 180);
        Require(scroll.Offset.Y > 0, "Settings scroll reset fixture did not overflow.");
        model.SelectSettingsSection("general");
        Dispatcher.UIThread.RunJobs();
        Require(scroll.Offset == Vector.Zero, "A new settings page kept the previous scroll offset.");
        Console.WriteLine("PASS Agent grid at 820, 980 and 1440 in both themes, sticky toolbar, filters, copy path, warnings and focus return");
    }

    private static void PressEscape(Window window)
    {
        window.KeyPress(Key.Escape, RawInputModifiers.None, PhysicalKey.Escape, null);
        window.KeyRelease(Key.Escape, RawInputModifiers.None, PhysicalKey.Escape, null);
    }

    private static async Task DrainCommandAsync(AsyncCommand command)
    {
        var deadline = DateTime.UtcNow.AddSeconds(5);
        while (command.IsRunning && DateTime.UtcNow < deadline)
        {
            Dispatcher.UIThread.RunJobs();
            await Task.Delay(1);
        }
        Dispatcher.UIThread.RunJobs();
        Require(!command.IsRunning, "An async UI command did not complete.");
    }

    private static Task WaitForAsync(Func<bool> condition, string message)
    {
        var deadline = DateTime.UtcNow.AddSeconds(5);
        while (!condition() && DateTime.UtcNow < deadline)
        {
            Dispatcher.UIThread.RunJobs();
            Thread.Sleep(1);
        }
        Dispatcher.UIThread.RunJobs();
        Require(condition(), message);
        return Task.CompletedTask;
    }

    private static void VerifyHiddenStartupBehavior(AgentStatusSnapshot snapshot)
    {
        Require(!TermLink.Desktop.Program.ShouldStartHidden(Array.Empty<string>()),
            "A normal manual launch must show the main window.");
        Require(TermLink.Desktop.Program.ShouldStartHidden(new[] { "--start-hidden" }),
            "An autostart --start-hidden launch did not suppress the main window.");
        Require(TermLink.Desktop.Program.ShouldStartHidden(new[] { "--START-HIDDEN" }),
            "Case-insensitive --start-hidden did not suppress the main window.");
        Require(TermLink.Desktop.Program.ShouldStartHidden(Array.Empty<string>(), isVerifyingInstallation: true),
            "Update verification startup did not suppress the main window.");
        Require(TermLink.Desktop.Program.ShouldSignalPrimaryInstance(startHidden: false),
            "A manual secondary launch must activate the primary window.");
        Require(!TermLink.Desktop.Program.ShouldSignalPrimaryInstance(startHidden: true),
            "A hidden secondary launch must not pop open the primary window.");

        var hiddenClient = new StaticAgentClient(snapshot);
        var hiddenStore = new AgentStateStore(hiddenClient, TimeSpan.FromMinutes(1));
        var hiddenViewModel = new MainWindowViewModel(
            hiddenStore,
            hiddenClient,
            new ImmediateUiDispatcher(),
            new PlatformDescriptor(PcPlatform.Windows, PcArchitecture.X64, "Windows headless", "win-x64", false));
        var hiddenWindow = new MainWindow { DataContext = hiddenViewModel };
        var lifetime = new ControlUiWindowLifetime();
        hiddenWindow.Closing += lifetime.HandleClosing;
        try
        {
            hiddenStore.RefreshAsync().GetAwaiter().GetResult();
            Dispatcher.UIThread.RunJobs();
            Require(!hiddenWindow.IsVisible, "Hidden startup showed the main window before explicit activation.");
            hiddenWindow.Show();
            Dispatcher.UIThread.RunJobs();
            Require(hiddenWindow.IsVisible, "Explicit activation did not show a hidden-started main window.");
            hiddenWindow.Close();
            Dispatcher.UIThread.RunJobs();
            Require(!hiddenWindow.IsVisible && !lifetime.ExitRequested,
                "Closing an explicitly shown window did not return it to the tray.");
        }
        finally
        {
            lifetime.RequestExit();
            hiddenWindow.Close();
            hiddenViewModel.DisposeAsync().AsTask().GetAwaiter().GetResult();
            hiddenStore.DisposeAsync().AsTask().GetAwaiter().GetResult();
        }
    }

    private static void VerifySingleInstanceActivation()
    {
        var scope = "headless-" + Guid.NewGuid().ToString("N");
        using var primary = new SingleInstanceCoordinator(scope);
        Require(primary.TryAcquire(), "The first desktop instance did not acquire ownership.");
        var activated = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        primary.StartListening(() => activated.TrySetResult());
        var secondaryResult = Task.Run(async () =>
        {
            using var secondary = new SingleInstanceCoordinator(scope);
            return !secondary.TryAcquire() &&
                await secondary.SignalPrimaryAsync(TimeSpan.FromSeconds(5)).ConfigureAwait(false);
        }).GetAwaiter().GetResult();
        Require(secondaryResult, "A second desktop instance did not signal the primary instance.");
        activated.Task.WaitAsync(TimeSpan.FromSeconds(5)).GetAwaiter().GetResult();
    }

    private static T RequireControl<T>(Control root, string name) where T : Control =>
        root.FindControl<T>(name) ?? throw new InvalidOperationException($"Control '{name}' was not found.");

    private static double Percentile(IEnumerable<double> values, double percentile)
    {
        var sorted = values.Order().ToArray();
        var index = (int)Math.Ceiling(sorted.Length * percentile) - 1;
        return sorted[Math.Clamp(index, 0, sorted.Length - 1)];
    }

    private static void Require(bool condition, string message)
    {
        if (!condition) throw new InvalidOperationException(message);
    }

    private sealed class StaticAgentClient(AgentStatusSnapshot snapshot) : IAgentClient
    {
        public bool SupportsAiAgentDetection => true;
        public AgentStatusSnapshot CurrentSnapshot { get; set; } = snapshot;
        public bool StopSessionCalled { get; private set; }
        public bool BeginAccountAuthorizationCalled { get; private set; }
        public string AuthorizedPcName { get; private set; } = string.Empty;
        public IReadOnlyList<TerminalCommandCapability> SavedTerminalCommands { get; private set; } = Array.Empty<TerminalCommandCapability>();
        public ValueTask<IReadOnlyList<AiAgentCapability>> DetectAiAgentsAsync(CancellationToken cancellationToken) =>
            ValueTask.FromResult<IReadOnlyList<AiAgentCapability>>(new[] { new AiAgentCapability("zcode", "ZCode", "D:\\ZCode\\zcode.exe", "1", "available", "native") });
        public ValueTask<AgentStatusSnapshot> GetStatusAsync(bool forceRefresh, CancellationToken cancellationToken) =>
            ValueTask.FromResult(CurrentSnapshot);

        public ValueTask SetRemoteAccessAsync(bool enabled, CancellationToken cancellationToken) =>
            ValueTask.CompletedTask;

        public ValueTask RetryConnectionAsync(CancellationToken cancellationToken) => ValueTask.CompletedTask;
        public ValueTask StopSessionAsync(Guid sessionId, CancellationToken cancellationToken)
        {
            StopSessionCalled = true;
            return ValueTask.CompletedTask;
        }
        public ValueTask GrantDeviceAsync(Guid deviceId, string permission, CancellationToken cancellationToken) => ValueTask.CompletedTask;
        public ValueTask RevokeDeviceAsync(Guid deviceId, CancellationToken cancellationToken) => ValueTask.CompletedTask;
        public ValueTask BeginAccountAuthorizationAsync(string pcName, CancellationToken cancellationToken)
        {
            BeginAccountAuthorizationCalled = true;
            AuthorizedPcName = pcName;
            return ValueTask.CompletedTask;
        }
        public ValueTask LoginAsync(string username, string password, string pcName, CancellationToken cancellationToken) => ValueTask.CompletedTask;
        public ValueTask RegisterAsync(string username, string nickname, string email, string password, string passwordConfirmation, string pcName, CancellationToken cancellationToken) => ValueTask.CompletedTask;
        public ValueTask SignOutAsync(CancellationToken cancellationToken) => ValueTask.CompletedTask;
        public ValueTask SaveTerminalCommandsAsync(IReadOnlyList<TerminalCommandCapability> commands, CancellationToken cancellationToken)
        {
            SavedTerminalCommands = commands.ToArray();
            return ValueTask.CompletedTask;
        }
    }

    private sealed class CapturingNavigationTelemetry : INavigationTelemetry
    {
        public List<NavigationMeasurement> Measurements { get; } = new();
        public void Record(NavigationMeasurement measurement) => Measurements.Add(measurement);
    }

    private sealed class FixtureDesktopOperations : IDesktopOperations
    {
        public bool FailUpdateChecks { get; set; }
        public bool InstallRequested { get; private set; }
        public bool InstallCanceled { get; private set; }
        public bool CompleteDownload { get; set; }
        public bool VerifiedConfirmationRequested { get; private set; }
        public bool InstallerStarted { get; private set; }
        public bool CanConfigureTerminal { get; set; } = true;
        private int checkCount;
        public int CheckCount => Volatile.Read(ref checkCount);
        public (bool AddNoLogo, bool AddNoProfile)? ConfiguredTerminalSettings { get; private set; }
        public DesktopUpdateStatus Status { get; set; } = new(
            DesktopUpdateDecision.NoUpdate,
            "0.2.4",
            45,
            "GitHub Releases fixture",
            "fixture is current");

        public async ValueTask<DesktopUpdateStatus> CheckForUpdatesAsync(
            bool install,
            Func<DesktopUpdateStatus, CancellationToken, ValueTask<bool>>? confirm,
            IProgress<DesktopUpdateProgress>? progress,
            CancellationToken cancellationToken)
        {
            Interlocked.Increment(ref checkCount);
            if (FailUpdateChecks) throw new InvalidOperationException("operation fixture");
            if (!install || Status.Decision is not (DesktopUpdateDecision.Optional or DesktopUpdateDecision.Required))
                return Status;
            if (confirm is null || !await confirm(Status, cancellationToken)) return Status;
            InstallRequested = true;
            progress?.Report(new DesktopUpdateProgress(5 * 1024 * 1024, 10 * 1024 * 1024));
            if (CompleteDownload) {
                progress?.Report(new DesktopUpdateProgress(10 * 1024 * 1024, 10 * 1024 * 1024, true));
                var ready = Status with { ReadyToInstall = true, Message = "Downloaded and verified" };
                VerifiedConfirmationRequested = true;
                InstallerStarted = await confirm(ready, cancellationToken);
                return ready;
            }
            try
            {
                await Task.Delay(Timeout.InfiniteTimeSpan, cancellationToken);
            }
            catch (OperationCanceledException)
            {
                InstallCanceled = true;
                throw;
            }
            return Status;
        }
        public ValueTask<string> OpenDiagnosticsDirectoryAsync(CancellationToken cancellationToken) =>
            ValueTask.FromException<string>(new UnauthorizedAccessException("Access to path is denied"));
        public ValueTask<DesktopTerminalIntegrationSettings> GetTerminalIntegrationSettingsAsync(
            CancellationToken cancellationToken) =>
            ValueTask.FromResult(new DesktopTerminalIntegrationSettings(
                AddNoLogo: true,
                AddNoProfile: false,
                CanConfigure: CanConfigureTerminal));
        public ValueTask<string> ConfigureTerminalIntegrationAsync(
            bool addNoLogo,
            bool addNoProfile,
            CancellationToken cancellationToken)
        {
            ConfiguredTerminalSettings = (addNoLogo, addNoProfile);
            return ValueTask.FromResult("configured");
        }
        public ValueTask<string> RepairTerminalIntegrationAsync(CancellationToken cancellationToken) =>
            ValueTask.FromResult("repaired");
    }
}
