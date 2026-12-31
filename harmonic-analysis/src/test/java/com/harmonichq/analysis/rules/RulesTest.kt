package com.harmonichq.analysis.rules

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CarbEntry
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.PromptResponse
import com.harmonichq.analysis.rows.WallTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.minutes

/** The edges of the rules, which a history seldom lands on. That they give Python's answers is the comparison's to show. */
class RulesTest {
    private val noon = WallTime.parse("2026-12-01 12:00:00")

    private fun at(minutes: Int) = noon + minutes.minutes
    private fun readings(vararg values: Pair<Int, Double?>) = values.map { (minutes, bg) -> CgmReading(at(minutes), bg) }
    private fun everyFive(vararg values: Int) = values.mapIndexed { i, bg -> CgmReading(at(i * 5), bg.toDouble()) }
    private fun carbs(minutes: Int, grams: Double?, source: String = "manual") = CarbEntry(1, at(minutes), grams, "unknown", source, null, at(minutes))
    private fun bolus(minutes: Int, units: Double?, carbs: Double? = null, number: Long = minutes.toLong(), completion: String? = "Completed") =
        BolusEvent(at(minutes), completion = completion, units = units, carbs = carbs, number = number)

    private fun falseLow(minutes: Int, detector: String = "low", answer: String = "false-low") = PromptResponse(1, detector, at(minutes), answer, null, at(minutes))
    private fun span(from: Int, to: Int) = Span(at(from), at(to))

    @Test
    fun insulinIsAllThereWhenGivenAndGoneAtTheEnd() {
        val curve = InsulinCurve.ACCOUNTING
        assertEquals(listOf(1.0, 1.0, 0.0, 0.0), listOf(-1.0, 0.0, 300.0, 301.0).map(curve::left))
        val onBoard = BolusOnBoard(listOf(bolus(0, 2.0), bolus(10, null), bolus(20, 0.0)), curve)
        assertEquals(listOf(0.0, 2.0, 0.0), listOf(-1, 0, 300).map { onBoard.at(at(it)) })
        assertEquals(0.0, BolusOnBoard(emptyList(), curve).at(noon), 0.0)
    }

    /** Forty percent at once and the rest over twelve minutes: five, five and two of them, each in the middle of its own (#324). */
    @Test
    fun anExtendedBolusCountsWhenItWasGiven() {
        val curve = InsulinCurve.ACCOUNTING
        val finished = bolus(0, 5.0).copy(requested = 5.0, options = 1, extended = 1, immediatePercent = 40, extendedMinutes = 12, ended = at(12))
        fun check(expected: List<Pair<Double, Double>>, bolus: BolusEvent, minute: Int = 60) {
            val units = expected.sumOf { (minutes, units) -> units * curve.left(minute - minutes) }
            assertEquals(units, BolusOnBoard(listOf(bolus), curve).at(at(minute)), 1e-12)
            assertEquals(listOf(bolus to units), BolusOnBoard(listOf(bolus), curve).byBolusAt(at(minute)).map { (of, left) -> of to left })
        }
        check(listOf(0.0 to 2.0, 2.5 to 1.25, 7.5 to 1.25, 11.0 to 0.5), finished)
        check(listOf(0.0 to 2.0), finished, minute = 2)
        // Stopped after half of its time, with half of the later part given; one that runs, up to where it is known, counts the same.
        check(listOf(0.0 to 2.0, 2.5 to 1.25, 5.5 to 0.25), finished.copy(completion = "User Aborted", units = 3.5, ended = at(6)))
        check(listOf(0.0 to 2.0, 2.5 to 1.25, 5.5 to 0.25), finished.copy(completion = null, units = 3.5, ended = at(6)))
        check(listOf(2.5 to 2.5, 7.5 to 2.5), finished.copy(immediatePercent = 0, ended = at(10)))
        // Stopped before the part at once was over.
        check(listOf(0.0 to 1.5), finished.copy(units = 1.5, ended = at(1)))
        // The later part is not known: what was given at once is.
        val incomplete = finished.copy(units = 2.0, extended = 0, ended = at(0))
        check(listOf(0.0 to 2.0), incomplete)
        assertEquals(listOf(false, true, false), listOf(finished, incomplete, bolus(0, 2.0)).map { it.incomplete })
    }

