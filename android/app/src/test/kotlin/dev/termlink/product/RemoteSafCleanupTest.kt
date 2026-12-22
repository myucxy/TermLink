package dev.termlink.product

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class RemoteSafCleanupTest {
    @Test
    fun aiRestoreEvictionRemovalAndAccountClearRespectSharedGrants(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = context.contentResolver
        val prefs = context.getSharedPreferences("ai-grants-${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val oldest = Uri.parse("content://$TEST_AUTHORITY/document/oldest")
        val shared = Uri.parse("content://$TEST_AUTHORITY/document/shared")
        val next = Uri.parse("content://$TEST_AUTHORITY/document/next")
        val pc = UUID.randomUUID()
        val rows = JSONArray()
        for (index in 0 until MAX_REMOTE_DOWNLOAD_RECORDS) {
            rows.put(JSONObject().put("id", UUID.randomUUID().toString()).put("pc", pc.toString())
                .put("name", "PC").put("host", "host").put("session", "session").put("file", "file")
                .put("version", "1").put("path", "/file").put("filename", "file").put("status", "COMPLETED")
                .put("uri", (if (index == 0) oldest else shared).toString())
                .put("created", Instant.ofEpochSecond(index.toLong()).toString()))
        }
        prefs.edit().putString("downloads", rows.toString()).commit()
        for (uri in listOf(oldest, shared)) {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        val repository = object : ProductRepository by UnavailableProductRepository() {
            override suspend fun aiRequest(pcId: UUID, body: String): String = awaitCancellation()
        }
        val downloads = AiDownloads(context, repository, this, prefs, { it }, { it })
        try {
            assertFalse(resolver.persistedUriPermissions.single { it.uri == shared }.isWritePermission)
            val session = AiConversation("session", pc, "Codex", "/work", "idle", "", 1, true, emptyList(), emptyList(), false)
            downloads.start(session, "host", "PC", AiArtifactDownload("file", "1", "file"), next)
            assertEquals(MAX_REMOTE_DOWNLOAD_RECORDS, downloads.records.size)
            assertTrue(resolver.persistedUriPermissions.none { it.uri == oldest })
            downloads.remove(downloads.records.values.first { it.targetUri == shared.toString() }.id)
            assertTrue(resolver.persistedUriPermissions.single { it.uri == shared }.isReadPermission)
            assertTrue(resolver.persistedUriPermissions.single { it.uri == next }.isWritePermission)
            val activeId = downloads.records.values.single { it.status.isActive }.id
            downloads.cancel(activeId)
            withTimeout(5_000) {
                while (downloads.records.getValue(activeId).status.isActive) yield()
            }
            assertEquals(RemoteDownloadStatus.CANCELLED, downloads.records.getValue(activeId).status)
            assertTrue(resolver.persistedUriPermissions.none { it.uri == next })
        } finally {
            downloads.retire(clear = true)
            prefs.edit().clear().commit()
        }
        assertTrue(resolver.persistedUriPermissions.none { it.uri == shared || it.uri == next })
    }

    @Test
    fun completionDropsOnlyWriteAndFullReleaseDoesNotRequireBothGrants() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        val uri = Uri.parse("content://$TEST_AUTHORITY/document/completed")
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        releaseRemoteDocumentWritePermission(resolver, uri)
        val grant = resolver.persistedUriPermissions.single { it.uri == uri }
        assertTrue(grant.isReadPermission)
        assertFalse(grant.isWritePermission)
        releaseRemoteDocumentPermission(resolver, uri)
        releaseRemoteDocumentPermission(resolver, uri)
        assertTrue(resolver.persistedUriPermissions.none { it.uri == uri })
    }

    @Test
    fun aiAndRemoteDownloadsShareGrantsAcrossRestoreAndAccountCleanup() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        val uri = Uri.parse("content://$TEST_AUTHORITY/document/shared")
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val remote = RemoteDownloadRecord(UUID.randomUUID(), UUID.randomUUID(), "PC", "/file", "file", false,
            RemoteDownloadStatus.COMPLETED, uri.toString())
        val ai = remote.copy(id = UUID.randomUUID(), status = RemoteDownloadStatus.DOWNLOADING)
        val grants = RemoteDocumentGrants(resolver, listOf(remote), waitForAiRestore = true)
        grants.replaceRemote(emptyList())
        assertTrue(resolver.persistedUriPermissions.single { it.uri == uri }.isWritePermission)
        grants.replaceAi(listOf(ai))
        assertTrue(resolver.persistedUriPermissions.single { it.uri == uri }.isWritePermission)
        grants.replaceAi(listOf(ai.copy(status = RemoteDownloadStatus.COMPLETED)))
        val retained = resolver.persistedUriPermissions.single { it.uri == uri }
        assertTrue(retained.isReadPermission)
        assertFalse(retained.isWritePermission)
        grants.replaceAi(emptyList())
        assertTrue(resolver.persistedUriPermissions.none { it.uri == uri })
    }

    @Test
    fun cancellationAndPermanentFailureNeverTruncateAnotherDownloadsDocument() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = context.contentResolver
        val target = File(context.cacheDir, "shared-download.bin").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val provider = TruncatingDocumentProvider(target)
        provider.attachInfo(context, ProviderInfo().apply { authority = TEST_AUTHORITY; grantUriPermissions = true })
        ShadowContentResolver.registerProviderInternal(TEST_AUTHORITY, provider)
        val uri = Uri.parse("content://$TEST_AUTHORITY/document/shared")
        for (status in listOf(RemoteDownloadStatus.CANCELLED, RemoteDownloadStatus.FAILED)) {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val active = RemoteDownloadRecord(UUID.randomUUID(), UUID.randomUUID(), "PC", "/file", "file", false,
                RemoteDownloadStatus.DOWNLOADING, uri.toString())
            val grants = RemoteDocumentGrants(resolver, listOf(active))
            grants.replaceAi(listOf(active.copy(id = UUID.randomUUID(), status = RemoteDownloadStatus.COMPLETED)))
            grants.discardIncomplete(uri, active.id)
            grants.replaceRemote(listOf(active.copy(status = status)))
            assertEquals(3L, target.length())
            assertTrue(resolver.persistedUriPermissions.single { it.uri == uri }.isReadPermission)
            grants.replaceAi(emptyList())
            assertTrue(resolver.persistedUriPermissions.none { it.uri == uri })
            assertEquals(3L, target.length())
        }
    }

    @Test
    fun providerWithoutDeleteSupportStillGetsTruncated() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val target = File(context.cacheDir, "interrupted-download.bin").apply {
            writeBytes(ByteArray(4096) { 7 })
        }
        val provider = TruncatingDocumentProvider(target)
        provider.attachInfo(
            context,
            ProviderInfo().apply {
                authority = TEST_AUTHORITY
                exported = false
                grantUriPermissions = true
            },
        )
        ShadowContentResolver.registerProviderInternal(TEST_AUTHORITY, provider)

        cleanupIncompleteRemoteDocument(
            context.contentResolver,
            Uri.parse("content://$TEST_AUTHORITY/document/download"),
        )

        assertEquals(0L, target.length())
    }

    private class TruncatingDocumentProvider(private val target: File) : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            throw UnsupportedOperationException("delete is not supported")
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(target, ParcelFileDescriptor.parseMode(mode))

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    private companion object {
        const val TEST_AUTHORITY = "dev.termlink.test.downloads"
    }
}
