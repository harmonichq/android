package com.harmonichq.analysis.causes

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.PromptResponse
import com.harmonichq.analysis.rows.WallTime
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.minutes

/** How what happened is put in episodes, and which cause each is given. That it is as Python has it is the comparison's to show. */
class CausesTest {
    private val noon = WallTime.parse("2026-12-01 12:00:00")
    private fun at(minutes: Int) = noon + minutes.minutes
    private fun WallTime.minutes() = (this - noon).inWholeMinutes.toInt()

    /** Glucose every five minutes, in straight lines through [points], and flat before the first and after the last. */
    private fun glucose(vararg points: Pair<Int, Double>, from: Int = -400, to: Int = 900) = (from..to step 5).map { minute ->
        val after = points.indexOfFirst { it.first >= minute }
        val bg = when (after) {
            0 -> points[0].second
            -1 -> points.last().second
            else -> points[after - 1].let { (m, bg) -> bg + (points[after].second - bg) * (minute - m) / (points[after].first - m) }
        }
        CgmReading(at(minute), bg)
    }

    private fun correction(minutes: Int, units: Double = 2.0) = BolusEvent(at(minutes), units = units, options = 0, number = minutes.toLong())
    private fun food(minutes: Int, carbs: Double = 40.0, units: Double = 4.0) =
        BolusEvent(at(minutes), completion = "Completed", units = units, carbs = carbs, correctionFactor = 50.0, carbRatio = 10.0, number = minutes.toLong())
    private fun suspended(from: Int, to: Int = from) = (from..to step 5).map { BasalEvent(at(it), "algorithmDelivery", 5.0, 0.0, 0.8) }
    private fun answer(minutes: Int, answer: String, answered: Int = minutes) = PromptResponse(0, "low", at(minutes), answer, null, at(answered))

    private fun told(
        readings: List<CgmReading> = glucose(0 to 120.0),
        boluses: List<BolusEvent> = emptyList(),
        basal: List<BasalEvent> = emptyList(),
        answers: List<PromptResponse> = emptyList(),
        upToNext: Boolean = true,
    ) = episodes(readings, basal, boluses, CorrectionFactors(emptyList()), answers, upToNext)

    private fun List<Episode>.starts() = map { it.happenings.map { one -> one.start.minutes() } }
    private fun List<Episode>.causes() = map { it.driver?.cause }

    @Test
    fun whatIsWithin90MinutesIsOneEpisodeOfFiveHoursAtMost() {
        assertEquals(listOf(listOf(0, 90), listOf(181)), told(basal = suspended(0) + suspended(90) + suspended(181)).starts())
        assertEquals(listOf(listOf(0, 90, 180, 270)), told(basal = listOf(0, 90, 180, 270).flatMap { suspended(it) } + suspended(275, 300)).starts())
        assertEquals(listOf(listOf(0, 90, 180), listOf(270)), told(basal = listOf(0, 90, 180).flatMap { suspended(it) } + suspended(270, 305)).starts())
        // A meal reaches five hours on.
        assertEquals(listOf(listOf(0, 300), listOf(305)), told(basal = suspended(300) + suspended(400), boluses = listOf(food(0), correction(305))).starts().let { listOf(it[0], it[1].take(1)) })
    }

    @Test
    fun anEpisodeIsCutWhereGlucoseWasBackBetweenTwoStories() {
        fun twoHighs(vararg between: Pair<Int, Double>) = glucose(0 to 120.0, 60 to 260.0, 80 to 260.0, *between, 160 to 260.0, 180 to 260.0, 240 to 120.0)
        assertEquals(listOf(2, 1), listOf(180.0, 180.1).map { told(twoHighs(120 to it)).size })
        // Of two as low the first, and what starts at it is before the cut.
        val twice = told(twoHighs(120 to 110.0, 130 to 110.0), basal = suspended(120) + suspended(140))
        assertEquals(listOf(listOf(60, 120), listOf(140, 160)), twice.starts())
    }

