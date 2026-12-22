package dev.termlink.product

import android.util.Log
import android.view.Choreographer
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.type
import androidx.compose.ui.viewinterop.AndroidView
import dev.termlink.model.SessionState
import dev.termlink.harness.BuildConfig
import dev.termlink.model.SessionSummary
import dev.termlink.session.RemoteSessionState
import dev.termlink.terminal.nativecore.NativeTerminalEngine
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.resume

/** Debug receiver boundary. No exported component references this object in release builds. */
internal object TailFirstE2EProductBridge {
    internal fun interface Controller {
        suspend fun execute(
            operation: String,
            requestId: String,
            arguments: Map<String, String>,
        ): JsonObject
    }

    @Volatile
    private var controller: Controller? = null
    @Volatile
    private var selectedSessionId: java.util.UUID? = null
    @Volatile
    private var closedSelectedSessionId: java.util.UUID? = null
    @Volatile
    private var firstMarker: String? = null
    @Volatile
    private var lastMarker: String? = null
    @Volatile
    private var liveMarker: String? = null
    @Volatile
    private var debugRecipientIdentity: DebugIdentity? = null

    internal data class DebugIdentity(
        val androidDeviceId: String,
        val terminalThemeScheme: Int,
    )

    fun register(value: Controller) {
        if (BuildConfig.DEBUG) controller = value
    }

    fun unregister() {
        controller = null
        selectedSessionId = null
        closedSelectedSessionId = null
        firstMarker = null
        lastMarker = null
        liveMarker = null
        debugRecipientIdentity = null
    }

    /** Debug-only evidence configured from the real account-scoped local state. */
    fun configureDebugIdentity(androidDeviceId: String?, terminalThemeScheme: Int?) {
        if (!BuildConfig.DEBUG) return
        val parsed = androidDeviceId?.let { value ->
            runCatching { java.util.UUID.fromString(value) }.getOrNull()
                ?.takeIf { it != java.util.UUID(0, 0) && it.toString() == value }
                ?.toString()
        }
        debugRecipientIdentity = if (parsed != null && (terminalThemeScheme == 1 || terminalThemeScheme == 2)) {
            DebugIdentity(parsed, requireNotNull(terminalThemeScheme))
        } else null
    }

    fun debugIdentity(): DebugIdentity? {
        if (!BuildConfig.DEBUG) return null
        return debugRecipientIdentity
    }

    fun selectSession(sessionId: java.util.UUID) {
        selectedSessionId = sessionId
        closedSelectedSessionId = null
    }

    fun selectedSession(): java.util.UUID? = selectedSessionId

    fun markSelectedViewClosed(sessionId: java.util.UUID) {
        check(selectedSessionId == sessionId)
        closedSelectedSessionId = sessionId
    }

    fun closedSelectedSession(): java.util.UUID? =
        closedSelectedSessionId?.takeIf { it == selectedSessionId }

    fun markSelectedViewReopened(sessionId: java.util.UUID) {
        check(closedSelectedSession() == sessionId)
        closedSelectedSessionId = null
    }

    fun rememberMarkers(arguments: Map<String, String>) {
        arguments["first_marker"]?.let { firstMarker = it }
        arguments["last_marker"]?.let { lastMarker = it }
        arguments["live_marker"]?.let { liveMarker = it }
    }

    fun markers(): Triple<String?, String?, String?> = Triple(firstMarker, lastMarker, liveMarker)

    suspend fun execute(
        operation: String,
        requestId: String,
        arguments: Map<String, String>,
    ): JsonObject {
        val active = controller.takeIf { BuildConfig.DEBUG }
        return active?.execute(operation, requestId, arguments)
            ?: tailFirstFailure(requestId, operation, "BRIDGE_UNAVAILABLE")
    }
}

internal data class TailFirstPixelBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val isReportable: Boolean
        get() = left >= 0 && top >= 0 && right > left && bottom > top
}

internal data class TailFirstImeLayoutSample(
    val imeVisible: Boolean,
    val displayBounds: TailFirstPixelBounds? = null,
    val terminalBounds: TailFirstPixelBounds?,
    val bottomBarBounds: TailFirstPixelBounds?,
    val imeBounds: TailFirstPixelBounds?,
) {
    val isReady: Boolean
        get() {
            val terminal = terminalBounds
            val dock = bottomBarBounds
            val keyboard = imeBounds
            if (!imeVisible || terminal?.isReportable != true ||
                dock?.isReportable != true || keyboard?.isReportable != true
            ) return false
            val terminalToDockGap = dock.top - terminal.bottom
            val dockToImeGap = keyboard.top - dock.bottom
            val contained = displayBounds?.takeIf(TailFirstPixelBounds::isReportable)?.let { display ->
                listOf(terminal, dock, keyboard).all { bounds ->
                    bounds.left >= display.left && bounds.top >= display.top &&
                        bounds.right <= display.right && bounds.bottom <= display.bottom
                }
            } ?: true
            return contained &&
                terminalToDockGap in 0..TAIL_FIRST_IME_MAX_LAYOUT_GAP_PIXELS &&
                dockToImeGap in 0..TAIL_FIRST_IME_MAX_LAYOUT_GAP_PIXELS
        }
}

internal fun imeDockGapPixels(sample: TailFirstImeLayoutSample): Int? {
    val dock = sample.bottomBarBounds ?: return null
    val keyboard = sample.imeBounds ?: return null
    return keyboard.top - dock.bottom
}

internal data class TailFirstImeStabilityDiagnostics(
    val observedFrames: Int,
    val stableFrames: Int,
    val requiredStableFrames: Int,
    val latestSample: TailFirstImeLayoutSample?,
)

internal class TailFirstImeStabilityTracker(
    private val requiredStableFrames: Int = TAIL_FIRST_IME_REQUIRED_STABLE_FRAMES,
) {
    init {
        require(requiredStableFrames >= 2)
    }

    private var previousReadySample: TailFirstImeLayoutSample? = null
    private var latestSample: TailFirstImeLayoutSample? = null
    private var observedFrames = 0
    private var stableFrames = 0

    fun recordFrame(sample: TailFirstImeLayoutSample): Boolean {
        observedFrames += 1
        latestSample = sample
        if (!sample.isReady) {
            previousReadySample = null
            stableFrames = 0
            return false
        }
        stableFrames = if (sample == previousReadySample) stableFrames + 1 else 1
        previousReadySample = sample
        return stableFrames >= requiredStableFrames
    }

    fun diagnostics(): TailFirstImeStabilityDiagnostics = TailFirstImeStabilityDiagnostics(
        observedFrames = observedFrames,
        stableFrames = stableFrames,
        requiredStableFrames = requiredStableFrames,
        latestSample = latestSample,
    )
}

