package com.harmonichq.suggestions

import com.harmonichq.suggestions.ForecastAnswer.Cause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** Carbs needed at a reading, on made-up readings and a made-up profile. */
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
        boluses: List<Bolus> = emptyList(),
        segments: List<ProfileSegment> = listOf(segment),
    ) = SuggestionInputs(now, glucose, boluses, basal, carbs, PumpProfile(segments), SuggestionLimits(10.0))

    private fun needed(inputs: SuggestionInputs = inputs()) = CarbsRequired.at(inputs) as CarbsAnswer.Needed

    private fun noAnswer(inputs: SuggestionInputs) = CarbsRequired.at(inputs) as CarbsAnswer.NoAnswer

    /** What the bolus rule makes of the same reading: its lowest is the chart's. */
    private fun chart(inputs: SuggestionInputs, onBoard: Double = 1.0) = (ForecastSuggestion.at(inputs, onBoard, carbsAsked = true) as ForecastAnswer.None).figures!!

    @Test
    fun theGramsLiftTheLowestPointOfTheLineToTheThreshold() {
        val n = needed()
        assertEquals(chart(inputs()).line, n.line)
        assertEquals(chart(inputs()).lowest, n.lowest, 0.0)
        assertEquals(Math.round((75 - n.lowest) / 5).toInt(), n.grams)
        assertEquals(5 * (n.line.indexOfFirst { it < 75 } + 1), n.lowInMinutes)
        assertEquals(listOf(90.0, 0.0), listOf(n.bloodSugar, n.carbsOnBoard))
        assertEquals(listOf(75.0, 40.0, 8.0), listOf(n.lowThreshold, n.correctionFactor, n.carbRatio))
    }

    /**
     * Issue #214, on Connor's phone: at 117, 46 minutes after 3.41 U and with 3.39 U on board, the chart
     * said Lowest 63 and the card Heading to <40. The fall behind the reading is made up to give that line.
     */
    @Test
    fun thePhonesCaseAgreesWithTheChart() {
        val phone = inputs(readings(189.0, 117.0), boluses = listOf(Bolus(ago(46), 3.41)), segments = listOf(ProfileSegment(0, 1.0, 36.0, 5.6, 110.0)))
        val n = needed(phone)
        assertEquals(63, Math.round(n.lowest).toInt())
        assertEquals(chart(phone, onBoard = 3.39).lowest, n.lowest, 0.0)
        assertEquals("12 under the threshold, at 36 / 5.6 mg/dL a gram", 2, n.grams)
        assertEquals(45, n.lowInMinutes)
    }

    @Test
    fun aLowWithinFortyFiveMinutesIsAskedForAndALaterOneIsNot() {
        val soon = needed(inputs(readings(186.0, 110.0)))
        assertEquals(45, soon.lowInMinutes)
        val later = inputs(readings(184.0, 110.0))
        assertEquals(50, 5 * (chart(later).line.indexOfFirst { it < 75 } + 1))
        assertTrue("the grams alone would be asked for", (75 - chart(later).lowest) / 5 > 0.5)
        assertEquals(CarbsAnswer.None(0.0), CarbsRequired.at(later))
    }

    @Test
    fun glucoseAlreadyUnderTheThresholdIsLowNow() = assertEquals(0, needed(inputs(readings(150.0, 70.0))).lowInMinutes)

    @Test
    fun aLineThatStaysAboveAsksForNone() = assertEquals(CarbsAnswer.None(0.0), CarbsRequired.at(inputs(readings(120.0, 140.0))))

    /** The line goes low within 45 minutes, by less than half a gram's worth. */
    @Test
    fun underHalfAGramAsksForNone() {
        val barely = inputs(readings(128.0, 90.0))
        assertTrue("${chart(barely).lowest}", chart(barely).lowest in 72.5001..74.9999)
        assertTrue(chart(barely).line.indexOfFirst { it < 75 } < 9)
        assertEquals(CarbsAnswer.None(0.0), CarbsRequired.at(barely))
    }

    /** Carbs entered with a bolus lift the line, and so take grams off once. */
    @Test
    fun carbsEnteredWithABolusCountThroughTheLine() {
        val eaten = inputs(carbs = listOf(Carbs(ago(20), 10.0, CarbSource.WITH_BOLUS)))
        assertTrue(chart(eaten).lowest > chart(inputs()).lowest)
        assertEquals(8.5, needed(eaten).carbsOnBoard, 0.1)
        assertEquals(Math.round((75 - chart(eaten).lowest) / 5).toInt(), needed(eaten).grams)
    }

    /** The line does not know of carbs logged on their own, and the grams follow the line. */
    @Test
    fun carbsLoggedOnTheirOwnChangeNoFigure() {
        val logged = needed(inputs(carbs = listOf(Carbs(ago(10), 20.0))))
        assertEquals(19.1, logged.carbsOnBoard, 0.1)
        assertEquals(needed().copy(carbsOnBoard = logged.carbsOnBoard), logged)
    }

    /** The Forecast page shows them whether or not carbs are needed. */
    @Test
    fun carbsOnBoardAreGivenWhenNoneAreNeeded() {
        val eaten = listOf(Carbs(ago(10), 20.0))
        fun left(inputs: SuggestionInputs) = (CarbsRequired.at(inputs) as CarbsAnswer.None).carbsOnBoard
        assertEquals(19.1, left(inputs(readings(121.0, 120.0), carbs = eaten)), 0.1)
        assertEquals("the reading is too old", 16.6, left(inputs(carbs = eaten).copy(now = newest.plusSeconds(726))), 0.1)
    }

    // No Carbs needed.

    @Test
    fun aMissingValueIsNoAnswer() {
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

    /** The reading does not say where glucose is. */
    @Test
    fun aReadingThatDoesNotSayWhereGlucoseIsAsksForNone() {
        fun none(inputs: SuggestionInputs) = assertEquals(CarbsAnswer.None(0.0), CarbsRequired.at(inputs))
        needed()
        none(inputs(falling.dropLast(1) + falling.last().copy(mgdl = 38.0)))
        none(inputs().copy(newestHasNoValue = true))
        none(inputs().copy(now = newest.plusSeconds(726)))
        none(inputs(falling.map { it.copy(mgdl = 76.0) }))
    }
}