    @Test
    fun theBolusWithTheMostOnBoardIsFirstAndOfTwoAlikeTheLater() {
        val small = bolus(20, 1.0)
        val large = bolus(0, 5.0)
        assertEquals(listOf(large, small), BolusOnBoard(listOf(large, small), InsulinCurve.ACCOUNTING).byBolusAt(at(30)).map { it.first })
        val left = InsulinCurve.ACCOUNTING.left(30.0)
        val alike = BolusOnBoard(listOf(bolus(0, 1.0, number = 1), bolus(30, left, number = 2), bolus(30, left, number = 3)), InsulinCurve.ACCOUNTING)
        assertEquals(listOf(2L to left, 3L to left, 1L to left), alike.byBolusAt(at(30)).map { (bolus, units) -> bolus.number to units })
    }

    @Test
    fun allOfADoseActsOverALongEnoughTime() {
        val basal = listOf(BasalEvent(noon, "algorithmDelivery", 5.0, 1.2), BasalEvent(at(5), "algorithmDelivery", 5.0, null), BasalEvent(at(10), "algorithmDelivery", null, 1.0))
        assertEquals(listOf(Dose(noon, 0.1)), basalDoses(basal))
        val activity = InsulinActivity(listOf(Dose(at(10), 2.0), Dose(noon, 1.0), Dose(noon, 0.0)), InsulinCurve.ACCOUNTING)
        assertEquals(3.0, activity.units(at(-60), at(400)), 0.0)
        assertEquals(0.0, activity.units(at(-60), noon), 0.0)
        assertEquals(0.0, activity.units(at(310), at(600)), 0.0)
    }

    /** Thirty minutes are from the first bolus, never from the last. */
    @Test
    fun boluses30MinutesAfterTheFirstAreOneMeal() {
        val boluses = listOf(bolus(0, 3.0, 30.0), bolus(10, 1.0), bolus(12, 1.0, 9.9), bolus(30, 1.5, 10.0), bolus(31, 2.0, 20.0))
        val meals = meals(boluses)
        assertEquals(listOf(listOf(boluses[0], boluses[3]), listOf(boluses[4])), meals.map { it.boluses })
        assertEquals(listOf(40.0 to 4.5, 20.0 to 2.0), meals.map { it.carbs to it.units })
        assertEquals(meals[1], meals.nextAfter(noon))
        assertNull(meals.nextAfter(at(31)))
    }

    @Test
    fun theCarbsOfAStoppedBolusCountOnceAndItsInsulinAlways() {
        val stopped = bolus(0, 0.6, 40.0, completion = "User Aborted")
        val again = bolus(3, 4.0, 40.0)
        assertEquals(Triple(40.0, 4.6, true), meals(listOf(stopped, again)).single().run { Triple(carbs, units, completed) })
        assertEquals(Triple(40.0, 0.6, false), meals(listOf(stopped)).single().run { Triple(carbs, units, completed) })
        assertEquals(Triple(40.0, null, false), meals(listOf(stopped.copy(completion = "Completed", units = null))).single().run { Triple(carbs, units, completed) })
        assertEquals(false, meals(listOf(again.copy(completion = null))).single().completed)
    }

    @Test
    fun aMealsPeakIsTheFirstHighestUpToTheNextMeal() {
        val readings = readings(0 to 300.0, 5 to null, 10 to 180.0, 60 to 200.0, 65 to 200.0, 180 to 220.0, 181 to 250.0)
        assertEquals(readings[5], mealPeak(noon, null, readings))
        assertEquals(readings[5], mealPeak(noon, at(181), readings))
        assertEquals(readings[3], mealPeak(noon, at(65), readings))
        assertNull(mealPeak(noon, at(5), readings))
    }

