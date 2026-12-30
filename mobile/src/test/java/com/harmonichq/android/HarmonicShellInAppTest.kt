package com.harmonichq.android

import android.Manifest
import android.app.Application
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import androidx.core.view.WindowCompat
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.suggestions.ProfileSegment
import com.harmonichq.suggestions.PumpProfile
import com.harmonichq.suggestions.SuggestionInputs
import com.harmonichq.suggestions.SuggestionLimits
import com.harmonichq.ui.tuning.StartCheck
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.Instant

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

    @org.junit.After
    fun tearDown() = endRounds()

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
            rule.onNodeWithContentDescription("Home").assertIsSelected()
            scenario.onActivity {
                @Suppress("DEPRECATION")
                assertEquals("status bar colour", Color.TRANSPARENT, it.window.statusBarColor)
                val bars = WindowCompat.getInsetsController(it.window, it.window.decorView)
                assertFalse("dark status bar icons on the dark canvas", bars.isAppearanceLightStatusBars)
            }
            rule.onNodeWithContentDescription("Settings, needs attention").performClick()
            rule.onNodeWithText("Send a problem report").assertExists()
            rule.onNodeWithText("ControlX2").assertDoesNotExist()
        }
    }

    /** Start is on the correction factor's page and opens the panel, which keeps the grams he chose. The panel says what stands in the way: here no reading. */
    @Test
    fun startTestOpensTheCarbRiseTestsPanel() {
        setUpAsPaired()
        ActivityScenario.launch(MainActivity::class.java).use {
            toTuning()
            rule.onNodeWithText("Correction factor").performClick()
            rule.onNodeWithContentDescription("Start carb-rise test").performScrollTo().performClick()
            rule.onNodeWithText("Measures").assertExists()
            rule.onNodeWithText("20 g").performScrollTo().performClick()
            rule.onNode(hasText("20 g") and isSelected()).assertExists()
            rule.onNodeWithText("No reading").assertExists()
            rule.onAllNodesWithText("Start").onLast().assertIsNotEnabled()
            assertNull(CarbRiseTest.of(context).state.round)
            it.recreate() // as turning the phone does
            rule.onNodeWithText("Measures").assertExists()
            rule.onNode(hasText("20 g") and isSelected()).assertExists()
        }
    }

    /** The app's own test, over a made-up pump and sensor. */
    @Test
    fun aStartedRoundShowsOnNow() {
        setUpAsPaired()
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val reading = GlucoseReading(System.currentTimeMillis(), 120, null)
        val feed = object : GlucoseFeed {
            override val changes = MutableStateFlow<GlucoseReading?>(reading)
            override fun latest() = reading
            override fun since(sinceMs: Long) = listOf(reading)
        }
        StoreOnAndroid.use()
        SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(context), null).use {
            it.execSQL("create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, source text not null, note text, created_at text not null)")
        }
        val instance = CarbRiseTest::class.java.getDeclaredField("instance").apply { isAccessible = true }
        val test = CarbRiseTest(
            context, TuningRounds.of(context), ControlIqWatch.of(context),
            CarbRiseTest.Sources(
                feed, { true }, { false }, { 0 }, { false }, { 0.0 },
                history = { SuggestionInputs(it, emptyList(), emptyList(), emptyList(), emptyList(), PumpProfile(listOf(ProfileSegment(0, 0.8, 40.0, 10.0, 110.0))), SuggestionLimits(10.0)) },
                carbRatio = { 10.0 }, endSuggestion = {}, estimate = { null },
            ), { false }, Instant::now,
        )
        endRounds()
        instance.set(null, test)
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                toTuning()
                rule.onNodeWithText("Correction factor").performClick()
                rule.onNodeWithContentDescription("Start carb-rise test").performScrollTo().performClick()
                rule.waitUntil("nothing in the way: ${test.state}", 10_000) { ShadowLooper.idleMainLooper(); test.state.check == StartCheck(0.0, null) }
                rule.onAllNodesWithText("Start").onLast().performClick()
                rule.waitUntil("started", 10_000) { ShadowLooper.idleMainLooper(); test.state.round != null }
                rule.onNodeWithContentDescription("Home, 1 waiting").assertIsSelected()
                rule.onNodeWithText("Step 1 of 5", substring = true).assertExists()
                rule.onNodeWithText("Turn Control-IQ off").assertExists()
                rule.onAllNodesWithText("Ends round", useUnmergedTree = true).assertCountEquals(2)
            }
        } finally {
            endRounds()
            CarbRiseTest.file(context).delete()
            HarmonicData.storeFile(context).delete()
        }
    }

    private fun toTuning() {
        rule.onNodeWithContentDescription("Insights").performClick()
        rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
    }

    @Test
    fun anOldControlX2ShortcutOpensHarmonic() {
        setUpAsPaired()
        val app = Robolectric.buildActivity(MainActivity::class.java, oldShortcut()).setup()
        try {
            rule.onNodeWithContentDescription("Home").assertIsSelected()
            rule.onNodeWithContentDescription("Glucose").performClick()
            app.newIntent(oldShortcut())
            rule.onNodeWithContentDescription("Glucose").assertIsSelected()
        } finally {
            app.pause().stop().destroy()
        }
    }
}
