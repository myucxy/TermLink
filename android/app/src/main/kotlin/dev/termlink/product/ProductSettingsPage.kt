package dev.termlink.product

import android.graphics.Color as AndroidColor
import android.provider.Settings
import android.view.View
import android.view.KeyEvent as AndroidKeyEvent
import android.widget.Toast
import android.widget.TextView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.termlink.harness.R
import dev.termlink.harness.BuildConfig
import dev.termlink.terminal.api.TerminalTypefaceResolver
import dev.termlink.terminal.api.TerminalViewportEngine
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ActivityPage(
    snapshot: ProductSnapshot,
    onOpenHistory: () -> Unit,
) {
    PageHeader(stringResource(R.string.nav_activity), stringResource(R.string.page_activity_subtitle), Icons.Filled.Timeline)
    Text(
        stringResource(R.string.activity_device_local_label),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        stringResource(R.string.activity_device_local_copy),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ConnectionBanner(snapshot = snapshot)
    if (snapshot.activity.isEmpty()) {
        EmptyState(
            icon = Icons.Filled.Timeline,
            title = if (snapshot.signedIn) stringResource(R.string.empty_no_activity) else stringResource(R.string.empty_sign_in_activity),
            detail = stringResource(R.string.activity_device_local_copy),
            actionLabel = null,
            onAction = {},
        )
    } else {
        snapshot.activity.forEachIndexed { index, event ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            ActivityRow(event)
        }
    }
    OutlinedButton(onClick = onOpenHistory, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(Icons.Filled.History, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_view_history))
    }
}

@Composable
private fun ActivityRow(event: ActivityEntry) {
    val color = when (event.severity) {
        Severity.INFO -> MaterialTheme.colorScheme.primary
        Severity.SUCCESS -> MaterialTheme.colorScheme.secondary
        Severity.WARNING -> MaterialTheme.colorScheme.tertiary
        Severity.ERROR -> MaterialTheme.colorScheme.error
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Filled.Info, contentDescription = event.severity.name, tint = color)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(safeActivityDetail(event.title), style = MaterialTheme.typography.titleSmall)
            Text(safeActivityDetail(event.detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(formatInstant(event.occurredAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun HistoryPage(
    snapshot: ProductSnapshot,
    selectedHistoryId: String?,
    onHistorySelected: (HistoryEntry) -> Unit,
    onReplay: (HistoryEntry) -> Unit,
    historyEngine: (java.util.UUID) -> TerminalViewportEngine?,
    terminalPreferences: TerminalDisplayPreferences,
) {
    PageHeader(stringResource(R.string.nav_history), stringResource(R.string.page_history_subtitle), Icons.Filled.History)
    ConnectionBanner(snapshot = snapshot)
    if (snapshot.history.isEmpty()) {
        EmptyState(
            icon = Icons.Filled.History,
            title = if (snapshot.signedIn) stringResource(R.string.empty_no_history) else stringResource(R.string.empty_sign_in_history),
            detail = stringResource(R.string.server_history_empty_copy),
            actionLabel = null,
            onAction = {},
        )
        return
    }
    val selected = snapshot.history.firstOrNull { it.historyObject.id.toString() == selectedHistoryId }
        ?: snapshot.history.first()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        snapshot.history.forEach { entry ->
            FilterChip(
                selected = entry.historyObject.id == selected.historyObject.id,
                onClick = { onHistorySelected(entry) },
                label = { Text(entry.sessionLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Filled.History, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
    HistoryReplaySurface(
        entry = selected,
        engine = historyEngine(selected.historyObject.id),
        terminalPreferences = terminalPreferences,
        onReplay = onReplay,
    )
}

@Composable
private fun HistoryReplaySurface(
    entry: HistoryEntry,
    engine: TerminalViewportEngine?,
    terminalPreferences: TerminalDisplayPreferences,
    onReplay: (HistoryEntry) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ProductShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(entry.sessionLabel, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(
                            R.string.history_object_summary,
                            entry.historyObject.kind.localizedLabel(),
                            entry.historyObject.sizeBytes,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (entry.historyObject.kind == dev.termlink.model.HistoryObject.Kind.CHUNK) {
                    OutlinedButton(onClick = { onReplay(entry) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Filled.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_replay_output))
                    }
                }
            }
            if (entry.historyObject.kind == dev.termlink.model.HistoryObject.Kind.SNAPSHOT) {
                Text(
                    stringResource(R.string.snapshot_replay_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            HistoryTerminalSurface(engine = engine, terminalPreferences = terminalPreferences)
        }
    }
}

@Composable
private fun HistoryTerminalSurface(
    engine: TerminalViewportEngine?,
    terminalPreferences: TerminalDisplayPreferences,
) {
    val activeEngine = engine
    SideEffect {
        activeEngine?.applyTheme(productTerminalTheme(terminalPreferences))
        activeEngine?.setReadOnly(true)
    }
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
                ) ?: View(context)
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp)
                .clip(ProductShape)
                .background(Color(terminalPreferences.backgroundArgb)),
        )
    }
}

@Composable
internal fun SettingsPage(
    snapshot: ProductSnapshot,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onCheckForUpdate: () -> Unit,
    themePreference: ProductThemePreference,
    onThemePreferenceChanged: (ProductThemePreference) -> Unit,
    keepScreenOn: Boolean,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    terminalPreferences: TerminalDisplayPreferences,
    onTerminalPreferencesChanged: (TerminalDisplayPreferences) -> Unit,
    shortcutPreferences: TerminalShortcutPreferences,
    onShortcutPreferencesChanged: (TerminalShortcutPreferences) -> Unit,
) {
    PageHeader(stringResource(R.string.nav_settings), stringResource(R.string.page_settings_subtitle), Icons.Filled.Settings)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ProductShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.AccountCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    snapshot.accountLabel ?: stringResource(R.string.account_login_fallback),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SettingRow(
                icon = if (snapshot.isConnected()) Icons.Filled.Wifi else Icons.Filled.WifiOff,
                title = stringResource(R.string.settings_server_connection),
                detail = when (snapshot.connectionState) {
                    ProductConnectionState.CONNECTED -> stringResource(R.string.status_signed_in_last_sync)
                    ProductConnectionState.CONNECTING -> stringResource(R.string.status_signed_in_awaiting_sync)
                    ProductConnectionState.ERROR -> stringResource(R.string.connection_error_copy)
                    ProductConnectionState.CONFIGURED -> stringResource(R.string.status_endpoint_configured)
                    ProductConnectionState.SIGNED_OUT -> stringResource(R.string.status_server_not_configured)
                },
            )
            SettingRow(
                icon = Icons.Filled.CheckCircle,
                title = stringResource(R.string.settings_device_proof),
                detail = stringResource(R.string.settings_device_proof_copy),
            )
            SettingRow(
                icon = Icons.Filled.Lock,
                title = stringResource(R.string.settings_input_safety),
                detail = stringResource(R.string.terminal_waiting_lease),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (snapshot.signedIn) {
                    OutlinedButton(
                        onClick = onSignOut,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_sign_out))
                    }
                } else {
                    OutlinedButton(
                        onClick = onSignIn,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_sign_in))
                    }
                }
            }
        }
    }

    SettingsSectionHeader(
        title = stringResource(R.string.settings_appearance_title),
        subtitle = stringResource(R.string.settings_appearance_copy),
        icon = Icons.Filled.Settings,
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ProductShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProductThemePreference.entries.forEach { option ->
                FilterChip(
                    selected = themePreference == option,
                    onClick = { onThemePreferenceChanged(option) },
                    label = { Text(option.displayLabel()) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }

    SettingsSectionHeader(
        title = stringResource(R.string.settings_screen_title),
        subtitle = stringResource(R.string.settings_screen_copy),
        icon = Icons.Filled.LightMode,
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ProductShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onKeepScreenOnChanged(!keepScreenOn) }
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    stringResource(R.string.settings_keep_screen_on),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(R.string.settings_keep_screen_on_copy),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = keepScreenOn,
                onCheckedChange = onKeepScreenOnChanged,
            )
        }
    }

    SettingsSectionHeader(
        stringResource(R.string.settings_terminal_title),
        stringResource(R.string.settings_terminal_copy),
        Icons.Filled.Terminal,
    )
    TerminalDisplaySettings(
        preferences = terminalPreferences,
        onPreferencesChanged = onTerminalPreferencesChanged,
    )

    SettingsSectionHeader(
        stringResource(R.string.settings_shortcuts_title),
        stringResource(R.string.settings_shortcuts_copy),
        Icons.Filled.Terminal,
    )
    TerminalShortcutSettings(
        preferences = shortcutPreferences,
        onPreferencesChanged = onShortcutPreferencesChanged,
    )

    SettingsSectionHeader(
        title = stringResource(R.string.settings_about),
        subtitle = stringResource(R.string.settings_about_copy),
        icon = Icons.Filled.Info,
    )
    SettingsAboutCard(
        update = snapshot.updateStatus,
        onCheckForUpdate = onCheckForUpdate,
    )
}

