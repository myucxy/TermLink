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
    private var appShip: (Request) -> Response = { it.reply(200, APP_SHIP_BODY, "appship-etag") }
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        calls.add(request)
        when (request.url.host) {
            "api.github.com" -> api(request)
            "github.com" -> request.reply(200, fixture.documents.getValue(request.url.pathSegments.last()))
            "appship.kget.cc" -> appShip(request)
            else -> error("Unexpected host")
        }
    }.build()

    private fun repository(explicitOverride: Boolean = false, url: String = APP_SHIP_URL, build: Long = 41L) =
        ProductUpdateRepository(preferences, client, "arm64-v8a", build, url, explicitOverride) { now }

    @After fun clean() {
        preferences.edit().clear().commit()
    }

    @Test fun githubIsPrimaryEvenWhenAlreadyCurrentAndRevalidatesAfterSixtySeconds(): Unit = runBlocking {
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

    @Test fun appShipOverrideIncludesExplicitDefaultAndEmptyMeansDisabled(): Unit = runBlocking {
        assertEquals(ProductUpdateDecision.NOT_CONFIGURED, repository(true, " ").check(true).decision)
        assertTrue(calls.isEmpty())
        val updates = repository(explicitOverride = true)
        assertEquals(ProductUpdateSource.APPSHIP, updates.check(false).source)
        assertEquals("appship.kget.cc", calls.single().url.host)
        assertNull(calls.single().header("If-None-Match"))
        appShip = { it.reply(304) }
        assertTrue(updates.check(true).fromCache)
        assertEquals("appship-etag", calls.last().header("If-None-Match"))
        assertEquals(ProductUpdateDecision.ERROR, repository(true, build = 42).check(true).decision)
        assertNull(calls.last().header("If-None-Match"))
    }

    @Test fun transientFailureAndNoApkCanFallBackWithIndependentCaches(): Unit = runBlocking {
        val updates = repository()
        assertEquals(ProductUpdateDecision.OPTIONAL, updates.check(true).decision)
        api = { throw SocketTimeoutException() }
        val fallback = updates.check(true)
        assertEquals(ProductUpdateSource.APPSHIP, fallback.source)
        assertEquals(ProductUpdateDecision.NO_UPDATE, fallback.decision)
        assertNull(calls.last().header("If-None-Match"))
        appShip = { it.reply(304) }
        for (code in listOf(429, 503, 403, 200)) {
            api = { it.reply(code, NO_ANDROID).newBuilder().header("X-RateLimit-Remaining", "0").build() }
            val cached = updates.check(true)
            assertTrue(cached.fromCache)
            assertEquals(ProductUpdateSource.APPSHIP, cached.source)
            assertEquals("appship-etag", calls.last().header("If-None-Match"))
            assertEquals("github-etag", calls[calls.lastIndex - 1].header("If-None-Match"))
        }
        api = { it.reply(304) }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        assertNull(calls.last().header("If-None-Match"))
    }

    @Test fun onlyACompleteMatchingBundleCanSupplyAnEtagOrSatisfy304(): Unit = runBlocking {
        val updates = repository()
        repository(explicitOverride = true).check(true)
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
        assertEquals(1, calls.count { it.url.host == "appship.kget.cc" })
    }

    @Test fun rejectedReleaseCannotBeRevivedByAnAutomaticCheckOrUnrelated304(): Unit = runBlocking {
        val updates = repository()
        assertEquals(ProductUpdateDecision.OPTIONAL, updates.check(true).decision)
        api = { it.reply(304, etag = "different-etag") }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        api = { it.reply(304) }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(false).decision)
        assertNull(calls.last().header("If-None-Match"))
        assertTrue(calls.none { it.url.host == "appship.kget.cc" })
    }

    @Test fun validationAndRedirectFailuresNeverUseAppShip(): Unit = runBlocking {
        val updates = repository()
        api = { it.reply(200, fixture.release.replace("v1.2.3", "v1.2.3-preview")) }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        api = { it.reply(200, fixture.release.replace(fixture.apkDigest, "d".repeat(64))) }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        api = { it.reply(302).newBuilder().header("Location", "https://other.test/").build() }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        assertEquals(4, calls.size)
        assertTrue(calls.none { it.url.host == "appship.kget.cc" })
        calls.clear()
        api = { it.reply(302).newBuilder().header("Location", "/next").build() }
        assertEquals(ProductUpdateDecision.ERROR, updates.check(true).decision)
        assertEquals(4, calls.size)
        assertTrue(calls.all { it.url.host == "api.github.com" })
        calls.clear()
        api = { it.reply(404) }
        val fallbackOnNoLatest = updates.check(true)
        assertEquals(ProductUpdateSource.APPSHIP, fallbackOnNoLatest.source)
        assertEquals(ProductUpdateDecision.NO_UPDATE, fallbackOnNoLatest.decision)
        assertEquals("TermLink-Android", calls.first().header("User-Agent"))
        assertEquals("application/vnd.github+json", calls.first().header("Accept"))
    }

    @Test fun reuseRequiresArtifactIdentityWhileTheDialogIsDeduplicatedByBuild() {
        val previous = checkNotNull(fixture.parse()).copy(downloadState = ProductUpdateDownloadState.Ready("file.apk"))
        val same = previous.copy(downloadState = ProductUpdateDownloadState.Idle)
        assertEquals(previous.downloadState, same.checkedAgainst(previous, false).downloadState)
        for (changed in listOf(same.copy(source = ProductUpdateSource.APPSHIP),
            same.copy(artifactSha256 = "0".repeat(64)), same.copy(artifactSizeBytes = 7))) {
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

    private companion object {
        const val APP_SHIP_URL = "https://appship.kget.cc:8910"
        const val APP_SHIP_BODY = """{"status":"no_update","application":"termlink-android","channel":"stable","latest":{"versionName":"1.2.2","buildNumber":41},"policy":{}}"""
    }
}
