package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.SuggestedBolus
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.meals.FakeMeals
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.now.BasalStep
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.basalSteps
import com.harmonichq.ui.now.ForecastNow
import com.harmonichq.ui.now.LockedNow
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.HarmonicAnswer
import com.harmonichq.ui.now.adding
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.day
import com.harmonichq.ui.now.delivered
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.lastRead
import com.harmonichq.ui.now.pending
import com.harmonichq.ui.now.suggested
import com.harmonichq.ui.now.toCome
import com.harmonichq.ui.now.carbsNeeded
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.shell.HarmonicApp
import kotlinx.coroutines.CompletableDeferred
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Now, Bolus and Log carbs in every state the design lists, at the design's 360 x 780 dp, dark,
 * each the size of one phone in `mockups/now/`. Every reading and dose in them is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class NowPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** The design's high: 212 and rising. */
    private fun high() = inRange().copy(readings = day(212))
    /** 0.80 U on board, as in the design's high and its Bolus pictures. */
    private val pumpHigh = connected(onBoard = 0.8)

    // The phones docs/design/now.md locks, without the 32 dp status bar its pictures draw.
    @Test @Config(qualifiers = LOCKED) fun lock_quiet() = now(LockedNow.quiet, LockedNow.pump)
    @Test @Config(qualifiers = LOCKED) fun lock_quietForecastOff() = now(LockedNow.quietForecastOff, LockedNow.pump)
    @Test @Config(qualifiers = LOCKED) fun lock_carbsNeeded() = now(LockedNow.carbsNeeded, LockedNow.carbsNeededPump)
    @Test @Config(qualifiers = LOCKED) fun lock_suggested() = now(LockedNow.suggested, LockedNow.suggestedPump)
    @Test @Config(qualifiers = LOCKED) fun lock_preBolus() = now(LockedNow.preBolus, LockedNow.pump)
    @Test @Config(qualifiers = LOCKED) fun lock_bolusGoingOut() = now(LockedNow.bolusGoingOut, LockedNow.pump, delivering = true)
    @Test @Config(qualifiers = LOCKED) fun lock_noReading() = now(LockedNow.noReading, LockedNow.pump)
    @Test @Config(qualifiers = LOCKED) fun lock_notConnected() = now(LockedNow.quiet, LockedNow.notConnectedPump)
    @Test @Config(qualifiers = LOCKED) fun lock_noAnswer() = now(LockedNow.quiet.copy(forecast = ForecastNow.NoAnswer(NOW_MS, NOW_MS, "made up")), LockedNow.pump)
    @Test @Config(qualifiers = LOCKED) fun lock_forecastPaused() = now(LockedNow.forecastPaused, LockedNow.pump)
    // Meal, with SparkyFitness set up (#419): beside Bolus and Log carbs, dark or not, and not beside Cancel bolus. Every other picture here is without it.
    @Test @Config(qualifiers = LOCKED) fun meal_quiet() = now(LockedNow.quiet, LockedNow.pump, meals = FakeMeals())
    @Test @Config(qualifiers = LOCKED) fun meal_notConnected() = now(LockedNow.quiet, LockedNow.notConnectedPump, meals = FakeMeals())
    @Test @Config(qualifiers = LOCKED) fun meal_bolusGoingOut() = now(LockedNow.bolusGoingOut, LockedNow.pump, delivering = true, meals = FakeMeals())
    @Test @Config(qualifiers = LOCKED) fun meal_largeText() = now(LockedNow.quiet, LockedNow.pump, fontScale = 2f, meals = FakeMeals())
    // The quiet screen with two hours missing from the pump's records, and with none for the last hour.
    @Test @Config(qualifiers = LOCKED) fun lock_quietBasalHole() = now(
        LockedNow.quiet.copy(basal = basalSteps().filter { it.timeMs <= NOW_MS - 150 * 60_000L } + listOf(BasalStep(NOW_MS - 150 * 60_000L, null), BasalStep(NOW_MS - 30 * 60_000L, 1.4), BasalStep(NOW_MS - 3 * 60_000L, 1.4))), LockedNow.pump,
    )
    @Test @Config(qualifiers = LOCKED) fun lock_quietBasalStopped() = now(LockedNow.quiet.copy(basal = basalSteps().filter { it.timeMs < NOW_MS - 60 * 60_000L }), LockedNow.pump)
    // On board (#409). Closed is every other picture here. Open is ob1-c.png and ob1-c-hard.png: basal held back, over the profile's,
    // the pump at 0.00, and the two not known, which no tap opens. Then on its way open, and what a finger on it looks like.
    @Test @Config(qualifiers = LOCKED) fun onBoard_open() = now(LockedNow.quiet, LockedNow.pump) { openOnBoard() }
    @Test @Config(qualifiers = LOCKED) fun onBoard_opening() = now(LockedNow.quiet, LockedNow.pump) {
        rule.mainClock.autoAdvance = false
        openOnBoard()
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(130)
    }
    @Test @Config(qualifiers = LOCKED) fun onBoard_pressed() = now(LockedNow.quiet, LockedNow.pump) {
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("On board").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(200)
    }
    @Test @Config(qualifiers = LOCKED) fun onBoard_basalMore() = now(LockedNow.quiet.copy(insulinOnBoard = LockedNow.told(3.37, 0.28)), connected(onBoard = 3.65)) { openOnBoard() }
    @Test @Config(qualifiers = LOCKED) fun onBoard_pumpAtZero() = now(LockedNow.quiet.copy(insulinOnBoard = LockedNow.told(0.20, -0.45)), connected(onBoard = 0.0)) { openOnBoard() }
    @Test @Config(qualifiers = LOCKED) fun onBoard_notKnown() = now(LockedNow.quiet.copy(insulinOnBoard = null), connected(onBoard = 2.95))
    // lock-d.png's boluses, minutes apart: one mark each time, and at 24 hours.
    @Test @Config(qualifiers = LOCKED) fun lock_bolusesTogether() = now(LockedNow.bolusesTogether, LockedNow.bolusesTogetherPump)
    @Test @Config(qualifiers = LOCKED) fun lock_bolusesTogether24h() = now(LockedNow.bolusesTogether, LockedNow.bolusesTogetherPump) { rule.onNodeWithText("24h").performClick() }
    @Test @Config(qualifiers = LOCKED) fun lock_suggestedBolusesTogether() = now(LockedNow.suggestedBolusesTogether, LockedNow.suggestedPump.copy(lastBolus = LockedNow.bolusesTogetherPump.lastBolus))
    // slot4.png: two, swapped, three, and the list; and a line for a bolus with no answer.
    @Test @Config(qualifiers = LOCKED) fun lock_two() = now(LockedNow.two, LockedNow.carbsNeededPump)
    @Test @Config(qualifiers = LOCKED) fun lock_twoSwapped() = now(LockedNow.two, LockedNow.carbsNeededPump) { rule.onNodeWithText("4.50 U").performClick() }
    @Test @Config(qualifiers = LOCKED) fun lock_three() = now(LockedNow.three, LockedNow.carbsNeededPump, delivering = true)
    @Test @Config(qualifiers = LOCKED) fun lock_threeList() = now(LockedNow.three, LockedNow.carbsNeededPump, delivering = true) {
        rule.onNodeWithText("2 more").performClick()
        rule.mainClock.advanceTimeBy(600)
    }
    @Test @Config(qualifiers = LOCKED) fun lock_twoNoAnswer() = now(LockedNow.carbsNeeded.copy(bolus = CurrentBolus("b1", 670, 45, Outcome.NO_ANSWER, running = false)), LockedNow.carbsNeededPump)
    // ps1.png and ps1-swapped.png.
    @Test @Config(qualifiers = LOCKED) fun lock_suggestedOverPreBolus() = now(LockedNow.suggestedOverPreBolus, LockedNow.suggestedPump)
    @Test @Config(qualifiers = LOCKED) fun lock_suggestedOverPreBolusSwapped() = now(LockedNow.suggestedOverPreBolus, LockedNow.suggestedPump) { rule.onNodeWithText("2.10 U").performClick() }
    // The phone's larger text sizes: every figure and button in the slot stays whole.
    @Test @Config(qualifiers = LOCKED) fun large_quiet130() = now(LockedNow.quiet, LockedNow.pump, fontScale = 1.3f)
    @Test @Config(qualifiers = LOCKED) fun large_onBoardOpen130() = now(LockedNow.quiet, LockedNow.pump, fontScale = 1.3f) { openOnBoard() }
    @Test @Config(qualifiers = LOCKED) fun large_twoSwapped115() = now(LockedNow.two, LockedNow.carbsNeededPump, fontScale = 1.15f) { rule.onNodeWithText("4.50 U").performClick() }
    @Test @Config(qualifiers = LOCKED) fun large_twoSwapped130() = now(LockedNow.two, LockedNow.carbsNeededPump, fontScale = 1.3f) { rule.onNodeWithText("4.50 U").performClick() }
    @Test @Config(qualifiers = LOCKED) fun large_two130() = now(LockedNow.two, LockedNow.carbsNeededPump, fontScale = 1.3f)
    @Test @Config(qualifiers = LOCKED) fun large_suggested130() = now(LockedNow.suggested, LockedNow.suggestedPump, fontScale = 1.3f)
    @Test @Config(qualifiers = LOCKED) fun large_bolusGoingOut130() = now(LockedNow.bolusGoingOut, LockedNow.pump, delivering = true, fontScale = 1.3f)
    @Test @Config(qualifiers = LOCKED) fun large_threeList130() = now(LockedNow.three, LockedNow.carbsNeededPump, delivering = true, fontScale = 1.3f) {
        rule.onNodeWithText("2 more").performClick()
        rule.mainClock.advanceTimeBy(600)
    }
    // The quiet screen at 24 hours, and Lowest at the right edge where it is low and the card is up.
    @Test @Config(qualifiers = LOCKED) fun lock_quiet24h() = now(LockedNow.quiet, LockedNow.pump) { rule.onNodeWithText("24h").performClick() }
    @Test @Config(qualifiers = LOCKED) fun lock_carbsNeededForecastOff() = now(LockedNow.carbsNeeded.copy(forecastOnChart = false), LockedNow.carbsNeededPump)

    // Now.
    @Test fun now_inRange() = now(inRange())
    @Test fun now_low() = now(inRange().copy(readings = day(62, Trend.FORTY_FIVE_DOWN)), connected(onBoard = 1.15))
    @Test fun now_high() = now(high(), pumpHigh)
    @Test fun now_old() = now(lastRead(20))
    @Test fun now_noReading() = now(lastRead(52))
    @Test fun now_notConnected() = now(inRange(), LockedNow.notConnectedPump)
    @Test fun now_bolusRunning() = now(high().copy(bolus = CurrentBolus("b1", 670, 45, Outcome.SENT, running = true)), pumpHigh, delivering = true)
    @Test fun now_noAnswer() = now(high().copy(bolus = CurrentBolus("b1", 670, 45, Outcome.NO_ANSWER, running = false)), pumpHigh)
    @Test fun now_sending() = now(high().copy(bolus = CurrentBolus("b1", 670, 45, Outcome.SENDING, running = false)), pumpHigh)
    @Test fun now_canceling() = now(high().copy(bolus = CurrentBolus("b1", 670, 45, Outcome.CANCELING, running = true)), pumpHigh)
    /** ControlX2's insulin delivery actions are off: Bolus is dark and cannot be tapped. */
    @Test fun now_bolusOff() = now(inRange().copy(bolusAllowed = false))
    /** Dexcom's LOW, under 40: no number. Not in the design. */
    @Test fun now_dexcomLow() = now(dexcomLow())
    /** Dexcom's HIGH and its arrow, the widest a reading gets, beside On board. Not in the design. */
    @Test fun now_dexcomHigh() = now(inRange().copy(readings = day(380).dropLast(1) + GlucoseReading(NOW_MS - 3 * 60_000L, null, Trend.SINGLE_UP, Bound.ABOVE)))
    @Test fun now_hours24() = now(inRange()) { rule.onNodeWithText("24h").performClick() }
    // The reading as the button to Devices (gs2-now, dv2-path): pressed, and focused from a keyboard.
    @Test fun now_readingPressed() = now(inRange()) {
        rule.mainClock.autoAdvance = false
        rule.onNode(opensDevices).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(200)
    }
    @Test fun now_readingFocused() = now(inRange()) {
        // Compose draws focus only in keyboard input mode, which under Robolectric neither a test key
        // event nor Instrumentation.setInTouchMode reaches: leave touch mode as a hardware key would.
        rule.runOnUiThread {
            val decor = rule.activity.window.decorView
            val root = decor.javaClass.getMethod("getViewRootImpl").invoke(decor)
            root.javaClass.getDeclaredMethod("ensureTouchMode", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(root, false)
        }
        rule.onNode(opensDevices).performSemanticsAction(SemanticsActions.RequestFocus)
    }

    // A suggestion, as in sg4-final.
    @Test fun now_suggested() = now(inRange().copy(suggestion = suggested()))
    /** Insulin delivery actions off: Deliver is dark, as Bolus is. */
    @Test fun suggested_bolusOff() = now(inRange().copy(suggestion = suggested(), bolusAllowed = false))
    @Test fun suggested_sending() = now(inRange().copy(suggestion = suggested())) { link ->
        link.hold = CompletableDeferred()
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Deliver").performClick()
    }
    @Test fun suggested_sent() = now(inRange().copy(suggestion = suggested())) { link ->
        link.answer = { _, id -> Answer(id, Outcome.SENT, running = true) }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Deliver").performClick()
    }
    /** A new reading changed it before Deliver: nothing is sent, and the new amount shows. */
    @Test fun suggested_changed() = now(inRange().copy(suggestion = suggested())) { link ->
        link.changedTo = suggested(35)
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Deliver").performClick()
    }

    // Carbs needed, in the Suggested card's place; Log opens Log carbs with its grams in.
    @Test fun now_carbsNeeded() = now(inRange().copy(readings = day(96, Trend.FORTY_FIVE_DOWN), carbsNeeded = carbsNeeded()))
    /** Two at once: Carbs needed over a bolus going out. */
    @Test fun now_carbsNeededBolusRunning() = now(inRange().copy(readings = day(96, Trend.FORTY_FIVE_DOWN), carbsNeeded = carbsNeeded(), bolus = CurrentBolus("b1", 670, 45, Outcome.SENT, running = true)), delivering = true)
    @Test fun carbsNeeded_log() = now(inRange().copy(readings = day(96, Trend.FORTY_FIVE_DOWN), carbsNeeded = carbsNeeded())) { rule.onNodeWithText("Log").performClick() }

    // Bolus.
    @Test fun bolus_empty() = now(high(), pumpHigh) { rule.onNodeWithText("Bolus").performClick() }
    @Test fun bolus_carbs() = now(high(), pumpHigh) { bolus() }
    @Test fun bolus_recap() = now(high(), pumpHigh) {
        bolus()
        toRecap()
    }
    /** 130 at 1 U per 34 over 110 is 0.58 U, which the 0.80 U on board covers: On board takes off 0.58 U. */
    @Test fun bolus_recapOnBoardCovers() = now(high().copy(readings = day(130)), pumpHigh) {
        bolus()
        toRecap()
    }
    /** The design's bolus with 7.50 U typed over its 6.70 U: Adjusted adds 0.80 U. */
    @Test fun bolus_recapAdjusted() = now(high(), pumpHigh) {
        bolus()
        next()
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput("7.5")
        rule.onNodeWithText("Next").performClick()
    }
    @Test fun bolus_oldBloodSugar() = now(high().copy(readings = day(212, lastAgoMin = 20)), pumpHigh) { bolus() }
    @Test fun bolus_noBloodSugar() = now(high().copy(readings = day(212, lastAgoMin = 52)), pumpHigh) { bolus() }
    /** Dexcom's LOW in the panel: "<40", worked out at 40. Not in the design. */
    @Test fun bolus_dexcomLow() = now(dexcomLow(), pumpHigh) { bolus() }
    @Test fun bolus_noBloodSugarRecap() = now(high().copy(readings = day(212, lastAgoMin = 52)), pumpHigh) {
        bolus()
        toRecap()
    }

    // Extended (#324), as in es1-send and es2-running.
    @Test fun extended_on() = extended {}
    @Test fun extended_changed() = extended {
        repeat(2) { rule.onNodeWithContentDescription("More now").performClick() }
        repeat(3) { rule.onNodeWithContentDescription("More later").performClick() }
    }
    @Test fun extended_allLater() = extended { repeat(5) { rule.onNodeWithContentDescription("Less now").performClick() } }
    @Test fun extended_onLarge200() = extended(2f) {}
    @Test fun extended_off_whileOneRuns() = now(high().copy(extended = toCome()), pumpHigh) {
        bolus()
        toRecap()
    }
    private fun extended(fontScale: Float = 1f, act: () -> Unit) = now(high(), pumpHigh, fontScale = fontScale) {
        bolus()
        toRecap()
        rule.mainClock.advanceTimeBy(300)
        rule.onNode(isToggleable() and hasText("Extended")).performClick()
        rule.mainClock.advanceTimeBy(300)
        act()
    }
    @Test @Config(qualifiers = LOCKED) fun extended_running() = now(LockedNow.quiet.copy(extended = toCome()), LockedNow.pump)
    @Test @Config(qualifiers = LOCKED) fun extended_runningSuggested() = now(LockedNow.suggested.copy(extended = toCome()), LockedNow.suggestedPump)
    @Test @Config(qualifiers = LOCKED) fun extended_runningNotConnected() = now(LockedNow.quiet.copy(extended = toCome()), LockedNow.notConnectedPump)
    @Test @Config(qualifiers = LOCKED) fun extended_runningLarge130() = now(LockedNow.quiet.copy(extended = toCome()), LockedNow.pump, fontScale = 1.3f)
    @Test fun extended_stopping() = stop(null)
    @Test fun extended_stopped() = stop(Answer("x1", Outcome.CANCELED, deliveredMilliunits = 3_300))
    @Test fun extended_stopNoAnswer() = stop(Answer("x1", Outcome.CANCEL_NO_ANSWER))
    @Test fun extended_stoppedLarge200() = stop(Answer("x1", Outcome.CANCELED, deliveredMilliunits = 3_300), 2f)
    private fun stop(answer: Answer?, fontScale: Float = 1f) = now(inRange().copy(extended = toCome()), fontScale = fontScale) { link ->
        if (answer == null) link.hold = CompletableDeferred() else link.answer = { _, _ -> answer }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Stop").performClick()
    }

    // The compare step (#123), as in bc4-final: the pump beside Harmonic, then the dose.
    @Test fun compare_answered() = now(high(), pumpHigh) {
        bolus()
        next()
    }
    @Test fun compare_answeredLarge130() = now(high(), pumpHigh, fontScale = 1.3f) {
        bolus()
        next()
    }
    /** More insulin is acting than the lowest point calls for. */
    @Test fun compare_harmonicNegative() = now(high(), pumpHigh) { link ->
        link.harmonic = { adding(212, lowest = 118, acting = 55) }
        bolus()
        next()
    }
    @Test fun compare_typed() = now(high(), pumpHigh) {
        bolus()
        next()
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput("5.50")
    }
    @Test fun compare_waiting() = now(high(), pumpHigh) { link ->
        link.harmonicHold = CompletableDeferred()
        bolus()
        next()
    }
    @Test fun compare_error() = now(high(), pumpHigh) { link ->
        link.harmonic = { HarmonicAnswer("o1", error = "Could not read the pump's basal") }
        bolus()
        next()
    }
    @Test fun compare_preBolus() = comparePreBolus(1f)
    @Test fun compare_preBolusLarge130() = comparePreBolus(1.3f)
    private fun comparePreBolus(fontScale: Float) = now(high(), pumpHigh, fontScale = fontScale) { link ->
        link.harmonic = { adding(212, lowest = 168, acting = 112, grams = 0) }
        preBolus()
        next()
    }
    @Test fun compare_finish() = compareFinish(1f)
    @Test fun compare_finishLarge130() = compareFinish(1.3f)
    private fun compareFinish(fontScale: Float) = now(pendingNow(), pumpPending, fontScale = fontScale) { link ->
        link.onBoard = 3.40
        link.harmonic = { adding(142, lowest = 128, acting = 290) }
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput("45")
        rule.mainClock.advanceTimeBy(300)
        next()
    }

    /** 0.30 U of the suggestions delivered since went below target, too (#399). */
    @Test fun compare_finishSuggested() = finishSuggested { next() }
    @Test fun compare_finishSuggestedLarge130() = finishSuggested(1.3f) { next() }
    @Test fun prebolus_finishSuggestedRecap() = finishSuggested { toRecap() }
    private fun finishSuggested(fontScale: Float = 1f, act: () -> Unit) = now(pendingNow().copy(preBolus = pending().copy(suggested = mapOf("s1" to SuggestedBolus(30)))), pumpPending, fontScale = fontScale) { link ->
        link.onBoard = 3.40
        link.harmonic = { adding(142, lowest = 128, acting = 290) }
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput("45")
        rule.mainClock.advanceTimeBy(300)
        act()
    }

    // Log carbs.
    @Test fun logCarbs() = now(inRange()) {
        rule.onNodeWithText("Log carbs").performClick()
        field("Carbs").performTextInput("20")
    }

    // What came of it.
    @Test fun result_sending() = deliver(null)
    @Test fun result_sent() = deliver(Outcome.SENT)
    @Test fun result_notSent() = deliver(Outcome.NOT_SENT)
    @Test fun result_noAnswer() = deliver(Outcome.NO_ANSWER)
    @Test fun result_checking() = onBolus(Outcome.NO_ANSWER, "Check again", null)
    @Test fun result_canceling() = onBolus(Outcome.SENT, "Cancel bolus", null)
    @Test fun result_canceled() = onBolus(Outcome.SENT, "Cancel bolus", Answer("b1", Outcome.CANCELED, deliveredMilliunits = 1_250))
    @Test fun result_cancelNoAnswer() = onBolus(Outcome.SENT, "Cancel bolus", Answer("b1", Outcome.CANCEL_NO_ANSWER, running = true))
    @Test fun result_logging() = log(null)
    @Test fun result_logged() = log(Outcome.LOGGED)
    @Test fun result_notLogged() = log(Outcome.NOT_LOGGED)

    // Pre-bolus (#54), as in pb7-final: 212 down to 80, then pending 15 minutes with 3.40 U on board.
    @Test fun prebolus_start() = now(high(), pumpHigh) { preBolus() }
    @Test fun prebolus_startRecap() = now(high(), pumpHigh) {
        preBolus()
        toRecap()
    }
    @Test fun prebolus_pending() = now(pendingNow(), pumpPending)
    /** Two at once: a pre-bolus over its own bolus, still going out. */
    @Test fun prebolus_bolusRunning() = now(inRange().copy(preBolus = pending(sentMinAgo = 0), bolus = CurrentBolus("p1", 308, 0, Outcome.SENT, running = true)), pumpHigh, delivering = true)
    @Test fun prebolus_ended() = now(pendingNow(), pumpPending) { rule.onNodeWithContentDescription("End pre-bolus").performClick() }
    /** The bar stands clear of Carbs needed. */
    @Test fun prebolus_endedCarbsNeeded() = now(pendingNow().copy(carbsNeeded = carbsNeeded()), pumpPending) {
        rule.onNodeWithText("3.08 U").performClick()
        rule.onNodeWithContentDescription("End pre-bolus").performClick()
    }
    @Test fun prebolus_finishRecap() = now(pendingNow(), pumpPending) { link ->
        link.onBoard = 3.40
        rule.onNodeWithText("Finish").performClick()
        field("Carbs").performTextInput("45")
        rule.mainClock.advanceTimeBy(300)
        toRecap()
    }

    /** 142 at the meal, the pre-bolus sent 15 minutes ago. */
    private fun pendingNow() = inRange().copy(preBolus = pending(), boluses = listOf(delivered(15, 3_080), delivered(150, 2_100), delivered(7 * 60, 4_000)))
    /** The pre-bolus's 3.08 U given 15 minutes ago: 3.40 U on board. */
    private val pumpPending = connected(onBoard = 3.40).copy(lastBolus = delivered(15, 3_080))

    private fun openOnBoard() = rule.onNodeWithText("On board").performClick()

    private fun preBolus() {
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        rule.mainClock.advanceTimeBy(300)
    }

    private fun dexcomLow() = inRange().copy(readings = day(62).dropLast(1) + GlucoseReading(NOW_MS - 3 * 60_000L, null, null, Bound.BELOW))

    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasText(label, substring = true))

    /** 45 g at 212: the design's 6.70 U. */
    private fun bolus() {
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        rule.mainClock.advanceTimeBy(300)
    }

    /** Next on the first step: the compare step, Harmonic answered unless a test holds it. */
    private fun next() {
        rule.onNodeWithText("Next").performClick()
        rule.mainClock.advanceTimeBy(300)
    }

    /** Through the compare step to the recap, the dose untouched. */
    private fun toRecap() {
        next()
        rule.onNodeWithText("Next").performClick()
    }

    /** Delivers the design's bolus; with no [outcome], the pump has not answered yet. */
    private fun deliver(outcome: Outcome?) = now(high(), pumpHigh) { link ->
        link.hold = if (outcome == null) CompletableDeferred() else null
        link.answer = { _, id -> Answer(id, outcome ?: Outcome.SENT, carbs = 45) }
        bolus()
        toRecap()
        rule.onNodeWithText("Deliver").performClick()
    }

    /** Taps [tap] on Now with a bolus [outcome]; with no [answer], the pump has not answered yet. */
    private fun onBolus(outcome: Outcome, tap: String, answer: Answer?) =
        now(high().copy(bolus = CurrentBolus("b1", 670, 45, outcome, running = outcome == Outcome.SENT)), pumpHigh) { link ->
            link.hold = if (answer == null) CompletableDeferred() else null
            if (answer != null) link.answer = { _, _ -> answer }
            rule.onNodeWithText(tap).performClick()
        }

    private fun log(outcome: Outcome?) = now(inRange()) { link ->
        link.hold = if (outcome == null) CompletableDeferred() else null
        link.answer = { _, id -> Answer(id, outcome ?: Outcome.LOGGED) }
        rule.onNodeWithText("Log carbs").performClick()
        field("Carbs").performTextInput("20")
        rule.onNodeWithText("Log").performClick()
    }

    private val opensDevices = SemanticsMatcher("opens Devices") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Devices" }

    /**
     * Now over [pump], connected unless it says otherwise, so the gear's "!" shows only when it is
     * not. Its reading is the button to Devices, as in the app. With a bolus [delivering], the clock is
     * stopped where the bar shows its line.
     */
    private fun now(state: NowState, pump: PumpStatus = connected(), delivering: Boolean = false, fontScale: Float = 1f, meals: MealLink? = null, act: (FakeNow) -> Unit = {}) {
        val link = FakeNow(state)
        if (delivering) rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { HarmonicApp(pump = FakePump(pump), now = link, meals = meals) }
        }
        if (delivering) rule.mainClock.advanceTimeBy(700)
        act(link)
        // A request still with the pump: move on until its ring shows an arc.
        if (link.hold != null || link.harmonicHold != null) rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        val name = Throwable().stackTrace.first { it.className == javaClass.name && (it.methodName.contains('_') || it.methodName == "logCarbs") }.methodName
        val path = "src/test/snapshots/roborazzi/NowPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }

    private companion object {
        const val LOCKED = "w360dp-h748dp-night-xhdpi"
    }
}