    @Test
    fun aLowEndsAtAReadingAbove70OrAfter30MinutesWithNone() {
        val readings = readings(0 to 70.0, 5 to null, 30 to 60.0, 35 to 60.0, 66 to 65.0, 70 to 70.1, 75 to 69.0)
        assertEquals(
            listOf(Low(readings[2], noon, at(35)), Low(readings[4], at(66), at(66)), Low(readings[6], at(75), at(75))),
            lows(readings),
        )
        assertEquals(emptyList<Low>(), lows(emptyList()))
    }

    @Test
    fun aHighIsOf250OrMore() {
        val readings = readings(0 to 249.9, 5 to 250.0, 10 to 260.0, 15 to 260.0, 20 to 249.9, 25 to 250.0)
        assertEquals(listOf(High(readings[2], at(5), at(15)), High(readings[5], at(25), at(25))), highs(readings))
    }

    @Test
    fun glucoseIsTheNearestReadingsUnlessItIsTooFarOff() {
        val series = GlucoseSeries(readings(0 to 100.0, 10 to 120.0, 15 to null), 10.minutes)
        assertEquals(listOf(null, 100.0, 100.0, 120.0, 120.0, null), listOf(-11, -10, 5, 6, 20, 21).map { series.nearest(at(it)) })
    }

    @Test
    fun aSlopeNeedsThreeReadingsOverHalfTheTime() {
        val series = GlucoseSeries(readings(0 to 100.0, 5 to 110.0, 10 to 120.0, 40 to 100.0, 55 to 130.0), 10.minutes)
        assertEquals(2.0, series.slope(at(10), 20.minutes)!!, 1e-12)
        assertNull(series.slope(at(10), 21.minutes))
        assertNull(series.slope(at(55), 30.minutes))
    }

    @Test
    fun aReboundIsOverOnceGlucoseSettles() {
        val settled = everyFive(50, 80, 120, 190, 185, 150, 150, 152, 149, 150, 151, 150, 240)
        assertEquals(Rebound(settled[3], at(25)), reboundAfter(noon, settled))
        // A climb through the range is no rest.
        val climbing = everyFive(50, 80, 95, 110, 125, 140, 155, 170, 185)
        assertEquals(Rebound(climbing[8], at(40)), reboundAfter(noon, climbing))
        // Nor is one with a reading more than 20 from its level.
        val jumping = everyFive(50, 100, 100, 100, 130, 100, 100, 100)
        assertEquals(Rebound(jumping[4], at(35)), reboundAfter(noon, jumping))
    }

    /** Thirty minutes between 70 and 180, no steeper than 0.2 mg/dL a minute, and no reading more than 20 from the line. */
    @Test
    fun glucoseSettlesOnlyWhereItIsLevel() {
        fun ends(vararg rest: Double) = reboundAfter(noon, (listOf(50.0) + rest.toList()).mapIndexed { i, bg -> CgmReading(at(i * 5), bg) })!!.end
        val atOnce = at(5)
        val never = at(35)
        fun climb(by: Double) = DoubleArray(7) { 100 + it * by }
        fun spike(to: Double) = DoubleArray(7) { if (it == 3) to else 100.0 }
        assertEquals(listOf(atOnce, never), listOf(ends(*climb(0.95)), ends(*climb(1.05))))
        assertEquals(listOf(atOnce, never), listOf(ends(*climb(-0.95)), ends(*climb(-1.05))))
        assertEquals(listOf(atOnce, never), listOf(ends(*spike(123.3)), ends(*spike(123.4))))
        assertEquals(listOf(atOnce, never), listOf(ends(*DoubleArray(7) { 180.0 }), ends(*DoubleArray(7) { 180.1 })))
        assertEquals(atOnce, ends(*DoubleArray(7) { 70.0 }))
        assertEquals(at(30), ends(*DoubleArray(6) { 100.0 }))
    }

