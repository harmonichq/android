package com.harmonichq.analysis.insights

import com.harmonichq.analysis.basal.BasalHalfHour
import com.harmonichq.analysis.basal.SteadyNight
import com.harmonichq.analysis.carbratio.BlockRatio
import com.harmonichq.analysis.carbratio.CountedRun
import com.harmonichq.analysis.carbratio.MealRun
import com.harmonichq.analysis.causes.Cause
import com.harmonichq.analysis.causes.CorrectionGiven
import com.harmonichq.analysis.causes.Driver
import com.harmonichq.analysis.causes.Episode
import com.harmonichq.analysis.causes.Happening
import com.harmonichq.analysis.causes.Judgement
import com.harmonichq.analysis.causes.MealEaten
import com.harmonichq.analysis.causes.Rebounded
import com.harmonichq.analysis.causes.WentHigh
import com.harmonichq.analysis.causes.WentLow
import com.harmonichq.analysis.estimates.BasalStep
import com.harmonichq.analysis.estimates.CausedLow
import com.harmonichq.analysis.estimates.Estimate
import com.harmonichq.analysis.estimates.Verdict
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.RatioBlock
import com.harmonichq.analysis.rows.Snooze
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.High
import com.harmonichq.analysis.rules.Low
import com.harmonichq.analysis.rules.Meal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.minutes

/** Which patterns there are, what is suggested, and when a snoozed one comes back. That the figures are Python's is the comparison's to show. */
class InsightsTest {
    private val first = WallTime.parse("2026-12-01 00:00:00")
    private fun at(day: Int, minute: Int = 0) = first + (day * 1440 + minute).minutes

    private fun meal(day: Int) = MealEaten(Meal(listOf(BolusEvent(at(day), units = 4.0, carbs = 40.0))))
    private fun lowAt(day: Int, minute: Int = 0) = Low(CgmReading(at(day, minute), 60.0), at(day, minute - 5), at(day, minute + 5))
    private fun low(day: Int, minute: Int = 0) = WentLow(lowAt(day, minute))
    private fun high(day: Int) = WentHigh(High(CgmReading(at(day), 260.0), at(day), at(day)))

    /** An episode that [what] is in, driven by it where there is a [cause]. */
    private fun episode(what: Happening, cause: Cause? = null, severity: Double = 0.0, judged: Judgement? = cause?.let { Judgement(it, null) }) =
        Episode(listOf(what), listOf(listOfNotNull(judged)), cause?.let { Driver(it, what, what.t) }, emptyList(), what.start, what.end, severity)

    /** Meals on [of] days, with [cause] at the first [times]. */
    private fun meals(of: Int, times: Int = 0, cause: Cause = Cause.CARB_UNDERCOUNT, severity: Double = 3000.0) =
        (0 until of).map { if (it < times) episode(meal(it), cause, severity) else episode(meal(it)) }

    private fun half(index: Int, set: Double, to: Double, nights: Int = 12, took: Double = to, verdict: Verdict = if (to > set) Verdict.RAISE else Verdict.LOWER, recur: Boolean = false) =
        BasalHalfHour(index, set, Estimate(took, took, took, nights), BasalStep(to, verdict), (0 until nights).map { SteadyNight(first.day + it, took, null, null) }, emptyList(), recur)

    /** A block whose runs measured [measured] grams for a unit, where [set] is on the pump. */
    private fun block(start: Int, end: Int, set: Double, measured: Double, carbs: Double = 9000.0, enough: Boolean = true, lowDays: Int = 0, segments: List<Int> = listOf(start)): BlockRatio {
        val run = MealRun(listOf(BolusEvent(at(0))), emptyList(), 40.0, 40.0 / measured, measured, null, null, null, overshot = false, apart = true)
        val lows = (0 until lowDays).map { CausedLow(at(it), 60.0, 1.0, com.harmonichq.analysis.estimates.Cause.CARB_RATIO, null, null) }
        return BlockRatio(RatioBlock(start, end, set, segments), List(10) { CountedRun(run, mapOf(start to 1.0)) }, Estimate(measured, measured, measured, 10), null, enough, carbs, lows, emptyList(), 0.0)
    }