private class TailFirstImeStabilityTimeout(
    val diagnostics: TailFirstImeStabilityDiagnostics,
) : RuntimeException("IME layout did not stabilize")

internal data class TailFirstSurfaceObservation(
    val historyOverlay: Boolean,
    val visibleText: String,
    val liveText: String,
    val viewportSignature: String,
    val firstVisibleLineId: Long? = null,
    val visibleTextSha256: String,
    val transcriptTopRow: Int = 0,
    val transcriptPageCount: Int = 0,
    val transcriptRowCount: Int = 0,
    val displayBounds: TailFirstPixelBounds? = null,
    val terminalBounds: TailFirstPixelBounds? = null,
    val bottomBarBounds: TailFirstPixelBounds? = null,
    val imeBounds: TailFirstPixelBounds? = null,
    val imeVisible: Boolean = false,
) {
    fun imeLayoutSample(): TailFirstImeLayoutSample = TailFirstImeLayoutSample(
        imeVisible = imeVisible,
        displayBounds = displayBounds,
        terminalBounds = terminalBounds,
        bottomBarBounds = bottomBarBounds,
        imeBounds = imeBounds,
    )
}

private const val TAIL_FIRST_IME_REQUIRED_STABLE_FRAMES = 2
private const val TAIL_FIRST_IME_MAX_LAYOUT_GAP_PIXELS = 1
private const val TAIL_FIRST_IME_RETRY_FRAME_INTERVAL = 30
private const val TAIL_FIRST_IME_STABILITY_TIMEOUT_MILLIS = 30_000L
private const val TAIL_FIRST_E2E_LOG_TAG = "TermLinkTailFirst"

internal interface TailFirstTerminalSurfaceController {
    fun observe(): TailFirstSurfaceObservation
    fun scrollHistoryToLine(lineId: Long): Boolean
    /** Returns true only when this call crossed the live terminal's top boundary. */
    fun openHistory(): Boolean
    fun closeHistory()
    fun showIme()
}

internal object TailFirstTerminalSurfaceRegistry {
    private val surfaces = mutableMapOf<java.util.UUID, TailFirstTerminalSurfaceController>()

    @Synchronized
    fun register(sessionId: java.util.UUID, controller: TailFirstTerminalSurfaceController) {
        surfaces[sessionId] = controller
    }

    @Synchronized
    fun unregister(sessionId: java.util.UUID) {
        surfaces.remove(sessionId)
    }

