package com.harmonichq.ui.glucose

import com.harmonichq.ui.assertStaysAboveTheKeyboard
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.glucose.NewestReadings
import com.harmonichq.glucose.sensor.PairResult
import com.harmonichq.glucose.sensor.Pairing
import com.harmonichq.glucose.sensor.PairingStage
import com.harmonichq.glucose.sensor.SensorState
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Devices → Pair sensor, by the Sensor section's Connection, driven through the shell against
 * fakes. Every reading, time and code here is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class PairSensorScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val min = 60_000L
    private val code = FakeGlucose.CODE

    /** Devices, then the Sensor section's Connection. */
    private fun openPairSensor(glucose: FakeGlucose) {
        rule.setContent { HarmonicApp(pump = FakePump(), now = FakeNow(inRange()), glucose = glucose) }
        rule.onNodeWithContentDescription("Devices").performClick()
        rule.onNodeWithText("Sensor connection").performClick()
    }

    private fun back() {
        rule.waitForIdle()
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    }

    /** The app goes to the background and comes back, and the page settles. */
    private fun resume() {
        rule.waitForIdle()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
    }

    /** Glucose with the pump's reading [pumpAgo] minutes old as the newest, and the sensor paired. */
    private fun pumpFeeding(pumpAgo: Long = 3, sensor: SensorState? = SensorState.PAIRED, lastAgo: Long? = 18): FakeGlucose {
        val pump = FakeGlucose.reading(NOW_MS, pumpAgo)
        return FakeGlucose(NewestReadings(pump, null, pump), sensor, lastAgo?.let { NOW_MS - it * min })
    }

    private fun SemanticsNode.color(): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.first().layoutInput.style.color
    }

    private fun typed() = rule.onNodeWithContentDescription("Applicator code").fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun ended(result: PairResult) = Pairing(NOW_MS - 11 * min, null, result)

    // Pair sensor

    @Test
    fun theCodeStaysAboveTheKeyboard() {
        openPairSensor(FakeGlucose())
        rule.assertStaysAboveTheKeyboard(rule.onNodeWithContentDescription("Applicator code"))
    }

    @Test
    fun theFourthDigitPairs() {
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        rule.onNodeWithContentDescription("Applicator code").performTextInput("417")
        assertEquals(emptyList<String>(), glucose.pairs)
        rule.onNodeWithContentDescription("Applicator code").performTextInput("2")
        assertEquals(listOf(code), glucose.pairs)
    }

    /** Robolectric draws no keyboard: the field holding focus stands in for the frames that show it. */
    @Test
    fun theCodeFieldHasFocusOnEntry() {
        openPairSensor(pumpFeeding())
        rule.onNodeWithContentDescription("Applicator code").assertIsFocused()
    }

    @Test
    fun theCodeFieldHasFocusAgainWhenAPairingEnds() {
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        rule.onNodeWithContentDescription("Applicator code").performTextInput(code)
        glucose.pairing = Pairing(NOW_MS - min, PairingStage.CHECKING_CODE, null)
        rule.onNodeWithContentDescription("Applicator code").assertDoesNotExist()
        glucose.pairing = ended(PairResult.WRONG_CODE)
        rule.onNodeWithText("Code didn't work").assertExists()
        rule.onNodeWithContentDescription("Applicator code").assertIsFocused()
    }

    @Test
    fun runningShowsTheStageAndTheMinutes() {
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        for ((stage, words) in listOf(
            PairingStage.LOOKING to "Looking for sensor",
            PairingStage.WAITING_FOR_APPROVAL to "Waiting for approval",
            PairingStage.CHECKING_CODE to "Checking code",
        )) {
            glucose.pairing = Pairing(NOW_MS - 2 * min, stage, null)
            rule.onNodeWithText(words).assertExists()
            rule.onNodeWithText("2 min").assertExists()
            rule.onNodeWithContentDescription("Applicator code").assertDoesNotExist()
        }
    }

    @Test
    fun pairedAlreadyThereShowsTheEntry() {
        val glucose = pumpFeeding()
        glucose.pairing = Pairing(NOW_MS - 20 * min, null, PairResult.PAIRED)
        openPairSensor(glucose)
        rule.onNodeWithText("Applicator code").assertExists()
        assertEquals("", typed())
    }

    @Test
    fun eachEndKeepsTheCodeWithItsOneButton() {
        val ends = listOf(
            PairResult.WRONG_CODE to ("Code didn't work" to "Try again"),
            PairResult.NOT_FOUND to ("Sensor not found" to "Try again"),
            PairResult.COULD_NOT_PAIR to ("Couldn't pair" to "Try again"),
            PairResult.BLUETOOTH_OFF to ("Bluetooth off" to "Turn on"),
            PairResult.NO_PERMISSION to ("Bluetooth not allowed" to "Open settings"),
        )
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        rule.onNodeWithContentDescription("Applicator code").performTextInput(code)
        for ((result, shown) in ends) {
            glucose.pairing = ended(result)
            val (words, button) = shown
            assertEquals(HarmonicColors.Amber, rule.onNodeWithText(words).fetchSemanticsNode().color())
            rule.onNodeWithText("Applicator code").assertDoesNotExist()
            assertEquals(code, typed())
            for (other in listOf("Try again", "Turn on", "Open settings")) {
                assertEquals("$other after $words", other == button, rule.onAllNodesWithText(other).fetchSemanticsNodes().isNotEmpty())
            }
        }
        assertEquals(listOf(code), glucose.pairs)
    }

    @Test
    fun tryAgainPairsTheCodeShown() {
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        rule.onNodeWithContentDescription("Applicator code").performTextInput(code)
        glucose.pairing = ended(PairResult.WRONG_CODE)
        rule.onNodeWithText("Try again").performClick()
        assertEquals(listOf(code, code), glucose.pairs)
    }

    @Test
    fun backspaceThenTheFourthDigitPairsAgain() {
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        rule.onNodeWithContentDescription("Applicator code").performTextInput(code)
        glucose.pairing = ended(PairResult.NOT_FOUND)
        rule.onNodeWithContentDescription("Applicator code").performTextReplacement("417")
        assertEquals(listOf(code), glucose.pairs)
        rule.onNodeWithContentDescription("Applicator code").performTextInput("2")
        assertEquals(listOf(code, code), glucose.pairs)
    }

    @Test
    fun backStopsPairingAndReturnsToDevices() {
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        glucose.pairing = Pairing(NOW_MS - min, PairingStage.LOOKING, null)
        back()
        assertEquals(1, glucose.stops)
        rule.onNodeWithText("Current source").assertExists()
        rule.onNode(hasContentDescription("Devices") and isSelected()).assertExists()
    }

    @Test
    fun aResumeRefreshes() {
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        rule.waitForIdle()
        val before = glucose.refreshes
        resume()
        assertTrue(glucose.refreshes > before)
    }

    @Test
    fun theDexcomStepShowsOnlyWithTheDexcomApp() {
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        rule.onNodeWithText("Stop the Dexcom app").assertExists()
        rule.onNodeWithText("Tap Force stop").assertExists()
        rule.onNodeWithText("Open").assertExists()
        glucose.dexcomAppInstalled = false
        rule.onNodeWithText("Stop the Dexcom app").assertDoesNotExist()
        rule.onNodeWithText("On your phone").assertDoesNotExist()
        rule.onNodeWithText("Applicator code").assertExists()
    }

    @Test
    fun aPermissionGrantedAtTheAppsPromptResumesWithNoPromptOfItsOwn() {
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        rule.onNodeWithContentDescription("Applicator code").performTextInput(code)
        glucose.pairing = ended(PairResult.NO_PERMISSION)
        rule.onNodeWithText("Bluetooth not allowed").assertExists()
        rule.waitForIdle()
        val before = glucose.refreshes
        resume()
        assertTrue(glucose.refreshes > before)
        glucose.pairing = Pairing(NOW_MS, PairingStage.LOOKING, null)
        rule.onNodeWithText("Looking for sensor").assertExists()
        assertEquals(listOf(code), glucose.pairs)
        assertNull(shadowOf(rule.activity).lastRequestedPermission)
    }

    @Test
    fun aRestoredCodeIsKeptWithItsPairingAndClearedWithout() {
        val glucose = pumpFeeding()
        val restore = StateRestorationTester(rule)
        restore.setContent { HarmonicTheme { PairSensorPage(glucose, NOW_MS, onBack = {}) } }
        rule.onNodeWithContentDescription("Applicator code").performTextInput(code)
        assertEquals(listOf(code), glucose.pairs)
        glucose.pairing = ended(PairResult.WRONG_CODE)

        restore.emulateSavedInstanceStateRestore()
        assertEquals(code, typed())
        assertEquals(listOf(code), glucose.pairs)

        // Process death: the pairing is gone with it.
        glucose.pairing = null
        restore.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("", typed())
        assertEquals(listOf(code), glucose.pairs)
    }
}