    private fun told(
        episodes: List<Episode> = emptyList(), day: List<BasalHalfHour> = emptyList(), blocks: List<BlockRatio> = emptyList(), snoozes: List<Snooze> = emptyList(), counted: List<Episode> = episodes, waiting: Set<Parameter> = emptySet(),
    ) = insights(episodes, counted, day, blocks, 50.0, snoozes, waiting)

    private fun Insights.of(subject: String) = suggestions.single { it.subject == subject }

    @Test
    fun aHabitCountsAtTheLowEndOfItsRate() {
        fun one(times: Int, of: Int, severity: Double) = habits(meals(of, times, severity = severity)).single().let { Triple(it.priority, it.seriousness, it.footing) }
        assertEquals(Triple(16, Seriousness.INFO, Footing.UNSURE), one(2, 10, 1000.0))
        assertEquals(Triple(23, Seriousness.LOW, Footing.SURE), one(2, 10, 3000.0))
        assertEquals(Triple(42, Seriousness.MEDIUM, Footing.SURE), one(10, 20, 2000.0))
        assertEquals(Triple(76, Seriousness.HIGH, Footing.SURE), one(8, 10, 9000.0))
        assertEquals("four of them did much harm", Triple(15, Seriousness.INFO, Footing.HARMFUL), one(4, 60, 3000.0))
        assertEquals("not enough harm", Footing.UNSURE, one(4, 100, 1500.0).third)
        assertEquals("three are too few", Footing.UNSURE, one(3, 100, 3000.0).third)
        assertEquals("two meals are too few to go by", Triple(72, Seriousness.HIGH, Footing.UNSURE), one(2, 2, 9000.0))
    }

    @Test
    fun onceIsNoHabitButForALowTreatedWithTooMuch() {
        assertEquals(emptyList<Habit>(), habits(meals(10, 1)))
        assertEquals(listOf(Cause.OVER_TREATED_LOW), habits(listOf(episode(low(0), Cause.OVER_TREATED_LOW, 1.0))).map { it.cause })
    }

    @Test
    fun habitsGoByAllTheHarmDoneAndThoseThatAreUnsureLast() {
        val late = meals(10, 3, Cause.LATE_BOLUS, 2000.0)
        val much = (20..21).map { episode(meal(it), Cause.CARB_UNDERCOUNT, 4000.0) }
        val unsure = (0..1).map { episode(high(it), Cause.MISSED_MEAL, 9000.0) }
        assertEquals(listOf(Cause.CARB_UNDERCOUNT, Cause.LATE_BOLUS, Cause.MISSED_MEAL), habits(unsure + late + much).map { it.cause })
    }

    @Test
    fun correctionsAreCountedInPairs() {
        fun pairs(corrections: Int) = count((0 until corrections).map { episode(CorrectionGiven(BolusEvent(at(it)))) }, CountedOver.PAIRS_OF_CORRECTIONS)
        assertEquals(listOf(0, 0, 1, 2), (0..3).map(::pairs))
    }

    @Test
    fun aBasalChangeIsWorthWhatItMoves() {
        fun four(change: Double, nights: Int = 12) = (0..3).map { half(it, 1.0, 1.0 + change, nights) }
        // A tenth of a unit an hour for two hours, on 12 of 30 nights.
        assertEquals(24, basalPriority(four(0.1), 50.0))
        assertEquals("the same is more of a smaller day", 34, basalPriority(four(0.1), 25.0))
        assertEquals("each unit past 0.7 adds less", listOf(45, 53), listOf(0.35, 1.0).map { basalPriority(four(it), 50.0) })
        assertEquals("on 40 of 40 nights", 44, basalPriority(four(0.1, 40), 50.0))
        assertEquals(0, basalPriority(listOf(half(0, 1.0, 1.0, verdict = Verdict.NO_CHANGE)), 50.0))
        // The nights that took less than is set do not speak for more.
        assertEquals(0, basalPriority(listOf(half(0, 1.0, 1.1, took = 0.9)), 50.0))
    }

