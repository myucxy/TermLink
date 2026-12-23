using System;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using TermLink.Agent;
using TermLink.Agent.Connection;
using TermLink.Ai;

namespace TermLink.Agent.AI;

public sealed class PortableAiHost : IRelayAiHost
{
    private readonly AiSessionManager sessions;
    private readonly PortableAiDirectories directories;

    public PortableAiHost(string accountDirectory, byte[] archiveKey = null) : this(accountDirectory,
        new PortableAiCatalog(accountDirectory), archiveKey) { }

    private PortableAiHost(string accountDirectory, PortableAiCatalog catalog, byte[] archiveKey = null)
        : this(accountDirectory, null, null, null, catalog, archiveKey) { }

    // Injected fixtures remain deterministic and never discover installed CLIs.
    internal PortableAiHost(string accountDirectory, Func<Task<AiAgentInstallation>> codexDiscovery,
        Func<Task<AiAgentInstallation>> zcodeDiscovery, Func<Task<AiAgentInstallation[]>> additionalDiscovery = null,
        PortableAiCatalog catalog = null, byte[] archiveKey = null)
    {
        accountDirectory = PortableAiRuntimeDirectory.Ensure(accountDirectory);
        var runtime = PortableAiRuntimeDirectory.Ensure(Path.Combine(accountDirectory, "zcode-runtime"));
        var codex = new PortableCodexDiscovery(accountDirectory);
        codexDiscovery ??= () => codex.DiscoverAsync(CancellationToken.None);
        zcodeDiscovery ??= () => new PortableZcodeDiscovery(accountDirectory).DiscoverAsync(CancellationToken.None);
        additionalDiscovery ??= () => Task.FromResult(Array.Empty<AiAgentInstallation>());
        if (OperatingSystem.IsMacOS()) directories = new PortableAiDirectories(accountDirectory);
        string archiveRoot = null;
        IAiArchiveCipher archiveCipher = null;
        if (archiveKey is { Length: 32 })
        {
            archiveRoot = PortableAiRuntimeDirectory.Ensure(Path.Combine(accountDirectory, "archives"));
            archiveCipher = new AesGcmAiArchiveCipher(archiveKey, Path.GetFileName(accountDirectory.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar)));
        }
        sessions = new AiSessionManager(installRoot: accountDirectory, archiveRoot: archiveRoot,
            listDirectories: directories == null ? null : directories.ListAsync,
            createCliWorkspace: directories == null ? null : directories.CreateCliWorkspace, catalog: async () => {
            if (catalog != null) return (await catalog.DiscoverAsync(CancellationToken.None).ConfigureAwait(false)).Installations.ToArray();
            var codexTask = codexDiscovery(); var zcodeTask = zcodeDiscovery(); var additionalTask = additionalDiscovery();
            await Task.WhenAll(codexTask, zcodeTask, additionalTask).ConfigureAwait(false);
            return new[] { await codexTask.ConfigureAwait(false) }.Concat(await additionalTask.ConfigureAwait(false))
                .Append((await zcodeTask.ConfigureAwait(false)) with { SessionDataDirectory = runtime, ConfigurationDataDirectory = runtime }).ToArray();
        }, archiveCipher: archiveCipher);
    }

    public Task<string> ExecuteAsync(Guid caller, string request, CancellationToken token, Func<bool> authorized) =>
        sessions.ExecuteAsync(caller, request, token, authorized);

    public void Dispose() { sessions.Dispose(); directories?.Dispose(); }
}
