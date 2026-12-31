package com.harmonichq.analysis.carbratio

import com.harmonichq.analysis.estimates.Cause
import com.harmonichq.analysis.estimates.CausedLow
import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CarbEntry
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Profile
import com.harmonichq.analysis.rows.ProfileSegment
import com.harmonichq.analysis.rows.Snapshot
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.ratioBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** Which meals say something of the carb ratio, and what. [carbratioAnswers] is for holding them to Python's answers on a whole history. */
class CarbRatioTest {
    private val noon = WallTime.parse("2026-12-01 12:00:00")

    private fun at(minute: Int) = noon + minute.minutes

    private fun meal(minute: Int = 0, carbs: Double = 40.0, units: Double = 4.0) =
        BolusEvent(at(minute), completion = "Completed", units = units, carbs = carbs, bg = 120.0, carbRatio = 10.0)

    private fun correction(minute: Int, units: Double) = BolusEvent(at(minute), completion = "Completed", units = units)

    /** Glucose of 120, and [end] from [until] minutes on. */
    private fun glucose(end: Double, until: Int = 285) = (0..700 step 5).map { CgmReading(at(it), if (it < until) 120.0 else end) }

    private fun entry(minute: Int, grams: Double?, source: String = "manual") =
        CarbEntry(minute.toLong(), at(minute), grams, if (grams == null) "unknown" else "exact", source, null, at(minute))

    private fun runs(
        vararg boluses: BolusEvent, readings: List<CgmReading> = glucose(120.0), basal: List<BasalEvent> = emptyList(), entries: List<CarbEntry> = emptyList(),
        lows: List<CausedLow> = emptyList(), since: WallTime = noon - 30.days,
    ) = MealRuns(boluses.sortedBy { it.t }, readings, basal, entries, lows, CorrectionFactors(50.0), since).all()

    @Test
    fun aMealThatEndsWhereItStartedTookTheInsulinItWasGiven() {
        val run = runs(meal()).single()
        assertEquals(listOf(40.0, 4.0, 10.0, 0.0), listOf(run.carbs, run.insulin, run.ratio, run.changeUnits))
        assertTrue(run.measures)
    }

    @Test
    fun aRiseNeededMoreInsulinAndAFallLess() {
        assertEquals(listOf(170.0, 1.0, 5.0, 8.0), runs(meal(), readings = glucose(170.0)).single().let { listOf(it.endGlucose, it.changeUnits, it.insulin, it.ratio) })
        assertEquals(16.0, runs(meal(), readings = glucose(45.0)).single().ratio, 0.0)
    }

    @Test
    fun aFallPastAllTheInsulinSaysOnlyWhichWayTheRatioIsOff() {
        val run = runs(meal(units = 1.0).copy(bg = 200.0), readings = glucose(100.0)).single()
        assertEquals(0.1, run.insulin, 0.0)
        assertTrue(run.overshot)
        assertFalse(run.measures)
    }

    @Test
    fun withoutThreeReadingsAtTheEndTheInsulinIsAllThatWasGiven() {
        val run = runs(meal(), correction(60, 0.75), correction(315, 0.25), correction(316, 9.0), correction(0, 9.0), readings = glucose(170.0).filter { it.t < at(295) }).single()
        assertEquals(listOf(null, null, 5.0), listOf(run.endGlucose, run.changeUnits, run.insulin))
        assertEquals(170.0, runs(meal(), readings = glucose(170.0).filter { it.t < at(300) }).single().endGlucose!!, 0.0)
        assertEquals("with much on board, corrections are for something else", 4.0, runs(meal().copy(onBoard = 3.1), correction(60, 1.0), readings = emptyList()).single().insulin, 0.0)
        assertEquals(5.0, runs(meal().copy(onBoard = 3.0), correction(60, 1.0), readings = emptyList()).single().insulin, 0.0)
    }

