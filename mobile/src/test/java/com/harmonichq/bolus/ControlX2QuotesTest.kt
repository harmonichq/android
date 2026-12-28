package com.harmonichq.bolus

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.controlx2.DataStore
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.BolusCalcDataSnapshotRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBGRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BolusCalcDataSnapshotResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBGResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Bolus panel's quotes, worked out by ControlX2's calculator. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ControlX2QuotesTest {
    private val ds = DataStore()
    private val asked = mutableListOf<Message>()
    private var clockMs = 1_000_000L
    private var lastBolus: Answer? = null
    private var onAsk = {}
    private val quotes = ControlX2Quotes(ds, { _, messages -> asked += messages; onAsk() }, { lastBolus }, { clockMs }, waitMs = 1_000)

    /** The pump's bolus settings: 1 U per 10 g, target 110, 1 U per 34 mg/dL, [onBoard] milliunits on board. */
    private fun pumpAnswers(onBoard: Long = 800, carbRatio: Long = 10_000) {
        ds.bolusCalcDataSnapshot.value = BolusCalcDataSnapshotResponse(
            false, 0, onBoard, 120, 110, 34, true, carbRatio, 25_000, 0, false, false, false,
        )
        ds.bolusCalcLastBG.value = LastBGResponse(0, 0, 0)
    }

    /** #399: a bolus since is not in the pump's insulin on board as it was told before, however lately. */
    @Test
    fun settingsFromBeforeABolusWasSentOrEndedAreAskedForAgain() = runTest {
        for (now in listOf(Answer("s1", Outcome.SENT, running = true), Answer("s1", Outcome.SENT, deliveredMilliunits = 300))) {
            pumpAnswers()
            assertEquals(670, quotes.quote(45, 212)!!.hundredths)
            asked.clear()
            lastBolus = now
            assertNull("the old one is not used", quotes.quote(45, 212))
            assertTrue(asked.any { it is BolusCalcDataSnapshotRequest })
            pumpAnswers(onBoard = 1_100)
            assertEquals(640, quotes.quote(45, 212)!!.hundredths)
        }
    }

    @Test
    fun aBolusThatEndsWhileTheSettingsComeInHasThemAskedForAgain() = runTest {
        val running = Answer("s1", Outcome.SENT, running = true)
        lastBolus = running
        onAsk = {
            pumpAnswers(onBoard = if (lastBolus == running) 800 else 1_100)
            lastBolus = running.copy(running = false)
        }
        assertEquals(640, quotes.quote(45, 212)!!.hundredths)
    }

    /** Carbs plus correction minus on board, as the recap shows them, and the dose. */
    private fun Quote.lines() = listOf(forCarbs, forBloodSugar, onBoard, hundredths)

    @Test
    fun carbsPlusCorrectionMinusOnBoard() = runTest {
        pumpAnswers()

        val q = quotes.quote(carbs = 45, bloodSugar = 212)!!

        assertEquals(listOf(450, 300, -80, 670), q.lines())
        assertEquals(Triple(10_000L, 110, 34), Triple(q.carbRatio, q.target, q.correctionFactor))
    }

    @Test
    fun withNoBloodSugarTheDoseIsForTheCarbsAloneAndNothingIsTakenOff() = runTest {
        pumpAnswers()

        val q = quotes.quote(carbs = 45, bloodSugar = null)!!

        assertEquals(listOf(450, 0, 0, 450), q.lines())
    }

    @Test
    fun aBloodSugarUnderTargetTakesOff() = runTest {
        pumpAnswers(onBoard = 0)

        val q = quotes.quote(carbs = 45, bloodSugar = 76)!!

        assertEquals(listOf(450, -100, 0, 350), q.lines())
    }

    @Test
    fun theLinesAreTheCalculatorsHundredths() = runTest {
        pumpAnswers(onBoard = 0)

        val q = quotes.quote(carbs = 25, bloodSugar = 150)!!

        // 2.5 for the carbs and 40 ÷ 34 = 1.18 for the blood sugar: 3.68, every line as the calculator has it.
        assertEquals(listOf(250, 118, 0, 368), q.lines())
    }

    @Test
    fun onBoardLargerThanTheCorrectionTakesOffOnlyTheCorrection() = runTest {
        pumpAnswers(onBoard = 3_000)

        val q = quotes.quote(carbs = 45, bloodSugar = 144)!!

        // A correction of 1.0 that 3.0 on board covers: the dose is the carbs', and 1.0 of it was taken off.
        assertEquals(listOf(450, 100, -100, 450), q.lines())
    }

    /** The Bolus panel's Correction switch off (#165): the calculator's own answer for a cleared blood sugar, whatever it was. */
    @Test
    fun theCarbsOnlyQuoteIsTheOneAClearedBloodSugarGives() = runTest {
        for (carbRatio in listOf(3_300L, 7_500L, 10_000L, 12_000L)) for (onBoard in listOf(0L, 800L, 12_000L)) {
            pumpAnswers(onBoard, carbRatio)
            for (carbs in listOf(0, 1, 7, 20, 45, 150)) {
                val cleared = quotes.quote(carbs, null)!!
                for (bloodSugar in listOf(40, 62, 69, 70, 96, 110, 130, 212, 400)) {
                    val q = quotes.quote(carbs, bloodSugar)!!.carbsOnly()
                    assertEquals("$carbs g at $bloodSugar, 1 U per $carbRatio, $onBoard on board", cleared, q.copy(bloodSugar = null))
                }
            }
        }
        pumpAnswers()
        assertEquals("45 g at 1 U per 10 g", 450, quotes.quote(45, 62)!!.carbsOnly().hundredths)
    }

    @Test
    fun settingsAMinuteOldAreAskedForAgain() = runTest {
        pumpAnswers()
        clockMs += 61_000

        assertNull(quotes.quote(carbs = 45, bloodSugar = 212))

        assertTrue(asked.any { it is BolusCalcDataSnapshotRequest })
        assertTrue(asked.any { it is LastBGRequest })
    }

    @Test
    fun freshSettingsAreNotAskedForAgain() = runTest {
        pumpAnswers()
        clockMs += 30_000

        quotes.quote(carbs = 45, bloodSugar = 212)

        assertTrue(asked.isEmpty())
    }
}
