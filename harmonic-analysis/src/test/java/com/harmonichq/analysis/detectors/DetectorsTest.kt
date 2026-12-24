package com.harmonichq.analysis.detectors

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.Low
import com.harmonichq.analysis.rules.Meal
import com.harmonichq.analysis.rules.Silence
import com.harmonichq.analysis.rules.Span
import com.harmonichq.analysis.rules.suspends
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The edges of the rules, which a history seldom lands on. That they give Python's answers is the comparison's to show. */
class DetectorsTest {
    private val noon = WallTime.parse("2026-12-01 12:00:00")
    private fun at(minutes: Int) = noon + minutes.minutes

    /** Glucose every five minutes: 120, but for what [but] says. */
    private fun glucose(vararg but: Pair<Int, Double?>, from: Int = -200, to: Int = 400): List<CgmReading> =
        but.toMap().let { said -> (from..to step 5).map { CgmReading(at(it), if (it in said) said[it] else 120.0) } }

    /** Glucose that changes by [slope] mg/dL a minute, and is [bg] at noon. */
    private fun sloping(slope: Double, bg: Double, vararg but: Pair<Int, Double?>) =
        glucose(*((-20..0 step 5).map { it to bg + slope * it } + but.toList()).toTypedArray())

    private fun correction(minutes: Int, units: Double = 2.0, options: Int? = 0) = BolusEvent(at(minutes), units = units, options = options, number = minutes.toLong())
    private fun food(minutes: Int, carbs: Double = 40.0, units: Double = 4.0) =
        BolusEvent(at(minutes), completion = "Completed", units = units, carbs = carbs, correctionFactor = 50.0, carbRatio = 10.0, number = minutes.toLong())
    private fun suspended(from: Int, to: Int) = (from..to step 5).map { BasalEvent(at(it), "algorithmDelivery", 5.0, 0.0, 0.8) }

    @Test
    fun aSuspendGoesOnOverAGapOf15Minutes() {
        val named = BasalEvent(at(46), "algorithmDelivery (control-iq suspension)")
        val given = listOf(0.1 to 0.8, 0.0 to 0.0, 0.0 to null, null to 0.8).map { (rate, programmed) -> BasalEvent(at(22), "algorithmDelivery", 5.0, rate, programmed) }
        assertEquals(listOf(Span(at(0), at(20)), Span(at(46), at(46))), suspends(suspended(0, 5) + suspended(20, 20) + given + named))
        assertEquals(listOf(Span(at(0), at(0)), Span(at(0) + 901.seconds, at(0) + 901.seconds)), suspends(listOf(0, 901).map { suspended(0, 0)[0].copy(t = noon + it.seconds) }))
    }

    @Test
    fun aCorrectionIsConnorsOwn() {
        assertEquals(listOf(true, false, false), listOf(0, 3, 6).map { correction(0, 0.1, it).isCorrection })
        // Who gave it is not known, so its size decides.
        assertEquals(listOf(true, false, false), listOf(1.0, 0.99, null).map { BolusEvent(noon, units = it).isCorrection })
        assertEquals(true, BolusEvent(noon, units = 1.0, carbs = 0.0).isCorrection)
        val withFood = food(0).copy(options = 0)
        assertEquals(listOf(true, false, false), listOf(1.0, 0.99, null).map { withFood.copy(correctionUnits = it).isCorrection })
        assertEquals(listOf(true, false), listOf(null, 3).map { withFood.copy(correctionUnits = 2.0, options = it).isCorrection })
        assertEquals(false, BolusEvent(noon, units = null, options = 0).isCorrection)
    }

    private fun stacked(readings: List<CgmReading> = glucose(100 to 60.0), first: Int = -30, basal: List<BasalEvent> = emptyList()) =
        judged(correction(first), correction(0), readings = readings, basal = basal).silence

    /** The corrections among [given], with all of it on board. */
    private fun judged(vararg given: BolusEvent, readings: List<CgmReading> = glucose(100 to 60.0), basal: List<BasalEvent> = emptyList()) =
        given.sortedBy { it.t }.let { stackedCorrections(it, readings, basal, it) }

    @Test
    fun twoCorrectionsWithinAnHourBeforeALowAreStacked() {
        assertEquals(listOf(null, Silence.DID_NOT_HAPPEN), listOf(-60, -61).map { stacked(first = it) })
        assertEquals(listOf(null, Silence.NO_LOW_FOLLOWED), listOf(70.0, 70.1).map { stacked(glucose(100 to it)) })
        assertEquals(listOf(null, Silence.NO_LOW_FOLLOWED), listOf(240, 245).map { stacked(glucose(it to 60.0)) })
        assertEquals(StackedCorrections(Silence.DID_NOT_HAPPEN), judged())
    }