    @Test
    fun whatControlIqGaveMoreOrLessThanTheProfileCounts() {
        fun insulin(type: String, rate: Double, start: Int = 0) =
            runs(meal(), basal = listOf(BasalEvent(at(start), type, minutes = 60.0, rate = rate, programmed = 1.0))).single().insulin
        assertEquals(5.0, insulin("algorithmDelivery", 2.0), 0.0)
        assertEquals("only what it gave since the meal", 4.5, insulin("algorithmDelivery", 2.0, start = -30), 0.0)
        assertEquals(3.0, insulin("algorithmDelivery (control-iq suspension)", 0.0), 0.0)
        assertEquals(3.0, insulin("profileDelivery", 0.0), 0.0)
        assertEquals("a temporary rate is not its own", 4.0, insulin("tempDelivery", 0.0), 0.0)
        assertEquals(4.0, insulin("profileDelivery", 2.0), 0.0)
    }

    @Test
    fun mealsWithinFiveAndAQuarterHoursAreOneRun() {
        val run = runs(meal(), meal(315, carbs = 20.0, units = 1.0)).single()
        assertEquals(listOf(at(0), at(315)), listOf(run.t, run.last))
        assertEquals(60.0, run.carbs, 0.0)
        assertEquals(2, runs(meal(), meal(316)).size)
        assertEquals("a snack or a taste of insulin is no meal", 1, runs(meal(), meal(200, carbs = 9.9), meal(250, units = 0.29)).single().boluses.size)
    }

    @Test
    fun aMealThatThePumpDidNotFinishIsLeftOut() {
        val stopped = meal().copy(completion = "User Aborted")
        assertEquals(emptyList<MealRun>(), runs(stopped))
        assertEquals("and so is the one that was given in its place", emptyList<MealRun>(), runs(stopped.copy(units = 0.1, carbs = 5.0), meal(5)))
        assertEquals(1, runs(stopped.copy(units = 0.1, carbs = 5.0), meal(6)).size)
        assertEquals(1, runs(stopped.copy(units = 0.09), meal(5)).size)
    }

    /** #324: the later part acts when it was given, and a meal whose later part is not known says nothing of the ratio. */
    @Test
    fun anExtendedMealTookAllItsInsulin() {
        val extended = meal().copy(requested = 4.0, options = 1, extended = 1, immediatePercent = 50, extendedMinutes = 120, ended = at(120))
        val run = runs(extended).single()
        assertEquals("it has all acted by the end but for a little of the last", 4.0, run.insulin, 0.1)
        assertTrue("${run.insulin}", run.insulin < runs(meal()).single().insulin)
        assertEquals(emptyList<MealRun>(), runs(extended.copy(units = 2.0, extended = 0, ended = at(0))))
    }

    private fun low(minute: Int, of: BolusEvent, cause: Cause = Cause.CARB_RATIO) = CausedLow(at(minute), 60.0, 2.0, cause, of, 2.0)

    /** Readings with a low at two hours, so that no carbs near it headed it off. */
    private val withLow = glucose(120.0).map { if (it.t == at(120)) it.copy(bg = 60.0) else it }

    @Test
    fun carbsThatTreatedALowFromTheMealAreTheMealsToo() {
        val meal = meal()
        fun run(entry: CarbEntry, low: CausedLow = low(120, meal), of: BolusEvent = meal, readings: List<CgmReading> = withLow) =
            runs(of, readings = readings, entries = listOf(entry), lows = listOf(low)).singleOrNull()
        assertEquals(listOf(50.0, 12.5), run(entry(130, 10.0))!!.let { listOf(it.carbs, it.ratio) })
        assertEquals(50.0, run(entry(150, 10.0))!!.carbs, 0.0)
        // Otherwise nothing accounts for them, and what the meal ended at is not down to the meal.
        assertNull("too far from the low", run(entry(151, 10.0), readings = withLow.map { if (it.t == at(160)) it.copy(bg = 74.0) else it }))
        assertNull("the low is not down to the ratio", run(entry(130, 10.0), low(120, meal, Cause.CORRECTION_FACTOR)))
        assertNull("carbs that a rise asked about", run(entry(130, 10.0, "rise-prompt")))
        assertNull("the amount is not known", run(entry(130, null)))
        assertNull("the meal started high", run(entry(130, 10.0), of = meal.copy(bg = 181.0)))
        assertNull("they brought a high of their own", run(entry(130, 10.0), readings = withLow.map { if (it.t == at(200)) it.copy(bg = 180.0) else it }))
        assertEquals("a high before them is the meal's", 50.0, run(entry(130, 10.0), readings = withLow.map { if (it.t == at(60)) it.copy(bg = 180.0) else it })!!.carbs, 0.0)
        assertNull("without an end they cannot be weighed", run(entry(130, 10.0), readings = withLow.filter { it.t < at(285) }))
    }

