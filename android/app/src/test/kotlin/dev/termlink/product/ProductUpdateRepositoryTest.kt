package dev.termlink.product

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.net.SocketTimeoutException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class ProductUpdateRepositoryTest {
    private val preferences by lazy {
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("updates-${UUID.randomUUID()}", Context.MODE_PRIVATE)
    }
    private val fixture = GitHubReleaseFixture(editManifest = { it + "\r\n" })
    private var now = 1_000L
    private val calls = mutableListOf<Request>()
    private var api: (Request) -> Response = { it.reply(200, fixture.release, "github-etag") }
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        calls.add(request)
        when (request.url.host) {
            "api.github.com" -> api(request)
            "github.com" -> request.reply(200, fixture.documents.getValue(request.url.pathSegments.last()))
            else -> error("Unexpected host: ${request.url.host}")
        }
    }.build()

    private fun repository(build: Long = 41L) =
        ProductUpdateRepository(preferences, client, "arm64-v8a", build) { now }

    @After fun clean() {
        preferences.edit().clear().commit()
    }

    @Test fun githubChecksLatestCachesSixtySecondsAndRevalidatesWithEtag(): Unit = runBlocking {
        val updates = repository(build = 42)
        val current = updates.check(force = false)
        assertEquals(ProductUpdateSource.GITHUB_RELEASES, current.source)
        assertEquals(ProductUpdateDecision.NO_UPDATE, current.decision)
        assertEquals(GitHubReleaseUpdateProtocol.LATEST_URL, calls.first().url.toString())
        assertEquals(3, calls.size)
        assertFalse(current.fromCache)
        now += 60_000
        assertTrue(updates.check(force = false).fromCache)
        assertEquals(3, calls.size)
        now++
        api = { it.reply(304) }
        assertTrue(updates.check(force = false).fromCache)
        assertEquals("github-etag", calls.last().header("If-None-Match"))
        assertEquals(4, calls.size)
        assertTrue(updates.check(force = false).fromCache)
        assertEquals(4, calls.size)
        assertTrue(updates.check(force = true).fromCache)
        assertEquals(5, calls.size)
    }

    @Test fun transientOutageErrorsAndNoApkOr404ReturnsNoUpdate(): Unit = runBlocking {
        val updates = repository()
        assertEquals(ProductUpdateDecision.OPTIONAL, updates.check(true).decision)
        api = { throw SocketTimeoutException() }
        val timeout = updates.check(true)
        assertEquals(ProductUpdateSource.GITHUB_RELEASES, timeout.source)
        assertEquals(ProductUpdateDecision.ERROR, timeout.decision)

        for (code in listOf(429, 503, 403)) {
            api = { it.reply(code).newBuilder().header("X-RateLimit-Remaining", "0").build() }
            val rateLimited = updates.check(true)
            assertEquals(ProductUpdateDecision.ERROR, rateLimited.decision)
            assertEquals(ProductUpdateSource.GITHUB_RELEASES, rateLimited.source)
        }

        api = { it.reply(200, NO_ANDROID) }
        val noApk = updates.check(true)
        assertEquals(ProductUpdateDecision.NO_UPDATE, noApk.decision)
        assertEquals(ProductUpdateSource.GITHUB_RELEASES, noApk.source)

        api = { it.reply(404) }
        val notFound = updates.check(true)
        assertEquals(ProductUpdateDecision.NO_UPDATE, notFound.decision)
        assertEquals("TermLink-Android", calls.last().header("User-Agent"))
        assertEquals("application/vnd.github+json", calls.last().header("Accept"))
    }

    @Test fun onlyACompleteMatchingBundleCanSupplyAnEtagOrSatisfy304(): Unit = runBlocking {
        val updates = repository()
        api = { it.reply(304) }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        assertNull(calls.last().header("If-None-Match"))
        api = { it.reply(200, fixture.release, "github-etag") }
        assertEquals(ProductUpdateDecision.OPTIONAL, updates.check(true).decision)
        preferences.edit().putString("github|artifact-manifest.json", "{}").commit()
        api = { it.reply(304) }
        val corrupted = updates.check(false)
        assertEquals(ProductUpdateDecision.ERROR, corrupted.decision)
        assertEquals(ProductUpdateSource.GITHUB_RELEASES, corrupted.source)
        assertNull(calls.last().header("If-None-Match"))
    }

    @Test fun rejectedReleaseCannotBeRevivedByAnAutomaticCheckOrUnrelated304(): Unit = runBlocking {
        val updates = repository()
        assertEquals(ProductUpdateDecision.OPTIONAL, updates.check(true).decision)
        api = { it.reply(304, etag = "different-etag") }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        api = { it.reply(304) }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(false).decision)
        assertNull(calls.last().header("If-None-Match"))
    }

    @Test fun validationAndRedirectFailuresFailClosed(): Unit = runBlocking {
        val updates = repository()
        api = { it.reply(200, fixture.release.replace("v1.2.3", "v1.2.3-preview")) }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        api = { it.reply(200, fixture.release.replace(fixture.apkDigest, "d".repeat(64))) }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        api = { it.reply(302).newBuilder().header("Location", "https://other.test/").build() }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        assertEquals(4, calls.size)
        calls.clear()
        api = { it.reply(302).newBuilder().header("Location", "/next").build() }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        assertEquals(4, calls.size)
        assertTrue(calls.all { it.url.host == "api.github.com" })
    }

    @Test fun cacheFreshnessWindowIsBounded() {
        assertTrue(isUpdateCacheFresh(1_000L, 61_000L, intervalMs = 60_000L))
        assertFalse(isUpdateCacheFresh(1_000L, 61_001L, intervalMs = 60_000L))
        assertFalse(isUpdateCacheFresh(0L, 1_000L, intervalMs = 60_000L))
    }

    @Test fun reuseRequiresArtifactIdentityWhileTheDialogIsDeduplicatedByBuild() {
        val previous = checkNotNull(fixture.parse()).copy(downloadState = ProductUpdateDownloadState.Ready("file.apk"))
        val same = previous.copy(downloadState = ProductUpdateDownloadState.Idle)
        assertEquals(previous.downloadState, same.checkedAgainst(previous, false).downloadState)
        for (changed in listOf(same.copy(artifactSha256 = "0".repeat(64)), same.copy(artifactSizeBytes = 7))) {
            val checked = changed.checkedAgainst(previous, false)
            assertEquals(ProductUpdateDownloadState.Idle, checked.downloadState)
            assertFalse(checked.dialogVisible)
            assertTrue(changed.checkedAgainst(previous, true).dialogVisible)
        }
        val newer = same.copy(buildNumber = 43).checkedAgainst(previous, false)
        assertTrue(newer.dialogVisible)
        assertEquals(ProductUpdateDownloadState.Idle, newer.downloadState)
    }

    private fun Request.reply(code: Int, body: String = "", etag: String? = null) =
        Response.Builder().request(this).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .apply { if (etag != null) header("ETag", etag) }
            .body(body.toResponseBody()).build()
}
