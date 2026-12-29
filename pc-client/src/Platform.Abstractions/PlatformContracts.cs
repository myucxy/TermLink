using TermLink.Pc.Contracts;

namespace TermLink.Platform;

public sealed record PlatformDescriptor(
    PcPlatform Platform,
    PcArchitecture Architecture,
    string PlatformVersion,
    string RuntimeIdentifier,
    bool IsPackaged);

public sealed record TerminalLaunchRequest(
    string CommandId,
    string WorkingDirectory,
    int Columns,
    int Rows,
    IReadOnlyDictionary<string, string> Environment);

public sealed record TerminalLaunchResult(Guid SessionId, int ProcessId, string ShellType);

public enum TerminalSignal
{
    Hangup = 1,
    Interrupt = 2,
    Terminate = 15,
    Kill = 9,
}

public sealed record FileSystemEntry(
    string Name,
    string FullPath,
    bool IsDirectory,
    long Size,
    DateTimeOffset LastModifiedAt);

public sealed record UpdatePackage(
    string Version,
    long BuildNumber,
    Uri DownloadUri,
    long Size,
    string Sha256,
    string SignatureIdentity,
    string PackageKind);

public interface ISecretStore
{
    bool IsAvailable { get; }
    ValueTask StoreAsync(string name, ReadOnlyMemory<byte> secret, CancellationToken cancellationToken);
    ValueTask<byte[]?> RetrieveAsync(string name, CancellationToken cancellationToken);
    ValueTask DeleteAsync(string name, CancellationToken cancellationToken);
}
public interface ILocalIpcTransport
{
    ValueTask<Stream> ConnectAsync(string endpoint, TimeSpan timeout, CancellationToken cancellationToken);
    ValueTask<ILocalIpcListener> ListenAsync(string endpoint, CancellationToken cancellationToken);
}

public interface ILocalIpcListener : IAsyncDisposable
{
    ValueTask<Stream> AcceptAsync(CancellationToken cancellationToken);
}

public interface ITerminalSessionHost
{
    ValueTask<TerminalLaunchResult> LaunchAsync(TerminalLaunchRequest request, CancellationToken cancellationToken);
    ValueTask ResizeAsync(Guid sessionId, int columns, int rows, CancellationToken cancellationToken);
    ValueTask SendInputAsync(Guid sessionId, ReadOnlyMemory<byte> input, CancellationToken cancellationToken);
    ValueTask<int> ReadOutputAsync(Guid sessionId, Memory<byte> output, CancellationToken cancellationToken);
    ValueTask SignalAsync(Guid sessionId, TerminalSignal signal, CancellationToken cancellationToken);
    ValueTask<int> WaitForExitAsync(Guid sessionId, CancellationToken cancellationToken);
    ValueTask StopAsync(Guid sessionId, CancellationToken cancellationToken);
}

public interface IFileSystemOperations
{
    ValueTask<IReadOnlyList<FileSystemEntry>> ListAsync(string path, CancellationToken cancellationToken);
    ValueTask<Stream> OpenReadAsync(string path, CancellationToken cancellationToken);
}

public interface ITerminalCommandDiscovery
{
    ValueTask<IReadOnlyList<TerminalCommandCapability>> DiscoverAsync(CancellationToken cancellationToken);
}

public interface IAutostartManager
{
    ValueTask<bool> IsEnabledAsync(CancellationToken cancellationToken);
    ValueTask SetEnabledAsync(bool enabled, CancellationToken cancellationToken);
}

public interface IUpdateInstaller
{
    ValueTask VerifyAndStageAsync(UpdatePackage package, string localPath, CancellationToken cancellationToken);
    ValueTask LaunchAsync(UpdatePackage package, string localPath, CancellationToken cancellationToken);
    ValueTask RollbackAsync(CancellationToken cancellationToken);
}

public interface IProcessSupervisor
{
    ValueTask EnsureAgentRunningAsync(CancellationToken cancellationToken);
    ValueTask<bool> IsAgentRunningAsync(CancellationToken cancellationToken);
}

