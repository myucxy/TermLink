package dev.termlink.product

import java.net.URI
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Only the two metadata assets are fetched. Never interpret a manifest path as a URL. */
internal object GitHubReleaseUpdateProtocol {
    const val REPOSITORY = "myucxy/TermLink"
    const val LATEST_URL = "https://api.github.com/repos/$REPOSITORY/releases/latest"
    const val ANDROID_SIGNER_SHA256 = "f374794c07dbc34299d6c141cba4eee034849efc625a031eb893dc5748df021b"
    const val MAX_REDIRECTS = 3
    const val MAX_APK_BYTES = 512L * 1024 * 1024
    const val MANIFEST = "artifact-manifest.json"
    const val METADATA = "github-release.json"
    private val downloadHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    private val tagPattern = Regex("""v[0-9]+\.[0-9]+\.[0-9]+""")
    private val revisionPattern = Regex("[0-9a-fA-F]{40}")
    private val sha256Pattern = Regex("[0-9a-fA-F]{64}")
    private val positiveInteger = Regex("[1-9][0-9]*")

    data class Asset(val name: String, val url: String, val size: Long, val sha256: String)

    private fun Asset.checkRecord(record: JsonObject) {
        require(record.number("size") == size && record.string("sha256").lowercase() == sha256)
    }

