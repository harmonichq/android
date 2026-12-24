package com.harmonichq.analysis.estimates

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CarbEntry
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.PumpEvent
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.basalAtPumpStep
import com.harmonichq.analysis.rows.carbRatioAtPumpStep
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The estimates, the limits on a step, the lows and the steady minutes. [estimatesAnswers] is for holding them to Python's answers on a whole history. */
class EstimatesTest {
    private val midnight = WallTime.parse("2026-12-01 00:00:00")

    private fun at(minute: Int) = midnight + minute.minutes

    /** Python's own answers. */
    @Test
    fun aRangeIsTheOneThatPythonDraws() {
        assertEquals(Estimate(0.7, 0.65, 0.75, 7), medianEstimate(listOf(0.6, 0.65, 0.7, 0.7, 0.75, 0.8, 0.7)))
        assertEquals(Estimate(PYTHON_RATIO[0], PYTHON_RATIO[1], PYTHON_RATIO[2], 3), ratioEstimate(listOf(listOf(Part(40.0, 4.1), Part(20.0, 2.0)), emptyList(), listOf(Part(60.0, 5.0)), listOf(Part(33.0, 4.0)))))
    }

    @Test
    fun withNothingToGoOnThereIsNoValue() {
        assertEquals(Estimate.none(), medianEstimate(emptyList()))
        assertEquals(Estimate.none(), ratioEstimate(listOf(emptyList())))
        assertEquals("the runs are still counted", Estimate.none(2), ratioEstimate(listOf(listOf(Part(5.0, 0.0)), listOf(Part(5.0, 0.0)))))
        assertEquals("the ends of one night are not rounded", Estimate(0.1235, 0.12345678, 0.12345678, 1), medianEstimate(listOf(0.12345678)))
    }

    @Test
    fun aRangeIsWidePastAQuarterOfTheValueOrWithUnderThreeSamples() {
        assertFalse(Estimate(1.0, 0.75, 1.25, 3).wide)
        assertTrue(Estimate(1.0, 0.75, 1.26, 3).wide)
        assertTrue(Estimate(1.0, 1.0, 1.0, 2).wide)
        assertTrue(Estimate.none(9).wide)
        assertTrue(Frequency(1, 2).wide)
        assertTrue(Frequency(10, 20).wide)
        assertFalse(Frequency(90, 100).wide)
    }

    @Test
    fun aRangeLeavesASettingOutOnlyByAStepThatThePumpCanTake() {
        val measured = Estimate(0.72, 0.7004, 0.75, 9)
        assertFalse("0.7004 is 0.7 to the pump", measured.excludes(0.7, ::basalAtPumpStep))
        assertTrue(measured.excludes(0.699, ::basalAtPumpStep))
        assertTrue(measured.excludes(0.751, ::basalAtPumpStep))
        assertFalse(Estimate(10.0, 9.4, 11.4, 9).excludes(11.0, ::carbRatioAtPumpStep))
        assertFalse(measured.excludes(null, ::basalAtPumpStep))
        assertFalse(Estimate.none().excludes(0.7, ::basalAtPumpStep))
    }

    @Test
    fun aFrequencyHasARangeEvenAtNoneOfNone() {
        assertEquals(listOf(0.0, 0.0, 1.0), Frequency(0, 0).let { listOf(it.rate, it.lo, it.hi) })
        val some = Frequency(3, 10)
        assertEquals(0.3, some.rate, 0.0)
        assertEquals(PYTHON_WILSON[0], some.lo, 1e-15)
        assertEquals(PYTHON_WILSON[1], some.hi, 1e-15)
    }

    private fun measured(value: Double, lo: Double = value - 0.01, hi: Double = value + 0.01) = Estimate(value, lo, hi, 20)

    @Test
    fun aStepIsAFifthAtMostAndNeedsTheNightsAndTheRangeToAgree() {
        assertEquals(BasalStep(0.6, Verdict.CAPPED_RAISE), basalStep(0.5, measured(0.9), 1, false))
        assertEquals(BasalStep(0.57, Verdict.RAISE), basalStep(0.5, measured(0.57), 1, false))
        assertEquals(BasalStep(0.4, Verdict.CAPPED_LOWER), basalStep(0.5, measured(0.2), -1, false))
        assertEquals(BasalStep(0.43, Verdict.LOWER), basalStep(0.5, measured(0.43), -1, false))
        assertEquals("the nights do not agree", BasalStep(0.57, Verdict.INSUFFICIENT), basalStep(0.5, measured(0.57), 0, false))
        assertEquals("they point the other way", BasalStep(0.57, Verdict.INSUFFICIENT), basalStep(0.5, measured(0.57), -1, false))
        assertEquals("the range has the set rate in it", BasalStep(0.57, Verdict.INSUFFICIENT), basalStep(0.5, measured(0.57, lo = 0.5), 1, false))
        assertEquals("too small to be worth it", BasalStep(0.5, Verdict.NO_CHANGE), basalStep(0.5, measured(0.54), 1, false))
        assertEquals("never under 0.1", BasalStep(0.1, Verdict.NO_BASELINE), basalStep(null, measured(0.02), 0, false))
        assertEquals("never over 3", BasalStep(3.0, Verdict.RAISE), basalStep(2.8, measured(3.4), 1, false))
        assertEquals(BasalStep(null, Verdict.NO_DATA), basalStep(0.5, Estimate.none(), 0, false))
    }