    @Synchronized
    fun get(sessionId: java.util.UUID): TailFirstTerminalSurfaceController? = surfaces[sessionId]
}
internal suspend fun executeTailFirstProductOperation(
    repository: ProductRepository,
    operation: String,
    requestId: String,
    arguments: Map<String, String>,
    foregroundWindowFocused: () -> Boolean,
    onSelectSession: suspend (java.util.UUID) -> Unit,
    onCloseSession: suspend (java.util.UUID) -> Unit,
): JsonObject {
    TailFirstE2EProductBridge.rememberMarkers(arguments)
    val openStartedAt = android.os.SystemClock.elapsedRealtime()
    var openStage = ""
    var openSessionId: java.util.UUID? = null
    var surfaceSeen = false
    var lastMarkerVisible = false
    var liveMarkerVisible = false
    fun logOpenStage(stage: String) {
        if (operation != "open_session" || !BuildConfig.DEBUG) return
        val snapshot = repository.snapshot.value
        val sessionId = openSessionId
        val realtime = sessionId?.let { (repository as? ProductionProductRepository)?.debugRealtimeDiagnostics(it) }
        Log.i(
            TAIL_FIRST_E2E_LOG_TAG,
            "open_session stage=$stage elapsed_ms=${android.os.SystemClock.elapsedRealtime() - openStartedAt} " +
                "session_count=${snapshot.sessions.size} " +
                "terminal_columns=${sessionId?.let { id -> snapshot.sessions.firstOrNull { it.id == id }?.columns } ?: 0} " +
                "marker_length=${arguments["last_marker"]?.length ?: 0} " +
                "live_ack=${sessionId?.let { snapshot.liveAcknowledgements[it] } ?: 0uL} " +
                "bootstrap_source=${sessionId?.let { snapshot.bootstrapSources[it]?.name } ?: "UNKNOWN"} " +
                "subscriber_ready=${realtime?.subscriberReady == true} " +
                "surface_registered=${sessionId?.let { TailFirstTerminalSurfaceRegistry.get(it) != null } == true} " +
                "surface_seen=$surfaceSeen last_marker_visible=$lastMarkerVisible " +
                "live_marker_visible=$liveMarkerVisible " +
                "session_failure=${sessionId?.let { snapshot.sessionOpenFailures[it]?.code?.name } ?: "NONE"}",
        )
    }
    return try {
        when (operation) {
            "probe" -> tailFirstProbeResponse(repository, requestId, operation)
            "open_session" -> {
                val minimumTail = arguments["minimum_tail"]?.toULongOrNull() ?: 0uL
                openStage = "WAIT_SESSION"
                logOpenStage(openStage)
                val session = awaitNewTailFirstSession(repository, minimumTail)
                    ?: return tailFirstFailure(requestId, operation, "SESSION_UNAVAILABLE")
                openSessionId = session.id
                TailFirstE2EProductBridge.selectSession(session.id)
                onSelectSession(session.id)
                openStage = "OPEN"
                logOpenStage(openStage)
                repository.openSession(session.id)
                openStage = "SURFACE"
                logOpenStage(openStage)
                val lastMarker = arguments["last_marker"]
                // The large prefix and the final live marker are separate
                // ordered output events.  Waiting only for the prefix tail
                // can return while the live marker is still in flight; keep
                // the optional marker for strict debug runs while preserving
                // the historical behavior of every other open request.
                val liveMarker = arguments["live_marker"]
                awaitTailFirstSurface(session.id,
                    timeoutMillis = tailFirstOpenSurfaceTimeoutMillis(arguments["frozen_lifecycle_acceptance"]),
                ) { surface ->
                    val liveText = surface.observe().liveText
                    surfaceSeen = true
                    lastMarkerVisible = lastMarker == null || tailFirstTextContainsMarker(liveText, lastMarker)
                    liveMarkerVisible = liveMarker == null || tailFirstTextContainsMarker(liveText, liveMarker)
                    tailFirstOpenMarkersReady(liveText, lastMarker, liveMarker)
                }
                openStage = "STATE"
                logOpenStage(openStage)
                tailFirstStateResponse(repository, session.id, requestId, operation).also {
                    logOpenStage("DONE")
                }
            }
            "close_view" -> {
                val sessionId = tailFirstSelectedSession(requestId, operation)
                    ?: return tailFirstFailure(requestId, operation, "SESSION_UNAVAILABLE")
                if (TailFirstE2EProductBridge.closedSelectedSession() != null ||
                    !tailFirstSessionIsRunning(repository, sessionId) ||
                    repository.terminalEngine(sessionId) == null ||
                    TailFirstTerminalSurfaceRegistry.get(sessionId) == null
                ) return tailFirstFailure(requestId, operation, "SESSION_UNAVAILABLE")
                onCloseSession(sessionId)
                repository.closeSessionView(sessionId)
                withTimeout(45_000) {
                    while (TailFirstTerminalSurfaceRegistry.get(sessionId) != null) delay(50)
                }
                check(repository.terminalEngine(sessionId) == null)
                TailFirstE2EProductBridge.markSelectedViewClosed(sessionId)
                buildJsonObject {
                    put("schema_version", 1)
                    put("request_id", requestId)
                    put("operation", operation)
                    put("ok", true)
                    put("session_id", sessionId.toString())
                    put("view_closed", true)
                    put("session_running", tailFirstSessionIsRunning(repository, sessionId))
                }
            }
            "reopen_selected" -> {
                val sessionId = TailFirstE2EProductBridge.closedSelectedSession()
                    ?: return tailFirstFailure(requestId, operation, "SESSION_UNAVAILABLE")
                if (!tailFirstSessionIsRunning(repository, sessionId)) {
                    return tailFirstFailure(requestId, operation, "SESSION_UNAVAILABLE")
                }
                repository.openSession(sessionId)
                onSelectSession(sessionId)
                awaitTailFirstSurface(sessionId) {
                    repository.terminalEngine(sessionId) != null &&
                        (repository as? ProductionProductRepository)
                            ?.debugRealtimeDiagnostics(sessionId)?.subscriberReady == true
                }
                val response = tailFirstStateResponse(repository, sessionId, requestId, operation)
                TailFirstE2EProductBridge.markSelectedViewReopened(sessionId)
                response
            }
            "reselect_armed_session" -> {
                val sessionId = arguments["session_id"]?.let { runCatching {
                    java.util.UUID.fromString(it)
                }.getOrNull() } ?: return tailFirstFailure(requestId, operation, "SESSION_ARM_UNAVAILABLE")
                if (!tailFirstArmedSessionEligible(repository.snapshot.value, sessionId))
                    return tailFirstFailure(requestId, operation, "SESSION_UNAVAILABLE")
                onSelectSession(sessionId)
                repository.openSession(sessionId)
                awaitTailFirstSurface(sessionId) {
                    repository.terminalEngine(sessionId) != null &&
                        (repository as? ProductionProductRepository)
                            ?.debugRealtimeDiagnostics(sessionId)?.subscriberReady == true
                }
                TailFirstE2EProductBridge.selectSession(sessionId)
                tailFirstStateResponse(repository, sessionId, requestId, operation)
            }
            "open_history" -> {
                val sessionId = tailFirstSelectedSession(requestId, operation) ?: return tailFirstFailure(
                    requestId,
                    operation,
                    "SESSION_UNAVAILABLE",
                )
                val surface = awaitTailFirstSurface(sessionId)
                val before = repository.snapshot.value.transcriptViewports[sessionId]
                val existingPageRanges = before?.pages
                    ?.mapTo(mutableSetOf()) { it.firstLineId to it.lastLineId }
                    .orEmpty()
                val historyLoadTriggered = withContext(Dispatchers.Main.immediate) { surface.openHistory() }
                if (historyLoadTriggered) awaitTranscriptChange(repository, sessionId, before)
                awaitTailFirstSurface(sessionId) { it.observe().historyOverlay }
                val after = repository.snapshot.value.transcriptViewports[sessionId]
                val loadedPage = after?.pages?.singleOrNull {
                    (it.firstLineId to it.lastLineId) !in existingPageRanges
                }
                tailFirstStateResponse(
                    repository,
                    sessionId,
                    requestId,
                    operation,
                    extras = mapOf(
                        // A bounded renderer window evicts newer pages after enough
                        // prepends. Report the authenticated page accepted by this
                        // operation, not the net window delta after eviction.
                        "pages_moved" to if (loadedPage == null) 0 else 1,
                        "rows_loaded" to (loadedPage?.rows?.size ?: 0),
                    ),
                    loadedTranscriptPage = loadedPage?.let { page ->
                        TailFirstLoadedTranscriptPage(
                            requestBeforeLineId = Math.addExact(page.lastLineId, 1L),
                            firstLineId = page.firstLineId,
                            lastLineId = page.lastLineId,
                            hasMoreBefore = page.hasMoreBefore,
                        )
                    },
                )
            }
            "page_up" -> {
                val sessionId = tailFirstSelectedSession(requestId, operation) ?: return tailFirstFailure(
                    requestId,
                    operation,
                    "SESSION_UNAVAILABLE",
                )
                val before = repository.snapshot.value.transcriptViewports[sessionId]
                val existingPageRanges = before?.pages
                    ?.mapTo(mutableSetOf()) { it.firstLineId to it.lastLineId }
                    .orEmpty()
                val surface = awaitTailFirstSurface(sessionId)
                val beforeViewport = withContext(Dispatchers.Main.immediate) {
                    surface.observe().viewportSignature
                }
                // The live->history boundary was already exercised by open_history.
                // Subsequent acceptance pages call the same repository cursor method
                // directly so a Compose frame cannot swallow the request between a
                // StateFlow update and AndroidView attachment.
                repository.loadTranscriptBefore(sessionId)
                awaitTranscriptChange(repository, sessionId, before)
                val after = repository.snapshot.value.transcriptViewports[sessionId]
                if (after?.error != null) {
                    return tailFirstFailure(requestId, operation, "TRANSCRIPT_LOAD_FAILED")
                }
                val loadedPage = after?.pages?.singleOrNull {
                    (it.firstLineId to it.lastLineId) !in existingPageRanges
                }
                    ?: return tailFirstFailure(requestId, operation, "TRANSCRIPT_PAGE_NOT_RENDERED")
                // A bounded prepend preserves the user's stable visible line. Once the
                // 1,000-row window starts evicting newer pages, repository state can
                // advance without changing that visible line. Wait until Compose has
                // installed this exact authenticated page, then select its first line
                // through the read-only history viewport. This makes every acceptance
                // page visibly provable without invoking another pagination callback.
                awaitTailFirstSurface(sessionId) {
                    it.observe().historyOverlay && it.scrollHistoryToLine(loadedPage.firstLineId)
                }
                awaitTailFirstSurface(sessionId) {
                    val observation = it.observe()
                    observation.historyOverlay &&
                        observation.firstVisibleLineId == loadedPage.firstLineId &&
                        observation.viewportSignature != beforeViewport
                }
                tailFirstStateResponse(
                    repository,
                    sessionId,
                    requestId,
                    operation,
                    extras = mapOf(
                        // Keep acceptance evidence stable once the bounded
                        // viewport begins evicting its newer rendered pages.
                        "pages_moved" to 1,
                        "rows_loaded" to loadedPage.rows.size,
                    ),
                    loadedTranscriptPage = loadedPage.let { page ->
                        TailFirstLoadedTranscriptPage(
                            requestBeforeLineId = Math.addExact(page.lastLineId, 1L),
                            firstLineId = page.firstLineId,
                            lastLineId = page.lastLineId,
                            hasMoreBefore = page.hasMoreBefore,
                        )
                    },
                )
            }
            "close_history" -> {
                val sessionId = tailFirstSelectedSession(requestId, operation) ?: return tailFirstFailure(
                    requestId,
                    operation,
                    "SESSION_UNAVAILABLE",
                )
                val surface = awaitTailFirstSurface(sessionId)
                withContext(Dispatchers.Main.immediate) { surface.closeHistory() }
                awaitTailFirstSurface(sessionId) { !it.observe().historyOverlay }
                tailFirstStateResponse(repository, sessionId, requestId, operation)
            }
            "begin_frozen_history", "page_frozen_history", "release_frozen_history" -> {
                val sessionId = tailFirstSelectedSession(requestId, operation) ?: return tailFirstFailure(
                    requestId, operation, "SESSION_UNAVAILABLE",
                )
                when (operation) {
                    "begin_frozen_history" -> repository.beginFrozenHistory(sessionId)
                    "page_frozen_history" -> repository.loadFrozenHistoryBefore(sessionId)
                    else -> repository.releaseFrozenHistory(sessionId)
                }
                val frozen = repository.snapshot.value.frozenHistoryViewports[sessionId]
                frozen?.error?.let { return tailFirstFailure(requestId, operation, it.substringBefore(' ')) }
                awaitTailFirstUiFrame()
                tailFirstFrozenStateResponse(repository, sessionId, requestId, operation)
            }
            "inspect" -> {
                val sessionId = tailFirstSelectedSession(requestId, operation) ?: return tailFirstFailure(
                    requestId,
                    operation,
                    "SESSION_UNAVAILABLE",
                )
                val fixtureRequested = arguments["clipboard_fixture"] != null
                if (fixtureRequested && !tailFirstClipboardFixtureEligible(
                        repository.snapshot.value, sessionId, foregroundWindowFocused(),
                        TailFirstE2EProductBridge.selectedSession(),
                        TailFirstTerminalSurfaceRegistry.get(sessionId) != null,
                        System.currentTimeMillis(),
                    )) return tailFirstFailure(requestId, operation, "FIXTURE_NOT_READY")
                val state = tailFirstStateResponse(repository, sessionId, requestId, operation)
                if (!fixtureRequested) state else buildJsonObject {
                    state.forEach { (key, value) -> put(key, value) }
                    put("clipboard_fixture_ready", true)
                }
            }
            "show_ime" -> {
                val sessionId = tailFirstSelectedSession(requestId, operation) ?: return tailFirstFailure(
                    requestId,
                    operation,
                    "SESSION_UNAVAILABLE",
                )
                val surface = awaitTailFirstSurface(sessionId)
                withContext(Dispatchers.Main.immediate) { surface.showIme() }
                val stableObservation = awaitStableTailFirstIme(surface)
                tailFirstStateResponse(
                    repository = repository,
                    sessionId = sessionId,
                    requestId = requestId,
                    operation = operation,
                    includeBounds = true,
                    observationOverride = stableObservation,
                )
            }
            else -> tailFirstFailure(requestId, operation, "OPERATION_UNSUPPORTED")
        }
    } catch (error: SessionOpenException) {
        tailFirstFailure(requestId, operation, tailFirstSessionOpenFailureCode(error.failure))
    } catch (error: TimeoutCancellationException) {
        val observedFailure = TailFirstE2EProductBridge.selectedSession()
            ?.let(repository.snapshot.value.sessionOpenFailures::get)
        logOpenStage("${openStage.ifBlank { "OTHER" }}_TIMEOUT")
        tailFirstFailure(
            requestId,
            operation,
            observedFailure?.let(::tailFirstSessionOpenFailureCode) ?: when (openStage) {
                "OPEN" -> "OPEN_TIMEOUT"
                "SURFACE" -> "SURFACE_TIMEOUT"
                else -> "OPERATION_TIMEOUT"
            },
        )
    } catch (error: CancellationException) {
        throw error
    } catch (error: TailFirstImeStabilityTimeout) {
        logTailFirstImeStabilityFailure(error.diagnostics)
        tailFirstImeStabilityFailure(requestId, operation, error.diagnostics)
    } catch (error: Throwable) {
        Log.e(
            "TermLinkTailFirst",
            "Tail-first operation failed: operation=$operation, type=${error::class.java.simpleName}",
            error,
        )
        tailFirstFailure(requestId, operation, "OPERATION_FAILED")
    }
}