    /** Down to a low at noon, and up again to [peak] in 20 minutes. */
    private fun rebound(peak: Double) = glucose(-60 to 120.0, 0 to 60.0, 20 to peak, 160 to 120.0)

    @Test
    fun aLowThatReboundsStartsAnEpisode() {
        val before = suspended(-60)
        assertEquals(listOf(1, 2), listOf(159.9, 160.0).map { told(rebound(it), basal = before).size })
        assertEquals(listOf(null, Cause.OVER_TREATED_LOW), told(rebound(160.0), basal = before).causes())
        // A meal at the low explains the rebound, and one after it ends it: the low stays with what came before.
        assertEquals(listOf(listOf(-10, -10)), told(rebound(200.0), listOf(food(-10))).starts())
        assertEquals(listOf(listOf(-60, -10), listOf(5)), told(rebound(200.0), listOf(food(5)), before).starts())
        assertEquals(listOf(null, null), told(rebound(200.0), listOf(food(5)), before).causes())
        // One that comes once it was at 160 is too late to.
        assertEquals(listOf(null, Cause.OVER_TREATED_LOW), told(rebound(200.0), listOf(food(18)), before).causes().take(2))
        // Nor is one cut off that nothing was eaten for.
        assertEquals(listOf(null), told(rebound(200.0), basal = before, answers = listOf(answer(0, "no"))).causes())
    }

    private val cause = listOf(food(-200), correction(-90))

    @Test
    fun aLowWithACauseOfItsOwnIsToldApartFromItsRebound() {
        val apart = told(rebound(200.0), cause).filter { it.driver != null }.takeLast(2)
        assertEquals(listOf(Cause.CORRECTION_ON_BOARD, Cause.OVER_TREATED_LOW), apart.causes())
        assertEquals(listOf(true), apart[0].happenings.filterIsInstance<WentLow>().map { it.reboundApart })
        val rebounded = apart[1].happenings.single() as Rebounded
        assertEquals(listOf(0, 5, 20), listOf(rebounded.low.nadir.t, rebounded.start, rebounded.t).map { it.minutes() })
        // With no reading in range on the way up, and with no cause of its own, it is one.
        assertEquals(1, told(rebound(200.0).filter { it.t !in at(5)..at(15) }, cause).count { it.happenings.any { one -> one is WentLow || one is Rebounded } })
        assertEquals(listOf(Cause.OVER_TREATED_LOW), told(rebound(200.0)).causes())
    }

    @Test
    fun aLowAnsweredWithNothingEatenWasNotOverTreated() {
        fun causes(vararg answers: PromptResponse) = told(rebound(200.0), answers = answers.asList()).causes()
        assertEquals(listOf(listOf(null), listOf(Cause.OVER_TREATED_LOW)), listOf(10, 11).map { causes(answer(it, "no")) })
        // The nearest answer counts, and of two as near the first.
        assertEquals(listOf(Cause.OVER_TREATED_LOW), causes(answer(-4, "carbs"), answer(4, "no")))
        assertEquals(listOf(null), causes(answer(-5, "carbs"), answer(4, "no")))
        assertEquals(listOf(Cause.CORRECTION_ON_BOARD), told(rebound(200.0), cause, answers = listOf(answer(0, "no"))).causes().filterNotNull().takeLast(1))
    }

    @Test
    fun anAnswerCountsFromWhenItWasGiven() {
        val responses = listOf(answer(0, "no", 100), answer(10, "carbs", 101), answer(20, "false-low", 500), answer(-1, "no"), answer(101, "no"), answer(30, "no").copy(detector = "missed-meal"))
        assertEquals(listOf(0, 20), answersKnown(responses, at(0), at(100)).map { it.anchor.minutes() })
    }