    @Test
    fun recurringLowsBringALowerRateAndNeverHoldARaiseBack() {
        assertEquals("without the nights", BasalStep(0.43, Verdict.LOWS_LOWER), basalStep(0.5, measured(0.43), 0, true))
        assertEquals("a fifth at most", BasalStep(0.4, Verdict.LOWS_LOWER), basalStep(0.5, measured(0.2), 0, true))
        assertEquals("with nothing measured", BasalStep(0.4, Verdict.LOWS_LOWER), basalStep(0.5, Estimate.none(), 0, true))
        assertEquals("a small rate steps by its fifth", BasalStep(0.12, Verdict.LOWS_LOWER), basalStep(0.15, Estimate.none(), 0, true))
        assertEquals("a raise stays", BasalStep(0.57, Verdict.RAISE), basalStep(0.5, measured(0.57), 1, true))
        assertEquals("the range has the set rate in it", BasalStep(0.43, Verdict.INSUFFICIENT), basalStep(0.5, measured(0.43, hi = 0.5), -1, true))
        assertEquals("none to go lower from", BasalStep(null, Verdict.NO_DATA), basalStep(null, Estimate.none(), 0, true))
    }

    @Test
    fun theNightsPointOneWayOnlyWhereMoreThanLuckDoes() {
        val up = List(12) { 1 }
        val even = List(12) { if (it % 2 == 0) 1 else -1 }
        assertEquals(mapOf(1 to 1, 3 to -1), directions(listOf(even, up, even, up.map { -it }, emptyList())))
        assertEquals("seven nights are too few", emptyMap<Int, Int>(), directions(listOf(List(7) { 1 })))
        // Nine of ten: enough by itself, and too likely by luck among 48 times of day.
        val nine = List(10) { if (it == 0) -1 else 1 }
        assertEquals(mapOf(0 to 1), directions(listOf(nine)))
        assertEquals(emptyMap<Int, Int>(), directions(listOf(nine) + List(47) { even }))
    }

    private fun low(minute: Int, vararg before: BolusEvent) = causedLows(listOf(CgmReading(at(minute), 60.0)), before.toList()).single()

    @Test
    fun aLowIsPutDownToTheInsulinStillActing() {
        val meal = BolusEvent(at(600), units = 5.0, carbs = 50.0, bg = 120.0)
        assertEquals(Cause.CARB_RATIO, low(700, meal).cause)
        assertEquals("a high start that it may have corrected", Cause.CORRECTION_FACTOR, low(700, meal.copy(bg = 190.0)).cause)
        assertEquals("a high start that it did not", Cause.CARB_RATIO, low(700, meal.copy(bg = 190.0, correctionUnits = 0.0)).cause)
        val other = BolusEvent(at(600), units = 2.0)
        assertEquals(Cause.UNKNOWN, low(700, other).cause)
        assertEquals(Cause.CORRECTION_FACTOR, low(700, other.copy(correctionUnits = 2.0)).cause)
        assertEquals("the one with the most left", other, low(700, meal.copy(units = 1.0), other).bolus)
        assertEquals("next to none left", Cause.BASAL, low(890, meal).cause)
        assertNull(low(890, meal).bolus)
        assertEquals("glucose ran high since", Cause.CORRECTION_FACTOR, causedLows(listOf(CgmReading(at(640), 200.0), CgmReading(at(700), 60.0)), listOf(other)).single().cause)
    }

    @Test
    fun readingsUnder70UpTo30MinutesApartAreOneLow() {
        fun lows(vararg of: Pair<Int, Double>) = causedLows(of.map { (minute, bg) -> CgmReading(at(minute), bg) }, emptyList()).map { it.t to it.bg }
        assertEquals("the first of two as low", listOf(at(20) to 60.0), lows(0 to 65.0, 10 to 90.0, 20 to 60.0, 50 to 60.0))
        assertEquals(listOf(at(0) to 65.0, at(31) to 60.0), lows(0 to 65.0, 31 to 60.0))
        assertEquals(emptyList<Any>(), lows(0 to 70.0))
    }

