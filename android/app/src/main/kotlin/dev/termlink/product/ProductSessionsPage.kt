package dev.termlink.product

import android.util.Log
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.window.PopupProperties
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.termlink.model.PcSummary
import dev.termlink.model.SessionState
import dev.termlink.harness.R
import dev.termlink.harness.BuildConfig
import dev.termlink.model.SessionSummary
import dev.termlink.session.RemoteSessionState
import dev.termlink.terminal.api.TerminalSize
import dev.termlink.terminal.api.TerminalTranscriptPageV1
import dev.termlink.terminal.api.TerminalViewportMetrics
import dev.termlink.terminal.api.TerminalViewportEngine
import dev.termlink.terminal.nativecore.NativeTranscriptViewport
import dev.termlink.terminal.nativecore.NativeFrozenHistoryViewport
import dev.termlink.terminal.nativecore.NativeTerminalEngine
import java.util.Locale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt
import kotlinx.serialization.json.put
import kotlin.coroutines.resume

internal fun terminalTestTag(sessionId: java.util.UUID): String = "terminal:$sessionId"
internal fun terminalDockTestTag(sessionId: java.util.UUID): String = "terminal-dock:$sessionId"
internal fun terminalCommandTestTag(action: String): String = "terminal-command:$action"
internal fun transcriptOverlayTestTag(sessionId: java.util.UUID): String = "history-overlay:$sessionId"
internal fun transcriptViewportTestTag(sessionId: java.util.UUID): String = "history-viewport:$sessionId"
internal fun transcriptLoadingTestTag(sessionId: java.util.UUID): String = "history-loading:$sessionId"
internal fun transcriptRetryTestTag(sessionId: java.util.UUID): String = "history-retry:$sessionId"
internal fun transcriptReturnLiveTestTag(sessionId: java.util.UUID): String = "history-return-live:$sessionId"

internal fun shouldShowTranscriptOverlay(
    overlayRequested: Boolean,
    state: TranscriptViewportState?,
): Boolean = overlayRequested || state?.let {
    it.loading || it.error != null || it.pages.isNotEmpty()
} == true

/** A completed empty selector must reveal the live renderer instead of leaving a black overlay. */
internal fun shouldDismissEmptyTranscriptOverlay(state: TranscriptViewportState?): Boolean =
    state != null && !state.loading && state.error == null && state.pages.isEmpty() && !state.hasMoreBefore

internal data class TerminalInputResumeEffect(
    val resumeViewportAfterLocalInput: Boolean,
    val closeDetachedOverlay: Boolean,
)

/**
 * A rejected input must leave both live and detached history viewports exactly
 * where the user put them. Once input is accepted, the live renderer resumes
 * cursor following and an actually visible detached history projection closes.
 */
internal fun terminalInputResumeEffect(
    accepted: Boolean,
    detachedOverlayActive: Boolean,
): TerminalInputResumeEffect = TerminalInputResumeEffect(
    resumeViewportAfterLocalInput = accepted,
    closeDetachedOverlay = accepted && detachedOverlayActive,
)

/** Runs the completion hook only after the transport-facing operation returns successfully. */
internal suspend fun dispatchAcceptedTerminalInput(
    operation: suspend () -> Unit,
    onAccepted: () -> Unit,
) {
    operation()
    onAccepted()
}

/**
 * Product-level bridge for accepted input paths which deliberately bypass the
 * terminal engine (currently confirmed command submission). Registrations are
 * tokenized so an old AndroidView disposal cannot unregister its replacement.
 */
internal class TerminalInputResumeRegistry {
    private data class Entry(val token: Long, val resume: () -> Unit)

    private val entries = mutableMapOf<java.util.UUID, Entry>()
    private var nextToken = 0L

    fun register(sessionId: java.util.UUID, resume: () -> Unit): AutoCloseable {
        val token = synchronized(entries) {
            check(nextToken < Long.MAX_VALUE) { "Terminal input resume registration exhausted" }
            (++nextToken).also { entries[sessionId] = Entry(it, resume) }
        }
        return AutoCloseable {
            synchronized(entries) {
                if (entries[sessionId]?.token == token) entries.remove(sessionId)
            }
        }
    }

    fun resume(sessionId: java.util.UUID): Boolean {
        val callback = synchronized(entries) { entries[sessionId]?.resume } ?: return false
        callback()
        return true
    }
}

internal fun canRequestOlderTranscript(
    state: TranscriptViewportState?,
    localLoadingGuard: Boolean,
    rendererFailed: Boolean = false,
): Boolean = state != null && state.hasMoreBefore && !state.loading && !localLoadingGuard && !rendererFailed

internal enum class TranscriptRetryAction {
    REAPPLY_CURRENT_WINDOW,
    LOAD_OLDER_PAGE,
    NONE,
}

/** Renderer retries are local and must never consume the authenticated history cursor. */
internal fun transcriptRetryAction(
    state: TranscriptViewportState?,
    rendererFailed: Boolean,
    localLoadingGuard: Boolean,
): TranscriptRetryAction = when {
    rendererFailed && !state?.pages.isNullOrEmpty() -> TranscriptRetryAction.REAPPLY_CURRENT_WINDOW
    canRequestOlderTranscript(state, localLoadingGuard) -> TranscriptRetryAction.LOAD_OLDER_PAGE
    else -> TranscriptRetryAction.NONE
}

internal fun dispatchTranscriptRetry(
    action: TranscriptRetryAction,
    reapplyCurrentWindow: () -> Unit,
    loadOlderPage: () -> Unit,
) {
    when (action) {
        TranscriptRetryAction.REAPPLY_CURRENT_WINDOW -> reapplyCurrentWindow()
        TranscriptRetryAction.LOAD_OLDER_PAGE -> loadOlderPage()
        TranscriptRetryAction.NONE -> Unit
    }
}

/** Converts malformed/depth-exhausted renderer projections into durable UI state for this frame. */
internal fun applyTranscriptViewportPagesSafely(
    viewport: NativeTranscriptViewport,
    pages: List<TerminalTranscriptPageV1>,
    authoritativeColumns: Int,
): Exception? = try {
    if (pages.isEmpty()) viewport.clear(authoritativeColumns)
    else viewport.replacePages(pages, authoritativeColumns)
    null
} catch (error: Exception) {
    error
}

internal fun newestNewNonExitedSession(
    sessions: List<SessionSummary>,
    existingSessionIds: Set<java.util.UUID>,
): SessionSummary? = sessions
    .asSequence()
    .filter { it.id !in existingSessionIds && it.online }
    .maxByOrNull(SessionSummary::createdAt)

internal fun displaySessionTitle(session: SessionSummary, runtimeTitle: String?): String =
    runtimeTitle?.takeIf(String::isNotBlank) ?: session.shellType
internal fun isDeviceSessionActive(sessionOnline: Boolean): Boolean = sessionOnline

/** UI-only projection used by the mobile detail surface; unknown paths stay Relay. */
internal fun resolvePcCarrierForSession(
    session: SessionSummary,
    sessionCarrierStates: Map<java.util.UUID, PcCarrierState>,
): PcCarrierState = sessionCarrierStates[session.id] ?: PcCarrierState.RELAY

internal fun isSessionTabOpenable(
    session: SessionSummary?,
    pc: PcSummary? = null,
    hasReadOnlyRenderer: Boolean = false,
): Boolean = when {
    session == null -> false
    pc?.online == false || pc?.remoteRoutingEnabled == false -> false
    session.state == SessionState.RUNNING -> session.online
    else -> false
}

internal enum class SessionDestructiveAction {
    TERMINATE_ONLINE,
    DELETE_OFFLINE_RECORD,
}

internal fun sessionDestructiveAction(sessionOnline: Boolean): SessionDestructiveAction =
    if (isDeviceSessionActive(sessionOnline)) {
    SessionDestructiveAction.TERMINATE_ONLINE
} else {
    SessionDestructiveAction.DELETE_OFFLINE_RECORD
}

