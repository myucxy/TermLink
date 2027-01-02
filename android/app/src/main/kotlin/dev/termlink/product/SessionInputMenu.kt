package dev.termlink.product

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import dev.termlink.harness.R
import java.util.UUID

internal val CloudMenuWidth = 288.dp
internal val CloudMenuHorizontalPadding = 12.dp
internal val CloudMenuRowHeight = 34.dp
internal val CloudMenuIconSize = 17.dp
internal val CloudMenuItemPadding = PaddingValues(horizontal = CloudMenuHorizontalPadding, vertical = 0.dp)

private const val TOUCH_MOUSE_SESSIONS = "touch_mouse_sessions"
private const val WHEEL_ON_LEFT = "terminal_wheel_on_left"
private const val AUTO_FIT_PHONE_WINDOW = "terminal_auto_fit_phone_window"
private fun Context.inputPreferences() = getSharedPreferences("termlink_product_preferences", Context.MODE_PRIVATE)

internal fun loadWheelOnLeft(context: Context): Boolean = context.inputPreferences().getBoolean(WHEEL_ON_LEFT, false)

internal fun saveWheelOnLeft(context: Context, onLeft: Boolean) {
    context.inputPreferences().edit { putBoolean(WHEEL_ON_LEFT, onLeft) }
}

internal fun loadAutoFitPhoneWindow(context: Context): Boolean =
    context.inputPreferences().getBoolean(AUTO_FIT_PHONE_WINDOW, true)

internal fun saveAutoFitPhoneWindow(context: Context, enabled: Boolean) {
    context.inputPreferences().edit { putBoolean(AUTO_FIT_PHONE_WINDOW, enabled) }
}

@Composable
internal fun rememberWheelOnLeft(context: Context): State<Boolean> {
    val preferences = remember(context) { context.inputPreferences() }
    val state = remember(preferences) { mutableStateOf(preferences.getBoolean(WHEEL_ON_LEFT, false)) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == WHEEL_ON_LEFT || key == null) state.value = preferences.getBoolean(WHEEL_ON_LEFT, false)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        state.value = preferences.getBoolean(WHEEL_ON_LEFT, false)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}

@Composable
internal fun rememberAutoFitPhoneWindow(context: Context): State<Boolean> {
    val preferences = remember(context) { context.inputPreferences() }
    val state = remember(preferences) { mutableStateOf(preferences.getBoolean(AUTO_FIT_PHONE_WINDOW, true)) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == AUTO_FIT_PHONE_WINDOW || key == null) {
                state.value = preferences.getBoolean(AUTO_FIT_PHONE_WINDOW, true)
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        state.value = preferences.getBoolean(AUTO_FIT_PHONE_WINDOW, true)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}

internal fun loadTouchMouseEnabled(context: Context, sessionId: UUID): Boolean =
    context.inputPreferences().getStringSet(TOUCH_MOUSE_SESSIONS, emptySet()).orEmpty().contains(sessionId.toString())

internal fun saveTouchMouseEnabled(context: Context, sessionId: UUID, enabled: Boolean) {
    val preferences = context.inputPreferences()
    val sessions = preferences.getStringSet(TOUCH_MOUSE_SESSIONS, emptySet()).orEmpty().toMutableSet()
    if (enabled) sessions.add(sessionId.toString()) else sessions.remove(sessionId.toString())
    preferences.edit().putStringSet(TOUCH_MOUSE_SESSIONS, sessions).apply()
}

internal fun retainTouchMouseSessions(context: Context, sessionIds: List<String>) {
    val preferences = context.inputPreferences()
    val sessions = preferences.getStringSet(TOUCH_MOUSE_SESSIONS, emptySet()).orEmpty()
    preferences.edit().putStringSet(TOUCH_MOUSE_SESSIONS, sessions.intersect(sessionIds.toSet())).apply()
}

@Composable
internal fun CloudMenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 2.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )
}

@Composable
internal fun CloudMenuSectionHeader(title: String) {
    Text(
        title,
        modifier = Modifier
            .padding(start = CloudMenuHorizontalPadding, end = CloudMenuHorizontalPadding, top = 4.dp, bottom = 2.dp)
            .semantics { heading() },
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
    )
}

@Composable
internal fun CloudMenuCompactSwitch(
    checked: Boolean,
    enabled: Boolean = true,
) {
    val alpha = if (enabled) 1f else 0.38f
    val trackColor = (if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
        .copy(alpha = alpha)
    val borderColor = (if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
        .copy(alpha = alpha)
    val thumbColor = (if (checked) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
        .copy(alpha = alpha)
    Box(
        modifier = Modifier
            .width(34.dp)
            .height(19.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(1.dp, borderColor, CircleShape)
            .padding(2.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .size(15.dp)
                .clip(CircleShape)
                .background(thumbColor),
        )
    }
}

@Composable
internal fun SessionInputMenuItems(
    controlling: Boolean,
    mouseReporting: Boolean,
    touchMouseEnabled: Boolean,
    onTouchMouseChanged: (Boolean) -> Unit,
    wheelOnLeft: Boolean,
    onWheelSideChanged: (Boolean) -> Unit,
) {
    var showHelp by remember { mutableStateOf(false) }
    val mouseToggleEnabled = touchMouseEnabled || controlling && mouseReporting
    CloudMenuDivider()
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = CloudMenuRowHeight)
            .toggleable(value = touchMouseEnabled, enabled = mouseToggleEnabled,
                role = Role.Switch, onValueChange = onTouchMouseChanged)
            .padding(horizontal = CloudMenuHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.session_touch_mouse),
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (mouseToggleEnabled) 1f else 0.38f))
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { showHelp = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Filled.HelpOutline,
                    contentDescription = stringResource(R.string.session_input_title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp))
            }
        }
        CloudMenuCompactSwitch(checked = touchMouseEnabled, enabled = mouseToggleEnabled)
    }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp)
            .padding(horizontal = CloudMenuHorizontalPadding, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(stringResource(R.string.session_wheel_side), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.session_wheel_side_hint), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        ) {
            Row(
                modifier = Modifier.width(IntrinsicSize.Max).selectableGroup().padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                listOf(true, false).forEach { onLeft ->
                    val selected = wheelOnLeft == onLeft
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .widthIn(min = 34.dp)
                            .height(24.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primaryContainer
                                else androidx.compose.ui.graphics.Color.Transparent,
                            )
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { onWheelSideChanged(onLeft) },
                            )
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(if (onLeft) R.string.session_wheel_left else R.string.session_wheel_right),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
    if (showHelp) AlertDialog(
        onDismissRequest = { showHelp = false },
        title = { Text(stringResource(R.string.session_input_title)) },
        text = { Text(stringResource(when {
            !controlling -> R.string.session_input_read_only
            !mouseReporting -> R.string.session_mouse_unavailable
            touchMouseEnabled -> R.string.session_mouse_enabled_detail
            else -> R.string.session_mouse_disabled_detail
        })) },
        confirmButton = { TextButton(onClick = { showHelp = false }) {
            Text(stringResource(android.R.string.ok))
        } },
    )
}
