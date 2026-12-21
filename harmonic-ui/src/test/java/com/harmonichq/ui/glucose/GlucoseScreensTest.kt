package com.harmonichq.ui.glucose

import android.app.Dialog
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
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
import com.harmonichq.ui.dexcom.DexcomAccount
import com.harmonichq.ui.dexcom.FakeDexcom
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.day
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.Made
import com.harmonichq.ui.settings.ServiceState
import com.harmonichq.ui.settings.SettingsStatus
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
import org.robolectric.shadows.ShadowDialog
import java.time.Instant

/**
 * Settings → Glucose → Pair sensor, and Now's reading → Glucose, driven through the shell against
 * fakes. Every reading, time and code here is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class GlucoseScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val min = 60_000L
    private val code = FakeGlucose.CODE

    private fun open(
        glucose: FakeGlucose,
        dexcom: FakeDexcom? = FakeDexcom(),
        pump: FakePump = FakePump(),
        state: NowState = inRange(),
        settings: () -> SettingsStatus = { SettingsStatus() },
    ) {
        rule.setContent { HarmonicApp(pump = pump, now = FakeNow(state), dexcom = dexcom, glucose = glucose, settings = settings) }
    }

    private fun openGlucose(glucose: FakeGlucose, dexcom: FakeDexcom? = FakeDexcom(), pump: FakePump = FakePump()) {
        open(glucose, dexcom, pump)
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Glucose").performClick()
    }

    private fun openPairSensor(glucose: FakeGlucose) {
        openGlucose(glucose)
        rule.onNodeWithText("Pair sensor").performClick()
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

    /** The text in the card row named [name], on its right; null when the row shows none. */
    private fun value(name: String): SemanticsNode? {
        val texts = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
        val label = texts.filter { it.text() == name }.minBy { it.boundsInRoot.left }
        return texts.singleOrNull { it != label && it.boundsInRoot.left >= label.boundsInRoot.right && kotlin.math.abs(it.boundsInRoot.center.y - label.boundsInRoot.center.y) < 2f }
    }

    private fun SemanticsNode.text() = config[SemanticsProperties.Text].joinToString { it.text }

    private fun SemanticsNode.color(): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.first().layoutInput.style.color
    }

    private fun assertValue(name: String, text: String, color: Color = HarmonicColors.Meta) {
        val node = value(name)
        assertEquals("$name's value", text, node?.text())
        assertEquals("$name's colour", color, node!!.color())
    }

    private val opensGlucose = SemanticsMatcher("opens Glucose") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Glucose" }

    private fun typed() = rule.onNodeWithContentDescription("Applicator code").fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun ended(result: PairResult) = Pairing(NOW_MS - 11 * min, null, result)

    // Settings and Now

    @Test
    fun settingsShowsGlucoseFirstAndNoDexcomRow() {
        open(pumpFeeding(), settings = { SettingsStatus(watch = ServiceState.Working("Connected")) })
        rule.onNodeWithContentDescription("Settings").performClick()
        assertValue("Glucose", "Pump")
        val glucose = rule.onNodeWithText("Glucose").fetchSemanticsNode().boundsInRoot
        val watch = rule.onNodeWithText("Watch").fetchSemanticsNode().boundsInRoot
        assertTrue(glucose.top < watch.top)
        rule.onNodeWithText("Dexcom").assertDoesNotExist()
    }

    @Test
    fun settingsSaysNoReadingAfter31Minutes() {
        val old = FakeGlucose.reading(NOW_MS, 31)
        open(FakeGlucose(NewestReadings(old, null, old)))
        rule.onNodeWithContentDescription("Settings").performClick()
        assertValue("Glucose", "No reading", HarmonicColors.Amber)
    }

    @Test
    fun nowsReadingOpensGlucose() {
        open(pumpFeeding())
        rule.onNode(opensGlucose).performClick()
        rule.onNodeWithText("Current source").assertExists()
    }

    @Test
    fun nowsNoReadingOpensGlucoseToo() {
        open(pumpFeeding(), state = inRange().copy(readings = day(142, lastAgoMin = 52)))
        rule.onNodeWithText("No reading").assertExists()
        rule.onNode(opensGlucose).performClick()
        rule.onNodeWithText("Current source").assertExists()
    }

    // Glucose's Pump and Dexcom Share rows

    @Test
    fun thePumpRowOpensPumpAndBackShowsNow() {
        openGlucose(pumpFeeding())
        rule.onNode(hasText("Pump") and hasClickAction()).performClick()
        rule.onNode(hasContentDescription("Devices") and isSelected()).assertExists()
        back()
        rule.onNode(hasContentDescription("Now") and isSelected()).assertExists()
        rule.onNodeWithText("Current source").assertDoesNotExist()
        rule.onNodeWithText("Glossary").assertDoesNotExist()
    }

    @Test
    fun thePumpRowOpensPumpAndTheNowTabLaterShowsNow() {
        openGlucose(pumpFeeding())
        rule.onNode(hasText("Pump") and hasClickAction()).performClick()
        rule.onNodeWithContentDescription("Day").performClick()
        rule.onNodeWithContentDescription("Now").performClick()
        rule.onNode(hasContentDescription("Now") and isSelected()).assertExists()
        rule.onNodeWithText("Current source").assertDoesNotExist()
        rule.onNodeWithText("Glossary").assertDoesNotExist()
    }

    @Test
    fun thePumpRowFromNowsReadingOpensPumpAndTheNowTabShowsNow() {
        open(pumpFeeding())
        rule.onNode(opensGlucose).performClick()
        rule.onNode(hasText("Pump") and hasClickAction()).performClick()
        rule.onNode(hasContentDescription("Devices") and isSelected()).assertExists()
        rule.onNodeWithContentDescription("Now").performClick()
        rule.onNode(hasContentDescription("Now") and isSelected()).assertExists()
        rule.onNodeWithText("Current source").assertDoesNotExist()
        rule.onNode(opensGlucose).assertExists()
    }

    @Test
    fun theDexcomShareRowOpensDexcomShare() {
        openGlucose(pumpFeeding())
        rule.onNode(hasText("Dexcom Share") and hasClickAction()).performClick()
        rule.onNodeWithText("Username").assertExists()
        rule.onNodeWithText("Current source").assertDoesNotExist()
        rule.onNodeWithText("Dexcom Share").assertExists()
    }

    @Test
    fun noDexcomLinkNoDexcomShareRow() {
        openGlucose(pumpFeeding(), dexcom = null)
        rule.onNodeWithText("Current source").assertExists()
        rule.onNodeWithText("Dexcom Share").assertDoesNotExist()
    }

    @Test
    fun aSignedInAccountWithNoReadingYetIsNoneYet() {
        openGlucose(pumpFeeding(), FakeDexcom(DexcomAccount.SignedIn(FakeDexcom.USERNAME, lastReading = null)))
        assertValue("Dexcom Share", "None yet")
    }

    @Test
    fun aSignedInAccountWithNoReadingAndReadingsStoppedIsNoReading() {
        openGlucose(pumpFeeding(), FakeDexcom(DexcomAccount.SignedIn(FakeDexcom.USERNAME, lastReading = null, readingsStopped = true)))
        assertValue("Dexcom Share", "No reading", HarmonicColors.Amber)
    }

    @Test
    fun theDexcomShareRowKeepsTheRefusalWords() {
        openGlucose(pumpFeeding(), FakeDexcom(DexcomAccount.WrongPassword(FakeDexcom.USERNAME)))
        assertValue("Dexcom Share", "Wrong password", HarmonicColors.Amber)
    }

    @Test
    fun aConnectedPumpWithNoReadingIsNoneYet() {
        openGlucose(FakeGlucose())
        assertValue("Pump", "None yet")
    }

    @Test
    fun aPumpNotConnectedSaysSo() {
        openGlucose(pumpFeeding(), pump = FakePump(Made.notConnected))
        assertValue("Pump", "Not connected", HarmonicColors.Amber)
    }

    // Current source and the Sensor row

    @Test
    fun currentSourceIsThePump() {
        openGlucose(pumpFeeding())
        assertValue("Current source", "Pump")
    }

    @Test
    fun currentSourceIsTheSensorWhenItsReadingIsNewer() {
        val pump = FakeGlucose.reading(NOW_MS, 12)
        val sensor = FakeGlucose.reading(NOW_MS, 2)
        openGlucose(FakeGlucose(NewestReadings(pump, null, sensor), SensorState.PAIRED, sensor.timeMs))
        assertValue("Current source", "Sensor")
        assertValue("Sensor", "2 min ago")
        assertValue("Pump", "12 min ago")
    }

    @Test
    fun currentSourceIsDexcomShare() {
        val dexcom = DexcomAccount.SignedIn(FakeDexcom.USERNAME, Instant.ofEpochMilli(NOW_MS - min))
        openGlucose(FakeGlucose(FakeGlucose.newest(dexcom)), FakeDexcom(dexcom), FakePump(Made.notConnected))
        assertValue("Current source", "Dexcom Share")
        assertValue("Dexcom Share", "1 min ago")
    }

    @Test
    fun aPumpCopyLeavesTheSensorsAgeAtItsOwnReading() {
        openGlucose(pumpFeeding(pumpAgo = 3, lastAgo = 18))
        assertValue("Sensor", "18 min ago")
        assertValue("Pump", "3 min ago")
        assertValue("Current source", "Pump")
    }

    @Test
    fun aPairedSensorWithNoReadingYetIsNoneYet() {
        openGlucose(pumpFeeding(lastAgo = null))
        assertValue("Sensor", "None yet")
    }

    @Test
    fun aSensorReadingAheadOfNowsClockIsZeroMinutesAgo() {
        val glucose = pumpFeeding()
        glucose.sensorLastReadingAtMs = NOW_MS + 2 * min
        openGlucose(glucose)
        assertValue("Sensor", "0 min ago")
    }

    @Test
    fun eachSensorStateShowsItsWordsAndColour() {
        val glucose = pumpFeeding()
        openGlucose(glucose)
        val words = listOf(
            SensorState.NO_KEYS to ("No keys" to HarmonicColors.Meta),
            SensorState.OFF to ("Off" to HarmonicColors.Meta),
            SensorState.WARMING_UP to ("Warming up" to HarmonicColors.Meta),
            SensorState.NOT_FOUND to ("Sensor not found" to HarmonicColors.Amber),
            SensorState.ENDED to ("Sensor ended" to HarmonicColors.Amber),
            SensorState.COULD_NOT_CONNECT to ("Couldn't connect" to HarmonicColors.Amber),
            SensorState.BLUETOOTH_OFF to ("Bluetooth off" to HarmonicColors.Amber),
            SensorState.NO_PERMISSION to ("Bluetooth not allowed" to HarmonicColors.Amber),
            SensorState.PAIRED to ("18 min ago" to HarmonicColors.Meta),
        )
        for ((state, shown) in words) {
            glucose.sensor = state
            assertValue("Sensor", shown.first, shown.second)
        }
        assertEquals(SensorState.entries.toSet(), words.map { it.first }.toSet())
    }

    @Test
    fun theButtonsFollowTheSensorState() {
        val glucose = pumpFeeding()
        openGlucose(glucose)
        for (state in SensorState.entries + null) {
            glucose.sensor = state
            rule.waitForIdle()
            val pair = state != SensorState.NO_KEYS && state != null
            val forget = pair && state != SensorState.OFF
            assertEquals("Pair sensor at $state", pair, rule.onAllNodesWithText("Pair sensor").fetchSemanticsNodes().isNotEmpty())
            assertEquals("Forget sensor at $state", forget, rule.onAllNodesWithText("Forget sensor").fetchSemanticsNodes().isNotEmpty())
        }
    }

    @Test
    fun beforeTheSensorLinkLoadsTheSensorRowIsEmptyWithNoButtons() {
        openGlucose(pumpFeeding(sensor = null))
        assertNull(value("Sensor"))
        rule.onNodeWithText("Pair sensor").assertDoesNotExist()
        rule.onNodeWithText("Forget sensor").assertDoesNotExist()
    }

    // Forget sensor

    @Test
    fun cancelForgetsNothing() {
        val glucose = pumpFeeding()
        openGlucose(glucose)
        rule.onNodeWithText("Forget sensor").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Forget").assertDoesNotExist()
        assertEquals(0, glucose.forgets)
    }

    @Test
    fun backClosesTheDialogAndForgetsNothing() {
        val glucose = pumpFeeding()
        openGlucose(glucose)
        rule.onNodeWithText("Forget sensor").performClick()
        rule.onNodeWithText("Cancel").assertExists()
        rule.runOnUiThread { (ShadowDialog.getLatestDialog() as Dialog).onBackPressed() }
        rule.onNodeWithText("Cancel").assertDoesNotExist()
        rule.onNodeWithText("Current source").assertExists()
        assertEquals(0, glucose.forgets)
    }

    @Test
    fun forgetForgetsOnce() {
        val glucose = pumpFeeding()
        openGlucose(glucose)
        rule.onNodeWithText("Forget sensor").performClick()
        rule.onNodeWithText("Forget").performClick()
        rule.onNodeWithText("Cancel").assertDoesNotExist()
        assertEquals(1, glucose.forgets)
    }

    // Pair sensor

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
    fun pairedWhileOpenClosesToGlucose() {
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        glucose.pairing = Pairing(NOW_MS - 2 * min, PairingStage.CHECKING_CODE, null)
        rule.onNodeWithText("Checking code").assertExists()
        glucose.pairing = Pairing(NOW_MS - 2 * min, null, PairResult.PAIRED)
        rule.onNodeWithText("Current source").assertExists()
        rule.onNodeWithText("Applicator code").assertDoesNotExist()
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
    fun backStopsPairingAndReturnsToGlucose() {
        val glucose = pumpFeeding()
        openPairSensor(glucose)
        glucose.pairing = Pairing(NOW_MS - min, PairingStage.LOOKING, null)
        back()
        assertEquals(1, glucose.stops)
        rule.onNodeWithText("Current source").assertExists()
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
