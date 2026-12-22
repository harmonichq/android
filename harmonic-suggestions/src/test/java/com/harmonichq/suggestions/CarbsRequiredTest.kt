package com.harmonichq.suggestions

import com.harmonichq.suggestions.ForecastAnswer.Cause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * Carbs needed at a reading, on made-up readings, a made-up profile and a made-up On board.
 * [CarbsRequiredOracleTest] sets the arithmetic beside oref0's own.
 */
class CarbsRequiredTest {
    // 2026-03-10 15:00 in Phoenix, ten seconds after the newest reading.
    private val newest = Instant.parse("2026-03-10T22:00:00Z")
    private val now = newest.plusSeconds(10)

    private fun ago(minutes: Long): Instant = newest - Duration.ofMinutes(minutes)

    /** Level at [from], then in a straight line to [to] over the last hour. */
    private fun readings(from: Double, to: Double, count: Int = 100) =
        (count - 1 downTo 0).map { Glucose(ago(it * 5L), to + (from - to) * minOf(it, 12) / 12.0) }

    private val falling = readings(150.0, 90.0)

    /** A low threshold of 75, and 5 mg/dL to the gram. */
    private val segment = ProfileSegment(0, 1.0, 40.0, 8.0, 110.0)

    private fun inputs(
        glucose: List<Glucose> = falling,
        basal: List<BasalDelivery> = emptyList(),
        carbs: List<Carbs> = emptyList(),
        segments: List<ProfileSegment> = listOf(segment),
    ) = SuggestionInputs(now, glucose, emptyList(), basal, carbs, PumpProfile(segments, 5.0), SuggestionSettings(10.0))

    private fun needed(inputs: SuggestionInputs = inputs(), onBoard: Double = 1.0) = CarbsRequired.at(inputs, onBoard) as CarbsAnswer.Needed

    private fun noAnswer(inputs: SuggestionInputs, onBoard: Double? = 1.0) = CarbsRequired.at(inputs, onBoard) as CarbsAnswer.NoAnswer

    /** 90 less 1 U at 40 is 50, 25 under the threshold; a zero basal gives back 40 mg/dL an hour until the low. */
    @Test
    fun theGramsAreWorkedFromThePumpsOnBoardAndTheBolusRulesLine() {
        val n = needed()
        assertEquals(50, n.headingTo)
        assertEquals((ForecastSuggestion.at(inputs(), 1.0, carbsAsked = true) as ForecastAnswer.None).figures!!.line, n.line)
        assertEquals(5 * (n.line.indexOfFirst { it < 74.5 } + 1), n.lowInMinutes)
        assertEquals(Math.round((25 - 40.0 * n.lowInMinutes / 60) / 5).toInt(), n.grams)
        assertEquals(listOf(90.0, 1.0, 0.0, 0.0), listOf(n.bloodSugar, n.onBoard, n.carbsOnBoard, n.carbsEntered))
        assertEquals(listOf(75.0, 1.0, 40.0, 8.0), listOf(n.lowThreshold, n.basalRate, n.correctionFactor, n.carbRatio))
    }

    /** 90 less 1.26 U at 40 is 39.6, a whole 40, which is not under 40. */
    @Test
    fun theStartingFigureIsAWholeNumber() = assertEquals(40, needed(inputs(readings(200.0, 90.0)), onBoard = 1.26).headingTo)

    /** 90 less 1.3 U at 40 is 38; Harmonic's line goes lower. */
    @Test
    fun underFortyItIsTheLowestPointOfTheLineWhenThatIsLower() {
        val steep = inputs(readings(200.0, 90.0))
        val n = needed(steep, onBoard = 1.3)
        val lowest = Math.round(n.line.min()).toInt()
        assertTrue("$lowest", lowest < 38)
        assertEquals(lowest, n.headingTo)
        assertEquals(-10, needed(steep, onBoard = 2.5).headingTo)
    }

    private fun minutes(glucose: Double, vararg line: Double) = CarbsRequired.minutesToLow(glucose, line.toList(), lowThreshold = 75.0)

    @Test
    fun theLowIsAtTheFirstPointUnderTheThresholdTheFirstBeingFiveMinutesAhead() {
        assertEquals(5, minutes(90.0, 70.0, 60.0))
        assertEquals(15, minutes(90.0, 85.0, 80.0, 70.0, 80.0, 60.0))
    }

    @Test
    fun glucoseAlreadyUnderTheThresholdIsLowNow() {
        assertEquals(0, minutes(70.0, 80.0, 60.0))
        assertEquals(0, needed(inputs(readings(150.0, 70.0))).lowInMinutes)
    }