    @Test
    fun theFirstCauseIsTheEpisodes() {
        // A meal that ran high, and two corrections after it that brought on a low.
        val high = glucose(0 to 120.0, 60 to 260.0, 200 to 190.0, 280 to 60.0, 300 to 100.0)
        assertEquals(Cause.CARB_UNDERCOUNT, told(high, listOf(food(0), correction(130), correction(160))).causes()[0])
        // Stacked corrections count from the first of their run, though it is not one of the two.
        val low = glucose(0 to 120.0, 170 to 120.0, 200 to 60.0, 220 to 120.0)
        val run = told(low, listOf(correction(50), correction(70), correction(100))).first { it.driver != null }.driver!!
        assertEquals(listOf(Cause.STACKED_CORRECTIONS, 100, 70L, 100L), listOf(run.cause, run.at.minutes(), run.stacked!!.first.number, run.stacked!!.second.number))
        // One hours earlier is not in the run, so a meal that was missed since then comes first.
        val missed = glucose(-60 to 120.0, -20 to 200.0, 60 to 200.0, 100 to 300.0, 140 to 300.0, 240 to 60.0, 260 to 100.0)
        fun drivers(vararg corrections: Int) = told(missed, corrections.map(::correction)).mapNotNull { it.driver?.cause }
        assertEquals(listOf(Cause.MISSED_MEAL), drivers(0, 120, 150))
        assertEquals(listOf(Cause.STACKED_CORRECTIONS), drivers(0, 70, 120, 150))
    }

    @Test
    fun aHighInALowsReboundIsTheLows() {
        val rise = glucose(-60 to 120.0, 0 to 60.0, 20 to 200.0, 100 to 200.0, 120 to 300.0, 240 to 300.0, 300 to 120.0)
        assertEquals(listOf(listOf(-10), listOf(110)), told(rise).starts())
        assertEquals(listOf(Cause.OVER_TREATED_LOW, null), told(rise).causes())
        assertEquals(listOf(0, 1), told(rise).map { it.explained.size })
        // The low's episode is over when the high is, or at a next meal.
        assertEquals(listOf(255, 200), listOf(emptyList(), listOf(food(200))).map { told(rise, it)[0].end.minutes() })
        // One told apart from the low explains it too.
        val apart = told(rise, cause)
        assertEquals(1 to 1, apart.sumOf { it.explained.size } to apart.count { it.happenings[0] is Rebounded })
        // So it does where the high is told before it, with the low.
        val early = told(glucose(-60 to 121.0, 0 to 60.0, 20 to 300.0, 60 to 300.0, 90 to 120.0), cause).takeLast(2)
        assertEquals(listOf(listOf(-5, 20), listOf(5)), early.starts())
        assertEquals(listOf(1, 0), early.map { it.explained.size })
        // With nothing eaten for the low, it is a missed meal's.
        assertEquals(listOf(null, Cause.MISSED_MEAL), told(rise, answers = listOf(answer(0, "no"))).causes())
    }

    @Test
    fun aLowsEpisodeEndsWhereTheNextWithACauseStarts() {
        val falls = glucose(-60 to 120.0, 0 to 60.0, 20 to 200.0, 190 to 200.0, 230 to 60.0, 250 to 100.0)
        val told = told(falls, listOf(correction(100), correction(150)))
        assertEquals(listOf(Cause.OVER_TREATED_LOW, Cause.STACKED_CORRECTIONS), told.causes())
        assertEquals(100, told[0].end.minutes())
        assertEquals(180, told(falls)[0].end.minutes())
    }

    @Test
    fun aMealsCausesAreTriedInOrder() {
        fun into(peak: Double) = told(glucose(-20 to 100.0, 0 to 140.0, 35 to peak, 120 to 120.0), listOf(food(0))).first { it.driver != null }.driver!!.cause
        assertEquals(listOf(Cause.LATE_BOLUS, Cause.CARB_UNDERCOUNT), listOf(190.0, 300.0).map(::into))
        val fell = told(glucose(60 to 120.0, 80 to 75.0, 100 to 110.0), listOf(food(0)), suspended(60, 80)).single()
        assertEquals(Cause.MEAL_OVER_DELIVERY, fell.driver!!.cause)
        assertEquals(listOf(Cause.CARB_UNDERCOUNT, Cause.LATE_BOLUS, Cause.MEAL_OVER_DELIVERY), fell.judgements[0].map { it.cause })
        assertEquals(listOf(true, true, false), fell.judgements[0].map { it.silence != null })
    }

