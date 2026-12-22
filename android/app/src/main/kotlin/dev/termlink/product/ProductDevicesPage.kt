package dev.termlink.product

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LaptopWindows
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.termlink.model.PcCapabilityIds
import dev.termlink.model.PcSummary
import dev.termlink.harness.R
import dev.termlink.model.SessionSummary
import dev.termlink.model.TerminalCommandCapability
import dev.termlink.model.isPcAgent
import dev.termlink.network.production.TermLinkApiException
import java.time.LocalTime
import kotlinx.coroutines.delay

/** Defensive fallback for stale deep links into removed product surfaces. */
@Composable
internal fun HiddenProductDestinationPage() {
    // Do not render membership, quota, billing, trust, or pairing content.
    Spacer(Modifier.height(1.dp))
}

@Composable
private fun PrimaryHomeHeader(onOpenDownloads: () -> Unit) {
    val greetingPeriod by produceState(initialValue = homeGreetingPeriod(LocalTime.now().hour)) {
        while (true) {
            val now = LocalTime.now()
            value = homeGreetingPeriod(now.hour)
            val delayUntilNextMinute = (
                (60L - now.second) * 1_000L - now.nano / 1_000_000L
            ).coerceAtLeast(250L)
            delay(delayUntilNextMinute)
        }
    }
    val greeting = when (greetingPeriod) {
        HomeGreetingPeriod.MORNING -> R.string.home_greeting_morning
        HomeGreetingPeriod.AFTERNOON -> R.string.home_greeting_afternoon
        HomeGreetingPeriod.EVENING -> R.string.home_greeting_evening
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(greeting), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
            Text(stringResource(R.string.home_title), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        }
        IconButton(onClick = onOpenDownloads, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.Download, contentDescription = stringResource(R.string.action_download_center), modifier = Modifier.size(30.dp))
        }
    }
}