/// <summary>Waits for the authenticated Agent process from this installation to exit.</summary>
public interface IAgentExitMonitor
{
    ValueTask WaitForExitAsync(int processId, TimeSpan timeout, CancellationToken cancellationToken);
}

public interface IPlatformNotification
{
    ValueTask ShowAsync(string title, string message, CancellationToken cancellationToken);
}

public enum DesktopUpdateDecision
{
    NotConfigured = 0,
    NoUpdate = 1,
    Optional = 2,
    Required = 3,
    Error = 4,
}

/// <summary>
/// The bounded, display-safe part of a GitHub Releases update response. Download
/// locations and integrity metadata deliberately stay inside the signed update
/// component instead of crossing into the desktop presentation process.
/// </summary>
public sealed record DesktopUpdateStatus(
    DesktopUpdateDecision Decision,
    string? VersionName,
    long? BuildNumber,
    string? ReleaseNotes,
    string? Message) {
    public bool ReadyToInstall { get; init; }
    public bool UsesSystemInstaller { get; init; }
    public bool ApplicationRestartRequired { get; init; }
}

public sealed record DesktopUpdateProgress(long BytesReceived, long TotalBytes, bool Verifying = false, bool Installing = false);

public sealed record DesktopTerminalIntegrationSettings(
    bool AddNoLogo,
    bool AddNoProfile,
    bool CanConfigure);

/// <summary>
/// Desktop-shell operations which are intentionally kept outside Presentation.
/// Implementations may open an operating-system surface, but must never take
/// ownership of the long-running Agent or its terminal sessions.
/// </summary>
public interface IDesktopOperations
{
    bool SupportsAuthorizationDetection => false;
    ValueTask<IReadOnlyList<CapabilityCheck>> DetectAuthorizationsAsync(CancellationToken cancellationToken) =>
        ValueTask.FromResult<IReadOnlyList<CapabilityCheck>>(Array.Empty<CapabilityCheck>());
    bool SupportsAutomaticUpdates => true;
    bool SupportsWindowsTerminalIntegration => true;
    bool SupportsMacIntegration => false;
    ValueTask<string> PerformPlatformActionAsync(DesktopPlatformAction action, CancellationToken cancellationToken) =>
        ValueTask.FromException<string>(new PlatformNotSupportedException());
    ValueTask<string> OpenSessionDirectoryAsync(string directory, CancellationToken cancellationToken) =>
        ValueTask.FromException<string>(new PlatformNotSupportedException());
    ValueTask<string> OpenAgentHelpAsync(string agentId, CancellationToken cancellationToken) =>
        ValueTask.FromException<string>(new PlatformNotSupportedException());
    ValueTask<DesktopUpdateStatus> CheckForUpdatesAsync(
        bool install,
        Func<DesktopUpdateStatus, CancellationToken, ValueTask<bool>>? confirm,
        IProgress<DesktopUpdateProgress>? progress,
        CancellationToken cancellationToken);
    ValueTask<string> OpenDiagnosticsDirectoryAsync(CancellationToken cancellationToken);
    ValueTask<DesktopTerminalIntegrationSettings> GetTerminalIntegrationSettingsAsync(
        CancellationToken cancellationToken);
    ValueTask<string> ConfigureTerminalIntegrationAsync(
        bool addNoLogo,
        bool addNoProfile,
        CancellationToken cancellationToken);
    ValueTask<string> RepairTerminalIntegrationAsync(CancellationToken cancellationToken);
}

public enum DesktopPlatformAction
{
    OpenTerminal,
    OpenApplicationDirectory,
    OpenLoginItems,
    OpenNotificationSettings,
    OpenFilesPrivacySettings,
    OpenKeychainAccess,
}

public interface IPlatformServices
{
    PlatformDescriptor Descriptor { get; }
    ISecretStore SecretStore { get; }
    ILocalIpcTransport LocalIpc { get; }
    ITerminalSessionHost TerminalHost { get; }
    IFileSystemOperations FileSystem { get; }
    ITerminalCommandDiscovery TerminalCommands { get; }
    IAutostartManager Autostart { get; }
    IUpdateInstaller Updates { get; }
    IProcessSupervisor Processes { get; }
    IPlatformNotification Notifications { get; }
}