private suspend fun tailFirstFrozenStateResponse(
    repository: ProductRepository,
    sessionId: java.util.UUID,
    requestId: String,
    operation: String,
): JsonObject {
    val frozen = repository.snapshot.value.frozenHistoryViewports[sessionId]
    val firstPage = frozen?.pages?.firstOrNull()
    return buildJsonObject {
        tailFirstStateResponse(repository, sessionId, requestId, operation).forEach { (key, value) ->
            put(key, value)
        }
        put("frozen_active", frozen != null)
        put("frozen_render_ready", frozen != null && !frozen.loading && frozen.error == null &&
            frozen.pages.isNotEmpty())
        put("frozen_capture_id", (frozen?.captureId ?: 0uL).toLong())
        put("frozen_revision", (frozen?.revision ?: 0uL).toLong())
        put("frozen_snapshot_sequence_s", (frozen?.snapshotSequence ?: 0uL).toLong())
        put("frozen_page_count", frozen?.pages?.size ?: 0)
        put("frozen_first_line_id", firstPage?.lines?.firstOrNull()?.id ?: 0L)
        put("frozen_last_line_id", firstPage?.lines?.lastOrNull()?.id ?: 0L)
        put("frozen_next_before_line_id", (frozen?.nextBeforeLineId ?: 0uL).toLong())
        put("frozen_has_more_before", frozen?.hasMoreBefore == true)
        put("frozen_head_truncated", firstPage?.headTruncated == true)
    }
}