    @Test
    fun aDayIsTheMedianOfFiveOrMore() {
        fun of(days: Int) = dailyInsulin(emptyList(), (0 until days).map { BolusEvent(at(it), completion = "Completed", units = 20.0 + it) })
        assertEquals(listOf(50.0, 22.0), listOf(4, 5).map(::of))
        assertEquals(50.0, dailyInsulin(emptyList<BasalEvent>(), emptyList()), 0.0)
    }

    @Test
    fun aPatternAsksForWhatStandsHighest() {
        val episodes = meals(20, 10, severity = 2000.0)
        val alone = told(episodes).patterns.single()
        assertEquals(listOf("habit:carb_undercount", 42, true, false), listOf(alone.action, alone.priority, alone.isOneHabit, alone.wide))
        // 100 g a day at 8 g a unit in place of 10 is far more insulin.
        val both = told(episodes, blocks = listOf(block(0, 0, 10.0, 6.0))).patterns.single()
        assertEquals(listOf("carb_ratio", false, null), listOf(both.action, both.isOneHabit, both.seriousness))
        assertTrue(both.priority!! > 42)
        // More grams for a unit are no answer to a high, though the ratio is still behind the pattern.
        val other = told(episodes, blocks = listOf(block(0, 0, 10.0, 14.0))).patterns.single()
        assertEquals(listOf("habit:carb_undercount", false), listOf(other.action, other.isOneHabit))
        assertEquals(both.fingerprint, other.fingerprint)
        assertNotEquals(both.fingerprint, alone.fingerprint)
    }

    @Test
    fun ofTwoAsHighTheFirstIsAskedFor() {
        val two = listOf(Cause.LATE_BOLUS, Cause.CARB_UNDERCOUNT).flatMapIndexed { i, cause -> (0..4).map { episode(meal(i * 5 + it), cause, 2000.0) } }
        assertEquals("habit:carb_undercount", told(two).patterns.single().action)
    }

    @Test
    fun aPatternNeedsNoHabit() {
        val one = told(meals(10, 1))
        assertEquals(listOf(1, 10, null, null), one.patterns.single().let { listOf(it.seen.times, it.seen.of, it.action, it.priority) })
        assertEquals(listOf(0, false), one.of("pattern:highs_after_meals").let { listOf(it.priority, it.asks) })
        // It is there with no count of its own, and what brought it on under it.
        assertEquals(listOf("pattern:highs_after_meals" to null, "finding:carb_undercount" to 1), one.findings.map { it.id to it.tally?.seen?.times })
    }

    @Test
    fun aLowIsCountedOnceForAPattern() {
        val on = lowAt(3)
        val stacked = CorrectionGiven(BolusEvent(at(3, -90)))
        val episodes = listOf(
            episode(stacked, Cause.STACKED_CORRECTIONS, judged = Judgement(Cause.STACKED_CORRECTIONS, null, nadir = CgmReading(on.end, 65.0))),
            episode(WentLow(on), Cause.CORRECTION_ON_BOARD), episode(low(4)),
        )
        assertEquals(1 to 2, told(counted = episodes).patterns.single().seen.let { it.times to it.of })
        // A rebound told apart is its low's.
        val apart = listOf(episode(WentLow(on, reboundApart = true)), episode(Rebounded(on, CgmReading(at(3, 60), 200.0), at(3, 10), at(3, 90)), Cause.OVER_TREATED_LOW))
        assertEquals(1 to 1, told(counted = apart).patterns.single().seen.let { it.times to it.of })
    }

    @Test
    fun whatIsCountedHasEachOfItsCausesAndIsAsManyAsTheCount() {
        // Both causes were found for the first meal, and one drove its episode.
        val both = Episode(listOf(meal(0)), listOf(listOf(Judgement(Cause.CARB_UNDERCOUNT, null), Judgement(Cause.LATE_BOLUS, null))), Driver(Cause.CARB_UNDERCOUNT, meal(0), at(0)), emptyList(), at(0), at(0), 0.0)
        val episodes = listOf(both, episode(meal(1), Cause.LATE_BOLUS), episode(meal(2)))
        val counted = broughtOn(episodes, PatternKind.HIGHS_AFTER_MEALS)
        assertEquals(listOf(at(0) to listOf(Cause.CARB_UNDERCOUNT, Cause.LATE_BOLUS), at(1) to listOf(Cause.LATE_BOLUS)), counted.map { it.t to it.causes })
        assertEquals(counted.size, told(counted = episodes).patterns.single().seen.times)
    }

