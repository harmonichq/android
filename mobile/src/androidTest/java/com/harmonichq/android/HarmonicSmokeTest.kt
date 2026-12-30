package com.harmonichq.android

import android.Manifest
import android.util.Log
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.harmonichq.data.HarmonicData
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.Prefs
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import timber.log.Timber
import java.util.Collections

/**
 * The real app on a phone, on harmonic-data's test store: Now, Overview, Day, Insights and
 * Devices each open and show what they should, Overview, Day and Insights with the engine's answers.
 * A crash fails the run, and so does any answer the engine failed to give.
 *
 * Run it on a headless emulator Gradle starts and stops itself (docs/smoke-test.md); on a real
 * phone it is skipped.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class HarmonicSmokeTest {
    // It deletes Harmonic's store, so it refuses any device but an emulator, before anything is
    // granted or deleted (#144).
    @get:Rule(order = 0)
    val onlyOnAnEmulator = OnlyOnAnEmulator()

    @get:Rule(order = 1)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 2)
    val rule = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    /** Every error the engine logged: an answer that failed, or an engine that would not load. */
    private val engineErrors = Collections.synchronizedList(mutableListOf<String>())
    private val engineLog = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            if (priority >= Log.ERROR && message.startsWith("Harmonic engine")) {
                engineErrors += message + (t?.let { "\n" + Log.getStackTraceString(it) } ?: "")
            }
        }
    }

    @Before
    fun syntheticStoreOnAPairedPhone() {
        val store = HarmonicData.storeFile(context)
        store.parentFile!!.listFiles()!!.forEach { it.delete() }
        InstrumentationRegistry.getInstrumentation().context.assets.open("harmonic.sqlite").use { from ->
            store.outputStream().use { from.copyTo(it) }
        }
        Prefs(context).apply {
            setTosAccepted(true)
            setPumpSetupComplete(true)
            setAppSetupComplete(true)
        }
        Timber.plant(engineLog)
    }

    @After
    fun stopListening() = Timber.uproot(engineLog)

    @Test
    fun everyTabOpensAndShowsItsAnswers() {
        ActivityScenario.launch(MainActivity::class.java).use {
            open("Home", "Log carbs")
            // Trends' 14 days: in range, and the meal-size and basal keys that once crashed it.
            open("Trends", "98.6", "Climb by meal size", "Basal estimate", engine = true)
            // Glucose opens on the store's latest day, 30 June 2024: its insulin total and its meal.
            open("Glucose", "Sun, Jun 30", "19.56", "48 g", engine = true)
            // Insights: Patterns, then the trial in progress on Tuning, and the basal suggestion's Done on Basal's page.
            open("Insights", "Patterns", engine = true)
            rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
            shows("Insights", "Carb ratio", "Day 14 of 14")
            rule.onNodeWithText("Basal", useUnmergedTree = true).performClick()
            shows("Insights", "Suggested", "Done")
            // Basal's page has no gear: back to a tab for Settings, which has Devices.
            open("Home", "Log carbs")
            rule.onNode(hasContentDescription("Settings", substring = true)).performClick()
            rule.onNodeWithText("Devices").performClick()
            shows("Devices", "Not connected")
            // A failed answer is logged on the engine's thread; give a late one time to land.
            Thread.sleep(2_000)
        }
        assertTrue("the engine failed:\n" + engineErrors.joinToString("\n\n"), engineErrors.isEmpty())
    }

    /**
     * Taps [tab] and waits until every one of [shows] is on screen. On a tab of the [engine]'s, it
     * then waits for the working mark to go: every answer it shows is for the store as it is.
     */
    private fun open(tab: String, vararg shows: String, engine: Boolean = false) {
        // A tab is described by its title, then any badge ("Glucose, 1 waiting").
        rule.onNode(hasContentDescription(tab) or hasContentDescription("$tab,", substring = true)).performClick()
        shows(tab, *shows)
        if (engine) {
            rule.waitUntilDoesNotExist(hasText("Updating") or hasText("Processing data"), timeoutMillis = ANSWER_WAIT_MS)
            assertTrue("the engine failed on $tab:\n" + engineErrors.joinToString("\n\n"), engineErrors.isEmpty())
        }
    }

    /** Waits until every one of [texts] is on screen on [tab]. */
    private fun shows(tab: String, vararg texts: String) = texts.forEach { text ->
        rule.waitUntilAtLeastOneExists(hasText(text, substring = true), timeoutMillis = ANSWER_WAIT_MS)
        assertTrue("the engine failed on $tab:\n" + engineErrors.joinToString("\n\n"), engineErrors.isEmpty())
    }

    private companion object {
        /** The engine's first answers on a fresh emulator take tens of seconds. */
        const val ANSWER_WAIT_MS = 180_000L
    }
}