    @Test
    fun aNightLowRecursOnTwoNightsSinceTheRateWasSet() {
        fun low(day: Int, minute: Int) = CausedLow(at(minute) + day.days, 60.0, 0.0, Cause.BASAL, null, null)
        val lows = listOf(low(0, 65), low(1, 130), low(1, 135), low(2, 360))
        val nights = NightLows(lows, emptyMap())
        assertTrue("one here, and one at another hour of another night", nights.recurAt(2))
        assertFalse("none here", nights.recurAt(3))
        assertFalse("06:00 is not night", nights.recurAt(12))
        assertEquals(lows.subList(1, 3), nights.at(4))
        assertFalse("two on one night", NightLows(lows.subList(1, 3), emptyMap()).recurAt(4))
        val changed = NightLows(lows, mapOf(2 to at(1000), 4 to at(1440)))
        assertTrue("a rate counts from the day it was set", changed.recurAt(2))
        assertFalse(changed.recurAt(4))
        assertFalse("another cause", NightLows(lows.map { it.copy(cause = Cause.CARB_RATIO) }, emptyMap()).recurAt(2))
    }

    private val level = List(120) { CgmReading(at(it * 5), 110.0) }
    private val flowing = List(120) { BasalEvent(at(it * 5), "algorithmDelivery", minutes = 5.0, rate = 0.7, programmed = 0.6) }

    private fun steady(
        basal: List<BasalEvent> = flowing, readings: List<CgmReading> = level, boluses: List<BolusEvent> = emptyList(),
        events: List<PumpEvent> = emptyList(), entries: List<CarbEntry> = emptyList(),
    ) = SteadyTime(basal, readings, boluses, events, entries)

    /** The minutes up to the last reading that are not steady, as whole stretches. */
    private fun SteadyTime.gaps(): List<IntRange> {
        val found = minutes().map { ((it.t - midnight).inWholeMinutes).toInt() }.toSet()
        val out = ArrayList<IntRange>()
        for (minute in 0..595) {
            if (minute in found) continue
            if (out.isNotEmpty() && out.last().last == minute - 1) out[out.lastIndex] = out.last().first..minute else out += minute..minute
        }
        return out
    }

    private fun carbs(minute: Int, grams: Double?, source: String = "low-prompt") = CarbEntry(1, at(minute), grams, "unknown", source, null, at(minute))

    @Test
    fun aMinuteIsSteadyWhereBasalAloneHeldGlucose() {
        // The slope needs readings over 15 minutes.
        assertEquals(listOf(0..14), steady().gaps())
        assertEquals(SteadyMinute(at(15), 0.7, 0.6), steady().minutes().first())
        assertEquals("carbs gone at 330, and 45 minutes more", listOf(0..14, 285..389), steady(entries = listOf(carbs(300, 20.0))).gaps())
        assertEquals("an amount not known", listOf(0..14, 285..420), steady(entries = listOf(carbs(300, null))).gaps())
        assertEquals("no carbs", listOf(0..14, 285..300), steady(entries = listOf(carbs(300, 0.0))).gaps())
        assertEquals("an hour each side", listOf(0..14, 240..370), steady(events = listOf(PumpEvent(at(300), "Exercise", 10.0))).gaps())
        assertEquals(listOf(0..14), steady(events = listOf(PumpEvent(at(300), "Something else", 10.0))).gaps())
        assertEquals(listOf(0..14, 300..304), steady(basal = flowing.map { if (it.t == at(300)) it.copy(rate = 0.0) else it }).gaps())
        assertEquals("a stop is one whatever its rate says", listOf(0..14, 300..304), steady(basal = flowing.map { if (it.t == at(300)) it.copy(deliveryType = "manual suspension") else it }).gaps())
    }

    @Test
    fun aHalfHourWithNoneSaysWhy() {
        val day = midnight.day
        assertEquals(Unsteady.OTHER, steady(basal = emptyList()).whyNone(day, 5))
        assertEquals(Unsteady.HIGH, steady(readings = level.map { it.copy(bg = 200.0) }).whyNone(day, 5))
        assertEquals(Unsteady.LOW_OR_STOPPED, steady(readings = level.map { it.copy(bg = if (it.t == at(150)) 69.0 else 200.0) }).whyNone(day, 5))
        assertEquals(Unsteady.INSULIN, steady(boluses = listOf(BolusEvent(at(140), units = 5.0)), entries = listOf(carbs(140, 30.0))).whyNone(day, 5))
        assertEquals(Unsteady.CARBS, steady(entries = listOf(carbs(140, 30.0))).whyNone(day, 5))
        assertEquals("a day with nothing", Unsteady.OTHER, steady().whyNone(day + 3, 5))
    }

    @Test
    fun aPartOfTheTimeIsAskedForByItsStartAndEnd() {
        val all = steady().minutes()
        assertEquals(all.filter { it.t >= at(100) && it.t < at(110) }, steady().minutes(at(100), at(110)))
        assertEquals("on the first record's own minutes", at(101), steady().minutes(at(100) + 1.minutes / 2, at(110)).first().t)
        assertEquals(all, steady().minutes(at(-500), at(5000)))
        assertEquals(emptyList<SteadyMinute>(), SteadyTime(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()).minutes())
    }

    private companion object {
        val PYTHON_RATIO = listOf(10.1325, 8.9362, 11.1801)
        val PYTHON_WILSON = listOf(0.15379519986572623, 0.5026359365105534)
    }
}