    @Test
    fun aLowOfTwoCausesIsOneAndStartsAtItsCorrection() {
        val low = low(3)
        val stacked = CorrectionGiven(BolusEvent(at(3, -90)))
        val episodes = listOf(
            episode(stacked, Cause.STACKED_CORRECTIONS, judged = Judgement(Cause.STACKED_CORRECTIONS, null, nadir = low.low.nadir)),
            episode(low, Cause.CORRECTION_ON_BOARD, judged = Judgement(Cause.CORRECTION_ON_BOARD, null, correction = BolusEvent(at(3, -30)))),
        )
        val one = broughtOn(episodes, PatternKind.LOWS_AFTER_CORRECTIONS).single()
        assertEquals(listOf(at(3), at(3, -90), at(3)), listOf(one.t, one.start, one.told))
        assertEquals(listOf(Cause.STACKED_CORRECTIONS, Cause.CORRECTION_ON_BOARD), one.causes)
        // Day tells of a rebound told apart where glucose was highest.
        val apart = listOf(episode(Rebounded(low.low, CgmReading(at(3, 60), 200.0), at(3, 10), at(3, 90)), Cause.OVER_TREATED_LOW))
        assertEquals(at(3) to at(3, 60), broughtOn(apart, PatternKind.HIGHS_AFTER_LOWS).single().let { it.t to it.told })
    }

    @Test
    fun aHabitInNoPatternAsksFrom30() {
        fun asks(severity: Double) = told((0..9).map { episode(high(it), Cause.MISSED_MEAL.takeIf { _ -> it < 5 }, severity) })
        val much = asks(2000.0)
        assertEquals(listOf(39, true), much.of("habit:missed_meal").let { listOf(it.priority, it.asks) })
        assertEquals(listOf("finding:missed_meal"), much.findings.map { it.id })
        val little = asks(600.0)
        assertEquals(false, little.of("habit:missed_meal").asks)
        assertEquals("and is then not told of", emptyList<Finding>(), little.findings)
    }

    @Test
    fun aSettingIsToldOfWhereThereIsSomethingToSay() {
        fun basal(verdict: Verdict, nights: Int = 3) = told(day = listOf(half(0, 1.0, 1.0, nights, verdict = verdict))).suggestions.map { it.asks }
        assertEquals(listOf(false), basal(Verdict.INSUFFICIENT))
        assertEquals(List(3) { emptyList<Boolean>() }, listOf(basal(Verdict.INSUFFICIENT, 0), basal(Verdict.NO_CHANGE), basal(Verdict.NO_DATA)))
        fun ratio(measured: Double, carbs: Double, enough: Boolean) = told(blocks = listOf(block(0, 0, 10.0, measured, carbs, enough))).suggestions.map { it.asks }
        assertEquals(listOf(listOf(false), emptyList(), emptyList(), listOf(true)), listOf(ratio(10.0, 40.0, false), ratio(6.0, 0.0, false), ratio(10.0, 40.0, true), ratio(6.0, 40.0, true)))
    }

    @Test
    fun aChangeIsSavedAsThePumpTakesIt() {
        val day = listOf(half(0, 1.0, 1.10004), half(1, 1.0, 1.1), half(2, 1.0, 1.2), half(4, 1.0, 1.2))
        val basal = told(day = day)
        @Suppress("UNCHECKED_CAST") val action = basal.of("setting:basal_rate").state.getValue("action") as List<Map<String, Any?>>
        assertEquals("the same rate next to it is one change", listOf(listOf(0, 60, 1.1), listOf(60, 90, 1.2), listOf(120, 150, 1.2)), action.map { listOf(it["start_min"], it["end_min"], it["recommended"]) })
        assertEquals("a finding goes by which way only", listOf("Basal 00:00 to 01:30 · raise", "Basal 02:00 · raise"), basal.findings.map { it.title })
        assertEquals(listOf(0, 30, 60), basal.findings[0].starts)
    }