    private fun Asset.verifiedJson(text: String): JsonObject {
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size.toLong() == size)
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        require(actual == sha256)
        return Json.parseToJsonElement(text).jsonObject
    }

    /** A release without an Android asset is inapplicable. All other inconsistencies are errors. */
    fun parseAndValidate(
        releaseBody: String,
        currentBuild: Long,
        fetch: (Asset) -> String,
    ): ProductUpdateStatus? {
        val release = Json.parseToJsonElement(releaseBody).jsonObject
        val tag = release.string("tag_name")
        require(tagPattern.matches(tag))
        require(release["draft"] == JsonPrimitive(false) && release["prerelease"] == JsonPrimitive(false))
        val version = tag.drop(1)
        val rows = release.objects("assets").uniqueByName()
        val android = rows.keys.filter { it.endsWith(".apk", true) || it.startsWith("TermLink-Android-", true) }
        if (android.isEmpty()) return null
        val apkName = android.single()
        val build = apkName.removePrefix("TermLink-Android-$version-").removeSuffix(".apk").toLong()
        require(build in 1L..65535L && apkName == "TermLink-Android-$version-$build.apk")
        val revision = release.string("target_commitish")
        require(revisionPattern.matches(revision))

        fun asset(name: String): Asset {
            val row = rows.getValue(name)
            require(row.string("state") == "uploaded")
            val url = row.string("browser_download_url")
            val uri = validateUrl(url)
            require(uri.host.equals("github.com", true) && uri.rawQuery == null &&
                uri.rawPath == "/$REPOSITORY/releases/download/$tag/$name")
            val digest = row.string("digest")
            require(digest.startsWith("sha256:") && sha256Pattern.matches(digest.substringAfter(':')))
            return Asset(name, url, row.number("size"), digest.substringAfter(':').lowercase())
        }

        fun checkIdentity(document: JsonObject) {
            require(document.number("schema_version") == 1L && document.string("version") == version)
            require(document.number("build_number") == build && document.string("source_revision") == revision)
        }

        val assets = rows.keys.associateWith(::asset)
        val apk = assets.getValue(apkName)
        require(apk.size in 1L..MAX_APK_BYTES)
        val manifestAsset = assets.getValue(MANIFEST)
        val metadataAsset = assets.getValue(METADATA)
        val manifest = manifestAsset.verifiedJson(fetch(manifestAsset))
        checkIdentity(manifest)
        require(manifest.string("release_mode") == "production")
        val artifacts = manifest.objects("artifacts")
        val types = artifacts.map { it.string("type") }.sorted()
        require(types == listOf("apk") || types == listOf("apk", "setup"))
        val setupName = "TermLink-Setup-$version.$build-x64.exe"
        require(rows.keys.filter { it.endsWith(".exe", true) } == if ("setup" in types) listOf(setupName) else emptyList())
        for (row in artifacts) {
            val isApk = row.string("type") == "apk"
            val expected = if (isApk) apk else assets.getValue(setupName)
            require(row.string("platform") == if (isApk) "android" else "windows-x64")
            require(row.string("version") == version)
            require(row.string("path") == "artifacts/release/$version-$build/${expected.name}")
            expected.checkRecord(row)
        }

        val metadata = metadataAsset.verifiedJson(fetch(metadataAsset))
        checkIdentity(metadata)
        if ("core_revision" in manifest || "core_revision" in metadata) {
            val core = manifest.string("core_revision")
            require(revisionPattern.matches(core) && metadata.string("core_revision") == core)
        }
        if ("release_mode" in metadata) require(metadata.string("release_mode") == "production")
        require(metadata.getValue("signers").jsonObject.string("android_signer_sha256").lowercase() == ANDROID_SIGNER_SHA256)
        // Older releases predate artifact_types. When present it must describe the same batch.
        metadata["artifact_types"]?.let { declared ->
            require(declared.jsonArray.map { it.jsonPrimitive.content }.sorted() == types)
        }
        val files = metadata.objects("files").uniqueByName()
        require(files.keys == rows.keys - METADATA)
        for ((name, row) in files) assets.getValue(name).checkRecord(row)

        val available = build > currentBuild
        val notes = release["body"]?.takeUnless { it == JsonNull }?.let {
            release.string("body").trim().takeIf(String::isNotEmpty)
        }
        return ProductUpdateStatus(
            decision = if (available) ProductUpdateDecision.OPTIONAL else ProductUpdateDecision.NO_UPDATE,
            versionName = version,
            buildNumber = build,
            releaseNotes = notes,
            downloadUrl = apk.url.takeIf { available },
            artifactSizeBytes = apk.size.takeIf { available },
            artifactSha256 = apk.sha256.takeIf { available },
            message = if (available) null else "No update available",
            source = ProductUpdateSource.GITHUB_RELEASES,
        )
    }

    fun validateUrl(url: String, metadataApi: Boolean = false): URI {
        val uri = URI(url)
        val host = requireNotNull(uri.host)
        require(uri.scheme.equals("https", true) && uri.rawUserInfo == null && uri.rawFragment == null)
        require(uri.port == -1 || uri.port == 443)
        require(uri.rawAuthority == host || uri.rawAuthority == "$host:443")
        require(host.lowercase() in downloadHosts || (metadataApi && host.equals("api.github.com", true)))
        return uri
    }

    fun validateRedirect(currentUrl: String, location: String, metadataApi: Boolean = false): String {
        require(location.isNotBlank())
        val next = validateUrl(currentUrl, metadataApi).resolve(location).toASCIIString()
        return validateUrl(next, metadataApi).toASCIIString()
    }

    private fun JsonObject.string(key: String): String =
        getValue(key).jsonPrimitive.also { require(it.isString) }.content

    private fun JsonObject.number(key: String): Long {
        val value = getValue(key).jsonPrimitive
        require(!value.isString && positiveInteger.matches(value.content))
        return value.content.toLong()
    }

    private fun JsonObject.objects(key: String) = getValue(key).jsonArray.map { it.jsonObject }

    private fun List<JsonObject>.uniqueByName(): Map<String, JsonObject> =
        associateBy { row ->
            val name = row.string("name")
            require(name.isNotBlank() && name !in setOf(".", "..") && '/' !in name && '\\' !in name)
            name
        }.also { require(it.size == size) }
}

internal class ProductUpdateException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

internal fun isUpdateCacheFresh(
    lastCheckedAt: Long,
    now: Long,
    intervalMs: Long = 60_000L,
): Boolean = lastCheckedAt > 0L && now >= lastCheckedAt && now - lastCheckedAt <= intervalMs
