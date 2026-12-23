package com.harmonichq.android

import android.app.NotificationManager
import android.content.Intent
import android.graphics.Color
import androidx.core.view.WindowCompat
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Harmonic's shell inside the real app: ControlX2's activity, which shows nothing of ControlX2's
 * own. The phone is in dark mode, set up as if a pump were paired, with the service off.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xhdpi")
class HarmonicShellInAppTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun setUpAsPaired() = Prefs(context).apply {
        setTosAccepted(true)
        setPumpSetupComplete(true)
        setAppSetupComplete(true)
    }

    // What ControlX2's launcher shortcut sent; a shortcut pinned before it was removed still does.
    private fun oldShortcut() = Intent(context, MainActivity::class.java).setAction("com.jwoglom.controlx2.action.OPEN_BOLUS")

    @Test
    fun opensOnNowWithHarmonicsStatusBarAndSettingsHasNoControlX2() {
        setUpAsPaired()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            rule.onNodeWithContentDescription("Now").assertIsSelected()
            scenario.onActivity {
                @Suppress("DEPRECATION")
                assertEquals("status bar colour", Color.TRANSPARENT, it.window.statusBarColor)
                val bars = WindowCompat.getInsetsController(it.window, it.window.decorView)
                assertFalse("dark status bar icons on the dark canvas", bars.isAppearanceLightStatusBars)
            }
            rule.onNodeWithContentDescription("Settings").performClick()
            rule.onNodeWithText("Send a problem report").assertExists()
            rule.onNodeWithText("ControlX2").assertDoesNotExist()
        }
    }

    /** Until a round has its place on Now, nothing in the app starts one (#221). */
    @Test
    fun nothingStartsATuningRound() {
        setUpAsPaired()
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.onNodeWithContentDescription("Insights").performClick()
            rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
            rule.onNodeWithText("Start test").assertDoesNotExist()
            rule.onNodeWithText("Correction factor").performClick()
            rule.onNodeWithText("No data").assertExists()
            rule.onNodeWithText("Start test").assertDoesNotExist()
            val test = CarbRiseTest.of(context)
            assertNull(test.state.round)
            assertFalse(test.pausesBoluses)
            assertEquals(0, context.getSystemService(NotificationManager::class.java).activeNotifications.count { it.notification.channelId == "harmonic-rounds" })
        }
    }

    @Test
    fun anOldControlX2ShortcutOpensHarmonic() {
        setUpAsPaired()
        val app = Robolectric.buildActivity(MainActivity::class.java, oldShortcut()).setup()
        try {
            rule.onNodeWithContentDescription("Now").assertIsSelected()
            rule.onNodeWithContentDescription("Day").performClick()
            app.newIntent(oldShortcut())
            rule.onNodeWithContentDescription("Day").assertIsSelected()
        } finally {
            app.pause().stop().destroy()
        }
    }
}