    @Test
    fun theTokenChangesWithAnythingSaid() {
        fun token(blocks: List<BlockRatio>) = told(blocks = blocks).of("setting:carb_ratio").token
        val tokens = listOf(
            block(0, 720, 10.0, 6.0), block(0, 720, 11.0, 6.0), block(0, 690, 10.0, 6.0), block(0, 720, 10.0, 6.0, lowDays = 3), block(0, 720, 10.0, 6.0, segments = listOf(0, 360)),
        ).map { token(listOf(it)) }
        assertEquals(tokens, tokens.distinct())
        assertEquals("not with how much it is worth", tokens[0], token(listOf(block(0, 720, 10.0, 6.0, carbs = 100.0))))
    }

    private fun snooze(one: Suggestion, version: String = "383:1") = listOf(Snooze(one.subject, "2026-12-20 10:00:00", version, json(one.state, compact = false)))

    private fun held(subject: String, then: (List<Snooze>) -> Insights, now: (List<Snooze>) -> Insights, version: String = "383:1") = now(snooze(then(emptyList()).of(subject), version)).of(subject).snoozed

    @Test
    fun aSnoozedSettingIsBackWithAnotherChange() {
        fun of(vararg day: BasalHalfHour): (List<Snooze>) -> Insights = { told(day = day.asList(), snoozes = it) }
        val then = of(half(0, 1.0, 1.1), half(1, 1.0, 1.1), half(3, 1.0, 0.9))
        fun back(now: (List<Snooze>) -> Insights) = !held("setting:basal_rate", then, now)
        assertFalse(back(then))
        assertFalse("less of the same", back(of(half(1, 1.0, 1.1))))
        assertFalse("from another rate to the same", back(of(half(0, 1.05, 1.1))))
        assertFalse("nothing to change", back(of(half(0, 1.0, 1.0, verdict = Verdict.INSUFFICIENT))))
        assertTrue("a time that had none", back(of(half(2, 1.0, 1.1))))
        assertTrue("another rate", back(of(half(0, 1.0, 1.2))))
        assertTrue("the other way", back(of(half(3, 0.8, 0.9))))
        assertTrue("past the time it had", back(of(half(1, 1.0, 1.1), half(2, 1.0, 1.1))))
        assertTrue("lows that recur now", back(of(half(0, 1.0, 1.1, recur = true))))
        val low = of(half(0, 1.0, 0.9, recur = true), half(1, 1.0, 0.9))
        assertTrue(held("setting:basal_rate", low, of(half(0, 1.0, 0.9, recur = true))))
        assertFalse("at another time", held("setting:basal_rate", low, of(half(1, 1.0, 0.9, recur = true))))
        assertTrue("one of older rules stays", held("setting:basal_rate", then, of(half(0, 1.0, 1.2)), version = "382:1"))
    }

    @Test
    fun aSnoozedChangePastMidnightComesStraightBack() {
        fun of(start: Int, end: Int): (List<Snooze>) -> Insights = { told(blocks = listOf(block(start, end, 10.0, 6.0)), snoozes = it) }
        assertTrue(held("setting:carb_ratio", of(0, 720), of(0, 720)))
        assertFalse(held("setting:carb_ratio", of(1200, 300), of(1200, 300)))
        // So does one that is all of the day but not from midnight.
        assertFalse(held("setting:carb_ratio", of(360, 360), of(360, 360)))
    }