internal fun tailFirstSessionOpenFailureCode(failure: SessionOpenFailure): String =
    "SESSION_OPEN_${failure.code.stableCode.replace('-', '_')}"

/** A 32-column fixture can wrap an otherwise short marker across terminal rows; whitespace is never marker content. */
internal fun tailFirstTextContainsMarker(text: String, marker: String): Boolean =
    text.replace(Regex("[\\s\\r\\n]+"), "").contains(marker.replace(Regex("[\\s\\r\\n]+"), ""))

/**
 * Live marker follows the last fixture marker in the ordered stream.  By the
 * time it is visible, the last marker has been applied even if a 31-row
 * viewport has already scrolled it out of live text.
 */
internal fun tailFirstOpenMarkersReady(
    liveText: String,
    lastMarker: String?,
    liveMarker: String?,
): Boolean = when {
    liveMarker != null -> tailFirstTextContainsMarker(liveText, liveMarker)
    lastMarker != null -> tailFirstTextContainsMarker(liveText, lastMarker)
    else -> true
}
// The debug stress fixture must stream past the Host's 20,000-row history limit.
internal fun tailFirstOpenSurfaceTimeoutMillis(frozenLifecycleAcceptance: String?): Long =
    if (frozenLifecycleAcceptance == "true") 600_000L else 150_000L

private fun tailFirstSelectedSession(requestId: String, operation: String): java.util.UUID? =
    TailFirstE2EProductBridge.selectedSession()

private fun tailFirstSessionIsRunning(repository: ProductRepository, sessionId: java.util.UUID): Boolean {
    val snapshot = repository.snapshot.value
    val session = snapshot.sessions.firstOrNull { it.id == sessionId } ?: return false
    return session.online && session.state == SessionState.RUNNING &&
        snapshot.pcs.any { it.id == session.pcId && it.online }
}

internal fun tailFirstArmedSessionEligible(snapshot: ProductSnapshot, sessionId: java.util.UUID): Boolean {
    if (!snapshot.signedIn || snapshot.authenticationState != ProductAuthenticationState.AUTHENTICATED) return false
    val session = snapshot.sessions.firstOrNull { it.id == sessionId } ?: return false
    return session.online && session.state == SessionState.RUNNING &&
        snapshot.pcs.any { it.id == session.pcId && it.online }
}

internal fun tailFirstClipboardFixtureEligible(
    snapshot: ProductSnapshot,
    sessionId: java.util.UUID,
    foregroundWindowFocused: Boolean,
    selectedSessionId: java.util.UUID?,
    surfacePresent: Boolean,
    nowMillis: Long,
): Boolean {
    val control = snapshot.sessionStates[sessionId] as? RemoteSessionState.Controlling
    return foregroundWindowFocused && tailFirstArmedSessionEligible(snapshot, sessionId) &&
        control != null && control.expiresAtEpochMillis > nowMillis &&
        selectedSessionId == sessionId && surfacePresent
}

private suspend fun awaitNewTailFirstSession(
    repository: ProductRepository,
    minimumTail: ULong = 0uL,
): SessionSummary? {
    val existingSessionIds = repository.snapshot.value.sessions.mapTo(mutableSetOf(), SessionSummary::id)
    return withTimeoutOrNull(150_000) {
        while (true) {
            try {
                repository.refresh()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                delay(500)
                continue
            }
            newestNewNonExitedSession(repository.snapshot.value.sessions, existingSessionIds)
                ?.takeIf { it.lastOutputSequence >= minimumTail }
                ?.let {
                return@withTimeoutOrNull it
            }
            delay(500)
        }
        error("unreachable")
    }
}

private fun tailFirstProbeResponse(
    repository: ProductRepository,
    requestId: String,
    operation: String,
): JsonObject {
    val snapshot = repository.snapshot.value
    return buildJsonObject {
        put("schema_version", 1)
        put("request_id", requestId)
        put("operation", operation)
        put("ok", true)
        put("account_ready", snapshot.signedIn && !snapshot.serverUrl.isNullOrBlank())
        put("server_origin", snapshot.serverUrl.orEmpty())
        if (BuildConfig.DEBUG) {
            TailFirstE2EProductBridge.debugIdentity()?.let { identity ->
                put("android_device_id", identity.androidDeviceId)
                put("terminal_theme_scheme", identity.terminalThemeScheme)
            }
        }
        put(
            "capabilities",
            JsonArray(
                listOf(
                    "probe",
                    "open_session",
                    "close_view",
                    "reopen_selected",
                    "inspect",
                    "page_up",
                    "open_history",
                    "close_history",
                    "show_ime",
                ).map(::JsonPrimitive),
            ),
        )
    }
}