    @Test
    fun aReboundIsOverAtTheNextLowAGapOrTheNextMeal() {
        val again = everyFive(50, 60, 100, 69, 200)
        assertEquals(Rebound(again[2], at(15)), reboundAfter(noon, again))
        val gap = readings(0 to 50.0, 90 to 120.0, 181 to 200.0)
        assertEquals(Rebound(gap[1], at(90)), reboundAfter(noon, gap))
        assertEquals(Rebound(null, noon), reboundAfter(noon, readings(0 to 50.0, 91 to 120.0)))
        val far = readings(0 to 50.0, 60 to 200.0, 120 to 220.0, 180 to 240.0, 181 to 260.0)
        assertEquals(Rebound(far[3], at(180)), reboundAfter(noon, far))
        assertEquals(Rebound(far[1], at(70)), reboundAfter(noon, far, at(70)))
        assertEquals(Rebound(far[3], at(180)), reboundAfter(noon, far, at(181)))
        assertNull(reboundAfter(noon, far, at(30)))
    }

    @Test
    fun aFalseLowIsAllOfItFromItsFallToTheEndOfItsRebound() {
        val readings = everyFive(120, 121, 100, 96, 60, 50, 55, 130, 131, 130, 131, 130, 131, 130, 130)
        val low = FalseLow(at(35), span(5, 35))
        assertEquals(listOf(low), falseLows(readings, listOf(falseLow(35), falseLow(20, answer = "no"), falseLow(20, detector = "missed-meal"))))
        assertEquals(listOf(readings[0]) + readings.drop(8), readings.without(listOf(low)))
        assertEquals(readings, readings.without(emptyList()))
        // Fifteen minutes from a low reading is near enough, and no more.
        assertEquals(1, falseLows(readings, listOf(falseLow(5))).size)
        assertEquals(0, falseLows(readings, listOf(falseLow(4), falseLow(46))).size)
        assertEquals(emptyList<FalseLow>(), falseLows(emptyList(), listOf(falseLow(0))))
    }

    @Test
    fun theFallOfAFalseLowIsFollowedForTwoHoursAtMost() {
        val falling = (0..40).map { CgmReading(at(it * 5), 300.0 - it * 6) } // 70 at 191 minutes, and so low from 195
        assertEquals(at(195 - 120), falseLows(falling, listOf(falseLow(200))).single().span.start)
        val gap = readings(0 to 200.0, 31 to 60.0, 36 to 55.0)
        assertEquals(span(31, 36), falseLows(gap, listOf(falseLow(36))).single().span)
    }

    @Test
    fun falseLowsThatOverlapAreTakenOutOnce() {
        val readings = everyFive(1, 2, 3, 4, 5, 6, 7, 8)
        val overlapping = listOf(FalseLow(noon, span(5, 25)), FalseLow(noon, span(10, 15)), FalseLow(noon, span(25, 30)))
        assertEquals(listOf(readings[0], readings[7]), readings.without(overlapping))
    }

    @Test
    fun carbsLastByTheirAmountAndKind() {
        assertEquals(listOf(span(0, 90)), carbSpans(listOf(carbs(0, 20.0))))
        assertEquals(listOf(span(0, 120)), carbSpans(listOf(carbs(0, 20.0, "rise-prompt"))))
        assertEquals(listOf(span(0, 300)), carbSpans(listOf(carbs(0, null))))
        assertEquals(emptyList<Span>(), carbSpans(listOf(carbs(0, 0.0))))
        assertEquals(listOf(span(0, 180), span(181, 271)), carbSpans(listOf(carbs(0, 20.0), carbs(90, 20.0), carbs(181, 20.0))))
    }

    @Test
    fun carbsAreGoneOnceTakenUp() {
        assertEquals(listOf(at(45), at(75), null, null), listOf(carbs(0, 20.0), carbs(0, 20.0, "rise-prompt"), carbs(0, null), carbs(0, 0.0)).map { it.goneAt })
    }

    private val ten = WallTime.parse("2026-12-01 22:00:00")

    /** From 22:00 to 08:00, five minutes apart, all at 120 but for [changed], in minutes from 22:00. */
    private fun night(vararg changed: Pair<IntRange, Double?>) = (0..600 step 5).map { minutes ->
        CgmReading(ten + minutes.minutes, changed.firstOrNull { minutes in it.first }.let { if (it == null) 120.0 else it.second })
    }

    private fun rest(readings: List<CgmReading>, vararg meals: Int) =
        rests(readings, meals.map { bolus(0, 2.0, 5.0).copy(t = ten + it.minutes) }).filter { it.end > ten }.map { (it.start - ten).inWholeMinutes to (it.end - ten).inWholeMinutes }

