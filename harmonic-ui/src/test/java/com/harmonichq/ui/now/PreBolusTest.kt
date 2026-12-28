package com.harmonichq.ui.now

import com.harmonichq.bolus.SuggestedBolus
import com.harmonichq.ui.assertNoAutofillFields
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.Outcome
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.settings.FakePreBolusTarget
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pre-bolus to target (#54), through Now and its Bolus panel, on the fake pump's calculator: target
 * 110, 1 U per 34, 0.80 U on board.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class PreBolusTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(state: NowState, pumpStatus: PumpStatus = connected(onBoard = 0.80), fontScale: Float = 1f): FakeNow {
        val link = FakeNow(state)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                HarmonicApp(pump = FakePump(pumpStatus), now = link)
            }
        }
        return link
    }

    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasText(label, substring = true))

    private fun settle() {
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
    }

    /** Next on the first step: the compare step (#123), where the dose is. */
    private fun compare() {
        rule.onNodeWithText("Next").performClick()
        settle()
    }

    // --- Start ---

    @Test
    fun startDosesTheCorrectionDownToTheTargetAndSendsIt() {
        val link = open(inRange().copy(readings = day(212)))
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        field("Target").assertExists()
        field("Carbs").assertDoesNotExist()
        rule.onNodeWithText("80").assertIsDisplayed()
        settle()
        assertEquals(0 to 212, link.quotes.last())
        // 3.00 for 212 over 110, 0.88 for 110 down to 80, less 0.80 on board.
        compare()
        field("Pre-bolus").assert(hasText("3.08"))
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("212, target 110, 1 U per 34").assertIsDisplayed()
        rule.onNodeWithText("+ 3.00 U").assertIsDisplayed()
        rule.onNodeWithText("Below target").assertIsDisplayed()
        rule.onNodeWithText("110 to 80, 1 U per 34").assertIsDisplayed()
        rule.onNodeWithText("+ 0.88 U").assertIsDisplayed()
        rule.onNodeWithText("− 0.80 U").assertIsDisplayed()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("pre-bolus 308 80 88 b1"), link.sent)
    }

    @Test
    fun aTypedTargetLastsForThatPreBolusOnly() {
        open(inRange().copy(readings = day(212)))
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        field("Target").performTextClearance()
        field("Target").performTextInput("90")
        settle()
        // 110 down to 90 is 0.58: 2.20 + 0.58.
        compare()
        field("Pre-bolus").assert(hasText("2.78"))
        repeat(2) {
            rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            rule.waitForIdle()
        }
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        rule.onNodeWithText("80").assertIsDisplayed()
    }

    @Test
    fun aPreBolusUnderThePumpsSmallestOffersNoNext() {
        // 100 is under the pump's target: nothing to correct, and 100 down to 99 is 0.02 U.
        open(inRange().copy(readings = day(100)))
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        field("Target").performTextClearance()
        field("Target").performTextInput("99")
        settle()
        compare()
        field("Pre-bolus").assert(hasText("0.02"))
        rule.onNodeWithText("Next").assertIsNotEnabled()
    }

    // --- Pending ---

    @Test
    fun aPendingPreBolusShowsItsCardAndBolusReadsFinish() {
        open(inRange().copy(preBolus = pending()))
        rule.onNodeWithText("Pre-bolus").assertIsDisplayed()
        rule.onNodeWithText("3.08 U").assertIsDisplayed()
        rule.onNodeWithText("Sent 15 min ago").assertIsDisplayed()
        rule.onNodeWithText("Bolus").assertDoesNotExist()
        rule.onNodeWithText("Finish").performClick()
        // The switch is not offered while one is pending.
        rule.onNode(isToggleable() and hasText("Pre-bolus")).assertDoesNotExist()
        field("Carbs").assertExists()
    }

    @Test
    fun xEndsItWithABarWhoseUndoBringsItBack() {
        val link = open(inRange().copy(preBolus = pending()))
        rule.onNodeWithContentDescription("End pre-bolus").performClick()
        rule.onNodeWithText("Pre-bolus ended").assertIsDisplayed()
        rule.onNodeWithText("Bolus").assertIsDisplayed()
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals(listOf("end p1", "undo p1"), link.sent)
        rule.onNodeWithText("Finish").assertIsDisplayed()
        rule.onNodeWithText("Pre-bolus ended").assertDoesNotExist()
    }

    // --- Finish ---

    /**
     * A normal reading: the calculator takes off only the 0.29 its correction needs of the pump's
     * 0.80 on board, so of the 0.88 below target, the 0.51 it did not count comes off.
     */
    @Test
    fun finishAtANormalReadingTakesOffWhatTheCalculatorLeft() {
        val link = open(inRange().copy(readings = day(120), preBolus = pending()))
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        field("Finish").assert(hasText("3.99"))
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("4.50 U").assertIsDisplayed()
        rule.onNodeWithText("+ 0.29 U").assertIsDisplayed()
        rule.onNodeWithText("− 0.29 U").assertIsDisplayed()
        rule.onNodeWithText("2:15 PM, below target").assertIsDisplayed()
        rule.onNodeWithText("− 0.51 U").assertIsDisplayed()
        rule.onNodeWithText("3.99 U").assertIsDisplayed()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("finish 399 45 51 b1"), link.sent)
    }

    /** A high reading: the calculator already took off all 0.80 on board, so nothing more comes off. */
    @Test
    fun finishAtAHighReadingTakesOffNothingMore() {
        val link = open(inRange().copy(readings = day(250), preBolus = pending()))
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("+ 4.11 U").assertIsDisplayed()
        rule.onNodeWithText("− 0.80 U").assertIsDisplayed()
        rule.onNodeWithText("2:15 PM, below target").assertIsDisplayed()
        rule.onNodeWithText("0.00 U").assertIsDisplayed()
        rule.onNodeWithText("7.81 U").assertIsDisplayed()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("finish 781 45 0 b1"), link.sent)
    }

    /** More on board than the calculator counted: the whole Below target comes off, as in the design. */
    @Test
    fun finishTakesOffNoMoreThanBelowTarget() {
        open(inRange().copy(readings = day(142), preBolus = pending()), connected(onBoard = 3.40))
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("− 0.88 U").assertIsDisplayed()
    }

    /** #399: 0.88 for the pre-bolus and 0.30 for the suggestions since, on a line each, and both in what is written down. */
    @Test
    fun finishTakesOffWhatSuggestionsPutBelowTargetOnALineOfItsOwn() {
        val link = open(inRange().copy(readings = day(142), preBolus = pending()), connected(onBoard = 3.40))
        link.onBoard = 3.40
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput("45")
        settle()
        // Delivered with the panel open: Next waits for a quote from after it.
        link.state = link.state.copy(preBolus = pending().copy(suggested = mapOf("s1" to SuggestedBolus(30))))
        val asked = link.quotes.size
        compare()
        assertEquals(asked + 1, link.quotes.size)
        field("Finish").assert(hasText("3.32"))
        rule.onNodeWithText("Suggested").assertExists()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("− 0.88 U").assertExists()
        rule.onNodeWithText("Suggested").assertExists()
        rule.onNodeWithText("− 0.30 U").assertExists()
        rule.onNodeWithText("3.32 U").assertExists()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("finish 332 45 118 b1"), link.sent)
    }

    /** Delivered from the notification or the watch meanwhile: nothing is sent, and the first step works it out again. */
    @Test
    fun aFinishOnItsCompareStepFromBeforeASuggestionStartsAgain() = finishThenSuggestion(last = "Next")

    @Test
    fun aFinishOnItsLastStepFromBeforeASuggestionIsNotSent() = finishThenSuggestion(last = "Deliver")

    @Test
    fun tryAgainOnAFinishFromBeforeASuggestionIsNotSent() = finishThenSuggestion(last = "Try again")

    /** The 30 minutes ran out in between: Now no longer has the pre-bolus, and this Finish still does. */
    @Test
    fun norOnceThePreBolusLapsed() = finishThenSuggestion(last = "Deliver", lapsed = true)

    private fun finishThenSuggestion(last: String, lapsed: Boolean = false) {
        val link = open(inRange().copy(readings = day(142), preBolus = pending()), connected(onBoard = 3.40))
        link.onBoard = 3.40
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        field("Finish").assert(hasText("3.62"))
        if (last != "Next") rule.onNodeWithText("Next").performClick()
        if (last == "Try again") {
            link.answer = { _, id -> Answer(id, Outcome.NOT_SENT) }
            rule.onNodeWithText("Deliver").performClick()
            rule.waitForIdle()
        }
        val sent = link.sent.toList()
        link.state = link.state.copy(preBolus = if (lapsed) null else pending().copy(suggested = mapOf("s1" to SuggestedBolus(30))))
        if (lapsed) link.suggestedSince = mapOf("s1" to SuggestedBolus(30))
        rule.waitForIdle()
        rule.onNodeWithText(last).performClick()
        settle()
        assertEquals(sent, link.sent)
        field("Carbs").assert(hasText("45"))
        compare()
        field("Finish").assert(hasText("3.32"))
    }

    /** Every line there is, at the largest text, drawn as on a phone: Deliver is still whole. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun deliverStaysOnScreenUnderEveryLineOfAFinish() {
        val link = open(inRange().copy(readings = day(142), preBolus = pending().copy(suggested = mapOf("s1" to SuggestedBolus(30)))), connected(onBoard = 3.40), fontScale = 2f)
        link.onBoard = 3.40
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        field("Finish").performTextClearance()
        field("Finish").performTextInput("4")
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Adjusted").assertExists()
        val deliver = rule.onNodeWithText("Deliver").getUnclippedBoundsInRoot()
        assertTrue("$deliver", deliver.height >= 48.dp && deliver.bottom <= 780.dp)
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("finish 400 45 118 b1"), link.sent)
    }

    @Test
    fun aPreBolusSendsTheAmountTyped() {
        val link = open(inRange().copy(readings = day(212)))
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        settle()
        compare()
        field("Pre-bolus").assert(hasText("3.08"))
        field("Pre-bolus").performTextClearance()
        field("Pre-bolus").performTextInput("3.5")
        rule.onNodeWithText("Next").performClick()
        // 3.00 + 0.88 − 0.80 + 0.42 = 3.50.
        rule.onNodeWithText("Adjusted").assertIsDisplayed()
        rule.onNodeWithText("+ 0.42 U").assertIsDisplayed()
        rule.onNodeWithText("3.50 U").assertIsDisplayed()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("pre-bolus 350 80 88 b1"), link.sent)
    }

    @Test
    fun aFinishSendsTheAmountTyped() {
        val link = open(inRange().copy(readings = day(120), preBolus = pending()))
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        field("Finish").assert(hasText("3.99"))
        field("Finish").performTextClearance()
        field("Finish").performTextInput("4.5")
        rule.onNodeWithText("Next").performClick()
        // 4.50 + 0.29 − 0.29 − 0.51 + 0.51 = 4.50.
        rule.onNodeWithText("Adjusted").assertIsDisplayed()
        rule.onNodeWithText("+ 0.51 U").assertIsDisplayed()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("finish 450 45 51 b1"), link.sent)
    }

    // --- Settings ---

    @Test
    fun startIsFilledFromTheSettingsTarget() {
        open(inRange().copy(readings = day(212), preBolusTarget = 90))
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        field("Target").assert(hasText("90"))
    }

    @Test
    fun settingsTargetIsTypedOnItsRowWhichKeepsOnly70To180() {
        val target = FakePreBolusTarget()
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = FakeNow(inRange()), preBolusTarget = target) }
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Pre-bolus target").performClick()
        val box = rule.onNodeWithContentDescription("Pre-bolus target")
        box.assertIsFocused().assert(hasText("80"))
        box.performTextClearance()
        rule.onNodeWithText("70 to 180").assertIsDisplayed()
        box.performTextInput("200")
        rule.onNodeWithText("70 to 180").assertIsDisplayed()
        assertEquals(80, target.target)
        // Done brings back the target that is kept.
        box.performImeAction()
        box.assert(hasText("80"))
        rule.onNodeWithText("70 to 180").assertDoesNotExist()
        box.performTextClearance()
        box.performTextInput("90")
        assertEquals(90, target.target)
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithContentDescription("Pre-bolus target").assert(hasText("90"))
    }

    /** A tap on the row picks the number out, also when the field still has the focus; leaving the field brings the kept target back. */
    @Test
    fun aTapOnTheSettingsTargetRowPicksItsNumberOutAndLeavingItRestoresIt() {
        val target = FakePreBolusTarget()
        lateinit var focus: FocusManager
        rule.setContent {
            focus = LocalFocusManager.current
            HarmonicApp(pump = FakePump(connected()), now = FakeNow(inRange()), preBolusTarget = target)
        }
        rule.onNodeWithContentDescription("Settings").performClick()
        val box = rule.onNodeWithContentDescription("Pre-bolus target")
        for (typed in listOf("90", "100")) {
            rule.onNodeWithText("Pre-bolus target").performClick()
            box.performTextInput(typed)
            assertEquals(typed.toInt(), target.target)
        }
        rule.onNodeWithText("Pre-bolus target").performClick()
        box.performTextInput("20")
        rule.runOnIdle { focus.clearFocus() }
        box.assert(hasText("100"))
        assertEquals(100, target.target)
    }

    @Test
    fun xOnOneWhoseThirtyMinutesAreUpOffersNoUndo() {
        open(inRange().copy(preBolus = pending(sentMinAgo = 30)))
        rule.onNodeWithContentDescription("End pre-bolus").performClick()
        rule.onNodeWithText("Pre-bolus ended").assertIsDisplayed()
        rule.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test
    fun typingGoesAfterTheFilledTarget() {
        open(inRange().copy(readings = day(212)))
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        field("Target").performTextInput("5")
        field("Target").assert(hasText("805"))
    }

    @Test
    fun bolusAndPreBolusFieldsAreNotAutofilled() {
        open(inRange().copy(readings = day(212)))
        rule.onNodeWithText("Bolus").performClick()
        rule.assertNoAutofillFields()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        rule.assertNoAutofillFields()
    }

    @Test
    fun theTargetRowIsNotAutofilled() {
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = FakeNow(inRange()), preBolusTarget = FakePreBolusTarget()) }
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.assertNoAutofillFields()
    }
}