private suspend fun tailFirstStateResponse(
    repository: ProductRepository,
    sessionId: java.util.UUID,
    requestId: String,
    operation: String,
    extras: Map<String, Int> = emptyMap(),
    loadedTranscriptPage: TailFirstLoadedTranscriptPage? = null,
    includeBounds: Boolean = false,
    observationOverride: TailFirstSurfaceObservation? = null,
): JsonObject {
    val surface = awaitTailFirstSurface(sessionId)
    val observation = observationOverride ?: withContext(Dispatchers.Main.immediate) { surface.observe() }
    val snapshot = repository.snapshot.value
    val session = snapshot.sessions.firstOrNull { it.id == sessionId }
        ?: run {
            // A freshly opened session can appear in the surface registry one
            // frame before its authoritative catalog snapshot is published.
            val metadataDeadline = android.os.SystemClock.elapsedRealtime() + 5_000L
            var pendingSession: SessionSummary? = null
            while (pendingSession == null &&
                android.os.SystemClock.elapsedRealtime() < metadataDeadline
            ) {
                delay(50)
                pendingSession = repository.snapshot.value.sessions.firstOrNull {
                    it.id == sessionId
                }
            }
            pendingSession ?: error("Tail-first session metadata is unavailable")
        }
    val viewport = snapshot.transcriptViewports[sessionId]
    val counts = (repository as? ProductionProductRepository)?.debugHistoryObjectCounts(sessionId)
    val realtime = (repository as? ProductionProductRepository)?.debugRealtimeDiagnostics(sessionId)
    val markers = TailFirstE2EProductBridge.markers()
    val displayText = observation.visibleText
    val zeroBounds = TailFirstPixelBounds(0, 0, 0, 0)
    return buildJsonObject {
        put("schema_version", 1)
        put("request_id", requestId)
        put("operation", operation)
        put("ok", true)
        put("session_id", sessionId.toString())
        if (BuildConfig.DEBUG) {
            val identity = requireNotNull(TailFirstE2EProductBridge.debugIdentity()) {
                "Debug recipient identity is unavailable"
            }
            put("android_device_id", identity.androidDeviceId)
            put("terminal_theme_scheme", identity.terminalThemeScheme)
        }
        if (BuildConfig.DEBUG && operation == "inspect") {
            (repository.terminalEngine(sessionId) as? NativeTerminalEngine)?.let { engine ->
                engine.currentTextFrame()?.let {
                    put("terminal_semantics", TerminalSemanticProbe.summarize(it))
                }
                put("shell_semantics", TerminalSemanticProbe.summarizeShell(engine.shellState()))
            }
            (repository as? ProductionProductRepository)?.debugRestoreDiagnostics(sessionId)?.let { diagnostics ->
                put("restore_diagnostics", buildJsonObject {
                    put("attempt", diagnostics.attempt)
                    put("delta_request_count", diagnostics.deltaRequestCount)
                    put("delta_install_count", diagnostics.deltaInstallCount)
                    diagnostics.deltaFallbackReason?.let { put("delta_fallback_reason", it) }
                    diagnostics.baseSnapshotSequence?.let { put("base_snapshot_sequence", it) }
                    diagnostics.baseSha256?.let { put("base_sha256", it) }
                    diagnostics.targetSnapshotSequence?.let { put("target_snapshot_sequence", it) }
                    diagnostics.targetSha256?.let { put("target_sha256", it) }
                    put("delta_expected_chunk_count", diagnostics.deltaExpectedChunkCount)
                    diagnostics.deltaRequestId?.let { put("delta_request_id", it) }
                    put("delta_chunks_accepted", diagnostics.deltaChunksAccepted)
                    put("delta_duplicate_chunks", diagnostics.deltaDuplicateChunks)
                    put("delta_chunk_acks_sent", diagnostics.deltaChunkAcksSent)
                    put("broker_resolved_count", diagnostics.brokerResolvedCount)
                    diagnostics.brokerRequestId?.let { put("broker_request_id", it) }
                    put("broker_chunks_accepted", diagnostics.brokerChunksAccepted)
                    put("broker_duplicate_chunks", diagnostics.brokerDuplicateChunks)
                    put("broker_chunk_acks_sent", diagnostics.brokerChunkAcksSent)
                    put("full_snapshot_install_count", diagnostics.fullSnapshotInstallCount)
                    diagnostics.fullSnapshotSequence?.let { put("full_snapshot_sequence", it) }
                    diagnostics.fullSnapshotSha256?.let { put("full_snapshot_sha256", it) }
                })
            }
            val frozen = snapshot.frozenHistoryViewports[sessionId]
            put("frozen_history", buildJsonObject {
                put("active", frozen != null)
                put("capture_id", (frozen?.captureId ?: 0uL).toLong())
                put("revision", (frozen?.revision ?: 0uL).toLong())
                put("page_count", frozen?.pages?.size ?: 0)
                val firstPage = frozen?.pages?.firstOrNull()
                val lastPage = frozen?.pages?.lastOrNull()
                put("first_line_id", firstPage?.lines?.firstOrNull()?.id ?: 0L)
                put("last_line_id", lastPage?.lines?.lastOrNull()?.id ?: 0L)
                put("first_page_first_logical_row", firstPage?.lines?.firstOrNull()?.firstRow ?: 0L)
                put("first_page_last_logical_row", firstPage?.lines?.lastOrNull()?.let {
                    it.firstRow + it.rowCount - 1
                } ?: 0L)
                put("loaded_state_sha256", frozen?.let(::tailFirstFrozenLoadedStateSha256)
                    ?: tailFirstTextSha256(""))
            })
        }
        put("snapshot_count", counts?.snapshots ?: 0)
        put("transcript_count", counts?.transcripts ?: 0)
        put("chunk_count", counts?.chunks ?: 0)
        put("snapshot_sequence_s", (viewport?.snapshotAnchorSequence ?: 0u).toLong())
        put("live_ack", (snapshot.liveAcknowledgements[sessionId] ?: 0u).toLong())
        put("bootstrap_source", snapshot.bootstrapSources[sessionId]?.name ?: "UNKNOWN")
        put("realtime_socket_phase", realtime?.socketPhase ?: "UNKNOWN")
        put("realtime_socket_generation", realtime?.socketGeneration ?: 0)
        put("realtime_connected_generation", realtime?.connectedGeneration ?: 0)
        put("realtime_socket_state", realtime?.socketState ?: "UNKNOWN")
        put("realtime_endpoint_count", realtime?.endpointCount ?: 0)
        put("realtime_transport_state", realtime?.transportState ?: "UNKNOWN")
        put("realtime_transport_failure_reason", realtime?.transportFailureReason ?: "NONE")
        put("realtime_terminal_accepted_generation", realtime?.terminalAcceptedGeneration ?: 0)
        put("realtime_accepted_terminal_profile", realtime?.acceptedTerminalProfile ?: "NONE")
        put("realtime_remote_state", realtime?.remoteState ?: "UNKNOWN")
        put("realtime_transport_collector_active", realtime?.transportCollectorActive == true)
        put("realtime_reconnect_active", realtime?.reconnectActive == true)
        put("realtime_subscriber_ready", realtime?.subscriberReady == true)
        put("realtime_reconnect_attempt", realtime?.reconnectAttempt ?: 0)
        put("realtime_subscribe_send_count", realtime?.subscribeSendCount ?: 0)
        put("realtime_last_subscribe_cursor", realtime?.lastSubscribeCursor ?: 0)
        put("realtime_flow_control_send_count", realtime?.flowControlSendCount ?: 0)
        put("realtime_last_received_sequence", realtime?.lastReceivedSequence ?: 0)
        put("realtime_last_handled_sequence", realtime?.lastHandledSequence ?: 0)
        put("realtime_network_available_count", realtime?.networkAvailableCount ?: 0)
        put("realtime_network_lost_count", realtime?.networkLostCount ?: 0)
        put("realtime_network_reconnect_count", realtime?.networkReconnectCount ?: 0)
        put("terminal_columns", session.columns.coerceAtLeast(1))
        put("terminal_rows", session.rows.coerceAtLeast(1))
        put("history_overlay", observation.historyOverlay)
        put("first_marker_visible", markers.first == null || tailFirstTextContainsMarker(displayText, markers.first!!))
        put("last_marker_visible", markers.second == null || tailFirstTextContainsMarker(displayText, markers.second!!))
        put("live_marker_visible", markers.third == null || tailFirstTextContainsMarker(observation.liveText, markers.third!!))
        put("viewport_signature", observation.viewportSignature)
        put("first_visible_line_id", observation.firstVisibleLineId ?: 0L)
        put("visible_text_sha256", observation.visibleTextSha256)
        put("next_before_line_id", (viewport?.nextBeforeLineId ?: 0u).toLong())
        put("transcript_top_row", observation.transcriptTopRow)
        put("transcript_page_count", observation.transcriptPageCount)
        put("transcript_row_count", observation.transcriptRowCount)
        extras.forEach { (name, value) -> put(name, value) }
        loadedTranscriptPage?.let { page ->
            put("request_before_line_id", page.requestBeforeLineId)
            put("loaded_first_line_id", page.firstLineId)
            put("loaded_last_line_id", page.lastLineId)
            put("loaded_has_more_before", page.hasMoreBefore)
        }
        if (includeBounds) {
            put("ime_visible", observation.imeVisible)
            put("display_bounds", tailFirstBoundsJson(observation.displayBounds ?: zeroBounds))
            put("terminal_bounds", tailFirstBoundsJson(observation.terminalBounds ?: zeroBounds))
            put("bottom_bar_bounds", tailFirstBoundsJson(observation.bottomBarBounds ?: zeroBounds))
            put("ime_bounds", tailFirstBoundsJson(observation.imeBounds ?: zeroBounds))
        }
    }
}