    @Test
    fun aJudgementNamesItsCorrectionOrLow() {
        val low = glucose(0 to 120.0, 170 to 120.0, 200 to 60.0, 220 to 120.0)
        fun of(episodes: List<Episode>) = episodes.flatMap { it.happenings.zip(it.judgements) }
        val found = of(told(low, listOf(correction(70), correction(100))))
        assertEquals(listOf(emptyList(), listOf(200)), found.filter { it.first is CorrectionGiven }.map { (_, judged) -> judged.map { it.nadir!!.t.minutes() } })
        val (over, onBoard) = found.single { it.first is WentLow }.second
        assertEquals(listOf(Cause.OVER_TREATED_LOW, Cause.CORRECTION_ON_BOARD), listOf(over.cause, onBoard.cause))
        assertEquals(100L, onBoard.correction!!.number)
        // Where no low followed, the last correction says so.
        val none = of(told(boluses = listOf(correction(70), correction(100))))
        assertEquals(listOf(0, 1), none.map { (_, judged) -> judged.count { it.cause == Cause.STACKED_CORRECTIONS && it.silence != null } })
    }

    @Test
    fun anEpisodeIsJudgedByFiveHoursAfterTheNextOrAfterItsOwnEnd() {
        // A low of 280 minutes, back at 160 only after five hours from a meal that starts in it.
        val long = glucose(-5 to 120.0, 0 to 65.0, 270 to 65.0, 280 to 55.0, 310 to 100.0, 330 to 200.0, 400 to 120.0)
        assertEquals(listOf(null, Cause.OVER_TREATED_LOW), listOf(true, false).map { told(long, listOf(food(20)), upToNext = it)[0].driver?.cause })
    }

    @Test
    fun anEpisodeEndsBackInRangeBeforeTheNext() {
        fun end(readings: List<CgmReading>, basal: List<BasalEvent>) = told(readings, basal = basal)[0].end.minutes()
        assertEquals(0, end(glucose(0 to 180.0, 60 to 240.0), suspended(0)))
        val high = glucose(0 to 240.0, 60 to 180.0)
        assertEquals(60, end(high, suspended(0)))
        // Not in three hours, and not before the next: then at the last reading.
        assertEquals(180, end(glucose(0 to 240.0), suspended(0)))
        assertEquals(100, end(glucose(0 to 240.0), suspended(0) + suspended(100)))
        assertEquals(10, end(high.filter { it.t != at(0) && (it.t <= at(10) || it.t > at(180)) && it.t !in at(-400)..at(5) }, suspended(0)))
        assertEquals(0, end(high.filter { it.t > at(180) }, suspended(0)))
    }

    @Test
    fun severityIsGlucoseOutOfRangeWithALowThreeTimes() {
        fun severity(vararg points: Pair<Int, Double>) = told(points.map { (minutes, bg) -> CgmReading(at(minutes), bg) }, basal = suspended(0, 30))[0].severity
        assertEquals(0.0, severity(), 0.0)
        assertEquals(0.0, severity(0 to 70.0, 5 to 180.0), 0.0)
        // Ten above for half of the 15 minutes at the edge and of the five after it, and nothing for the other.
        assertEquals(10.0 * 10.0, severity(0 to 190.0, 5 to 180.0), 0.0)
        assertEquals(10.0 * 3 * 10.0 + 10.0 * 3 * 15.0, severity(0 to 60.0, 5 to 100.0), 0.0)
        // A gap counts for 15 minutes at most.
        assertEquals(10.0 * 15.0, severity(0 to 190.0, 30 to 180.0), 0.0)
    }
}
