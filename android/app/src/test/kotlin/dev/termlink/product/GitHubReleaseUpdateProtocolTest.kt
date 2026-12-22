package dev.termlink.product

import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class GitHubReleaseUpdateProtocolTest {
    @Test
    fun acceptsApkOnlyAndApkPlusSetupAndChecksEvenWhenUpToDate() {
        for (setup in listOf(false, true)) {
            val fixture = GitHubReleaseFixture(setup)
            val result = checkNotNull(fixture.parse())
            assertEquals(ProductUpdateSource.GITHUB_RELEASES, result.source)
            assertEquals(ProductUpdateDecision.OPTIONAL, result.decision)
            assertEquals(42L, result.buildNumber)
            assertEquals("1.2.3", result.versionName)
            assertEquals("修复", result.releaseNotes)
            assertEquals(9L, result.artifactSizeBytes)
            assertEquals(fixture.apkDigest, result.artifactSha256)
            assertEquals("https://github.com/myucxy/TermLink/releases/download/v1.2.3/TermLink-Android-1.2.3-42.apk", result.downloadUrl)
            for (build in listOf(42L, 43L)) {
                val current = checkNotNull(fixture.parse(build))
                assertEquals(ProductUpdateDecision.NO_UPDATE, current.decision)
                assertNull(current.downloadUrl)
            }
        }
    }

    @Test
    fun noAndroidReleaseDoesNotFetchOrTreatOtherPlatformsAsAnApk() {
        assertNull(GitHubReleaseUpdateProtocol.parseAndValidate(NO_ANDROID, 1L) { error("Unexpected fetch") })
    }

    @Test
    fun rejectsInvalidGitHubIdentityAssetUrlAndDigest() {
        val fixture = GitHubReleaseFixture()
        val release = fixture.release
        for (bad in listOf(
            release.replace("v1.2.3", "v1.2.3-rc1"),
            release.replace("\"draft\":false", "\"draft\":true"),
            release.replace("\"prerelease\":false", "\"prerelease\":\"false\""),
            release.replace(fixture.revision, "main"),
            release.replace("uploaded", "new"),
            release.replace("myucxy/TermLink", "someone/TermLink"),
            release.replace("/download/", "/download/../"),
            release.replace("42.apk", "42.apk?test"),
            release.replace("42.apk", "65536.apk"),
            release.replace("42.apk", "0.apk"),
            release.replace("42.apk", "042.apk"),
            release.replace("sha256:", "sha512:"),
            release.replace(fixture.apkDigest, "f".repeat(64)),
            release.replace("\"assets\":[", "\"assets\":[${fixture.apkAsset},"),
            release.replace("\"assets\":[", "\"assets\":[${fixture.apkAsset.replace("42.apk", "41.apk")},"),
        )) {
            assertThrows(Exception::class.java) { fixture.parse(releaseBody = bad) }
        }
    }

    @Test
    fun rejectsInconsistentDocumentsEvenWithRecomputedGitHubDigests() {
        val changes = listOf<Pair<String, String>>(
            "\"schema_version\":1" to "\"schema_version\":2",
            "\"build_number\":42" to "\"build_number\":\"42\"",
            "\"build_number\":42" to "\"build_number\":43",
            "\"version\":\"1.2.3\"" to "\"version\":\"1.2.4\"",
            "a".repeat(40) to "c".repeat(40),
            "\"size\":9" to "\"size\":90",
            "b".repeat(64) to "e".repeat(64),
        )
        for ((from, to) in changes) {
            assertThrows(Exception::class.java) { GitHubReleaseFixture(editManifest = { it.replace(from, to) }).parse() }
            assertThrows(Exception::class.java) { GitHubReleaseFixture(editMetadata = { it.replace(from, to) }).parse() }
        }
        for ((from, to) in listOf(
            "production" to "preview",
            "artifacts/release/" to "artifacts/release/../",
            "android" to "windows-x64",
            "\"type\":\"apk\"" to "\"type\":\"setup\"",
        )) {
            assertThrows(Exception::class.java) { GitHubReleaseFixture(editManifest = { it.replace(from, to) }).parse() }
        }
        assertThrows(Exception::class.java) {
            GitHubReleaseFixture(editMetadata = { it.replace(GitHubReleaseUpdateProtocol.ANDROID_SIGNER_SHA256, "0".repeat(64)) })
                .parse(currentBuild = 42)
        }
        assertThrows(Exception::class.java) {
            GitHubReleaseFixture(editMetadata = { it.replace("[\"apk\"]", "[\"apk\",\"setup\"]") }).parse()
        }
    }

    @Test
    fun requiresOriginalByteCountsAndDigestsForBothJsonAssets() {
        val fixture = GitHubReleaseFixture()
        for (name in fixture.documents.keys) {
            for (bad in listOf(fixture.documents.getValue(name) + " ", fixture.documents.getValue(name).replace("42", "43"))) {
                assertThrows(Exception::class.java) {
                    GitHubReleaseUpdateProtocol.parseAndValidate(fixture.release, 1) {
                        if (it.name == name) bad else fixture.documents.getValue(it.name)
                    }
                }
            }
        }
    }

    @Test
    fun rejectsUntrustedRedirectsAndRestrictsApiHost() {
        val start = "https://github.com/file"
        val signed = "https://release-assets.githubusercontent.com:443/asset?signature=abc"
        assertEquals(signed, GitHubReleaseUpdateProtocol.validateRedirect(start, signed))
        assertEquals("https://objects.githubusercontent.com/file",
            GitHubReleaseUpdateProtocol.validateRedirect(start, "//objects.githubusercontent.com/file"))
        assertEquals(GitHubReleaseUpdateProtocol.LATEST_URL,
            GitHubReleaseUpdateProtocol.validateRedirect(start, GitHubReleaseUpdateProtocol.LATEST_URL, metadataApi = true))
        for (url in listOf("http://github.com/a", "https://github.com:444/a", "https://user@github.com/a",
            "https://github.com.evil.test/a", "https://objects.githubusercontent.com/a#fragment",
            "https://github.com:/a", "//evil.test", "https://github.com@other.test/", GitHubReleaseUpdateProtocol.LATEST_URL)) {
            assertThrows(Exception::class.java) { GitHubReleaseUpdateProtocol.validateRedirect(start, url) }
        }
    }
}

