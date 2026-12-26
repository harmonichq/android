package com.harmonichq.analysis.evidence

import com.harmonichq.analysis.causes.Cause
import com.harmonichq.analysis.causes.CorrectionGiven
import com.harmonichq.analysis.causes.Driver
import com.harmonichq.analysis.causes.Episode
import com.harmonichq.analysis.causes.Happening
import com.harmonichq.analysis.causes.Judgement
import com.harmonichq.analysis.causes.MealEaten
import com.harmonichq.analysis.causes.WentHigh
import com.harmonichq.analysis.causes.WentLow
import com.harmonichq.analysis.estimates.Frequency
import com.harmonichq.analysis.insights.CountedOver
import com.harmonichq.analysis.insights.Habit
import com.harmonichq.analysis.insights.Insights
import com.harmonichq.analysis.insights.Pattern
import com.harmonichq.analysis.insights.PatternKind
import com.harmonichq.analysis.insights.Tally
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.Database
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.High
import com.harmonichq.analysis.rules.Low
import com.harmonichq.analysis.rules.Meal
import com.harmonichq.analysis.rules.Silence
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.minutes

/** Which times are drawn, from where, and beside which. That the figures are Python's is the comparison's to show. */
class EvidenceTest {
    private val first = WallTime.parse("2026-12-01 00:00:00")
    private fun at(day: Int, minute: Int = 0) = first + (day * 1440 + minute).minutes

    private val database = Database()

    /** Glucose at [bg] around noon of [day], every five minutes [from] so many minutes before or after. */
    private fun flat(day: Int, bg: Double, from: Int = -60, to: Int = 300) = (from..to step 5).forEach { reading(day, it, bg) }
    private fun reading(day: Int, minute: Int, bg: Double?) = database.add("cgm_readings", "t" to "${at(day, 720 + minute)}", "bg" to bg)
    private fun bolus(day: Int, minute: Int, units: Double, carbs: Double? = null, completion: String = "Completed") =
        database.add("bolus_events", "t" to "${at(day, 720 + minute)}", "insulin" to units, "carbs" to carbs, "correction_insulin" to units, "completion" to completion)

    private fun meal(day: Int) = MealEaten(Meal(listOf(BolusEvent(at(day, 720), units = 4.0, carbs = 40.0))))
    private fun low(day: Int, minute: Int = 0) = WentLow(at(day, 720 + minute).let { Low(CgmReading(it, 60.0), it, it) })

    private fun episode(what: Happening, cause: Cause? = null, judged: Judgement? = cause?.let { Judgement(it, null) }) =
        Episode(listOf(what), listOf(listOfNotNull(judged)), cause?.let { Driver(it, what, if (what is WentHigh) what.start else what.t) }, emptyList(), what.start, what.end, 0.0)

    private fun drawn(kind: PatternKind, episodes: List<Episode>, vararg habits: Cause) = Pattern(kind, Frequency(1, 1), habits.map { Habit(it, Frequency(3, 9), 0.5) }, null, emptyList())
        .let { evidence(History(database), Insights(emptyList(), listOf(it), emptyList(), episodes)) }

    /** The middle glucose, if it is the same all the way. */
    private fun List<Band>.level(): Double = map { it.median }.distinct().single()

    @Test
    fun aMealPatternIsDrawnBesideTheMealsThatItsHabitsWereNotCloseTo() {
        (0..2).forEach { flat(it, 200.0) }
        (3..5).forEach { flat(it, 150.0) }
        (6..8).forEach { flat(it, 100.0) }
        (9..11).forEach { flat(it, 100.0) }
        val episodes = (0..2).map { episode(meal(it), Cause.CARB_UNDERCOUNT) } +
            (3..5).map { episode(meal(it), judged = Judgement(Cause.CARB_UNDERCOUNT, Silence.NOT_BY_ENOUGH)) } +
            (6..8).map { episode(meal(it), judged = Judgement(Cause.CARB_UNDERCOUNT, Silence.DID_NOT_HAPPEN)) } +
            // Close to a cause that is no habit, so still a usual meal.
            (9..11).map { episode(meal(it), judged = Judgement(Cause.LATE_BOLUS, Silence.EARLIER_BOLUS)) }
        val drawn = drawn(PatternKind.HIGHS_AFTER_MEALS, episodes, Cause.CARB_UNDERCOUNT).getValue("pattern:highs_after_meals")
        assertEquals(Start.MEAL_BOLUS to -30..240, drawn.start to drawn.minutes)
        assertEquals((-30..240 step 5).toList(), drawn.own.map { it.minute })
        assertEquals(200.0 to 100.0, drawn.own.level() to drawn.usual.level())
        assertEquals("a pattern has its count elsewhere", null, drawn.tally)
        assertEquals("with only a carb ratio behind it", emptyMap<String, Evidence>(), drawn(PatternKind.HIGHS_AFTER_MEALS, episodes))
    }