@Composable
internal fun SessionsPage(
    onRetryCatalog: () -> Unit,
    catalogRefreshing: Boolean,
    onOpenShellDirectory: (java.util.UUID, String) -> Unit,
    snapshot: ProductSnapshot,
    contentBottomPixels: Int,
    foreground: Boolean,
    foregroundGeneration: Long,
    wide: Boolean,
    selectedSessionId: String?,
    openedSessionIds: List<String>,
    onSessionSelected: (java.util.UUID) -> Unit,
    onCloseSessionTab: (java.util.UUID) -> Unit,
    onStopSessionRequested: (java.util.UUID) -> Unit,
    onDeleteSessionRequested: (java.util.UUID) -> Unit,
    onOpenSession: suspend (java.util.UUID) -> Unit,
    onReleaseControl: (java.util.UUID) -> Unit,
    onRequestNetworkCheck: (java.util.UUID, DirectNetworkCheckKind) -> Unit,
    onResizeSessionWindow: suspend (java.util.UUID, TerminalViewportMetrics?) -> TerminalSize,
    directRoutingPolicy: DirectRoutingPolicy,
    onLoadTranscript: (java.util.UUID) -> Unit,
    onClearTranscript: (java.util.UUID) -> Unit,
    onBeginFrozenHistory: (java.util.UUID) -> Unit,
    onLoadFrozenHistory: (java.util.UUID) -> Unit,
    onReleaseFrozenHistory: (java.util.UUID) -> Unit,
    frozenHistorySupport: (java.util.UUID) -> Boolean?,
    terminalEngine: (java.util.UUID) -> TerminalViewportEngine?,
    onTerminalAction: (java.util.UUID, TerminalAction) -> Unit,
    onTerminalCustomShortcut: (java.util.UUID, TerminalCustomShortcut) -> Unit,
    onPasteRequested: (java.util.UUID) -> Unit,
    terminalInputResumeRegistry: TerminalInputResumeRegistry,
    terminalPreferences: TerminalDisplayPreferences,
    shortcutPreferences: TerminalShortcutPreferences,
    onShortcutPreferencesChanged: ((TerminalShortcutPreferences) -> Unit)? = null,
    modifier: Modifier,
) {
    val sessionOpenScope = rememberCoroutineScope()
    var shortcutManagerOpen by remember { mutableStateOf(false) }
    if (onShortcutPreferencesChanged != null) {
        TerminalShortcutManagerHost(
            open = shortcutManagerOpen,
            preferences = shortcutPreferences,
            onPreferencesChanged = onShortcutPreferencesChanged,
            onDismiss = { shortcutManagerOpen = false },
        )
    }
    val onManageShortcuts: (() -> Unit)? = onShortcutPreferencesChanged?.let { { shortcutManagerOpen = true } }
    val requestedSelectedId = selectedSessionId?.let { value ->
        runCatching { java.util.UUID.fromString(value) }.getOrNull()
    }
    val opened = openedSessionIds.toHashSet()
    val openedSessions = snapshot.sessions.filter {
        it.id.toString() in opened && (it.pcId !in snapshot.pcSessionCatalogErrors ||
            snapshot.pcSessionCatalogErrors[it.pcId] == "TIMEOUT" && terminalEngine(it.id) != null) &&
            snapshot.pcs.any { pc -> pc.id == it.pcId && pc.online }
    }
    val pcsById = snapshot.pcs.associateBy(PcSummary::id)
    val displayStates = openedSessions.associate { session ->
        session.id to resolveSessionDisplayState(session, pcsById[session.pcId],
            snapshot.pcSessionCatalogErrors[session.pcId], snapshot.sessionStates[session.id])
    }
    val readOnlyOpenableSessionIds = openedSessions.asSequence()
        .filter { session ->
            session.id in retainedProtocolDiagnosticSessionIds(snapshot, openedSessionIds) ||
                isSessionTabOpenable(
                session = session,
                pc = pcsById[session.pcId],
                hasReadOnlyRenderer = terminalEngine(session.id) != null,
                )
        }
        .mapTo(hashSetOf(), SessionSummary::id)
    val requestedSelected = openedSessions.firstOrNull { it.id == requestedSelectedId }
    val requestedSelectedEngine = requestedSelected?.let { terminalEngine(it.id) }
    val activeSessions = liveSessionPageSessions(
        sessions = openedSessions,
        selectedId = requestedSelectedId,
        sessionStates = snapshot.sessionStates,
        selectedHasEngine = requestedSelectedEngine != null,
        readOnlyOpenableSessionIds = readOnlyOpenableSessionIds,
    )
    val density = LocalDensity.current
    val contentBottom = contentBottomPixels
    val contentBottomPadding = with(density) { contentBottom.toDp() }
    CompositionLocalProvider(LocalSessionImeAvoidancePixels provides contentBottomPixels) {
    Column(
        // ProductApp owns the one IME/scaffold allocation. SessionsPage only
        // consumes the residual inset which was not already applied outside.
        modifier = modifier.padding(bottom = contentBottomPadding),
        verticalArrangement = Arrangement.Top,
    ) {
        if (activeSessions.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ConnectionBanner(snapshot = snapshot)
                EmptyState(
                    icon = Icons.Filled.Terminal,
                    title = if (snapshot.signedIn) stringResource(R.string.empty_no_sessions) else stringResource(R.string.empty_sign_in_sessions),
                    detail = stringResource(R.string.server_sessions_empty_copy),
                    actionLabel = null,
                    onAction = {},
                )
            }
        } else {
            val selected = activeSessions.firstOrNull { it.id.toString() == selectedSessionId }
                ?: activeSessions.first()
            if (snapshot.pcSessionCatalogErrors[selected.pcId] == "TIMEOUT") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pc_catalog_timeout), modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = onRetryCatalog, enabled = !catalogRefreshing,
                        modifier = Modifier.testTag("session-catalog-retry")) {
                        Text(stringResource(if (catalogRefreshing) R.string.session_catalog_checking else R.string.session_catalog_retry))
                    }
                }
            }
            val selectedEngine = if (selected.id == requestedSelectedId) {
                requestedSelectedEngine
            } else {
                terminalEngine(selected.id)
            }
            val selectedFailure = snapshot.sessionOpenFailures[selected.id]
            val selectedHasEndedDiagnostic = selectedFailure?.protocolDiagnostic != null &&
                (selected.state == SessionState.EXITED ||
                    snapshot.sessionStates[selected.id] is RemoteSessionState.Exited)
            // A host fail-closed session must show only its authenticated
            // diagnostic. Do not render a retired engine's stale buffer and do
            // not let the ended-session effect reopen it.
            val selectedDisplayEngine = selectedEngine.takeUnless { selectedHasEndedDiagnostic }
            val controlRequestKey = if (selected.state != SessionState.RUNNING || selected.pcId in snapshot.pcSessionCatalogErrors) null else {
                sessionControlRequestEffectKey(
                    foreground = foreground,
                    foregroundGeneration = foregroundGeneration,
                    online = selected.online,
                    remoteState = snapshot.sessionStates[selected.id],
                )
            }
            LaunchedEffect(selected.id, controlRequestKey) {
                if (controlRequestKey != null) {
                    onOpenSession(selected.id)
                }
            }
            LaunchedEffect(selected.id, selected.state, selectedDisplayEngine, selectedFailure?.protocolDiagnostic) {
                if (shouldAutoReopenSession(
                        sessionState = selected.state,
                        hasEngine = selectedDisplayEngine != null,
                        hasProtocolDiagnostic = selectedFailure?.protocolDiagnostic != null,
                    )
                ) {
                    onOpenSession(selected.id)
                }
            }
            val unknownPcLabel = stringResource(R.string.unknown_pc)
            fun pcLabel(session: SessionSummary): String =
                snapshot.pcs.firstOrNull { it.id == session.pcId }?.name
                    ?: unknownPcLabel
            fun requestSessionDestructiveAction(session: SessionSummary) {
                when (sessionDestructiveAction(session.online)) {
                    SessionDestructiveAction.TERMINATE_ONLINE -> onStopSessionRequested(session.id)
                    SessionDestructiveAction.DELETE_OFFLINE_RECORD -> onDeleteSessionRequested(session.id)
                }
            }
            if (wide) {
                Row(
                    modifier = Modifier
                        .testTag("product-session-two-pane")
                        .fillMaxWidth()
                        .fillMaxHeight()
                        .weight(1f),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.Top,
                ) {
                    SessionList(
                        sessions = activeSessions,
                        displayStates = displayStates,
                        sessionTitles = snapshot.sessionTitles,
                        selectedId = selected.id,
                        onSessionSelected = onSessionSelected,
                        onCloseSessionTab = onCloseSessionTab,
                        onDestructiveActionRequested = ::requestSessionDestructiveAction,
                        pcLabel = ::pcLabel,
                        modifier = Modifier
                            .widthIn(min = 260.dp, max = 360.dp)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                    )
                    VerticalDivider(
                        modifier = Modifier.fillMaxHeight(),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                    )
                    SessionDetail(
                        onOpenShellDirectory = { path -> onOpenShellDirectory(selected.pcId, path) },
                        session = selected,
                        displayState = displayStates.getValue(selected.id),
                        displayTitle = displaySessionTitle(selected, snapshot.sessionTitles[selected.id]),
                        pcLabel = pcLabel(selected),
                        carrier = snapshot.carrierForSession(selected),
                        sessionOnline = selected.online,
                        hostOnline = snapshot.pcs.any { it.id == selected.pcId && it.online },
                        directRoutingPolicy = directRoutingPolicy,
                        networkCheckState = snapshot.directNetworkChecks[selected.pcId],
                        onRequestControl = { sessionOpenScope.launch { onOpenSession(selected.id) } },
                        onReleaseControl = { onReleaseControl(selected.id) },
                        onRequestNetworkCheck = { kind -> onRequestNetworkCheck(selected.id, kind) },
                        onResizeSessionWindow = onResizeSessionWindow,
                        onTerminalAction = onTerminalAction,
                        onTerminalCustomShortcut = onTerminalCustomShortcut,
                        onPasteRequested = onPasteRequested,
                        terminalInputResumeRegistry = terminalInputResumeRegistry,
                        transcriptState = snapshot.transcriptViewports[selected.id],
                        frozenState = snapshot.frozenHistoryViewports[selected.id],
                        frozenHostSupport = frozenHistorySupport(selected.id),
                        liveAcknowledgement = snapshot.liveAcknowledgements[selected.id],
                        bootstrapSource = snapshot.bootstrapSources[selected.id],
                        sessionOpenFailure = snapshot.sessionOpenFailures[selected.id],
                        onLoadTranscript = { onLoadTranscript(selected.id) },
                        onClearTranscript = { onClearTranscript(selected.id) },
                        onBeginFrozenHistory = { onBeginFrozenHistory(selected.id) },
                        onLoadFrozenHistory = { onLoadFrozenHistory(selected.id) },
                        onReleaseFrozenHistory = { onReleaseFrozenHistory(selected.id) },
                        onRetryOpen = {
                            sessionOpenScope.launch { onOpenSession(selected.id) }
                        },
                        terminalPreferences = terminalPreferences,
                        shortcutPreferences = shortcutPreferences,
                        onManageShortcuts = onManageShortcuts,
                        remoteState = selected.resolveDisplayedRemoteState(snapshot.sessionStates[selected.id]),
                        engine = selectedDisplayEngine,
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(1f),
                    )
                }
            } else {
                MobileSessionContent(
                    onOpenShellDirectory = onOpenShellDirectory,
                    sessions = activeSessions,
                    displayStates = displayStates,
                    sessionTitles = snapshot.sessionTitles,
                    selectedId = selected.id,
                    onSessionSelected = onSessionSelected,
                    onCloseSessionTab = onCloseSessionTab,
                    onDestructiveActionRequested = ::requestSessionDestructiveAction,
                    pcLabel = ::pcLabel,
                    selectedEngine = selectedDisplayEngine,
                    hostOnline = snapshot.pcs.any { it.id == selected.pcId && it.online },
                    sessionStates = snapshot.sessionStates,
                    sessionCarrierStates = snapshot.sessionCarrierStates,
                    onTerminalAction = onTerminalAction,
                    onTerminalCustomShortcut = onTerminalCustomShortcut,
                    onPasteRequested = onPasteRequested,
                    terminalInputResumeRegistry = terminalInputResumeRegistry,
                    transcriptViewports = snapshot.transcriptViewports,
                    frozenHistoryViewports = snapshot.frozenHistoryViewports,
                    frozenHistorySupport = frozenHistorySupport,
                    liveAcknowledgements = snapshot.liveAcknowledgements,
                    bootstrapSources = snapshot.bootstrapSources,
                    sessionOpenFailures = snapshot.sessionOpenFailures,
                    onLoadTranscript = onLoadTranscript,
                    onClearTranscript = onClearTranscript,
                    onBeginFrozenHistory = onBeginFrozenHistory,
                    onLoadFrozenHistory = onLoadFrozenHistory,
                    onReleaseFrozenHistory = onReleaseFrozenHistory,
                    onRetryOpen = { sessionId ->
                        sessionOpenScope.launch { onOpenSession(sessionId) }
                    },
                    directRoutingPolicy = directRoutingPolicy,
                    networkCheckStates = snapshot.directNetworkChecks,
                    onRequestControl = { sessionId ->
                        sessionOpenScope.launch { onOpenSession(sessionId) }
                    },
                    onReleaseControl = onReleaseControl,
                    onRequestNetworkCheck = onRequestNetworkCheck,
                    onResizeSessionWindow = onResizeSessionWindow,
                    terminalPreferences = terminalPreferences,
                    shortcutPreferences = shortcutPreferences,
                    onManageShortcuts = onManageShortcuts,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    }
}

