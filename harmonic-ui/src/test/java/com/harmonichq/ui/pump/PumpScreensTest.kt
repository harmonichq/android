package com.harmonichq.ui.pump

import com.harmonichq.ui.assertNoAutofillFields
import com.harmonichq.ui.assertStaysAboveTheKeyboard
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.settings.ServiceState
import com.harmonichq.ui.settings.SettingsStatus
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Devices tab's Pump section, pairing and Settings, driven through the shell as he would use them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class PumpScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(pump: FakePump, settings: () -> SettingsStatus = { SettingsStatus() }, onProblemReport: () -> Unit = {}) = rule.setContent {
        HarmonicApp(pump = pump, settings = settings, onProblemReport = onProblemReport)
    }

    /** The app goes to the background, and later comes back. */
    private fun background() = rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
    private fun foreground() = rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

    private fun openPairPump(pump: FakePump) {
        open(pump)
        rule.onNodeWithContentDescription("Devices, needs attention").performClick()
        rule.onNodeWithText("Pump connection").performClick()
        rule.onNodeWithText("Next").performClick()
    }

    private fun typed() = rule.onNodeWithContentDescription("Code").fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test
    fun theDevicesBadgeFollowsTheAlert() {
        val pump = FakePump(Made.connected)
        open(pump)
        rule.onNodeWithContentDescription("Devices").assertExists()
        pump.status = Made.lowInsulin
        rule.onNodeWithContentDescription("Devices, needs attention").performClick()
        rule.onNodeWithText("Low insulin").assertExists()
        pump.status = Made.connected
        rule.onNodeWithContentDescription("Devices").assertIsSelected()
        rule.onNodeWithText("Low insulin").assertDoesNotExist()
    }

    @Test
    fun theDevicesTabAsksThePumpWhenItOpens() {
        val pump = FakePump(Made.connected)
        open(pump)
        // Now, the first tab, asks the pump for its values too; only the Devices tab reads the profile.
        assertEquals(0, pump.profileReads)
        rule.onNodeWithContentDescription("Devices").performClick()
        rule.waitForIdle()
        assertTrue(pump.profileReads >= 1)
    }

    @Test
    fun notConnectedKeepsTheLastValuesAndOpensPairing() {
        val pump = FakePump(Made.notConnected)
        open(pump)
        rule.onNodeWithContentDescription("Devices, needs attention").performClick()
        rule.onNodeWithText("As of 2:10 PM").assertExists()
        rule.onNodeWithText("142").assertExists()
        rule.onNodeWithText("Pump connection").performClick()
        rule.onNodeWithText("Before you pair").assertExists()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Pair pump").assertExists()
    }

    @Test
    fun theConnectionRowOpensPairingToo() {
        open(FakePump(Made.connected))
        rule.onNodeWithContentDescription("Devices").performClick()
        rule.onNodeWithText("Pump connection").performClick()
        rule.onNodeWithText("Before you pair").assertExists()
    }

    @Test
    fun thePairingCodeIsNotAutofilled() {
        openPairPump(FakePump(Made.notConnected))
        rule.assertNoAutofillFields()
    }

    @Test
    fun theSixthDigitSendsTheCodeAndShowsConnecting() {
        val pump = FakePump(Made.notConnected)
        openPairPump(pump)
        rule.onNodeWithContentDescription("Code").performTextInput("41725")
        assertEquals(emptyList<Pair<String, Boolean>>(), pump.codes)
        rule.onNodeWithContentDescription("Code").performTextInput("6")
        assertEquals(listOf("417256" to false), pump.codes)
        rule.onNodeWithText("Connecting").assertExists()
        rule.onNodeWithText("16-character code").assertDoesNotExist()
    }

    @Test
    fun theCodeStaysAboveTheKeyboard() {
        openPairPump(FakePump(Made.notConnected))
        rule.assertStaysAboveTheKeyboard(rule.onNodeWithContentDescription("Code"))
    }

    @Test
    fun theLongCodeIsOneFieldSplitInFours() {
        val pump = FakePump(Made.notConnected)
        openPairPump(pump)
        rule.onNodeWithText("16-character code").performClick()
        rule.onNodeWithContentDescription("Code").performTextInput("a1b2-c3d4")
        rule.onNodeWithText("a1b2 c3d4").assertExists()
        rule.onNodeWithContentDescription("Code").performTextInput("e5f6g7h8")
        assertEquals(listOf("a1b2c3d4e5f6g7h8" to true), pump.codes)
    }

    @Test
    fun codeDidNotWorkClearsTheBoxes() {
        val pump = FakePump(Made.notConnected)
        openPairPump(pump)
        rule.onNodeWithContentDescription("Code").performTextInput("417256")
        pump.pairing = Pairing.CodeDidNotWork
        rule.onNodeWithText("Code didn't work").assertExists()
        assertEquals("", typed())
        rule.onNodeWithContentDescription("Code").performTextInput("123456")
        assertEquals(listOf("417256" to false, "123456" to false), pump.codes)
    }

    @Test
    fun couldNotConnectOffersTryAgain() {
        val pump = FakePump(Made.notConnected)
        openPairPump(pump)
        rule.onNodeWithContentDescription("Code").performTextInput("417256")
        pump.pairing = Pairing.CouldNotConnect
        rule.onNodeWithText("Couldn't connect").assertExists()
        rule.onNodeWithText("Try again").performClick()
        assertEquals(1, pump.triedAgain)
    }

    @Test
    fun pairingReturnsToDevices() {
        val pump = FakePump(Made.notConnected)
        openPairPump(pump)
        rule.onNodeWithContentDescription("Code").performTextInput("417256")
        pump.status = Made.connected
        pump.pairing = Pairing.Paired
        rule.onNodeWithContentDescription("Devices").assertIsSelected()
        rule.onNodeWithText("Connected").assertExists()
    }

    @Test
    fun aPairingThatRestartedTheAppOpensOnPairPump() {
        rule.setContent {
            HarmonicApp(openPairing = true, pump = FakePump(Made.notConnected, Pairing.Connecting))
        }
        rule.onNodeWithText("Connecting").assertExists()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Devices, needs attention").assertIsSelected()
    }

    @Test
    fun theMinuteReadStopsInTheBackground() {
        val pump = FakePump(Made.connected)
        open(pump)
        rule.onNodeWithContentDescription("Devices").performClick()
        rule.waitForIdle()
        val opened = pump.refreshes
        rule.mainClock.advanceTimeBy(60_000)
        assertEquals(opened + 1, pump.refreshes)

        background()
        rule.mainClock.advanceTimeBy(180_000)
        assertEquals(opened + 1, pump.refreshes)

        foreground()
        rule.waitForIdle()
        assertEquals(opened + 2, pump.refreshes)
    }

    @Test
    fun theProfileIsReadOnOpenAndReturnNotEachMinute() {
        val pump = FakePump(Made.connected)
        open(pump)
        rule.onNodeWithContentDescription("Devices").performClick()
        rule.waitForIdle()
        assertEquals(1, pump.profileReads)
        rule.mainClock.advanceTimeBy(120_000)
        assertEquals(1, pump.profileReads)
        assertTrue(pump.refreshes >= 3)

        background()
        foreground()
        rule.waitForIdle()
        assertEquals(2, pump.profileReads)
    }

    @Test
    fun couldNotConnectTakesANewCodeOfEitherKind() {
        val pump = FakePump(Made.notConnected)
        openPairPump(pump)
        rule.onNodeWithContentDescription("Code").performTextInput("417256")
        pump.pairing = Pairing.CouldNotConnect
        rule.onNodeWithText("Couldn't connect").assertExists()
        rule.onNodeWithText("Try again").assertExists()
        assertEquals("", typed())
        rule.onNodeWithText("16-character code").performClick()
        rule.onNodeWithContentDescription("Code").performTextInput("a1b2c3d4e5f6g7h8")
        assertEquals(listOf("417256" to false, "a1b2c3d4e5f6g7h8" to true), pump.codes)
    }

    @Test
    fun leavingPairPumpPutsCouldNotConnectBehindHim() {
        val pump = FakePump(Made.notConnected)
        openPairPump(pump)
        pump.pairing = Pairing.CouldNotConnect
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, pump.left)

        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Pair pump").assertExists()
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(2, pump.left)
        rule.onNodeWithText("Before you pair").assertExists()
    }

    @Test
    fun settingsShowsWhatIsWiredAndRereadsItOnReturn() {
        var watch = ServiceState.Working("Off")
        open(FakePump(), settings = { SettingsStatus(watch = watch) })
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Off").assertExists()
        rule.onNodeWithText("Dexcom Share").assertDoesNotExist()
        rule.onNodeWithText("Tandem Source").assertDoesNotExist()
        rule.onNodeWithText("Not built yet").assertDoesNotExist()

        watch = ServiceState.Working("On")
        background()
        foreground()
        rule.onNodeWithText("On").assertExists()
    }

    @Test
    fun aStoppedServiceShowsItsState() {
        open(FakePump(), settings = { SettingsStatus(watch = ServiceState.Stopped("Not connected")) })
        rule.onNodeWithContentDescription("Settings").performClick()
        // A row with a chevron, as s1-settings.png draws Watch alongside Dexcom Share and Tandem Source.
        rule.onNodeWithText("Watch").assertHasClickAction()
        rule.onNodeWithText("Not connected").assertExists()
    }

    @Test
    fun theGlossaryListsTheTermsWithTheirMeaning() {
        open(FakePump())
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Glossary").performClick()
        rule.onNodeWithText("Control-IQ").assertExists()
        rule.onNodeWithText("Grams of carb covered by one unit of insulin.").assertExists()
        // The app never shows the words "pairing code"; its page says Code.
        rule.onNodeWithText("Pairing code").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Send a problem report").assertExists()
    }

    @Test
    fun sendAProblemReportAsksTheAppForIt() {
        var asked = 0
        open(FakePump(), onProblemReport = { asked++ })
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Send a problem report").performClick()
        assertEquals(1, asked)
    }
}
