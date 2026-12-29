package dev.termlink.product

import android.content.SharedPreferences
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Serialized by ProductionProductRepository's updateCheckLock on the IO dispatcher. */
internal class ProductUpdateRepository(
    private val preferences: SharedPreferences,
    http: OkHttpClient,
    private val architecture: String,
    private val currentBuild: Long,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val github = http.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun check(force: Boolean): ProductUpdateStatus {
        fun failure(message: String): ProductUpdateStatus {
            // A forced check that rejected a release must not revive it on the next automatic check.
            preferences.edit().remove(GITHUB_PREFIX + "request").commit()
            return ProductUpdateStatus(
                decision = ProductUpdateDecision.ERROR,
                message = message,
                source = ProductUpdateSource.GITHUB_RELEASES,
            )
        }
        val result = try {
            queryGitHub(force)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ProductUpdateException) {
            failure(error.message?.take(160) ?: "Update check failed")
        } catch (_: IOException) {
            failure("Unable to connect to update service")
        } catch (_: Exception) {
            failure("更新服务返回了无法识别的数据")
        }
        currentCoroutineContext().ensureActive()
        return result.copy(checkedAt = Instant.ofEpochMilli(now()))
    }

    private fun queryGitHub(force: Boolean): ProductUpdateStatus {
        val prefix = GITHUB_PREFIX
        val url = GitHubReleaseUpdateProtocol.LATEST_URL
        val key = "$prefix$url|$architecture|$CHANNEL|$currentBuild"

        // Replay every validation, including both raw asset digests.
        val cached = if (preferences.getString(prefix + "request", null) == key) {
            runCatching {
                GitHubReleaseUpdateProtocol.parseAndValidate(
                    checkNotNull(preferences.getString(prefix + "body", null)),
                    currentBuild,
                ) { asset ->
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
        val response = openGitHub(url, metadataApi = true, etag = etag)
        response.use {
            when (it.code) {
                304 -> {
                    val returnedTag = it.header("ETag")
                    if (cached == null || etag == null ||
                        returnedTag != null && returnedTag.removePrefix("W/") != etag.removePrefix("W/")
                    ) throw ProductUpdateException("更新缓存已失效，请重新检测")
                    preferences.edit().putLong(checkedAtKey, now()).commit()
                    return cached.copy(fromCache = true)
                }
                200 -> {
                    val body = readLimitedText(it)
                    val editor = preferences.edit()
                    val status = GitHubReleaseUpdateProtocol.parseAndValidate(body, currentBuild) { asset ->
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
                        return ProductUpdateStatus(
                            decision = ProductUpdateDecision.NO_UPDATE,
                            message = "No update available",
                            source = ProductUpdateSource.GITHUB_RELEASES,
                        )
                    }
                    editor.putString(prefix + "request", key)
                        .putString(prefix + "body", body)
                        .putString(prefix + "etag", it.header("ETag"))
                        .putLong(checkedAtKey, now()).commit()
                    return status
                }
                404 -> {
                    preferences.edit().remove(prefix + "request").commit()
                    return ProductUpdateStatus(
                        decision = ProductUpdateDecision.NO_UPDATE,
                        message = "No update available",
                        source = ProductUpdateSource.GITHUB_RELEASES,
                    )
                }
                403 -> {
                    if (it.header("X-RateLimit-Remaining") == "0" || it.header("Retry-After") != null) {
                        throw ProductUpdateException("更新检测过于频繁，请稍后重试")
                    }
                    throw ProductUpdateException("更新检测失败（HTTP 403）")
                }
                422 -> throw ProductUpdateException("当前应用的更新参数配置无效")
                429 -> throw ProductUpdateException("更新检测过于频繁，请稍后重试")
                in 500..599 -> throw ProductUpdateException("更新服务暂时不可用，请稍后重试")
                else -> throw ProductUpdateException("更新检测失败（HTTP ${it.code}）")
            }
        }
    }

    private fun request(url: String, etag: String?, metadataApi: Boolean): Request = Request.Builder()
        .url(url)
        .header("Accept", if (metadataApi) "application/vnd.github+json" else "application/json")
        .header("Cache-Control", "no-cache")
        .header("User-Agent", "TermLink-Android")
        .apply {
            if (metadataApi) header("X-GitHub-Api-Version", "2022-11-28")
            if (etag != null) header("If-None-Match", etag)
        }
        .build()

    private fun openGitHub(initial: String, metadataApi: Boolean, etag: String? = null): Response {
        var url = GitHubReleaseUpdateProtocol.validateUrl(initial, metadataApi).toASCIIString()
        var redirects = 0
        while (true) {
            val response = github.newCall(request(url, etag, metadataApi = metadataApi)).execute()
            when {
                response.isRedirect -> response.use {
                    require(++redirects <= GitHubReleaseUpdateProtocol.MAX_REDIRECTS)
                    url = GitHubReleaseUpdateProtocol.validateRedirect(url, it.headers("Location").single(), metadataApi)
                }
                response.code == 408 -> {
                    response.close()
                    throw IOException("Unable to connect to update service")
                }
                else -> return response
            }
        }
    }

    private fun readLimitedText(response: Response): String {
        val input = response.body?.byteStream() ?: throw ProductUpdateException("更新服务返回了空响应")
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_RESPONSE_BYTES) throw ProductUpdateException("更新服务响应过大")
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
