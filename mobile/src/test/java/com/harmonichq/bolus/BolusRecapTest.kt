package com.harmonichq.bolus

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.shell.HarmonicApp
import com.jwoglom.controlx2.DataStore
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BolusCalcDataSnapshotResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBGResponse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/**
 * The Bolus panel's numbers as ControlX2's calculator works them out, from the Bolus step to the
 * recap: every line and the dose are the calculator's, in hundredths, and carbs plus correction
 * minus on board is the dose as shown. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class BolusRecapTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val nowMs = 1_800_000_000_000L

    /**
     * Now over ControlX2's calculator: the pump's carb ratio [carbRatio] in thousandths of a gram
     * per unit, target 110, 1 U per 40, [onBoard] milliunits on board, and a reading of
     * [bloodSugar] three minutes old, or none, so the dose is for the carbs alone.
     */
    private fun open(carbRatio: Long = 10_000, onBoard: Long = 0, bloodSugar: Int? = null) {
        val ds = DataStore()
        ds.bolusCalcDataSnapshot.value = BolusCalcDataSnapshotResponse(false, 0, onBoard, 120, 110, 40, true, carbRatio, 25_000, 0, false, false, false)
        ds.bolusCalcLastBG.value = LastBGResponse(0, 0, 0)
        val quotes = ControlX2Quotes(ds, { _, _ -> }, { null }, { 0L })
        val readings = listOfNotNull(bloodSugar?.let { GlucoseReading(nowMs - 3 * 60_000L, it, Trend.FLAT) })
        val now = object : NowLink, BolusQuotes by quotes {
            override val state = NowState(nowMs = nowMs, zone = ZoneOffset.UTC, readings = readings, bolusAllowed = true)
            override fun refresh() {}
            override suspend fun bolus(hundredths: Int, carbs: Int, compared: com.harmonichq.ui.now.Compared, later: Later?) = error("not sent")
            override suspend fun stop(extended: com.harmonichq.ui.now.RunningExtended) = error("not sent")
            override suspend fun check(bolusId: String) = error("not sent")
            override suspend fun cancel(bolusId: String) = error("not sent")
            override suspend fun logCarbs(grams: Int, had: com.harmonichq.meals.Had?) = error("not sent")
            override suspend fun recordedSince(sinceMs: Long) = error("not asked")
            override suspend fun askHarmonic(carbs: Int, target: Int, finishing: com.harmonichq.ui.now.PreBolus?) = com.harmonichq.ui.now.HarmonicAnswer("o1", error = "not asked")
            override suspend fun deliver(suggestion: com.harmonichq.ui.now.Suggestion, alsoDismissed: Boolean) = error("not sent")
            override fun dismiss(suggestion: com.harmonichq.ui.now.Suggestion) {}
            override fun dismiss(carbs: com.harmonichq.ui.now.CarbsNeeded) {}
            override suspend fun preBolus(hundredths: Int, target: Int, belowTarget: Int, compared: com.harmonichq.ui.now.Compared) = error("not sent")
            override suspend fun finish(preBolus: com.harmonichq.ui.now.PreBolus, hundredths: Int, carbs: Int, preBolusLine: Int, compared: com.harmonichq.ui.now.Compared) = error("not sent")
            override fun suggested(preBolus: com.harmonichq.ui.now.PreBolus) = error("no pre-bolus")
            override fun endPreBolus(preBolus: com.harmonichq.ui.now.PreBolus) {}
            override fun undoEndPreBolus(preBolus: com.harmonichq.ui.now.PreBolus) {}
        }
        val pump = object : PumpLink by PumpLink.None {
            // Now's own On board is left out, so the only units on screen are the panel's.
            override val status = PumpStatus(connected = true)
        }
        rule.setContent { HarmonicApp(pump = pump, now = now) }
    }

    /** Types [carbs] grams, sees the compare step's dose [units] (#123), and opens the recap. */
    private fun next(carbs: Int, units: String) {
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(hasSetTextAction() and hasText("Carbs", substring = true)).performTextInput("$carbs")
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
        rule.onNodeWithText("Next").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("Bolus", substring = true)).assert(hasText(units.removeSuffix(" U")))
        rule.onNodeWithText("Next").performClick()
    }

    /**
     * Types [carbs] grams: the Bolus step's dose is [units], and on the recap the carbs line and
     * the dose under it are [units] too, with the pump's carb ratio [ratio].
     */
    private fun recap(carbs: Int, ratio: String, units: String) {
        next(carbs, units)
        rule.onNodeWithText("$carbs g, 1 U per $ratio g").assertIsDisplayed()
        rule.onAllNodesWithText(units).assertCountEquals(2)
    }

    /** The recap's three lines, as shown, and the dose under them. */
    private fun lines(carbs: String, correction: String, onBoard: String, dose: String) {
        for ((text, times) in listOf(carbs, correction, onBoard, dose).groupingBy { it }.eachCount()) {
            rule.onAllNodesWithText(text).assertCountEquals(times)
        }
    }

    @Test
    fun oneGramAtOneUnitPerEightGrams() {
        open(carbRatio = 8_000)
        // 1 ÷ 8 = 0.125 U, which the calculator gives as 0.13.
        recap(carbs = 1, ratio = "8", units = "0.13 U")
    }

    @Test
    fun aMealAtOneUnitPerEightGrams() {
        open(carbRatio = 8_000)
        // 45 ÷ 8 = 5.625 U, which the calculator gives as 5.63.
        recap(carbs = 45, ratio = "8", units = "5.63 U")
    }

    @Test
    fun aSnackAtOneUnitPerTwelveGrams() {
        open(carbRatio = 12_000)
        // 12 ÷ 12 = 1 U.
        recap(carbs = 12, ratio = "12", units = "1.00 U")
    }

    @Test
    fun aFractionalCarbRatio() {
        open(carbRatio = 7_500)
        // 30 ÷ 7.5 = 4 U.
        recap(carbs = 30, ratio = "7.5", units = "4.00 U")
    }

    @Test
    fun twentyGramsAtOneUnitPerSevenAndAHalfGramsShowTheSameNumberTwice() {
        open(carbRatio = 7_500)
        // 20 ÷ 7.5 = 2.67 U. In tenths the line rounded to 2.7 while the dose floored to 2.6.
        recap(carbs = 20, ratio = "7.5", units = "2.67 U")
    }

    @Test
    fun onBoardLargerThanTheCorrectionShowsOnlyWhatItTookOff() {
        open(onBoard = 2_500, bloodSugar = 150)
        // 45 g is 4.50; 150 over 110 at 1 U per 40 is 1.00, which 2.50 on board covers.
        next(carbs = 45, units = "4.50 U")
        lines(carbs = "4.50 U", correction = "+ 1.00 U", onBoard = "− 1.00 U", dose = "4.50 U")
        rule.onNodeWithText("− 2.50 U").assertDoesNotExist()
    }

    @Test
    fun nothingOnBoard() {
        open(onBoard = 0, bloodSugar = 190)
        // 4.50 for 45 g, 2.00 for 190 over 110: 6.50.
        next(carbs = 45, units = "6.50 U")
        lines(carbs = "4.50 U", correction = "+ 2.00 U", onBoard = "0.00 U", dose = "6.50 U")
    }

    @Test
    fun aNegativeCorrectionAndWhatIsOnBoardBothTakeOff() {
        open(onBoard = 500, bloodSugar = 70)
        // 4.50 for 45 g, 1.00 off for 70 under 110, 0.50 on board off: 3.00.
        next(carbs = 45, units = "3.00 U")
        lines(carbs = "4.50 U", correction = "− 1.00 U", onBoard = "− 0.50 U", dose = "3.00 U")
    }
}