    @Test
    fun theLastPairThatBroughtOnALowCounts() {
        val some = listOf(correction(-90), correction(-40), correction(0), correction(20, options = 3), correction(100))
        val low = glucose(50 to 60.0, 60 to 55.0, 65 to 55.0)
        assertEquals(StackedCorrections(null, some[1], some[2], CgmReading(at(60), 55.0), some[0]), judged(*some.toTypedArray(), readings = low))
        // The last of three in a short run chases a high still rising, so the low is put down to the two before it.
        val run = listOf(correction(-30), correction(0), correction(40))
        val rising = glucose(20 to 170.0, 40 to 220.0, 140 to 60.0)
        assertEquals(StackedCorrections(null, run[0], run[1], CgmReading(at(140), 60.0), run[0]), judged(*run.toTypedArray(), readings = rising))
        // Where none brought on a low, the last says why.
        assertEquals(StackedCorrections(Silence.DID_NOT_HAPPEN, run[1], run[2], start = run[0]), judged(*run.toTypedArray(), readings = rising.filter { it.bg!! > 70.0 }))
        assertEquals(StackedCorrections(Silence.NO_LOW_FOLLOWED, run[1], run[2], start = run[0]), judged(*run.toTypedArray(), readings = glucose()))
    }

    @Test
    fun aRunStartsAtItsOwnFirstCorrection() {
        val some = arrayOf(correction(-200), correction(-150), correction(-60), correction(0))
        assertEquals(some[2], judged(*some).start)
        assertEquals(some[2], judged(*some, readings = glucose()).start)
    }

    @Test
    fun aSecondCorrectionThatChasesAHighStillRisingIsNoMistake() {
        val low = 100 to 60.0
        assertEquals(Silence.DID_NOT_HAPPEN, stacked(sloping(0.6, 180.0, low)))
        // Also where a low before would explain it.
        assertEquals(Silence.DID_NOT_HAPPEN, stacked(sloping(0.6, 200.0, -60 to 70.0, low)))
        assertNull(stacked(sloping(0.6, 179.9, low)))
        assertNull(stacked(sloping(0.5, 200.0, low)))
        assertNull(stacked(sloping(0.6, 200.0, low).filter { it.t !in at(-15)..at(-5) }))
        assertNull(stacked(sloping(0.6, 200.0, low).filter { it.t !in at(-12)..at(12) }))
    }

    @Test
    fun aLowOrASuspendJustBeforeExplainsIt() {
        assertEquals(listOf(null, Silence.EXPLAINED), listOf(-95, -90).map { stacked(glucose(it to 70.0, 100 to 60.0)) })
        assertEquals(listOf(null, Silence.EXPLAINED), listOf(5, 0).map { stacked(basal = suspended(-10, it)) })
        assertEquals(listOf(null, Silence.EXPLAINED), listOf(-95, -90).map { stacked(basal = suspended(-120, it)) })
    }

    @Test
    fun insulinAtWorkIsAllThatWasGivenBeforeTheSecondCorrection() {
        // The second's own insulin does not count, however much it is.
        assertEquals(listOf(null, Silence.DID_NOT_HAPPEN), listOf(2.0, 0.1).map { judged(correction(-30, it), correction(0, 5.0)).silence })
        // A bolus that was cancelled, and given again two minutes later.
        assertEquals(Silence.DID_NOT_HAPPEN, judged(correction(-2, 0.0), correction(0, 5.0)).silence)
        // Nor is it one of a pair where there is other insulin. The one given is judged alone.
        val again = listOf(food(-90), correction(-2, 0.0), correction(0, 5.0))
        assertNull(judged(*again.toTypedArray()).first)
        val low = Low(CgmReading(at(100), 60.0), at(100), at(100))
        assertEquals(CorrectionOnBoard(null, again[2]), correctionOnBoard(low, glucose(100 to 60.0), emptyList(), again))
        // That of food does, but not when it came with the second or after.
        assertEquals(listOf(null, Silence.DID_NOT_HAPPEN, Silence.DID_NOT_HAPPEN), listOf(-90, 0, 10).map { judged(food(it), correction(-30, 0.1), correction(0, 5.0)).silence })
    }

    @Test
    fun ofTwoReasonsThatStackingIsNoMistakeTheFirstIsGiven() {
        fun small(vararg but: Pair<Int, Double?>) = judged(correction(-60, 0.1), correction(0, 0.4), readings = glucose(*but)).silence
        assertEquals(Silence.EXPLAINED, small(-90 to 70.0, 100 to 60.0))
        assertEquals(Silence.DID_NOT_HAPPEN, small())
    }