    @Test
    fun carbsThatHeadedALowOffAreTheMealsWhateverGlucoseDidAfter() {
        val rebound = glucose(120.0).map { if (it.t == at(200)) it.copy(bg = 220.0) else it }
        val run = runs(meal(), readings = rebound, entries = listOf(entry(100, 10.0))).single()
        assertEquals(50.0, run.carbs, 0.0)
        assertEquals(listOf(listOf(at(100))), run.rescues.map { of -> of.map { it.t } })
    }

    @Test
    fun aRunSoonAfterAnotherMealOrAtTheStartOfTheHistoryDoesNotMeasure() {
        assertFalse(runs(meal(-60, carbs = 9.0), meal()).single().measures)
        assertTrue("a correction is no meal", runs(correction(-60, 4.0), meal()).single().measures)
        assertTrue(runs(meal(), since = at(-300)).single().measures)
        assertFalse(runs(meal(), since = at(-299)).single().measures)
    }

    @Test
    fun runsWithAKnownEndGoBeforeTheRest() {
        val (known, unknown) = runs(meal(), meal(600), readings = glucose(120.0).filter { it.t < at(600) })
        assertEquals(listOf(known), best(listOf(known, unknown)))
        assertEquals(listOf(unknown), best(listOf(unknown)))
    }

    private fun settings(day: Int, vararg ratios: Pair<Int, Double>) =
        Snapshot(noon + day.days, 0, listOf(Profile(0, ratios.map { (start, ratio) -> ProfileSegment(start, 0.8, 50, ratio, 110) })), emptyList())

    private fun counted(runs: List<MealRun>, vararg snapshots: Snapshot) =
        countedRuns(runs, ratioBlocks(snapshots.last().schedule(Parameter.CARB_RATIO)), snapshots.toList())

    @Test
    fun aRunCountsWhereItsRatioIsTheOneSetNow() {
        val run = runs(meal())
        assertEquals(mapOf(0 to 1.0), counted(run, settings(-9, 0 to 10.0)).single().shares)
        assertTrue(counted(run, settings(-9, 0 to 10.0)).single().whole(0))
        assertEquals("the bolus had another", 0, counted(run, settings(-9, 0 to 11.0)).size)
        assertEquals("it was set later", 0, counted(run, settings(1, 0 to 10.0)).size)
        assertEquals("set to another since, and back", 1, counted(run, settings(-9, 0 to 10.0), settings(1, 0 to 10.0, 1200 to 9.0), settings(2, 0 to 10.0)).size)
        assertEquals("a run that says only which way", 0, counted(runs(meal(units = 1.0).copy(bg = 200.0)), settings(-9, 0 to 10.0)).size)
    }

    @Test
    fun aRunOverTwoBlocksIsSharedByItsCarbs() {
        // 12:00 and 16:00, with the carbs for the first one's low.
        val first = meal()
        val run = runs(first, meal(240, carbs = 50.0, units = 5.0).copy(carbRatio = 8.0), readings = glucose(120.0, until = 0).map { if (it.t == at(120)) it.copy(bg = 60.0) else it },
            entries = listOf(entry(130, 10.0)), lows = listOf(low(120, first)))
        val counted = counted(run, settings(-9, 0 to 10.0, 900 to 8.0)).single()
        assertEquals(mapOf(0 to 0.5, 900 to 0.5), counted.shares)
        assertFalse(counted.whole(0))
        assertEquals("the second had another ratio than its block's", 0, counted(run, settings(-9, 0 to 10.0, 900 to 9.0)).size)
    }
}