    @Test
    fun everyFiveMinutesHasTheNearestReadingOfThreeOrMore() {
        fun bands() = drawn(PatternKind.HIGHS_AFTER_LOWS, (0..3).map { episode(low(it), Cause.OVER_TREATED_LOW) }, Cause.OVER_TREATED_LOW).getValue("pattern:highs_after_treating_lows").own
        (0..2).forEach { reading(it, 0, 60.0 + 10 * it) }
        assertEquals(listOf(Band(0, 65.0, 70.0, 75.0)), bands())
        // 21 is nearer to 20 than 18 is.
        (0..2).forEach { reading(it, 18, 90.0); reading(it, 21, 100.0) }
        (0..1).forEach { reading(it, 30, 100.0) }
        reading(2, 30, null)
        assertEquals(listOf(0 to 70.0, 20 to 100.0), bands().map { it.minute to it.median })
        // This one has nothing in the first ten minutes.
        flat(3, 300.0, from = 11, to = 60)
        assertEquals(listOf(0 to 70.0, 20 to 100.0), bands().map { it.minute to it.median })
    }

    @Test
    fun aLowAfterCorrectionsStartsAtTheCorrection() {
        for (day in 0..2) {
            flat(day, 200.0, 0, 55)
            flat(day, 80.0, 60)
            bolus(day, 60, 2.0)
        }
        val alone = (3..5).onEach { flat(it, 120.0); bolus(it, 0, 2.0) }
        val stacked = (6..8).onEach { flat(it, 250.0); bolus(it, 0, 2.0); bolus(it, 60, 2.0) }
        fun on(day: Int, low: WentLow = low(day, 150)) = episode(low, Cause.CORRECTION_ON_BOARD, Judgement(Cause.CORRECTION_ON_BOARD, null, correction = BolusEvent(at(day, 780))))
        // The low of the last is in the episode after the two corrections that brought it on.
        val second = episode(CorrectionGiven(BolusEvent(at(2, 780))), Cause.STACKED_CORRECTIONS, Judgement(Cause.STACKED_CORRECTIONS, null, nadir = low(2, 150).low.nadir))
        val episodes = listOf(on(0), on(1), second, episode(low(2, 150))) + (alone + stacked).map { episode(low(it)) }
        val drawn = drawn(PatternKind.LOWS_AFTER_CORRECTIONS, episodes, Cause.CORRECTION_ON_BOARD).getValue("pattern:lows_after_correcting_highs")
        assertEquals(Start.CORRECTION to 0..240, drawn.start to drawn.minutes)
        assertEquals("from the correction on", 80.0, drawn.own.level(), 0.0)
        assertEquals("beside corrections by themselves", 120.0, drawn.usual.level(), 0.0)
    }

    @Test
    fun aLowWithTwoCausesStartsAtTheStackedCorrection() {
        for (day in 0..2) {
            flat(day, 200.0, 0, 55)
            flat(day, 80.0, 60)
        }
        val episodes = (0..2).flatMap { day ->
            val low = low(day, 210)
            listOf(
                episode(low, Cause.CORRECTION_ON_BOARD, Judgement(Cause.CORRECTION_ON_BOARD, null, correction = BolusEvent(at(day, 750)))),
                episode(CorrectionGiven(BolusEvent(at(day, 780))), Cause.STACKED_CORRECTIONS, Judgement(Cause.STACKED_CORRECTIONS, null, nadir = low.low.nadir)),
            )
        }
        val drawn = drawn(PatternKind.LOWS_AFTER_CORRECTIONS, episodes, Cause.STACKED_CORRECTIONS, Cause.CORRECTION_ON_BOARD)
        assertEquals(80.0, drawn.getValue("pattern:lows_after_correcting_highs").own.level(), 0.0)
    }

    private fun List<Event>.told() = map { listOf(it.t, it.causes, it.carbs, it.from, it.to) }

