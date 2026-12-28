using Avalonia;
using Avalonia.Controls;
using Avalonia.Data.Converters;
using Avalonia.Input;
using Avalonia.Input.Platform;
using Avalonia.Interactivity;
using Avalonia.Markup.Xaml;
using Avalonia.Platform.Storage;
using Avalonia.Threading;
using System.ComponentModel;
using TermLink.Pc.Contracts;
using TermLink.Presentation;

namespace TermLink.Desktop;

public sealed partial class MainWindow : Window
{
    public static readonly FuncValueConverter<double, int> CardColumns =
        new(width => width >= 800 ? 3 : width >= 520 ? 2 : 1);
    public static readonly FuncValueConverter<CapabilityCheckStatus, bool> Available =
        new(status => status == CapabilityCheckStatus.Available);
    public static readonly FuncValueConverter<CapabilityCheckStatus, bool> Limited =
        new(status => status is CapabilityCheckStatus.NeedsAuthorization or CapabilityCheckStatus.Limited);
    public static readonly FuncValueConverter<CapabilityCheckStatus, bool> Missing =
        new(status => status == CapabilityCheckStatus.Missing);
    public static readonly FuncValueConverter<AiAgentCapability, string> ProtocolLabel =
        new(agent => agent?.Protocol switch
        {
            "acp" => "ACP",
            "codex" => "Codex",
            "claude" => "Claude",
            "zcode" => "ZCode",
            null or "" => agent?.Strategy == "local_cli" ? "CLI" : PresentationText.Pick("协议未知", "Unknown"),
            _ => agent.Protocol
        });
    public static readonly FuncValueConverter<bool, string> RemoteLabel =
        new(available => available ? PresentationText.RemoteAvailable : PresentationText.RemoteUnavailable);

    private MainWindowViewModel? observed;
    private IInputElement? returnFocus;
    public MainWindow()
    {
        AvaloniaXamlLoader.Load(this);
        Title = DesktopProductInfo.Title;
        Opened += (_, _) => this.FindControl<Button>("BrowseDirectoryButton")!.IsVisible = StorageProvider.CanPickFolder;
        DataContextChanged += (_, _) => {
            if (observed is not null) observed.PropertyChanged -= ModelChanged;
            returnFocus = null;
            observed = DataContext as MainWindowViewModel;
            if (observed is not null) observed.PropertyChanged += ModelChanged;
            if (observed?.BlockingOverlayVisible == true) Dispatcher.UIThread.Post(FocusTopOverlay);
        };
        Closed += (_, _) => { if (observed is not null) observed.PropertyChanged -= ModelChanged; observed = null; returnFocus = null; };
        // An async command can disable its own button before the overlay opens.
        AddHandler(GotFocusEvent, (_, e) => {
            if (observed?.BlockingOverlayVisible == false) returnFocus = e.Source as IInputElement;
        }, RoutingStrategies.Bubble, handledEventsToo: true);
        AddHandler(KeyDownEvent, (_, e) => {
            if (e.Key != Key.Escape || observed is null || TopOverlay(observed) is not { } overlay) return;
            e.Handled = true;
            overlay.Cancel?.Execute(null);
        }, RoutingStrategies.Tunnel);
    }

    // Match MainWindow.axaml ZIndex for both keyboard dismissal and focus.
    private static (string Target, AsyncCommand? Cancel)? TopOverlay(MainWindowViewModel model)
    {
        if (model.TerminalDiagnosticVisible) return ("CloseTerminalDiagnosticButton", model.CloseTerminalDiagnosticCommand);
        if (model.UpdateProgressVisible)
        {
            if (model.IsInstallingUpdate) return ("UpdateProgressBar", null);
            return ("CancelUpdateDownloadButton", model.CancelUpdateDownloadCommand);
        }
        if (model.AgentDetailsVisible) return ("CloseAgentDetailsButton", model.CloseAgentDetailsCommand);
        if (model.ConfirmationVisible) return ("CancelConfirmationButton", model.CancelPendingActionCommand);
        if (model.Settings.TerminalIntegrationEditorOpen)
            return (model.Settings.CanConfigureTerminalIntegration ? "TerminalAddNoLogoCheckBox" : "CancelTerminalIntegrationButton",
                model.CancelTerminalIntegrationSettingsCommand);
        if (model.Settings.CommandEditorOpen) return ("NewCommandName", model.CancelTerminalCommandEditorCommand);
        return null;
    }