    @Test
    fun aSnoozedPatternOrHabitIsBackWhenItIsMoreSerious() {
        fun of(times: Int, cause: Cause = Cause.CARB_UNDERCOUNT, severity: Double = 2000.0, blocks: List<BlockRatio> = emptyList()): (List<Snooze>) -> Insights =
            { told(meals(10, times, cause, severity), blocks = blocks, snoozes = it) }
        fun back(then: (List<Snooze>) -> Insights, now: (List<Snooze>) -> Insights) = !held("pattern:highs_after_meals", then, now)
        assertFalse(back(of(5), of(5)))
        assertFalse("less serious", back(of(8, severity = 9000.0), of(5)))
        assertTrue("more serious", back(of(5), of(8, severity = 9000.0)))
        assertTrue("another habit", back(of(5), of(5, Cause.LATE_BOLUS)))
        assertTrue("a habit where there was none", back(of(1), of(5)))
        assertTrue("no habit where there was one", back(of(5), of(1)))
        val (change, none) = listOf(6.0, 10.0).map { of(1, blocks = listOf(block(0, 0, 10.0, it))) }
        assertFalse("nothing to do where there was a change", back(change, none))
        assertTrue(back(none, change))
        assertTrue("something else behind it", back(of(5), of(5, blocks = listOf(block(0, 0, 10.0, 10.0)))))

        fun missed(times: Int, severity: Double): (List<Snooze>) -> Insights = { told((0..9).map { day -> episode(high(day), Cause.MISSED_MEAL.takeIf { day < times }, severity) }, snoozes = it) }
        assertTrue(held("habit:missed_meal", missed(5, 2000.0), missed(5, 2000.0)))
        assertFalse(held("habit:missed_meal", missed(5, 2000.0), missed(8, 9000.0)))
        assertTrue("it asks for nothing now", held("habit:missed_meal", missed(5, 2000.0), missed(5, 100.0)))
    }

    @Test
    fun aSettingThatWaitsForThePumpOrIsSnoozedIsNotUp() {
        val (day, blocks) = listOf(half(0, 1.0, 1.1)) to listOf(block(0, 0, 10.0, 6.0))
        fun up(snoozes: List<Snooze> = emptyList(), waiting: Set<Parameter> = emptySet()) =
            told(day = day, blocks = blocks, snoozes = snoozes, waiting = waiting).suggestions.map { listOf(it.asks, it.queued, it.waiting) }
        assertEquals(List(2) { listOf(true, true, false) }, up())
        assertEquals(listOf(listOf(true, true, false), listOf(true, false, true)), up(waiting = setOf(Parameter.CARB_RATIO)))
        assertEquals(listOf(listOf(true, false, false), listOf(true, true, false)), up(snoozes = snooze(told(day = day).suggestions.single())))
        assertFalse("nothing to ask", told(meals(10, 1)).suggestions.single().queued)
    }

    @Test
    fun aSnoozeSaysWhenEvenOnceItIsBack() {
        val then = told(meals(10, 5, severity = 2000.0))
        val now = told(meals(10, 8, severity = 9000.0), snoozes = snooze(then.suggestions.single())).suggestions.single()
        assertEquals(listOf("2026-12-20 10:00:00", false), listOf(now.snoozedAt, now.snoozed))
        assertEquals(null, then.suggestions.single().snoozedAt)
    }

    @Test
    fun findingsGoByPriorityWithAPatternUnderItsSettingAndAHabitUnderItsPattern() {
        val episodes = meals(20, 10, severity = 2000.0) + (30..31).map { episode(low(it), Cause.OVER_TREATED_LOW, 9000.0) }
        val found = told(episodes, listOf(half(0, 1.0, 1.02)), listOf(block(0, 720, 10.0, 14.0), block(720, 0, 10.0, 6.0)))
        // Both ratios have the priority of the carb ratio, and the earlier is first.
        assertEquals(
            listOf("ic:0", "ic:720", "pattern:highs_after_meals", "finding:carb_undercount", "finding:over_treated_low", "basal:0-30"), found.findings.map { it.id }.let { ids ->
                // How high the low stands beside the ratio is not what this is about.
                ids.filter { it != "finding:over_treated_low" && it != "basal:0-30" } + ids.filter { it == "finding:over_treated_low" || it == "basal:0-30" }
            },
        )
        assertEquals(listOf("Carb ratio 00:00 to 12:00 · raise", "Carb ratio 12:00 to 00:00 · lower"), found.findings.filter { it.id.startsWith("ic") }.map { it.title })
        // One habit stands for its pattern, whose count it has.
        val low = found.findings.single { it.id == "finding:over_treated_low" }
        assertEquals(listOf(2 to 2, 2 to 2), listOf(low.tally, low.patternTally).map { it!!.seen.times to it.seen.of })
        assertEquals(listOf("highs"), low.chips)
    }

    @Test
    fun nothingComesOfNothing() {
        val none = told()
        assertEquals(listOf(0, 0, 0), listOf(none.suggestions.size, none.patterns.size, none.findings.size))
    }
}
