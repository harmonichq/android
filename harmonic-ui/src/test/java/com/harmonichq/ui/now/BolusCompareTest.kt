package com.harmonichq.ui.now

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.Later
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.Quote
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.shell.HarmonicApp
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The Bolus panel's compare step (#123), through Now: the pump's numbers beside Harmonic's, asked fresh
 * each time the step opens, then the dose box. On the fake pump's calculator (target 110, 1 U per
 * 34, 1 U per 10 g, 0.80 U on board), 45 g at 212 is the design's 6.70 U. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class BolusCompareTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(state: NowState = inRange().copy(readings = day(212)), pumpStatus: PumpStatus = connected(onBoard = 0.80)): FakeNow {
        val link = FakeNow(state)
        rule.setContent { HarmonicApp(pump = FakePump(pumpStatus), now = link) }
        return link
    }

    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasText(label, substring = true))
    private fun rings() = rule.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))

    private fun settle() {
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
    }

    /** Bolus, 45 g, and Next to the compare step. */
    private fun compare() {
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        rule.onNodeWithText("Next").performClick()
        settle()
    }

    private fun back() {
        rule.onNodeWithContentDescription("Back").performClick()
        settle()
    }

    @Test
    fun theEntryStepHasNoDose() {
        open()
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        field("Bolus").assertDoesNotExist()
        rule.onNodeWithText("Next").assertIsEnabled()
    }

    /** What he types after a tap on a name goes after the number, never in front of it: 6.70 must not become 56.70. */
    @Test
    fun aTapOnANamePutsTheCaretAfterItsNumber() {
        open()
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        field("Blood sugar").performTouchInput { click(centerLeft + Offset(20f, 0f)) }
        rule.waitForIdle()
        field("Blood sugar").performKeyInput { pressKey(Key.Backspace) }
        field("Blood sugar").assert(hasText("21"))
        rule.onNodeWithText("Next").performClick()
        settle()
        field("Bolus").performTouchInput { click(centerLeft + Offset(20f, 0f)) }
        rule.waitForIdle()
        val dose = field("Bolus").fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        field("Bolus").performKeyInput { pressKey(Key.Backspace) }
        assertEquals(dose.dropLast(1), field("Bolus").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun harmonicIsAskedEachTimeTheCompareStepOpens() {
        val link = open()
        compare()
        assertEquals(listOf(45), link.asked)
        rule.onNodeWithText("Next").performClick()
        settle()
        back()
        assertEquals(listOf(45, 45), link.asked)
        back()
        assertEquals(listOf(45, 45), link.asked)
        field("Carbs").performTextClearance()
        field("Carbs").performTextInput("30")
        settle()
        rule.onNodeWithText("Next").performClick()
        settle()
        assertEquals("the carbs left behind on Back are dropped", listOf(45, 45, 30), link.asked)
    }

    /** Both columns aim at the target the pump's calculator gave for the quote on show (#376). */
    @Test
    fun harmonicIsAskedWithTheQuotesTarget() {
        val link = open()
        link.calculator = { carbs, bloodSugar -> Quote.of(carbs, bloodSugar, 5.52, 4.5, 1.82, 10_000, 150, 34) }
        compare()
        assertEquals(listOf(150), link.askedTargets)
    }

    @Test
    fun thePumpAndHarmonicSideBySideThenTheOfferedDose() {
        val link = open()
        compare()
        rule.onNodeWithText("Harmonic").assertIsDisplayed()
        rule.onNodeWithText("target 110").assertIsDisplayed()
        rule.onNodeWithText("212 now").assertIsDisplayed()
        rule.onNodeWithText("less 0.80 on board").assertIsDisplayed()
        rule.onNodeWithText("168 at lowest").assertIsDisplayed()
        rule.onNodeWithText("less 1.12 acting").assertIsDisplayed()
        // 4.50 and 2.20 are the pump's 6.70; 4.50 and 0.59 are Harmonic's 5.09.
        rule.onAllNodesWithText("4.50 U").assertCountEquals(2)
        for (units in listOf("+ 2.20 U", "6.70 U", "+ 0.59 U", "5.09 U")) rule.onNodeWithText(units).assertIsDisplayed()
        rings().assertCountEquals(0)
        // Harmonic's insulin (5.09) never fills the dose: the box holds the calculator's 6.70.
        field("Bolus").assert(hasText("6.70"))
        rule.onNodeWithText("Next").performClick()
        settle()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("bolus 670 45 b1"), link.sent)
        val kept = link.compared.single()
        assertEquals(670, kept.offered)
        assertNull(kept.typed)
        assertEquals(answered(), kept.harmonic)
        assertEquals(45 to 212, kept.quote.carbs to kept.quote.bloodSugar)
    }

    /** 4.50 U acting (#295): 30 g still absorbing need 3.00 of it, so 1.50 comes off; 45 g need it all, and no insulin is said to. */
    @Test
    fun onlyInsulinThatEarlierCarbsDoNotNeedIsSaidToComeOff() {
        val link = open()
        link.harmonic = { adding(212, lowest = 144, acting = 450, carbsOnBoard = 30) }
        compare()
        rule.onNodeWithText("less 1.50 acting").assertIsDisplayed()
        rule.onNodeWithText("− 0.50 U").assertIsDisplayed()
        rule.onNodeWithText("4.00 U").assertIsDisplayed()
        back()
        link.harmonic = { adding(212, lowest = 144, acting = 450, carbsOnBoard = 45) }
        rule.onNodeWithText("Next").performClick()
        settle()
        rule.onNodeWithText("+ 1.00 U").assertIsDisplayed()
        rule.onNodeWithText("144 at lowest").assertIsDisplayed()
        rule.onNodeWithText("acting", substring = true).assertDoesNotExist()
    }

    /** 118 calls for 0.24 and 0.55 is acting: 0.31 comes off the 4.50 for the carbs. The dose box is the pump's as ever. */
    @Test
    fun moreInsulinActingThanTheLowestPointCallsForComesOffHarmonicsCarbs() {
        val link = open()
        link.harmonic = { adding(212, lowest = 118, acting = 55) }
        compare()
        rule.onNodeWithText("− 0.31 U").assertIsDisplayed()
        rule.onNodeWithText("4.19 U").assertIsDisplayed()
        rule.onNodeWithText("118 at lowest").assertIsDisplayed()
        rule.onNodeWithText("less 0.55 acting").assertIsDisplayed()
        rule.onAllNodesWithText("4.50 U").assertCountEquals(2)
        field("Bolus").assert(hasText("6.70"))
    }

    @Test
    fun harmonicsTotalStopsAtZeroAndTheColumnStillAddsUp() {
        val link = open()
        link.harmonic = { adding(212, lowest = 60, acting = 400) }
        compare()
        rule.onNodeWithText("− 4.50 U").assertIsDisplayed()
        rule.onNodeWithText("0.00 U").assertIsDisplayed()
        field("Bolus").assert(hasText("6.70"))
    }

    @Test
    fun belowTargetThePumpsCorrectionIsTakenOff() {
        open(inRange().copy(readings = day(96)))
        compare()
        // 14 under target is 0.42 at 1 U per 34, and 0.80 is on board.
        rule.onNodeWithText("− 1.22 U").assertIsDisplayed()
        rule.onNodeWithText("3.28 U").assertIsDisplayed()
        rule.onNodeWithText("less 0.80 on board").assertIsDisplayed()
    }

    @Test
    fun onBoardIsOnlyWhatTheCalculatorTookOff() {
        val link = open(inRange().copy(readings = day(144)))
        link.onBoard = 3.0
        compare()
        rule.onNodeWithText("less 1.00 on board").assertIsDisplayed()
        rule.onNodeWithText("0.00 U").assertIsDisplayed()
    }

    @Test
    fun twoTargetsThatDifferStandEachInItsColumn() {
        val link = open()
        link.harmonic = { answered().copy(target = 120) }
        compare()
        rule.onNodeWithText("target 110").assertIsDisplayed()
        rule.onNodeWithText("target 120").assertIsDisplayed()
    }

    @Test
    fun aTypedBloodSugarIsNotCalledNow() {
        open()
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        field("Blood sugar").performTextClearance()
        field("Blood sugar").performTextInput("180")
        settle()
        rule.onNodeWithText("Next").performClick()
        settle()
        rule.onNodeWithText("blood sugar 180").assertIsDisplayed()
        rule.onNodeWithText("now", substring = true).assertDoesNotExist()
    }

    @Test
    fun whileHarmonicWorksEachCellTurnsAndNextStaysOffered() {
        val link = open()
        link.harmonicHold = CompletableDeferred()
        compare()
        rings().assertCountEquals(3)
        rule.onNodeWithText("168 at lowest").assertDoesNotExist()
        rule.onNodeWithText("Next").assertIsEnabled().performClick()
        settle()
        // An answer that comes once the confirm step is up changes nothing kept.
        link.harmonicHold!!.complete(Unit)
        settle()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertNull(link.compared.single().harmonic)
    }

    @Test
    fun harmonicsErrorShowsUnderTheTableAndNextStaysOffered() {
        val link = open()
        val error = HarmonicAnswer("o1", error = "Could not read the pump's clock")
        link.harmonic = { error }
        compare()
        rule.onNodeWithText("Could not read the pump's clock").assertIsDisplayed()
        rule.onNodeWithText("at lowest", substring = true).assertDoesNotExist()
        rule.onNodeWithText("+ 2.20 U").assertIsDisplayed()
        rings().assertCountEquals(0)
        rule.onNodeWithText("Next").assertIsEnabled().performClick()
        settle()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(error, link.compared.single().harmonic)
    }

    @Test
    fun anAnswerFromAnEarlierOpeningIsNeverShown() {
        val link = open()
        val first = CompletableDeferred<Unit>()
        link.harmonicHold = first
        compare()
        back()
        link.harmonicHold = CompletableDeferred()
        rule.onNodeWithText("Next").performClick()
        settle()
        first.complete(Unit)
        settle()
        rings().assertCountEquals(3)
        link.harmonicHold!!.complete(Unit)
        settle()
        rings().assertCountEquals(0)
        rule.onNodeWithText("168 at lowest").assertIsDisplayed()
    }

    @Test
    fun aTypedDoseIsSentAndKeptBesideTheOfferedOne() {
        val link = open()
        compare()
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput("5.5")
        rule.onNodeWithText("Next").performClick()
        settle()
        rule.onNodeWithText("Adjusted").assertIsDisplayed()
        rule.onNodeWithText("− 1.20", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("bolus 550 45 b1"), link.sent)
        assertEquals(670 to 550, link.compared.single().let { it.offered to it.typed })
    }

    @Test
    fun aNewReadingOnTheCompareStepLeavesThePumpColumnTheDoseAndTheRecap() {
        val link = FakeNow(inRange().copy(readings = day(212)))
        val pump = FakePump(connected(onBoard = 0.80))
        rule.setContent { HarmonicApp(pump = pump, now = link) }
        compare()
        link.state = link.state.copy(readings = day(250))
        pump.status = connected(onBoard = 1.25)
        settle()
        rule.onNodeWithText("less 0.80 on board").assertIsDisplayed()
        field("Bolus").assert(hasText("6.70"))
        rule.onNodeWithText("Next").assertIsEnabled().performClick()
        settle()
        rule.onNodeWithText("212, target 110, 1 U per 34").assertIsDisplayed()
        assertTrue("nothing quotes the new reading", link.quotes.none { it.second == 250 })
    }

    @Test
    fun theCompareStepsNextNeedsThePumpsSmallestDose() {
        open(inRange().copy(readings = day(100)))
        rule.onNodeWithText("Bolus").performClick()
        settle()
        // Nothing to dose: entry's Next still goes on; the minimum is the compare step's.
        rule.onNodeWithText("Next").assertIsEnabled().performClick()
        settle()
        field("Bolus").assert(hasText("0.00"))
        rule.onNodeWithText("Next").assertIsNotEnabled()
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput("0.02")
        rule.onNodeWithText("Next").assertIsNotEnabled()
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput("0.05")
        rule.onNodeWithText("Next").assertIsEnabled()
    }

    @Test
    fun withInsulinDeliveryActionsOffDeliverSendsNothing() {
        val link = open()
        compare()
        rule.onNodeWithText("Next").performClick()
        settle()
        link.state = link.state.copy(bolusAllowed = false)
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertTrue(link.sent.isEmpty())
        assertTrue(link.compared.isEmpty())
    }

    /** Bolus, Pre-bolus on, and Next to the compare step. */
    private fun comparePreBolus() {
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        settle()
        rule.onNodeWithText("Next").performClick()
        settle()
    }

    /** Finish with [carbs] g, 3.40 U on board, and Next to the compare step. */
    private fun openFinish(carbs: String, act: (FakeNow) -> Unit = {}): FakeNow {
        val link = open(
            inRange().copy(preBolus = pending()),
            connected(onBoard = 3.40).copy(lastBolus = delivered(15, 3_080)),
        )
        link.onBoard = 3.40
        act(link)
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput(carbs)
        settle()
        rule.onNodeWithText("Next").performClick()
        settle()
        return link
    }

    @Test
    fun aPreBolusIsAllCorrectionEachToItsOwnTarget() {
        val link = open()
        link.harmonic = { adding(212, lowest = 168, acting = 112, grams = 0) }
        comparePreBolus()
        assertEquals(listOf(0), link.asked)
        rule.onNodeWithText("Carbs").assertDoesNotExist()
        for (reason in listOf("212 now", "target 80", "less 0.80 on board", "168 at lowest", "target 110", "less 1.12 acting")) {
            rule.onNodeWithText(reason).assertIsDisplayed()
        }
        for (units in listOf("+ 3.08 U", "3.08 U", "+ 0.59 U", "0.59 U")) rule.onNodeWithText(units).assertIsDisplayed()
        field("Pre-bolus").assert(hasText("3.08"))
        rule.onNodeWithText("Next").performClick()
        settle()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("pre-bolus 308 80 88 b1"), link.sent)
        assertEquals(308, link.compared.single().offered)
    }

    /** Under the pump's target the calculator gives nothing, so all of it is from 96 down to 80, and nothing on board came off. */
    @Test
    fun aPreBolusUnderThePumpsTargetStillAddsUp() {
        open(inRange().copy(readings = day(96)))
        comparePreBolus()
        rule.onNodeWithText("+ 0.47 U").assertIsDisplayed()
        rule.onNodeWithText("0.47 U").assertIsDisplayed()
        rule.onNodeWithText("96 now").assertIsDisplayed()
        rule.onNodeWithText("on board", substring = true).assertDoesNotExist()
    }

    /** The calculator aims at 110 whatever higher Target he types: 212 to 110, less 0.80, is 2.20. */
    @Test
    fun aPreBolusTargetAboveThePumpsSaysThePumps() {
        val link = open()
        link.harmonicHold = CompletableDeferred()
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        settle()
        field("Target").performTextClearance()
        field("Target").performTextInput("130")
        settle()
        rule.onNodeWithText("Next").performClick()
        settle()
        rule.onNodeWithText("+ 2.20 U").assertIsDisplayed()
        rule.onNodeWithText("target 110").assertIsDisplayed()
        rule.onNodeWithText("target 130").assertDoesNotExist()
    }

    @Test
    fun aPreBolusWaitsInItsTwoRowsAndKeepsThePumpsTarget() {
        open().harmonicHold = CompletableDeferred()
        comparePreBolus()
        rings().assertCountEquals(2)
        rule.onNodeWithText("target 80").assertIsDisplayed()
        rule.onNodeWithText("target 110").assertDoesNotExist()
    }

    @Test
    fun aFinishIsAskedWhileThePreBolusIsPendingAndOffersTheDoseLessItsLine() {
        val link = openFinish("45") { it.harmonic = { adding(142, lowest = 128, acting = 290) } }
        assertEquals(listOf(45), link.asked)
        assertEquals(listOf("p1"), link.askedFinishing.map { it?.id })
        field("Finish").assert(hasText("3.62"))
        // 4.50, 0.00 and − 0.88 are the pump's 3.62; 4.50 and − 2.37 are Harmonic's 2.13, with nothing for the pre-bolus.
        rule.onAllNodesWithText("4.50 U").assertCountEquals(2)
        for (units in listOf("0.00 U", "− 2.37 U", "− 0.88 U", "3.62 U", "2.13 U")) rule.onNodeWithText(units).assertIsDisplayed()
        for (reason in listOf("below target", "142 now", "target 110", "less 0.94 on board", "128 at lowest", "less 2.90 acting")) {
            rule.onNodeWithText(reason).assertIsDisplayed()
        }
        rule.onNodeWithText("Next").performClick()
        settle()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("finish 362 45 88 b1"), link.sent)
    }

    /** 5 g is 0.50 U, and the line is 0.88: only 0.50 can come off. */
    @Test
    fun aFinishThatStopsAtZeroTakesOffOnlyWhatIsThere() {
        openFinish("5")
        rule.onNodeWithText("− 0.50 U").assertIsDisplayed()
        rule.onNodeWithText("− 0.88 U").assertDoesNotExist()
        field("Finish").assert(hasText("0.00"))
    }

    @Test
    fun aFinishWaitsInHarmonicsThreeCellsAndNotInThePreBolusRow() {
        openFinish("45") { it.harmonicHold = CompletableDeferred() }
        rings().assertCountEquals(3)
        rule.onNodeWithText("− 0.88 U").assertIsDisplayed()
    }

    // --- Extended (#324) ---

    /** On to the recap; the dose [typed] in place of the calculator's, if any. */
    private fun recap(typed: String? = null) {
        if (typed != null) {
            field("Bolus").performTextClearance()
            field("Bolus").performTextInput(typed)
        }
        rule.onNodeWithText("Next").performClick()
        settle()
    }
    private fun closePanel() {
        val closes = SemanticsMatcher("closes") { n -> n.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == "Close" } }
        val panel = rule.onNode(closes).fetchSemanticsNode()
        rule.runOnUiThread { panel.config[SemanticsActions.CustomActions].single { it.label == "Close" }.action() }
        settle()
    }
    private val extended get() = rule.onNode(isToggleable() and hasText("Extended"))
    private fun tap(spoken: String, times: Int = 1) = repeat(times) { rule.onNodeWithContentDescription(spoken).performClick(); rule.waitForIdle() }
    private fun shows(vararg words: String) = words.forEach { rule.onNodeWithText(it).assertExists() }

    @Test
    fun withExtendedOffTheBolusHasNoLaterPart() {
        val link = open()
        compare(); recap()
        extended.assertIsOff()
        rule.onNodeWithText("Later").assertDoesNotExist()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf<Later?>(null), link.later)
    }

    @Test
    fun theTwoPartsAlwaysMakeTheDoseOnScreen() {
        val link = open()
        compare(); recap("6.75")
        extended.performClick()
        rule.waitForIdle()
        // Half of 6.75, rounded up, and the rest.
        shows("3.38 U", "50 %", "3.37 U", "over 2 h")
        tap("More now"); tap("Less later")
        shows("4.05 U", "60 %", "2.70 U", "over 1 h 30 min")
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("bolus 675 45 b1") to listOf<Later?>(Later(270, 90)), link.sent to link.later)
    }

    @Test
    fun theStepsEndAtWhatThePumpTakes() {
        open()
        compare(); recap("0.44")
        extended.performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("0.22 U").assertCountEquals(2)
        // 10 % of 0.44 is 0.04, which the pump does not give: from 20 % to nothing now.
        tap("Less now", 3)
        shows("0.09 U", "20 %")
        tap("Less now")
        shows("0.00 U", "0 %")
        rule.onNodeWithContentDescription("Less now").assertIsNotEnabled()
        tap("More now")
        shows("20 %")
        tap("More now", 7)
        shows("0.40 U", "90 %", "0.04 U")
        rule.onNodeWithContentDescription("More now").assertIsNotEnabled()
        tap("Less later", 3)
        shows("over 30 min")
        rule.onNodeWithContentDescription("Less later").assertIsNotEnabled()
        tap("More later", 15)
        shows("over 8 h")
        rule.onNodeWithContentDescription("More later").assertIsNotEnabled()
    }

    @Test
    fun extendedStaysThroughBackAndIsSplitAfreshAndIsOffInANewPanel() {
        val link = open()
        compare(); recap()
        extended.performClick()
        rule.waitForIdle()
        tap("More now"); tap("More later")
        back(); recap("5.00")
        extended.assertIsOn()
        shows("3.00 U", "60 %", "2.00 U", "over 2 h 30 min")
        link.answer = { _, id -> Answer(id, Outcome.NOT_SENT) }
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Try again").performClick()
        rule.waitForIdle()
        assertEquals("the same split again", listOf<Later?>(Later(200, 150), Later(200, 150)), link.later)
        closePanel()
        compare(); recap()
        extended.assertIsOff()
    }

    @Test
    fun aSmallBolusCannotBeExtended() {
        open()
        compare(); recap("0.39")
        extended.assertIsNotEnabled()
        back(); recap("0.40")
        extended.assertIsEnabled()
    }

    @Test
    fun noneIsExtendedWhileOneRuns() {
        open(inRange().copy(readings = day(212), extended = toCome()))
        compare(); recap()
        extended.assertIsNotEnabled()
        extended.assertIsOff()
    }

    @Test
    fun aPreBolusAndAFinishHaveNoExtendedRow() {
        val link = open()
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        settle()
        rule.onNodeWithText("Next").performClick()
        settle(); recap()
        rule.onNodeWithText("Deliver").assertExists()
        extended.assertDoesNotExist()
        closePanel()
        link.state = link.state.copy(preBolus = pending())
        rule.waitForIdle()
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput("45")
        settle()
        rule.onNodeWithText("Next").performClick()
        settle(); recap()
        rule.onNodeWithText("Deliver").assertExists()
        extended.assertDoesNotExist()
    }
}