@Composable
internal fun DevicesPage(
    aiWorkspace: AiWorkspace,
    onOpenAi: () -> Unit,
    foreground: Boolean,
    onOpenRemoteShell: (java.util.UUID, String, TerminalCommandCapability) -> Unit,
    snapshot: ProductSnapshot,
    expandedPcIds: Set<String>,
    onTogglePcExpanded: (java.util.UUID) -> Unit,
    onOpenSession: (java.util.UUID) -> Unit,
    onOpenDownloads: () -> Unit,
    onBrowsePc: (PcSummary) -> Unit,
    agentUpdateState: AgentUpdateUiState,
    onAgentUpdateRequested: (PcSummary) -> Unit,
    onAgentUpdateDetails: (PcSummary) -> Unit,
    onDismissAgentUpdateNotice: (java.util.UUID) -> Unit,
    onStopSessionRequested: (java.util.UUID) -> Unit,
    onDeleteSessionRequested: (java.util.UUID) -> Unit,
    onDeleteInactiveSessionsRequested: (PcSummary) -> Unit,
) {
    PrimaryHomeHeader(onOpenDownloads = onOpenDownloads)
    val agentUpdateStates = agentUpdateState.devices
    val pcs = visibleAgentUpdatePcs(snapshot, agentUpdateStates)
    val offline = snapshot.pcs.filter { pc -> !pc.online && pc.id !in agentUpdateStates && snapshot.devices.any { it.id == pc.deviceId && it.type.isPcAgent() } }
    if (offline.isNotEmpty()) {
        var showOffline by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { showOffline = !showOffline }) { Text(stringResource(R.string.devices_unavailable_count, offline.size)) }
        if (showOffline) Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text(offline.joinToString("、") { it.name }, style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.devices_unavailable_detail), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (pcs.isEmpty()) {
        EmptyState(
            icon = Icons.Filled.Devices,
            title = if (snapshot.signedIn) stringResource(R.string.empty_no_devices) else stringResource(R.string.empty_sign_in_devices),
            detail = if (snapshot.signedIn) {
                stringResource(R.string.server_devices_empty_copy)
            } else {
                stringResource(R.string.empty_sign_in_devices)
            },
            actionLabel = null,
            onAction = {},
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            pcs.forEach { pc ->
                val update = agentUpdateStates[pc.id]
                val updating = update?.blocksPcActions() == true
                val sessions = visibleDeviceCliSessions(snapshot, pc)
                val pcKey = pc.id.toString()
                PcRow(
                    pc = pc,
                    sessions = sessions,
                    sessionTitles = snapshot.sessionTitles,
                    expanded = pcKey in expandedPcIds,
                    catalogConfirmed = !updating && pc.id !in snapshot.pcSessionCatalogErrors,
                    onToggleExpanded = { onTogglePcExpanded(pc.id) },
                    onOpenSession = onOpenSession,
                    onBrowseFiles = if (!updating && pc.online && PcCapabilityIds.FILE_OPERATIONS_V1 in pc.capabilities) {
                        { onBrowsePc(pc) }
                    } else {
                        null
                    },
                    onStopSessionRequested = onStopSessionRequested,
                    onDeleteSessionRequested = onDeleteSessionRequested,
                    onDeleteInactiveSessions = { onDeleteInactiveSessionsRequested(pc) },
                    onAgentUpdate = if (PcCapabilityIds.REMOTE_AGENT_UPDATE_V1 in pc.capabilities) {
                        { onAgentUpdateRequested(pc) }
                    } else null,
                    agentUpdate = update,
                    onAgentUpdateDetails = { onAgentUpdateDetails(pc) },
                    onDismissAgentUpdateNotice = if (pc.id !in agentUpdateState.hiddenNotices) {
                        { onDismissAgentUpdateNotice(pc.id) }
                    } else null,
                    agentUpdateAvailable = agentUpdateState.offers[pc.id]?.isUpdateAvailableFor(pc, update) == true,
                    inactiveSessionCount = snapshot.inactiveSessionIds(pc.id).size,
                    aiContent = {
                        DeviceSessionActions(aiWorkspace, pc, snapshot.remoteFileBrowser.openingCommandId != null,
                            available = !updating,
                            { onBrowsePc(pc) }, onOpenAi, onOpenRemoteShell)
                        AiDeviceSessions(aiWorkspace, pc, pcKey in expandedPcIds, foreground, onOpenAi)
                    },
                )
                snapshot.pcSessionCatalogErrors[pc.id]?.let { error ->
                    Text(
                        stringResource(when (error) {
                            "UPGRADE_REQUIRED" -> R.string.pc_catalog_upgrade_required
                            "TIMEOUT" -> R.string.pc_catalog_timeout
                            else -> R.string.pc_catalog_unavailable
                        }),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    // Keep the final row clear of the transparent 48 dp refresh touch target.
    Spacer(Modifier.height(56.dp))
}

@Composable
private fun AgentUpdateProgressBar(state: AgentUpdateDialogState.Running) {
    if (state.progress.terminal) return
    if (state.progress.phase == "DOWNLOADING" && !state.refreshing) {
        LinearProgressIndicator(progress = { state.progress.progressPercent / 100f }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun agentUpdateStatusText(progress: AgentUpdateProgress): String {
    if (progress.status == "SUCCEEDED" && !progress.observedAgentVersion.isNullOrBlank())
        return stringResource(R.string.agent_update_installed_version, progress.observedAgentVersion)
    return stringResource(when (progress.status) {
    "SUCCEEDED" -> R.string.agent_update_succeeded
    "ROLLED_BACK" -> R.string.agent_update_rolled_back
    "ROLLBACK_FAILED" -> R.string.agent_update_rollback_failed
    "CANCELLED" -> R.string.agent_update_cancelled
    "FAILED", "EXPIRED" -> R.string.agent_update_failed
    else -> R.string.agent_update_in_progress
    })
}

@Composable
private fun AgentUpdateCard(state: AgentUpdateDialogState, pc: PcSummary, onDetails: () -> Unit, onDismiss: () -> Unit) {
    if (state is AgentUpdateDialogState.Offer) return
    val running = state as? AgentUpdateDialogState.Running
    val progress = running?.progress
    val title = when (state) {
        is AgentUpdateDialogState.Running -> agentUpdateStatusText(state.progress)
        is AgentUpdateDialogState.Starting -> stringResource(R.string.agent_update_starting)
        is AgentUpdateDialogState.Loading -> stringResource(R.string.agent_update_checking)
        is AgentUpdateDialogState.Failure -> stringResource(R.string.agent_update_status_unavailable)
        is AgentUpdateDialogState.Offer -> return
    }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("agent-update-card-${pc.id}").padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                color = if (progress?.status in setOf("FAILED", "ROLLBACK_FAILED", "EXPIRED")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            if (state.canDismissNotice()) {
                TextButton(onClick = onDetails, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.agent_update_view_result))
                }
                IconButton(onClick = onDismiss,
                    modifier = Modifier.size(48.dp).testTag("agent-update-dismiss-${pc.id}")) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.agent_update_dismiss_notice))
                }
            }
        }
        val target = progress?.targetVersion ?: (state as? AgentUpdateDialogState.Starting)?.eligibility?.targetVersion
        target?.let { Text(stringResource(R.string.agent_update_target_version, it), style = MaterialTheme.typography.bodySmall) }
        when {
            running != null -> {
                val value = running.progress
                AgentUpdateProgressBar(running)
                if (!value.terminal) Text(when {
                    running.cancelling -> stringResource(R.string.agent_update_cancelling)
                    running.refreshing -> stringResource(R.string.agent_update_status_refreshing)
                    !pc.online -> stringResource(R.string.agent_update_waiting_reconnect)
                    value.phase == "DOWNLOADING" -> stringResource(R.string.agent_update_progress, agentUpdatePhaseText(value.phase), value.progressPercent)
                    else -> agentUpdatePhaseText(value.phase)
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (progress?.status == "ROLLED_BACK") Text(stringResource(R.string.agent_update_restored_version,
                    progress.observedAgentVersion ?: progress.currentVersion), style = MaterialTheme.typography.bodySmall)
            }
            state is AgentUpdateDialogState.Starting || state is AgentUpdateDialogState.Loading -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun AgentUpdateDialog(
    state: AgentUpdateDialogState,
    onDismiss: () -> Unit,
    onInstall: (AgentUpdateDialogState.Offer) -> Unit,
    onCancel: (AgentUpdateDialogState.Running) -> Unit,
) {
    val title = when (state) {
        is AgentUpdateDialogState.Loading -> stringResource(R.string.agent_update_checking)
        is AgentUpdateDialogState.Offer -> if (state.eligibility.eligible) {
            stringResource(R.string.agent_update_confirm_title, state.pc.name)
        } else {
            stringResource(R.string.agent_update_unavailable_title)
        }
        is AgentUpdateDialogState.Starting -> stringResource(R.string.agent_update_starting)
        is AgentUpdateDialogState.Running -> agentUpdateStatusText(state.progress)
        is AgentUpdateDialogState.Failure -> stringResource(R.string.agent_update_request_failed)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("agent-update-dialog"),
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (state) {
                    is AgentUpdateDialogState.Loading -> {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        Text(stringResource(R.string.agent_update_checking_copy, state.pc.agentVersion))
                    }
                    is AgentUpdateDialogState.Offer -> {
                        val offer = state.eligibility
                        if (offer.eligible) {
                            Text(
                                stringResource(
                                    R.string.agent_update_versions,
                                    offer.currentVersion,
                                    offer.targetVersion.orEmpty(),
                                    offer.targetBuild ?: 0L,
                                ),
                            )
                            if (!offer.releaseNotes.isNullOrBlank()) Text(offer.releaseNotes)
                            Text(
                                stringResource(
                                    R.string.agent_update_session_warning,
                                    offer.activeSessionCount,
                                ),
                                color = MaterialTheme.colorScheme.error,
                            )
                            Text(stringResource(R.string.agent_update_rollback_copy))
                        } else {
                            Text(agentUpdateReasonText(offer.reasonCode))
                            Text(stringResource(R.string.agent_update_current_version, offer.currentVersion))
                        }
                    }
                    is AgentUpdateDialogState.Starting -> {
                        Text(state.pc.name)
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        Text(stringResource(R.string.agent_update_creating_job))
                        Text(stringResource(R.string.agent_update_minimize_copy))
                    }
                    is AgentUpdateDialogState.Running -> {
                        val progress = state.progress
                        Text(state.pc.name)
                        Text(stringResource(R.string.agent_update_target_version, progress.targetVersion))
                        AgentUpdateProgressBar(state)
                        if (!progress.terminal) Text(if (progress.phase == "DOWNLOADING") stringResource(R.string.agent_update_progress, agentUpdatePhaseText(progress.phase), progress.progressPercent)
                            else agentUpdatePhaseText(progress.phase))
                        progress.activeSessionCount?.let {
                            Text(stringResource(R.string.agent_update_active_sessions, it))
                        }
                        if (!progress.errorCode.isNullOrBlank()) {
                            Text(
                                stringResource(R.string.agent_update_error_code, progress.errorCode),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (progress.status == "ROLLED_BACK") {
                            Text(stringResource(R.string.agent_update_restored_version, progress.observedAgentVersion.orEmpty()))
                        }
                        if (!progress.cancelable && !progress.terminal) {
                            Text(stringResource(R.string.agent_update_cannot_cancel))
                        }
                        if (state.refreshing) Text(stringResource(R.string.agent_update_status_refreshing))
                        if (!progress.terminal) Text(stringResource(R.string.agent_update_minimize_copy))
                    }
                    is AgentUpdateDialogState.Failure -> {
                        val apiError = state.error as? TermLinkApiException
                        Text(
                            if (apiError != null) {
                                stringResource(
                                    R.string.agent_update_server_error,
                                    apiError.status,
                                    apiError.code,
                                    apiError.traceId ?: "-",
                                )
                            } else {
                                stringResource(R.string.agent_update_unknown_error)
                            },
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (state) {
                is AgentUpdateDialogState.Offer -> if (state.eligibility.eligible) {
                    Button(onClick = { onInstall(state) }) {
                        Text(stringResource(R.string.agent_update_confirm))
                    }
                } else {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
                }
                is AgentUpdateDialogState.Running -> TextButton(onClick = onDismiss) {
                    Text(stringResource(if (state.progress.terminal) R.string.action_close else R.string.agent_update_minimize))
                }
                is AgentUpdateDialogState.Loading,
                is AgentUpdateDialogState.Failure -> {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
                }
                is AgentUpdateDialogState.Starting -> TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.agent_update_minimize))
                }
            }
        },
        dismissButton = {
            when {
                state is AgentUpdateDialogState.Offer && state.eligibility.eligible -> {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_action_later)) }
                }
                state is AgentUpdateDialogState.Running && state.progress.cancelable -> {
                    TextButton(onClick = { onCancel(state) }, enabled = !state.cancelling) {
                        Text(stringResource(if (state.cancelling) R.string.agent_update_cancelling else R.string.agent_update_cancel))
                    }
                }
            }
        },
    )
}

@Composable
private fun agentUpdateReasonText(code: String?): String = when (code) {
    "PC_OFFLINE" -> stringResource(R.string.agent_update_reason_offline)
    "REMOTE_UPDATE_DISABLED" -> stringResource(R.string.agent_update_reason_routing_disabled)
    "REMOTE_UPDATE_UNSUPPORTED" -> stringResource(R.string.agent_update_reason_unsupported)
    "AGENT_VERSION_UNSUPPORTED" -> stringResource(R.string.agent_update_reason_seed_required)
    "UPDATE_NOT_AVAILABLE" -> stringResource(R.string.agent_update_reason_current)
    else -> stringResource(R.string.agent_update_reason_unknown, code ?: "-")
}

@Composable
private fun agentUpdatePhaseText(phase: String): String = when (phase) {
    "REQUESTED" -> stringResource(R.string.agent_update_phase_requested)
    "PRECHECKING" -> stringResource(R.string.agent_update_phase_prechecking)
    "DOWNLOADING" -> stringResource(R.string.agent_update_phase_downloading)
    "VERIFIED" -> stringResource(R.string.agent_update_phase_verified)
    "DRAINING_SESSIONS" -> stringResource(R.string.agent_update_phase_draining)
    "INSTALLING" -> stringResource(R.string.agent_update_phase_installing)
    "STARTING_NEW_AGENT" -> stringResource(R.string.agent_update_phase_starting_agent)
    "VERIFYING_CONNECTION" -> stringResource(R.string.agent_update_phase_verifying_connection)
    "ROLLING_BACK" -> stringResource(R.string.agent_update_phase_rolling_back)
    "SUCCEEDED" -> stringResource(R.string.agent_update_succeeded)
    "ROLLED_BACK" -> stringResource(R.string.agent_update_rolled_back)
    "ROLLBACK_FAILED" -> stringResource(R.string.agent_update_rollback_failed)
    else -> stringResource(R.string.agent_update_failed)
}

/**
 * Device-page projection. Repository state intentionally retains offline PCs
 * for session/history reconciliation; this surface shows only server-online
 * trusted PC Agents across all supported desktop platforms.
 */
internal fun visibleOnlineWindowsPcs(snapshot: ProductSnapshot): List<PcSummary> {
    val windowsDeviceIds = snapshot.devices.asSequence()
        .filter { it.type.isPcAgent() }
        .mapTo(hashSetOf()) { it.id }
    return snapshot.pcs.filter { it.online && it.deviceId in windowsDeviceIds }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun PcRow(
    pc: PcSummary,
    sessions: List<SessionSummary> = emptyList(),
    sessionTitles: Map<java.util.UUID, String> = emptyMap(),
    expanded: Boolean = false,
    catalogConfirmed: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    onOpenSession: ((java.util.UUID) -> Unit)? = null,
    onBrowseFiles: (() -> Unit)? = null,
    onAgentUpdate: (() -> Unit)? = null,
    agentUpdate: AgentUpdateDialogState? = null,
    onAgentUpdateDetails: () -> Unit = {},
    onDismissAgentUpdateNotice: (() -> Unit)? = null,
    agentUpdateAvailable: Boolean = false,
    onStopSessionRequested: ((java.util.UUID) -> Unit)? = null,
    onDeleteSessionRequested: ((java.util.UUID) -> Unit)? = null,
    onDeleteInactiveSessions: (() -> Unit)? = null,
    inactiveSessionCount: Int = 0,
    aiContent: @Composable () -> Unit = {},
) {
    var deviceMenuExpanded by remember { mutableStateOf(false) }
    val deviceMenuDescription = stringResource(R.string.device_menu_accessibility)
    val platformLabel = stringResource(
        when (pc.platform) {
            "linux" -> R.string.pc_platform_linux
            "macos" -> R.string.pc_platform_macos
            else -> R.string.pc_platform_windows
        },
    )
    fun toggleSessions() {
        if (sessions.isNotEmpty() || "ai_agent_v1" in pc.capabilities) onToggleExpanded?.invoke()
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ProductShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        enabled = onToggleExpanded != null || onBrowseFiles != null || onDeleteInactiveSessions != null || onAgentUpdate != null,
                        onClick = { toggleSessions() },
                        onLongClick = { deviceMenuExpanded = true },
                        onLongClickLabel = deviceMenuDescription,
                    )
                    .padding(start = 12.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        if (pc.platform == "windows") Icons.Filled.LaptopWindows else Icons.Filled.Terminal,
                        contentDescription = platformLabel,
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(pc.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            StatusDot(
                                color = if (pc.online) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                contentDescription = stringResource(if (pc.online) R.string.pc_online_accessibility else R.string.pc_offline_accessibility),
                            )
                        }
                        val updateAvailable = agentUpdateAvailable && onAgentUpdate != null
                        val versionLabel = stringResource(R.string.pc_agent_version, pc.agentVersion)
                        val routingLabel = stringResource(if (pc.remoteRoutingEnabled) R.string.pc_routing_detail else R.string.pc_routing_disabled, platformLabel)
                        val updateDescription = stringResource(R.string.agent_update_available)
                        val updateColor = MaterialTheme.colorScheme.secondary
                        Text(buildAnnotatedString {
                            append(versionLabel)
                            if (updateAvailable) {
                                append(" ")
                                appendInlineContent("agent-update", "↗")
                            }
                            append(" · ")
                            append(routingLabel)
                        },
                            inlineContent = mapOf("agent-update" to InlineTextContent(
                                Placeholder(16.sp, MaterialTheme.typography.bodySmall.fontSize, PlaceholderVerticalAlign.Center),
                            ) { Icon(Icons.Filled.NorthEast, contentDescription = null, tint = updateColor) }),
                            modifier = Modifier.fillMaxWidth().then(if (updateAvailable) Modifier
                                .testTag("agent-update-available-${pc.id}")
                                // Keep the hit box inside this line, clear of the device-name long press.
                                .pointerInput(onAgentUpdate) {
                                    detectTapGestures(onTap = { position ->
                                        if (position.x >= 0 && position.x < size.width && position.y >= 0 && position.y < size.height)
                                            onAgentUpdate?.invoke()
                                        else toggleSessions()
                                    },
                                        onLongPress = { deviceMenuExpanded = true })
                                }
                                .semantics(mergeDescendants = true) {
                                    role = Role.Button
                                    onClick(label = updateDescription) { onAgentUpdate?.invoke(); true }
                                }
                                else Modifier),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    if (sessions.isNotEmpty() || "ai_agent_v1" in pc.capabilities) {
                        IconButton(onClick = { toggleSessions() }, enabled = onToggleExpanded != null, modifier = Modifier.size(48.dp)) {
                            Icon(imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(if (expanded) R.string.action_collapse_sessions else R.string.action_expand_sessions),
                                modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                DropdownMenu(
                    expanded = deviceMenuExpanded,
                    onDismissRequest = { deviceMenuExpanded = false },
                ) {
                    onBrowseFiles?.let { browse ->
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_browse_files)) },
                            leadingIcon = { Icon(Icons.Filled.Folder, contentDescription = null) },
                            onClick = {
                                deviceMenuExpanded = false
                                browse()
                            },
                        )
                    }
                    onDeleteInactiveSessions?.let { cleanup ->
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_close_inactive_sessions, inactiveSessionCount)) },
                            leadingIcon = { Icon(Icons.Filled.DeleteSweep, contentDescription = null) },
                            enabled = inactiveSessionCount > 0,
                            onClick = {
                                deviceMenuExpanded = false
                                cleanup()
                            },
                        )
                    }
                    onAgentUpdate?.let { update ->
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.agent_update_action)) },
                            leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                            onClick = { deviceMenuExpanded = false; update() },
                        )
                    }
                }
            }
            if (onDismissAgentUpdateNotice != null) agentUpdate?.let { AgentUpdateCard(it, pc, onAgentUpdateDetails, onDismissAgentUpdateNotice) }
            aiContent()
            if (expanded && sessions.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 42.dp, end = 10.dp, top = 5.dp, bottom = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    sessions.forEach { session ->
                        val displayState = resolveSessionDisplayState(session, pc,
                            catalogError = if (catalogConfirmed) null else "UNCONFIRMED")
                        val active = displayState == SessionDisplayState.RUNNING_CONNECTED
                        val statusLabel = displayState.localizedLabel()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(ProductShape)
                                .clickable(
                                    enabled = catalogConfirmed && onOpenSession != null && isSessionTabOpenable(session, pc),
                                ) {
                                    onOpenSession?.invoke(session.id)
                                }
                                .padding(horizontal = 7.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StatusDot(
                                color = if (active) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                contentDescription = statusLabel,
                            )
                            Text(
                                displaySessionTitle(session, sessionTitles[session.id]),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                statusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (catalogConfirmed) when (sessionDestructiveAction(session.online)) {
                                SessionDestructiveAction.TERMINATE_ONLINE -> if (onStopSessionRequested != null) {
                                    IconButton(
                                        onClick = { onStopSessionRequested(session.id) },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Stop,
                                            contentDescription = stringResource(R.string.action_terminate_session),
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                                SessionDestructiveAction.DELETE_OFFLINE_RECORD -> if (onDeleteSessionRequested != null) {
                                    IconButton(
                                        onClick = { onDeleteSessionRequested(session.id) },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.DeleteForever,
                                            contentDescription = stringResource(R.string.action_delete_session),
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