@Composable
private fun SettingsSectionHeader(title: String, subtitle: String, icon: ImageVector) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(
            icon,
            contentDescription = title,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsAboutCard(
    update: ProductUpdateStatus,
    onCheckForUpdate: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ProductShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.settings_product_shell),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(
                            R.string.settings_version,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = onCheckForUpdate, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_check_updates))
                }
            }
            Text(
                when (update.decision) {
                    ProductUpdateDecision.NOT_CONFIGURED -> stringResource(R.string.update_not_configured)
                    ProductUpdateDecision.NO_UPDATE -> stringResource(R.string.update_no_update)
                    ProductUpdateDecision.OPTIONAL -> stringResource(R.string.update_optional, update.versionName ?: "-")
                    ProductUpdateDecision.REQUIRED -> stringResource(R.string.update_required, update.versionName ?: "-")
                    ProductUpdateDecision.ERROR -> stringResource(R.string.update_error)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (update.decision == ProductUpdateDecision.ERROR) {
                Text(
                    stringResource(R.string.update_error_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            update.releaseNotes?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                stringResource(R.string.settings_updates_copy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.settings_author),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.settings_author_name),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun TerminalDisplaySettings(
    preferences: TerminalDisplayPreferences,
    onPreferencesChanged: (TerminalDisplayPreferences) -> Unit,
) {
    val value = preferences.normalized
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val customFontAvailable = TerminalFontStore.hasCustomFont(context)
    val fontImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val imported = withContext(Dispatchers.IO) { TerminalFontStore.importFont(context, uri) }
                    onPreferencesChanged(
                        value.copy(
                            fontScheme = TerminalFontScheme.CUSTOM,
                            customFontDisplayName = imported.displayName,
                            customFontSha256 = imported.sha256,
                        ),
                    )
                    Toast.makeText(
                        context,
                        context.getString(R.string.settings_terminal_font_imported, imported.displayName),
                        Toast.LENGTH_SHORT,
                    ).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: TerminalFontImportException) {
                    val message = when (error.failure) {
                        TerminalFontImportFailure.EMPTY -> R.string.settings_terminal_font_error_empty
                        TerminalFontImportFailure.TOO_LARGE -> R.string.settings_terminal_font_error_too_large
                        TerminalFontImportFailure.UNSUPPORTED_FORMAT ->
                            R.string.settings_terminal_font_error_unsupported
                        TerminalFontImportFailure.INVALID_FONT -> R.string.settings_terminal_font_error_invalid
                        TerminalFontImportFailure.UNREADABLE -> R.string.settings_terminal_font_error_unreadable
                    }
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                } catch (_: Exception) {
                    Toast.makeText(
                        context,
                        R.string.settings_terminal_font_error_unreadable,
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ProductShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.settings_terminal_font_scheme),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TerminalFontScheme.entries.forEach { scheme ->
                    FilterChip(
                        selected = value.fontScheme == scheme,
                        onClick = {
                            if (scheme == TerminalFontScheme.CUSTOM && !customFontAvailable) {
                                fontImporter.launch(TerminalFontStore.acceptedMimeTypes)
                            } else {
                                onPreferencesChanged(value.copy(fontScheme = scheme))
                            }
                        },
                        label = { Text(scheme.displayLabel()) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            Text(
                when (value.fontScheme) {
                    TerminalFontScheme.CUSTOM -> stringResource(
                        R.string.settings_terminal_font_active_custom,
                        value.customFontDisplayName ?: stringResource(R.string.settings_terminal_font_custom),
                    )
                    else -> stringResource(
                        R.string.settings_terminal_font_active,
                        value.fontScheme.displayLabel(),
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { fontImporter.launch(TerminalFontStore.acceptedMimeTypes) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(
                        stringResource(
                            if (customFontAvailable) R.string.settings_terminal_font_replace
                            else R.string.settings_terminal_font_import,
                        ),
                    )
                }
                if (customFontAvailable) {
                    TextButton(
                        onClick = {
                            if (TerminalFontStore.removeCustomFont(context)) {
                                onPreferencesChanged(
                                    value.copy(
                                        fontScheme = TerminalFontScheme.BUNDLED_NERD_FONT,
                                        customFontDisplayName = null,
                                        customFontSha256 = null,
                                    ),
                                )
                            } else {
                                Toast.makeText(
                                    context,
                                    R.string.settings_terminal_font_remove_failed,
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.settings_terminal_font_remove))
                    }
                }
            }
            Text(
                stringResource(R.string.settings_terminal_font_local_copy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            key(value.fontScheme, value.customFontSha256) {
                AndroidView(
                    factory = { previewContext ->
                        TextView(previewContext).apply {
                            textSize = 16f
                            setPadding(16, 14, 16, 14)
                        }
                    },
                    update = { preview ->
                        preview.text = context.getString(R.string.settings_terminal_font_preview)
                        preview.typeface = TerminalTypefaceResolver.resolve(
                            context,
                            terminalFontFamilyHint(value.fontScheme),
                        )
                        preview.setTextColor(value.foregroundArgb)
                        preview.setBackgroundColor(value.backgroundArgb)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp)),
                )
            }
            Text(
                stringResource(R.string.settings_terminal_font_size, value.fontSizeSp),
                style = MaterialTheme.typography.titleSmall,
            )
            Slider(
                value = value.fontSizeSp,
                onValueChange = { onPreferencesChanged(value.copy(fontSizeSp = it)) },
                valueRange = 10f..24f,
                steps = 13,
            )
            Text(
                stringResource(R.string.settings_terminal_line_spacing, value.lineSpacingMultiplier),
                style = MaterialTheme.typography.titleSmall,
            )
            Slider(
                value = value.lineSpacingMultiplier,
                onValueChange = { onPreferencesChanged(value.copy(lineSpacingMultiplier = it)) },
                valueRange = 0.8f..1.8f,
                steps = 9,
            )
            TerminalColorPickerSetting(
                title = stringResource(R.string.settings_terminal_foreground),
                argb = value.foregroundArgb,
                onArgbChanged = { onPreferencesChanged(value.copy(foregroundArgb = it)) },
            )
            TerminalColorPickerSetting(
                title = stringResource(R.string.settings_terminal_background),
                argb = value.backgroundArgb,
                onArgbChanged = { onPreferencesChanged(value.copy(backgroundArgb = it)) },
            )
        }
    }
}

@Composable
private fun TerminalColorPickerSetting(
    title: String,
    argb: Int,
    onArgbChanged: (Int) -> Unit,
) {
    var pickerOpen by rememberSaveable(title) { mutableStateOf(false) }
    OutlinedButton(
        onClick = { pickerOpen = true },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color(argb))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(7.dp)),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    terminalColorHex(argb),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(stringResource(R.string.settings_color_picker_action))
        }
    }
    if (pickerOpen) {
        TerminalColorPickerDialog(
            title = title,
            initialArgb = argb,
            onDismiss = { pickerOpen = false },
            onConfirm = {
                onArgbChanged(it)
                pickerOpen = false
            },
        )
    }
}

@Composable
private fun TerminalColorPickerDialog(
    title: String,
    initialArgb: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val initialHsv = remember(initialArgb) { terminalColorHsv(initialArgb) }
    var hue by remember(initialArgb) { mutableStateOf(initialHsv[0]) }
    var saturation by remember(initialArgb) { mutableStateOf(initialHsv[1]) }
    var brightness by remember(initialArgb) { mutableStateOf(initialHsv[2]) }
    val selectedArgb = opaqueArgbFromHsv(hue, saturation, brightness)
    val hueColors = remember {
        (0..6).map { step -> Color(opaqueArgbFromHsv(step * 60f, 1f, 1f)) }
    }

    fun selectArgb(argb: Int) {
        val hsv = terminalColorHsv(argb)
        hue = hsv[0]
        saturation = hsv[1]
        brightness = hsv[2]
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(selectedArgb))
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
                    )
                    Column {
                        Text(terminalColorHex(selectedArgb), style = MaterialTheme.typography.titleSmall)
                        Text(
                            stringResource(R.string.settings_color_picker_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .pointerInput(hue) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                fun update(position: Offset) {
                                    saturation = (position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    brightness = (1f - position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                }
                                update(down.position)
                                var pressed = true
                                while (pressed) {
                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                    if (change == null) {
                                        pressed = false
                                    } else {
                                        if (change.pressed) update(change.position)
                                        change.consume()
                                        pressed = change.pressed
                                    }
                                }
                            }
                        },
                ) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            listOf(Color.White, Color(opaqueArgbFromHsv(hue, 1f, 1f))),
                        ),
                    )
                    drawRect(brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                    val marker = Offset(saturation * size.width, (1f - brightness) * size.height)
                    drawCircle(Color.Black.copy(alpha = 0.85f), radius = 10.dp.toPx(), center = marker)
                    drawCircle(Color.White, radius = 8.dp.toPx(), center = marker, style = Stroke(2.dp.toPx()))
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                fun update(position: Offset) {
                                    hue = (position.x / size.width.coerceAtLeast(1) * 360f).coerceIn(0f, 359.999f)
                                }
                                update(down.position)
                                var pressed = true
                                while (pressed) {
                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                    if (change == null) {
                                        pressed = false
                                    } else {
                                        if (change.pressed) update(change.position)
                                        change.consume()
                                        pressed = change.pressed
                                    }
                                }
                            }
                        },
                ) {
                    drawRect(brush = Brush.horizontalGradient(hueColors))
                    val markerX = hue / 360f * size.width
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.85f),
                        radius = 9.dp.toPx(),
                        center = Offset(markerX, size.height / 2f),
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 7.dp.toPx(),
                        center = Offset(markerX, size.height / 2f),
                        style = Stroke(2.dp.toPx()),
                    )
                }
                Text(
                    stringResource(R.string.settings_color_picker_presets),
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    terminalColorPresets.forEach { preset ->
                        val presetDescription = terminalColorHex(preset)
                        IconButton(
                            onClick = { selectArgb(preset) },
                            modifier = Modifier.semantics { contentDescription = presetDescription },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(preset))
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selectedArgb) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

private val terminalColorPresets = listOf(
    0xFF080B10.toInt(),
    0xFF121820.toInt(),
    0xFF263238.toInt(),
    0xFF465363.toInt(),
    0xFFE9EEF5.toInt(),
    0xFFFFFFFF.toInt(),
    0xFF9CB2FF.toInt(),
    0xFF65D6A1.toInt(),
    0xFFF1C96B.toInt(),
    0xFFFF8C91.toInt(),
    0xFFC99DEB.toInt(),
    0xFF6EDDE0.toInt(),
)

internal fun terminalColorHsv(argb: Int): FloatArray = FloatArray(3).also { hsv ->
    AndroidColor.colorToHSV(argb or 0xFF000000.toInt(), hsv)
}

internal fun opaqueArgbFromHsv(hue: Float, saturation: Float, brightness: Float): Int =
    AndroidColor.HSVToColor(
        floatArrayOf(
            hue.coerceIn(0f, 359.999f),
            saturation.coerceIn(0f, 1f),
            brightness.coerceIn(0f, 1f),
        ),
    )

internal fun terminalColorHex(argb: Int): String = "#%06X".format(Locale.ROOT, argb and 0x00FFFFFF)

@Composable
private fun TerminalShortcutSettings(
    preferences: TerminalShortcutPreferences,
    onPreferencesChanged: (TerminalShortcutPreferences) -> Unit,
) {
    val value = preferences.normalized
    var managerOpen by rememberSaveable { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ProductShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    stringResource(
                        R.string.settings_shortcuts_summary,
                        TerminalAction.entries.size,
                        value.customShortcuts.size,
                        stringResource(
                            if (value.dockLayout == TerminalShortcutDockLayout.ONE_ROW) {
                                R.string.shortcut_dock_layout_one_row
                            } else {
                                R.string.shortcut_dock_layout_two_rows
                            },
                        ),
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(R.string.settings_shortcuts_manager_copy),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = { managerOpen = true },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.shortcut_manage_action))
            }
        }
    }
    TerminalShortcutManagerHost(
        open = managerOpen,
        preferences = value,
        onPreferencesChanged = onPreferencesChanged,
        onDismiss = { managerOpen = false },
    )
}

