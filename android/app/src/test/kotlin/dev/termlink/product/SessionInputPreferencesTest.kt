package dev.termlink.product

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class SessionInputPreferencesTest {
    @Test
    fun wheelSideDefaultsRightPersistsGloballyAndSurvivesClosingAllTabs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val anotherContext = context.createConfigurationContext(context.resources.configuration)
        try {
            assertFalse(loadWheelOnLeft(context))
            saveWheelOnLeft(context, true)
            assertTrue(loadWheelOnLeft(anotherContext))
            retainTouchMouseSessions(context, emptyList())
            assertTrue(loadWheelOnLeft(context))
            saveWheelOnLeft(anotherContext, false)
            assertFalse(loadWheelOnLeft(context))
        } finally { saveWheelOnLeft(context, false) }
    }

    @Test
    fun mousePreferenceDefaultsOffPersistsPerSessionAndIsPrunedWithTabs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        try {
            assertFalse(loadTouchMouseEnabled(context, first))
            saveTouchMouseEnabled(context, first, true)
            assertTrue(loadTouchMouseEnabled(context, first))
            assertFalse(loadTouchMouseEnabled(context, second))
            saveTouchMouseEnabled(context, second, true)
            retainTouchMouseSessions(context, listOf(second.toString()))
            assertFalse(loadTouchMouseEnabled(context, first))
            assertTrue(loadTouchMouseEnabled(context, second))
            saveTouchMouseEnabled(context, second, false)
            assertFalse(loadTouchMouseEnabled(context, second))
        } finally { retainTouchMouseSessions(context, emptyList()) }
    }

    @Test
    fun autoFitPhoneWindowDefaultsOnPersistsGloballyAndSkipsRedundantResize() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val anotherContext = context.createConfigurationContext(context.resources.configuration)
        try {
            assertTrue(loadAutoFitPhoneWindow(context))
            saveAutoFitPhoneWindow(context, false)
            assertFalse(loadAutoFitPhoneWindow(anotherContext))
            saveAutoFitPhoneWindow(anotherContext, true)
            assertTrue(loadAutoFitPhoneWindow(context))
        } finally { saveAutoFitPhoneWindow(context, true) }

        val target = dev.termlink.terminal.api.TerminalViewportMetrics(
            size = dev.termlink.terminal.api.TerminalSize(52, 28),
            widthPx = 1040,
            heightPx = 1680,
            cellWidthPx = 20f,
            cellHeightPx = 60f,
        )
        assertTrue(shouldAutoFitTerminalWindow(true, true, dev.termlink.terminal.api.TerminalSize(120, 36), target))
        assertTrue(shouldAutoFitTerminalWindow(true, true, null, target))
        assertFalse(shouldAutoFitTerminalWindow(true, true, dev.termlink.terminal.api.TerminalSize(52, 28), target))
        assertFalse(shouldAutoFitTerminalWindow(false, true, dev.termlink.terminal.api.TerminalSize(120, 36), target))
        assertFalse(shouldAutoFitTerminalWindow(true, false, dev.termlink.terminal.api.TerminalSize(120, 36), target))
        assertFalse(shouldAutoFitTerminalWindow(true, true, dev.termlink.terminal.api.TerminalSize(120, 36), null))
    }
}