    private void DismissOverlay(object? sender, PointerPressedEventArgs e)
    {
        if (sender != e.Source || observed is null || !e.GetCurrentPoint(this).Properties.IsLeftButtonPressed) return;
        TopOverlay(observed)?.Cancel?.Execute(null);
        e.Handled = true;
    }

    private async void BrowseTerminalDirectory(object? sender, RoutedEventArgs e)
    {
        if (observed is not { } model || !StorageProvider.CanPickFolder) return;
        try
        {
            var folders = await StorageProvider.OpenFolderPickerAsync(new FolderPickerOpenOptions
            {
                Title = PresentationText.TerminalWorkingDirectory,
                AllowMultiple = false
            });
            using var folder = folders.FirstOrDefault();
            if (observed == model && folder?.TryGetLocalPath() is { } path) model.TerminalDirectory = path;
        }
        catch (OperationCanceledException) { }
        catch (Exception error) { await model.ReportFailureAsync(error); }
    }

    private async void CopyAgentPath(object? sender, RoutedEventArgs e)
    {
        if (observed?.SelectedAgent is { HasPath: true } agent)
            await CopyTextAsync(agent.Path, "AgentCopyStatus");
    }

    private async void CopyDiagnostics(object? sender, RoutedEventArgs e)
    {
        if (observed?.Diagnostics is not { } info) return;
        await CopyTextAsync($"""
            PC ID: {info.PcId}
            {PresentationText.Revision}: {info.Revision}
            {PresentationText.ObservedAt}: {info.ObservedAt}
            Relay: {info.ServerOrigin}
            {PresentationText.Capabilities}: {info.Capabilities}
            {PresentationText.LastError}: {info.LastError}
            """, "DiagnosticsCopyStatus");
    }

    private async Task CopyTextAsync(string text, string feedback)
    {
        var status = this.FindControl<TextBlock>(feedback)!;
        try
        {
            if (Clipboard is null) throw new InvalidOperationException();
            await Clipboard.SetTextAsync(text);
            status.Text = PresentationText.Copied;
        }
        catch (Exception error) when (error is System.Runtime.InteropServices.COMException or InvalidOperationException or NotSupportedException)
        {
            status.Text = PresentationText.CopyFailed;
        }
    }

    private async void CopyTerminalDiagnostic(object? sender, RoutedEventArgs e)
    {
        if (observed?.TerminalDiagnosticVisible != true || Clipboard is null) return;
        try { await Clipboard.SetTextAsync(observed.TerminalDiagnosticText); }
        catch (Exception error) when (error is System.Runtime.InteropServices.COMException || error is InvalidOperationException)
        { this.FindControl<TextBox>("TerminalDiagnosticTextBox")?.SelectAll(); }
    }

    private void ModelChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(MainWindowViewModel.SettingsSection))
        {
            this.FindControl<ScrollViewer>("SettingsContentScroll")!.Offset = Vector.Zero;
            this.FindControl<TextBlock>("DiagnosticsCopyStatus")!.Text = null;
            if (observed?.IsCommandsSettingsSelected == true && this.FindControl<ListBox>("CommandList") is { ItemCount: > 0 } list)
                list.ScrollIntoView(0);
        }
        if (e.PropertyName == nameof(MainWindowViewModel.SelectedAgent))
        {
            this.FindControl<ScrollViewer>("AgentDetailsScroll")!.Offset = Vector.Zero;
            this.FindControl<TextBlock>("AgentCopyStatus")!.Text = null;
        }
        if (e.PropertyName == nameof(MainWindowViewModel.BlockingOverlayVisible) ||
            (e.PropertyName == nameof(MainWindowViewModel.IsInstallingUpdate) && observed?.UpdateProgressVisible == true))
            Dispatcher.UIThread.Post(FocusTopOverlay);
    }

    private void FocusTopOverlay()
    {
        if (observed is null || !IsVisible) return;
        if (TopOverlay(observed) is { } overlay) this.FindControl<Control>(overlay.Target)?.Focus();
        else returnFocus?.Focus();
    }
}
