package dev.termlink.product

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.termlink.harness.R
import dev.termlink.terminal.api.TerminalSize
import dev.termlink.terminal.api.TerminalViewportMetrics
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// This is the exact IME-only padding allocated by the session scaffold, after
// navigation/bottom-bar overlap. The actual View has already excluded the dock.
internal val LocalSessionImeAvoidancePixels = compositionLocalOf { 0 }

internal fun viewportWithKeyboardHidden(
    measured: TerminalViewportMetrics?,
    imeAvoidancePixels: Int,
): TerminalViewportMetrics? {
    require(imeAvoidancePixels >= 0)
    measured ?: return null
    val height = measured.heightPx.toLong() + imeAvoidancePixels
    if (height > Int.MAX_VALUE || !measured.cellHeightPx.isFinite() || measured.cellHeightPx <= 0) return null
    val rows = kotlin.math.floor(height.toFloat() / measured.cellHeightPx).toInt()
    if (rows !in 2..1000) return null
    return measured.copy(size = TerminalSize(measured.size.columns, rows), heightPx = height.toInt())
}

/**
 * Decides whether opening / controlling a CLI session on mobile should proactively
 * request a phone-window resize. Avoids redundant RPCs when the terminal already matches.
 */
internal fun shouldAutoFitTerminalWindow(
    autoFitEnabled: Boolean,
    controlling: Boolean,
    currentSize: TerminalSize?,
    target: TerminalViewportMetrics?,
): Boolean {
    if (!autoFitEnabled || !controlling || target == null) return false
    if (target.size.columns !in 2..1000 || target.size.rows !in 2..1000) return false
    return currentSize == null || currentSize != target.size
}

@Composable
internal fun SessionWindowSizeMenuItems(
    sessionId: UUID,
    metrics: TerminalViewportMetrics?,
    enabled: Boolean,
    autoFitPhoneWindow: Boolean,
    onAutoFitPhoneWindowChanged: (Boolean) -> Unit,
    onResize: suspend (UUID, TerminalViewportMetrics?) -> TerminalSize,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(sessionId) { mutableStateOf(false) }
    var result by remember(sessionId) { mutableStateOf<String?>(null) }
    fun request(restore: Boolean) {
        if (busy || !enabled || !restore && metrics == null) return
        busy = true
        result = null
        scope.launch {
            try {
                val size = onResize(sessionId, if (restore) null else metrics)
                result = context.getString(R.string.session_resize_applied, size.columns, size.rows)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                result = context.getString(resizeErrorResource(error.message))
                Toast.makeText(context, result, Toast.LENGTH_LONG).show()
            } finally { busy = false }
        }
    }
    val feedback = if (busy) stringResource(R.string.session_resize_pending) else result
        ?: if (!enabled) stringResource(R.string.session_resize_control_required) else null
    CloudMenuDivider()
    CloudMenuSectionHeader(stringResource(R.string.session_window_size_title))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = CloudMenuRowHeight)
            .toggleable(
                value = autoFitPhoneWindow,
                role = Role.Switch,
                onValueChange = { next ->
                    onAutoFitPhoneWindowChanged(next)
                    if (next && enabled && metrics != null) request(false)
                },
            )
            .padding(horizontal = CloudMenuHorizontalPadding)
            .testTag("session-auto-fit:$sessionId"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.session_resize_auto_fit),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        CloudMenuCompactSwitch(checked = autoFitPhoneWindow)
    }
    DropdownMenuItem(
        text = { Text(stringResource(R.string.session_resize_fit), style = MaterialTheme.typography.bodyMedium) },
        trailingIcon = {
            // Reuse the preview slot so result text never adds a row or changes the popup width.
            Text(feedback ?: metrics?.let { stringResource(R.string.session_resize_preview, it.size.columns, it.size.rows) }
                ?: stringResource(R.string.session_resize_unmeasured),
                modifier = Modifier.width(104.dp).semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("session-resize-result:$sessionId"),
                style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        contentPadding = CloudMenuItemPadding,
        modifier = Modifier.height(CloudMenuRowHeight).testTag("session-resize-fit:$sessionId"),
        enabled = enabled && !busy && metrics != null,
        onClick = { request(false) },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.session_resize_restore), style = MaterialTheme.typography.bodyMedium) },
        contentPadding = CloudMenuItemPadding,
        modifier = Modifier.height(CloudMenuRowHeight).testTag("session-resize-restore:$sessionId"),
        enabled = enabled && !busy,
        onClick = { request(true) },
    )
}

internal fun resizeErrorResource(reason: String?): Int = when (reason) {
    "RESIZE_UNSUPPORTED" -> R.string.session_resize_upgrade
    "RESIZE_SERVER_UPGRADE_REQUIRED" -> R.string.session_resize_server_upgrade
    "WINDOW_RESIZE_UNSUPPORTED" -> R.string.session_resize_window_unsupported
    "NO_DESKTOP_SIZE" -> R.string.session_resize_no_restore
    "CONTROL_LEASE_REJECTED", "LOCAL_INPUT_PRIORITY", "RESIZE_INTERRUPTED" -> R.string.session_resize_control_lost
    "RESIZE_TIMEOUT" -> R.string.session_resize_timeout
    "RESIZE_BUSY" -> R.string.session_resize_busy
    "RESIZE_EXPIRED", "RESIZE_EXPIRED_OR_INVALID" -> R.string.session_resize_expired
    else -> R.string.session_resize_failed
}