private data class TailFirstLoadedTranscriptPage(
    val requestBeforeLineId: Long,
    val firstLineId: Long,
    val lastLineId: Long,
    val hasMoreBefore: Boolean,
)

private fun tailFirstBoundsJson(bounds: TailFirstPixelBounds): JsonObject = buildJsonObject {
    put("left", bounds.left)
    put("top", bounds.top)
    put("right", bounds.right)
    put("bottom", bounds.bottom)
}

private fun tailFirstImeStabilityFailure(
    requestId: String,
    operation: String,
    diagnostics: TailFirstImeStabilityDiagnostics,
): JsonObject {
    val latest = diagnostics.latestSample
    val zeroBounds = TailFirstPixelBounds(0, 0, 0, 0)
    return buildJsonObject {
        put("schema_version", 1)
        put("request_id", requestId)
        put("operation", operation)
        put("ok", false)
        put("failure_code", "IME_LAYOUT_UNSTABLE")
        put("observed_frames", diagnostics.observedFrames)
        put("stable_frames", diagnostics.stableFrames)
        put("required_stable_frames", diagnostics.requiredStableFrames)
        put("ime_visible", latest?.imeVisible == true)
        put("bounds_complete", latest?.isReady == true)
        put("ime_dock_gap_pixels", latest?.let(::imeDockGapPixels) ?: Int.MIN_VALUE)
        put("terminal_bounds", tailFirstBoundsJson(latest?.terminalBounds ?: zeroBounds))
        put("bottom_bar_bounds", tailFirstBoundsJson(latest?.bottomBarBounds ?: zeroBounds))
        put("ime_bounds", tailFirstBoundsJson(latest?.imeBounds ?: zeroBounds))
    }
}

private fun logTailFirstImeStabilityFailure(diagnostics: TailFirstImeStabilityDiagnostics) {
    val latest = diagnostics.latestSample
    Log.w(
        TAIL_FIRST_E2E_LOG_TAG,
        "show_ime timed out: observedFrames=${diagnostics.observedFrames}, " +
            "stableFrames=${diagnostics.stableFrames}/${diagnostics.requiredStableFrames}, " +
            "imeVisible=${latest?.imeVisible == true}, terminalBounds=${latest?.terminalBounds}, " +
            "bottomBarBounds=${latest?.bottomBarBounds}, imeBounds=${latest?.imeBounds}",
    )
}

private fun tailFirstFailure(requestId: String, operation: String, failureCode: String): JsonObject =
    buildJsonObject {
        put("schema_version", 1)
        put("request_id", requestId)
        put("operation", operation)
        put("ok", false)
        put("failure_code", failureCode)
    }

private suspend fun awaitTailFirstSurface(
    sessionId: java.util.UUID,
    timeoutMillis: Long = 45_000L,
    ready: (TailFirstTerminalSurfaceController) -> Boolean = { true },
): TailFirstTerminalSurfaceController = withTimeout(timeoutMillis) {
    while (true) {
        val surface = TailFirstTerminalSurfaceRegistry.get(sessionId)
        if (surface != null && withContext(Dispatchers.Main.immediate) { ready(surface) }) return@withTimeout surface
        delay(50)
    }
    error("unreachable")
}

private suspend fun awaitStableTailFirstIme(
    surface: TailFirstTerminalSurfaceController,
): TailFirstSurfaceObservation {
    val tracker = TailFirstImeStabilityTracker()
    var framesSinceImeRequest = 0
    val stableObservation = withTimeoutOrNull(TAIL_FIRST_IME_STABILITY_TIMEOUT_MILLIS) {
        while (true) {
            awaitTailFirstUiFrame()
            val observation = withContext(Dispatchers.Main.immediate) { surface.observe() }
            if (tracker.recordFrame(observation.imeLayoutSample())) {
                return@withTimeoutOrNull observation
            }
            // ViewRoot focus/served-view ownership can be lost while the
            // terminal is catching up after a large history replay. Reassert
            // the same idempotent debug request periodically; readiness still
            // requires two exact, non-overlapping geometry samples.
            framesSinceImeRequest += 1
            if (framesSinceImeRequest >= TAIL_FIRST_IME_RETRY_FRAME_INTERVAL) {
                withContext(Dispatchers.Main.immediate) { surface.showIme() }
                framesSinceImeRequest = 0
            }
        }
        error("unreachable")
    }
    return stableObservation ?: throw TailFirstImeStabilityTimeout(tracker.diagnostics())
}

private suspend fun awaitTailFirstUiFrame() = withContext(Dispatchers.Main.immediate) {
    suspendCancellableCoroutine { continuation ->
        val choreographer = Choreographer.getInstance()
        val callback = Choreographer.FrameCallback {
            if (continuation.isActive) continuation.resume(Unit)
        }
        continuation.invokeOnCancellation { choreographer.removeFrameCallback(callback) }
        choreographer.postFrameCallback(callback)
    }
}

