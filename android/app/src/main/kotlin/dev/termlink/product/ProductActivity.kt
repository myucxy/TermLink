package dev.termlink.product

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.ViewModelProvider
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.termlink.model.PcCapabilityIds
import dev.termlink.model.PcSummary
import dev.termlink.model.SessionState
import dev.termlink.harness.R
import dev.termlink.harness.BuildConfig
import dev.termlink.model.TerminalCommandCapability
import dev.termlink.model.isPcAgent
import dev.termlink.network.production.TermLinkApiException
import dev.termlink.terminal.api.ArgbColor
import dev.termlink.terminal.api.TerminalSize
import dev.termlink.terminal.api.TerminalFontFamilyHintV1
import dev.termlink.terminal.api.TerminalThemeV1
import dev.termlink.terminal.api.TerminalViewportMetrics
import dev.termlink.terminal.api.TerminalViewportEngine
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.content.FileProvider
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.put
import kotlin.coroutines.resume

private sealed class DestructiveProductAction {
    data object SignOut : DestructiveProductAction()
}

internal val ProductShape = RoundedCornerShape(8.dp)
private val ProductBackground = Color(0xFF0B0F14)
private val ProductSurface = Color(0xFF121820)
private val ProductSurfaceVariant = Color(0xFF1B2430)
private val ProductPrimary = Color(0xFF9CB2FF)
internal val ProductPositive = Color(0xFF65D6A1)
internal val ProductWarning = Color(0xFFF1C96B)
internal val ProductDanger = Color(0xFFFF8C91)
internal val ProductMuted = Color(0xFFAAB5C5)
internal val TerminalDockButtonSize = 30.dp
internal val TerminalDockHorizontalContentPadding = 8.dp

/**
 * The dock is a measured part of the terminal viewport. Keeping its height
 * deterministic prevents the Android terminal view from drawing one frame
 * into the tab/header while IME or one/two-row layout changes are settling.
 */
internal fun terminalDockHeight(
    layout: TerminalShortcutDockLayout,
): Dp = when {
    layout == TerminalShortcutDockLayout.ONE_ROW -> 34.dp
    else -> 67.dp
}

internal enum class HomeGreetingPeriod { MORNING, AFTERNOON, EVENING }

internal fun homeGreetingPeriod(hourOfDay: Int): HomeGreetingPeriod {
    require(hourOfDay in 0..23) { "hourOfDay must be between 0 and 23" }
    return when (hourOfDay) {
        in 5..11 -> HomeGreetingPeriod.MORNING
        in 12..17 -> HomeGreetingPeriod.AFTERNOON
        else -> HomeGreetingPeriod.EVENING
    }
}

internal val productColors = androidx.compose.material3.darkColorScheme(
    primary = ProductPrimary,
    onPrimary = Color(0xFF14203D),
    secondary = ProductPositive,
    onSecondary = Color(0xFF062A1A),
    tertiary = ProductWarning,
    onTertiary = Color(0xFF2A2108),
    background = ProductBackground,
    surface = ProductSurface,
    surfaceVariant = ProductSurfaceVariant,
    onSurface = Color(0xFFE9EEF5),
    onSurfaceVariant = ProductMuted,
    outline = Color(0xFF465363),
    error = ProductDanger,
)

private val productLightColors = lightColorScheme(
    primary = Color(0xFF4659A8),
    onPrimary = Color.White,
    secondary = Color(0xFF176B45),
    onSecondary = Color.White,
    tertiary = Color(0xFF715700),
    onTertiary = Color.White,
    background = Color(0xFFF7F8FC),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE6E9F2),
    onSurface = Color(0xFF171A24),
    onSurfaceVariant = Color(0xFF4E5668),
    outline = Color(0xFF737B8E),
    error = Color(0xFFB3261E),
)

private const val PRODUCT_PREFERENCES = "termlink_product_preferences"
private const val PRODUCT_THEME_KEY = "theme_preference"
private const val PRODUCT_KEEP_SCREEN_ON_KEY = "keep_screen_on"
private const val PRODUCT_PRIMARY_DESTINATION_KEY = "primary_destination"
private const val PRODUCT_SELECTED_SESSION_ID_KEY = "selected_session_id"
private const val PRODUCT_OPENED_SESSION_IDS_KEY = "opened_session_ids_v1"
private const val PRODUCT_EXPANDED_PC_IDS_KEY = "expanded_pc_ids_v1"
private const val TERMINAL_FONT_SIZE_KEY = "terminal_font_size_sp"
private const val TERMINAL_FONT_SCHEME_KEY = "terminal_font_scheme_v1"
private const val TERMINAL_CUSTOM_FONT_NAME_KEY = "terminal_custom_font_name_v1"
private const val TERMINAL_CUSTOM_FONT_SHA256_KEY = "terminal_custom_font_sha256_v1"
private const val TERMINAL_LINE_SPACING_KEY = "terminal_line_spacing"
private const val TERMINAL_FOREGROUND_KEY = "terminal_foreground_argb"
private const val TERMINAL_BACKGROUND_KEY = "terminal_background_argb"
private const val TERMINAL_SHORTCUT_PREFIX = "terminal_shortcut_"
private const val TERMINAL_SHORTCUT_ORDER_KEY = "terminal_shortcut_order"
private const val TERMINAL_CUSTOM_SHORTCUTS_KEY = "terminal_custom_shortcuts_v1"
private const val TERMINAL_UNIFIED_SHORTCUT_ORDER_KEY = "terminal_shortcut_order_v2"
private const val TERMINAL_CUSTOM_SHORTCUT_ROWS_KEY = "terminal_custom_shortcut_rows_v1"
private const val TERMINAL_SHORTCUT_DOCK_LAYOUT_KEY = "terminal_shortcut_dock_layout_v1"
private const val TERMINAL_CUSTOM_SHORTCUT_ONE_ROW_ORDER_KEY = "terminal_custom_shortcut_one_row_order_v1"
private const val REMOTE_DOWNLOAD_PC_ID_KEY = "remote_download_pc_id"
private const val REMOTE_DOWNLOAD_PC_NAME_KEY = "remote_download_pc_name"
private const val REMOTE_DOWNLOAD_PATH_KEY = "remote_download_path"
private const val REMOTE_DOWNLOAD_FILENAME_KEY = "remote_download_filename"
private const val REMOTE_DOWNLOAD_DIRECTORY_ZIP_KEY = "remote_download_directory_zip"
private const val REMOTE_DOWNLOAD_RETRY_ID_KEY = "remote_download_retry_id"

internal fun Bundle.putRemoteDownloadSelection(selection: RemoteFileDownloadSelection) {
    putString(REMOTE_DOWNLOAD_PC_ID_KEY, selection.pcId.toString())
    putString(REMOTE_DOWNLOAD_PC_NAME_KEY, selection.pcName)
    putString(REMOTE_DOWNLOAD_PATH_KEY, selection.remotePath)
    putString(REMOTE_DOWNLOAD_FILENAME_KEY, selection.suggestedFilename)
    putBoolean(REMOTE_DOWNLOAD_DIRECTORY_ZIP_KEY, selection.directoryZip)
    putString(REMOTE_DOWNLOAD_RETRY_ID_KEY, selection.retryRecordId?.toString())
}

internal fun Bundle.remoteDownloadSelection(): RemoteFileDownloadSelection? = runCatching {
    RemoteFileDownloadSelection(
        pcId = java.util.UUID.fromString(requireNotNull(getString(REMOTE_DOWNLOAD_PC_ID_KEY))),
        pcName = requireNotNull(getString(REMOTE_DOWNLOAD_PC_NAME_KEY)),
        remotePath = requireNotNull(getString(REMOTE_DOWNLOAD_PATH_KEY)),
        suggestedFilename = requireNotNull(getString(REMOTE_DOWNLOAD_FILENAME_KEY)),
        directoryZip = getBoolean(REMOTE_DOWNLOAD_DIRECTORY_ZIP_KEY),
        retryRecordId = getString(REMOTE_DOWNLOAD_RETRY_ID_KEY)?.let(java.util.UUID::fromString),
    )
}.getOrNull()
private fun loadThemePreference(context: android.content.Context): ProductThemePreference =
    ProductThemePreference.fromWireValue(
        context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
            .getString(PRODUCT_THEME_KEY, ProductThemePreference.SYSTEM.wireValue),
    )

private fun saveThemePreference(context: android.content.Context, preference: ProductThemePreference) {
    context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
        .edit()
        .putString(PRODUCT_THEME_KEY, preference.wireValue)
        .apply()
}

internal fun loadKeepScreenOnPreference(context: android.content.Context): Boolean =
    context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
        .getBoolean(PRODUCT_KEEP_SCREEN_ON_KEY, false)

internal fun saveKeepScreenOnPreference(context: android.content.Context, enabled: Boolean) {
    context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
        .edit()
        .putBoolean(PRODUCT_KEEP_SCREEN_ON_KEY, enabled)
        .apply()
}

internal fun applyKeepScreenOn(window: Window, enabled: Boolean) {
    window.decorView.keepScreenOn = enabled
    if (enabled) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

internal fun shouldHideProductStatusBar(orientation: Int): Boolean =
    orientation == Configuration.ORIENTATION_LANDSCAPE

/**
 * Termux commit 3df69d1 uses FLAG_FULLSCREEN plus an app-owned IME workaround.
 * TermLink keeps its Compose edge-to-edge/remote-terminal inset ownership and
 * adopts only the landscape behavior through the modern compat controller.
 */
internal fun applyProductStatusBarPolicy(window: Window, orientation: Int) {
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    if (shouldHideProductStatusBar(orientation)) {
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.statusBars())
    } else {
        controller.show(WindowInsetsCompat.Type.statusBars())
    }
}

