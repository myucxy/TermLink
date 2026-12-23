// SPDX-License-Identifier: GPL-3.0-only
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using TermLink.Agent;

internal static class AiArchiveCipherValidation
{
    internal static void Run(string root)
    {
        Directory.CreateDirectory(root);
        var key = RandomNumberGenerator.GetBytes(32);
        var recordId = Guid.NewGuid().ToString("D");
        var otherId = Guid.NewGuid().ToString("D");
        var sample = new AiSessionArchive.Record(recordId, "codex", "/tmp/work", "native-1", "Title", "gpt-5", "", "ask", 1,
            new[] { new AiAgentSession.Message("m1", "user", "hello", "text", "completed") });

        // 1. V2 round-trip, 0600 permissions, and AAD binding to scope & recordId.
        var archiveDir = Path.Combine(root, "account-a");
        using (var cipher = new AesGcmAiArchiveCipher(key, "account-a"))
        using (var archive = new AiSessionArchive(archiveDir, cipher))
        {
            archive.Save(sample);
            var savedPath = Path.Combine(archiveDir, recordId + ".bin");
            Require(File.Exists(savedPath), "Saved archive file missing");
            var raw = File.ReadAllBytes(savedPath);
            Require(Encoding.ASCII.GetString(raw, 0, 6) == "TLAI02", "Expected TLAI02 header");
            if (OperatingSystem.IsMacOS() || OperatingSystem.IsLinux())
            {
                var mode = File.GetUnixFileMode(savedPath);
                Require(mode == (UnixFileMode.UserRead | UnixFileMode.UserWrite), $"Unexpected archive mode: {mode}");
            }
            var loaded = archive.Read();
            Require(loaded.Length == 1 && loaded[0].Id == recordId && loaded[0].Title == "Title", "Archive round-trip mismatch");

            // Swapping filename to another GUID must fail V2 AAD authentication (and never fall back to V1).
            var swappedPath = Path.Combine(archiveDir, otherId + ".bin");
            File.Copy(savedPath, swappedPath);
            var afterSwap = archive.Read();
            Require(afterSwap.Length == 1 && afterSwap[0].Id == recordId, "Swapped V2 archive filename was wrongly accepted");
            File.Delete(swappedPath);
        }

        // Different account scope must reject the V2 archive.
        using (var wrongScope = new AesGcmAiArchiveCipher(key, "account-b"))
        using (var archiveWrongScope = new AiSessionArchive(archiveDir, wrongScope))
        {
            Require(archiveWrongScope.Read().Length == 0, "Cross-scope V2 archive was wrongly accepted");
        }

        // 2. Legacy TLAI01 read succeeds when filename matches record.Id, rejects swapped filename, and migrates to TLAI02 on Save.
        var legacyDir = Path.Combine(root, "legacy");
        Directory.CreateDirectory(legacyDir);
        var legacyPlain = JsonSerializer.SerializeToUtf8Bytes(sample, AiSessionManager.Json);
        var legacyMagic = Encoding.ASCII.GetBytes("TLAI01");
        var legacyAad = Encoding.ASCII.GetBytes("termlink-ai-archive-v1");
        var legacyBlob = new byte[legacyMagic.Length + 12 + 16 + legacyPlain.Length];
        Buffer.BlockCopy(legacyMagic, 0, legacyBlob, 0, legacyMagic.Length);
        RandomNumberGenerator.Fill(legacyBlob.AsSpan(legacyMagic.Length, 12));
        using (var aes = new AesGcm(key, 16))
        {
            aes.Encrypt(legacyBlob.AsSpan(legacyMagic.Length, 12), legacyPlain,
                legacyBlob.AsSpan(legacyMagic.Length + 28), legacyBlob.AsSpan(legacyMagic.Length + 12, 16), legacyAad);
        }
        File.WriteAllBytes(Path.Combine(legacyDir, recordId + ".bin"), legacyBlob);
        File.WriteAllBytes(Path.Combine(legacyDir, otherId + ".bin"), legacyBlob); // swapped filename must be rejected
        using (var cipher = new AesGcmAiArchiveCipher(key, "legacy"))
        using (var legacyArchive = new AiSessionArchive(legacyDir, cipher))
        {
            var migrated = legacyArchive.Read();
            Require(migrated.Length == 1 && migrated[0].Id == recordId, "Legacy TLAI01 read or filename check failed");
            legacyArchive.Save(migrated[0]);
            var upgraded = File.ReadAllBytes(Path.Combine(legacyDir, recordId + ".bin"));
            Require(Encoding.ASCII.GetString(upgraded, 0, 6) == "TLAI02", "Legacy TLAI01 archive did not migrate to TLAI02 on save");
        }

        // 3. Disposed cipher refuses further Protect/Unprotect calls.
        var disposableCipher = new AesGcmAiArchiveCipher(key, "disposed");
        disposableCipher.Dispose();
        var threwDisposed = false;
        try { disposableCipher.Protect(legacyPlain, recordId); } catch (ObjectDisposedException) { threwDisposed = true; }
        Require(threwDisposed, "Disposed AesGcmAiArchiveCipher still allowed Protect");

        // 4. Symlink root is rejected before chmod/write.
        if (OperatingSystem.IsMacOS() || OperatingSystem.IsLinux())
        {
            var realTarget = Path.Combine(root, "real-target");
            Directory.CreateDirectory(realTarget);
            File.SetUnixFileMode(realTarget, UnixFileMode.UserRead | UnixFileMode.UserWrite | UnixFileMode.UserExecute | UnixFileMode.GroupRead);
            var linkRoot = Path.Combine(root, "symlink-root");
            Directory.CreateSymbolicLink(linkRoot, realTarget);
            using var cipher = new AesGcmAiArchiveCipher(key, "symlink");
            using var symArchive = new AiSessionArchive(linkRoot, cipher);
            var threwSymlink = false;
            try { symArchive.Save(sample); } catch (IOException e) when (e.Message == "AI_ARCHIVE_SYMLINK") { threwSymlink = true; }
            Require(threwSymlink, "Symlink archive root was not rejected");
            var modeAfter = File.GetUnixFileMode(realTarget);
            Require((modeAfter & UnixFileMode.GroupRead) != 0, "Symlink target permissions were mutated before symlink check");
        }

        CryptographicOperations.ZeroMemory(key);
        Console.WriteLine("PASS AI archive cipher hardening: TLAI02 AAD binding, legacy TLAI01 migration, filename verification, 0600 temp creation, key disposal, symlink rejection");
    }

    private static void Require(bool condition, string message)
    {
        if (!condition) throw new InvalidOperationException(message);
    }
}