@Composable
private fun MobileSessionContent(
    onOpenShellDirectory: (java.util.UUID, String) -> Unit,
    sessions: List<SessionSummary>,
    displayStates: Map<java.util.UUID, SessionDisplayState>,
    sessionTitles: Map<java.util.UUID, String>,
    selectedId: java.util.UUID,
    onSessionSelected: (java.util.UUID) -> Unit,
    onCloseSessionTab: (java.util.UUID) -> Unit,
    onDestructiveActionRequested: (SessionSummary) -> Unit,
    pcLabel: (SessionSummary) -> String,
    selectedEngine: TerminalViewportEngine?,
    hostOnline: Boolean,
    sessionStates: Map<java.util.UUID, RemoteSessionState>,
    sessionCarrierStates: Map<java.util.UUID, PcCarrierState>,
    onTerminalAction: (java.util.UUID, TerminalAction) -> Unit,
    onTerminalCustomShortcut: (java.util.UUID, TerminalCustomShortcut) -> Unit,
    onPasteRequested: (java.util.UUID) -> Unit,
    terminalInputResumeRegistry: TerminalInputResumeRegistry,
    transcriptViewports: Map<java.util.UUID, TranscriptViewportState>,
    frozenHistoryViewports: Map<java.util.UUID, FrozenHistoryViewportState>,
    frozenHistorySupport: (java.util.UUID) -> Boolean?,
    liveAcknowledgements: Map<java.util.UUID, ULong>,
    bootstrapSources: Map<java.util.UUID, ProductBootstrapSource>,
    sessionOpenFailures: Map<java.util.UUID, SessionOpenFailure>,
    onLoadTranscript: (java.util.UUID) -> Unit,
    onClearTranscript: (java.util.UUID) -> Unit,
    onBeginFrozenHistory: (java.util.UUID) -> Unit,
    onLoadFrozenHistory: (java.util.UUID) -> Unit,
    onReleaseFrozenHistory: (java.util.UUID) -> Unit,
    onRetryOpen: (java.util.UUID) -> Unit,
    directRoutingPolicy: DirectRoutingPolicy,
    networkCheckStates: Map<java.util.UUID, DirectNetworkCheckState>,
    onRequestControl: (java.util.UUID) -> Unit,
    onReleaseControl: (java.util.UUID) -> Unit,
    onRequestNetworkCheck: (java.util.UUID, DirectNetworkCheckKind) -> Unit,
    onResizeSessionWindow: suspend (java.util.UUID, TerminalViewportMetrics?) -> TerminalSize,
    terminalPreferences: TerminalDisplayPreferences,
    shortcutPreferences: TerminalShortcutPreferences,
    onManageShortcuts: (() -> Unit)? = null,
    modifier: Modifier,
) {
    val session = sessions.firstOrNull { it.id == selectedId } ?: sessions.first()
    val selectedIndex = mobileSessionSelectionIndex(sessions, session.id)
    val selectorState = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
    LaunchedEffect(session.id, sessions.map(SessionSummary::id)) {
        selectorState.animateScrollToItem(selectedIndex)
    }
    Column(modifier = modifier.fillMaxSize()) {
        LazyRow(
            state = selectorState,
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clipToBounds()
                .testTag(MOBILE_SESSION_SELECTOR_TEST_TAG),
            contentPadding = PaddingValues(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(sessions, key = { it.id }) { candidate ->
                MobileSessionTab(
                    session = candidate,
                    selected = candidate.id == session.id,
                    label = pcLabel(candidate) + " · " + displaySessionTitle(candidate, sessionTitles[candidate.id]),
                    onClick = { onSessionSelected(candidate.id) },
                    onClose = { onCloseSessionTab(candidate.id) },
                    onDestructiveAction = { onDestructiveActionRequested(candidate) },
                )
            }
        }
        SessionDetail(
            onOpenShellDirectory = { path -> onOpenShellDirectory(session.pcId, path) },
            session = session,
            displayState = displayStates.getValue(session.id),
            displayTitle = displaySessionTitle(session, sessionTitles[session.id]),
            pcLabel = pcLabel(session),
            carrier = resolvePcCarrierForSession(
                session = session,
                sessionCarrierStates = sessionCarrierStates,
            ),
            sessionOnline = session.online,
            hostOnline = hostOnline,
            directRoutingPolicy = directRoutingPolicy,
            networkCheckState = networkCheckStates[session.pcId],
            onRequestControl = { onRequestControl(session.id) },
            onReleaseControl = { onReleaseControl(session.id) },
            onRequestNetworkCheck = { kind -> onRequestNetworkCheck(session.id, kind) },
            onResizeSessionWindow = onResizeSessionWindow,
            onTerminalAction = onTerminalAction,
            onTerminalCustomShortcut = onTerminalCustomShortcut,
            onPasteRequested = onPasteRequested,
            terminalInputResumeRegistry = terminalInputResumeRegistry,
            transcriptState = transcriptViewports[session.id],
            frozenState = frozenHistoryViewports[session.id],
            frozenHostSupport = frozenHistorySupport(session.id),
            liveAcknowledgement = liveAcknowledgements[session.id],
            bootstrapSource = bootstrapSources[session.id],
            sessionOpenFailure = sessionOpenFailures[session.id],
            onLoadTranscript = { onLoadTranscript(session.id) },
            onClearTranscript = { onClearTranscript(session.id) },
            onBeginFrozenHistory = { onBeginFrozenHistory(session.id) },
            onLoadFrozenHistory = { onLoadFrozenHistory(session.id) },
            onReleaseFrozenHistory = { onReleaseFrozenHistory(session.id) },
            onRetryOpen = { onRetryOpen(session.id) },
            remoteState = session.resolveDisplayedRemoteState(sessionStates[session.id]),
            engine = selectedEngine,
            terminalPreferences = terminalPreferences,
            shortcutPreferences = shortcutPreferences,
            onManageShortcuts = onManageShortcuts,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MobileSessionTab(
    session: SessionSummary,
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    onClose: () -> Unit,
    onDestructiveAction: () -> Unit,
) {
    var actionMenuExpanded by remember(session.id) { mutableStateOf(false) }
    val destructiveAction = sessionDestructiveAction(session.online)
    val destructiveActionLabel = destructiveAction.localizedActionLabel()
    Box(
        modifier = Modifier
            .widthIn(min = 140.dp, max = 260.dp)
            .testTag(mobileSessionTabTestTag(session.id)),
    ) {
        Surface(
            modifier = Modifier.height(32.dp),
            shape = RoundedCornerShape(8.dp),
            color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            contentColor = if (selected) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .height(32.dp)
                        .widthIn(min = 108.dp, max = 228.dp)
                        .combinedClickable(
                            onClick = onClick,
                            onLongClick = { actionMenuExpanded = true },
                            onLongClickLabel = destructiveActionLabel,
                        )
                        .padding(start = 10.dp, end = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag(mobileSessionCloseTestTag(session.id)),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.action_close_session_tab),
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        SessionDestructiveActionMenu(
            expanded = actionMenuExpanded,
            action = destructiveAction,
            onDismissRequest = { actionMenuExpanded = false },
            onAction = {
                actionMenuExpanded = false
                onDestructiveAction()
            },
            modifier = Modifier.testTag(mobileSessionActionTestTag(session.id)),
        )
    }
}

@Composable
private fun SessionDestructiveAction.localizedActionLabel(): String = when (this) {
    SessionDestructiveAction.TERMINATE_ONLINE -> stringResource(R.string.action_terminate_session)
    SessionDestructiveAction.DELETE_OFFLINE_RECORD -> stringResource(R.string.action_delete_session)
}

internal fun SessionDestructiveAction.icon(): ImageVector = when (this) {
    SessionDestructiveAction.TERMINATE_ONLINE -> Icons.Filled.Stop
    SessionDestructiveAction.DELETE_OFFLINE_RECORD -> Icons.Filled.DeleteForever
}

@Composable
private fun SessionDestructiveActionMenu(
    expanded: Boolean,
    action: SessionDestructiveAction,
    onDismissRequest: () -> Unit,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
    ) {
        DropdownMenuItem(
            text = {
                Text(
                    action.localizedActionLabel(),
                    color = MaterialTheme.colorScheme.error,
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = action.icon(),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            onClick = onAction,
        )
    }
}

internal const val MOBILE_SESSION_SWIPE_ENABLED = false
internal const val MOBILE_SESSION_SELECTOR_TEST_TAG = "mobile-session-selector"
internal const val ANDROID_VIEW_DRIVEN_TERMINAL_RESIZE_ENABLED = false

internal fun mobileSessionTabTestTag(sessionId: java.util.UUID): String =
    "mobile-session-tab:$sessionId"

internal fun mobileSessionCloseTestTag(sessionId: java.util.UUID): String =
    "mobile-session-close:$sessionId"

internal fun mobileSessionActionTestTag(sessionId: java.util.UUID): String =
    "mobile-session-action:$sessionId"

/**
 * A wide session layout is useful only while it leaves enough vertical space
 * for the authoritative Windows grid. Landscape phones and an open IME use
 * the single-column session surface while the app navigation rail stays put.
 */
internal fun useWideSessionLayout(widthDp: Int, heightDp: Int, imeVisible: Boolean): Boolean =
    widthDp >= 700 && heightDp >= 520 && !imeVisible

internal fun mobileSessionSelectionIndex(
    sessions: List<SessionSummary>,
    selectedId: java.util.UUID,
): Int = sessions.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)

/**
 * A cached renderer cannot keep an offline Windows session visible.
 */
internal fun liveSessionPageSessions(
    sessions: List<SessionSummary>,
    selectedId: java.util.UUID?,
    sessionStates: Map<java.util.UUID, RemoteSessionState>,
    selectedHasEngine: Boolean,
    readOnlyOpenableSessionIds: Set<java.util.UUID> = emptySet(),
): List<SessionSummary> = sessions.filter { session ->
    val remoteState = sessionStates[session.id]
    val explicitlyExited = session.state == SessionState.EXITED || remoteState is RemoteSessionState.Exited
    if (explicitlyExited) {
        session.id in readOnlyOpenableSessionIds
    } else {
        session.online || session.id in readOnlyOpenableSessionIds
    }
}

/** Catalog rows with parsed TL-DIAG evidence are eligible for one error card. */
internal fun catalogProtocolDiagnosticSessionIds(
    snapshot: ProductSnapshot,
): Set<java.util.UUID> {
    val catalogIds = snapshot.sessions.mapTo(hashSetOf(), SessionSummary::id)
    return snapshot.sessionOpenFailures.asSequence()
        .filter { (sessionId, failure) ->
            sessionId in catalogIds && failure.protocolDiagnostic != null
        }
        .map { it.key }
        .toSet()
}

/**
 * Keeps only currently opened catalog rows that carry validated protocol
 * evidence. The renderer is intentionally not part of this projection: host
 * fail-closed sessions have already retired it, and the UI should show the
 * diagnostic card over an empty surface rather than resurrecting old output.
 */
internal fun retainedProtocolDiagnosticSessionIds(
    snapshot: ProductSnapshot,
    openedSessionIds: List<String>,
): Set<java.util.UUID> {
    val opened = openedSessionIds.mapNotNull { value ->
        runCatching { java.util.UUID.fromString(value) }.getOrNull()
    }.toSet()
    return catalogProtocolDiagnosticSessionIds(snapshot).intersect(opened)
}

internal fun shouldAutoReopenSession(
    sessionState: SessionState,
    hasEngine: Boolean,
    hasProtocolDiagnostic: Boolean,
): Boolean = sessionState != SessionState.RUNNING && !hasEngine && !hasProtocolDiagnostic

internal data class SessionImeAvoidance(
    val scaffoldBottom: Int,
    val contentBottom: Int,
)

internal fun sessionImeAvoidance(imeBottom: Int, scaffoldBottom: Int): SessionImeAvoidance {
    require(imeBottom >= 0 && scaffoldBottom >= 0)
    return SessionImeAvoidance(
        scaffoldBottom = scaffoldBottom,
        contentBottom = (imeBottom - scaffoldBottom).coerceAtLeast(0),
    )
}

@Composable
private fun SessionList(
    sessions: List<SessionSummary>,
    displayStates: Map<java.util.UUID, SessionDisplayState>,
    sessionTitles: Map<java.util.UUID, String>,
    selectedId: java.util.UUID,
    onSessionSelected: (java.util.UUID) -> Unit,
    onCloseSessionTab: (java.util.UUID) -> Unit,
    onDestructiveActionRequested: (SessionSummary) -> Unit,
    pcLabel: (SessionSummary) -> String,
    modifier: Modifier,
) {
    Surface(
        modifier = modifier.clipToBounds(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column {
            Text(
                stringResource(R.string.sessions_all),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                style = MaterialTheme.typography.titleSmall,
            )
            sessions.forEachIndexed { index, session ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                SessionListRow(
                    session = session,
                    displayState = displayStates.getValue(session.id),
                    displayTitle = displaySessionTitle(session, sessionTitles[session.id]),
                    selected = session.id == selectedId,
                    pcLabel = pcLabel(session),
                    onClick = { onSessionSelected(session.id) },
                    onClose = { onCloseSessionTab(session.id) },
                    onDestructiveAction = { onDestructiveActionRequested(session) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionListRow(
    session: SessionSummary,
    displayState: SessionDisplayState,
    displayTitle: String,
    selected: Boolean,
    pcLabel: String,
    onClick: () -> Unit,
    onClose: () -> Unit,
    onDestructiveAction: () -> Unit,
) {
    var actionMenuExpanded by remember(session.id) { mutableStateOf(false) }
    val destructiveAction = sessionDestructiveAction(session.online)
    val destructiveActionLabel = destructiveAction.localizedActionLabel()
    val stateColor = displayState.statusColor()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .combinedClickable(
                        onClick = onClick,
                        onLongClick = { actionMenuExpanded = true },
                        onLongClickLabel = destructiveActionLabel,
                    )
                    .padding(start = 14.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Filled.Terminal, contentDescription = stringResource(R.string.terminal_session_accessibility), tint = stateColor)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(displayTitle, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        stringResource(
                            R.string.session_summary,
                            pcLabel,
                            displayState.localizedLabel(),
                            session.columns,
                            session.rows,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.action_close_session_tab),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Box(modifier = Modifier.align(Alignment.TopEnd)) {
            SessionDestructiveActionMenu(
                expanded = actionMenuExpanded,
                action = destructiveAction,
                onDismissRequest = { actionMenuExpanded = false },
                onAction = {
                    actionMenuExpanded = false
                    onDestructiveAction()
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionDetail(
    onOpenShellDirectory: (String) -> Unit,
    session: SessionSummary,
    displayState: SessionDisplayState,
    displayTitle: String,
    pcLabel: String,
    carrier: PcCarrierState,
    sessionOnline: Boolean,
    hostOnline: Boolean,
    directRoutingPolicy: DirectRoutingPolicy,
    networkCheckState: DirectNetworkCheckState?,
    onRequestControl: () -> Unit,
    onReleaseControl: () -> Unit,
    onRequestNetworkCheck: (DirectNetworkCheckKind) -> Unit,
    onResizeSessionWindow: suspend (java.util.UUID, TerminalViewportMetrics?) -> TerminalSize,
    onTerminalAction: (java.util.UUID, TerminalAction) -> Unit,
    onTerminalCustomShortcut: (java.util.UUID, TerminalCustomShortcut) -> Unit,
    onPasteRequested: (java.util.UUID) -> Unit,
    terminalInputResumeRegistry: TerminalInputResumeRegistry,
    transcriptState: TranscriptViewportState?,
    frozenState: FrozenHistoryViewportState?,
    frozenHostSupport: Boolean?,
    liveAcknowledgement: ULong?,
    bootstrapSource: ProductBootstrapSource?,
    sessionOpenFailure: SessionOpenFailure?,
    onLoadTranscript: () -> Unit,
    onClearTranscript: () -> Unit,
    onBeginFrozenHistory: () -> Unit,
    onLoadFrozenHistory: () -> Unit,
    onReleaseFrozenHistory: () -> Unit,
    onRetryOpen: () -> Unit,
    remoteState: RemoteSessionState?,
    engine: TerminalViewportEngine?,
    terminalPreferences: TerminalDisplayPreferences,
    shortcutPreferences: TerminalShortcutPreferences,
    onManageShortcuts: (() -> Unit)? = null,
    modifier: Modifier,
) {
    val context = LocalContext.current
    var touchMouseEnabled by remember(session.id) { mutableStateOf(loadTouchMouseEnabled(context, session.id)) }
    val wheelOnLeft by rememberWheelOnLeft(context)
    val autoFitPhoneWindow by rememberAutoFitPhoneWindow(context)
    val imeAvoidancePixels = LocalSessionImeAvoidancePixels.current
    val isControlling = sessionOnline && remoteState is RemoteSessionState.Controlling && frozenState == null
    var lastAutoFitAttemptKey by remember(session.id) { mutableStateOf<Any?>(null) }
    val latestOnResize = rememberUpdatedState(onResizeSessionWindow)
    val latestImeAvoidance = rememberUpdatedState(imeAvoidancePixels)
    LaunchedEffect(session.id, autoFitPhoneWindow, isControlling, engine) {
        if (!autoFitPhoneWindow || !isControlling || engine == null) {
            if (!isControlling) lastAutoFitAttemptKey = null
            return@LaunchedEffect
        }
        val attemptKey = Pair(session.id, engine)
        if (lastAutoFitAttemptKey == attemptKey) return@LaunchedEffect
        var measured: TerminalViewportMetrics? = null
        repeat(8) {
            androidx.compose.runtime.withFrameNanos { }
            measured = viewportWithKeyboardHidden(engine.measuredViewport(), latestImeAvoidance.value)
            if (measured != null) return@repeat
            delay(40L)
        }
        val target = measured ?: return@LaunchedEffect
        lastAutoFitAttemptKey = attemptKey
        val currentSize = runCatching { engine.currentSize() }.getOrNull()
        if (!shouldAutoFitTerminalWindow(autoFitPhoneWindow, controlling = true, currentSize = currentSize, target = target)) {
            return@LaunchedEffect
        }
        try {
            latestOnResize.value(session.id, target)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            // Silent degradation when host does not support resize or lease changed; manual menu item reports details.
        }
    }
    SideEffect { engine?.setTouchMouseEnabled(touchMouseEnabled) }
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Top,
        ) {
            val statusLabel = if (displayState == SessionDisplayState.RUNNING_CONNECTED) {
                remoteState.localizedTerminalStatus()
            } else displayState.localizedLabel()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatusDot(
                        color = displayState.statusColor(),
                        contentDescription = statusLabel,
                    )
                    Text(
                        "$pcLabel · $displayTitle",
                        modifier = Modifier
                            .weight(1f)
                            .basicMarquee(),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        softWrap = false,
                    )
                    SessionConnectionStatusMenu(
                        onOpenShellDirectory = onOpenShellDirectory,
                        onPrepareShellCommand = {
                            terminalInputResumeRegistry.resume(session.id)
                            onClearTranscript()
                            if (frozenState != null) onReleaseFrozenHistory()
                        },
                        sessionId = session.id,
                        engine = engine,
                        touchMouseEnabled = touchMouseEnabled,
                        onTouchMouseChanged = {
                            touchMouseEnabled = it
                            saveTouchMouseEnabled(context, session.id, it)
                        },
                        wheelOnLeft = wheelOnLeft,
                        onWheelSideChanged = { saveWheelOnLeft(context, it) },
                        autoFitPhoneWindow = autoFitPhoneWindow,
                        onAutoFitPhoneWindowChanged = { saveAutoFitPhoneWindow(context, it) },
                        statusLabel = statusLabel,
                        catalogConfirmed = displayState == SessionDisplayState.RUNNING_CONNECTED,
                        remoteState = remoteState,
                        sessionOnline = sessionOnline,
                        carrier = carrier,
                        directRoutingPolicy = directRoutingPolicy,
                        networkCheckState = networkCheckState,
                        onRequestControl = onRequestControl,
                        onReleaseControl = onReleaseControl,
                        onRequestNetworkCheck = onRequestNetworkCheck,
                        onResizeSessionWindow = onResizeSessionWindow,
                        frozenAvailable = shouldOfferFrozenHistory(
                            hostOnline, transcriptState != null,
                            (engine as? NativeTerminalEngine)?.graphicsProfile == true, frozenHostSupport),
                        frozenAvailabilityPending = frozenHostSupport == null,
                        frozenActive = frozenState != null,
                        onBeginFrozenHistory = onBeginFrozenHistory,
                        onReleaseFrozenHistory = onReleaseFrozenHistory,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                if (engine == null && sessionOpenFailure == null) {
                    SessionRestorePlaceholder(
                        sessionId = session.id,
                        hostOnline = hostOnline,
                        onRetry = onRetryOpen,
                        modifier = Modifier.align(Alignment.Center),
                    )
                } else TerminalSurface(
                    session = session,
                    engine = engine,
                    sessionOnline = sessionOnline,
                    touchMouseEnabled = touchMouseEnabled,
                    wheelOnLeft = wheelOnLeft,
                    remoteState = remoteState,
                    terminalPreferences = terminalPreferences,
                    shortcutPreferences = shortcutPreferences,
                    onManageShortcuts = onManageShortcuts,
                    onTerminalAction = { onTerminalAction(session.id, it) },
                    onTerminalCustomShortcut = { onTerminalCustomShortcut(session.id, it) },
                    onPasteRequested = { onPasteRequested(session.id) },
                    terminalInputResumeRegistry = terminalInputResumeRegistry,
                    transcriptState = transcriptState,
                    frozenState = frozenState,
                    liveAcknowledgement = liveAcknowledgement,
                    bootstrapSource = bootstrapSource,
                    onLoadTranscript = onLoadTranscript,
                    onClearTranscript = onClearTranscript,
                    onBeginFrozenHistory = onBeginFrozenHistory,
                    onLoadFrozenHistory = onLoadFrozenHistory,
                    onReleaseFrozenHistory = onReleaseFrozenHistory,
                    modifier = Modifier.fillMaxSize(),
                )
                sessionOpenFailure?.let { failure ->
                    SessionOpenFailureCard(
                        failure = failure,
                        onRetry = onRetryOpen,
                        testTag = "session-open-retry:${session.id}",
                    )
                }
            }
        }
    }
}

internal fun shouldOfferFrozenHistory(
    hostOnline: Boolean,
    hasAuthenticatedSnapshot: Boolean,
    graphicsProfile: Boolean,
    hostSupport: Boolean?,
): Boolean = hostOnline && hasAuthenticatedSnapshot && graphicsProfile && hostSupport != false

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionConnectionStatusMenu(
    onOpenShellDirectory: (String) -> Unit,
    onPrepareShellCommand: () -> Unit,
    sessionId: java.util.UUID,
    engine: TerminalViewportEngine?,
    touchMouseEnabled: Boolean,
    onTouchMouseChanged: (Boolean) -> Unit,
    wheelOnLeft: Boolean,
    onWheelSideChanged: (Boolean) -> Unit,
    autoFitPhoneWindow: Boolean,
    onAutoFitPhoneWindowChanged: (Boolean) -> Unit,
    statusLabel: String,
    catalogConfirmed: Boolean,
    remoteState: RemoteSessionState?,
    sessionOnline: Boolean,
    carrier: PcCarrierState,
    directRoutingPolicy: DirectRoutingPolicy,
    onRequestControl: () -> Unit,
    onReleaseControl: () -> Unit,
    onRequestNetworkCheck: (DirectNetworkCheckKind) -> Unit,
    onResizeSessionWindow: suspend (java.util.UUID, TerminalViewportMetrics?) -> TerminalSize,
    frozenAvailable: Boolean,
    frozenActive: Boolean,
    frozenAvailabilityPending: Boolean,
    onBeginFrozenHistory: () -> Unit,
    onReleaseFrozenHistory: () -> Unit,
    networkCheckState: DirectNetworkCheckState?,
) {
    var expanded by remember(sessionId) { mutableStateOf(false) }
    var resizeMetrics by remember(sessionId) { mutableStateOf<TerminalViewportMetrics?>(null) }
    val imeAvoidancePixels = LocalSessionImeAvoidancePixels.current
    val configuration = LocalConfiguration.current
    LaunchedEffect(expanded, engine, imeAvoidancePixels, configuration) {
        if (expanded) {
            // Insets are observed in composition; wait until the native View has
            // been laid out with them before compensating its measured height.
            androidx.compose.runtime.withFrameNanos { }
            resizeMetrics = viewportWithKeyboardHidden(engine?.measuredViewport(), imeAvoidancePixels)
        }
    }
    val menuTitle = stringResource(R.string.session_connection_menu_title)
    val canRequestControl = catalogConfirmed && sessionOnline && remoteState is RemoteSessionState.ReadOnly
    val canReleaseControl = remoteState is RemoteSessionState.Controlling
    val mouseReporting = engine?.mouseReporting?.collectAsState()?.value ?: false
    BackHandler(enabled = expanded) { expanded = false }
    val canCheckNetwork = sessionOnline && directRoutingPolicy == DirectRoutingPolicy.AUTO &&
        networkCheckState?.lan != DirectNetworkCheckStatus.CHECKING &&
        networkCheckState?.nat != DirectNetworkCheckStatus.CHECKING
    Box {
        Row(
            modifier = Modifier
                // Keep the original header height; clickable expands the touch target without layout space.
                .clickable(role = Role.Button, onClickLabel = menuTitle) {
                    resizeMetrics = viewportWithKeyboardHidden(engine?.measuredViewport(), imeAvoidancePixels)
                    expanded = true
                }
                .semantics { contentDescription = statusLabel },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            PcCarrierIcon(carrier = carrier)
            TerminalProgressLabel(engine)
            if (touchMouseEnabled && mouseReporting && canReleaseControl) {
                Icon(Icons.Filled.Mouse, contentDescription = stringResource(R.string.session_touch_mouse),
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            properties = PopupProperties(focusable = false),
            modifier = Modifier.width(CloudMenuWidth),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = CloudMenuHorizontalPadding, vertical = 7.dp)
                    .semantics { heading() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "$statusLabel · ${stringResource(carrier.labelResource())}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            CloudMenuDivider()
            if (canRequestControl) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.session_request_control), style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(CloudMenuIconSize)) },
                    contentPadding = CloudMenuItemPadding,
                    modifier = Modifier.height(CloudMenuRowHeight),
                    onClick = { expanded = false; onRequestControl() },
                )
            }
            if (canReleaseControl) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.session_release_control), style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(CloudMenuIconSize)) },
                    contentPadding = CloudMenuItemPadding,
                    modifier = Modifier.height(CloudMenuRowHeight),
                    onClick = { expanded = false; onReleaseControl() },
                )
            }
            ShellIntegrationMenuItems(engine, sessionOnline, onOpenShellDirectory,
                onPrepareCommand = onPrepareShellCommand, onDismissMenu = { expanded = false })
            if (frozenAvailable || frozenActive) {
                DropdownMenuItem(
                    text = { Text(stringResource(when {
                        frozenActive -> R.string.terminal_frozen_history_close
                        frozenAvailabilityPending -> R.string.terminal_frozen_history_check
                        else -> R.string.terminal_frozen_history_open
                    }), style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = { Icon(Icons.Filled.History, contentDescription = null, modifier = Modifier.size(CloudMenuIconSize)) },
                    contentPadding = CloudMenuItemPadding,
                    modifier = Modifier.height(CloudMenuRowHeight),
                    onClick = {
                        expanded = false
                        if (frozenActive) onReleaseFrozenHistory() else onBeginFrozenHistory()
                    },
                )
            }
            TerminalSignalMenuItems()
            SessionInputMenuItems(
                controlling = sessionOnline && canReleaseControl && engine != null,
                mouseReporting = mouseReporting,
                touchMouseEnabled = touchMouseEnabled,
                onTouchMouseChanged = onTouchMouseChanged,
                wheelOnLeft = wheelOnLeft,
                onWheelSideChanged = onWheelSideChanged,
            )
            SessionWindowSizeMenuItems(
                sessionId = sessionId,
                metrics = resizeMetrics,
                enabled = sessionOnline && canReleaseControl,
                autoFitPhoneWindow = autoFitPhoneWindow,
                onAutoFitPhoneWindowChanged = onAutoFitPhoneWindowChanged,
                onResize = onResizeSessionWindow,
            )
            CloudMenuDivider()
            when (directRoutingPolicy) {
                DirectRoutingPolicy.AUTO -> {
                    CloudMenuSectionHeader(stringResource(R.string.session_network_checks_title))
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.session_check_lan), style = MaterialTheme.typography.bodyMedium) },
                        contentPadding = CloudMenuItemPadding,
                        modifier = Modifier.height(CloudMenuRowHeight),
                        leadingIcon = { Icon(Icons.Filled.Wifi, contentDescription = null, modifier = Modifier.size(CloudMenuIconSize)) },
                        trailingIcon = {
                            Text(
                                networkCheckState?.lan.localizedLabel(networkCheckState?.lanReason.orEmpty()),
                                modifier = Modifier.widthIn(max = 104.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        onClick = { onRequestNetworkCheck(DirectNetworkCheckKind.LAN) },
                        enabled = canCheckNetwork,
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.session_check_nat), style = MaterialTheme.typography.bodyMedium) },
                        contentPadding = CloudMenuItemPadding,
                        modifier = Modifier.height(CloudMenuRowHeight),
                        leadingIcon = { Icon(Icons.Filled.Public, contentDescription = null, modifier = Modifier.size(CloudMenuIconSize)) },
                        trailingIcon = {
                            Text(
                                networkCheckState?.nat.localizedLabel(networkCheckState?.natReason.orEmpty()),
                                modifier = Modifier.widthIn(max = 104.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        onClick = { onRequestNetworkCheck(DirectNetworkCheckKind.NAT) },
                        enabled = canCheckNetwork,
                    )
                }
                DirectRoutingPolicy.RELAY_ONLY, DirectRoutingPolicy.UNKNOWN,
                DirectRoutingPolicy.FAILED, DirectRoutingPolicy.UNAVAILABLE -> Text(
                    stringResource(
                        when (directRoutingPolicy) {
                            DirectRoutingPolicy.RELAY_ONLY -> R.string.session_direct_relay_only
                            DirectRoutingPolicy.FAILED -> R.string.session_direct_policy_failed
                            DirectRoutingPolicy.UNAVAILABLE -> R.string.session_direct_unavailable
                            else -> R.string.session_direct_policy_loading
                        },
                    ),
                    modifier = Modifier.padding(horizontal = CloudMenuHorizontalPadding, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun DirectNetworkCheckStatus?.localizedLabel(reason: String = ""): String = stringResource(
    when (this) {
        DirectNetworkCheckStatus.CHECKING -> R.string.session_network_checking
        DirectNetworkCheckStatus.AVAILABLE -> R.string.session_network_available
        DirectNetworkCheckStatus.NOT_ESTABLISHED -> when {
            reason == "DIRECT_CHECK_RETRY_LATER" -> R.string.session_network_retry_later
            "TIMEOUT" in reason -> R.string.session_network_timeout
            "CANDIDATE" in reason -> R.string.session_network_no_path
            "UNSUPPORTED" in reason -> R.string.session_network_unsupported
            "CONFIG" in reason || "TICKET" in reason || "SIGNAL" in reason -> R.string.session_network_negotiation_failed
            "NETWORK" in reason || reason == "RELAY_UNAVAILABLE" -> R.string.session_network_changed
            else -> R.string.session_network_not_established
        }
        DirectNetworkCheckStatus.UNKNOWN, null -> R.string.session_network_unverified
    },
)

@Composable
private fun PcCarrierIcon(carrier: PcCarrierState) {
    val label = stringResource(carrier.labelResource())
    val (icon, tint) = when (carrier) {
        PcCarrierState.RELAY -> Icons.Filled.Cloud to MaterialTheme.colorScheme.onSurfaceVariant
        PcCarrierState.NEGOTIATING_DIRECT -> Icons.Filled.Sync to MaterialTheme.colorScheme.tertiary
        PcCarrierState.LAN_DIRECT -> Icons.Filled.Wifi to MaterialTheme.colorScheme.secondary
        PcCarrierState.NAT_DIRECT -> Icons.Filled.Public to MaterialTheme.colorScheme.primary
    }
    Icon(
        imageVector = icon,
        contentDescription = label,
        tint = tint,
        modifier = Modifier
            .size(18.dp)
            .semantics { this.contentDescription = label },
    )
}

private fun PcCarrierState.labelResource(): Int = when (this) {
    PcCarrierState.RELAY -> R.string.carrier_relay
    PcCarrierState.NEGOTIATING_DIRECT -> R.string.carrier_negotiating_direct
    PcCarrierState.LAN_DIRECT -> R.string.carrier_lan_direct
    PcCarrierState.NAT_DIRECT -> R.string.carrier_nat_direct
}

/** No renderer is not an empty, successfully restored terminal. */
@Composable
internal fun SessionRestorePlaceholder(
    sessionId: java.util.UUID,
    hostOnline: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .padding(24.dp)
            .testTag("session-restore-pending:$sessionId"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (hostOnline) CircularProgressIndicator(modifier = Modifier.size(24.dp))
        Text(
            text = stringResource(if (hostOnline) R.string.terminal_session_restore_pending else R.string.terminal_session_restore_offline),
            style = MaterialTheme.typography.bodyMedium,
        )
        TextButton(
            onClick = onRetry,
            modifier = Modifier.testTag("session-restore-retry:$sessionId"),
        ) { Text(stringResource(R.string.terminal_history_retry)) }
    }
}

@Composable
private fun SessionOpenFailureCard(
    failure: SessionOpenFailure,
    onRetry: () -> Unit,
    testTag: String,
) {
    val context = LocalContext.current
    var showDiagnostic by remember(failure) { mutableStateOf(false) }
    val protocolDiagnostic = failure.protocolDiagnostic
    val diagnosticDisplay = protocolDiagnostic?.let {
        context.getString(sessionProtocolDiagnosticContextResource(failure.protocolDiagnosticSource)) + "\n\n" + it.text
    }
    if (showDiagnostic && protocolDiagnostic != null) {
        AlertDialog(
            onDismissRequest = { showDiagnostic = false },
            title = { Text(stringResource(R.string.terminal_protocol_details)) },
            text = {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        diagnosticDisplay.orEmpty(),
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                        context.getString(R.string.terminal_protocol_details), diagnosticDisplay,
                    ))
                }) { Text(stringResource(R.string.terminal_protocol_copy)) }
            },
            dismissButton = {
                TextButton(onClick = { showDiagnostic = false }) { Text(stringResource(R.string.action_close)) }
            },
        )
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, top = 8.dp, end = 6.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = failure.localizedMessage(context), style = MaterialTheme.typography.bodySmall)
                protocolDiagnostic?.let {
                    Text(it.sequence, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    TextButton(onClick = { showDiagnostic = true }) {
                        Text(stringResource(R.string.terminal_protocol_details))
                    }
                }
            }
            if (failure.code.retryable) {
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.testTag(testTag),
                ) {
                    Text(stringResource(R.string.terminal_history_retry))
                }
            }
        }
    }
}

@Composable
private fun TerminalActionBar(
    enabled: Boolean,
    onAction: (TerminalAction) -> Unit,
    onCustomShortcut: (TerminalCustomShortcut) -> Unit,
    onPasteRequested: () -> Unit,
    shortcutPreferences: TerminalShortcutPreferences,
    stickyModifiers: StickyTerminalModifiers,
    onTapStickyControl: () -> Unit,
    onLongPressStickyControl: () -> Unit,
    onTapStickyAlt: () -> Unit,
    onLongPressStickyAlt: () -> Unit,
    onTapStickySpec: (TerminalStickyModifierSpec) -> Unit,
    onLongPressStickySpec: (TerminalStickyModifierSpec) -> Unit,
    onManageShortcuts: (() -> Unit)?,
    keyboardVisible: Boolean,
    keyboardEnabled: Boolean,
    onKeyboardToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val value = shortcutPreferences.normalized
    val customRows = orderedTerminalCustomShortcutRows(value)
    val shortcutScrollState = rememberScrollState()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(7.dp))
            .padding(horizontal = 3.dp, vertical = 2.dp),
    ) {
        if (value.dockLayout == TerminalShortcutDockLayout.ONE_ROW) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TerminalDockButton(
                    onClick = onKeyboardToggle,
                    enabled = keyboardEnabled || keyboardVisible,
                    modifier = Modifier
                        .width(TerminalDockButtonSize)
                        .testTag(terminalCommandTestTag("keyboard-toggle")),
                ) {
                    color -> Icon(
                        Icons.Filled.Keyboard,
                        contentDescription = stringResource(if (keyboardVisible) R.string.session_hide_keyboard else R.string.session_show_keyboard),
                        tint = if (keyboardVisible) MaterialTheme.colorScheme.primary else color,
                        modifier = Modifier.size(18.dp),
                    )
                }
                TerminalDockButton(
                    onClick = onPasteRequested,
                    enabled = enabled,
                    modifier = Modifier
                        .width(TerminalDockButtonSize)
                        .testTag(terminalCommandTestTag("paste")),
                ) {
                    color -> Icon(
                        Icons.Filled.ContentPaste,
                        contentDescription = stringResource(R.string.action_paste),
                        tint = color,
                        modifier = Modifier.size(17.dp),
                    )
                }
                TerminalStickyModifierKey(
                    label = "Ctrl",
                    state = stickyModifiers.control,
                    enabled = enabled,
                    onTap = onTapStickyControl,
                    onLongPress = onLongPressStickyControl,
                    modifier = Modifier.width(38.dp),
                )
                TerminalStickyModifierKey(
                    label = "Alt",
                    state = stickyModifiers.alt,
                    enabled = enabled,
                    onTap = onTapStickyAlt,
                    onLongPress = onLongPressStickyAlt,
                    modifier = Modifier.width(36.dp),
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(shortcutScrollState),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    fixedSingleRowTerminalShortcutActions().forEach { action ->
                        TerminalBuiltInDockKey(
                            action = action,
                            shortcutPreferences = value,
                            enabled = enabled,
                            onAction = onAction,
                        )
                    }
                    orderedTerminalCustomShortcuts(value).forEach { shortcut ->
                        val stickySpec = shortcut.stickyModifierSpec
                        if (stickySpec != null) {
                            TerminalStickyModifierKey(
                                label = shortcut.displayLabel,
                                state = stickyModifiers.stateFor(stickySpec),
                                enabled = enabled,
                                onTap = { onTapStickySpec(stickySpec) },
                                onLongPress = { onLongPressStickySpec(stickySpec) },
                                testTagName = terminalCommandTestTag("custom-${shortcut.id}"),
                                horizontalPadding = TerminalDockHorizontalContentPadding,
                                modifier = Modifier.widthIn(min = TerminalDockButtonSize, max = 120.dp),
                            )
                        } else {
                            TerminalCustomTextKey(
                                shortcut = shortcut,
                                enabled = enabled,
                                onActivate = onCustomShortcut,
                            )
                        }
                    }
                    if (onManageShortcuts != null) {
                        TerminalManageShortcutsDockKey(onClick = onManageShortcuts)
                    }
                }
            }
            return@Column
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                TerminalDockButton(
                    onClick = onKeyboardToggle,
                    enabled = keyboardEnabled || keyboardVisible,
                    modifier = Modifier
                        .width(TerminalDockButtonSize)
                        .testTag(terminalCommandTestTag("keyboard-toggle")),
                ) {
                    color -> Icon(
                        Icons.Filled.Keyboard,
                        contentDescription = stringResource(if (keyboardVisible) R.string.session_hide_keyboard else R.string.session_show_keyboard),
                        tint = if (keyboardVisible) MaterialTheme.colorScheme.primary else color,
                        modifier = Modifier.size(18.dp),
                    )
                }
                TerminalDockButton(
                    onClick = onPasteRequested,
                    enabled = enabled,
                    modifier = Modifier
                        .width(TerminalDockButtonSize)
                        .testTag(terminalCommandTestTag("paste")),
                ) {
                    color -> Icon(
                        Icons.Filled.ContentPaste,
                        contentDescription = stringResource(R.string.action_paste),
                        tint = color,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.width(38.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                TerminalStickyModifierKey(
                    label = "Ctrl",
                    state = stickyModifiers.control,
                    enabled = enabled,
                    onTap = onTapStickyControl,
                    onLongPress = onLongPressStickyControl,
                    modifier = Modifier.fillMaxWidth(),
                )
                TerminalStickyModifierKey(
                    label = "Alt",
                    state = stickyModifiers.alt,
                    enabled = enabled,
                    onTap = onTapStickyAlt,
                    onLongPress = onLongPressStickyAlt,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(shortcutScrollState),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.Top,
            ) {
                val fixedRows = fixedTerminalShortcutRows()
                fixedRows.first().indices.forEach { column ->
                    Column(
                        modifier = Modifier
                            .width(IntrinsicSize.Max)
                            .widthIn(min = TerminalDockButtonSize),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        TerminalBuiltInDockKey(
                            action = fixedRows[TERMINAL_SHORTCUT_TOP_ROW][column],
                            shortcutPreferences = value,
                            enabled = enabled,
                            onAction = onAction,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TerminalBuiltInDockKey(
                            action = fixedRows[TERMINAL_SHORTCUT_BOTTOM_ROW][column],
                            shortcutPreferences = value,
                            enabled = enabled,
                            onAction = onAction,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                val customColumnCount = customRows.maxOfOrNull { it.size } ?: 0
                repeat(customColumnCount) { column ->
                    Column(
                        modifier = Modifier
                            .width(IntrinsicSize.Max)
                            .widthIn(min = TerminalDockButtonSize),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        listOf(TERMINAL_SHORTCUT_TOP_ROW, TERMINAL_SHORTCUT_BOTTOM_ROW).forEach { row ->
                            val shortcut = customRows[row].getOrNull(column)
                            if (shortcut == null) {
                                Spacer(Modifier.fillMaxWidth().height(TerminalDockButtonSize))
                            } else {
                                val stickySpec = shortcut.stickyModifierSpec
                                if (stickySpec != null) {
                                    TerminalStickyModifierKey(
                                        label = shortcut.displayLabel,
                                        state = stickyModifiers.stateFor(stickySpec),
                                        enabled = enabled,
                                        onTap = { onTapStickySpec(stickySpec) },
                                        onLongPress = { onLongPressStickySpec(stickySpec) },
                                        testTagName = terminalCommandTestTag("custom-${shortcut.id}"),
                                        horizontalPadding = TerminalDockHorizontalContentPadding,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .widthIn(min = TerminalDockButtonSize, max = 120.dp),
                                    )
                                } else {
                                    TerminalCustomTextKey(
                                        shortcut = shortcut,
                                        enabled = enabled,
                                        onActivate = onCustomShortcut,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }
                if (onManageShortcuts != null) {
                    TerminalManageShortcutsDockKey(
                        onClick = onManageShortcuts,
                        height = TerminalDockButtonSize * 2 + 3.dp,
                        modifier = Modifier.width(TerminalDockButtonSize),
                    )
                }
            }
        }
    }
}

@Composable
private fun TerminalStickyModifierKey(
    label: String,
    state: StickyModifierState,
    enabled: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    testTagName: String = terminalCommandTestTag("sticky-${label.lowercase(Locale.ROOT)}"),
    horizontalPadding: Dp = 0.dp,
) {
    val shape = RoundedCornerShape(5.dp)
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val haptic = LocalHapticFeedback.current
    val backgroundColor = when {
        !enabled -> Color.White.copy(alpha = 0.025f)
        state == StickyModifierState.LOCKED -> primary
        state == StickyModifierState.ARMED -> primary.copy(alpha = 0.26f)
        else -> Color.White.copy(alpha = 0.09f)
    }
    val borderColor = when {
        !enabled -> Color.White.copy(alpha = 0.12f)
        state != StickyModifierState.OFF -> primary
        else -> Color.White.copy(alpha = 0.34f)
    }
    val textColor = when {
        !enabled -> Color.White.copy(alpha = 0.38f)
        state == StickyModifierState.LOCKED -> onPrimary
        state == StickyModifierState.ARMED -> primary
        else -> Color.White.copy(alpha = 0.92f)
    }
    val description = stringResource(
        when (state) {
            StickyModifierState.OFF -> R.string.shortcut_sticky_off
            StickyModifierState.ARMED -> R.string.shortcut_sticky_armed
            StickyModifierState.LOCKED -> R.string.shortcut_sticky_locked
        },
        label,
    )
    Box(
        modifier = modifier
            .height(TerminalDockButtonSize)
            .clip(shape)
            .background(backgroundColor)
            .border(
                width = if (enabled && state != StickyModifierState.OFF) 1.5.dp else 1.dp,
                color = borderColor,
                shape = shape,
            )
            .semantics { contentDescription = description }
            .combinedClickable(
                enabled = enabled,
                onClick = onTap,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                },
            )
            .testTag(testTagName),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = horizontalPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (state != StickyModifierState.OFF) FontWeight.Bold else FontWeight.Normal,
                color = textColor,
            )
            if (enabled && state == StickyModifierState.LOCKED) {
                Box(
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .width(14.dp)
                        .height(2.dp)
                        .background(onPrimary, RoundedCornerShape(1.dp)),
                )
            }
        }
    }
}

@Composable
private fun TerminalManageShortcutsDockKey(
    onClick: () -> Unit,
    height: Dp = TerminalDockButtonSize,
    modifier: Modifier = Modifier,
) {
    TerminalDockButton(
        onClick = onClick,
        enabled = true,
        height = height,
        modifier = modifier
            .widthIn(min = TerminalDockButtonSize)
            .testTag(terminalCommandTestTag("manage-shortcuts")),
    ) { color ->
        Icon(
            Icons.Filled.Add,
            contentDescription = stringResource(R.string.shortcut_manage_from_dock),
            tint = color,
            modifier = Modifier.size(18.dp),
        )
    }
}

private fun TerminalAction.isRepeatableDockAction(): Boolean = when (this) {
    TerminalAction.ARROW_LEFT,
    TerminalAction.ARROW_UP,
    TerminalAction.ARROW_DOWN,
    TerminalAction.ARROW_RIGHT,
    TerminalAction.BACKSPACE,
    TerminalAction.DELETE -> true
    else -> false
}

@Composable
private fun TerminalBuiltInDockKey(
    action: TerminalAction,
    shortcutPreferences: TerminalShortcutPreferences,
    enabled: Boolean,
    onAction: (TerminalAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (action) {
        TerminalAction.ARROW_LEFT -> TerminalIconKey(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.arrow_left), action, enabled, onAction, modifier)
        TerminalAction.ARROW_UP -> TerminalIconKey(Icons.Filled.KeyboardArrowUp, stringResource(R.string.arrow_up), action, enabled, onAction, modifier)
        TerminalAction.ARROW_DOWN -> TerminalIconKey(Icons.Filled.KeyboardArrowDown, stringResource(R.string.arrow_down), action, enabled, onAction, modifier)
        TerminalAction.ARROW_RIGHT -> TerminalIconKey(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.arrow_right), action, enabled, onAction, modifier)
        else -> TerminalTextKey(shortcutPreferences.label(action), action, enabled, onAction, modifier)
    }
}

@Composable
private fun TerminalCustomTextKey(
    shortcut: TerminalCustomShortcut,
    enabled: Boolean,
    onActivate: (TerminalCustomShortcut) -> Unit,
    modifier: Modifier = Modifier,
) {
    TerminalDockButton(
        onClick = { onActivate(shortcut) },
        enabled = enabled,
        modifier = modifier
            .widthIn(min = TerminalDockButtonSize, max = 120.dp)
            .testTag(terminalCommandTestTag("custom-${shortcut.id}")),
    ) {
        color -> Text(
            shortcut.displayLabel,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = TerminalDockHorizontalContentPadding),
        )
    }
}

@Composable
private fun TerminalTextKey(
    label: String,
    action: TerminalAction,
    enabled: Boolean,
    onAction: (TerminalAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    TerminalDockButton(
        onClick = { onAction(action) },
        enabled = enabled,
        repeatable = action.isRepeatableDockAction(),
        accentColor = if (action == TerminalAction.CTRL_C) ProductWarning else null,
        modifier = modifier
            .widthIn(min = TerminalDockButtonSize)
            .testTag(terminalCommandTestTag(action.name.lowercase(Locale.ROOT))),
    ) {
        color -> Text(
            label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = TerminalDockHorizontalContentPadding),
        )
    }
}

@Composable
private fun TerminalIconKey(
    icon: ImageVector,
    description: String,
    action: TerminalAction,
    enabled: Boolean,
    onAction: (TerminalAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    TerminalDockButton(
        onClick = { onAction(action) },
        enabled = enabled,
        repeatable = action.isRepeatableDockAction(),
        modifier = modifier
            .widthIn(min = TerminalDockButtonSize)
            .testTag(terminalCommandTestTag(action.name.lowercase(Locale.ROOT))),
    ) {
        color -> Icon(
            icon,
            contentDescription = description,
            tint = color,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun TerminalDockButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    repeatable: Boolean = false,
    accentColor: Color? = null,
    height: Dp = TerminalDockButtonSize,
    content: @Composable (Color) -> Unit,
) {
    val shape = RoundedCornerShape(5.dp)
    val baseTint = accentColor ?: Color.White
    val contentColor = baseTint.copy(alpha = if (enabled) 0.92f else 0.38f)
    val latestOnClick by rememberUpdatedState(onClick)
    val haptic = LocalHapticFeedback.current
    val interactionModifier = if (repeatable && enabled) {
        Modifier
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.onClick {
                    latestOnClick()
                    true
                }
            }
            .pointerInput(Unit) {
                val touchSlop = viewConfiguration.touchSlop
                coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downPosition = down.position
                        var repeated = false
                        var cancelled = false
                        val repeatJob = launch {
                            delay(360L)
                            repeated = true
                            while (isActive) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                latestOnClick()
                                delay(65L)
                            }
                        }
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || change.changedToUpIgnoreConsumed()) {
                                    if (change == null || change.isConsumed) cancelled = true
                                    break
                                }
                                if (change.isConsumed || (change.position - downPosition).getDistance() > touchSlop) {
                                    cancelled = true
                                    break
                                }
                            }
                        } finally {
                            repeatJob.cancel()
                        }
                        if (!repeated && !cancelled) {
                            latestOnClick()
                        }
                    }
                }
            }
    } else {
        Modifier.clickable(enabled = enabled, onClick = onClick)
    }
    Box(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(baseTint.copy(alpha = if (enabled) 0.09f else 0.025f))
            .border(
                width = 1.dp,
                color = baseTint.copy(alpha = if (enabled) 0.34f else 0.12f),
                shape = shape,
            )
            .then(interactionModifier),
        contentAlignment = Alignment.Center,
    ) {
        content(contentColor)
    }
}

private fun SessionDisplayState.statusColor(): Color = when (this) {
    SessionDisplayState.RUNNING_CONNECTED -> ProductPositive
    SessionDisplayState.RUNNING_UNCONFIRMED, SessionDisplayState.RECONNECTING -> ProductWarning
    SessionDisplayState.INTERRUPTED, SessionDisplayState.HISTORY_GAP -> ProductDanger
    SessionDisplayState.EXITED, SessionDisplayState.HOST_OFFLINE -> ProductMuted
}

@Composable
internal fun SessionDisplayState.localizedLabel(): String = stringResource(when (this) {
    SessionDisplayState.RUNNING_CONNECTED -> R.string.session_running
    SessionDisplayState.RUNNING_UNCONFIRMED -> R.string.session_status_unconfirmed
    SessionDisplayState.HOST_OFFLINE -> R.string.pc_offline_accessibility
    SessionDisplayState.INTERRUPTED -> R.string.session_interrupted
    SessionDisplayState.EXITED -> R.string.session_exited
    SessionDisplayState.RECONNECTING -> R.string.terminal_reconnecting
    SessionDisplayState.HISTORY_GAP -> R.string.terminal_history_gap
})

@Composable
private fun RemoteSessionState?.localizedTerminalStatus(): String = stringResource(
    when (this) {
        null -> R.string.terminal_connecting
        is RemoteSessionState.Live -> R.string.terminal_live_state
        is RemoteSessionState.Reconnecting -> if (isEstablishingSessionConnection(this)) {
            R.string.terminal_connecting
        } else {
            R.string.terminal_reconnecting
        }
        is RemoteSessionState.ReadOnly -> R.string.terminal_read_only
        is RemoteSessionState.Controlling -> R.string.terminal_controlling
        is RemoteSessionState.Exited -> R.string.terminal_exited
        is RemoteSessionState.HistoryGap -> R.string.terminal_history_gap
    },
)

internal const val DEVICE_BACK_EXIT_WINDOW_MILLIS = 2_000L

internal fun shouldExitAfterDeviceBack(nowMillis: Long, armedAtMillis: Long?): Boolean =
    armedAtMillis != null && nowMillis >= armedAtMillis &&
        nowMillis - armedAtMillis <= DEVICE_BACK_EXIT_WINDOW_MILLIS

internal fun isEstablishingSessionConnection(state: RemoteSessionState?): Boolean =
    state is RemoteSessionState.Reconnecting &&
        (state.reason == SESSION_BOOTSTRAP_IN_PROGRESS_REASON ||
            state.reason == SESSION_BOOTSTRAP_FAILED_REASON)

@Composable
internal fun StatusDot(
    color: Color,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .semantics { this.contentDescription = contentDescription }
            .size(9.dp)
            .clip(RoundedCornerShape(50))
            .background(color)
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(50)),
        contentAlignment = Alignment.Center,
    ) {}
}

internal enum class SessionControlRequestTrigger {
    NONE,
    INITIAL_OPEN,
    REALTIME_LIVE,
    FOREGROUND_RESUME,
}

internal data class SessionControlRequestEffectKey(
    val foregroundGeneration: Long,
    val trigger: SessionControlRequestTrigger,
)

internal fun nextForegroundGeneration(current: Long): Long {
    require(current >= 0) { "foreground generation must not be negative" }
    check(current < Long.MAX_VALUE) { "foreground generation exhausted" }
    return current + 1L
}

/**
 * Returns a key only while control should be requested. Including the
 * foreground generation ensures stop/start cannot be lost to Boolean state
 * conflation, while excluding ACK cursors keeps ordinary output recomposition
 * from producing another lease request.
 */
internal fun sessionControlRequestEffectKey(
    foreground: Boolean,
    foregroundGeneration: Long,
    online: Boolean,
    remoteState: RemoteSessionState?,
): SessionControlRequestEffectKey? {
    require(foregroundGeneration >= 0) { "foreground generation must not be negative" }
    val trigger = sessionControlRequestTrigger(foreground, online, remoteState)
    return if (trigger == SessionControlRequestTrigger.NONE) null else {
        SessionControlRequestEffectKey(foregroundGeneration, trigger)
    }
}

/**
 * Produces a stable Compose effect key. In particular, changing realtime ACK
 * cursors must not result in another lease request, while Reconnecting -> Live
 * must result in exactly one new opportunity to acquire control.
 */
internal fun sessionControlRequestTrigger(
    foreground: Boolean,
    online: Boolean,
    remoteState: RemoteSessionState?,
): SessionControlRequestTrigger = when {
    !foreground -> SessionControlRequestTrigger.NONE
    !online -> SessionControlRequestTrigger.NONE
    remoteState == null -> SessionControlRequestTrigger.INITIAL_OPEN
    remoteState is RemoteSessionState.Reconnecting &&
        remoteState.reason == SESSION_BOOTSTRAP_IN_PROGRESS_REASON ->
        SessionControlRequestTrigger.INITIAL_OPEN
    remoteState is RemoteSessionState.Live -> SessionControlRequestTrigger.REALTIME_LIVE
    // The menu is an explicit choice to watch read-only, unlike lifecycle lease release.
    remoteState is RemoteSessionState.ReadOnly && remoteState.reason == "control released by user" ->
        SessionControlRequestTrigger.NONE
    // ReadOnly is also reached after a transport reconnect and after Windows
    // local input fences the previous lease. Both are transient arbitration
    // boundaries, not a request to leave this foreground same-account client
    // permanently unable to type. The stable effect key makes this one acquire
    // attempt per transition, so a held lease cannot create a recompose loop.
    remoteState is RemoteSessionState.ReadOnly -> SessionControlRequestTrigger.FOREGROUND_RESUME
    else -> SessionControlRequestTrigger.NONE
}

internal fun SessionSummary.resolveDisplayedRemoteState(actual: RemoteSessionState?): RemoteSessionState? = when {
    state == SessionState.EXITED -> RemoteSessionState.Exited(
        lastAckedSequence = actual?.lastAckedSequence ?: 0,
        exitCode = (actual as? RemoteSessionState.Exited)?.exitCode,
        protocolDiagnostic = (actual as? RemoteSessionState.Exited)?.protocolDiagnostic,
    )
    actual is RemoteSessionState.Exited -> actual
    !online -> actual as? RemoteSessionState.Reconnecting
        ?: RemoteSessionState.Reconnecting(
            lastAckedSequence = actual?.lastAckedSequence ?: 0,
            reason = "catalog temporarily reported offline",
        )
    else -> actual
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TerminalSurface(
    session: SessionSummary,
    engine: TerminalViewportEngine?,
    sessionOnline: Boolean,
    touchMouseEnabled: Boolean,
    wheelOnLeft: Boolean,
    remoteState: RemoteSessionState?,
    transcriptState: TranscriptViewportState?,
    frozenState: FrozenHistoryViewportState?,
    liveAcknowledgement: ULong?,
    bootstrapSource: ProductBootstrapSource?,
    onLoadTranscript: () -> Unit,
    onClearTranscript: () -> Unit,
    onBeginFrozenHistory: () -> Unit,
    onLoadFrozenHistory: () -> Unit,
    onReleaseFrozenHistory: () -> Unit,
    terminalPreferences: TerminalDisplayPreferences,
    shortcutPreferences: TerminalShortcutPreferences,
    onManageShortcuts: (() -> Unit)? = null,
    onTerminalAction: (TerminalAction) -> Unit,
    onTerminalCustomShortcut: (TerminalCustomShortcut) -> Unit,
    onPasteRequested: () -> Unit,
    terminalInputResumeRegistry: TerminalInputResumeRegistry,
    modifier: Modifier = Modifier,
) {
    val activeEngine = engine
    val transcriptViewport = remember(session.id) { NativeTranscriptViewport() }
    val frozenViewport = remember(session.id) { NativeFrozenHistoryViewport() }
    val liveViewHolder = remember(session.id) { arrayOfNulls<View>(1) }
    var dockBounds by remember(session.id) { mutableStateOf<TailFirstPixelBounds?>(null) }
    val latestTranscriptState = rememberUpdatedState(transcriptState)
    val latestLoadTranscript = rememberUpdatedState(onLoadTranscript)
    val latestClearTranscript = rememberUpdatedState(onClearTranscript)
    val latestFrozenState = rememberUpdatedState(frozenState)
    val latestLoadFrozenHistory = rememberUpdatedState(onLoadFrozenHistory)
    var overlayRequested by remember(session.id) { mutableStateOf(false) }
    var localLoadingGuard by remember(session.id) { mutableStateOf(false) }
    var transcriptRendererFailed by remember(session.id) { mutableStateOf(false) }
    var transcriptRendererRetryToken by remember(session.id) { mutableStateOf(false) }
    var frozenLoadingGuard by remember(session.id) { mutableStateOf(false) }
    var frozenRendererFailed by remember(session.id) { mutableStateOf(false) }
    var frozenRendererRetryToken by remember(session.id) { mutableStateOf(false) }
    var stickyModifiers by remember(session.id) { mutableStateOf(StickyTerminalModifiers()) }
    val overlayVisible = shouldShowTranscriptOverlay(overlayRequested, transcriptState)

    fun requestOlderRows() {
        if (latestFrozenState.value != null) return
        val state = latestTranscriptState.value ?: return
        // StateFlow is the authoritative in-flight state. Compose may apply the
        // LaunchedEffect that clears this frame-local guard one frame later;
        // release a stale guard here so a completed page cannot swallow the
        // next genuine boundary request. Same-cursor races remain coalesced by
        // ProductionProductRepository.
        if (localLoadingGuard && !state.loading) localLoadingGuard = false
        if (!canRequestOlderTranscript(state, localLoadingGuard, transcriptRendererFailed)) return
        overlayRequested = true
        localLoadingGuard = true
        latestLoadTranscript.value()
    }

    fun requestOlderFrozenRows() {
        val state = latestFrozenState.value ?: return
        if (frozenLoadingGuard && !state.loading) frozenLoadingGuard = false
        if (state.loading || frozenLoadingGuard || !state.hasMoreBefore || frozenRendererFailed) return
        frozenLoadingGuard = true
        latestLoadFrozenHistory.value()
    }

    BackHandler(enabled = frozenState != null) { onReleaseFrozenHistory() }

    fun retryTranscript() {
        dispatchTranscriptRetry(
            action = transcriptRetryAction(
                latestTranscriptState.value,
                transcriptRendererFailed,
                localLoadingGuard,
            ),
            reapplyCurrentWindow = {
                // Re-run only the detached renderer projection. The repository
                // cursor and its network loader are deliberately untouched.
                transcriptRendererRetryToken = !transcriptRendererRetryToken
            },
            loadOlderPage = ::requestOlderRows,
        )
    }

    fun returnToLiveTail() {
        overlayRequested = false
        localLoadingGuard = false
        transcriptRendererFailed = false
        activeEngine?.scrollToLatest()
        latestClearTranscript.value()
    }

    LaunchedEffect(frozenState?.generation) {
        if (frozenState != null && overlayRequested) returnToLiveTail()
    }

    fun resumeLiveAfterAcceptedInput(resumeViewport: Boolean = true) {
        val effect = terminalInputResumeEffect(
            accepted = true,
            // Read current mutable state rather than the last composed Boolean:
            // input can be accepted in the same frame that requested history.
            detachedOverlayActive = shouldShowTranscriptOverlay(
                overlayRequested,
                latestTranscriptState.value,
            ),
        )
        if (resumeViewport && effect.resumeViewportAfterLocalInput) {
            activeEngine?.resumeViewportAfterLocalInput()
        }
        if (effect.closeDetachedOverlay) {
            overlayRequested = false
            localLoadingGuard = false
            transcriptRendererFailed = false
            latestClearTranscript.value()
        }
    }

    DisposableEffect(session.id, activeEngine, terminalInputResumeRegistry) {
        // The engine applies its cursor-visibility policy at the exact input
        // acceptance point. This callback owns only the detached overlay so a
        // later render frame cannot retroactively change that viewport choice.
        activeEngine?.setOnAcceptedLocalUserInputListener {
            resumeLiveAfterAcceptedInput(resumeViewport = false)
        }
        val registration = terminalInputResumeRegistry.register(session.id) {
            resumeLiveAfterAcceptedInput()
        }
        onDispose {
            // Repository disposal may race this UI effect.
            runCatching { activeEngine?.setOnAcceptedLocalUserInputListener(null) }
            registration.close()
        }
    }

    if (BuildConfig.DEBUG) {
        val tailFirstSurfaceController = object : TailFirstTerminalSurfaceController {
            override fun observe(): TailFirstSurfaceObservation {
                val liveText = runCatching { activeEngine?.visibleText().orEmpty() }.getOrDefault("")
                val history = runCatching(transcriptViewport::debugState).getOrNull()
                val visibleText = if (overlayVisible) history?.visibleText.orEmpty() else liveText
                val liveView = liveViewHolder[0]
                val displayBounds = liveView?.rootView?.let(::tailFirstViewBounds)
                val terminalBounds = liveView?.let(::tailFirstViewBounds)
                val insets = liveView?.let(ViewCompat::getRootWindowInsets)
                val imeVisible = insets?.isVisible(WindowInsetsCompat.Type.ime()) == true
                val imeInsets = insets?.getInsets(WindowInsetsCompat.Type.ime())
                val imeBounds = if (imeVisible && displayBounds != null && imeInsets != null) {
                    TailFirstPixelBounds(
                        left = displayBounds.left + imeInsets.left,
                        top = displayBounds.bottom - imeInsets.bottom,
                        right = displayBounds.right - imeInsets.right,
                        bottom = displayBounds.bottom,
                    )
                } else {
                    null
                }
                return TailFirstSurfaceObservation(
                    historyOverlay = overlayVisible,
                    visibleText = visibleText,
                    liveText = liveText,
                    viewportSignature = tailFirstViewportSignature(
                        sessionId = session.id,
                        overlay = overlayVisible,
                        state = transcriptState,
                        firstVisibleLineId = history?.firstVisibleLineId,
                        visibleText = visibleText,
                    ),
                    firstVisibleLineId = history?.firstVisibleLineId,
                    visibleTextSha256 = tailFirstTextSha256(visibleText),
                    transcriptTopRow = history?.topRow ?: 0,
                    transcriptPageCount = history?.pageCount ?: 0,
                    transcriptRowCount = history?.rowCount ?: 0,
                    displayBounds = displayBounds,
                    terminalBounds = terminalBounds,
                    bottomBarBounds = dockBounds,
                    imeBounds = imeBounds,
                    imeVisible = imeVisible,
                )
            }

            override fun scrollHistoryToLine(lineId: Long): Boolean =
                overlayVisible && transcriptViewport.scrollToLineId(lineId)

            override fun openHistory(): Boolean {
                if (overlayVisible || activeEngine == null) return false
                // Debug acceptance exercises the same product boundary path as a
                // real scroll, but does not depend on native callback timing.
                requestOlderRows()
                return overlayRequested
            }

            override fun closeHistory() = returnToLiveTail()

            override fun showIme() {
                if (overlayVisible) returnToLiveTail()
                liveViewHolder[0]?.let(::requestTailFirstTerminalIme)
            }
        }
        SideEffect {
            TailFirstTerminalSurfaceRegistry.register(session.id, tailFirstSurfaceController)
        }
        DisposableEffect(session.id) {
            onDispose { TailFirstTerminalSurfaceRegistry.unregister(session.id) }
        }
    }

    SideEffect {
        val theme = productTerminalTheme(terminalPreferences)
        activeEngine?.applyTheme(theme)
        activeEngine?.setReadOnly(frozenState != null || !sessionOnline ||
            remoteState !is RemoteSessionState.Controlling)
        transcriptViewport.applyTheme(theme)
        frozenViewport.applyTheme(theme)
    }
    LaunchedEffect(
        transcriptState?.viewportGeneration,
        transcriptState?.pages,
        session.columns,
        transcriptRendererRetryToken,
    ) {
        val pages = transcriptState?.pages.orEmpty()
        val failure = applyTranscriptViewportPagesSafely(
            viewport = transcriptViewport,
            pages = pages,
            authoritativeColumns = session.columns,
        )
        transcriptRendererFailed = failure != null
        if (failure != null && BuildConfig.DEBUG) {
            Log.e(
                "TermLinkTranscript",
                "Detached transcript renderer rejected the authenticated projection",
                failure,
            )
        }
    }
    LaunchedEffect(transcriptState?.loading) {
        if (transcriptState?.loading == false) localLoadingGuard = false
    }
    LaunchedEffect(
        transcriptState?.viewportGeneration,
        transcriptState?.loading,
        transcriptState?.error,
        transcriptState?.pages?.isEmpty(),
        transcriptState?.hasMoreBefore,
    ) {
        if (shouldDismissEmptyTranscriptOverlay(transcriptState)) {
            overlayRequested = false
        }
    }
    DisposableEffect(transcriptViewport) {
        onDispose { transcriptViewport.close() }
    }
    LaunchedEffect(frozenState?.generation, frozenState?.pages, frozenRendererRetryToken) {
        frozenRendererFailed = runCatching { frozenViewport.replacePages(frozenState?.pages.orEmpty()) }.isFailure
    }
    LaunchedEffect(frozenState?.loading) {
        if (frozenState?.loading == false) frozenLoadingGuard = false
    }
    DisposableEffect(frozenViewport) { onDispose { frozenViewport.close() } }
    val keyboardVisible = WindowInsets.isImeVisible
    val keyboardController = LocalSoftwareKeyboardController.current
    val canInput = frozenState == null && sessionOnline &&
        remoteState is RemoteSessionState.Controlling && activeEngine != null
    val mouseReporting = activeEngine?.mouseReporting?.collectAsState()?.value ?: false
    val inputEngine = activeEngine as? NativeTerminalEngine
    val inputDiagnostic = inputEngine?.inputDiagnostic?.collectAsState()?.value
    Column(
        modifier = modifier
            .clipToBounds()
            .background(Color(terminalPreferences.backgroundArgb)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clipToBounds(),
        ) {
            key(
                activeEngine,
                terminalPreferences.fontScheme,
                terminalPreferences.customFontSha256,
                terminalPreferences.fontSizeSp,
                terminalPreferences.lineSpacingMultiplier,
            ) {
                AndroidView(
                    factory = { context ->
                        activeEngine?.createView(
                            context = context,
                            textSizeSp = terminalPreferences.fontSizeSp,
                            lineSpacingMultiplier = terminalPreferences.lineSpacingMultiplier,
                            onScrollPastTop = ::requestOlderRows,
                        ).let { it ?: View(context) }.also { liveViewHolder[0] = it }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .testTag(terminalTestTag(session.id)),
                    update = { view ->
                        (activeEngine as? NativeTerminalEngine)?.setLiveViewportUncovered(
                            view, !overlayVisible && frozenState == null,
                        )
                    },
                )
            }
            if (overlayVisible) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(terminalPreferences.backgroundArgb))
                        .testTag(transcriptOverlayTestTag(session.id)),
                ) {
                    if (!transcriptState?.pages.isNullOrEmpty()) {
                        key(
                            transcriptViewport,
                            terminalPreferences.fontScheme,
                            terminalPreferences.customFontSha256,
                            terminalPreferences.fontSizeSp,
                            terminalPreferences.lineSpacingMultiplier,
                        ) {
                            AndroidView(
                                factory = { context ->
                                    transcriptViewport.createView(
                                        context = context,
                                        textSizeSp = terminalPreferences.fontSizeSp,
                                        lineSpacingMultiplier = terminalPreferences.lineSpacingMultiplier,
                                        onScrollPastTop = ::requestOlderRows,
                                        onScrollPastBottom = ::returnToLiveTail,
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag(transcriptViewportTestTag(session.id)),
                            )
                        }
                    }
                    when {
                        transcriptState?.loading == true || localLoadingGuard -> Row(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .background(Color.Black.copy(alpha = 0.82f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag(transcriptLoadingTestTag(session.id)),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(
                                stringResource(R.string.terminal_history_loading),
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        transcriptState?.error != null || transcriptRendererFailed -> Column(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .background(Color.Black.copy(alpha = 0.86f), RoundedCornerShape(6.dp))
                                .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 2.dp),
                        ) {
                            Text(
                                stringResource(R.string.terminal_history_unavailable),
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Row {
                                TextButton(
                                    onClick = ::retryTranscript,
                                    modifier = Modifier.testTag(transcriptRetryTestTag(session.id)),
                                ) {
                                    Text(stringResource(R.string.terminal_history_retry))
                                }
                                if (transcriptRendererFailed) {
                                    TextButton(
                                        onClick = ::returnToLiveTail,
                                        modifier = Modifier.testTag(transcriptReturnLiveTestTag(session.id)),
                                    ) {
                                        Text(stringResource(R.string.terminal_live))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (frozenState != null) {
                Box(
                    modifier = Modifier.fillMaxSize()
                        .background(Color(terminalPreferences.backgroundArgb))
                        .testTag("frozen-history-overlay:${session.id}"),
                ) {
                    if (frozenState.pages.isNotEmpty() && !frozenRendererFailed) {
                        key(frozenViewport, terminalPreferences.fontScheme,
                            terminalPreferences.customFontSha256, terminalPreferences.fontSizeSp,
                            terminalPreferences.lineSpacingMultiplier) {
                            AndroidView(
                                factory = { context -> frozenViewport.createView(
                                    context = context,
                                    textSizeSp = terminalPreferences.fontSizeSp,
                                    lineSpacingMultiplier = terminalPreferences.lineSpacingMultiplier,
                                    onScrollPastTop = ::requestOlderFrozenRows,
                                    onScrollPastBottom = {},
                                ) },
                                modifier = Modifier.fillMaxSize().testTag("frozen-history-viewport:${session.id}"),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.align(Alignment.TopEnd)
                            .background(Color.Black.copy(alpha = 0.86f), RoundedCornerShape(6.dp))
                            .padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.terminal_frozen_history_open),
                            color = Color.White, style = MaterialTheme.typography.labelSmall)
                        TextButton(onClick = onReleaseFrozenHistory,
                            modifier = Modifier.testTag("frozen-history-close:${session.id}")) {
                            Text(stringResource(R.string.terminal_live))
                        }
                    }
                    if (frozenState.loading || frozenLoadingGuard) {
                        Row(
                            modifier = Modifier.align(Alignment.TopStart)
                                .background(Color.Black.copy(alpha = 0.86f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.terminal_history_loading), color = Color.White,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (frozenState.error != null || frozenRendererFailed) {
                        Row(
                            modifier = Modifier.align(Alignment.Center)
                                .background(Color.Black.copy(alpha = 0.9f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.terminal_frozen_history_error,
                                frozenState.error ?: "RENDERER_LIMIT"),
                                color = Color.White, style = MaterialTheme.typography.labelSmall)
                            if (frozenRendererFailed || frozenState.error?.let {
                                    it != "PAGE_LIMIT" && it != "BROWSE_LIMIT" &&
                                        it != "TERMINAL_HISTORY_MEMORY_LIMIT" && !it.startsWith("PAGE_BUDGET")
                                } == true) {
                                TextButton(onClick = {
                                    if (frozenRendererFailed) {
                                        frozenRendererRetryToken = !frozenRendererRetryToken
                                    } else if (frozenState.captureId == null ||
                                        frozenState.error in setOf("STALE_CAPTURE", "STALE_REVISION", "ANCHOR_CHANGED")) {
                                        onBeginFrozenHistory()
                                    } else onLoadFrozenHistory()
                                }) { Text(stringResource(R.string.terminal_history_retry)) }
                            }
                        }
                    }
                }
            }
            if (canInput && mouseReporting && !touchMouseEnabled && !overlayVisible) {
                // Replacing the View cancels an active drag before moving to the other edge.
                key(session.id, activeEngine, wheelOnLeft) {
                    TerminalMouseWheel(
                        engine = activeEngine!!,
                        modifier = Modifier.align(if (wheelOnLeft) androidx.compose.ui.AbsoluteAlignment.CenterLeft
                            else androidx.compose.ui.AbsoluteAlignment.CenterRight)
                            .width(48.dp).height(120.dp).testTag("terminal-mouse-wheel:${session.id}"),
                    )
                }
            }
            if (inputEngine != null && inputDiagnostic != null && !overlayVisible) {
                InputEncodingDiagnosticOverlay(
                    diagnostic = inputDiagnostic,
                    onDismiss = { inputEngine.dismissInputDiagnostic(inputDiagnostic) },
                    modifier = Modifier.align(Alignment.TopCenter)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
        LaunchedEffect(session.id, canInput, activeEngine) {
            if (!canInput) {
                stickyModifiers = stickyModifiers.clearAll()
            }
        }
        SideEffect {
            activeEngine?.setStickyModifiers(
                controlDown = canInput && stickyModifiers.isControlActive,
                altDown = canInput && stickyModifiers.isAltActive,
                shiftDown = canInput && stickyModifiers.isShiftActive,
            )
        }
        DisposableEffect(session.id, activeEngine) {
            activeEngine?.setOnStickyModifiersConsumedListener {
                stickyModifiers = stickyModifiers.consumeOneShot()
            }
            onDispose {
                activeEngine?.setStickyModifiers(controlDown = false, altDown = false, shiftDown = false)
                activeEngine?.setOnStickyModifiersConsumedListener(null)
                stickyModifiers = stickyModifiers.clearAll()
            }
        }
        TerminalActionBar(
            enabled = canInput,
            onAction = { action ->
                onTerminalAction(action)
                if (action == TerminalAction.CTRL_C) {
                    stickyModifiers = stickyModifiers.consumeOneShot()
                }
            },
            onCustomShortcut = { shortcut ->
                onTerminalCustomShortcut(shortcut)
                stickyModifiers = stickyModifiers.consumeOneShot()
            },
            onPasteRequested = {
                stickyModifiers = stickyModifiers.consumeOneShot()
                onPasteRequested()
            },
            shortcutPreferences = shortcutPreferences,
            stickyModifiers = stickyModifiers,
            onTapStickyControl = {
                stickyModifiers = stickyModifiers.tapControl(android.os.SystemClock.uptimeMillis())
            },
            onLongPressStickyControl = {
                stickyModifiers = stickyModifiers.longPressControl()
            },
            onTapStickyAlt = {
                stickyModifiers = stickyModifiers.tapAlt(android.os.SystemClock.uptimeMillis())
            },
            onLongPressStickyAlt = {
                stickyModifiers = stickyModifiers.longPressAlt()
            },
            onTapStickySpec = { spec ->
                stickyModifiers = stickyModifiers.tap(spec, android.os.SystemClock.uptimeMillis())
            },
            onLongPressStickySpec = { spec ->
                stickyModifiers = stickyModifiers.longPress(spec)
            },
            onManageShortcuts = onManageShortcuts,
            keyboardVisible = keyboardVisible,
            keyboardEnabled = canInput,
            onKeyboardToggle = {
                if (keyboardVisible) {
                    activeEngine?.setKeyboardVisible(false)
                    keyboardController?.hide()
                }
                else if (canInput) {
                    returnToLiveTail()
                    activeEngine?.setKeyboardVisible(true)
                }
            },
            modifier = Modifier
                .height(terminalDockHeight(shortcutPreferences.normalized.dockLayout))
                .padding(horizontal = 6.dp)
                .clipToBounds()
                .zIndex(1f)
                .onGloballyPositioned { coordinates ->
                    // AndroidView bounds are sampled with getLocationOnScreen;
                    // keep the Compose dock in that same coordinate space so
                    // IME overlap assertions do not compare unlike origins.
                    val position = coordinates.positionOnScreen()
                    dockBounds = TailFirstPixelBounds(
                        left = position.x.roundToInt(),
                        top = position.y.roundToInt(),
                        right = (position.x + coordinates.size.width).roundToInt(),
                        bottom = (position.y + coordinates.size.height).roundToInt(),
                    )
                }
                .testTag(terminalDockTestTag(session.id)),
        )
    }
}

@Composable
private fun InputEncodingDiagnosticOverlay(
    diagnostic: dev.termlink.terminal.api.TerminalInputDiagnostic,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showDetails by remember(diagnostic) { mutableStateOf(false) }
    val sourceTitle = if (diagnostic.origin == dev.termlink.terminal.api.TerminalInputDiagnosticOrigin.ANDROID_VALIDATION) {
        R.string.terminal_input_diagnostic_android_title
    } else {
        R.string.terminal_input_diagnostic_title
    }
    if (showDetails) {
        AlertDialog(
            onDismissRequest = { showDetails = false },
            title = { Text(stringResource(sourceTitle)) },
            text = {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(diagnostic.text, modifier = Modifier.verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { showDetails = false }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }
    Surface(
        modifier = modifier.fillMaxWidth().testTag("terminal-input-diagnostic"),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, top = 4.dp, end = 2.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(sourceTitle),
                    style = MaterialTheme.typography.labelSmall)
                val character = diagnostic.characterPreview?.let { " ('$it')" }.orEmpty()
                Text("${diagnostic.reason} · ${diagnostic.key} · ${diagnostic.codepoint}$character · ${diagnostic.modifiers}",
                    style = MaterialTheme.typography.bodySmall, maxLines = 2)
            }
            TextButton(onClick = { showDetails = true }) {
                Text(stringResource(R.string.terminal_input_diagnostic_details))
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close),
                    modifier = Modifier.size(16.dp))
            }
        }
    }
}