@Composable
internal fun TerminalShortcutManagerHost(
    open: Boolean,
    preferences: TerminalShortcutPreferences,
    onPreferencesChanged: (TerminalShortcutPreferences) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!open) return
    val value = preferences.normalized
    var shortcutEditorOpen by rememberSaveable { mutableStateOf(false) }
    var editingShortcutId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorRowName by rememberSaveable { mutableStateOf(TerminalShortcutDockRow.TOP.name) }
    var deletedUndoSnapshot by remember { mutableStateOf<Pair<String, TerminalShortcutPreferences>?>(null) }

    fun closeEditor() {
        shortcutEditorOpen = false
        editingShortcutId = null
    }

    fun preferredNewRow(): TerminalShortcutDockRow {
        val rows = orderedTerminalCustomShortcutRows(value)
        return if (rows[TERMINAL_SHORTCUT_TOP_ROW].size <= rows[TERMINAL_SHORTCUT_BOTTOM_ROW].size) {
            TerminalShortcutDockRow.TOP
        } else {
            TerminalShortcutDockRow.BOTTOM
        }
    }

    if (!shortcutEditorOpen) {
        TerminalShortcutManagerDialog(
            preferences = value,
            deletedUndoLabel = deletedUndoSnapshot?.first,
            onUndoDelete = {
                deletedUndoSnapshot?.let { (_, previous) ->
                    onPreferencesChanged(previous.normalized)
                }
                deletedUndoSnapshot = null
            },
            onDismiss = {
                deletedUndoSnapshot = null
                onDismiss()
            },
            onLayoutChanged = { layout ->
                onPreferencesChanged(value.copy(dockLayout = layout).normalized)
            },
            onAddPreset = { preset ->
                if (value.customShortcuts.size >= MAX_CUSTOM_TERMINAL_SHORTCUTS) return@TerminalShortcutManagerDialog
                val shortcut = TerminalCustomShortcut(
                    id = "${preset.idPrefix}-${java.util.UUID.randomUUID().toString().take(8)}",
                    label = preset.label,
                    value = preset.combination,
                    type = preset.type,
                ).normalizedOrNull ?: return@TerminalShortcutManagerDialog
                deletedUndoSnapshot = null
                onPreferencesChanged(
                    placeTerminalCustomShortcut(
                        value.copy(customShortcuts = value.customShortcuts + shortcut),
                        shortcut.id,
                        preferredNewRow(),
                    ),
                )
            },
            onAdd = {
                editingShortcutId = null
                editorRowName = preferredNewRow().name
                shortcutEditorOpen = true
            },
            onEdit = { shortcut, row ->
                editingShortcutId = shortcut.id
                editorRowName = row.name
                shortcutEditorOpen = true
            },
            onMove = { shortcut, delta ->
                onPreferencesChanged(moveTerminalCustomShortcut(value, shortcut.id, delta))
            },
            onMoveToRow = { shortcut, row ->
                onPreferencesChanged(placeTerminalCustomShortcut(value, shortcut.id, row))
            },
        )
    } else {
        val editingShortcut = editingShortcutId?.let { id ->
            value.customShortcuts.firstOrNull { it.id == id }
        }
        val existingCombinationKeys = remember(value.customShortcuts, editingShortcut?.id) {
            buildSet {
                terminalCombinationLookupKey("Ctrl+c")?.let(::add)
                value.customShortcuts
                    .filter { it.id != editingShortcut?.id }
                    .mapNotNull { terminalShortcutLookupKey(it.type, it.value) }
                    .forEach(::add)
            }
        }
        TerminalShortcutEditorDialog(
            initialShortcut = editingShortcut,
            initialRow = TerminalShortcutDockRow.valueOf(editorRowName),
            showDockRow = value.dockLayout == TerminalShortcutDockLayout.TWO_ROWS,
            existingCombinationKeys = existingCombinationKeys,
            onDismiss = ::closeEditor,
            onConfirm = { label, type, shortcutValue, row ->
                val shortcut = TerminalCustomShortcut(
                    id = editingShortcut?.id ?: java.util.UUID.randomUUID().toString(),
                    label = label,
                    value = shortcutValue,
                    type = type,
                ).normalizedOrNull
                if (shortcut != null) {
                    val nextShortcuts = if (editingShortcut == null) {
                        value.customShortcuts + shortcut
                    } else {
                        value.customShortcuts.map { current ->
                            if (current.id == editingShortcut.id) shortcut else current
                        }
                    }
                    deletedUndoSnapshot = null
                    onPreferencesChanged(
                        placeTerminalCustomShortcut(
                            value.copy(customShortcuts = nextShortcuts),
                            shortcut.id,
                            row,
                        ),
                    )
                }
                closeEditor()
            },
            onDelete = editingShortcut?.let { shortcut ->
                {
                    deletedUndoSnapshot = shortcut.displayLabel to value
                    onPreferencesChanged(
                        value.copy(customShortcuts = value.customShortcuts.filterNot { it.id == shortcut.id }),
                    )
                    closeEditor()
                }
            },
        )
    }
}

