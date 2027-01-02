package dev.termlink.product

import android.content.Context
import android.content.res.Configuration
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class TerminalShortcutInputTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPreferencesBefore() {
        context.deleteSharedPreferences(PRODUCT_PREFERENCES_NAME)
    }

    @After
    fun clearPreferencesAfter() {
        context.deleteSharedPreferences(PRODUCT_PREFERENCES_NAME)
    }

    @Test
    fun capturedLettersKeepLowercaseBaseKeyAndSeparateShiftModifier() {
        val plain = terminalCombinationFromAndroidKeyEvent(keyDown(KeyEvent.KEYCODE_P))
        val shifted = terminalCombinationFromAndroidKeyEvent(
            keyDown(KeyEvent.KEYCODE_P, KeyEvent.META_SHIFT_ON),
        )
        val shiftedSlash = terminalCombinationFromAndroidKeyEvent(
            keyDown(KeyEvent.KEYCODE_SLASH, KeyEvent.META_SHIFT_ON),
        )

        assertEquals("p", plain?.canonical)
        assertEquals("Shift+p", shifted?.canonical)
        assertEquals("Shift+/", shiftedSlash?.canonical)
        assertEquals("Backspace", terminalCombinationFromAndroidKeyEvent(keyDown(KeyEvent.KEYCODE_DEL))?.canonical)
        assertEquals("Delete", terminalCombinationFromAndroidKeyEvent(keyDown(KeyEvent.KEYCODE_FORWARD_DEL))?.canonical)
        assertEquals("Home", terminalCombinationFromAndroidKeyEvent(keyDown(KeyEvent.KEYCODE_MOVE_HOME))?.canonical)
        assertEquals("Shift+PageUp", terminalCombinationFromAndroidKeyEvent(
            keyDown(KeyEvent.KEYCODE_PAGE_UP, KeyEvent.META_SHIFT_ON),
        )?.canonical)
        assertEquals("Ctrl+F12", terminalCombinationFromAndroidKeyEvent(
            keyDown(KeyEvent.KEYCODE_F12, KeyEvent.META_CTRL_ON),
        )?.canonical)
        assertNull(
            terminalCombinationFromAndroidKeyEvent(
                KeyEvent(0L, 0L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_P, 0),
            ),
        )
    }

    @Test
    fun textFieldAutoCaptureDoesNotHijackPlainTypingOrBackspace() {
        assertFalse(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_C)))
        assertFalse(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_A)))
        assertFalse(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_DEL)))
        assertFalse(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_SPACE)))
        assertFalse(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_ENTER)))
        assertFalse(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_PLUS)))
        assertFalse(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_A, KeyEvent.META_SHIFT_ON)))

        assertTrue(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON)))
        assertTrue(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_B, KeyEvent.META_ALT_ON)))
        assertTrue(
            shouldAutoCaptureTerminalKeyEvent(
                keyDown(KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON),
            ),
        )
        assertTrue(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_F12)))
        assertTrue(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_ESCAPE)))
        assertTrue(shouldAutoCaptureTerminalKeyEvent(keyDown(KeyEvent.KEYCODE_MOVE_HOME)))
    }

    @Test
    fun ctrlAndAltUppercaseLettersEncodeLowercaseBaseAndPreserveExplicitShift() {
        val ctrlUpperA = resolveTerminalCombinationCodePoint(requireNotNull(TerminalKeyCombination.parse("Ctrl+A")))
        val ctrlLowerA = resolveTerminalCombinationCodePoint(requireNotNull(TerminalKeyCombination.parse("Ctrl+a")))
        assertEquals(
            EncodedTerminalCodePoint('a'.code, controlDown = true, altDown = false, shiftDown = false, shiftedCodePoint = null),
            ctrlUpperA,
        )
        assertEquals(ctrlLowerA, ctrlUpperA)

        val ctrlShiftA = resolveTerminalCombinationCodePoint(requireNotNull(TerminalKeyCombination.parse("Ctrl+Shift+A")))
        assertEquals(
            EncodedTerminalCodePoint('a'.code, controlDown = true, altDown = false, shiftDown = true, shiftedCodePoint = 'A'.code),
            ctrlShiftA,
        )

        val altUpperB = resolveTerminalCombinationCodePoint(requireNotNull(TerminalKeyCombination.parse("Alt+B")))
        assertEquals(
            EncodedTerminalCodePoint('b'.code, controlDown = false, altDown = true, shiftDown = false, shiftedCodePoint = null),
            altUpperB,
        )

        val plainUpperA = resolveTerminalCombinationCodePoint(requireNotNull(TerminalKeyCombination.parse("A")))
        assertEquals(
            EncodedTerminalCodePoint('A'.code, controlDown = false, altDown = false, shiftDown = false, shiftedCodePoint = null),
            plainUpperA,
        )

        assertEquals(terminalCombinationLookupKey("Ctrl+a"), terminalCombinationLookupKey("Ctrl+A"))
        assertEquals("Ctrl+Shift+c", terminalCombinationLookupKey("Ctrl+Shift+C"))
        assertTrue(defaultTerminalShortcutPresets().any { it.combination == "Ctrl+A" })
        assertEquals(
            defaultTerminalShortcutPresets().size,
            defaultTerminalShortcutPresets().mapNotNull { terminalShortcutLookupKey(it.type, it.combination) }.toSet().size,
        )
    }

    @Test
    fun stickyModifiersSupportOneShotDoubleTapLockLongPressAndSafeReset() {
        var state = StickyTerminalModifiers()
        assertFalse(state.hasAnyActive)

        // Single tap arms one-shot; consuming resets to OFF.
        state = state.tapControl(1_000L)
        assertEquals(StickyModifierState.ARMED, state.control)
        assertTrue(state.isControlActive)
        state = state.consumeOneShot()
        assertEquals(StickyModifierState.OFF, state.control)

        // Pause + tap cancels an armed modifier instead of locking.
        state = state.tapAlt(2_000L)
        assertEquals(StickyModifierState.ARMED, state.alt)
        state = state.tapAlt(2_000L + STICKY_MODIFIER_DOUBLE_TAP_WINDOW_MS + 100L)
        assertEquals(StickyModifierState.OFF, state.alt)

        // Quick double-tap locks; consuming preserves LOCKED while clearing co-active ARMED.
        state = state.tapControl(3_000L).tapControl(3_200L).tapAlt(3_300L)
        assertEquals(StickyModifierState.LOCKED, state.control)
        assertEquals(StickyModifierState.ARMED, state.alt)
        state = state.consumeOneShot()
        assertEquals(StickyModifierState.LOCKED, state.control)
        assertEquals(StickyModifierState.OFF, state.alt)

        // Long-press toggles lock; clearAll resets everything.
        state = state.longPressAlt()
        assertEquals(StickyModifierState.LOCKED, state.alt)
        state = state.clearAll()
        assertFalse(state.hasAnyActive)

        // Custom sticky Shift and multi-modifier Ctrl+Shift specs work and round-trip.
        val shiftSpec = requireNotNull(TerminalStickyModifierSpec.parse("shift"))
        assertEquals("Shift", shiftSpec.canonical)
        state = state.tap(shiftSpec, 4_000L)
        assertEquals(StickyModifierState.ARMED, state.shift)
        assertEquals(StickyModifierState.ARMED, state.stateFor(shiftSpec))
        state = state.tap(shiftSpec, 4_150L)
        assertEquals(StickyModifierState.LOCKED, state.shift)
        state = state.clearAll()

        val ctrlShiftSpec = requireNotNull(TerminalStickyModifierSpec.parse("control+shift"))
        assertEquals("Ctrl+Shift", ctrlShiftSpec.canonical)
        state = state.tap(ctrlShiftSpec, 5_000L)
        assertEquals(StickyModifierState.ARMED, state.control)
        assertEquals(StickyModifierState.ARMED, state.shift)
        state = state.tap(ctrlShiftSpec, 5_200L)
        assertEquals(StickyModifierState.LOCKED, state.stateFor(ctrlShiftSpec))
        state = state.longPress(ctrlShiftSpec)
        assertFalse(state.hasAnyActive)

        assertNull(TerminalStickyModifierSpec.parse("Ctrl+A"))
    }

    @Test
    fun arrowKeyCombinationsDisplaySymbolsInsteadOfEnglishNamesAndStickyShiftRoundTrips() {
        val ctrlLeft = TerminalCustomShortcut("cl", "", "Ctrl+Left").normalizedOrNull!!
        val shiftRight = TerminalCustomShortcut("sr", "", "Shift+→").normalizedOrNull!!
        val altUp = TerminalCustomShortcut("au", "", "Alt+Up").normalizedOrNull!!
        val ctrlShiftDown = TerminalCustomShortcut("csd", "", "Ctrl+Shift+Down").normalizedOrNull!!
        val stickyShift = TerminalCustomShortcut("ss", "", "shift", TerminalCustomShortcutType.STICKY_MODIFIER).normalizedOrNull!!

        assertEquals("Ctrl+Left", ctrlLeft.value)
        assertEquals("Ctrl+←", ctrlLeft.displayLabel)
        assertEquals("Shift+Right", shiftRight.value)
        assertEquals("Shift+→", shiftRight.displayLabel)
        assertEquals("Alt+↑", altUp.displayLabel)
        assertEquals("Ctrl+Shift+↓", ctrlShiftDown.displayLabel)
        assertEquals("Shift", stickyShift.displayLabel)
        assertEquals(TerminalCustomShortcutType.STICKY_MODIFIER, stickyShift.type)

        val prefs = TerminalShortcutPreferences(
            customShortcuts = listOf(ctrlLeft, shiftRight, stickyShift),
        ).normalized
        saveTerminalShortcutPreferences(context, prefs)
        val restored = loadTerminalShortcutPreferences(context)
        assertEquals(prefs, restored)
        assertEquals(TerminalCustomShortcutType.STICKY_MODIFIER, restored.customShortcuts[2].type)
        assertEquals("Shift", restored.customShortcuts[2].stickyModifierSpec?.canonical)
    }

    @Test
    fun plusShortcutAndOptionalLabelSurvivePreferenceRoundTrip() {
        val quickCommand = "codex --dangerously-bypass-approvals-and-sandbox resume"
        val value = TerminalShortcutPreferences(
            visibleActions = listOf(TerminalAction.DELETE, TerminalAction.ENTER),
            customShortcuts = listOf(
                TerminalCustomShortcut("literal-plus", "", "plus"),
                TerminalCustomShortcut("control-plus", "Add", "Ctrl+plus"),
                TerminalCustomShortcut(
                    "resume-codex",
                    "Codex",
                    quickCommand,
                    TerminalCustomShortcutType.QUICK_INPUT,
                ),
            ),
            customShortcutRows = listOf(
                listOf("resume-codex", "control-plus"),
                listOf("literal-plus"),
            ),
            dockLayout = TerminalShortcutDockLayout.ONE_ROW,
            singleRowCustomShortcutOrder = listOf("literal-plus", "resume-codex", "control-plus"),
        ).normalized

        saveTerminalShortcutPreferences(context, value)
        val restored = loadTerminalShortcutPreferences(context)

        assertEquals(value, restored)
        assertEquals("+", restored.customShortcuts[0].keyCombination)
        assertEquals("+", restored.customShortcuts[0].displayLabel)
        assertEquals("Ctrl++", restored.customShortcuts[1].keyCombination)
        assertEquals("Add", restored.customShortcuts[1].displayLabel)
        assertEquals(TerminalCustomShortcutType.QUICK_INPUT, restored.customShortcuts[2].type)
        assertEquals(quickCommand, restored.customShortcuts[2].quickInput)
        assertEquals("Codex", restored.customShortcuts[2].displayLabel)
        assertEquals(listOf("resume-codex", "control-plus"), restored.customShortcutRows[0])
        assertEquals(listOf("literal-plus"), restored.customShortcutRows[1])
        assertEquals(TerminalShortcutDockLayout.ONE_ROW, restored.dockLayout)
        assertEquals(
            listOf("literal-plus", "resume-codex", "control-plus"),
            restored.singleRowCustomShortcutOrder,
        )
        assertEquals(
            fixedTerminalShortcutRows().flatten().map(::terminalBuiltInShortcutOrderKey),
            restored.shortcutOrder.take(TerminalAction.entries.size),
        )
    }

    @Test
    fun legacyShortcutJsonDefaultsToKeyCombinationAndIsUpgradedOnSave() {
        context.getSharedPreferences(PRODUCT_PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(
                CUSTOM_SHORTCUTS_KEY,
                """[{"id":"legacy","label":"","keyCombination":"control+shift+p"}]""",
            )
            .commit()

        val restored = loadTerminalShortcutPreferences(context)

        assertEquals(1, restored.customShortcuts.size)
        assertEquals(TerminalCustomShortcutType.KEY_COMBINATION, restored.customShortcuts.single().type)
        assertEquals("Ctrl+Shift+p", restored.customShortcuts.single().value)
        assertEquals(listOf("legacy"), restored.customShortcutRows[TERMINAL_SHORTCUT_TOP_ROW])
        assertEquals(emptyList<String>(), restored.customShortcutRows[TERMINAL_SHORTCUT_BOTTOM_ROW])
        assertEquals(TerminalShortcutDockLayout.TWO_ROWS, restored.dockLayout)
        assertEquals(listOf("legacy"), restored.singleRowCustomShortcutOrder)

        saveTerminalShortcutPreferences(context, restored)
        val stored = context.getSharedPreferences(PRODUCT_PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getString(CUSTOM_SHORTCUTS_KEY, null)
        val item = JSONArray(stored).getJSONObject(0)
        assertEquals(TerminalCustomShortcutType.KEY_COMBINATION.name, item.getString("type"))
        assertEquals("Ctrl+Shift+p", item.getString("value"))
        assertEquals("Ctrl+Shift+p", item.getString("keyCombination"))
        val storedRows = context.getSharedPreferences(PRODUCT_PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getString(CUSTOM_SHORTCUT_ROWS_KEY, null)
        assertEquals("legacy", JSONArray(storedRows).getJSONArray(0).getString(0))
    }

    @Test
    fun builtInActionNamesResolveInEnglishAndSimplifiedChinese() {
        assertEquals(TerminalAction.entries.size, TerminalAction.entries.map(::terminalActionLabelResource).toSet().size)
        assertEquals("Backspace", localizedActionLabel(Locale.US, TerminalAction.BACKSPACE))
        assertEquals("Delete", localizedActionLabel(Locale.US, TerminalAction.DELETE))
        assertEquals("退格键", localizedActionLabel(Locale.SIMPLIFIED_CHINESE, TerminalAction.BACKSPACE))
        assertEquals("删除键", localizedActionLabel(Locale.SIMPLIFIED_CHINESE, TerminalAction.DELETE))
    }

    private fun localizedActionLabel(locale: Locale, action: TerminalAction): String {
        val configuration = Configuration(context.resources.configuration).apply { setLocale(locale) }
        return context.createConfigurationContext(configuration).getString(terminalActionLabelResource(action))
    }

    private fun keyDown(keyCode: Int, metaState: Int = 0): KeyEvent =
        KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, keyCode, 0, metaState)

    private companion object {
        const val PRODUCT_PREFERENCES_NAME = "termlink_product_preferences"
        const val CUSTOM_SHORTCUTS_KEY = "terminal_custom_shortcuts_v1"
        const val CUSTOM_SHORTCUT_ROWS_KEY = "terminal_custom_shortcut_rows_v1"
    }
}
