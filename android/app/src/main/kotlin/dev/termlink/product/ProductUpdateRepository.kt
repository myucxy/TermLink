package dev.termlink.product

import android.content.SharedPreferences
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ProtocolException
import java.nio.charset.CharacterCodingException
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Serialized by ProductionProductRepository's updateCheckLock on the IO dispatcher. */
internal class ProductUpdateRepository(
    private val preferences: SharedPreferences,
    private val http: OkHttpClient,
    private val architecture: String,
    private val currentBuild: Long,
    appShipUrl: String,
    private val explicitOverride: Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val baseUrl = appShipUrl.trim().trimEnd('/')
    private val github = http.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun check(force: Boolean): ProductUpdateStatus {
        if (baseUrl.isBlank()) return ProductUpdateStatus(
            decision = ProductUpdateDecision.NOT_CONFIGURED,
            message = "Update service is not configured",
            checkedAt = Instant.ofEpochMilli(now()),
        )
        var source = if (explicitOverride) ProductUpdateSource.APPSHIP else ProductUpdateSource.GITHUB_RELEASES
        fun failure(message: String): ProductUpdateStatus {
            // A forced check that rejected a release must not revive it on the next automatic check.
            if (source == ProductUpdateSource.GITHUB_RELEASES) {
                preferences.edit().remove(GITHUB_PREFIX + "request").commit()
            }
            return ProductUpdateStatus(decision = ProductUpdateDecision.ERROR, message = message, source = source)
        }
        val result = try {
            val primary = if (explicitOverride) null else try {
                query(ProductUpdateSource.GITHUB_RELEASES, force)
            } catch (error: IOException) {
                // A bad certificate or malformed response is not a network outage.
                if (error is SSLException || error is ProtocolException || error is CharacterCodingException) throw error
                null
            }
            primary ?: run {
                currentCoroutineContext().ensureActive()
                source = ProductUpdateSource.APPSHIP
                checkNotNull(query(source, force))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: AppShipUpdateException) {
            failure(error.message?.take(160) ?: "Update check failed")
        } catch (_: IOException) {
            failure("Unable to connect to update service")
        } catch (error: Exception) {
            failure(if (source == ProductUpdateSource.GITHUB_RELEASES) "更新服务返回了无法识别的数据"
                else error.message?.take(160) ?: "Update check failed")
        }
        currentCoroutineContext().ensureActive()
        return result.copy(checkedAt = Instant.ofEpochMilli(now()))
    }

    private fun query(source: ProductUpdateSource, force: Boolean): ProductUpdateStatus? {
        val isGitHub = source == ProductUpdateSource.GITHUB_RELEASES
        val prefix = if (isGitHub) GITHUB_PREFIX else "appship|"
        val url = if (isGitHub) GitHubReleaseUpdateProtocol.LATEST_URL else AppShipUpdateProtocol.buildCheckUrl(
            baseUrl, PRODUCT_APPSHIP_SLUG, architecture, CHANNEL, currentBuild,
        )
        val key = "$prefix$url|$architecture|$CHANNEL|$currentBuild"
        fun parse(body: String, fetch: (GitHubReleaseUpdateProtocol.Asset) -> String): ProductUpdateStatus? =
            if (isGitHub) GitHubReleaseUpdateProtocol.parseAndValidate(body, currentBuild, fetch)
            else AppShipUpdateProtocol.parseAndValidate(
                body, baseUrl, PRODUCT_APPSHIP_SLUG, CHANNEL, architecture, currentBuild,
            )

        // Only read this source's slot. Replay every validation, including both raw asset digests.
        val cached = if (preferences.getString(prefix + "request", null) == key) {
            runCatching {
                parse(checkNotNull(preferences.getString(prefix + "body", null))) { asset ->
                    val encoded = checkNotNull(preferences.getString(prefix + asset.name, null))
                    Base64.getDecoder().decode(encoded).decodeToString(throwOnInvalidSequence = true)
                }
            }.getOrNull()
        } else null
        val checkedAtKey = prefix + "checked_at"
        if (!force && cached != null && isUpdateCacheFresh(preferences.getLong(checkedAtKey, 0L), now())) {
            return cached.copy(fromCache = true)
        }
        val etag = cached?.let { preferences.getString(prefix + "etag", null)?.takeIf(String::isNotBlank) }
        val response = if (isGitHub) openGitHub(url, metadataApi = true, etag = etag)
            else http.newCall(request(url, etag)).execute()
        response.use {
            when (it.code) {
                304 -> {
                    val returnedTag = it.header("ETag")
                    if (cached == null || etag == null ||
                        returnedTag != null && returnedTag.removePrefix("W/") != etag.removePrefix("W/")
                    ) throw AppShipUpdateException("更新缓存已失效，请重新检测")
                    preferences.edit().putLong(checkedAtKey, now()).commit()
                    return cached.copy(fromCache = true)
                }
                200 -> {
                    val body = readLimitedText(it)
                    val editor = preferences.edit()
                    val status = parse(body) { asset ->
                        require(asset.size <= MAX_RESPONSE_BYTES)
                        openGitHub(asset.url, metadataApi = false).use { assetResponse ->
                            require(assetResponse.code == 200)
                            // Preserve exact bytes (including CRLF) through SharedPreferences XML.
                            readLimitedText(assetResponse).also { text ->
                                editor.putString(prefix + asset.name, Base64.getEncoder().encodeToString(text.encodeToByteArray()))
                            }
                        }
                    } ?: run {
                        preferences.edit().remove(prefix + "request").commit()
                        return null
                    }
                    editor.putString(prefix + "request", key)
                        .putString(prefix + "body", body)
                        .putString(prefix + "etag", it.header("ETag"))
                        .putLong(checkedAtKey, now()).commit()
                    return status
                }
                404 -> {
                    if (isGitHub) {
                        preferences.edit().remove(prefix + "request").commit()
                        return null
                    }
                    throw AppShipUpdateException("更新服务尚未发布 TermLink 版本")
                }
                422 -> throw AppShipUpdateException("当前应用的更新参数配置无效")
                429 -> throw AppShipUpdateException("更新检测过于频繁，请稍后重试")
                in 500..599 -> throw AppShipUpdateException("更新服务暂时不可用，请稍后重试")
                else -> throw AppShipUpdateException("更新检测失败（HTTP ${it.code}）")
            }
        }
    }

    private fun request(url: String, etag: String?, github: Boolean = false, metadataApi: Boolean = false): Request = Request.Builder()
        .url(url)
        .header("Accept", if (github && metadataApi) "application/vnd.github+json" else "application/json")
        .header("Cache-Control", "no-cache")
        .apply {
            if (github) {
                header("User-Agent", "TermLink-Android")
                if (metadataApi) header("X-GitHub-Api-Version", "2022-11-28")
            }
            if (etag != null) header("If-None-Match", etag)
        }
        .build()

    private fun openGitHub(initial: String, metadataApi: Boolean, etag: String? = null): Response {
        var url = GitHubReleaseUpdateProtocol.validateUrl(initial, metadataApi).toASCIIString()
        var redirects = 0
        while (true) {
            val response = github.newCall(request(url, etag, github = true, metadataApi = metadataApi)).execute()
            when {
                response.isRedirect -> response.use {
                    require(++redirects <= GitHubReleaseUpdateProtocol.MAX_REDIRECTS)
                    url = GitHubReleaseUpdateProtocol.validateRedirect(url, it.headers("Location").single(), metadataApi)
                }
                response.code == 408 || response.code == 429 || response.code in 500..599 ||
                    (response.code == 403 && (response.header("X-RateLimit-Remaining") == "0" ||
                        response.header("Retry-After") != null)) -> {
                    response.close()
                    throw IOException("Unable to connect to update service")
                }
                else -> return response
            }
        }
    }

    private fun readLimitedText(response: Response): String {
        val input = response.body?.byteStream() ?: throw AppShipUpdateException("更新服务返回了空响应")
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_RESPONSE_BYTES) throw AppShipUpdateException("更新服务响应过大")
            output.write(buffer, 0, count)
        }
        return output.toByteArray().decodeToString(throwOnInvalidSequence = true)
    }

    private companion object {
        const val GITHUB_PREFIX = "github|"
        const val CHANNEL = "stable"
        const val MAX_RESPONSE_BYTES = 1_048_576
    }
}

internal fun ProductUpdateStatus.sameArtifact(other: ProductUpdateStatus): Boolean =
    source == other.source && buildNumber != null && buildNumber == other.buildNumber &&
        artifactSha256 != null && artifactSha256 == other.artifactSha256 &&
        artifactSizeBytes != null && artifactSizeBytes == other.artifactSizeBytes

internal fun ProductUpdateStatus.checkedAgainst(previous: ProductUpdateStatus, force: Boolean): ProductUpdateStatus {
    val available = decision == ProductUpdateDecision.OPTIONAL || decision == ProductUpdateDecision.REQUIRED
    val sameBuild = buildNumber != null && buildNumber == previous.buildNumber
    return copy(
        dialogVisible = available && (force || !sameBuild || previous.dialogVisible),
        downloadState = if (sameArtifact(previous)) previous.downloadState else ProductUpdateDownloadState.Idle,
    )
}
