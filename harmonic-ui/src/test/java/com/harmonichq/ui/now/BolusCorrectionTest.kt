package com.harmonichq.ui.now

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.shell.HarmonicApp
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The Bolus panel's Correction switch (#165, docs/design/bolus-correction.md), through Now, on the
 * fake pump's calculator: 1 U per 10 g, target 110, 1 U per 34, 0.80 U on board. 45 g is 4.50 U.
 * Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class BolusCorrectionTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(state: NowState = at(212), pumpStatus: PumpStatus = connected(onBoard = 0.80)): FakeNow {
        val link = FakeNow(state)
        rule.setContent { HarmonicApp(pump = FakePump(pumpStatus), now = link) }
        return link
    }

    private fun at(bg: Int) = inRange().copy(readings = day(bg))
    private val noReading get() = inRange().copy(readings = day(212, lastAgoMin = 52))

    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasText(label, substring = true))
    private fun switch(name: String): SemanticsNodeInteraction = rule.onNode(isToggleable() and hasText(name))
    private val correction get() = switch("Correction")
    private fun redLine() = rule.onNodeWithText("not taken off", substring = true)

    private fun settle() {
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
    }

    private fun start(carbs: Int? = 45, button: String = "Bolus") {
        rule.onNodeWithText(button).performClick()
        if (carbs != null) field("Carbs").performTextInput("$carbs")
        settle()
    }

    private fun tap(text: String) {
        rule.onNodeWithText(text).performClick()
        settle()
    }

    private fun turn() {
        correction.performClick()
        settle()
    }

    private fun type(label: String, text: String) {
        field(label).performTextClearance()
        if (text.isNotEmpty()) field(label).performTextInput(text)
        settle()
    }

    private fun closePanel() {
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    // --- The switch ---

    @Test
    fun itIsOnEachTimeThePanelOpens() {
        open()
        start()
        correction.assertIsOn()
        turn()
        correction.assertIsOff()
        closePanel()
        start()
        correction.assertIsOn()
        tap("Next")
        field("Bolus").assert(hasText("6.70"))
    }

    @Test
    fun onItShowsWhatTheCorrectionDoesToTheDoseLive() {
        open()
        start()
        correction.assert(hasText("+ 2.20 U"))
        type("Blood sugar", "96")
        correction.assert(hasText("− 1.22 U"))
        // 0.58 U of correction, which the 0.80 U on board covers.
        type("Blood sugar", "130")
        correction.assert(hasText("0.00 U"))
    }

    @Test
    fun offItShowsNoAmount() {
        open()
        start()
        turn()
        rule.onNodeWithText("2.20", substring = true).assertDoesNotExist()
        redLine().assertDoesNotExist()
    }

    @Test
    fun withNoBloodSugarItIsOffAndTakesNoTapAndATypedOneBringsItBackAsHeLeftIt() {
        open(noReading)
        start()
        correction.assertIsOff().assertIsNotEnabled()
        rule.onNodeWithText("0.00 U").assertDoesNotExist()
        type("Blood sugar", "212")
        correction.assertIsOn().assertIsEnabled()
        turn()
        type("Blood sugar", "")
        correction.assertIsOff().assertIsNotEnabled()
        type("Blood sugar", "150")
        correction.assertIsOff().assertIsEnabled()
    }

    @Test
    fun aPreBolusHasNoSwitchAndDosesItsWholeCorrection() {
        val link = open()
        start()
        turn()
        switch("Pre-bolus").performClick()
        settle()
        correction.assertDoesNotExist()
        tap("Next")
        rule.onNodeWithText("not used").assertDoesNotExist()
        field("Pre-bolus").assert(hasText("3.08"))
        tap("Next")
        tap("Deliver")
        assertEquals(listOf("pre-bolus 308 80 88 b1"), link.sent)
        assertTrue(link.compared.single().correction)
    }

    @Test
    fun turningPreBolusOffAgainKeepsCorrectionAsHeLeftIt() {
        open()
        start()
        turn()
        repeat(2) {
            switch("Pre-bolus").performClick()
            settle()
        }
        correction.assertIsOff()
    }

    // --- Below 70 ---

    @Test
    fun below70AndOffTheRedLineSaysHowMuchMoreHeGets() {
        open(at(62))
        start()
        redLine().assertDoesNotExist()
        turn()
        rule.onNodeWithText("Below 70, 2.22 U not taken off").assertIsDisplayed()
        // Nothing is taken off at 0 g, so nothing was not.
        type("Carbs", "0")
        redLine().assertDoesNotExist()
        type("Carbs", "45")
        type("Blood sugar", "70")
        redLine().assertDoesNotExist()
        type("Blood sugar", "69")
        redLine().assertIsDisplayed()
    }

    @Test
    fun dexcomsLowCountsAsBelow70() {
        open(inRange().copy(readings = day(62).dropLast(1) + GlucoseReading(NOW_MS - 3 * 60_000L, null, null, Bound.BELOW)))
        start()
        turn()
        // 40 is 2.05 U under target, and 0.80 U is on board.
        rule.onNodeWithText("Below 70, 2.86 U not taken off").assertIsDisplayed()
    }

    @Test
    fun below70TheRedLineShowsAgainAboveDeliverAndNotUsedOnCompare() {
        val link = open(at(62))
        start()
        turn()
        tap("Next")
        rule.onAllNodesWithText("not used").assertCountEquals(2)
        redLine().assertDoesNotExist()
        field("Bolus").assert(hasText("4.50"))
        tap("Next")
        rule.onNodeWithText("62, target 110, − 1.42 U not used").assertIsDisplayed()
        rule.onNodeWithText("− 0.80 U not used").assertIsDisplayed()
        rule.onNodeWithText("Below 70, 2.22 U not taken off").assertIsDisplayed()
        tap("Deliver")
        assertEquals(listOf("bolus 450 45 b1"), link.sent)
    }

    // --- Compare and the recap ---

    @Test
    fun offTheDoseIsTheCarbsAndHarmonicsColumnDoesNotChange() {
        val link = open()
        start()
        turn()
        tap("Next")
        assertEquals("Harmonic is asked as ever", listOf(45), link.asked)
        // The reading behind the panel, the pump's column and Harmonic's.
        rule.onAllNodesWithText("212").assertCountEquals(3)
        // Now's own cell behind the panel, and the pump's column.
        rule.onAllNodesWithText("0.80 U").assertCountEquals(2)
        rule.onNodeWithText("target 110").assertDoesNotExist()
        rule.onAllNodesWithText("not used").assertCountEquals(2)
        rule.onNodeWithText("heading to 168").assertIsDisplayed()
        rule.onNodeWithText("1.12 U").assertIsDisplayed()
        rule.onNodeWithText("2.10 U").assertIsDisplayed()
        rule.onNodeWithText("4.50 U").assertIsDisplayed()
        field("Bolus").assert(hasText("4.50"))
    }

    @Test
    fun offTheRecapNamesWhatWasNotUsedAndItsLinesAddUpToTheDose() {
        open()
        start()
        turn()
        tap("Next")
        tap("Next")
        rule.onNodeWithText("45 g, 1 U per 10 g").assertIsDisplayed()
        rule.onNodeWithText("212, target 110, + 3.00 U not used").assertIsDisplayed()
        rule.onNodeWithText("− 0.80 U not used").assertIsDisplayed()
        // 4.50 + 0.00 + 0.00 = 4.50.
        rule.onAllNodesWithText("4.50 U").assertCountEquals(2)
        rule.onAllNodesWithText("0.00 U").assertCountEquals(2)
        redLine().assertDoesNotExist()
    }

    @Test
    fun aTypedDoseStaysHisWhenTheSwitchChangesAndAdjustedIsItLessTheCarbDose() {
        val link = open()
        start()
        tap("Next")
        type("Bolus", "4")
        rule.onNodeWithContentDescription("Back").performClick()
        settle()
        turn()
        tap("Next")
        field("Bolus").assert(hasText("4"))
        tap("Next")
        // 4.50 + 0.00 + 0.00 − 0.50 = 4.00.
        rule.onNodeWithText("Adjusted").assertIsDisplayed()
        rule.onNodeWithText("− 0.50 U").assertIsDisplayed()
        rule.onNodeWithText("4.00 U").assertIsDisplayed()
        tap("Deliver")
        assertEquals(listOf("bolus 400 45 b1"), link.sent)
        assertEquals(Triple(450, 400, false), link.compared.single().let { Triple(it.offered, it.typed, it.correction) })
    }

    @Test
    fun withNoBloodSugarTheRecapIsCarbsOnlyAsBefore() {
        val link = open(noReading)
        start()
        tap("Next")
        rule.onNodeWithText("not used").assertDoesNotExist()
        tap("Next")
        rule.onNodeWithText("Blood sugar").assertDoesNotExist()
        // Only Now's own cell, behind the panel.
        rule.onAllNodesWithText("On board").assertCountEquals(1)
        tap("Deliver")
        assertEquals(listOf("bolus 450 45 b1"), link.sent)
        assertTrue("he did not turn it off", link.compared.single().correction)
    }

    @Test
    fun turnedOffWhileNextWaitsForTheDoseTheDoseIsTheCarbs() {
        val link = open()
        start(carbs = null)
        link.quoteHold = CompletableDeferred()
        field("Carbs").performTextInput("45")
        tap("Next")
        turn()
        link.quoteHold!!.complete(Unit)
        settle()
        field("Bolus").assert(hasText("4.50"))
        tap("Next")
        tap("Deliver")
        assertEquals(listOf("bolus 450 45 b1"), link.sent)
        assertFalse(link.compared.single().correction)
    }

    @Test
    fun aReadingThatGoesOldWhileThePanelIsOpenGivesTheCarbsOnlyDose() {
        val link = open()
        start()
        turn()
        rule.runOnIdle { link.state = noReading }
        settle()
        correction.assertIsOff().assertIsNotEnabled()
        tap("Next")
        tap("Next")
        rule.onNodeWithText("not used", substring = true).assertDoesNotExist()
        tap("Deliver")
        assertEquals(listOf("bolus 450 45 b1"), link.sent)
    }

    @Test
    fun aNewReadingAfterNextLeavesTheRecapAsItWas() {
        val link = open(at(62))
        start()
        turn()
        tap("Next")
        link.state = at(180)
        settle()
        tap("Next")
        rule.onNodeWithText("62, target 110, − 1.42 U not used").assertIsDisplayed()
        rule.onNodeWithText("Below 70, 2.22 U not taken off").assertIsDisplayed()
        rule.onAllNodesWithText("4.50 U").assertCountEquals(2)
    }

    @Test
    fun theBolusKeepsThatCorrectionWasOffAndTheTwoAmountsNotUsed() {
        val link = open()
        start()
        turn()
        tap("Next")
        tap("Next")
        tap("Deliver")
        val kept = link.compared.single()
        assertFalse(kept.correction)
        assertEquals(450, kept.offered)
        assertEquals(300 to -80, kept.quote.forBloodSugar to kept.quote.onBoard)
    }

    // --- Finish ---

    @Test
    fun aFinishWithCorrectionOffStillTakesOffWhatThePreBolusGave() {
        val link = open(at(142).copy(preBolus = pending()), connected(onBoard = 3.40))
        link.onBoard = 3.40
        start(button = "Finish")
        turn()
        tap("Next")
        field("Finish").assert(hasText("3.62"))
        tap("Next")
        rule.onNodeWithText("2:15 PM, below target").assertIsDisplayed()
        rule.onNodeWithText("− 0.88 U").assertIsDisplayed()
        // 4.50 + 0.00 + 0.00 − 0.88 = 3.62.
        rule.onNodeWithText("3.62 U").assertIsDisplayed()
        tap("Deliver")
        assertEquals(listOf("finish 362 45 88 b1"), link.sent)
        assertFalse(link.compared.single().correction)
    }

    /** The pre-bolus was 0.88 U below target, and only 0.50 U is still on board: 0.50 U comes off. */
    @Test
    fun aFinishNeverTakesOffMoreThanIsStillOnBoard() {
        val link = open(at(142).copy(preBolus = pending()), connected(onBoard = 0.50))
        link.onBoard = 0.50
        start(button = "Finish")
        turn()
        tap("Next")
        field("Finish").assert(hasText("4.00"))
        tap("Next")
        rule.onNodeWithText("− 0.50 U").assertIsDisplayed()
    }

    /**
     * On at 62 with 3.40 U on board, the calculator takes everything off and the dose is 0.00; off,
     * it is 4.50 less the 0.88 the pre-bolus gave. He gets 3.62 more.
     */
    @Test
    fun below70AFinishsRedLineIsHowMuchMoreThatFinishGives() {
        val link = open(at(62).copy(preBolus = pending()), connected(onBoard = 3.40))
        link.onBoard = 3.40
        start(button = "Finish")
        turn()
        rule.onNodeWithText("Below 70, 3.62 U not taken off").assertIsDisplayed()
        tap("Next")
        field("Finish").assert(hasText("3.62"))
    }

    // --- The bolus's checks, with Correction off ---

    @Test
    fun onlyDeliverSendsAndOnlyOnce() {
        val link = open(at(62))
        start()
        turn()
        tap("Next")
        tap("Next")
        assertTrue(link.sent.isEmpty())
        rule.onNodeWithText("Deliver").performClick()
        rule.onNodeWithText("Deliver").assertDoesNotExist()
        settle()
        assertEquals(listOf("bolus 450 45 b1"), link.sent)
    }

    @Test
    fun withInsulinDeliveryActionsOffDeliverSendsNothing() {
        val link = open()
        start()
        turn()
        tap("Next")
        tap("Next")
        link.state = link.state.copy(bolusAllowed = false)
        tap("Deliver")
        assertTrue(link.sent.isEmpty())
    }

    @Test
    fun withAnotherBolusRunningDeliverSendsNothing() {
        val link = open()
        start()
        turn()
        tap("Next")
        tap("Next")
        link.state = link.state.copy(bolus = CurrentBolus("b9", 100, 0, Outcome.SENT, running = true))
        tap("Deliver")
        assertTrue(link.sent.isEmpty())
    }

    @Test
    fun aDoseUnderThePumpsSmallestOffersNoNext() {
        open()
        start(carbs = null)
        turn()
        tap("Next")
        field("Bolus").assert(hasText("0.00"))
        rule.onNodeWithText("Next").assertIsNotEnabled()
    }

    @Test
    fun aBolusThePumpRefusesReadsNotSent() {
        val link = open()
        link.answer = { _, id -> Answer(id, Outcome.NOT_SENT) }
        start()
        turn()
        tap("Next")
        tap("Next")
        tap("Deliver")
        rule.onNodeWithText("Not sent").assertIsDisplayed()
    }
}