class ProductActivity : ComponentActivity() {
    private lateinit var repositoryOwner: ProductRepositoryViewModel
    private lateinit var repository: ProductRepository
    private var repositoryAttachment: java.io.Closeable? = null
    private var productForeground by mutableStateOf(false)
    private var productForegroundGeneration by mutableStateOf(0L)
    private var pendingUpdateApk: File? = null
    private var pendingRemoteDownloadSelection: RemoteFileDownloadSelection? = null
    private val authorizationLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        repositoryOwner.handleAuthorizationResult(result.data)
    }
    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val apk = pendingUpdateApk
        if (apk != null && packageManager.canRequestPackageInstalls()) {
            launchSystemApkInstaller(apk)
        } else {
            pendingUpdateApk = null
        }
    }
    private val remoteDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val selection = pendingRemoteDownloadSelection
        pendingRemoteDownloadSelection = null
        val data = result.data
        val uri = data?.data
        if (result.resultCode != android.app.Activity.RESULT_OK || selection == null || uri == null) {
            return@registerForActivityResult
        }
        val takeFlags = data.flags and (
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        val grants = repository.downloadGrants(contentResolver)
        runCatching {
            synchronized(grants) {
                runCatching {
                    if (takeFlags != 0) contentResolver.takePersistableUriPermission(uri, takeFlags)
                }
                val retryId = selection.retryRecordId
                if (retryId == null) repository.startRemoteDownload(selection, uri)
                else repository.retryRemoteDownload(retryId, uri)
            }
        }.onFailure {
            lifecycleScope.launch(Dispatchers.IO) {
                grants.discardIncomplete(uri)
                grants.releaseUnused(uri)
            }
            Toast.makeText(this, R.string.remote_download_start_failed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra(AI_NOTIFICATION_TICKET)?.let { ViewModelProvider(this)[AiNotificationInbox::class.java].ticket = it }
        cliNotificationTicket(intent)?.let {
            ViewModelProvider(this)[CliNotificationInbox::class.java].ticket = it
            intent.removeExtra(CLI_NOTIFICATION_TICKET)
        }
        repositoryOwner = ViewModelProvider(
            this,
            ProductRepositoryViewModel.Factory(applicationContext),
        )[ProductRepositoryViewModel::class.java]
        repositoryAttachment = repositoryOwner.attach(this, authorizationLauncher::launch)
        repository = repositoryOwner.repository
        pendingRemoteDownloadSelection = savedInstanceState?.remoteDownloadSelection()
        enableEdgeToEdge()
        // Before Android 11, IME insets need resize notifications to keep the terminal dock above the keyboard.
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        applyProductStatusBarPolicy(window, resources.configuration.orientation)
        val initialKeepScreenOn = loadKeepScreenOnPreference(this)
        applyKeepScreenOn(window, initialKeepScreenOn)
        setContent {
            val context = LocalContext.current
            var themePreference by rememberSaveable { mutableStateOf(loadThemePreference(context)) }
            var keepScreenOn by remember { mutableStateOf(initialKeepScreenOn) }
            var terminalPreferences by remember { mutableStateOf(loadTerminalDisplayPreferences(context)) }
            var shortcutPreferences by remember { mutableStateOf(loadTerminalShortcutPreferences(context)) }
            val systemDark = isSystemInDarkTheme()
            val dark = when (themePreference) {
                ProductThemePreference.SYSTEM -> systemDark
                ProductThemePreference.LIGHT -> false
                ProductThemePreference.DARK -> true
            }
            val colors = if (dark) productColors else productLightColors
            LaunchedEffect(dark, keepScreenOn) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
                applyKeepScreenOn(window, keepScreenOn)
            }
            MaterialTheme(colorScheme = colors) {
                ProductApp(
                    repository = repository,
                    foreground = productForeground,
                    foregroundGeneration = productForegroundGeneration,
                    themePreference = themePreference,
                    onThemePreferenceChanged = {
                        themePreference = it
                        saveThemePreference(context, it)
                    },
                    keepScreenOn = keepScreenOn,
                    onKeepScreenOnChanged = {
                        keepScreenOn = it
                        applyKeepScreenOn(window, it)
                        saveKeepScreenOnPreference(context, it)
                    },
                    terminalPreferences = terminalPreferences,
                    onTerminalPreferencesChanged = {
                        terminalPreferences = it.normalized
                        saveTerminalDisplayPreferences(context, terminalPreferences)
                    },
                    shortcutPreferences = shortcutPreferences,
                    onShortcutPreferencesChanged = {
                        shortcutPreferences = it.normalized
                        saveTerminalShortcutPreferences(context, shortcutPreferences)
                    },
                    onInstallUpdate = ::requestUpdateInstall,
                    onCreateRemoteDocument = ::requestRemoteDownloadDocument,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(AI_NOTIFICATION_TICKET)?.let { ViewModelProvider(this)[AiNotificationInbox::class.java].ticket = it }
        cliNotificationTicket(intent)?.let {
            ViewModelProvider(this)[CliNotificationInbox::class.java].ticket = it
            intent.removeExtra(CLI_NOTIFICATION_TICKET)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyProductStatusBarPolicy(window, resources.configuration.orientation)
        }
    }

    override fun onStop() {
        productForeground = false
        repository.onAppBackgrounded(android.os.SystemClock.elapsedRealtime())
        // Keep this device's short-lived control lease while the Activity is
        // merely backgrounded. Releasing it here raced a fast process/activity
        // restart and could delete the freshly resumed lease. The realtime
        // client stops renewing when it is actually closed, so abandoned leases
        // still expire naturally on the server.
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        // A Boolean can be conflated by Compose when stop/start happen before
        // the next frame. The monotonic generation preserves every foreground
        // entry and therefore gives the selected session one fresh foreground
        // reconciliation opportunity.
        // The repository and its lifecycle fence survive configuration changes
        // in ProductRepositoryViewModel, so their generation source must have
        // the same lifetime. An Activity-local counter would restart at one and
        // make the first foreground edge after recreation look stale.
        productForegroundGeneration = repositoryOwner.nextForegroundGeneration()
        productForeground = true
        if (::repository.isInitialized) {
            repository.onAppForegrounded(
                generation = productForegroundGeneration,
                elapsedRealtimeMillis = android.os.SystemClock.elapsedRealtime(),
            )
            lifecycleScope.launch {
                // Match NuanYa's startup/foreground check: the repository
                // throttles this to one request per minute and reuses an
                // ETag-bound response when the cache is still fresh.
                runCatching { repository.checkForUpdate(force = false) }
            }
        }
    }

    override fun onDestroy() {
        // The ViewModel owns the device-level runtime. Configuration changes
        // detach only this Activity; a real finish clears the ViewModelStore and
        // closes the repository, shared realtime socket, engines, and database.
        repositoryAttachment?.close()
        repositoryAttachment = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingRemoteDownloadSelection?.let { outState.putRemoteDownloadSelection(it) }
        super.onSaveInstanceState(outState)
    }

    private fun requestRemoteDownloadDocument(selection: RemoteFileDownloadSelection) {
        pendingRemoteDownloadSelection = selection
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (selection.directoryZip) "application/zip" else "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, selection.suggestedFilename)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        runCatching { remoteDocumentLauncher.launch(intent) }
            .onFailure {
                pendingRemoteDownloadSelection = null
                Toast.makeText(this, R.string.remote_document_picker_unavailable, Toast.LENGTH_LONG).show()
            }
    }

    private fun requestUpdateInstall(apkPath: String) {
        val updateDirectory = File(cacheDir, "updates").canonicalFile
        val apk = runCatching { File(apkPath).canonicalFile }.getOrNull()
        val contained = apk != null &&
            apk.extension.equals("apk", ignoreCase = true) &&
            apk.isFile &&
            apk.path.startsWith(updateDirectory.path + File.separator)
        if (!contained) {
            Toast.makeText(this, R.string.update_install_file_missing, Toast.LENGTH_LONG).show()
            return
        }
        if (packageManager.canRequestPackageInstalls()) {
            launchSystemApkInstaller(apk)
        } else {
            pendingUpdateApk = apk
            installPermissionLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName"),
                ),
            )
        }
    }

    private fun launchSystemApkInstaller(apk: File) {
        pendingUpdateApk = null
        val contentUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(intent) }
            .onFailure {
                Toast.makeText(this, R.string.update_installer_unavailable, Toast.LENGTH_LONG).show()
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductApp(
    repository: ProductRepository,
    foreground: Boolean = true,
    foregroundGeneration: Long = if (foreground) 1L else 0L,
    themePreference: ProductThemePreference = ProductThemePreference.SYSTEM,
    onThemePreferenceChanged: (ProductThemePreference) -> Unit = {},
    keepScreenOn: Boolean = false,
    onKeepScreenOnChanged: (Boolean) -> Unit = {},
    terminalPreferences: TerminalDisplayPreferences = TerminalDisplayPreferences(),
    onTerminalPreferencesChanged: (TerminalDisplayPreferences) -> Unit = {},
    shortcutPreferences: TerminalShortcutPreferences = TerminalShortcutPreferences(),
    onShortcutPreferencesChanged: (TerminalShortcutPreferences) -> Unit = {},
    onInstallUpdate: (String) -> Unit = {},
    onCreateRemoteDocument: (RemoteFileDownloadSelection) -> Unit = {},
) {
    ProductAdaptiveFrame {
        ProductAppContent(repository, foreground, foregroundGeneration, themePreference, onThemePreferenceChanged,
            keepScreenOn, onKeepScreenOnChanged, terminalPreferences, onTerminalPreferencesChanged,
            shortcutPreferences, onShortcutPreferencesChanged, onInstallUpdate, onCreateRemoteDocument)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductAppContent(
    repository: ProductRepository,
    foreground: Boolean = true,
    foregroundGeneration: Long = if (foreground) 1L else 0L,
    themePreference: ProductThemePreference = ProductThemePreference.SYSTEM,
    onThemePreferenceChanged: (ProductThemePreference) -> Unit = {},
    keepScreenOn: Boolean = false,
    onKeepScreenOnChanged: (Boolean) -> Unit = {},
    terminalPreferences: TerminalDisplayPreferences = TerminalDisplayPreferences(),
    onTerminalPreferencesChanged: (TerminalDisplayPreferences) -> Unit = {},
    shortcutPreferences: TerminalShortcutPreferences = TerminalShortcutPreferences(),
    onShortcutPreferencesChanged: (TerminalShortcutPreferences) -> Unit = {},
    onInstallUpdate: (String) -> Unit = {},
    onCreateRemoteDocument: (RemoteFileDownloadSelection) -> Unit = {},
) {
    val context = LocalContext.current
    val snapshot by repository.snapshot.collectAsStateCompat()
    val aiScope = rememberCoroutineScope()
    val aiOwner = remember(context) { (context as? ComponentActivity)?.let { ViewModelProvider(it)[AiWorkspaceViewModel::class.java] } }
    val aiWorkspace = remember(repository, snapshot.signedIn, snapshot.accountLabel, snapshot.serverUrl) {
        val accountKey = aiAccountKey(snapshot)
        val protectedStore = OidcSessionStore(context)
        aiOwner?.acquire(context, repository, accountKey) ?: AiWorkspace(repository, aiScope, context.getSharedPreferences("ai-views-$accountKey", android.content.Context.MODE_PRIVATE),
            seal = { protectedStore.sealAiOperation(accountKey, it) },
            unseal = { protectedStore.openAiOperation(accountKey, it) })
    }
    DisposableEffect(aiWorkspace) { onDispose { if (aiOwner == null) aiWorkspace.retire() } }
    AiAttentionMonitor(aiWorkspace, snapshot, foreground)
    val remoteDirectoryFavoriteStore = remember(context) {
        SharedPreferencesRemoteDirectoryFavoriteStore(context)
    }
    val remoteDirectoryFavoriteScope = remoteDirectoryFavoriteAccountScope(
        snapshot.serverUrl,
        snapshot.accountLabel,
    )
    var remoteDirectoryFavorites by remember(remoteDirectoryFavoriteScope) {
        mutableStateOf(
            remoteDirectoryFavoriteScope
                ?.let(remoteDirectoryFavoriteStore::load)
                .orEmpty(),
        )
    }
    val restoredNavigation = remember(context) { loadProductNavigationState(context) }
    var destinationName by rememberSaveable {
        mutableStateOf(restoredNavigation.primaryDestination.destination().name)
    }
    AiNotificationNavigation(aiWorkspace, snapshot) { destinationName = ProductDestination.AI.name }
    val storedDestination = runCatching { ProductDestination.valueOf(destinationName) }
        .getOrDefault(ProductDestination.DEVICES)
    // A destination saved by an older build must not resurrect hidden product
    // surfaces after an upgrade.
    val destination = storedDestination.takeIf { it.isVisibleInProductShell } ?: ProductDestination.DEVICES
    var selectedSessionId by rememberSaveable { mutableStateOf(restoredNavigation.selectedSessionId) }
    var openedSessionIds by remember { mutableStateOf(restoredNavigation.openedSessionIds) }
    var expandedPcIds by remember { mutableStateOf(restoredNavigation.expandedPcIds) }
    var deviceBackArmedAt by remember { mutableStateOf<Long?>(null) }
    var selectedHistoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedRemotePcId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedRemotePcName by rememberSaveable { mutableStateOf("") }
    var pasteSessionId by remember { mutableStateOf<java.util.UUID?>(null) }
    val terminalInputResumeRegistry = remember { TerminalInputResumeRegistry() }
    var pendingStopSessionId by remember { mutableStateOf<java.util.UUID?>(null) }
    var pendingDeleteSessionId by remember { mutableStateOf<java.util.UUID?>(null) }
    var pendingInactiveCleanup by remember { mutableStateOf<Pair<PcSummary, List<java.util.UUID>>?>(null) }
    var refreshInFlight by remember { mutableStateOf(false) }
    var signOutConfirmation by remember { mutableStateOf(false) }
    val deletableSessionId = pendingDeleteSessionId?.takeIf { sessionId ->
        val session = snapshot.sessions.firstOrNull { it.id == sessionId } ?: return@takeIf false
        !isDeviceSessionActive(session.online)
    }
    val stoppableSessionId = pendingStopSessionId?.takeIf { sessionId ->
        val session = snapshot.sessions.firstOrNull { it.id == sessionId } ?: return@takeIf false
        isDeviceSessionActive(session.online)
    }
    val scope = rememberCoroutineScope()
    val agentUpdates = remember(repository, remoteDirectoryFavoriteScope, snapshot.signedIn) {
        val store = AgentUpdateTaskStore(context, remoteDirectoryFavoriteScope.takeIf { snapshot.signedIn })
        AgentUpdateCoordinator(repository, scope, store.load(), store::save,
            store.loadHiddenNotices(), store::saveHiddenNotices)
    }
    DisposableEffect(agentUpdates) { onDispose { agentUpdates.close() } }
    val agentUpdateState by agentUpdates.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val unavailableOperationMessage = stringResource(R.string.unknown_server_operation)
    val activeSessionDeleteMessage = stringResource(R.string.failure_session_active)
    val sessionTerminateRequestSentMessage = stringResource(R.string.session_terminate_request_sent)
    val sessionTerminateRequestFailedMessage = stringResource(R.string.failure_session_terminate_request)

    LaunchedEffect(pendingDeleteSessionId, deletableSessionId) {
        // A refresh may make the PC/session active while the confirmation is
        // open. In that case the destructive affordance disappears as well.
        if (pendingDeleteSessionId != null && deletableSessionId == null) {
            pendingDeleteSessionId = null
        }
    }
    LaunchedEffect(pendingStopSessionId, stoppableSessionId) {
        // The catalog may report that the shell ended while confirmation is
        // open. Do not send a stale close request in that case.
        if (pendingStopSessionId != null && stoppableSessionId == null) {
            pendingStopSessionId = null
        }
    }

    LaunchedEffect(
        agentUpdates,
        foreground,
        foregroundGeneration,
        snapshot.connectionState,
        snapshot.pcs.map { listOf(it.id, it.online, it.capabilities, it.agentVersion, it.remoteRoutingEnabled) },
        snapshot.devices.map { it.id },
    ) {
        if (!foreground) {
            agentUpdates.dismiss()
        } else if (snapshot.connectionState == ProductConnectionState.CONNECTED) {
            val allowedDevices = snapshot.devices.filter { it.type.isPcAgent() }.mapTo(hashSetOf()) { it.id }
            agentUpdates.recover(snapshot.pcs.filter { it.deviceId in allowedDevices })
        }
    }

    fun navigateTo(next: ProductDestination) {
        if (next.isVisibleInProductShell) {
            if (next != ProductDestination.FILES) aiWorkspace.fileLocation = null
            if (next != ProductDestination.DEVICES) deviceBackArmedAt = null
            destinationName = next.name
            if (next == next.primaryDestination().destination()) {
                saveProductPrimaryDestination(context, next.primaryDestination())
            }
        }
    }

    fun navigateToPrimary(next: ProductPrimaryDestination) {
        navigateTo(next.destination())
    }

    fun selectSessionTab(sessionId: java.util.UUID, addIfMissing: Boolean): Boolean {
        val session = snapshot.sessions.firstOrNull { it.id == sessionId }
        val pc = session?.let { selected -> snapshot.pcs.firstOrNull { it.id == selected.pcId } }
        if (!isSessionTabOpenable(session, pc, repository.terminalEngine(sessionId) != null)) return false
        val value = sessionId.toString()
        val next = if (addIfMissing && value !in openedSessionIds) openedSessionIds + value else openedSessionIds
        if (value !in next) return false
        openedSessionIds = next
        selectedSessionId = value
        saveProductSessionTabs(context, next, value)
        return true
    }

    CliNotificationNavigation(snapshot) { sessionId ->
        if (selectSessionTab(sessionId, addIfMissing = true)) {
            navigateTo(ProductDestination.SESSIONS)
            true
        } else false
    }

    fun removeSessionTabState(sessionId: java.util.UUID) {
        val value = sessionId.toString()
        if (value !in openedSessionIds) return
        val removedIndex = openedSessionIds.indexOf(value)
        val next = openedSessionIds - value
        val nextSelected = when {
            selectedSessionId != value -> selectedSessionId?.takeIf(next::contains)
            next.isEmpty() -> null
            else -> next[removedIndex.coerceAtMost(next.lastIndex)]
        }
        openedSessionIds = next
        selectedSessionId = nextSelected
        saveProductSessionTabs(context, next, nextSelected)
    }

    fun closeLocalSessionTab(sessionId: java.util.UUID) {
        removeSessionTabState(sessionId)
        scope.launch {
            try {
                repository.closeSessionView(sessionId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                snackbarHostState.showSnackbar(
                    safeOperationMessage(error, unavailableOperationMessage, activeSessionDeleteMessage),
                )
            }
        }
    }

    LaunchedEffect(
        snapshot.signedIn,
        snapshot.connectionState,
        snapshot.sessions.map { Triple(it.id, it.state, it.online) },
        snapshot.pcs,
        snapshot.devices,
        snapshot.pcSessionCatalogErrors,
        snapshot.pcSessionCatalogObservations,
        openedSessionIds,
    ) {
        val retained = retainedCliSessionTabs(snapshot, openedSessionIds).toHashSet()
        // A host protocol failure is actionable only while the user still has
        // that tab open and the catalog row remains present. Keep the tab long
        // enough to read/copy its authenticated TL-DIAG; this never restores a
        // renderer or its old buffer and is cleared by the normal close path.
        retained += retainedProtocolDiagnosticSessionIds(snapshot, openedSessionIds)
            .map { it.toString() }
        // Use the same local close path as a manual tab close: persist selection,
        // prune per-tab input preferences, and release renderers/subscriptions.
        openedSessionIds.filterNot(retained::contains).forEach { closeLocalSessionTab(java.util.UUID.fromString(it)) }
    }

    val deviceBackExitMessage = stringResource(R.string.devices_back_again_to_exit)
    fun backFromFiles(): Boolean {
        val files = snapshot.remoteFileBrowser
        if (destination != ProductDestination.FILES || files.pcId == null) return false
        aiWorkspace.fileLocation?.let { origin ->
            if (origin.pcId == files.pcId && (files.currentPath.equals(origin.directory, true) || files.error != null)) {
                aiWorkspace.selected = origin.sessionId
                aiWorkspace.fileLocation = null
                navigateTo(ProductDestination.AI)
                return true
            }
        }
        val parent = remoteFileParentTarget(files.currentPath, files.parentPath) ?: return false
        if (!files.loading) scope.launch {
            try { repository.browseRemoteDirectory(files.pcId, files.pcName, parent, null, "") }
            catch (error: CancellationException) { throw error }
            catch (error: Throwable) { snackbarHostState.showSnackbar(safeOperationMessage(error, unavailableOperationMessage)) }
        }
        return true
    }
    BackHandler(
        enabled = destination == ProductDestination.SESSIONS ||
            destination == ProductDestination.AI || destination == ProductDestination.SETTINGS ||
            destination == ProductDestination.DEVICES ||
            destination.primaryDestination().destination() != destination,
    ) {
        when {
            backFromFiles() -> Unit
            destination == ProductDestination.AI || destination == ProductDestination.SETTINGS -> navigateTo(ProductDestination.DEVICES)
            destination == ProductDestination.SESSIONS -> {
                deviceBackArmedAt = null
                navigateTo(ProductDestination.DEVICES)
            }
            destination.primaryDestination().destination() != destination -> {
                navigateTo(destination.primaryDestination().destination())
            }
            destination == ProductDestination.DEVICES -> {
                val now = android.os.SystemClock.elapsedRealtime()
                if (shouldExitAfterDeviceBack(now, deviceBackArmedAt)) {
                    deviceBackArmedAt = null
                    (context as? android.app.Activity)?.finish()
                } else {
                    deviceBackArmedAt = now
                    Toast.makeText(context, deviceBackExitMessage, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun runOperation(operation: suspend () -> Unit, onComplete: () -> Unit) {
        scope.launch {
            try {
                operation()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                snackbarHostState.showSnackbar(
                    safeOperationMessage(error, unavailableOperationMessage, activeSessionDeleteMessage),
                )
            } finally {
                onComplete()
            }
        }
    }

    fun runOperation(operation: suspend () -> Unit) = runOperation(operation, {})

    fun refresh() {
        if (deviceRefreshInProgress(refreshInFlight, snapshot.connectionState)) return
        refreshInFlight = true
        runOperation(repository::refresh) {
            refreshInFlight = false
            agentUpdates.refreshOffers(repository.snapshot.value.pcs, force = true)
        }
    }

    fun refreshCurrentDestination() {
        if (destination != ProductDestination.FILES) {
            refresh()
            return
        }
        val pcId = selectedRemotePcId
            ?.let { value -> runCatching { java.util.UUID.fromString(value) }.getOrNull() }
            ?: return
        val pcName = snapshot.pcs.firstOrNull { pc -> pc.id == pcId }?.name
            ?: selectedRemotePcName
        val currentState = snapshot.remoteFileBrowser.takeIf { state -> state.pcId == pcId } ?: return
        if (currentState.loading) return
        val currentPath = currentState.currentPath
        runOperation {
            repository.browseRemoteDirectory(pcId, pcName, currentPath, null, currentState.query)
        }
    }

    suspend fun runSessionOperation(operation: suspend () -> Unit) {
        try {
            operation()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            snackbarHostState.showSnackbar(
                (error as? SessionOpenException)?.failure?.localizedMessage(context)
                    ?: safeOperationMessage(error, unavailableOperationMessage, activeSessionDeleteMessage),
            )
        }
    }

    if (BuildConfig.DEBUG) {
        TailFirstE2EProductBridge.configureDebugIdentity(
            androidDeviceId = debugAndroidDeviceId(context),
            terminalThemeScheme = tailFirstTerminalThemeScheme(terminalPreferences),
        )
        val tailFirstController = TailFirstE2EProductBridge.Controller { operation, requestId, arguments ->
            executeTailFirstProductOperation(
                repository = repository,
                operation = operation,
                requestId = requestId,
                arguments = arguments,
                foregroundWindowFocused = {
                    val activity = context as? android.app.Activity
                    activity != null && !activity.isFinishing && !activity.isDestroyed && activity.hasWindowFocus()
                },
                onSelectSession = { sessionId ->
                    withContext(Dispatchers.Main.immediate) {
                        check(selectSessionTab(sessionId, addIfMissing = true))
                        navigateTo(ProductDestination.SESSIONS)
                    }
                },
                onCloseSession = { sessionId ->
                    withContext(Dispatchers.Main.immediate) { removeSessionTabState(sessionId) }
                },
            )
        }
        SideEffect { TailFirstE2EProductBridge.register(tailFirstController) }
        DisposableEffect(Unit) {
            onDispose { TailFirstE2EProductBridge.unregister() }
        }
    }

    if (!snapshot.signedIn) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
        ) { innerPadding ->
            ProductSignInPage(
                snapshot = snapshot,
                onSignIn = { username, password, onComplete ->
                    val submittedPassword = password.copyOf()
                    password.fill('\u0000')
                    runOperation({ repository.signIn(username, submittedPassword) }, onComplete)
                },
                onConfigureServer = { url, onComplete ->
                    scope.launch {
                        try { repository.configureServer(url); onComplete(null) }
                        catch (error: CancellationException) { throw error }
                        catch (error: Throwable) { onComplete(safeOperationMessage(error, unavailableOperationMessage)) }
                    }
                },
                onRegister = { onComplete ->
                    runOperation(repository::beginEmbeddedRegistration, onComplete)
                },
                modifier = Modifier.padding(innerPadding),
            )
        }
        ProductUpdateDialog(
            update = snapshot.updateStatus,
            onDismiss = repository::dismissUpdate,
            onDownload = { runOperation(repository::downloadUpdate) },
            onCancelDownload = repository::cancelUpdateDownload,
            onInstall = onInstallUpdate,
        )
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wide = maxWidth >= 700.dp
        val density = LocalDensity.current
        val sessionWide = useWideSessionLayout(
            widthDp = maxWidth.value.roundToInt(),
            heightDp = maxHeight.value.roundToInt(),
            imeVisible = productImeInsets().getBottom(density) > 0,
        )
        Scaffold(
            topBar = {
                if (destination.primaryDestination().destination() != destination && destination != ProductDestination.SESSIONS) {
                    ProductTopBar(
                        destination = destination,
                        onBack = if (destination == ProductDestination.SESSIONS) {
                            null
                        } else {
                            { navigateTo(destination.primaryDestination().destination()) }
                        },
                        onRefresh = ::refreshCurrentDestination,
                        refreshEnabled = if (destination != ProductDestination.FILES) {
                            true
                        } else {
                            val selectedPcId = selectedRemotePcId?.let { value ->
                                runCatching { java.util.UUID.fromString(value) }.getOrNull()
                            }
                            selectedPcId != null &&
                                snapshot.remoteFileBrowser.pcId == selectedPcId &&
                                !snapshot.remoteFileBrowser.loading
                        },
                        refreshContentDescription = stringResource(
                            if (destination == ProductDestination.FILES) {
                                R.string.remote_files_refresh_current
                            } else {
                                R.string.action_refresh
                            },
                        ),
                    )
                }
            },
            bottomBar = {
                if (!wide && !(destination == ProductDestination.AI && productImeInsets().getBottom(density) > 0)) {
                    ProductBottomNavigation(destination.primaryDestination(), onDestinationSelected = ::navigateToPrimary)
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                if (destination == ProductDestination.DEVICES) {
                    val refreshing = deviceRefreshInProgress(refreshInFlight, snapshot.connectionState)
                    val refreshDescription = stringResource(R.string.action_refresh)
                    IconButton(
                        onClick = ::refresh,
                        enabled = !refreshing,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag(DEVICE_REFRESH_ACTION_TEST_TAG)
                            .semantics { contentDescription = refreshDescription },
                    ) {
                        if (refreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            },
            containerColor = MaterialTheme.colorScheme.background,
        ) { innerPadding ->
            val layoutDirection = LocalLayoutDirection.current
            val imeBottomPixels = productImeInsets().getBottom(density)
            val scaffoldBottomPixels = with(density) { innerPadding.calculateBottomPadding().roundToPx() }
            val imeAvoidance = sessionImeAvoidance(
                imeBottom = if (destination == ProductDestination.SESSIONS) imeBottomPixels else 0,
                scaffoldBottom = scaffoldBottomPixels,
            )
            val contentPadding = PaddingValues(
                start = innerPadding.calculateStartPadding(layoutDirection),
                top = innerPadding.calculateTopPadding(),
                end = innerPadding.calculateEndPadding(layoutDirection),
                bottom = with(density) { imeAvoidance.scaffoldBottom.toDp() },
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
            ) {
                if (wide) {
                    ProductNavigationRail(destination.primaryDestination(), onDestinationSelected = ::navigateToPrimary)
                    VerticalDivider(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(1.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                    )
                }
                ProductContent(
                    aiWorkspace = aiWorkspace,
                    onOpenAi = { navigateTo(ProductDestination.AI) },
                    onOpenAiDevices = { navigateTo(ProductDestination.DEVICES) },
                    onOpenAiDirectory = { location ->
                        val host = aiWorkspace.catalogs[location.pcId]?.hostId
                        check(destinationName == ProductDestination.AI.name && aiWorkspace.selected == location.sessionId)
                        val pc = repository.snapshot.value.pcs.singleOrNull { it.id == location.pcId && it.online && it.remoteRoutingEnabled }
                            ?: error(context.getString(R.string.ai_directory_pc_unavailable))
                        check(PcCapabilityIds.FILE_OPERATIONS_V1 in pc.capabilities) { context.getString(R.string.ai_directory_upgrade) }
                        repository.browseRemoteDirectory(pc.id, pc.name, location.directory, null, "")
                        val files = repository.snapshot.value.remoteFileBrowser
                        check(files.pcId == pc.id && files.currentPath.equals(location.directory, true) && files.error == null) {
                            context.getString(R.string.ai_directory_unavailable)
                        }
                        check(destinationName == ProductDestination.AI.name && aiWorkspace.selected == location.sessionId &&
                            aiWorkspace.catalogs[location.pcId]?.hostId == host)
                        aiWorkspace.fileLocation = location
                        selectedRemotePcId = pc.id.toString(); selectedRemotePcName = pc.name
                        navigateTo(ProductDestination.FILES)
                    },
                    modifier = Modifier.weight(1f),
                    destination = destination,
                    sessionContentBottomPixels = if (destination == ProductDestination.SESSIONS) {
                        imeAvoidance.contentBottom
                    } else {
                        0
                    },
                    snapshot = snapshot,
                    foreground = foreground,
                    foregroundGeneration = foregroundGeneration,
                    wide = if (destination == ProductDestination.SESSIONS) sessionWide else wide,
                    selectedSessionId = selectedSessionId,
                    openedSessionIds = openedSessionIds,
                    onSessionSelected = {
                        // Device-page rows and existing session tabs share this
                        // callback. Adding is idempotent for an existing tab and
                        // is required when Devices opens a session for the first
                        // time.
                        selectSessionTab(it, addIfMissing = true)
                    },
                    onCloseSessionTab = ::closeLocalSessionTab,
                    // Opening a session is the command-line entry point. The
                    // server lease is requested here, so the terminal has no
                    // separate "申请控制" button.
                    onOpenSession = { sessionId ->
                        runSessionOperation {
                            val selected = repository.snapshot.value.sessions.firstOrNull { it.id == sessionId }
                            if (selected?.state != SessionState.RUNNING) {
                                repository.openSession(sessionId)
                            } else {
                                repository.requestControl(sessionId)
                            }
                        }
                    },
                    onReleaseControl = { sessionId ->
                        runOperation { repository.releaseControl(sessionId) }
                    },
                    onRequestNetworkCheck = { sessionId, kind ->
                        runOperation { repository.requestNetworkCheck(sessionId, kind) }
                    },
                    onResizeSessionWindow = repository::resizeSessionWindow,
                    onLoadTranscript = { sessionId ->
                        scope.launch { runSessionOperation { repository.loadTranscriptBefore(sessionId) } }
                    },
                    onClearTranscript = repository::clearTranscript,
                    onBeginFrozenHistory = { sessionId ->
                        scope.launch { runSessionOperation { repository.beginFrozenHistory(sessionId) } }
                    },
                    onLoadFrozenHistory = { sessionId ->
                        scope.launch { runSessionOperation { repository.loadFrozenHistoryBefore(sessionId) } }
                    },
                    onReleaseFrozenHistory = { sessionId ->
                        scope.launch { runSessionOperation { repository.releaseFrozenHistory(sessionId) } }
                    },
                    frozenHistorySupport = repository::supportsFrozenHistory,
                    terminalEngine = repository::terminalEngine,
                    historyEngine = repository::historyEngine,
                    selectedHistoryId = selectedHistoryId,
                    onHistorySelected = { selectedHistoryId = it.historyObject.id.toString() },
                    onOpenSessions = { navigateTo(ProductDestination.SESSIONS) },
                    onOpenHistory = { navigateTo(ProductDestination.HISTORY) },
                    selectedRemotePcId = selectedRemotePcId,
                    selectedRemotePcName = selectedRemotePcName,
                    remoteDirectoryFavorites = remoteDirectoryFavorites,
                    expandedPcIds = expandedPcIds,
                    onTogglePcExpanded = { pcId ->
                        val value = pcId.toString()
                        expandedPcIds = if (value in expandedPcIds) expandedPcIds - value else expandedPcIds + value
                        saveExpandedProductPcs(context, expandedPcIds)
                    },
                    onOpenShellDirectory = { pcId, path ->
                        val pc = snapshot.pcs.firstOrNull { it.id == pcId }
                        if (pc != null && pc.online) {
                            aiWorkspace.fileLocation = null
                            selectedRemotePcId = pc.id.toString()
                            selectedRemotePcName = pc.name
                            navigateTo(ProductDestination.FILES)
                            runOperation { repository.browseRemoteDirectory(pc.id, pc.name, path, null) }
                        }
                    },
                    onBrowsePc = { pc ->
                        aiWorkspace.fileLocation = null
                        selectedRemotePcId = pc.id.toString()
                        selectedRemotePcName = pc.name
                        navigateTo(ProductDestination.FILES)
                        runOperation {
                            repository.browseRemoteDirectory(pc.id, pc.name, "", null)
                        }
                    },
                    agentUpdateState = agentUpdateState,
                    onAgentUpdateRequested = { pc -> agentUpdates.open(pc, checkForUpdate = true) },
                    onAgentUpdateDetails = { pc -> agentUpdates.open(pc) },
                    onDismissAgentUpdateNotice = agentUpdates::dismissNotice,
                    onOpenDownloads = {
                        selectedRemotePcId = null
                        selectedRemotePcName = ""
                        navigateTo(ProductDestination.DOWNLOADS)
                    },
                    onOpenRemoteFavorite = { favorite ->
                        aiWorkspace.fileLocation = null
                        val currentPcName = snapshot.pcs.firstOrNull { pc -> pc.id == favorite.pcId }
                            ?.name
                            ?: favorite.pcName
                        selectedRemotePcId = favorite.pcId.toString()
                        selectedRemotePcName = currentPcName
                        navigateTo(ProductDestination.FILES)
                        runOperation {
                            repository.browseRemoteDirectory(
                                favorite.pcId,
                                currentPcName,
                                favorite.path,
                                null,
                            )
                        }
                    },
                    onToggleRemoteFavorite = { pcId, pcName, entry ->
                        val accountScope = remoteDirectoryFavoriteScope
                        if (accountScope != null && entry.kind == RemoteFileKind.DIRECTORY) {
                            val next = toggleRemoteDirectoryFavorite(
                                remoteDirectoryFavorites,
                                RemoteDirectoryFavorite(
                                    pcId = pcId,
                                    pcName = pcName,
                                    directoryName = entry.name,
                                    path = entry.path,
                                ),
                            )
                            remoteDirectoryFavoriteStore.save(accountScope, next)
                            remoteDirectoryFavorites = next
                        }
                    },
                    onRemoveRemoteFavorite = { favorite ->
                        val accountScope = remoteDirectoryFavoriteScope
                        if (accountScope != null) {
                            val next = removeRemoteDirectoryFavorite(remoteDirectoryFavorites, favorite)
                            remoteDirectoryFavoriteStore.save(accountScope, next)
                            remoteDirectoryFavorites = next
                        }
                    },
                    onBrowseRemoteDirectory = { pcId, pcName, path, offset, query ->
                        runOperation { repository.browseRemoteDirectory(pcId, pcName, path, offset, query) }
                    },
                    onDownloadRemoteEntry = { pcId, pcName, entry ->
                        onCreateRemoteDocument(remoteDownloadSelection(pcId, pcName, entry))
                    },
                    onOpenRemoteShell = { pcId, path, command ->
                        scope.launch {
                            try {
                                val sessionId = repository.openRemoteShell(pcId, path, command)
                                if (selectSessionTab(sessionId, addIfMissing = true)) {
                                    navigateTo(ProductDestination.SESSIONS)
                                }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Throwable) {
                                snackbarHostState.showSnackbar(
                                    safeOperationMessage(error, unavailableOperationMessage, activeSessionDeleteMessage),
                                )
                            }
                        }
                    },
                    onCancelRemoteDownload = { runOperation { repository.cancelRemoteDownload(it) } },
                    onRetryRemoteDownload = { record ->
                        onCreateRemoteDocument(
                            RemoteFileDownloadSelection(
                                pcId = record.pcId,
                                pcName = record.pcName,
                                remotePath = record.remotePath,
                                suggestedFilename = record.filename,
                                directoryZip = record.directoryZip,
                                retryRecordId = record.id,
                            ),
                        )
                    },
                    onDeleteRemoteDownloadRecord = repository::deleteRemoteDownloadRecord,
                    devicesRefreshing = deviceRefreshInProgress(refreshInFlight, snapshot.connectionState),
                    onRefreshDevices = ::refresh,
                    themePreference = themePreference,
                    onThemePreferenceChanged = onThemePreferenceChanged,
                    keepScreenOn = keepScreenOn,
                    onKeepScreenOnChanged = onKeepScreenOnChanged,
                    onSignIn = { runOperation(repository::signIn) },
                    onSignOut = { signOutConfirmation = true },
                    onCheckForUpdate = { runOperation { repository.checkForUpdate(force = true) } },
                    onTerminalAction = { sessionId, action ->
                        runOperation { repository.sendTerminalAction(sessionId, action) }
                    },
                    onTerminalCustomShortcut = { sessionId, shortcut ->
                        runOperation {
                            dispatchTerminalCustomShortcut(
                                shortcut = shortcut,
                                sendKeyCombination = { repository.sendTerminalKeyCombination(sessionId, it) },
                                sendQuickInput = { repository.sendPaste(sessionId, it) },
                            )
                        }
                    },
                    onPasteRequested = { pasteSessionId = it },
                    terminalInputResumeRegistry = terminalInputResumeRegistry,
                    onStopSessionRequested = { pendingStopSessionId = it },
                    onDeleteSessionRequested = { pendingDeleteSessionId = it },
                    onDeleteInactiveSessionsRequested = { pc ->
                        if (PcCapabilityIds.HOST_SESSION_CLEANUP_V1 !in pc.capabilities) {
                            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.cleanup_upgrade_required)) }
                        } else {
                            val ids = repository.snapshot.value.inactiveSessionIds(pc.id)
                            if (ids.isNotEmpty()) pendingInactiveCleanup = pc to ids
                        }
                    },
                    directRoutingPolicy = snapshot.directRoutingPolicy,
                    terminalPreferences = terminalPreferences,
                    onTerminalPreferencesChanged = onTerminalPreferencesChanged,
                    shortcutPreferences = shortcutPreferences,
                    onShortcutPreferencesChanged = onShortcutPreferencesChanged,
                    onReplay = { runOperation { repository.replayHistory(it) } },
                )
            }
        }
    }

    ProductUpdateDialog(
        update = snapshot.updateStatus,
        onDismiss = repository::dismissUpdate,
        onDownload = { runOperation(repository::downloadUpdate) },
        onCancelDownload = repository::cancelUpdateDownload,
        onInstall = onInstallUpdate,
    )
    agentUpdateState.dialog?.let { state ->
        AgentUpdateDialog(
            state = state,
            onDismiss = agentUpdates::dismiss,
            onInstall = agentUpdates::install,
            onCancel = agentUpdates::cancel,
        )
    }

    if (pasteSessionId != null) {
        PasteConfirmationDialog(
            onDismiss = { pasteSessionId = null },
            onConfirm = { text ->
                val sessionId = pasteSessionId
                pasteSessionId = null
                if (sessionId != null) {
                    runOperation {
                        dispatchAcceptedTerminalInput(
                            operation = { repository.sendCommand(sessionId, text) },
                            onAccepted = { terminalInputResumeRegistry.resume(sessionId) },
                        )
                    }
                }
            },
        )
    }
    pendingInactiveCleanup?.let { (pc, ids) ->
        InactiveSessionCleanupDialog(
            pc = pc,
            sessionIds = ids,
            repository = repository,
            onDeleted = ::removeSessionTabState,
            onDismiss = { pendingInactiveCleanup = null },
        )
    }
    if (deletableSessionId != null) {
        ConfirmActionDialog(
            title = stringResource(R.string.confirm_delete_session_title),
            message = sessionActionIdentity(snapshot, deletableSessionId) + "\n\n" + stringResource(R.string.confirm_delete_session_copy),
            confirmLabel = stringResource(R.string.confirm_delete_session),
            icon = Icons.Filled.DeleteForever,
            onDismiss = { pendingDeleteSessionId = null },
            onConfirm = {
                val sessionId = deletableSessionId
                pendingDeleteSessionId = null
                scope.launch {
                    try {
                        repository.deleteSession(sessionId)
                        removeSessionTabState(sessionId)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        snackbarHostState.showSnackbar(
                            when (error) {
                                is dev.termlink.network.production.HostDeviceUpgradeRequiredException ->
                                    context.getString(R.string.session_cleanup_upgrade_required)
                                is SessionCleanupFailedException -> context.getString(R.string.session_cleanup_failed)
                                else -> safeOperationMessage(error, unavailableOperationMessage, activeSessionDeleteMessage)
                            },
                        )
                    }
                }
            },
        )
    }
    if (stoppableSessionId != null) {
        ConfirmActionDialog(
            title = stringResource(R.string.confirm_terminate_session_title),
            message = sessionActionIdentity(snapshot, stoppableSessionId) + "\n\n" + stringResource(R.string.confirm_terminate_session_copy),
            confirmLabel = stringResource(R.string.confirm_terminate_session),
            icon = Icons.Filled.Stop,
            onDismiss = { pendingStopSessionId = null },
            onConfirm = {
                val sessionId = stoppableSessionId
                pendingStopSessionId = null
                scope.launch {
                    try {
                        repository.stopSession(sessionId)
                        removeSessionTabState(sessionId)
                        snackbarHostState.showSnackbar(sessionTerminateRequestSentMessage)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        snackbarHostState.showSnackbar(sessionTerminateRequestFailedMessage)
                    }
                }
            },
        )
    }
    if (signOutConfirmation) {
        ConfirmActionDialog(
            title = stringResource(R.string.confirm_sign_out_title),
            message = stringResource(R.string.confirm_sign_out_copy),
            confirmLabel = stringResource(R.string.confirm_sign_out),
            icon = Icons.Filled.Warning,
            onDismiss = { signOutConfirmation = false },
            onConfirm = {
                signOutConfirmation = false
                runOperation(repository::signOut)
            },
        )
    }
}

@Composable
private fun ProductSignInPage(
    snapshot: ProductSnapshot,
    onSignIn: (String, CharArray, () -> Unit) -> Unit,
    onConfigureServer: (String, (String?) -> Unit) -> Unit,
    onRegister: (() -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    var registrationLaunching by remember { mutableStateOf(false) }
    var serverApplying by remember { mutableStateOf(false) }
    var serverDialogVisible by remember { mutableStateOf(false) }
    var serverDraftUrl by remember { mutableStateOf("") }
    var serverError by remember { mutableStateOf<String?>(null) }
    var focusedField by remember { mutableStateOf<String?>(null) }
    val scrollState = rememberScrollState()
    val imeVisible = productImeInsets().getBottom(LocalDensity.current) > 0
    val editServerDescription = stringResource(R.string.action_edit_server)
    var serverUrl by remember(snapshot.serverUrl) {
        mutableStateOf(snapshot.serverUrl ?: PRODUCT_PUBLIC_SERVER_URL)
    }
    LaunchedEffect(focusedField, imeVisible) {
        if (focusedField != null && imeVisible) {
            delay(120)
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(productImeInsets())
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Top,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 440.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    modifier = Modifier.size(34.dp),
                    shape = ProductShape,
                    color = Color(0xFF10151D),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Image(
                            painter = painterResource(R.drawable.termlink_mark_color),
                            contentDescription = stringResource(R.string.product_title),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(stringResource(R.string.product_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(R.string.sign_in_tagline),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(36.dp))
            Text(
                stringResource(R.string.sign_in_eyebrow),
                color = MaterialTheme.colorScheme.secondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.sign_in_heading),
                fontSize = 38.sp,
                lineHeight = 40.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.5).sp,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.sign_in_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(24.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    modifier = Modifier.size(34.dp),
                    shape = ProductShape,
                    color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
                    contentColor = MaterialTheme.colorScheme.secondary,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Shield, contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.sign_in_server_label), style = MaterialTheme.typography.labelMedium)
                    Text(
                        serverUrl,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    stringResource(R.string.status_https_endpoint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                IconButton(
                    onClick = {
                        serverDraftUrl = serverUrl
                        serverError = null
                        serverDialogVisible = true
                    },
                    enabled = !submitting && !serverApplying,
                    modifier = Modifier.semantics {
                        contentDescription = editServerDescription
                    },
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))

            if (snapshot.connectionState == ProductConnectionState.ERROR) {
                Text(
                    snapshot.connectionError ?: stringResource(R.string.connection_error_copy),
                    modifier = Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(22.dp))
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text(stringResource(R.string.sign_in_username_label)) },
                singleLine = true,
                enabled = !submitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { if (it.isFocused) focusedField = "username" },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.sign_in_password_label)) },
                singleLine = true,
                enabled = !submitting,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { if (it.isFocused) focusedField = "password" },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    if (submitting) return@Button
                    submitting = true
                    val submittedUsername = username.trim()
                    val submittedPassword = password.toCharArray()
                    password = ""
                    onSignIn(submittedUsername, submittedPassword) { submitting = false }
                },
                enabled = !submitting && username.isNotBlank() && password.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (submitting) stringResource(R.string.sign_in_working) else stringResource(R.string.sign_in_action),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    if (submitting || registrationLaunching) return@OutlinedButton
                    registrationLaunching = true
                    onRegister { registrationLaunching = false }
                },
                enabled = !submitting && !registrationLaunching,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(
                    stringResource(
                        if (registrationLaunching) R.string.registration_opening else R.string.sign_in_register,
                    ),
                )
            }

            Spacer(Modifier.height(18.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            Row(
                modifier = Modifier.padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    Icons.Filled.Shield,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.secondary,
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(R.string.sign_in_secure_native), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.sign_in_secure_native_copy),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (serverDialogVisible) {
        AlertDialog(
            onDismissRequest = { if (!serverApplying) serverDialogVisible = false },
            title = { Text(stringResource(R.string.server_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = serverDraftUrl,
                    onValueChange = { serverDraftUrl = it; serverError = null },
                    label = { Text(stringResource(R.string.server_url_label)) },
                    placeholder = { Text(stringResource(R.string.server_url_hint)) },
                    singleLine = true,
                    enabled = !serverApplying,
                    isError = serverError != null,
                    supportingText = serverError?.let { message -> { Text(message) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (serverApplying || serverDraftUrl.isBlank()) return@TextButton
                        serverApplying = true
                        onConfigureServer(serverDraftUrl.trim()) { failure ->
                            serverApplying = false
                            serverError = failure
                            if (failure == null) serverDialogVisible = false
                        }
                    },
                    enabled = !serverApplying && serverDraftUrl.isNotBlank(),
                ) {
                    Text(
                        if (serverApplying) stringResource(R.string.server_applying)
                        else stringResource(R.string.action_save),
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { serverDialogVisible = false },
                    enabled = !serverApplying,
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun ProductUpdateDialog(
    update: ProductUpdateStatus,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: (String) -> Unit,
) {
    if (!update.dialogVisible || update.decision !in setOf(
            ProductUpdateDecision.OPTIONAL,
            ProductUpdateDecision.REQUIRED,
        )
    ) {
        return
    }
    val download = update.downloadState
    val active = download is ProductUpdateDownloadState.Downloading ||
        download is ProductUpdateDownloadState.Verifying
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.update_dialog_title, update.versionName ?: "-"))
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(
                        R.string.update_dialog_build_size,
                        update.buildNumber ?: 0L,
                        formatProductBytes(update.artifactSizeBytes ?: 0L),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                update.releaseNotes?.let { notes ->
                    Text(
                        stringResource(R.string.update_dialog_release_notes),
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(notes, style = MaterialTheme.typography.bodyMedium)
                }
                when (download) {
                    ProductUpdateDownloadState.Idle -> Text(
                        stringResource(R.string.update_dialog_verification_copy),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    is ProductUpdateDownloadState.Downloading -> {
                        val progress = if (download.totalBytes > 0L) {
                            (download.downloadedBytes.toFloat() / download.totalBytes)
                                .coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            stringResource(
                                R.string.update_dialog_progress,
                                formatProductBytes(download.downloadedBytes),
                                formatProductBytes(download.totalBytes),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    ProductUpdateDownloadState.Verifying -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.update_dialog_verifying))
                    }
                    is ProductUpdateDownloadState.Ready -> Text(
                        stringResource(R.string.update_dialog_ready),
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    is ProductUpdateDownloadState.Failed -> Text(
                        stringResource(R.string.update_download_failed),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            when (download) {
                ProductUpdateDownloadState.Idle -> TextButton(onClick = onDownload) {
                    Text(stringResource(R.string.update_action_download))
                }
                is ProductUpdateDownloadState.Failed -> TextButton(onClick = onDownload) {
                    Text(stringResource(R.string.update_action_retry))
                }
                is ProductUpdateDownloadState.Ready -> TextButton(
                    onClick = { onInstall(download.apkPath) },
                ) {
                    Text(stringResource(R.string.update_action_install))
                }
                is ProductUpdateDownloadState.Downloading,
                ProductUpdateDownloadState.Verifying,
                -> TextButton(onClick = onCancelDownload) {
                    Text(stringResource(R.string.action_cancel_download))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(if (active) R.string.update_action_hide else R.string.update_action_later))
            }
        },
    )
}

private fun formatProductBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024f * 1024f))
    bytes >= 1024L -> String.format(Locale.getDefault(), "%.1f KB", bytes / 1024f)
    else -> "$bytes B"
}
private fun loadTerminalDisplayPreferences(context: android.content.Context): TerminalDisplayPreferences {
    val preferences = context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
    val loaded = TerminalDisplayPreferences(
        fontScheme = TerminalFontScheme.fromWireValue(preferences.getString(TERMINAL_FONT_SCHEME_KEY, null)),
        customFontDisplayName = preferences.getString(TERMINAL_CUSTOM_FONT_NAME_KEY, null),
        customFontSha256 = preferences.getString(TERMINAL_CUSTOM_FONT_SHA256_KEY, null),
        fontSizeSp = preferences.getFloat(TERMINAL_FONT_SIZE_KEY, 14f),
        lineSpacingMultiplier = preferences.getFloat(TERMINAL_LINE_SPACING_KEY, 1f),
        foregroundArgb = preferences.getInt(TERMINAL_FOREGROUND_KEY, 0xFFE9EEF5.toInt()),
        backgroundArgb = preferences.getInt(TERMINAL_BACKGROUND_KEY, 0xFF080B10.toInt()),
    ).normalized
    return if (loaded.fontScheme == TerminalFontScheme.CUSTOM && !TerminalFontStore.hasCustomFont(context)) {
        loaded.copy(fontScheme = TerminalFontScheme.BUNDLED_NERD_FONT)
    } else loaded
}
private fun saveTerminalDisplayPreferences(
    context: android.content.Context,
    value: TerminalDisplayPreferences,
) {
    val normalized = value.normalized
    context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
        .edit()
        .putString(TERMINAL_FONT_SCHEME_KEY, normalized.fontScheme.wireValue)
        .putString(TERMINAL_CUSTOM_FONT_NAME_KEY, normalized.customFontDisplayName)
        .putString(TERMINAL_CUSTOM_FONT_SHA256_KEY, normalized.customFontSha256)
        .putFloat(TERMINAL_FONT_SIZE_KEY, normalized.fontSizeSp)
        .putFloat(TERMINAL_LINE_SPACING_KEY, normalized.lineSpacingMultiplier)
        .putInt(TERMINAL_FOREGROUND_KEY, normalized.foregroundArgb)
        .putInt(TERMINAL_BACKGROUND_KEY, normalized.backgroundArgb)
        .apply()
}

internal data class ProductNavigationState(
    val primaryDestination: ProductPrimaryDestination = ProductPrimaryDestination.DEVICES,
    val selectedSessionId: String? = null,
    val openedSessionIds: List<String> = emptyList(),
    val expandedPcIds: Set<String> = emptySet(),
)

internal fun loadProductNavigationState(context: android.content.Context): ProductNavigationState {
    val preferences = context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
    val primaryDestination = preferences.getString(PRODUCT_PRIMARY_DESTINATION_KEY, null)
        ?.let { stored -> ProductPrimaryDestination.entries.firstOrNull { it.name == stored } }
        ?: ProductPrimaryDestination.DEVICES
    val openedSessionIds = parseStoredUuidArray(
        preferences.getString(PRODUCT_OPENED_SESSION_IDS_KEY, null),
    )
    val selectedSessionId = preferences.getString(PRODUCT_SELECTED_SESSION_ID_KEY, null)
        ?.takeIf { stored -> runCatching { java.util.UUID.fromString(stored) }.isSuccess }
        ?.takeIf(openedSessionIds::contains)
    val expandedPcIds = preferences.getStringSet(PRODUCT_EXPANDED_PC_IDS_KEY, emptySet())
        .orEmpty()
        .filterTo(linkedSetOf()) { stored -> runCatching { java.util.UUID.fromString(stored) }.isSuccess }
    return ProductNavigationState(primaryDestination, selectedSessionId, openedSessionIds, expandedPcIds)
}

private fun parseStoredUuidArray(value: String?): List<String> = runCatching {
    val array = JSONArray(value ?: "[]")
    buildList {
        for (index in 0 until array.length()) {
            val stored = array.optString(index)
            if (runCatching { java.util.UUID.fromString(stored) }.isSuccess && stored !in this) add(stored)
        }
    }
}.getOrDefault(emptyList())

internal fun saveProductPrimaryDestination(
    context: android.content.Context,
    destination: ProductPrimaryDestination,
) {
    context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
        .edit()
        .putString(PRODUCT_PRIMARY_DESTINATION_KEY, destination.name)
        .apply()
}

internal fun saveSelectedProductSession(context: android.content.Context, sessionId: java.util.UUID) {
    context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
        .edit()
        .putString(PRODUCT_SELECTED_SESSION_ID_KEY, sessionId.toString())
        .apply()
}

internal fun clearSelectedProductSession(context: android.content.Context) {
    context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
        .edit()
        .remove(PRODUCT_SELECTED_SESSION_ID_KEY)
        .apply()
}

internal fun saveOpenedProductSessions(context: android.content.Context, sessionIds: List<String>) {
    val normalized = sessionIds.distinct().filter { stored ->
        runCatching { java.util.UUID.fromString(stored) }.isSuccess
    }
    context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
        .edit()
        .putString(PRODUCT_OPENED_SESSION_IDS_KEY, JSONArray(normalized).toString())
        .apply()
}

internal fun saveProductSessionTabs(
    context: android.content.Context,
    sessionIds: List<String>,
    selectedSessionId: String?,
) {
    val normalized = sessionIds.distinct().filter { stored ->
        runCatching { java.util.UUID.fromString(stored) }.isSuccess
    }
    val selected = selectedSessionId?.takeIf(normalized::contains)
    retainTouchMouseSessions(context, normalized)
    context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
        .edit()
        .putString(PRODUCT_OPENED_SESSION_IDS_KEY, JSONArray(normalized).toString())
        .also { editor ->
            if (selected == null) editor.remove(PRODUCT_SELECTED_SESSION_ID_KEY)
            else editor.putString(PRODUCT_SELECTED_SESSION_ID_KEY, selected)
        }
        .apply()
}

internal fun saveExpandedProductPcs(context: android.content.Context, pcIds: Set<String>) {
    val normalized = pcIds.filterTo(linkedSetOf()) { stored ->
        runCatching { java.util.UUID.fromString(stored) }.isSuccess
    }
    context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
        .edit()
        .putStringSet(PRODUCT_EXPANDED_PC_IDS_KEY, normalized)
        .apply()
}

internal fun loadTerminalShortcutPreferences(context: android.content.Context): TerminalShortcutPreferences {
    val preferences = context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
    val defaults = TerminalShortcutPreferences().normalized
    val storedOrder = preferences.getString(TERMINAL_SHORTCUT_ORDER_KEY, null)
        ?.split(',')
        ?.mapNotNull { value -> runCatching { TerminalAction.valueOf(value) }.getOrNull() }
        ?: defaults.visibleActions
    val customShortcuts = runCatching {
        val array = JSONArray(preferences.getString(TERMINAL_CUSTOM_SHORTCUTS_KEY, "[]") ?: "[]")
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                add(
                    TerminalCustomShortcut(
                        id = item.optString("id"),
                        label = item.optString("label"),
                        value = if (item.has("value")) {
                            item.optString("value")
                        } else {
                            item.optString("keyCombination")
                        },
                        type = runCatching {
                            TerminalCustomShortcutType.valueOf(item.optString("type"))
                        }.getOrDefault(TerminalCustomShortcutType.KEY_COMBINATION),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())
    val unifiedOrder = preferences.getString(TERMINAL_UNIFIED_SHORTCUT_ORDER_KEY, null)
        ?.split(',')
        ?.map(String::trim)
        ?.filter(String::isNotEmpty)
        ?: storedOrder.map(::terminalBuiltInShortcutOrderKey) +
            customShortcuts.map { terminalCustomShortcutOrderKey(it.id) }
    val customShortcutRows = if (preferences.contains(TERMINAL_CUSTOM_SHORTCUT_ROWS_KEY)) {
        runCatching {
            val rows = JSONArray(preferences.getString(TERMINAL_CUSTOM_SHORTCUT_ROWS_KEY, "[[],[]]") ?: "[[],[]]")
            List(TERMINAL_SHORTCUT_DOCK_ROW_COUNT) { rowIndex ->
                val row = rows.optJSONArray(rowIndex) ?: JSONArray()
                buildList {
                    for (index in 0 until row.length()) {
                        row.optString(index).takeIf(String::isNotBlank)?.let(::add)
                    }
                }
            }
        }.getOrDefault(emptyList())
    } else {
        emptyList()
    }
    val dockLayout = runCatching {
        TerminalShortcutDockLayout.valueOf(
            preferences.getString(
                TERMINAL_SHORTCUT_DOCK_LAYOUT_KEY,
                TerminalShortcutDockLayout.TWO_ROWS.name,
            ) ?: TerminalShortcutDockLayout.TWO_ROWS.name,
        )
    }.getOrDefault(TerminalShortcutDockLayout.TWO_ROWS)
    val singleRowCustomShortcutOrder = if (preferences.contains(TERMINAL_CUSTOM_SHORTCUT_ONE_ROW_ORDER_KEY)) {
        runCatching {
            val order = JSONArray(
                preferences.getString(TERMINAL_CUSTOM_SHORTCUT_ONE_ROW_ORDER_KEY, "[]") ?: "[]",
            )
            buildList {
                for (index in 0 until order.length()) {
                    order.optString(index).takeIf(String::isNotBlank)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    } else {
        emptyList()
    }
    return TerminalShortcutPreferences(
        labels = TerminalAction.entries.associateWith { action ->
            preferences.getString(TERMINAL_SHORTCUT_PREFIX + action.name, defaults.label(action)) ?: defaults.label(action)
        },
        visibleActions = storedOrder,
        customShortcuts = customShortcuts,
        dockLayout = dockLayout,
        singleRowCustomShortcutOrder = singleRowCustomShortcutOrder,
        customShortcutRows = customShortcutRows,
        shortcutOrder = unifiedOrder,
    ).normalized
}

internal fun saveTerminalShortcutPreferences(
    context: android.content.Context,
    value: TerminalShortcutPreferences,
) {
    val normalized = value.normalized
    val customShortcuts = JSONArray().apply {
        normalized.customShortcuts.forEach { shortcut ->
            put(
                JSONObject()
                    .put("id", shortcut.id)
                    .put("label", shortcut.label)
                    .put("type", shortcut.type.name)
                    .put("value", shortcut.value)
                    .apply {
                        if (shortcut.type == TerminalCustomShortcutType.KEY_COMBINATION) {
                            put("keyCombination", shortcut.keyCombination)
                        }
                    },
            )
        }
    }
    val customShortcutRows = JSONArray().apply {
        normalized.customShortcutRows.forEach { row -> put(JSONArray(row)) }
    }
    context.getSharedPreferences(PRODUCT_PREFERENCES, android.content.Context.MODE_PRIVATE)
        .edit()
        .apply {
            normalized.labels.forEach { (action, label) -> putString(TERMINAL_SHORTCUT_PREFIX + action.name, label) }
        }
        .putString(TERMINAL_SHORTCUT_ORDER_KEY, normalized.visibleActions.joinToString(",") { it.name })
        .putString(TERMINAL_CUSTOM_SHORTCUTS_KEY, customShortcuts.toString())
        .putString(TERMINAL_UNIFIED_SHORTCUT_ORDER_KEY, normalized.shortcutOrder.joinToString(","))
        .putString(TERMINAL_CUSTOM_SHORTCUT_ROWS_KEY, customShortcutRows.toString())
        .putString(TERMINAL_SHORTCUT_DOCK_LAYOUT_KEY, normalized.dockLayout.name)
        .putString(
            TERMINAL_CUSTOM_SHORTCUT_ONE_ROW_ORDER_KEY,
            JSONArray(normalized.singleRowCustomShortcutOrder).toString(),
        )
        .apply()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductTopBar(
    destination: ProductDestination,
    onBack: (() -> Unit)?,
    onRefresh: () -> Unit,
    refreshEnabled: Boolean,
    refreshContentDescription: String,
) {
    CenterAlignedTopAppBar(
        title = { Text(destination.localizedLabel(), style = MaterialTheme.typography.titleLarge) },
        expandedHeight = if (destination == ProductDestination.FILES) 56.dp else Dp.Unspecified,
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(
                        if (destination == ProductDestination.FILES) R.string.remote_files_back_to_devices
                        else R.string.action_back,
                    ))
                }
            }
        },
        actions = {
            IconButton(onClick = onRefresh, enabled = refreshEnabled) {
                Icon(Icons.Filled.Refresh, contentDescription = refreshContentDescription)
            }
        },
    )
}

@Composable
private fun ProductNavigationRail(
    destination: ProductPrimaryDestination,
    onDestinationSelected: (ProductPrimaryDestination) -> Unit,
) {
    Box(Modifier.fillMaxHeight().width(88.dp).verticalScroll(rememberScrollState())) {
        NavigationRail(
            modifier = Modifier.width(88.dp).testTag("product-navigation-rail"),
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            Spacer(Modifier.height(12.dp))
            ProductPrimaryDestination.entries.forEach { item ->
                NavigationRailItem(
                    selected = destination == item,
                    onClick = { onDestinationSelected(item) },
                    icon = { Icon(item.icon(), contentDescription = item.localizedLabel()) },
                    label = { Text(item.localizedLabel(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
    }
}

@Composable
private fun ProductBottomNavigation(
    destination: ProductPrimaryDestination,
    onDestinationSelected: (ProductPrimaryDestination) -> Unit,
) {
    Surface(modifier = Modifier.testTag("product-bottom-navigation"), color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(64.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProductPrimaryDestination.entries.forEach { item ->
                NavigationBarItem(
                    selected = destination == item,
                    onClick = { onDestinationSelected(item) },
                    icon = { Icon(item.icon(), contentDescription = item.localizedLabel()) },
                    label = { Text(item.localizedLabel(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

internal fun ProductPrimaryDestination.icon(): ImageVector = when (this) {
    ProductPrimaryDestination.DEVICES -> Icons.Filled.Devices
    ProductPrimaryDestination.SESSIONS -> Icons.Filled.Terminal
    ProductPrimaryDestination.AI -> Icons.Filled.AutoAwesome
    ProductPrimaryDestination.SETTINGS -> Icons.Filled.Settings
}

@Composable
internal fun ProductPrimaryDestination.localizedLabel(): String = when (this) {
    ProductPrimaryDestination.DEVICES -> stringResource(R.string.nav_devices)
    ProductPrimaryDestination.SESSIONS -> stringResource(R.string.nav_sessions)
    ProductPrimaryDestination.AI -> "AI"
    ProductPrimaryDestination.SETTINGS -> stringResource(R.string.nav_settings)
}

@Composable
internal fun ProductDestination.localizedLabel(): String = when (this) {
    ProductDestination.DEVICES -> stringResource(R.string.nav_devices)
    ProductDestination.FILES -> stringResource(R.string.nav_files)
    ProductDestination.DOWNLOADS -> stringResource(R.string.nav_downloads)
    ProductDestination.SESSIONS -> stringResource(R.string.nav_sessions)
    ProductDestination.AI -> "AI"
    ProductDestination.ACTIVITY -> stringResource(R.string.nav_activity)
    ProductDestination.HISTORY -> stringResource(R.string.nav_history)
    // Retained enum values are never exposed by the shell.
    ProductDestination.MEMBERSHIP,
    ProductDestination.TRUSTED_DEVICES -> label
    ProductDestination.ACCOUNT -> stringResource(R.string.nav_account)
    ProductDestination.SETTINGS -> stringResource(R.string.nav_settings)
}

@Composable
internal fun SessionState.localizedLabel(): String = when (this) {
    SessionState.RUNNING -> stringResource(R.string.session_running)
    SessionState.INTERRUPTED -> stringResource(R.string.session_interrupted)
    SessionState.EXITED -> stringResource(R.string.session_exited)
}

@Composable
internal fun dev.termlink.model.HistoryObject.Kind.localizedLabel(): String = when (this) {
    dev.termlink.model.HistoryObject.Kind.CHUNK -> stringResource(R.string.history_chunk)
    dev.termlink.model.HistoryObject.Kind.SNAPSHOT -> stringResource(R.string.history_snapshot)
}

internal const val DEVICE_PULL_TO_REFRESH_TEST_TAG = "device-pull-to-refresh"
internal const val DEVICE_REFRESH_ACTION_TEST_TAG = "device-refresh-action"

internal fun deviceRefreshInProgress(
    refreshInFlight: Boolean,
    connectionState: ProductConnectionState,
): Boolean = refreshInFlight || connectionState == ProductConnectionState.CONNECTING

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductContent(
    aiWorkspace: AiWorkspace,
    onOpenAi: () -> Unit,
    onOpenAiDevices: () -> Unit,
    onOpenAiDirectory: suspend (AiFileLocation) -> Unit,
    modifier: Modifier,
    destination: ProductDestination,
    sessionContentBottomPixels: Int,
    snapshot: ProductSnapshot,
    foreground: Boolean,
    foregroundGeneration: Long,
    wide: Boolean,
    selectedSessionId: String?,
    openedSessionIds: List<String>,
    onSessionSelected: (java.util.UUID) -> Boolean,
    onCloseSessionTab: (java.util.UUID) -> Unit,
    onOpenSession: suspend (java.util.UUID) -> Unit,
    onReleaseControl: (java.util.UUID) -> Unit,
    onRequestNetworkCheck: (java.util.UUID, DirectNetworkCheckKind) -> Unit,
    onResizeSessionWindow: suspend (java.util.UUID, TerminalViewportMetrics?) -> TerminalSize,
    onLoadTranscript: (java.util.UUID) -> Unit,
    onClearTranscript: (java.util.UUID) -> Unit,
    onBeginFrozenHistory: (java.util.UUID) -> Unit,
    onLoadFrozenHistory: (java.util.UUID) -> Unit,
    onReleaseFrozenHistory: (java.util.UUID) -> Unit,
    frozenHistorySupport: (java.util.UUID) -> Boolean?,
    terminalEngine: (java.util.UUID) -> TerminalViewportEngine?,
    historyEngine: (java.util.UUID) -> TerminalViewportEngine?,
    selectedHistoryId: String?,
    onHistorySelected: (HistoryEntry) -> Unit,
    onOpenSessions: () -> Unit,
    onOpenHistory: () -> Unit,
    selectedRemotePcId: String?,
    selectedRemotePcName: String,
    remoteDirectoryFavorites: List<RemoteDirectoryFavorite>,
    expandedPcIds: Set<String>,
    onTogglePcExpanded: (java.util.UUID) -> Unit,
    onOpenShellDirectory: (java.util.UUID, String) -> Unit,
    onBrowsePc: (PcSummary) -> Unit,
    agentUpdateState: AgentUpdateUiState,
    onAgentUpdateRequested: (PcSummary) -> Unit,
    onAgentUpdateDetails: (PcSummary) -> Unit,
    onDismissAgentUpdateNotice: (java.util.UUID) -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenRemoteFavorite: (RemoteDirectoryFavorite) -> Unit,
    onToggleRemoteFavorite: (java.util.UUID, String, RemoteFileEntry) -> Unit,
    onRemoveRemoteFavorite: (RemoteDirectoryFavorite) -> Unit,
    onBrowseRemoteDirectory: (java.util.UUID, String, String, Long?, String) -> Unit,
    onDownloadRemoteEntry: (java.util.UUID, String, RemoteFileEntry) -> Unit,
    onOpenRemoteShell: (java.util.UUID, String, TerminalCommandCapability) -> Unit,
    onCancelRemoteDownload: (java.util.UUID) -> Unit,
    onRetryRemoteDownload: (RemoteDownloadRecord) -> Unit,
    onDeleteRemoteDownloadRecord: (java.util.UUID) -> Unit,
    devicesRefreshing: Boolean,
    onRefreshDevices: () -> Unit,
    themePreference: ProductThemePreference,
    onThemePreferenceChanged: (ProductThemePreference) -> Unit,
    keepScreenOn: Boolean,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    terminalPreferences: TerminalDisplayPreferences,
    onTerminalPreferencesChanged: (TerminalDisplayPreferences) -> Unit,
    shortcutPreferences: TerminalShortcutPreferences,
    onShortcutPreferencesChanged: (TerminalShortcutPreferences) -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onCheckForUpdate: () -> Unit,
    onTerminalAction: (java.util.UUID, TerminalAction) -> Unit,
    onTerminalCustomShortcut: (java.util.UUID, TerminalCustomShortcut) -> Unit,
    onPasteRequested: (java.util.UUID) -> Unit,
    terminalInputResumeRegistry: TerminalInputResumeRegistry,
    onStopSessionRequested: (java.util.UUID) -> Unit,
    onDeleteSessionRequested: (java.util.UUID) -> Unit,
    onDeleteInactiveSessionsRequested: (PcSummary) -> Unit,
    directRoutingPolicy: DirectRoutingPolicy,
    onReplay: (HistoryEntry) -> Unit,
) {
    val remotePcId = selectedRemotePcId?.let { value ->
        runCatching { java.util.UUID.fromString(value) }.getOrNull()
    }
    if (destination == ProductDestination.AI) {
        AiPage(aiWorkspace, snapshot, foreground, modifier, onOpenAiDevices, onOpenAiDirectory)
        return
    }
    if (destination == ProductDestination.DEVICES) {
        PullToRefreshBox(
            isRefreshing = devicesRefreshing,
            onRefresh = onRefreshDevices,
            modifier = modifier
                .fillMaxSize()
                .testTag(DEVICE_PULL_TO_REFRESH_TEST_TAG),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                DevicesPage(
                    aiWorkspace = aiWorkspace, onOpenAi = onOpenAi, foreground = foreground,
                    onOpenRemoteShell = onOpenRemoteShell,
                    snapshot = snapshot,
                    expandedPcIds = expandedPcIds,
                    onTogglePcExpanded = onTogglePcExpanded,
                    onOpenSession = { sessionId ->
                        if (onSessionSelected(sessionId)) onOpenSessions()
                    },
                    onOpenDownloads = onOpenDownloads,
                    onBrowsePc = onBrowsePc,
                    agentUpdateState = agentUpdateState,
                    onAgentUpdateRequested = onAgentUpdateRequested,
                    onAgentUpdateDetails = onAgentUpdateDetails,
                    onDismissAgentUpdateNotice = onDismissAgentUpdateNotice,
                    onStopSessionRequested = onStopSessionRequested,
                    onDeleteSessionRequested = onDeleteSessionRequested,
                    onDeleteInactiveSessionsRequested = onDeleteInactiveSessionsRequested,
                )
            }
        }
        return
    }
    if (destination == ProductDestination.FILES && remotePcId != null) {
        val remotePc = snapshot.pcs.firstOrNull { pc -> pc.id == remotePcId }
        val remotePcName = remotePc?.name ?: selectedRemotePcName
        val state = snapshot.remoteFileBrowser.let { current ->
            if (current.pcId == remotePcId) current else RemoteFileBrowserState(
                pcId = remotePcId,
                pcName = remotePcName,
            )
        }
        RemoteFileBrowserPage(
            state = state,
            highlightedFile = aiWorkspace.fileLocation?.takeIf { it.pcId == remotePcId }?.filePath,
            onReturnToAi = aiWorkspace.fileLocation?.takeIf { it.pcId == remotePcId }?.let { location -> {
                aiWorkspace.selected = location.sessionId; aiWorkspace.fileLocation = null; onOpenAi()
            } },
            searchSupported = remotePc?.capabilities?.contains(
                dev.termlink.model.PcCapabilityIds.FILE_OPERATIONS_SEARCH_V1,
            ) == true,
            supportedCommands = remotePc?.let(::supportedRemoteTerminalCommands).orEmpty(),
            favorites = remoteDirectoryFavorites,
            favoriteSupportedCommands = { favorite ->
                snapshot.pcs.firstOrNull { pc -> pc.id == favorite.pcId }
                    ?.let(::supportedRemoteTerminalCommands)
                    .orEmpty()
            },
            onOpenDirectory = { path ->
                onBrowseRemoteDirectory(remotePcId, remotePcName, path, null, "")
            },
            onOpenFavorite = onOpenRemoteFavorite,
            onSearch = { query ->
                onBrowseRemoteDirectory(remotePcId, remotePcName, state.currentPath, null, query)
            },
            onLoadMore = { path, query, offset ->
                onBrowseRemoteDirectory(remotePcId, remotePcName, path, offset, query)
            },
            onDownload = { entry -> onDownloadRemoteEntry(remotePcId, remotePcName, entry) },
            onDownloadFavorite = { favorite ->
                val favoritePcName = snapshot.pcs.firstOrNull { pc -> pc.id == favorite.pcId }
                    ?.name
                    ?: favorite.pcName
                onDownloadRemoteEntry(
                    favorite.pcId,
                    favoritePcName,
                    RemoteFileEntry(
                        name = favorite.directoryName.ifBlank { "directory" },
                        path = favorite.path,
                        kind = RemoteFileKind.DIRECTORY,
                    ),
                )
            },
            onOpenShell = { path, shell -> onOpenRemoteShell(remotePcId, path, shell) },
            onOpenFavoriteShell = { favorite, shell ->
                onOpenRemoteShell(favorite.pcId, favorite.path, shell)
            },
            onOpenAiDirectory = { pcId, path ->
                val pc = snapshot.pcs.firstOrNull { it.id == pcId }
                when {
                    pc == null || !pc.online || !pc.remoteRoutingEnabled -> "电脑离线或未启用远程访问，请连接后重试。"
                    "ai_agent_v1" !in pc.capabilities -> "${pc.name} 尚未提供 AI 聊天能力，请检查电脑端版本和 AI Agent 状态。"
                    path.isBlank() -> "请先选择一个工作目录。"
                    else -> {
                        aiWorkspace.beginCreate(pcId, directory = path)
                        onOpenAi()
                        null
                    }
                }
            },
            onToggleFavorite = { entry ->
                onToggleRemoteFavorite(remotePcId, remotePcName, entry)
            },
            onRemoveFavorite = onRemoveRemoteFavorite,
            modifier = modifier.fillMaxSize(),
        )
        return
    }
    if (destination == ProductDestination.DOWNLOADS) {
        val context = LocalContext.current
        var aiRetry by remember { mutableStateOf<java.util.UUID?>(null) }
        val retryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val id = aiRetry; aiRetry = null
            if (id != null && uri != null) runCatching { aiWorkspace.downloads?.retry(id, uri) }.onFailure {
                android.widget.Toast.makeText(context, "无法重试，请确认电脑在线。", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        val aiDownloads = aiWorkspace.downloads
        RemoteDownloadCenterPage(
            pcId = remotePcId,
            pcName = selectedRemotePcName.takeIf(String::isNotBlank),
            records = (snapshot.remoteDownloads + aiDownloads?.records?.values.orEmpty()).sortedByDescending { it.createdAt },
            onCancel = { id -> if (aiDownloads?.records?.containsKey(id) == true) aiDownloads.cancel(id) else onCancelRemoteDownload(id) },
            onRetry = { record ->
                if (aiDownloads?.records?.containsKey(record.id) == true) { aiRetry = record.id; retryLauncher.launch(record.filename) }
                else onRetryRemoteDownload(record)
            },
            onDelete = { id -> if (aiDownloads?.records?.containsKey(id) == true) aiDownloads.remove(id) else onDeleteRemoteDownloadRecord(id) },
            modifier = modifier.fillMaxSize(),
        )
        return
    }
    if (destination == ProductDestination.SESSIONS) {
        SessionsPage(
            onRetryCatalog = onRefreshDevices,
            catalogRefreshing = devicesRefreshing,
            onOpenShellDirectory = onOpenShellDirectory,
            snapshot = snapshot,
            contentBottomPixels = sessionContentBottomPixels,
            foreground = foreground,
            foregroundGeneration = foregroundGeneration,
            wide = wide,
            selectedSessionId = selectedSessionId,
            openedSessionIds = openedSessionIds,
            onSessionSelected = { sessionId ->
                onSessionSelected(sessionId)
                Unit
            },
            onCloseSessionTab = onCloseSessionTab,
            onStopSessionRequested = onStopSessionRequested,
            onDeleteSessionRequested = onDeleteSessionRequested,
            onOpenSession = onOpenSession,
            onReleaseControl = onReleaseControl,
            onRequestNetworkCheck = onRequestNetworkCheck,
            onResizeSessionWindow = onResizeSessionWindow,
            directRoutingPolicy = directRoutingPolicy,
            onLoadTranscript = onLoadTranscript,
            onClearTranscript = onClearTranscript,
            onBeginFrozenHistory = onBeginFrozenHistory,
            onLoadFrozenHistory = onLoadFrozenHistory,
            onReleaseFrozenHistory = onReleaseFrozenHistory,
            frozenHistorySupport = frozenHistorySupport,
            terminalEngine = terminalEngine,
            onTerminalAction = onTerminalAction,
            onTerminalCustomShortcut = onTerminalCustomShortcut,
            onPasteRequested = onPasteRequested,
            terminalInputResumeRegistry = terminalInputResumeRegistry,
            terminalPreferences = terminalPreferences,
            shortcutPreferences = shortcutPreferences,
            onShortcutPreferencesChanged = onShortcutPreferencesChanged,
            modifier = modifier
                .fillMaxSize(),
        )
        return
    }
    Column(
        modifier = modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        when (destination) {
            ProductDestination.DEVICES -> Unit
            ProductDestination.SESSIONS, ProductDestination.AI -> Unit
            ProductDestination.FILES,
            ProductDestination.DOWNLOADS -> EmptyState(
                icon = Icons.Filled.Folder,
                title = stringResource(R.string.remote_pc_unavailable),
                detail = stringResource(R.string.remote_pc_unavailable_copy),
                actionLabel = null,
                onAction = {},
            )
            ProductDestination.ACTIVITY -> ActivityPage(
                snapshot = snapshot,
                onOpenHistory = onOpenHistory,
            )
            ProductDestination.HISTORY -> HistoryPage(
                snapshot = snapshot,
                selectedHistoryId = selectedHistoryId,
                onHistorySelected = onHistorySelected,
                onReplay = onReplay,
                historyEngine = historyEngine,
                terminalPreferences = terminalPreferences,
            )
            // These routes remain in the enum for persistence/API compatibility,
            // but navigation is blocked by [isVisibleInProductShell].
            ProductDestination.MEMBERSHIP,
            ProductDestination.TRUSTED_DEVICES -> HiddenProductDestinationPage()
            ProductDestination.ACCOUNT -> AccountPage(snapshot = snapshot, onSignOut = onSignOut)
            ProductDestination.SETTINGS -> SettingsPage(
                snapshot = snapshot,
                onSignIn = onSignIn,
                onSignOut = onSignOut,
                onCheckForUpdate = onCheckForUpdate,
                themePreference = themePreference,
                onThemePreferenceChanged = onThemePreferenceChanged,
                keepScreenOn = keepScreenOn,
                onKeepScreenOnChanged = onKeepScreenOnChanged,
                terminalPreferences = terminalPreferences,
                onTerminalPreferencesChanged = onTerminalPreferencesChanged,
                shortcutPreferences = shortcutPreferences,
                onShortcutPreferencesChanged = onShortcutPreferencesChanged,
            )
        }
    }
}
@Composable
internal fun SettingRow(icon: ImageVector, title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = title, tint = MaterialTheme.colorScheme.primary)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ConnectionBanner(snapshot: ProductSnapshot) {
    val configured = snapshot.configured
    val connected = snapshot.isConnected()
    val color = when {
        connected -> MaterialTheme.colorScheme.secondary
        snapshot.connectionState == ProductConnectionState.ERROR -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.tertiary
    }
    val icon = when {
        connected -> Icons.Filled.Wifi
        snapshot.signedIn -> Icons.Filled.Warning
        else -> Icons.Filled.WifiOff
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ProductShape,
        color = color.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, contentDescription = null, tint = color)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    when {
                        connected -> stringResource(R.string.status_signed_in_last_sync)
                        snapshot.connectionState == ProductConnectionState.ERROR -> stringResource(R.string.connection_error_title)
                        snapshot.signedIn -> stringResource(R.string.status_signed_in_awaiting_sync)
                        configured -> stringResource(R.string.status_endpoint_configured)
                        else -> stringResource(R.string.status_signed_out)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = color,
                )
                Text(
                    when {
                        connected -> stringResource(R.string.status_last_sync_copy)
                        snapshot.connectionState == ProductConnectionState.ERROR -> stringResource(R.string.connection_error_copy)
                        snapshot.signedIn -> stringResource(R.string.status_no_server_sync)
                        configured -> stringResource(R.string.status_endpoint_copy)
                        else -> stringResource(R.string.status_signed_out_copy)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
internal fun PageHeader(title: String, subtitle: String, icon: ImageVector) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, contentDescription = title, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun EmptyState(
    icon: ImageVector,
    title: String,
    detail: String,
    actionLabel: String?,
    onAction: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ProductShape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (actionLabel != null) {
                OutlinedButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) { Text(actionLabel) }
            }
        }
    }
}

@Composable
private fun PasteConfirmationDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.ContentPaste, contentDescription = null) },
        title = { Text(stringResource(R.string.paste_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.paste_dialog_copy))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 8,
                    label = { Text(stringResource(R.string.paste_text_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(text) }, enabled = text.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_send)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun InactiveSessionCleanupDialog(
    pc: PcSummary,
    sessionIds: List<java.util.UUID>,
    repository: ProductRepository,
    onDeleted: (java.util.UUID) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var started by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf(InactiveSessionCleanupResult()) }
    var job by remember { mutableStateOf<Job?>(null) }
    if (!started) {
        ConfirmActionDialog(
            title = stringResource(R.string.confirm_close_inactive_sessions_title),
            message = stringResource(R.string.confirm_close_inactive_sessions_copy, pc.name, sessionIds.size),
            confirmLabel = stringResource(R.string.confirm_delete_session),
            icon = Icons.Filled.DeleteSweep,
            onDismiss = onDismiss,
            onConfirm = {
                if (!started) {
                    started = true
                    job = scope.launch {
                        try {
                            repository.deleteInactiveSessions(pc.id, sessionIds, onDeleted) { result = it }
                        } finally {
                            result = result.copy(skipped = result.skipped + sessionIds.size - result.processed)
                            finished = true
                        }
                    }
                }
            },
        )
    } else {
        AlertDialog(
            onDismissRequest = { if (finished) onDismiss() },
            title = { Text(stringResource(R.string.confirm_close_inactive_sessions_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!finished) {
                        LinearProgressIndicator(
                            progress = { result.processed.toFloat() / sessionIds.size },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(if (cancelling) stringResource(R.string.cleanup_cancelling) else
                            stringResource(R.string.close_inactive_sessions_progress, result.processed, sessionIds.size))
                    } else {
                        Text(stringResource(R.string.close_inactive_sessions_result, result.deleted, result.failed, result.skipped))
                        if (result.upgradeRequired) Text(stringResource(R.string.session_cleanup_upgrade_required))
                        else if (result.interrupted) Text(stringResource(R.string.cleanup_interrupted))
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = finished || !cancelling, onClick = {
                    if (finished) onDismiss() else { cancelling = true; job?.cancel() }
                }) {
                    Text(stringResource(if (finished) R.string.action_close else R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun ConfirmActionDialog(
    title: String,
    message: String,
    confirmLabel: String,
    icon: ImageVector,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

internal fun formatInstant(value: Instant): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
        .withLocale(Locale.getDefault())
        .withZone(ZoneId.systemDefault())
        .format(value)

private val sensitiveIdPattern = Regex("(?i)\\b[0-9a-f]{8}-[0-9a-f-]{27,}\\b")

/** Activity is a normal product surface, so never echo raw transport identifiers. */
internal fun safeActivityDetail(value: String): String =
    sensitiveIdPattern.replace(value, "session")

/** Keep transport/auth failures out of transient UI; retain only local validation copy. */
internal fun sessionActionIdentity(snapshot: ProductSnapshot, id: java.util.UUID): String {
    val session = snapshot.sessions.firstOrNull { it.id == id } ?: return id.toString().take(8)
    val pc = snapshot.pcs.firstOrNull { it.id == session.pcId }?.name ?: "电脑"
    return "$pc · ${displaySessionTitle(session, snapshot.sessionTitles[id])}"
}

/** Only translate server-declared stages; never echo an untrusted stage or response value. */
internal fun safeConnectionStageLabel(stage: String?): String? = when (stage) {
    "configuration" -> "服务配置"
    "device_registration" -> "设备注册"
    "device_identity" -> "设备身份校验"
    "pc_metadata" -> "电脑信息"
    "push_registration" -> "推送注册"
    "relay_handshake" -> "Relay 握手"
    "file_transfer_handshake" -> "文件传输握手"
    else -> null
}

internal fun safeOperationMessage(
    error: Throwable,
    fallback: String,
    activeSessionDeleteMessage: String = fallback,
): String {
    val message = when {
        error is TermLinkApiException && error.code == "SESSION_ACTIVE" -> activeSessionDeleteMessage
        error is TermLinkApiException && error.status == 401 -> "登录已失效，请重新登录。"
        error is TermLinkApiException && error.status == 403 -> "当前账号没有此操作权限。"
        error is TermLinkApiException && error.status >= 500 -> "服务端暂时无法处理请求，请稍后重试。"
        error is dev.termlink.network.production.HostDeviceUpgradeRequiredException -> "电脑端版本不支持此操作，请升级电脑端 Agent。"
        error is IllegalArgumentException -> "输入格式或参数不正确，请检查后重试。"
        error is java.net.UnknownHostException -> "无法解析服务器地址，请检查地址和手机网络。"
        error is javax.net.ssl.SSLException -> "服务器安全连接验证失败，请检查地址与证书。"
        error is kotlinx.coroutines.TimeoutCancellationException || error is java.net.SocketTimeoutException -> "请求超时，请检查电脑和服务器连接后重试。"
        error is SecurityException -> "没有访问所选文件或目录的权限，请重新选择。"
        error is java.net.ConnectException -> "无法建立连接，请检查服务器与网络。"
        else -> fallback
    }
    val stage = (error as? TermLinkApiException)?.let { safeConnectionStageLabel(it.stage) }
    return if (stage == null) message else "$message（连接阶段：$stage）"
}

@Composable
internal fun TerminalFontScheme.displayLabel(): String = when (this) {
    TerminalFontScheme.BUNDLED_NERD_FONT -> stringResource(R.string.settings_terminal_font_bundled)
    TerminalFontScheme.SYSTEM_MONOSPACE -> stringResource(R.string.settings_terminal_font_system)
    TerminalFontScheme.CUSTOM -> stringResource(R.string.settings_terminal_font_custom)
}

internal fun productTerminalTheme(preferences: TerminalDisplayPreferences): TerminalThemeV1 {
    val normalized = preferences.normalized
    return TerminalThemeV1(
        name = "TermLink Product",
        foreground = ArgbColor(normalized.foregroundArgb),
        background = ArgbColor(normalized.backgroundArgb),
        cursor = ArgbColor(normalized.foregroundArgb),
        selectionBackground = ArgbColor(0xFF3E4B70.toInt()),
        selectionForeground = null,
        ansiColors = listOf(
            normalized.backgroundArgb, 0xFFFF8C91, 0xFF65D6A1, 0xFFF1C96B,
            0xFF9CB2FF, 0xFFC99DEB, 0xFF6EDDE0, normalized.foregroundArgb,
            0xFF6F7A8B, 0xFFFFA4A8, 0xFF82E3B4, 0xFFFFD984,
            0xFFB9C7FF, 0xFFDDB8F2, 0xFF8DE7E9, 0xFFFFFFFF,
        ).map { ArgbColor(it.toInt()) },
        boldAsBright = true,
        fontFamilyHint = terminalFontFamilyHint(normalized.fontScheme),
    )
}

internal fun terminalFontFamilyHint(scheme: TerminalFontScheme): String = when (scheme) {
    TerminalFontScheme.BUNDLED_NERD_FONT -> TerminalFontFamilyHintV1.BUNDLED_NERD_FONT
    TerminalFontScheme.SYSTEM_MONOSPACE -> TerminalFontFamilyHintV1.SYSTEM_MONOSPACE
    TerminalFontScheme.CUSTOM -> TerminalFontFamilyHintV1.CUSTOM_APP_FONT
}

/** A small compatibility wrapper keeps the app free of a lifecycle-compose dependency. */
@Composable
private fun <T> kotlinx.coroutines.flow.StateFlow<T>.collectAsStateCompat(): androidx.compose.runtime.State<T> =
    collectAsState()