    @Test
    fun aNightsRestIsItsLongestPartWithNoCarbs() {
        assertEquals(listOf(0L to 600L), rest(night()))
        assertEquals(listOf(0L to 600L), rest(night(), -60, 0, 600, 700))
        assertEquals(listOf(100L to 600L), rest(night(), 100))
        assertEquals(listOf(0L to 200L), rest(night(), 200, 400))
        assertEquals(listOf<Pair<Long, Long>>(), rest(night(), 179, 358, 537))
        assertEquals(emptyList<Span>(), rests(emptyList(), emptyList()))
        assertEquals(emptyList<Span>(), rests(emptyList(), listOf(bolus(0, 2.0, 20.0))))
    }

    @Test
    fun aRiseInTheFirstOrLastHourCutsTheRestToWhereItStarts() {
        assertEquals(listOf(10L to 600L), rest(night(40..600 to 150.0)))
        assertEquals(listOf(0L to 600L), rest(night(40..600 to 149.0)))
        assertEquals(listOf(0L to 570L), rest(night(600..600 to 150.0)))
        assertEquals(listOf(0L to 600L), rest(night(300..600 to 200.0)))
        // One that ends in a reading with no value is passed over.
        assertEquals(listOf(15L to 600L), rest(night(40..40 to null, 45..600 to 150.0)))
        // Under three hours are left.
        assertEquals(listOf<Pair<Long, Long>>(), rest(night(40..180 to 150.0), 185, 360, 540))
    }

    @Test
    fun aRestNeedsReadingsOverHalfOfIt() {
        fun cut(hidden: IntRange) = night().filterNot { (it.t - ten).inWholeMinutes in hidden }
        assertEquals(1, rest(cut(101..399)).size)
        assertEquals(0, rest(cut(101..401)).size)
        assertEquals(1, rest(night(0..600 to null)).size)
    }

    @Test
    fun aTimeIsToTheMicrosecondAndAHalfGoesToTheEvenOne() {
        assertEquals(listOf(0, 2, 2, 4), listOf(0.5, 1.5, 2.5, 3.5).map { wallMinutes(it / 60e6).inWholeMicroseconds.toInt() })
        assertEquals(61_800_000.microseconds, wallMinutes(1.03))
    }

    @Test
    fun aLowHeadedOffIsPutDownToTheLastBolusWithEnoughLeft() {
        val meal = bolus(0, 4.0, 40.0)
        val correction = bolus(30, 1.0)
        val fine = everyFive(100, 100, 100)
        fun of(entry: CarbEntry, vararg boluses: BolusEvent, readings: List<CgmReading> = fine) = treatedLows(listOf(entry), boluses.toList(), readings)
        assertEquals(listOf(correction to false), of(carbs(60, 15.0), meal, correction).map { it.bolus to it.fromMeal })
        assertEquals(listOf(meal to true), of(carbs(60, 15.0), meal, correction.copy(units = 0.3)).map { it.bolus to it.fromMeal })
        assertEquals(listOf(TreatedLow(carbs(300, null), null, 0.0)), of(carbs(300, null), meal))
        assertEquals(listOf(null), of(carbs(-1, 15.0), meal).map { it.bolus })
        assertEquals(listOf(null, 0.31), listOf(0.3, 0.31).map { units -> of(carbs(0, 15.0), bolus(0, units)).single().bolus?.units })
        // One that was read is a low treated, and one in answer to a question is not Connor's own.
        assertEquals(emptyList<TreatedLow>(), of(carbs(40, 15.0), meal, readings = readings(10 to 75.0)))
        assertEquals(listOf(0, 1), listOf(70, 71).map { of(carbs(40, 15.0), meal, readings = readings(it to 75.0)).size })
        assertEquals(1, of(carbs(41, 15.0), meal, readings = readings(10 to 75.0, 40 to 75.1, 45 to null)).size)
        assertEquals(emptyList<TreatedLow>(), of(carbs(60, 15.0, "low-prompt"), meal))
    }
}