    @Test
    fun behindAPatternIsEachMealItCountsAndALineForEachCause() {
        (0..3).forEach { flat(it, 120.0, to = 0); flat(it, 200.0 + it, from = 5); bolus(it, 0, 4.0, carbs = 40.0) }
        // The first is of both causes, two more of the first alone and one of the second.
        val causes = listOf(listOf(Cause.CARB_UNDERCOUNT, Cause.LATE_BOLUS), listOf(Cause.CARB_UNDERCOUNT), listOf(Cause.CARB_UNDERCOUNT), listOf(Cause.LATE_BOLUS))
        val episodes = causes.mapIndexed { day, found -> Episode(listOf(meal(day)), listOf(found.map { Judgement(it, null) }), Driver(found[0], meal(day), at(day, 720)), emptyList(), at(day, 720), at(day, 720), 0.0) }
        val pattern = Pattern(PatternKind.HIGHS_AFTER_MEALS, Frequency(4, 9), emptyList(), null, emptyList())
        val behind = behind(History(database), Insights(emptyList(), listOf(pattern), emptyList(), episodes)).getValue("pattern:highs_after_meals")
        assertEquals(causes.mapIndexed { day, found -> listOf(at(day, 720), found, 40.0, 120.0, 200.0 + day) }, behind.events.told().sortedBy { it[0] as WallTime })
        assertEquals("one with two causes is of both", listOf(Cause.CARB_UNDERCOUNT to 3, Cause.LATE_BOLUS to 2), behind.causes)
        assertEquals(201.0, behind.lines.getValue(Cause.CARB_UNDERCOUNT).single { it.minute == 60 }.median, 0.0)
        assertEquals("two are too few for a line", emptyList<Band>(), behind.lines.getValue(Cause.LATE_BOLUS))
    }

    @Test
    fun behindMissedMealsIsEachHighFromItsStartToItsHighest() {
        flat(0, 255.0, from = 0, to = 35)
        reading(0, 40, 281.0)
        val high = WentHigh(High(CgmReading(at(0, 760), 281.0), at(0, 720), at(0, 760)))
        val behind = behind(History(database), Insights(emptyList(), emptyList(), emptyList(), listOf(episode(high, Cause.MISSED_MEAL)))).getValue("habit:missed_meal")
        assertEquals(listOf(listOf(at(0, 720), listOf(Cause.MISSED_MEAL), null, 255.0, 281.0)), behind.events.told())
        assertEquals("Day tells of it at its highest", at(0, 760), behind.events.single().told)
    }

    @Test
    fun aMealIsFinishedByABolusAfterTheLastReading() {
        (0..1).forEach { flat(it, 140.0); bolus(it, 0, 4.0, carbs = 40.0) }
        flat(2, 140.0, to = 10)
        bolus(2, 0, 4.0, carbs = 40.0, completion = "Stopped")
        bolus(2, 15, 4.0, carbs = 40.0)
        val missed = episode(WentHigh(High(CgmReading(at(0, 720), 260.0), at(0, 720), at(0, 720))), Cause.MISSED_MEAL)
        val drawn = evidence(History(database), Insights(emptyList(), emptyList(), emptyList(), listOf(missed))).getValue("habit:missed_meal")
        assertEquals((-60..10 step 5).toList(), drawn.usual.map { it.minute })
    }

    @Test
    fun aMissedMealIsDrawnFromWhereItsHighStartsBesideTheMealsThereWasABolusFor() {
        (0..2).forEach { flat(it, 260.0) }
        (3..5).forEach { flat(it, 140.0); bolus(it, 0, 4.0, carbs = 40.0) }
        (6..8).forEach { flat(it, 180.0); bolus(it, 0, 4.0, carbs = 40.0, completion = "Stopped") }
        fun high(day: Int) = WentHigh(High(CgmReading(at(day, 760), 260.0), at(day, 720), at(day, 800)))
        val episodes = (0..2).map { episode(high(it), Cause.MISSED_MEAL) } + episode(high(3))
        val drawn = evidence(History(database), Insights(emptyList(), emptyList(), emptyList(), episodes)).getValue("habit:missed_meal")
        assertEquals(Start.MEAL to -60..300, drawn.start to drawn.minutes)
        assertEquals((-60..300 step 5).toList(), drawn.own.map { it.minute })
        assertEquals(260.0 to 140.0, drawn.own.level() to drawn.usual.level())
        assertEquals(Tally(Frequency(3, 4), CountedOver.HIGHS), drawn.tally)
        assertEquals(emptyMap<String, Evidence>(), evidence(History(database), Insights(emptyList(), emptyList(), emptyList(), listOf(episode(high(3))))))
    }
}
