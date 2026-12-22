package dev.termlink.product

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class ProductUpdateDownloaderTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun onlyGitHubCanOmitHeadMetadataOrUseGetAfterMethodRejection() {
        val github = ProductUpdateSource.GITHUB_RELEASES
        val appShip = ProductUpdateSource.APPSHIP
        val digest = "a".repeat(64)
        val empty = Headers.Builder().build()
        for (code in listOf(200, 405, 501)) {
            assertFalse(validateUpdateHead(github, code, empty, 10, digest))
            assertThrows(ProductUpdateDownloadException::class.java) {
                validateUpdateHead(appShip, code, empty, 10, digest)
            }
        }
        val length = Headers.Builder().add("Content-Length", "10").add("Accept-Ranges", "bytes").build()
        val checksum = Headers.Builder().add("X-Checksum-SHA256", digest).build()
        assertTrue(validateUpdateHead(github, 200, length, 10, digest))
        assertFalse(validateUpdateHead(github, 200, checksum, 10, digest))
        for (incomplete in listOf(length, checksum)) {
            assertThrows(ProductUpdateDownloadException::class.java) {
                validateUpdateHead(appShip, 200, incomplete, 10, digest)
            }
        }
        val complete = length.newBuilder().add("X-Checksum-SHA256", digest.uppercase()).build()
        for (source in ProductUpdateSource.entries) {
            assertTrue(validateUpdateHead(source, 200, complete, 10, digest))
            for (bad in listOf(complete.newBuilder().set("Content-Length", "abc").build(),
                complete.newBuilder().add("Content-Length", "12").build(),
                complete.newBuilder().set("X-Checksum-SHA256", "f".repeat(64)).build())) {
                assertThrows(ProductUpdateDownloadException::class.java) {
                    validateUpdateHead(source, 200, bad, 10, digest)
                }
            }
            assertThrows(ProductUpdateDownloadException::class.java) { validateUpdateHead(source, 403, complete, 10, digest) }
        }
    }

    @Test
    fun rangeMustCoverExactlyTheRemainingBytes() {
        validateUpdateContentRange("bytes 7-11/12", 7, 12)
        for (header in listOf(null, "bytes 7-", "bytes 7-11/*", "bytes 6-11/12", "bytes 7-10/12",
            "bytes 7-12/12", "bytes 7-11/13", "bytes 7-11/12 trailing")) {
            assertThrows(ProductUpdateDownloadException::class.java) { validateUpdateContentRange(header, 7, 12) }
        }
    }

    @Test
    fun githubRequiresOnlyThePinnedPublisherAndCacheKeysAreSourceSpecific() {
        val pin = "f374794c07dbc34299d6c141cba4eee034849efc625a031eb893dc5748df021b"
        validateGitHubSignerDigests(setOf(pin))
        for (signers in listOf(emptySet(), setOf("wrong"), setOf(pin, "other"))) {
            assertThrows(ProductUpdateDownloadException::class.java) { validateGitHubSignerDigests(signers) }
        }
        val github = ProductUpdateSource.GITHUB_RELEASES
        val name = updateApkFilename(github, 42, pin)
        assertNotEquals(name, updateApkFilename(ProductUpdateSource.APPSHIP, 42, pin))
        assertNotEquals(name, updateApkFilename(github, 43, pin))
        assertNotEquals(name, updateApkFilename(github, 42, "f".repeat(64)))
    }

    @Test
    fun integrityValidationAcceptsExactSizeAndSha256() {
        val apk = temporaryFolder.newFile("update.apk")
        apk.writeBytes("verified update".toByteArray())

        validateUpdateFileIntegrity(apk, apk.length(), sha256Hex(apk).uppercase())
    }

    @Test
    fun integrityValidationRejectsWrongSizeAndDigest() {
        val apk = temporaryFolder.newFile("update.apk")
        apk.writeBytes("not trusted".toByteArray())

        assertThrows(ProductUpdateDownloadException::class.java) {
            validateUpdateFileIntegrity(apk, apk.length() + 1L, sha256Hex(apk))
        }
        assertThrows(ProductUpdateDownloadException::class.java) {
            validateUpdateFileIntegrity(apk, apk.length(), "0".repeat(64))
        }
    }

    @Test
    fun signerValidationRequiresTheExactInstalledSignerSet() {
        validateProductSignerDigests(setOf("signer-a", "signer-b"), setOf("signer-b", "signer-a"))

        val mismatch = assertThrows(ProductUpdateDownloadException::class.java) {
            validateProductSignerDigests(setOf("signer-a"), setOf("signer-b"))
        }
        assertEquals(
            "APK signature does not match this app / APK 签名与当前应用不一致",
            mismatch.message,
        )
        assertThrows(ProductUpdateDownloadException::class.java) {
            validateProductSignerDigests(emptySet(), setOf("signer-a"))
        }
        assertThrows(ProductUpdateDownloadException::class.java) {
            validateProductSignerDigests(setOf("signer-a"), emptySet())
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class ProductUpdateDownloaderHttpTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val update = ProductUpdateStatus(
        decision = ProductUpdateDecision.OPTIONAL,
        source = ProductUpdateSource.GITHUB_RELEASES,
        buildNumber = 42,
        artifactSizeBytes = 4,
        artifactSha256 = "a".repeat(64),
        downloadUrl = "https://github.com/myucxy/TermLink/releases/download/v1.2.3/TermLink-Android-1.2.3-42.apk",
    )

    private fun downloadFailure(reply: (Request) -> Response): Exception {
        val client = OkHttpClient.Builder().addInterceptor { reply(it.request()) }.build()
        val downloader = ProductUpdateDownloader(context, client, 41)
        return try {
            runBlocking { downloader.download(update, { _, _ -> }, {}) }
            throw AssertionError("Invalid download accepted")
        } catch (error: Exception) {
            error
        }
    }

    private fun Request.response(code: Int, body: String = "") =
        Response.Builder().request(this).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .body(body.toResponseBody())

    private fun partialFile(): File {
        val filename = updateApkFilename(update.source, checkNotNull(update.buildNumber), checkNotNull(update.artifactSha256))
        return File(File(context.cacheDir, "updates").apply { mkdirs() }, "$filename.part")
    }

    @Test fun unsupportedHeadDiscardsPartialAndFullGetStillRequiresDigest() {
        for (code in listOf(405, 501)) {
            val partial = partialFile().apply { writeText("ab") }
            val calls = mutableListOf<String>()
            val error = downloadFailure { request ->
                calls.add(request.method)
                assertNull(request.header("Range"))
                if (request.method == "HEAD") request.response(code).build()
                else request.response(200, "abcd").build()
            }
            assertEquals(listOf("HEAD", "GET"), calls)
            assertEquals("APK SHA-256 does not match / APK 的 SHA-256 校验失败", error.message)
            assertFalse(partial.exists())
        }
    }

    @Test fun wrongRangeTotalCannotAppendToPartial() {
        val partial = partialFile().apply { writeText("ab") }
        try {
            val error = downloadFailure { request ->
                if (request.method == "HEAD") request.response(200).header("Accept-Ranges", "bytes").build()
                else {
                    assertEquals("bytes=2-", request.header("Range"))
                    request.response(206, "cd").header("Content-Range", "bytes 2-3/5").build()
                }
            }
            assertEquals("Invalid resume response / APK 断点续传响应无效", error.message)
            assertEquals("ab", partial.readText())
        } finally { partial.delete() }
    }

    @Test fun onlyThreeRedirectsAndNoForeignHostAreAllowed() {
        for ((location, expectedCalls) in listOf("https://other.test/file" to 1,
            "https://objects.githubusercontent.com/file" to 4)) {
            var calls = 0
            downloadFailure { request ->
                calls++
                request.response(302).header("Location", location).build()
            }
            assertEquals(expectedCalls, calls)
        }
    }
}
