using System.Security.Cryptography;
using System.Text.Json;
using TermLink.Pc.Contracts;
using TermLink.Platform;
using TermLink.Presentation;

namespace TermLink.Agent.Local;

public sealed record PortableAgentClientOptions(
    string Endpoint,
    TimeSpan ConnectTimeout,
    string SecretName = "local-ipc-authentication-v1");

public sealed class PortableAgentClient : IAgentClient, IAsyncDisposable
{
    private readonly PortableAgentClientOptions options;
    private readonly ISecretStore secretStore;
    private readonly ILocalIpcTransport transport;
    private readonly IProcessSupervisor supervisor;
    private readonly SemaphoreSlim keyGate = new(1, 1);
    private readonly SemaphoreSlim lifecycle = new(1, 1);
    private readonly SemaphoreSlim shutdownGate = new(1, 1);
    private CancellationTokenSource requests = new();
    private byte[]? key;
    private int disposed;
    private int fullShutdownRequested;
    private bool shutdownComplete;

    public PortableAgentClient(
        PortableAgentClientOptions options,
        ISecretStore secretStore,
        ILocalIpcTransport transport,
        IProcessSupervisor supervisor)
    {
        this.options = options ?? throw new ArgumentNullException(nameof(options));
        this.secretStore = secretStore ?? throw new ArgumentNullException(nameof(secretStore));
        this.transport = transport ?? throw new ArgumentNullException(nameof(transport));
        this.supervisor = supervisor ?? throw new ArgumentNullException(nameof(supervisor));
        if (!Path.IsPathRooted(options.Endpoint) || options.ConnectTimeout <= TimeSpan.Zero)
            throw new ArgumentException("Portable Agent connection options are invalid.", nameof(options));
    }

    public ValueTask<AgentStatusSnapshot> GetStatusAsync(bool forceRefresh, CancellationToken cancellationToken) =>
        SendAsync<AgentStatusSnapshot>(LocalAgentCommand.GetStatus, new { force_refresh = forceRefresh }, cancellationToken);

    public bool SupportsCompleteShutdown => supervisor is IAgentExitMonitor;
    public bool SupportsAiAgentDetection => true;
    public bool SupportsCapabilityDetection => true;
    public async ValueTask<CapabilityDetectionReport> DetectCapabilitiesAsync(CancellationToken cancellationToken)
    {
        var report = await SendDetectionAsync<CapabilityDetectionReport>(LocalAgentCommand.DetectCapabilities, cancellationToken).ConfigureAwait(false);
        CapabilityDetectionValidator.Validate(report);
        return report;
    }
    public bool SupportsTerminalCommandEditing => OperatingSystem.IsMacOS();
    public bool SupportsRemoteSessions => OperatingSystem.IsMacOS();
    public bool SupportsTerminalCreation => OperatingSystem.IsMacOS();
    public async ValueTask<Guid> StartTerminalAsync(string commandId, string directory, CancellationToken token) =>
        (await SendAsync<SessionPayload>(LocalAgentCommand.StartTerminal, new StartTerminalPayload(commandId, directory), token).ConfigureAwait(false)).SessionId;
    public bool SupportsBrowserAuthorizationCancellation => true;

