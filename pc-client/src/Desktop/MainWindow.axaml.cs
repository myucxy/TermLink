using Avalonia.Controls;
using Avalonia.Markup.Xaml;
using Avalonia.Input;
using Avalonia.Input.Platform;
using Avalonia.Interactivity;
using Avalonia.Threading;
using System.ComponentModel;
using TermLink.Presentation;

namespace TermLink.Desktop;

public sealed partial class MainWindow : Window
{
    private MainWindowViewModel? observed;
    private IInputElement? returnFocus;
    public MainWindow()
    {
        AvaloniaXamlLoader.Load(this);
        Title = DesktopProductInfo.Title;
        DataContextChanged += (_, _) => {
            if (observed is not null) observed.PropertyChanged -= OverlayChanged;
            returnFocus = null;
            observed = DataContext as MainWindowViewModel;
            if (observed is not null) observed.PropertyChanged += OverlayChanged;
            if (observed?.BlockingOverlayVisible == true) Dispatcher.UIThread.Post(FocusTopOverlay);
        };
        Closed += (_, _) => { if (observed is not null) observed.PropertyChanged -= OverlayChanged; observed = null; returnFocus = null; };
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
        if (model.ConfirmationVisible) return ("CancelConfirmationButton", model.CancelPendingActionCommand);
        if (model.Settings.TerminalIntegrationEditorOpen)
            return (model.Settings.CanConfigureTerminalIntegration ? "TerminalAddNoLogoCheckBox" : "CancelTerminalIntegrationButton",
                model.CancelTerminalIntegrationSettingsCommand);
        if (model.Settings.CommandEditorOpen) return ("NewCommandName", model.CancelTerminalCommandEditorCommand);
        return null;
    }

    private async void CopyTerminalDiagnostic(object? sender, RoutedEventArgs e)
    {
        if (observed?.TerminalDiagnosticVisible != true || Clipboard is null) return;
        try { await Clipboard.SetTextAsync(observed.TerminalDiagnosticText); }
        catch (Exception error) when (error is System.Runtime.InteropServices.COMException || error is InvalidOperationException)
        { this.FindControl<TextBox>("TerminalDiagnosticTextBox")?.SelectAll(); }
    }

    private void OverlayChanged(object? sender, PropertyChangedEventArgs e)
    {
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
