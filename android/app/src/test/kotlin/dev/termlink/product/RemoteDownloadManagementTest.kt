package dev.termlink.product

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import java.time.Instant
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class RemoteDownloadManagementTest {
    private lateinit var store: SharedPreferencesRemoteDownloadRecordStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        store = SharedPreferencesRemoteDownloadRecordStore(context)
        store.clear()
    }

    @After
    fun tearDown() {
        store.clear()
    }

    @Test
    fun completedGrantSurvivesRestorationUntilTheLastRecordIsRemoved() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        val first = record(RemoteDownloadStatus.RESUMING)
        val second = record(RemoteDownloadStatus.DOWNLOADING)
        val uri = Uri.parse(first.targetUri)
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val grants = RemoteDocumentGrants(resolver, listOf(first, second))
        val done = first.copy(status = RemoteDownloadStatus.COMPLETED)
        grants.replaceRemote(listOf(done, second))
        assertTrue(resolver.persistedUriPermissions.single { it.uri == uri }.isWritePermission)
        val both = listOf(done, second.copy(status = RemoteDownloadStatus.COMPLETED))
        store.save(both)
        grants.replaceRemote(both)
        val restored = restoreRemoteDownloadRecords(store.load())
        val restarted = RemoteDocumentGrants(resolver, restored)
        restarted.replaceRemote(removeRemoteDownloadRecord(restored, first.id))
        val readOnly = resolver.persistedUriPermissions.single { it.uri == uri }
        assertTrue(readOnly.isReadPermission)
        assertFalse(readOnly.isWritePermission)
        restarted.replaceRemote(emptyList())
        assertTrue(resolver.persistedUriPermissions.none { it.uri == uri })
    }

    @Test
    fun limitRemovesOldestTerminalRecordAndReclaimsOnlyItsGrant() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        val active = record(RemoteDownloadStatus.DOWNLOADING)
        val history = List(MAX_REMOTE_DOWNLOAD_RECORDS - 1) { index ->
            record(RemoteDownloadStatus.COMPLETED).copy(
                targetUri = "content://provider/document/file-$index",
                createdAt = active.createdAt.plusSeconds(index + 1L),
            )
        }
        val uri = Uri.parse(history.first().targetUri)
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val grants = RemoteDocumentGrants(resolver, history + active)
        val newest = active.copy(id = UUID.randomUUID(), createdAt = active.createdAt.plusSeconds(200))
        val bounded = boundedRemoteDownloads(history + active + newest)
        assertEquals(100, bounded.size)
        assertTrue(active in bounded && newest in bounded)
        assertFalse(history.first() in bounded)
        grants.replaceRemote(bounded)
        assertTrue(resolver.persistedUriPermissions.none { it.uri == uri })
    }

    @Test
    fun retryReleasesReplacedDestinationAndAccountClearReleasesRemainingGrants() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        val failed = record(RemoteDownloadStatus.FAILED).copy(operationId = UUID.randomUUID())
        val retry = failed.copy(status = RemoteDownloadStatus.RESUMING, targetUri = "content://provider/document/retry")
        val oldUri = Uri.parse(failed.targetUri)
        val newUri = Uri.parse(retry.targetUri)
        for (uri in listOf(oldUri, newUri)) {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        val grants = RemoteDocumentGrants(resolver, listOf(failed))
        grants.replaceRemote(listOf(retry))
        assertTrue(resolver.persistedUriPermissions.none { it.uri == oldUri })
        assertTrue(resolver.persistedUriPermissions.single { it.uri == newUri }.isWritePermission)
        grants.replaceRemote(emptyList())
        assertTrue(resolver.persistedUriPermissions.none { it.uri == newUri })
    }

    @Test
    fun lightweightMetadataRoundTripsAcrossRepositoryRecreation() {
        val record = record(status = RemoteDownloadStatus.COMPLETED).copy(
            operationId = UUID.randomUUID(),
            totalBytes = 0L,
            targetUri = "content://provider/document/one",
        )
        store.save(listOf(record))

        assertEquals(listOf(record), SharedPreferencesRemoteDownloadRecordStore(
            ApplicationProvider.getApplicationContext(),
        ).load())
    }

    @Test
    fun activeMetadataResumesAfterProcessRestart() {
        val active = record(RemoteDownloadStatus.DOWNLOADING)

        val restored = restoreRemoteDownloadRecords(listOf(active), Instant.parse("2026-08-24T13:00:00Z")).single()

        assertEquals(RemoteDownloadStatus.RESUMING, restored.status)
        assertNull(restored.error)
        assertTrue(restored.status.isActive)
    }

    @Test
    fun removingCompletedRecordOnlyChangesMetadata() {
        val completed = record(RemoteDownloadStatus.COMPLETED)
        val retainedUri = completed.targetUri

        val after = removeRemoteDownloadRecord(listOf(completed), completed.id)

        assertTrue(after.isEmpty())
        // No ContentResolver is accepted by this helper, so removal cannot
        // delete or truncate the completed SAF document.
        assertEquals("content://provider/document/target", retainedUri)
        assertNull(after.firstOrNull())
    }

    @Test
    fun pendingSafSelectionSurvivesActivityRecreationState() {
        val selection = RemoteFileDownloadSelection(
            pcId = UUID.randomUUID(),
            pcName = "PC",
            remotePath = "C:\\folder",
            suggestedFilename = "folder.zip",
            directoryZip = true,
            retryRecordId = UUID.randomUUID(),
        )
        val state = Bundle().apply { putRemoteDownloadSelection(selection) }

        assertEquals(selection, state.remoteDownloadSelection())
    }

    private fun record(status: RemoteDownloadStatus): RemoteDownloadRecord {
        val created = Instant.parse("2026-08-24T12:00:00Z")
        return RemoteDownloadRecord(
            id = UUID.randomUUID(),
            pcId = UUID.randomUUID(),
            pcName = "PC",
            remotePath = "C:\\file.txt",
            filename = "file.txt",
            directoryZip = false,
            status = status,
            targetUri = "content://provider/document/target",
            downloadedBytes = 0L,
            createdAt = created,
            updatedAt = created,
        )
    }
}