internal const val NO_ANDROID = """{"tag_name":"v1.2.3","draft":false,"prerelease":false,"assets":[{"name":"macos.zip"}]}"""

/** Rebuild digest links after a mutation so inner validation is exercised independently. */
internal class GitHubReleaseFixture(
    setup: Boolean = false,
    editManifest: (String) -> String = { it },
    editMetadata: (String) -> String = { it },
) {
    val revision = "a".repeat(40)
    val apkDigest = "b".repeat(64)
    private val apk = "TermLink-Android-1.2.3-42.apk"
    private val setupName = "TermLink-Setup-1.2.3.42-x64.exe"
    private val identity = """"schema_version":1,"version":"1.2.3","build_number":42,"source_revision":"$revision","core_revision":"${"d".repeat(40)}""""
    private val types = if (setup) """["apk","setup"]""" else """["apk"]"""
    private val binaries = if (setup) listOf(apk, setupName) else listOf(apk)
    private val artifacts = binaries.joinToString(",") { name ->
        val platform = if (name == apk) "android" else "windows-x64"
        val type = if (name == apk) "apk" else "setup"
        """{"type":"$type","platform":"$platform","version":"1.2.3","path":"artifacts/release/1.2.3-42/$name","size":9,"sha256":"$apkDigest"}"""
    }
    private val manifest = editManifest("""{$identity,"release_mode":"production","artifacts":[$artifacts]}""")
    private val files = (binaries + "artifact-manifest.json").joinToString(",") { name ->
        val content = manifest.takeIf { name == "artifact-manifest.json" }
        """{"name":"$name","size":${size(content)},"sha256":"${digest(content)}"}"""
    }
    private val metadata = editMetadata(
        """{$identity,"artifact_types":$types,"signers":{"android_signer_sha256":"${GitHubReleaseUpdateProtocol.ANDROID_SIGNER_SHA256}"},"files":[$files]}""",
    )
    val documents = mapOf("artifact-manifest.json" to manifest, "github-release.json" to metadata)
    val apkAsset = asset(apk)
    private val assets = (binaries + documents.keys).joinToString(",") { asset(it) }
    val release = """{"draft":false,"prerelease":false,"tag_name":"v1.2.3","target_commitish":"$revision","body":" 修复 ","assets":[$assets]}"""

    fun parse(currentBuild: Long = 41, releaseBody: String = release) =
        GitHubReleaseUpdateProtocol.parseAndValidate(releaseBody, currentBuild) { documents.getValue(it.name) }

    private fun size(content: String?) = content?.encodeToByteArray()?.size ?: 9

    private fun digest(content: String?) = if (content == null) apkDigest else
        MessageDigest.getInstance("SHA-256").digest(content.encodeToByteArray()).joinToString("") { "%02x".format(it) }

    private fun asset(name: String): String {
        val url = "https://github.com/myucxy/TermLink/releases/download/v1.2.3/$name"
        val content = documents[name]
        return """{"name":"$name","state":"uploaded","size":${size(content)},"digest":"sha256:${digest(content)}","browser_download_url":"$url"}"""
    }
}