private suspend fun awaitTranscriptChange(
    repository: ProductRepository,
    sessionId: java.util.UUID,
    previous: TranscriptViewportState?,
) = withTimeout(45_000) {
    val previousPageRanges = previous?.pages?.map { it.firstLineId to it.lastLineId }.orEmpty()
    while (true) {
        val state = repository.snapshot.value.transcriptViewports[sessionId]
        val pageRanges = state?.pages?.map { it.firstLineId to it.lastLineId }.orEmpty()
        val changed = previous == null || state == null ||
            state.snapshotAnchorSequence != previous.snapshotAnchorSequence ||
            state.viewportGeneration != previous.viewportGeneration ||
            state.nextBeforeLineId != previous.nextBeforeLineId ||
            state.nextCursor != previous.nextCursor ||
            pageRanges != previousPageRanges ||
            state.error != previous.error
        if (state != null && !state.loading && changed) return@withTimeout
        delay(50)
    }
}

internal fun tailFirstViewBounds(view: View): TailFirstPixelBounds {
    val location = IntArray(2)
    view.getLocationOnScreen(location)
    return TailFirstPixelBounds(
        left = location[0],
        top = location[1],
        right = location[0] + view.width,
        bottom = location[1] + view.height,
    )
}

internal fun tailFirstViewportSignature(
    sessionId: java.util.UUID,
    overlay: Boolean,
    state: TranscriptViewportState?,
    firstVisibleLineId: Long?,
    visibleText: String,
): String {
    val identity = buildString {
        append(sessionId)
        append('|').append(overlay)
        append('|').append(state?.snapshotAnchorSequence ?: 0u)
        append('|').append(state?.nextBeforeLineId ?: 0u)
        append('|').append(state?.pages?.size ?: 0)
        append('|').append(firstVisibleLineId ?: 0)
        append('|').append(visibleText)
    }
    return MessageDigest.getInstance("SHA-256")
        .digest(identity.encodeToByteArray())
        .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte.toInt() and 0xff) }
}

internal fun tailFirstTextSha256(text: String): String = MessageDigest.getInstance("SHA-256")
    .digest(text.encodeToByteArray())
    .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte.toInt() and 0xff) }

/** Hashes the loaded decoded pages, including text cells and graphics resources, not the wire payload. */
private fun tailFirstFrozenLoadedStateSha256(frozen: FrozenHistoryViewportState): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val length = ByteArray(4)
    fun add(value: Any?) {
        val bytes = value.toString().encodeToByteArray()
        length[0] = (bytes.size ushr 24).toByte()
        length[1] = (bytes.size ushr 16).toByte()
        length[2] = (bytes.size ushr 8).toByte()
        length[3] = bytes.size.toByte()
        digest.update(length)
        digest.update(bytes)
    }
    add(frozen.captureId)
    add(frozen.revision)
    add(frozen.pages.size)
    frozen.pages.forEach { page ->
        add(page.revision)
        add(page.requestedAnchor)
        add(page.nextBeforeLineId)
        add(page.hasMoreBefore)
        add(page.columns)
        add(page.lines)
        page.frames.forEach { frame ->
            add(frame.formatVersion)
            add(frame.widthProfile)
            add(frame.presentationRevision)
            add(frame.size)
            add(frame.activeScreen)
            add(frame.reverseVideo)
            add(frame.cursor)
            add(frame.title)
            add(frame.graphemes)
            add(frame.renditions)
            add(frame.hyperlinks)
            val palette = frame.palette
            add(palette.colorsRgb)
            add(listOf(palette.defaultForegroundRgb, palette.defaultBackgroundRgb,
                palette.defaultCursorRgb, palette.selectionBackgroundRgb, palette.foregroundAlias,
                palette.backgroundAlias, palette.frameForegroundAlias, palette.frameBackgroundAlias))
            frame.rows.forEach { row ->
                add(row.meaningfulEnd)
                add(row.softWrapped)
                add(row.lineRendition)
                add(row.cells)
            }
            (frame as? dev.termlink.terminal.api.TerminalRenderFrameV5)?.let { graphics ->
                add(graphics.images)
                add(graphics.glyphs)
                add(graphics.resources.nextId)
                graphics.resources.entries.forEach { resource ->
                    add(resource.id)
                    add(resource.width)
                    add(resource.height)
                    add(resource.format)
                    digest.update(resource.readOnlyPixels())
                }
            }
        }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(Locale.ROOT, byte.toInt() and 0xff) }
}
/**
 * Reads only the persisted account-scoped device UUID used by DeviceKeyVault.
 * This is a Debug acceptance probe; it never opens or exports private key
 * material and does not create an identity when the repository has none.
 */
internal fun debugAndroidDeviceId(context: android.content.Context): String? = runCatching {
    val scope = OidcSessionStore(context).accountScope?.trim()?.takeIf { it.isNotEmpty() } ?: return@runCatching null
    val scopeKey = MessageDigest.getInstance("SHA-256")
        .digest(scope.encodeToByteArray())
        .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte.toInt() and 0xff) }
    val raw = context.applicationContext
        .getSharedPreferences("termlink-device-identity-v2", android.content.Context.MODE_PRIVATE)
        .getString("device_id-$scopeKey", null)
        ?: return@runCatching null
    val parsed = java.util.UUID.fromString(raw)
    parsed.takeIf { it != java.util.UUID(0, 0) && it.toString() == raw }?.toString()
}.getOrNull()

/** Maps the actual local terminal background palette to the E04 dark/light scheme. */
internal fun tailFirstTerminalThemeScheme(preferences: TerminalDisplayPreferences): Int {
    val background = preferences.normalized.backgroundArgb
    val red = (background ushr 16) and 0xff
    val green = (background ushr 8) and 0xff
    val blue = background and 0xff
    val luminance = 0.2126 * red + 0.7152 * green + 0.0722 * blue
    return if (luminance < 128.0) 1 else 2
}
/**
 * Focus ownership is committed asynchronously by ViewRootImpl. Calling
 * showSoftInput in the same stack as requestFocus can therefore be rejected as
 * "view is not served" after a detached transcript overlay closes. Post the
 * request through the UI queue and use both modern insets and compatibility
 * IME paths; the short retries are idempotent and remain debug-E2E-only.
 */
internal fun requestTailFirstTerminalIme(view: View) {
    view.isFocusable = true
    view.isFocusableInTouchMode = true
    view.requestFocus()
    val inputMethod = view.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
        as? InputMethodManager
    listOf(0L, 100L, 300L).forEach { delayMillis ->
        view.postDelayed(
            {
                if (!view.isAttachedToWindow) return@postDelayed
                if (!view.hasFocus()) view.requestFocus()
                ViewCompat.getWindowInsetsController(view)?.show(WindowInsetsCompat.Type.ime())
                inputMethod?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
            },
            delayMillis,
        )
    }
}