@Composable
private fun TerminalShortcutManagerDialog(
    preferences: TerminalShortcutPreferences,
    deletedUndoLabel: String?,
    onUndoDelete: () -> Unit,
    onDismiss: () -> Unit,
    onLayoutChanged: (TerminalShortcutDockLayout) -> Unit,
    onAddPreset: (TerminalShortcutPreset) -> Unit,
    onAdd: () -> Unit,
    onEdit: (TerminalCustomShortcut, TerminalShortcutDockRow) -> Unit,
    onMove: (TerminalCustomShortcut, Int) -> Unit,
    onMoveToRow: (TerminalCustomShortcut, TerminalShortcutDockRow) -> Unit,
) {
    val value = preferences.normalized
    val customRows = orderedTerminalCustomShortcutRows(value)
    val singleRowShortcuts = orderedTerminalCustomShortcuts(value)
    var selectedShortcutId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedRowIndex = customRows.indexOfFirst { row -> row.any { it.id == selectedShortcutId } }
    val selectedRow = TerminalShortcutDockRow.entries.getOrNull(selectedRowIndex)
    val activeSelectedSequence = if (value.dockLayout == TerminalShortcutDockLayout.ONE_ROW) {
        singleRowShortcuts
    } else {
        customRows.getOrNull(selectedRowIndex).orEmpty()
    }
    val selectedPosition = activeSelectedSequence.indexOfFirst { it.id == selectedShortcutId }
    val selectedShortcut = activeSelectedSequence.getOrNull(selectedPosition)
    val managerGroups: List<Pair<TerminalShortcutDockRow?, List<TerminalCustomShortcut>>> =
        if (value.dockLayout == TerminalShortcutDockLayout.ONE_ROW) {
            listOf(null to singleRowShortcuts)
        } else {
            TerminalShortcutDockRow.entries.map { row -> row to customRows[row.index] }
        }
    val existingLookupKeys = remember(value.customShortcuts) {
        value.customShortcuts
            .mapNotNull { terminalShortcutLookupKey(it.type, it.value) }
            .toSet()
    }
    val presets = remember { defaultTerminalShortcutPresets() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.shortcut_manage_title)) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (deletedUndoLabel != null) {
                    item(key = "deleted-undo-banner") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = ProductShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    stringResource(R.string.shortcut_deleted_notice, deletedUndoLabel),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = onUndoDelete) {
                                    Text(stringResource(R.string.shortcut_undo_delete))
                                }
                            }
                        }
                    }
                }
                val showPresetsFirst = value.customShortcuts.isEmpty()
                if (showPresetsFirst) {
                    item(key = "quick-presets") {
                        TerminalShortcutPresetsStrip(
                            presets = presets,
                            existingLookupKeys = existingLookupKeys,
                            canAddMore = value.customShortcuts.size < MAX_CUSTOM_TERMINAL_SHORTCUTS,
                            onAddPreset = onAddPreset,
                        )
                    }
                }
                item(key = "dock-layout-selector") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            stringResource(R.string.shortcut_dock_layout_label),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TerminalShortcutDockLayout.entries.forEach { layout ->
                                FilterChip(
                                    selected = value.dockLayout == layout,
                                    onClick = {
                                        selectedShortcutId = null
                                        onLayoutChanged(layout)
                                    },
                                    label = {
                                        Text(
                                            stringResource(
                                                if (layout == TerminalShortcutDockLayout.ONE_ROW) {
                                                    R.string.shortcut_dock_layout_one_row
                                                } else {
                                                    R.string.shortcut_dock_layout_two_rows
                                                },
                                            ),
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                item {
                    Text(
                        stringResource(R.string.shortcut_layout_preview_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                item(key = "dock-layout-preview") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TerminalShortcutDockLayoutPreview(
                            preferences = value,
                            selectedShortcutId = selectedShortcutId,
                            onShortcutSelected = { shortcut ->
                                selectedShortcutId = if (selectedShortcutId == shortcut.id) null else shortcut.id
                            },
                        )
                        if (selectedShortcut != null) {
                            TerminalShortcutPreviewControls(
                                shortcut = selectedShortcut,
                                layout = value.dockLayout,
                                row = selectedRow,
                                canMoveLeft = selectedPosition > 0,
                                canMoveRight = selectedPosition < activeSelectedSequence.lastIndex,
                                onMoveLeft = { onMove(selectedShortcut, -1) },
                                onMoveRight = { onMove(selectedShortcut, 1) },
                                onMoveUp = {
                                    onMoveToRow(selectedShortcut, TerminalShortcutDockRow.TOP)
                                },
                                onMoveDown = {
                                    onMoveToRow(selectedShortcut, TerminalShortcutDockRow.BOTTOM)
                                },
                            )
                        }
                    }
                }
                if (!showPresetsFirst) {
                    item(key = "quick-presets") {
                        TerminalShortcutPresetsStrip(
                            presets = presets,
                            existingLookupKeys = existingLookupKeys,
                            canAddMore = value.customShortcuts.size < MAX_CUSTOM_TERMINAL_SHORTCUTS,
                            onAddPreset = onAddPreset,
                        )
                    }
                }
                item {
                    Text(
                        stringResource(
                            if (value.dockLayout == TerminalShortcutDockLayout.ONE_ROW) {
                                R.string.shortcut_layout_preview_copy_one_row
                            } else {
                                R.string.shortcut_layout_preview_copy
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(top = 10.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                    )
                }
                managerGroups.forEach { (row, shortcuts) ->
                    val rowKey = row?.name ?: "single"
                    item(key = "custom-heading-$rowKey") {
                        Text(
                            if (row == null) {
                                stringResource(R.string.shortcut_custom_single_row_title, shortcuts.size)
                            } else {
                                stringResource(
                                    R.string.shortcut_custom_row_title,
                                    stringResource(
                                        if (row == TerminalShortcutDockRow.TOP) R.string.shortcut_row_top
                                        else R.string.shortcut_row_bottom,
                                    ),
                                    shortcuts.size,
                                )
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (shortcuts.isEmpty()) {
                        item(key = "custom-empty-$rowKey") {
                            Text(
                                stringResource(
                                    if (row == null) R.string.shortcut_custom_empty
                                    else R.string.shortcut_row_empty,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        itemsIndexed(shortcuts, key = { _, shortcut -> shortcut.id }) { index, shortcut ->
                            val storedRowIndex = customRows.indexOfFirst { storedRow ->
                                storedRow.any { it.id == shortcut.id }
                            }
                            val storedRow = TerminalShortcutDockRow.entries.getOrElse(storedRowIndex) {
                                TerminalShortcutDockRow.TOP
                            }
                            TerminalShortcutManagerRow(
                                shortcut = shortcut,
                                row = storedRow,
                                allowRowChange = row != null,
                                canMoveLeft = index > 0,
                                canMoveRight = index < shortcuts.lastIndex,
                                onEdit = { onEdit(shortcut, storedRow) },
                                onMoveLeft = { onMove(shortcut, -1) },
                                onMoveRight = { onMove(shortcut, 1) },
                                onMoveToOtherRow = {
                                    onMoveToRow(
                                        shortcut,
                                        if (storedRow == TerminalShortcutDockRow.TOP) TerminalShortcutDockRow.BOTTOM
                                        else TerminalShortcutDockRow.TOP,
                                    )
                                },
                            )
                        }
                    }
                    item(key = "custom-divider-$rowKey") {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.24f))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
        dismissButton = {
            TextButton(
                onClick = onAdd,
                enabled = value.customShortcuts.size < MAX_CUSTOM_TERMINAL_SHORTCUTS,
            ) {
                Text(stringResource(R.string.shortcut_add_custom))
            }
        },
    )
}

@Composable
private fun TerminalShortcutManagerRow(
    shortcut: TerminalCustomShortcut,
    row: TerminalShortcutDockRow,
    allowRowChange: Boolean,
    canMoveLeft: Boolean,
    canMoveRight: Boolean,
    onEdit: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onMoveToOtherRow: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                shortcut.displayLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                stringResource(terminalCustomShortcutTypeLabelResource(shortcut.type)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                shortcut.displayValue,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more_options))
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.shortcut_edit_custom)) },
                    onClick = {
                        menuExpanded = false
                        onEdit()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.shortcut_move_left)) },
                    enabled = canMoveLeft,
                    onClick = {
                        menuExpanded = false
                        onMoveLeft()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.shortcut_move_right)) },
                    enabled = canMoveRight,
                    onClick = {
                        menuExpanded = false
                        onMoveRight()
                    },
                )
                if (allowRowChange) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    if (row == TerminalShortcutDockRow.TOP) R.string.shortcut_move_to_bottom
                                    else R.string.shortcut_move_to_top,
                                ),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onMoveToOtherRow()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TerminalShortcutDockLayoutPreview(
    preferences: TerminalShortcutPreferences,
    selectedShortcutId: String?,
    onShortcutSelected: (TerminalCustomShortcut) -> Unit,
) {
    val value = preferences.normalized
    val displayRows = if (value.dockLayout == TerminalShortcutDockLayout.ONE_ROW) {
        listOf(orderedTerminalCustomShortcuts(value))
    } else {
        orderedTerminalCustomShortcutRows(value)
    }
    val rowLabels = if (value.dockLayout == TerminalShortcutDockLayout.ONE_ROW) {
        listOf(R.string.shortcut_row_single)
    } else {
        listOf(R.string.shortcut_row_top, R.string.shortcut_row_bottom)
    }
    val customColumnCount = displayRows.maxOfOrNull(List<TerminalCustomShortcut>::size) ?: 0
    val scrollState = rememberScrollState()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            rowLabels.forEach { label ->
                Box(
                    modifier = Modifier.height(TerminalDockButtonSize),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(scrollState),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.Top,
        ) {
            repeat(customColumnCount.coerceAtLeast(1)) { column ->
                Column(
                    modifier = Modifier
                        .width(IntrinsicSize.Max)
                        .widthIn(min = TerminalDockButtonSize),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    displayRows.indices.forEach { row ->
                        val shortcut = displayRows[row].getOrNull(column)
                        if (shortcut == null) {
                            if (customColumnCount == 0) {
                                TerminalShortcutPreviewButton(
                                    label = stringResource(R.string.shortcut_row_empty),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                Spacer(Modifier.fillMaxWidth().height(TerminalDockButtonSize))
                            }
                        } else {
                            TerminalShortcutPreviewButton(
                                label = shortcut.displayLabel,
                                selected = shortcut.id == selectedShortcutId,
                                onSelect = { onShortcutSelected(shortcut) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalShortcutPreviewButton(
    label: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onSelect: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier
            .height(TerminalDockButtonSize)
            .widthIn(min = TerminalDockButtonSize, max = 120.dp)
            .then(
                if (onSelect == null) {
                    Modifier
                } else {
                    Modifier.combinedClickable(
                        onClick = onSelect,
                        onLongClickLabel = stringResource(R.string.shortcut_long_press_reorder),
                        onLongClick = onSelect,
                    )
                },
            ),
        shape = RoundedCornerShape(5.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(
            if (selected) 2.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
        ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                label,
                modifier = Modifier.padding(horizontal = TerminalDockHorizontalContentPadding),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun TerminalShortcutPreviewControls(
    shortcut: TerminalCustomShortcut,
    layout: TerminalShortcutDockLayout,
    row: TerminalShortcutDockRow?,
    canMoveLeft: Boolean,
    canMoveRight: Boolean,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                stringResource(R.string.shortcut_reorder_selected, shortcut.displayLabel),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onMoveLeft, enabled = canMoveLeft) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.shortcut_move_left),
                    )
                }
                if (layout == TerminalShortcutDockLayout.TWO_ROWS) {
                    IconButton(onClick = onMoveUp, enabled = row == TerminalShortcutDockRow.BOTTOM) {
                        Icon(
                            Icons.Filled.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.shortcut_move_to_top),
                        )
                    }
                    IconButton(onClick = onMoveDown, enabled = row == TerminalShortcutDockRow.TOP) {
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.shortcut_move_to_bottom),
                        )
                    }
                }
                IconButton(onClick = onMoveRight, enabled = canMoveRight) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.shortcut_move_right),
                    )
                }
            }
        }
    }
}

private enum class TerminalBuilderKeyCategory {
    LETTERS,
    NUMBERS_SYMBOLS,
    NAV_EDIT,
    FUNCTION,
}

private data class TerminalKeyPickerOption(
    val key: String,
    val label: String = key,
)

private val terminalLetterKeyOptions = ('A'..'Z').map { letter ->
    TerminalKeyPickerOption(letter.toString(), letter.toString())
}

private val terminalNumberAndSymbolKeyOptions = (
    ('0'..'9').map { it.toString() } +
        listOf("-", "=", "[", "]", "\\", ";", "'", ",", ".", "/", "`", "+", "Space")
    ).map { value -> TerminalKeyPickerOption(value, if (value == "Space") "Space" else value) }

private val terminalNavAndEditKeyOptions = listOf(
    TerminalKeyPickerOption("Esc"),
    TerminalKeyPickerOption("Tab"),
    TerminalKeyPickerOption("Enter"),
    TerminalKeyPickerOption("Backspace", "⌫"),
    TerminalKeyPickerOption("Delete", "Del"),
    TerminalKeyPickerOption("Insert", "Ins"),
    TerminalKeyPickerOption("Home"),
    TerminalKeyPickerOption("End"),
    TerminalKeyPickerOption("PageUp", "PgUp"),
    TerminalKeyPickerOption("PageDown", "PgDn"),
    TerminalKeyPickerOption("Left", "←"),
    TerminalKeyPickerOption("Up", "↑"),
    TerminalKeyPickerOption("Down", "↓"),
    TerminalKeyPickerOption("Right", "→"),
)

private val terminalFunctionKeyOptions = (1..12).map { number -> TerminalKeyPickerOption("F$number") }

private fun initialBuilderCategoryFor(combination: TerminalKeyCombination?): TerminalBuilderKeyCategory {
    val key = combination?.key ?: return TerminalBuilderKeyCategory.LETTERS
    return when {
        key.length == 1 && key[0].isLetter() -> TerminalBuilderKeyCategory.LETTERS
        terminalFunctionKeyOptions.any { it.key == key } -> TerminalBuilderKeyCategory.FUNCTION
        terminalNavAndEditKeyOptions.any { it.key == key } -> TerminalBuilderKeyCategory.NAV_EDIT
        else -> TerminalBuilderKeyCategory.NUMBERS_SYMBOLS
    }
}

private fun buildPickedCombinationKey(rawKey: String, control: Boolean, alt: Boolean, shift: Boolean): String {
    if (rawKey.length == 1 && rawKey[0] in 'A'..'Z') {
        return if (control || alt) rawKey else rawKey.lowercase(Locale.ROOT)
    }
    return rawKey
}

@Composable
private fun TerminalShortcutEditorDialog(
    initialShortcut: TerminalCustomShortcut? = null,
    initialRow: TerminalShortcutDockRow,
    showDockRow: Boolean,
    existingCombinationKeys: Set<String> = emptySet(),
    onDismiss: () -> Unit,
    onConfirm: (String, TerminalCustomShortcutType, String, TerminalShortcutDockRow) -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    var label by rememberSaveable(initialShortcut?.id) { mutableStateOf(initialShortcut?.label.orEmpty()) }
    var shortcutTypeName by rememberSaveable(initialShortcut?.id) {
        mutableStateOf(
            when (initialShortcut?.type) {
                TerminalCustomShortcutType.QUICK_INPUT -> TerminalCustomShortcutType.QUICK_INPUT.name
                else -> TerminalCustomShortcutType.KEY_COMBINATION.name
            },
        )
    }
    var stickyModifierMode by rememberSaveable(initialShortcut?.id) {
        mutableStateOf(initialShortcut?.type == TerminalCustomShortcutType.STICKY_MODIFIER)
    }
    val initialParsed = remember(initialShortcut?.id) {
        TerminalKeyCombination.parse(initialShortcut?.keyCombination.orEmpty())
    }
    val initialSticky = remember(initialShortcut?.id) {
        initialShortcut?.stickyModifierSpec
    }
    var keyCombination by rememberSaveable(initialShortcut?.id) {
        mutableStateOf(initialParsed?.displayText ?: initialShortcut?.keyCombination.orEmpty())
    }
    var quickInput by rememberSaveable(initialShortcut?.id) {
        mutableStateOf(initialShortcut?.quickInput.orEmpty())
    }
    var dockRowName by rememberSaveable(initialShortcut?.id) { mutableStateOf(initialRow.name) }
    var control by rememberSaveable(initialShortcut?.id) {
        mutableStateOf(initialSticky?.control ?: initialParsed?.control ?: (initialShortcut == null))
    }
    var alt by rememberSaveable(initialShortcut?.id) {
        mutableStateOf(initialSticky?.alt ?: (initialParsed?.alt == true))
    }
    var shift by rememberSaveable(initialShortcut?.id) {
        mutableStateOf(initialSticky?.shift ?: (initialParsed?.shift == true))
    }
    var selectedCategoryName by rememberSaveable(initialShortcut?.id) {
        mutableStateOf(initialBuilderCategoryFor(initialParsed).name)
    }

    val shortcutType = TerminalCustomShortcutType.valueOf(shortcutTypeName)
    val dockRow = TerminalShortcutDockRow.valueOf(dockRowName)
    val selectedCategory = TerminalBuilderKeyCategory.valueOf(selectedCategoryName)
    val parsed = TerminalKeyCombination.parse(keyCombination)
    val stickySpec = TerminalStickyModifierSpec(control = control, alt = alt, shift = shift)
        .takeIf(TerminalStickyModifierSpec::hasAny)
    val effectiveType = if (shortcutType == TerminalCustomShortcutType.KEY_COMBINATION && stickyModifierMode) {
        TerminalCustomShortcutType.STICKY_MODIFIER
    } else {
        shortcutType
    }
    val valid = when (effectiveType) {
        TerminalCustomShortcutType.KEY_COMBINATION -> parsed != null
        TerminalCustomShortcutType.STICKY_MODIFIER -> stickySpec != null
        TerminalCustomShortcutType.QUICK_INPUT -> quickInput.isNotBlank()
    }
    val duplicateCombination = when (effectiveType) {
        TerminalCustomShortcutType.KEY_COMBINATION -> parsed?.let { combination ->
            terminalShortcutLookupKey(TerminalCustomShortcutType.KEY_COMBINATION, combination.canonical)
                ?.takeIf { it in existingCombinationKeys }
        }
        TerminalCustomShortcutType.STICKY_MODIFIER -> stickySpec?.let { spec ->
            terminalShortcutLookupKey(TerminalCustomShortcutType.STICKY_MODIFIER, spec.canonical)
                ?.takeIf { it in existingCombinationKeys }
        }
        TerminalCustomShortcutType.QUICK_INPUT -> null
    }
    val quickInputFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(shortcutType) {
        if (shortcutType == TerminalCustomShortcutType.QUICK_INPUT) {
            quickInputFocusRequester.requestFocus()
            keyboardController?.show()
        } else {
            keyboardController?.hide()
        }
    }

    fun applyBuilderSelection(nextControl: Boolean, nextAlt: Boolean, nextShift: Boolean, pickedKey: String?) {
        control = nextControl
        alt = nextAlt
        shift = nextShift
        if (pickedKey != null) {
            val formattedKey = buildPickedCombinationKey(pickedKey, nextControl, nextAlt, nextShift)
            keyCombination = TerminalKeyCombination(
                key = formattedKey,
                control = nextControl,
                alt = nextAlt,
                shift = nextShift,
            ).displayText
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (initialShortcut == null) R.string.shortcut_add_custom_title
                    else R.string.shortcut_edit_custom_title,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 540.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.shortcut_type_label),
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        TerminalCustomShortcutType.KEY_COMBINATION,
                        TerminalCustomShortcutType.QUICK_INPUT,
                    ).forEach { type ->
                        FilterChip(
                            selected = shortcutType == type,
                            onClick = { shortcutTypeName = type.name },
                            label = { Text(stringResource(terminalCustomShortcutTypeLabelResource(type))) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(16) },
                    label = { Text(stringResource(R.string.shortcut_button_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showDockRow) {
                    Text(stringResource(R.string.shortcut_dock_row_label), style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TerminalShortcutDockRow.entries.forEach { row ->
                            FilterChip(
                                selected = dockRow == row,
                                onClick = { dockRowName = row.name },
                                label = {
                                    Text(
                                        stringResource(
                                            if (row == TerminalShortcutDockRow.TOP) R.string.shortcut_row_top
                                            else R.string.shortcut_row_bottom,
                                        ),
                                    )
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                when (shortcutType) {
                    TerminalCustomShortcutType.KEY_COMBINATION -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    stringResource(R.string.shortcut_sticky_toggle_label),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Text(
                                    stringResource(R.string.shortcut_sticky_toggle_help),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = stickyModifierMode,
                                onCheckedChange = { enabledSticky ->
                                    stickyModifierMode = enabledSticky
                                    if (enabledSticky && !control && !alt && !shift) {
                                        shift = true
                                    }
                                },
                            )
                        }
                        Text(
                            stringResource(R.string.shortcut_special_modifiers),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                Triple("Ctrl", control) { next: Boolean ->
                                    applyBuilderSelection(next, alt, shift, if (stickyModifierMode) null else parsed?.key)
                                },
                                Triple("Alt", alt) { next: Boolean ->
                                    applyBuilderSelection(control, next, shift, if (stickyModifierMode) null else parsed?.key)
                                },
                                Triple("Shift", shift) { next: Boolean ->
                                    applyBuilderSelection(control, alt, next, if (stickyModifierMode) null else parsed?.key)
                                },
                            ).forEach { (modLabel, selected, onToggle) ->
                                FilterChip(
                                    selected = selected,
                                    onClick = { onToggle(!selected) },
                                    label = { Text(modLabel) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        if (stickyModifierMode) {
                            Text(
                                if (stickySpec != null) {
                                    stringResource(R.string.shortcut_sticky_preview, stickySpec.canonical)
                                } else {
                                    stringResource(R.string.shortcut_sticky_none)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (stickySpec != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            )
                            if (stickySpec != null && duplicateCombination != null) {
                                Text(
                                    stringResource(R.string.shortcut_key_combination_duplicate, stickySpec.canonical),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            val pendingModifierHint = buildList {
                                if (control) add("Ctrl")
                                if (alt) add("Alt")
                                if (shift) add("Shift")
                            }.takeIf { it.isNotEmpty() }?.joinToString("+")?.let { "$it + …" } ?: "Ctrl+A"
                            OutlinedTextField(
                                value = keyCombination,
                                onValueChange = { next ->
                                    val bounded = next.take(64)
                                    keyCombination = bounded
                                    TerminalKeyCombination.parse(bounded)?.let { nextParsed ->
                                        control = nextParsed.control
                                        alt = nextParsed.alt
                                        shift = nextParsed.shift
                                    }
                                },
                                label = { Text(stringResource(R.string.shortcut_key_combination)) },
                                placeholder = { Text(pendingModifierHint) },
                                supportingText = {
                                    Text(
                                        when {
                                            keyCombination.isNotBlank() && parsed == null ->
                                                stringResource(R.string.shortcut_key_combination_invalid)
                                            parsed != null && duplicateCombination != null ->
                                                stringResource(R.string.shortcut_key_combination_duplicate, parsed.displayText)
                                            else ->
                                                stringResource(R.string.shortcut_key_combination_help)
                                        },
                                    )
                                },
                                isError = keyCombination.isNotBlank() && parsed == null,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onPreviewKeyEvent { event ->
                                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                        if (!shouldAutoCaptureTerminalKeyEvent(event.nativeKeyEvent)) {
                                            return@onPreviewKeyEvent false
                                        }
                                        val captured = terminalCombinationFromAndroidKeyEvent(event.nativeKeyEvent)
                                            ?: return@onPreviewKeyEvent false
                                        applyBuilderSelection(
                                            nextControl = captured.control,
                                            nextAlt = captured.alt,
                                            nextShift = captured.shift,
                                            pickedKey = captured.key.uppercase(Locale.ROOT)
                                                .takeIf { captured.key.length == 1 && captured.key[0] in 'a'..'z' }
                                                ?: captured.key,
                                        )
                                        true
                                    },
                            )
                            Text(
                                stringResource(R.string.shortcut_builder_key_category),
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(
                                    TerminalBuilderKeyCategory.LETTERS to R.string.shortcut_category_letters,
                                    TerminalBuilderKeyCategory.NUMBERS_SYMBOLS to R.string.shortcut_category_numbers_symbols,
                                    TerminalBuilderKeyCategory.NAV_EDIT to R.string.shortcut_category_navigation_editing,
                                    TerminalBuilderKeyCategory.FUNCTION to R.string.shortcut_category_function,
                                ).forEach { (category, labelRes) ->
                                    FilterChip(
                                        selected = selectedCategory == category,
                                        onClick = { selectedCategoryName = category.name },
                                        label = { Text(stringResource(labelRes), maxLines = 1) },
                                    )
                                }
                            }
                            val (gridOptions, gridColumns) = when (selectedCategory) {
                                TerminalBuilderKeyCategory.LETTERS -> terminalLetterKeyOptions to 6
                                TerminalBuilderKeyCategory.NUMBERS_SYMBOLS -> terminalNumberAndSymbolKeyOptions to 5
                                TerminalBuilderKeyCategory.NAV_EDIT -> terminalNavAndEditKeyOptions to 4
                                TerminalBuilderKeyCategory.FUNCTION -> terminalFunctionKeyOptions to 4
                            }
                            TerminalCompactKeyGrid(
                                options = gridOptions,
                                columns = gridColumns,
                                selectedKey = parsed?.key,
                                onSelected = { pickedKey ->
                                    keyboardController?.hide()
                                    applyBuilderSelection(control, alt, shift, pickedKey)
                                },
                            )
                        }
                    }
                    TerminalCustomShortcutType.STICKY_MODIFIER -> Unit
                    TerminalCustomShortcutType.QUICK_INPUT -> OutlinedTextField(
                        value = quickInput,
                        onValueChange = { quickInput = it.take(MAX_TERMINAL_QUICK_INPUT_LENGTH) },
                        label = { Text(stringResource(R.string.shortcut_quick_input_value)) },
                        supportingText = { Text(stringResource(R.string.shortcut_quick_input_help)) },
                        minLines = 3,
                        maxLines = 6,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(quickInputFocusRequester),
                    )
                }
                if (onDelete != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                    OutlinedButton(
                        onClick = onDelete,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(Icons.Filled.DeleteForever, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.shortcut_delete_custom_action))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        label,
                        effectiveType,
                        when (effectiveType) {
                            TerminalCustomShortcutType.KEY_COMBINATION -> parsed?.canonical.orEmpty()
                            TerminalCustomShortcutType.STICKY_MODIFIER -> stickySpec?.canonical.orEmpty()
                            TerminalCustomShortcutType.QUICK_INPUT -> quickInput
                        },
                        dockRow,
                    )
                },
                enabled = valid,
            ) {
                Text(
                    stringResource(
                        if (initialShortcut == null) R.string.shortcut_save_custom
                        else R.string.shortcut_save_changes,
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun TerminalShortcutPresetsStrip(
    presets: List<TerminalShortcutPreset>,
    existingLookupKeys: Set<String>,
    canAddMore: Boolean,
    onAddPreset: (TerminalShortcutPreset) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(R.string.shortcut_presets_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presets.forEach { preset ->
                val lookup = terminalShortcutLookupKey(preset.type, preset.combination)
                val alreadyAdded = lookup != null && lookup in existingLookupKeys
                val chipLabel = if (preset.type == TerminalCustomShortcutType.STICKY_MODIFIER) {
                    preset.label + stringResource(R.string.shortcut_preset_sticky_suffix)
                } else {
                    preset.label
                }
                FilterChip(
                    selected = alreadyAdded,
                    enabled = !alreadyAdded && canAddMore,
                    onClick = { onAddPreset(preset) },
                    leadingIcon = {
                        Icon(
                            if (alreadyAdded) Icons.Filled.Check else Icons.Filled.Add,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                    },
                    label = { Text(chipLabel, maxLines = 1) },
                )
            }
        }
    }
}

@Composable
private fun TerminalCompactKeyGrid(
    options: List<TerminalKeyPickerOption>,
    columns: Int,
    selectedKey: String?,
    onSelected: (String) -> Unit,
) {
    val spaceLabel = stringResource(R.string.shortcut_key_space)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        options.chunked(columns).forEach { rowOptions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                rowOptions.forEach { option ->
                    val isSelected = selectedKey != null && (
                        selectedKey == option.key ||
                            (option.key.length == 1 && selectedKey.length == 1 &&
                                option.key.equals(selectedKey, ignoreCase = true))
                        )
                    val displayText = if (option.key == "Space") spaceLabel else option.label
                    Surface(
                        onClick = { onSelected(option.key) },
                        shape = RoundedCornerShape(6.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                        ),
                        modifier = Modifier.weight(1f).height(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                displayText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                repeat(columns - rowOptions.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * Only auto-capture hardware key chords or non-editing function/navigation keys inside the
 * combination text field so normal typing (e.g. typing "Ctrl+A") and Backspace are never hijacked.
 */
internal fun shouldAutoCaptureTerminalKeyEvent(event: AndroidKeyEvent): Boolean {
    if (event.action != AndroidKeyEvent.ACTION_DOWN || AndroidKeyEvent.isModifierKey(event.keyCode)) {
        return false
    }
    if (event.isCtrlPressed || event.isAltPressed) return true
    return when (event.keyCode) {
        AndroidKeyEvent.KEYCODE_ESCAPE,
        AndroidKeyEvent.KEYCODE_MOVE_HOME,
        AndroidKeyEvent.KEYCODE_MOVE_END,
        AndroidKeyEvent.KEYCODE_PAGE_UP,
        AndroidKeyEvent.KEYCODE_PAGE_DOWN,
        AndroidKeyEvent.KEYCODE_INSERT,
        in AndroidKeyEvent.KEYCODE_F1..AndroidKeyEvent.KEYCODE_F12 -> true
        else -> false
    }
}

internal fun terminalCombinationFromAndroidKeyEvent(event: AndroidKeyEvent): TerminalKeyCombination? {
    if (event.action != AndroidKeyEvent.ACTION_DOWN || AndroidKeyEvent.isModifierKey(event.keyCode)) return null
    val key: String = when (event.keyCode) {
        AndroidKeyEvent.KEYCODE_ESCAPE -> "Esc"
        AndroidKeyEvent.KEYCODE_TAB -> "Tab"
        AndroidKeyEvent.KEYCODE_ENTER -> "Enter"
        AndroidKeyEvent.KEYCODE_DEL -> "Backspace"
        AndroidKeyEvent.KEYCODE_FORWARD_DEL -> "Delete"
        AndroidKeyEvent.KEYCODE_DPAD_LEFT -> "Left"
        AndroidKeyEvent.KEYCODE_DPAD_UP -> "Up"
        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> "Down"
        AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> "Right"
        AndroidKeyEvent.KEYCODE_MOVE_HOME -> "Home"
        AndroidKeyEvent.KEYCODE_MOVE_END -> "End"
        AndroidKeyEvent.KEYCODE_PAGE_UP -> "PageUp"
        AndroidKeyEvent.KEYCODE_PAGE_DOWN -> "PageDown"
        AndroidKeyEvent.KEYCODE_INSERT -> "Insert"
        AndroidKeyEvent.KEYCODE_SPACE -> "Space"
        in AndroidKeyEvent.KEYCODE_F1..AndroidKeyEvent.KEYCODE_F12 ->
            "F${event.keyCode - AndroidKeyEvent.KEYCODE_F1 + 1}"
        in AndroidKeyEvent.KEYCODE_A..AndroidKeyEvent.KEYCODE_Z ->
            ('a'.code + event.keyCode - AndroidKeyEvent.KEYCODE_A).toChar().toString()
        in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 ->
            ('0'.code + event.keyCode - AndroidKeyEvent.KEYCODE_0).toChar().toString()
        else -> run {
            val rightAltDown = event.metaState and AndroidKeyEvent.META_ALT_RIGHT_ON != 0
            var baseMetaState = event.metaState and AndroidKeyEvent.META_SHIFT_MASK.inv() and
                AndroidKeyEvent.META_CTRL_MASK.inv()
            if (!rightAltDown) baseMetaState = baseMetaState and AndroidKeyEvent.META_ALT_MASK.inv()
            event.getUnicodeChar(baseMetaState)
        }.takeIf {
            it > 0 && it and android.view.KeyCharacterMap.COMBINING_ACCENT == 0 &&
                !Character.isISOControl(it)
        }
            ?.let { String(Character.toChars(it)) }
    } ?: return null
    return TerminalKeyCombination(
        key = key,
        control = event.isCtrlPressed,
        alt = event.isAltPressed,
        shift = event.isShiftPressed,
    )
}

internal fun terminalActionLabelResource(action: TerminalAction): Int = when (action) {
    TerminalAction.ESCAPE -> R.string.terminal_action_escape
    TerminalAction.TAB -> R.string.terminal_action_tab
    TerminalAction.ENTER -> R.string.terminal_action_enter
    TerminalAction.BACKSPACE -> R.string.terminal_action_backspace
    TerminalAction.DELETE -> R.string.terminal_action_delete
    TerminalAction.ARROW_LEFT -> R.string.terminal_action_arrow_left
    TerminalAction.ARROW_UP -> R.string.terminal_action_arrow_up
    TerminalAction.ARROW_DOWN -> R.string.terminal_action_arrow_down
    TerminalAction.ARROW_RIGHT -> R.string.terminal_action_arrow_right
    TerminalAction.CTRL_C -> R.string.terminal_action_ctrl_c
}

internal fun terminalCustomShortcutTypeLabelResource(type: TerminalCustomShortcutType): Int = when (type) {
    TerminalCustomShortcutType.KEY_COMBINATION -> R.string.shortcut_type_key_combination
    TerminalCustomShortcutType.QUICK_INPUT -> R.string.shortcut_type_quick_input
    TerminalCustomShortcutType.STICKY_MODIFIER -> R.string.shortcut_type_sticky_modifier
}

@Composable
internal fun ProductThemePreference.displayLabel(): String = when (this) {
    ProductThemePreference.SYSTEM -> stringResource(R.string.theme_system)
    ProductThemePreference.LIGHT -> stringResource(R.string.theme_light)
    ProductThemePreference.DARK -> stringResource(R.string.theme_dark)
}

@Composable
internal fun AccountPage(
    snapshot: ProductSnapshot,
    onSignOut: () -> Unit,
) {
    PageHeader(stringResource(R.string.nav_account), stringResource(R.string.page_account_subtitle), Icons.Filled.CheckCircle)
    ConnectionBanner(snapshot = snapshot)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ProductShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingRow(Icons.Filled.CheckCircle, stringResource(R.string.account_identity), snapshot.accountLabel ?: stringResource(R.string.account_no_identity))
            SettingRow(Icons.Filled.Wifi, stringResource(R.string.account_endpoint), snapshot.serverUrl ?: PRODUCT_PUBLIC_SERVER_URL)
            SettingRow(Icons.Filled.Info, stringResource(R.string.account_last_sync), snapshot.lastSyncedAt?.let(::formatInstant) ?: stringResource(R.string.account_not_synced))
            Text(
                stringResource(R.string.account_access_copy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (snapshot.signedIn) {
                OutlinedButton(onClick = onSignOut, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_sign_out))
                }
            }
        }
    }
}
