package com.harmonichq.ui.devices

import android.app.Dialog
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import com.harmonichq.ui.glucose.FakeGlucose
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.day
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.Made
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.theme.HarmonicColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Instant

/**
 * The Devices tab, driven through the shell against fakes at Now's made-up 2:30: Current source,
 * the Sensor section, the Pump section, the tab's badge and the ways in and out. Every reading, time
 * and code here is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class DevicesScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val min = 60_000L
    private lateinit var now: FakeNow

    private fun open(glucose: FakeGlucose = pumpFeeding(), pump: FakePump = FakePump(Made.at(NOW_MS).connected), state: NowState = inRange()) {
        now = FakeNow(state)
        rule.setContent { HarmonicApp(pump = pump, now = now, glucose = glucose) }
    }

    /** Opens the shell, then the Devices tab, badged or not. */
    private fun openDevices(glucose: FakeGlucose = pumpFeeding(), pump: FakePump = FakePump(Made.at(NOW_MS).connected)) {
        open(glucose, pump)
        tab().performClick()
    }

    private fun tab() = rule.onNode(hasContentDescription("Devices") or hasContentDescription("Devices, needs attention"))

    private fun back() {
        rule.waitForIdle()
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    }

    /** The pump's reading [pumpAgo] minutes old is the newest, and the sensor is in [sensor], its last reading [lastAgo] minutes old. */
    private fun pumpFeeding(pumpAgo: Long = 3, sensor: SensorState? = SensorState.PAIRED, lastAgo: Long? = 18): FakeGlucose {
        val pump = FakeGlucose.reading(NOW_MS, pumpAgo)
        return FakeGlucose(NewestReadings(pump, null, pump), sensor, lastAgo?.let { NOW_MS - it * min })
    }

    private fun texts() = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()

    private fun label(name: String) = texts().filter { it.text() == name }.minBy { it.boundsInRoot.left }

    /** The text on the right of the card row named [name] (its visible or spoken name); null when the row shows none. */
    private fun value(name: String): SemanticsNode? {
        val label = label(name)
        return texts().singleOrNull { it != label && it.boundsInRoot.left >= label.boundsInRoot.right && kotlin.math.abs(it.boundsInRoot.center.y - label.boundsInRoot.center.y) < 2f }
    }

    private fun top(text: String) = label(text).boundsInRoot.top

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

    private fun nameColor(name: String) = label(name).color()

    private val opensDevices = SemanticsMatcher("opens Devices") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Devices" }

    private val noContentDescription = SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription)

    // The tab

    @Test
    fun theTabBadgesThePumpAndNeverTheSensor() {
        val glucose = pumpFeeding()
        val pump = FakePump(Made.at(NOW_MS).connected)
        open(glucose, pump)
        for (state in SensorState.entries + null) {
            glucose.sensor = state
            rule.onNodeWithContentDescription("Devices").assertExists()
            rule.onNodeWithContentDescription("Devices, needs attention").assertDoesNotExist()
        }
        pump.status = Made.at(NOW_MS).notConnected
        rule.onNodeWithContentDescription("Devices, needs attention").assertExists()
        pump.status = Made.at(NOW_MS).lowInsulin
        rule.onNodeWithContentDescription("Devices, needs attention").assertExists()
        pump.status = Made.at(NOW_MS).connected
        rule.onNodeWithContentDescription("Devices").assertExists()
    }

    // The page's order

    @Test
    fun currentSourceThenSensorThenPumpAndNoGlucoseOrPairSensor() {
        // No reading, so neither "Pump" nor "Sensor" is Current source's value.
        openDevices(FakeGlucose(sensor = SensorState.PAIRED, sensorLastReadingAtMs = NOW_MS - 18 * min))
        assertTrue(top("Current source") < top("Sensor"))
        assertTrue(top("Sensor") < top("Pump"))
        rule.onNodeWithText("Pair sensor").assertDoesNotExist()
        rule.onNodeWithText("Glucose").assertDoesNotExist()
    }

    @Test
    fun eachConnectionRowIsOneStopWithItsSpokenName() {
        val glucose = pumpFeeding()
        val pump = FakePump(Made.at(NOW_MS).connected)
        openDevices(glucose, pump)
        rule.onAllNodesWithText("Sensor connection").assertCountEquals(1)
        rule.onNodeWithText("Sensor connection").assert(hasText("18 min ago")).assertHasClickAction().assert(noContentDescription)
        rule.onNodeWithText("Connection").assertDoesNotExist()
        rule.onAllNodesWithText("Pump connection").assertCountEquals(1)
        rule.onNodeWithText("Pump connection").assert(hasText("Connected")).assert(noContentDescription)

        glucose.sensor = SensorState.NO_KEYS
        rule.onAllNodesWithText("Sensor connection").assertCountEquals(1)
        rule.onNodeWithText("Sensor connection").assert(hasText("No keys")).assertHasNoClickAction()

        pump.status = Made.at(NOW_MS).notConnected
        rule.onNodeWithText("Pump connection").assert(hasText("Not connected")).assert(noContentDescription)
    }

    // Current source

    @Test
    fun currentSourceNamesTheSourceOrNoReading() {
        val glucose = pumpFeeding()
        openDevices(glucose)
        assertValue("Current source", "Pump")
        val pump = FakeGlucose.reading(NOW_MS, 12)
        val sensor = FakeGlucose.reading(NOW_MS, 2)
        glucose.newest = NewestReadings(pump, null, sensor)
        assertValue("Current source", "Sensor")
        val share = DexcomAccount.SignedIn(FakeDexcom.USERNAME, Instant.ofEpochMilli(NOW_MS - min))
        glucose.newest = FakeGlucose.newest(share)
        assertValue("Current source", "Dexcom Share")
        glucose.newest = NewestReadings(null, null, null)
        assertValue("Current source", "No reading", HarmonicColors.Amber)
        val old = FakeGlucose.reading(NOW_MS, 31)
        glucose.newest = NewestReadings(old, null, old)
        assertValue("Current source", "No reading", HarmonicColors.Amber)
    }

    // Sensor connection

    @Test
    fun sensorConnectionShowsEachStatesWordsAndColour() {
        val glucose = pumpFeeding()
        openDevices(glucose)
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
            assertValue("Sensor connection", shown.first, shown.second)
        }
        assertEquals(SensorState.entries.toSet(), words.map { it.first }.toSet())
    }

    @Test
    fun aPumpCopyLeavesTheSensorsAgeAtItsOwnReading() {
        openDevices(pumpFeeding(pumpAgo = 3, lastAgo = 18))
        assertValue("Sensor connection", "18 min ago")
        assertValue("Current source", "Pump")
    }

    @Test
    fun aPairedSensorWithNoReadingYetIsNoneYet() {
        openDevices(pumpFeeding(lastAgo = null))
        assertValue("Sensor connection", "None yet")
    }

    @Test
    fun aSensorReadingAheadOfNowsClockIsZeroMinutesAgo() {
        val glucose = pumpFeeding()
        glucose.sensorLastReadingAtMs = NOW_MS + 2 * min
        openDevices(glucose)
        assertValue("Sensor connection", "0 min ago")
    }

    @Test
    fun sensorConnectionOpensPairSensorInEveryStateButNoKeys() {
        val glucose = pumpFeeding()
        openDevices(glucose)
        for (state in SensorState.entries - SensorState.NO_KEYS) {
            glucose.sensor = state
            rule.onNodeWithText("Sensor connection").assertHasClickAction()
        }
        glucose.sensor = SensorState.OFF
        val withChevron = value("Sensor connection")!!.boundsInRoot.right
        glucose.sensor = SensorState.NO_KEYS
        rule.onNodeWithText("Sensor connection").assertHasNoClickAction()
        // No chevron: the value sits at the row's end, where the chevron and its gap would be.
        assertTrue(value("Sensor connection")!!.boundsInRoot.right > withChevron + 20 * rule.density.density)
        glucose.sensor = SensorState.OFF
        rule.onNodeWithText("Sensor connection").performClick()
        rule.onNodeWithText("Applicator code").assertExists()
    }

    @Test
    fun beforeTheSensorLinkLoadsConnectionIsEmptyAndOpensNothing() {
        openDevices(pumpFeeding(sensor = null))
        assertNull(value("Sensor connection"))
        rule.onNodeWithText("Sensor connection").assertHasNoClickAction()
        rule.onNodeWithText("Forget sensor").assertDoesNotExist()
    }

    // Session

    @Test
    fun sessionIsThePumpsTimeLeft() {
        val pump = FakePump(Made.at(NOW_MS).connected)
        openDevices(pumpFeeding(), pump)
        assertValue("Session", "6 days left")
        assertEquals(HarmonicColors.Ink, nameColor("Session"))
        pump.status = Made.at(NOW_MS).connected.copy(sensorEnds = Instant.ofEpochMilli(NOW_MS - 2 * 60 * min))
        assertValue("Session", "Ended")
        pump.status = Made.at(NOW_MS).connected.copy(sensorEnds = null)
        rule.onNodeWithText("Session").assertDoesNotExist()
    }

    @Test
    fun sessionShowsWithNoSensorPairedAndWithoutTheKeys() {
        val glucose = pumpFeeding(sensor = SensorState.OFF)
        openDevices(glucose)
        assertValue("Session", "6 days left")
        glucose.sensor = SensorState.NO_KEYS
        assertValue("Session", "6 days left")
    }

    @Test
    fun withThePumpNotConnectedSessionKeepsItsValueInGrey() {
        openDevices(pumpFeeding(), FakePump(Made.at(NOW_MS).notConnected))
        assertValue("Session", "6 days left")
        assertEquals(HarmonicColors.Meta, nameColor("Session"))
    }

    // Forget sensor

    @Test
    fun forgetSensorShowsOnlyWithASensorPaired() {
        val glucose = pumpFeeding()
        openDevices(glucose)
        for (state in SensorState.entries + null) {
            glucose.sensor = state
            rule.waitForIdle()
            val shown = state != null && state != SensorState.NO_KEYS && state != SensorState.OFF
            assertEquals("Forget sensor at $state", shown, rule.onAllNodesWithText("Forget sensor").fetchSemanticsNodes().isNotEmpty())
        }
    }

    @Test
    fun cancelForgetsNothing() {
        val glucose = pumpFeeding()
        openDevices(glucose)
        rule.onNodeWithText("Forget sensor").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Forget").assertDoesNotExist()
        assertEquals(0, glucose.forgets)
    }

    @Test
    fun backClosesTheDialogAndForgetsNothing() {
        val glucose = pumpFeeding()
        openDevices(glucose)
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
        openDevices(glucose)
        rule.onNodeWithText("Forget sensor").performClick()
        rule.onNodeWithText("Forget").performClick()
        rule.onNodeWithText("Cancel").assertDoesNotExist()
        assertEquals(1, glucose.forgets)
    }

    // The Pump section

    @Test
    fun pumpConnectionReadsConnectedAndOpensBeforeYouPair() = pumpConnection(Made.at(NOW_MS).connected, "Connected", HarmonicColors.Meta)

    @Test
    fun pumpConnectionReadsNotConnectedAndOpensBeforeYouPair() = pumpConnection(Made.at(NOW_MS).notConnected, "Not connected", HarmonicColors.Amber)

    private fun pumpConnection(status: PumpStatus, words: String, color: Color) {
        openDevices(pump = FakePump(status))
        assertValue("Pump connection", words, color)
        rule.onNodeWithText("Pump connection").performClick()
        rule.onNodeWithText("Before you pair").assertExists()
    }

    @Test
    fun aPumpAlertSitsUnderConnectionThenAsOfThenTheDetails() {
        val pump = FakePump(Made.at(NOW_MS).lowInsulin)
        openDevices(pump = pump)
        assertTrue(top("Pump connection") < top("Low insulin"))
        assertTrue(top("Low insulin") < top("Insulin left"))
        pump.status = Made.at(NOW_MS).lowInsulin.copy(connected = false, asOf = Made.notConnected.asOf)
        rule.waitForIdle()
        val asOf = texts().first { it.text().startsWith("As of ") }.boundsInRoot.top
        assertTrue(top("Low insulin") < asOf)
        assertTrue(asOf < top("Insulin left"))
    }

    @Test
    fun neverPairedShowsNothingUnderPumpConnection() {
        openDevices(pump = FakePump(PumpStatus()))
        rule.onNodeWithText("Pump connection").assertExists()
        assertTrue(texts().none { it.text().startsWith("As of") })
        rule.onNodeWithText("Insulin left").assertDoesNotExist()
    }

    // Ways in and out

    @Test
    fun nowsReadingOpensDevicesAndBackReturnsToNowThenLeaves() {
        readingOpensDevicesAndBackReturnsToNow(inRange())
        back()
        rule.waitForIdle()
        assertTrue(rule.activity.isFinishing)
    }

    @Test
    fun nowsNoReadingOpensDevicesToo() {
        readingOpensDevicesAndBackReturnsToNow(inRange().copy(readings = day(142, lastAgoMin = 52)))
        rule.onNodeWithText("No reading · 52 min").assertExists()
    }

    private fun readingOpensDevicesAndBackReturnsToNow(state: NowState) {
        open(state = state)
        rule.onNode(opensDevices).performClick()
        rule.onNode(hasContentDescription("Devices") and isSelected()).assertExists()
        rule.onNodeWithText("Current source").assertExists()
        back()
        rule.onNode(hasContentDescription("Now") and isSelected()).assertExists()
        rule.onNodeWithText("Current source").assertDoesNotExist()
    }

    @Test
    fun afterTheReadingOpensDevicesTheNowTabShowsNow() {
        open()
        rule.onNode(opensDevices).performClick()
        rule.onNodeWithContentDescription("Day").performClick()
        rule.onNodeWithContentDescription("Now").performClick()
        rule.onNode(hasContentDescription("Now") and isSelected()).assertExists()
        rule.onNodeWithText("Current source").assertDoesNotExist()
        rule.onNode(opensDevices).assertExists()
    }

    @Test
    fun sensorConnectionOpensPairSensorAndBackStopsItAndShowsDevices() {
        val glucose = pumpFeeding()
        openDevices(glucose)
        rule.onNodeWithText("Sensor connection").performClick()
        rule.onNodeWithText("Applicator code").assertExists()
        back()
        assertEquals(1, glucose.stops)
        rule.onNodeWithText("Current source").assertExists()
        rule.onNode(hasContentDescription("Devices") and isSelected()).assertExists()
    }

    @Test
    fun pairedWhileOpenClosesToDevices() {
        val glucose = pumpFeeding()
        openDevices(glucose)
        rule.onNodeWithText("Sensor connection").performClick()
        glucose.pairing = Pairing(NOW_MS - 2 * min, PairingStage.CHECKING_CODE, null)
        rule.onNodeWithText("Checking code").assertExists()
        glucose.pairing = Pairing(NOW_MS - 2 * min, null, PairResult.PAIRED)
        rule.onNodeWithText("Current source").assertExists()
        rule.onNodeWithText("Applicator code").assertDoesNotExist()
        tab().assertIsSelected()
    }

    @Test
    fun aResumeOnDevicesRefreshes() {
        val glucose = pumpFeeding()
        openDevices(glucose)
        rule.waitForIdle()
        val before = glucose.refreshes
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        assertTrue(glucose.refreshes > before)
    }

    @Test
    fun devicesKeepsNowsClockMoving() {
        openDevices()
        rule.waitForIdle()
        val before = now.refreshes
        rule.mainClock.advanceTimeBy(2_000)
        assertTrue(now.refreshes > before)
    }

    @Test
    fun withNoGlucoseWiredUpTheSensorSectionIsEmpty() {
        rule.setContent { HarmonicApp(pump = FakePump(Made.at(NOW_MS).connected), now = FakeNow(inRange())) }
        tab().performClick()
        assertValue("Current source", "No reading", HarmonicColors.Amber)
        assertNull(value("Sensor connection"))
        rule.onNodeWithText("Sensor connection").assertHasNoClickAction()
    }
}