    @Test
    fun aCorrectionLandsOnInsulinAtWorkFromHalfAUnit() {
        assertEquals(listOf(null, Silence.DID_NOT_HAPPEN), listOf(0.55, 0.49).map { onBoard(food(-121, units = it), correction(-120)).silence })
        // Too little is said before what would explain it.
        assertEquals(Silence.DID_NOT_HAPPEN, onBoard(correction(-120), basal = suspended(-140, -130)).silence)
    }

    private fun low(minutes: Int = 0) = Low(CgmReading(at(minutes), 60.0), at(minutes), at(minutes))
    private fun onBoard(vararg boluses: BolusEvent, readings: List<CgmReading> = glucose(0 to 60.0), basal: List<BasalEvent> = emptyList()) =
        correctionOnBoard(low(), readings, basal, boluses.sortedBy { it.t })

    @Test
    fun aCorrectionOnInsulinAtWorkDroveTheLow() {
        val one = correction(-120)
        assertEquals(CorrectionOnBoard(null, one), onBoard(food(-150), one))
        assertEquals(CorrectionOnBoard(Silence.DID_NOT_HAPPEN, one), onBoard(one))
        // Its own insulin is not on board before it, nor is that of a bolus at the same time.
        assertEquals(CorrectionOnBoard(Silence.DID_NOT_HAPPEN, one), onBoard(food(-120), one))
        assertEquals(CorrectionOnBoard(null, correction(-300)), onBoard(food(-310), correction(-300)))
        assertEquals(CorrectionOnBoard(Silence.DID_NOT_HAPPEN), onBoard(food(-310), correction(-301)))
        assertEquals(correction(0), onBoard(food(-150), one, correction(0), correction(1)).correction)
    }

    @Test
    fun aCorrectionWithAnotherWithinAnHourIsNotJudgedHere() {
        for (other in listOf(-60, 60)) {
            assertEquals(listOf(Silence.DID_NOT_HAPPEN, null), listOf(0, 1).map { more ->
                val last = -30
                val far = if (other < 0) last + other - more else last + other + more
                onBoard(food(-50), correction(last), correction(far)).silence
            })
        }
    }

    @Test
    fun aCorrectionThatChasesARiseFromAnyGlucoseIsNoMistake() {
        fun judged(slope: Double, before: Double = 120.0) = correctionOnBoard(low(100), sloping(slope, 110.0, -60 to before, 100 to 60.0), emptyList(), listOf(food(-30), correction(0))).silence
        assertEquals(listOf(null, Silence.DID_NOT_HAPPEN), listOf(0.5, 0.6).map { judged(it) })
        assertEquals(listOf(Silence.EXPLAINED, Silence.DID_NOT_HAPPEN), listOf(0.5, 0.6).map { judged(it, 70.0) })
        assertEquals(Silence.EXPLAINED, onBoard(food(-150), correction(-120), readings = glucose(-200 to 70.0, 0 to 60.0)).silence)
        assertEquals(Silence.EXPLAINED, onBoard(food(-150), correction(-120), basal = suspended(-140, -130)).silence)
    }

    private fun undercount(peak: Double, meal: BolusEvent = food(0), more: List<BolusEvent> = emptyList(), peakAt: Int = 100, basal: List<BasalEvent> = emptyList()) =
        carbUndercount(Meal(listOf(meal)), glucose(peakAt to peak), basal, listOf(meal) + more, CorrectionFactors(emptyList()))

    @Test
    fun aHighThatTheCarbsDoNotExplainIsAnUndercount() {
        // From 120 at 50 mg/dL a unit and 10 g a unit: 200 is 16 g more than were counted, 220 is 20 g and 270 is 30 g.
        assertEquals(listOf(Silence.NOT_BY_ENOUGH, null), listOf(219.0, 220.0).map { undercount(it) })
        assertEquals(listOf(Silence.NOT_BY_ENOUGH, null), listOf(269.0, 270.0).map { undercount(it, food(0, 80.0, 8.0)) })
        assertEquals(listOf(Silence.DID_NOT_HAPPEN, null), listOf(199.0, 200.0).map { undercount(it, food(0, 20.0, 2.0)) })
    }

    @Test
    fun theHighIsUpToTheNextMealAndFiveHoursAtMost() {
        assertEquals(listOf(null, Silence.DID_NOT_HAPPEN), listOf(300, 305).map { undercount(300.0, peakAt = it) })
        assertEquals(listOf(null, Silence.DID_NOT_HAPPEN), listOf(100, 99).map { undercount(300.0, more = listOf(food(it))) })
        // More of the same meal does not end it.
        assertNull(undercount(300.0, more = listOf(food(30))))
        assertEquals(Silence.DID_NOT_HAPPEN, undercount(300.0, peakAt = 0))
        assertEquals(Silence.EXPLAINED, undercount(300.0, basal = suspended(-30, -20)))
        assertEquals(Silence.DID_NOT_HAPPEN, undercount(180.0, basal = suspended(-30, -20)))
    }