    /** 140 less 3 U at 40 is 20, but the forecast never gets low. */
    @Test
    fun aLineThatStaysAboveIsNeverLow() {
        assertEquals(240, minutes(90.0, 85.0, 80.0))
        assertEquals(CarbsAnswer.None(0.0), CarbsRequired.at(inputs(readings(120.0, 140.0)), onBoard = 3.0))
    }

    /** 74.5 is a whole 75, which is not under it. */
    @Test
    fun thePointsAreRoundedBeforeTheyAreCompared() {
        assertEquals(10, minutes(90.0, 74.5, 74.4))
        assertEquals(5, minutes(74.5, 74.4))
        assertEquals(0, minutes(74.4, 90.0))
    }

    /** 20 g logged ten minutes ago and none of it absorbed in the fall: 20 less a quarter come off. */
    @Test
    fun carbsOnBoardComeOff() {
        val eaten = needed(inputs(carbs = listOf(Carbs(ago(10), 20.0))), onBoard = 3.0)
        assertEquals(listOf(20.0, 20.0), listOf(eaten.carbsOnBoard, eaten.carbsEntered))
        assertEquals(needed(onBoard = 3.0).grams - 15, eaten.grams)
    }

    /** The Forecast page shows them whether or not carbs are needed. */
    @Test
    fun carbsOnBoardAreGivenWhenNoneAreNeeded() {
        val eaten = listOf(Carbs(ago(10), 20.0))
        assertEquals(CarbsAnswer.None(20.0), CarbsRequired.at(inputs(carbs = eaten), onBoard = 1.0))
        assertEquals("the reading is too old", CarbsAnswer.None(20.0), CarbsRequired.at(inputs(carbs = eaten).copy(now = newest.plusSeconds(726)), onBoard = 3.0))
    }

    // No Carbs needed.

    @Test
    fun aMissingValueIsNoAnswer() {
        assertEquals("On board", Cause.VALUE_MISSING, noAnswer(inputs(), onBoard = null).cause)
        assertEquals("a reading", Cause.VALUE_MISSING, noAnswer(inputs(glucose = emptyList())).cause)
        assertEquals("the profile", Cause.VALUE_MISSING, noAnswer(inputs(segments = emptyList())).cause)
        // Nothing before 14:00, where the older readings are.
        assertEquals("the profile at a reading", Cause.VALUE_MISSING, noAnswer(inputs(segments = listOf(segment.copy(startMinute = 840)))).cause)
        assertEquals("a carb ratio", Cause.VALUE_MISSING, noAnswer(inputs(segments = listOf(segment.copy(carbRatio = 0.0)))).cause)
        assertEquals("a correction factor", Cause.CORRECTION_FACTOR, noAnswer(inputs(segments = listOf(segment.copy(isf = 0.0)))).cause)
    }

    @Test
    fun aForecastThatIsNotANumberIsNoAnswer() {
        val broken = falling.toMutableList().also { it[50] = it[50].copy(mgdl = Double.NaN) }
        assertEquals(Cause.VALUE_MISSING, noAnswer(inputs(broken)).cause)
    }

    @Test
    fun aForecastThatIsNotWarmedUpIsNoAnswer() {
        assertEquals(Cause.NOT_WARMED_UP, noAnswer(inputs(readings(150.0, 90.0, count = 90))).cause)
        needed(inputs(readings(150.0, 90.0, count = 91)))
    }

    /** A basal row with no profile rate of its own, at a time of day the profile does not cover. */
    @Test
    fun whatThrowsIsNoAnswer() {
        val a = noAnswer(inputs(basal = listOf(BasalDelivery(ago(120), 5.0, 2.0)), segments = listOf(segment.copy(startMinute = 840))))
        assertEquals(Cause.FAILED, a.cause)
        assertNotNull(a.error)
    }

    /** oref0 stops at these before it works carbs out: the reading does not say where glucose is. */
    @Test
    fun aReadingThatDoesNotSayWhereGlucoseIsAsksForNone() {
        fun none(inputs: SuggestionInputs) = assertEquals(CarbsAnswer.None(0.0), CarbsRequired.at(inputs, onBoard = 3.0))
        needed(onBoard = 3.0)
        none(inputs(falling.dropLast(1) + falling.last().copy(mgdl = 38.0)))
        none(inputs().copy(newestHasNoValue = true))
        none(inputs().copy(now = newest.plusSeconds(726)))
        none(inputs(falling.map { it.copy(mgdl = 76.0) }))
    }
}