    public async ValueTask ResumeAfterUpdateFailureAsync()
    {
        await shutdownGate.WaitAsync().ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(Volatile.Read(ref disposed) != 0, this);
            await lifecycle.WaitAsync().ConfigureAwait(false);
            try
            {
                if (Volatile.Read(ref fullShutdownRequested) == 0) return;
                shutdownComplete = false;
                requests = new CancellationTokenSource();
                Volatile.Write(ref fullShutdownRequested, 0);
            }
            finally { lifecycle.Release(); }
        }
        finally { shutdownGate.Release(); }
    }

    public ValueTask<IReadOnlyList<AiAgentCapability>> DetectAiAgentsAsync(CancellationToken cancellationToken) =>
        SendDetectionAsync<IReadOnlyList<AiAgentCapability>>(LocalAgentCommand.DetectAiAgents, cancellationToken);

    // Detection must not read/create Keychain items or start a background Agent.
    // Ordinary connection/status owns that explicit credential/lifecycle path.
    private async ValueTask<T> SendDetectionAsync<T>(LocalAgentCommand command, CancellationToken token)
    {
        ObjectDisposedException.ThrowIf(Volatile.Read(ref disposed) != 0, this);
        if (Volatile.Read(ref fullShutdownRequested) != 0) throw new AgentClientOperationException("PC_AGENT_EXITING");
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(token, requests.Token);
        return await SendCoreAsync<T>(command, null, false, linked.Token, cachedKeyOnly: true).ConfigureAwait(false);
    }

    public ValueTask ControlBrowserAuthorizationAsync(bool cancel, CancellationToken cancellationToken) => cancel
        ? SendEmptyAsync(LocalAgentCommand.CancelAccountAuthorization, null, cancellationToken)
        : ValueTask.FromException(new PlatformNotSupportedException());

    public async ValueTask ShutdownCompletelyAsync(CancellationToken cancellationToken)
    {
        ObjectDisposedException.ThrowIf(Volatile.Read(ref disposed) != 0, this);
        if (supervisor is not IAgentExitMonitor monitor) throw new PlatformNotSupportedException("Agent exit monitoring is unavailable.");
        await shutdownGate.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            if (shutdownComplete) return;
            // Fence startup before waiting on an in-flight launch. Existing
            // reads/authorization calls are cancelled so polling cannot respawn
            // the Agent while its authenticated shutdown is in progress.
            Volatile.Write(ref fullShutdownRequested, 1);
            requests.Cancel();
            using var deadline = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            deadline.CancelAfter(TimeSpan.FromSeconds(30));
            AgentShutdownReceipt receipt;
            try
            {
                receipt = await SendCoreAsync<AgentShutdownReceipt>(LocalAgentCommand.Shutdown, null, false, deadline.Token).ConfigureAwait(false);
            }
            catch (System.Net.Sockets.SocketException error) when (error.SocketErrorCode is
                System.Net.Sockets.SocketError.ConnectionRefused or System.Net.Sockets.SocketError.AddressNotAvailable or
                System.Net.Sockets.SocketError.NotConnected)
            {
                if (await supervisor.IsAgentRunningAsync(deadline.Token).ConfigureAwait(false)) throw;
                shutdownComplete = true;
                return; // No owned Agent is running; never launch one just to exit.
            }
            if (receipt.ProcessId <= 0) throw new InvalidDataException("LOCAL_AGENT_SHUTDOWN_RECEIPT_INVALID");
            await monitor.WaitForExitAsync(receipt.ProcessId, TimeSpan.FromSeconds(15), deadline.Token).ConfigureAwait(false);
            shutdownComplete = true;
        }
        catch
        {
            await lifecycle.WaitAsync(CancellationToken.None).ConfigureAwait(false);
            try
            {
                requests = new CancellationTokenSource();
                Volatile.Write(ref fullShutdownRequested, 0);
            }
            finally { lifecycle.Release(); }
            throw;
        }
        finally { shutdownGate.Release(); }
    }

    public ValueTask SetRemoteAccessAsync(bool enabled, CancellationToken cancellationToken) =>
        SendEmptyAsync(LocalAgentCommand.SetRemoteAccess, new SetRemoteAccessPayload(enabled), cancellationToken);

    public ValueTask ConfigureServerAsync(string serverUrl, CancellationToken cancellationToken) =>
        SendEmptyAsync(LocalAgentCommand.ConfigureServer, new ConfigureServerPayload(serverUrl), cancellationToken);

    public ValueTask RetryConnectionAsync(CancellationToken cancellationToken) =>
        SendEmptyAsync(LocalAgentCommand.RetryConnection, null, cancellationToken);

    public ValueTask StopSessionAsync(Guid sessionId, CancellationToken cancellationToken) =>
        SendEmptyAsync(LocalAgentCommand.StopSession, new SessionPayload(sessionId), cancellationToken);

    public ValueTask GrantDeviceAsync(Guid deviceId, string permission, CancellationToken cancellationToken) =>
        SendEmptyAsync(LocalAgentCommand.GrantDevice, new DevicePayload(deviceId, permission), cancellationToken);

    public ValueTask RevokeDeviceAsync(Guid deviceId, CancellationToken cancellationToken) =>
        SendEmptyAsync(LocalAgentCommand.RevokeDevice, new DevicePayload(deviceId), cancellationToken);

    public ValueTask BeginAccountAuthorizationAsync(string pcName, CancellationToken cancellationToken) =>
        SendEmptyAsync(LocalAgentCommand.BeginAccountAuthorization, new AccountAuthorizationPayload(pcName), cancellationToken);

    public ValueTask LoginAsync(string username, string password, string pcName, CancellationToken cancellationToken) =>
        SendEmptyAsync(LocalAgentCommand.Login, new LoginPayload(username, password, pcName), cancellationToken);

    public ValueTask RegisterAsync(
        string username,
        string nickname,
        string email,
        string password,
        string passwordConfirmation,
        string pcName,
        CancellationToken cancellationToken) =>
        SendEmptyAsync(LocalAgentCommand.Register,
            new RegisterPayload(username, nickname, email, password, passwordConfirmation, pcName), cancellationToken);

    public ValueTask SignOutAsync(CancellationToken cancellationToken) =>
        SendEmptyAsync(LocalAgentCommand.SignOut, null, cancellationToken);

    public ValueTask SaveTerminalCommandsAsync(
        IReadOnlyList<TerminalCommandCapability> commands,
        CancellationToken cancellationToken) =>
        OperatingSystem.IsMacOS()
            ? SendEmptyAsync(LocalAgentCommand.SaveTerminalCommands, new { Commands = commands }, cancellationToken)
            : ValueTask.FromException(new AgentClientOperationException("PORTABLE_COMMAND_EDITING_UNAVAILABLE"));

    private async ValueTask SendEmptyAsync(
        LocalAgentCommand command,
        object? payload,
        CancellationToken cancellationToken) =>
        _ = await SendAsync<JsonElement?>(command, payload, cancellationToken).ConfigureAwait(false);

    private async ValueTask<T> SendAsync<T>(
        LocalAgentCommand command,
        object? payload,
        CancellationToken cancellationToken)
    {
        ObjectDisposedException.ThrowIf(Volatile.Read(ref disposed) != 0, this);
        if (Volatile.Read(ref fullShutdownRequested) != 0) throw new AgentClientOperationException("PC_AGENT_EXITING");
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, requests.Token);
        try { return await SendCoreAsync<T>(command, payload, true, linked.Token).ConfigureAwait(false); }
        catch (OperationCanceledException) when (Volatile.Read(ref fullShutdownRequested) != 0)
        {
            throw new AgentClientOperationException("PC_AGENT_EXITING");
        }
    }

    private async ValueTask<T> SendCoreAsync<T>(
        LocalAgentCommand command, object? payload, bool startAgent, CancellationToken cancellationToken, bool cachedKeyOnly = false)
    {
        byte[] authenticationKey;
        await lifecycle.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(Volatile.Read(ref disposed) != 0, this);
            if ((startAgent || cachedKeyOnly) && Volatile.Read(ref fullShutdownRequested) != 0) throw new AgentClientOperationException("PC_AGENT_EXITING");
            authenticationKey = cachedKeyOnly
                ? key ?? throw new AgentClientOperationException("CAPABILITY_AGENT_AUTH_REQUIRED")
                : await GetOrCreateKeyAsync(cancellationToken).ConfigureAwait(false);
            if (startAgent) await supervisor.EnsureAgentRunningAsync(cancellationToken).ConfigureAwait(false);
        }
        finally { lifecycle.Release(); }
        await using var stream = await ConnectWithStartupRetryAsync(startAgent, cancellationToken).ConfigureAwait(false);
        var request = LocalAgentProtocol.CreateRequest(command, payload, authenticationKey, DateTimeOffset.UtcNow);
        LocalAgentResponse response;
        var ioTimeout = CommandIoTimeout(command);
        using var ioDeadline = ioTimeout is { } bounded ? CancellationTokenSource.CreateLinkedTokenSource(cancellationToken) : null;
        if (ioDeadline is not null && ioTimeout is { } timeout) ioDeadline.CancelAfter(timeout);
        var ioToken = ioDeadline?.Token ?? cancellationToken;
        try
        {
            await LocalAgentProtocol.WriteAsync(stream, request, ioToken).ConfigureAwait(false);
            response = await LocalAgentProtocol.ReadAsync<LocalAgentResponse>(stream, ioToken).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested && ioDeadline?.IsCancellationRequested == true)
        {
            throw new TimeoutException("LOCAL_AGENT_TIMEOUT");
        }
        LocalAgentProtocol.AuthenticateResponse(response, request, authenticationKey, DateTimeOffset.UtcNow);
        if (!response.Success) throw new AgentClientOperationException(response.Code);
        if (response.Payload is null)
        {
            if (default(T) is null) return default!;
            throw new InvalidDataException("LOCAL_AGENT_RESPONSE_PAYLOAD_MISSING");
        }
        try
        {
            return response.Payload.Value.Deserialize<T>(LocalAgentProtocol.JsonOptions) ??
                throw new InvalidDataException("LOCAL_AGENT_RESPONSE_PAYLOAD_INVALID");
        }
        catch (JsonException error)
        {
            throw new InvalidDataException("LOCAL_AGENT_RESPONSE_PAYLOAD_INVALID", error);
        }
    }

    private async ValueTask<Stream> ConnectWithStartupRetryAsync(bool startAgent, CancellationToken cancellationToken)
    {
        if (!startAgent)
            return await transport.ConnectAsync(options.Endpoint, options.ConnectTimeout, cancellationToken).ConfigureAwait(false);
        var retryWindow = options.ConnectTimeout < TimeSpan.FromSeconds(5) ? options.ConnectTimeout : TimeSpan.FromSeconds(5);
        var watch = System.Diagnostics.Stopwatch.StartNew();
        while (true)
        {
            var remaining = retryWindow - watch.Elapsed;
            if (remaining <= TimeSpan.Zero) remaining = TimeSpan.FromMilliseconds(25);
            var attemptTimeout = remaining < options.ConnectTimeout ? remaining : options.ConnectTimeout;
            try
            {
                return await transport.ConnectAsync(options.Endpoint, attemptTimeout, cancellationToken).ConfigureAwait(false);
            }
            catch (System.Net.Sockets.SocketException error) when (
                error.SocketErrorCode is System.Net.Sockets.SocketError.ConnectionRefused or
                    System.Net.Sockets.SocketError.AddressNotAvailable or
                    System.Net.Sockets.SocketError.NotConnected or
                    System.Net.Sockets.SocketError.TryAgain or
                    System.Net.Sockets.SocketError.WouldBlock &&
                !cancellationToken.IsCancellationRequested)
            {
                var afterFailure = retryWindow - watch.Elapsed;
                if (afterFailure <= TimeSpan.FromMilliseconds(25)) throw;
                var delay = afterFailure - TimeSpan.FromMilliseconds(25);
                if (delay > TimeSpan.FromMilliseconds(100)) delay = TimeSpan.FromMilliseconds(100);
                await Task.Delay(delay, cancellationToken).ConfigureAwait(false);
            }
        }
    }

    private TimeSpan? CommandIoTimeout(LocalAgentCommand command) => command switch
    {
        LocalAgentCommand.BeginAccountAuthorization or LocalAgentCommand.Shutdown => null,
        LocalAgentCommand.DetectCapabilities or LocalAgentCommand.DetectAiAgents => TimeSpan.FromSeconds(60),
        LocalAgentCommand.GetStatus => options.ConnectTimeout < TimeSpan.FromSeconds(15) ? options.ConnectTimeout : TimeSpan.FromSeconds(15),
        _ => TimeSpan.FromSeconds(30),
    };

    private async ValueTask<byte[]> GetOrCreateKeyAsync(CancellationToken cancellationToken)
    {
        if (key is not null) return key;
        await keyGate.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            if (key is not null) return key;
            if (!secretStore.IsAvailable)
                throw new CryptographicException("A secure local Agent credential store is required.");
            var stored = await secretStore.RetrieveAsync(options.SecretName, cancellationToken).ConfigureAwait(false);
            if (stored is not null && stored.Length != LocalAgentProtocol.AuthenticationKeyBytes)
            {
                CryptographicOperations.ZeroMemory(stored);
                throw new CryptographicException("The stored local Agent key is invalid.");
            }
            if (stored is null)
            {
                stored = RandomNumberGenerator.GetBytes(LocalAgentProtocol.AuthenticationKeyBytes);
                await secretStore.StoreAsync(options.SecretName, stored, cancellationToken).ConfigureAwait(false);
            }
            key = stored;
            return stored;
        }
        finally { keyGate.Release(); }
    }

    public ValueTask DisposeAsync()
    {
        if (Interlocked.Exchange(ref disposed, 1) != 0) return ValueTask.CompletedTask;
        requests.Cancel();
        if (key is not null)
        {
            CryptographicOperations.ZeroMemory(key);
            key = null;
        }
        keyGate.Dispose();
        return ValueTask.CompletedTask;
    }
}