    @Test
    fun aMealWithoutSettingsInsulinOrReadingsIsNotJudged() {
        val meal = food(0)
        val without = listOf(meal.copy(correctionFactor = null), meal.copy(carbRatio = null), meal.copy(carbRatio = 0.0), meal.copy(units = null), meal.copy(units = 0.0))
        assertEquals(without.map { Silence.TOO_FEW_READINGS }, without.map { undercount(300.0, it) })
        fun judged(readings: List<CgmReading>) = carbUndercount(Meal(listOf(meal)), readings, emptyList(), listOf(meal), CorrectionFactors(emptyList()))
        assertEquals(Silence.TOO_FEW_READINGS, judged(glucose(100 to 300.0, from = 15)))
        assertEquals(Silence.TOO_FEW_READINGS, judged(glucose(to = 0)))
    }

    private fun suspend(basal: List<BasalEvent>, readings: List<CgmReading> = glucose(80 to 75.0), of: Int = 0, boluses: List<BolusEvent> = listOf(food(0))) =
        mealSuspend(Meal(listOf(food(of))), readings, basal, boluses)

    @Test
    fun aLongSuspendWithANearLowIsTooMuchInsulin() {
        assertEquals(listOf(Silence.DID_NOT_HAPPEN, null), listOf(70, 75).map { suspend(suspended(60, it)) })
        assertEquals(listOf(null, Silence.NO_LOW_FOLLOWED), listOf(75.0, 75.1).map { suspend(suspended(60, 80), glucose(80 to it)) })
        assertEquals(listOf(Silence.NO_LOW_FOLLOWED, null, null, Silence.NO_LOW_FOLLOWED), listOf(55, 60, 125, 130).map { suspend(suspended(60, 80), glucose(it to 60.0)) })
        assertEquals(Silence.TOO_FEW_READINGS, suspend(emptyList()))
    }

    @Test
    fun aSuspendBelongsToTheLastMealInTheTwoHoursBeforeIt() {
        assertEquals(listOf(Silence.TOO_FEW_READINGS, null, null, Silence.TOO_FEW_READINGS), listOf(-5, 0, 120, 125).map { suspend(suspended(it, it + 20), glucose(it + 10 to 60.0)) })
        val two = listOf(food(0), food(50))
        assertEquals(listOf(Silence.TOO_FEW_READINGS, null), listOf(0, 50).map { suspend(suspended(60, 80), of = it, boluses = two) })
        // A meal that was stopped has none, and leaves it to the one before.
        val stopped = listOf(food(0), food(50).copy(completion = "User Aborted"))
        assertEquals(listOf(null, Silence.TOO_FEW_READINGS), listOf(0, 50).map { suspend(suspended(60, 80), of = it, boluses = stopped) })
    }

    @Test
    fun ofTwoSuspendsTheOneWithALowCountsAndElseTheFirst() {
        assertNull(suspend(suspended(10, 15) + suspended(60, 80)))
        assertEquals(Silence.DID_NOT_HAPPEN, suspend(suspended(10, 15) + suspended(60, 80), glucose()))
        assertEquals(Silence.NO_LOW_FOLLOWED, suspend(suspended(10, 30) + suspended(60, 65), glucose()))
    }

    private fun overTreated(vararg but: Pair<Int, Double?>, boluses: List<BolusEvent> = emptyList(), to: Int = 100) =
        overTreatedLow(low(), glucose(0 to 60.0, *but, to = to), boluses).silence

    @Test
    fun aLowThatReboundsTo160WasOverTreated() {
        fun to(bg: Double) = overTreated(5 to 90.0, 10 to bg)
        assertEquals(listOf(Silence.DID_NOT_HAPPEN, Silence.NOT_BY_ENOUGH, Silence.NOT_BY_ENOUGH, null), listOf(139.9, 140.0, 159.9, 160.0).map(::to))
        assertEquals(Silence.TOO_FEW_READINGS, overTreated(to = 0))
    }

    @Test
    fun aMealAtTheLowExplainsItsReboundAndOneAfterEndsIt() {
        fun with(minutes: Int, carbs: Double) = overTreated(5 to 90.0, 10 to 200.0, boluses = listOf(food(minutes, carbs)))
        assertEquals(listOf(null, Silence.MEAL_AT_THE_LOW, Silence.MEAL_AT_THE_LOW), listOf(-11, -10, 0).map { with(it, 20.0) })
        assertEquals(listOf(null, Silence.DID_NOT_HAPPEN), listOf(19.9, 20.0).map { with(5, it) })
        assertNull(with(0, 19.9))
    }
}
