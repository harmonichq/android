package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each setting by time of day (docs/design/tuning-by-time.md): where the day is cut, and what stands in each part of it. Every value is made up. */
class TuningDayTest {
    private fun settings(answers: InsightsAnswers?, state: TuningState = Made.rounds()) = tuning(answers?.let(InsightsModel::of), state)
    private fun SettingTuning.at(minute: Int) = stretches.single { minute in it }
    private fun SettingTuning.words() = stretches.map { "${it.hours.words} ${it.programmed}" }

    @Test
    fun `the day is cut where the pump's value changes, and one past midnight is one`() {
        val (basal, ratio, factor) = settings(Made.twoRatios, Made.rounds(Made.threeSegments))
        assertEquals(listOf("12 to 7:30 AM 1.8", "7:30 AM to 12 AM 0.95"), basal.words())
        assertEquals(listOf("6 PM to 7:30 AM 10.0", "7:30 AM to 6 PM 8.0"), ratio.words())
        assertEquals(listOf(Hours(0, 450), Hours(1080, 1440)), ratio.stretches.first().hours)
        assertEquals("6 PM to 7:30 AM 30.0", factor.words().first())
        assertEquals("8.0 to 10.0", ratio.onPump)
        assertEquals(listOf(9.8, 8.3), ratio.stretches.map { it.measured!!.value })
        assertEquals(listOf("null 34.0"), settings(null)[2].words())
    }

    @Test
    fun `it is cut where a suggestion begins and ends too, so each stands at its own hours`() {
        val basal = settings(Made.daytimeBasal)[0]
        assertEquals(listOf("5 PM to 2 PM 1.8", "2 to 5 PM 1.8"), basal.words())
        assertEquals(listOf(null, 1.44), basal.stretches.map { it.suggestion?.suggested })
        assertEquals("the page opens on it", 1, basal.first)
        assertEquals("the night's own figure is not in it", listOf("1.76", "0.96"), basal.stretches.map { Setting.Basal.print(it.measured!!.value) })
    }

    @Test
    fun `a night or a meal is at the hour it began, and counts once`() {
        val meals = settings(Made.twoRatios, Made.rounds(Made.threeSegments))[1]
        assertEquals("every meal, by its own time", 30, meals.stretches.sumOf { it.readings.size })
        assertTrue(meals.stretches.all { s -> s.readings.all { it.minute!! in s } })
        // The same meal served by two blocks is one, by its share in each.
        val shared = MealRun(9.0, "2026-11-20T07:20:00", 30.0, share = 0.4)
        val (night, dayBlock) = Made.twoRatios.analyze.icBlocks
        val both = Made.twoRatios.copy(analyze = Analyze(icBlocks = listOf(night.copy(countedRuns = night.countedRuns + shared), dayBlock.copy(countedRuns = dayBlock.countedRuns + shared.copy(share = 0.6)))))
        assertEquals(1, settings(both, Made.rounds(Made.threeSegments))[1].stretches.flatMap { it.readings }.count { it.value == 9.0 })
        val nights = settings(Made.allAgrees)[0].stretches.single().readings
        assertEquals("one for each night, not each half hour", 30, nights.size)
    }

    @Test
    fun `a night across midnight is one, from its evening on`() {
        fun half(slot: Int, day: Int, rate: Double) = BasalSlot(slot, 0.8, 0.8, 30, assertsMove = false, Estimate(0.8, 0.7, 0.9), listOf(Night("2026-11-%02d".format(day), rate, 100.0 + slot, 101.0 + slot)))
        val answers = Made.allAgrees.copy(analyze = Analyze(basal = listOf(half(44, 4, 0.9), half(2, 5, 0.7))))
        val state = Made.rounds(listOf(ProfileSegment(0, 800, 10_000, 36), ProfileSegment(180, 950, 10_000, 36), ProfileSegment(1320, 800, 10_000, 36)))
        val night = settings(answers, state)[0].at(60).readings.single()
        assertEquals("2026-11-04T22:00", night.at.toString())
        assertEquals(0.8, night.value, 1e-9)
        assertEquals(listOf(144.0, 103.0), listOf(night.from, night.to))
    }

    @Test
    fun `however far apart carb-rise tests lie, Possible is round what was measured`() {
        val loose = Made.dayTested.let { it.copy(factorWithoutNights = Estimate(60.0, 0.0, 131.0, margin = 118.0)) }
        for (stretch in settings(Made.day, loose)[1].stretches) {
            val (measured, possible) = stretch.measured!! to stretch.possible!!
            assertTrue("$possible", possible.lo < measured.lo && possible.hi >= measured.hi && possible.hi < 2 * measured.hi)
        }
    }

    @Test
    fun `lows hold no suggestion back, and are said beside it`() {
        val basal = settings(Made.lowerForLows)[0].at(240)
        assertNull("nothing measured", basal.measured)
        assertEquals(1.44, basal.suggestion!!.suggested, 0.0)
        assertEquals("a night each, at its lowest", listOf(61.0, 52.0), basal.suggestion.lows!!.readings.map { it.value })
        val ratio = settings(Made.day, Made.dayRounds)[1].at(400).suggestion!!
        assertEquals(listOf(7.2, 11, 90), listOf(ratio.suggested, ratio.lows!!.count, ratio.lows.of))
    }

    @Test
    fun `nothing is suggested while the pump's values are not known, or from an answer older than them`() {
        assertEquals(listOf(0, 0, 0), settings(Made.bothSettings, Made.correctionSuggested.copy(programmed = emptyList())).map { it.suggestions.size })
        val now = Made.dayRounds.programmed
        assertEquals(listOf(1, 1, 0), settings(Made.day, Made.dayRounds).map { it.suggestions.size })
        val changed = Made.dayRounds.copy(programmed = now.map { if (it.startMinutes == 390) it.copy(carbRatioThousandths = 7_200) else it })
        val ratio = settings(Made.day, changed)[1]
        assertTrue(ratio.suggestions.isEmpty())
        assertEquals("and the pump's value is the profile's", 7.2, ratio.at(400).programmed!!, 0.0)
        assertEquals("what was measured at the last one stands", 6.9, settings(Made.day, changed.copy(ratioTests = emptyList()))[1].at(400).measured!!.value, 0.0)
    }

    @Test
    fun `what he set aside is at its hours, for him to show again`() {
        val s = settings(Made.daySnoozed, Made.dayRounds)[1].at(400)
        assertNull(s.suggestion)
        assertEquals(7.2, s.snoozed!!.suggested, 0.0)
        val state = Made.dayRounds.let { it.copy(snoozes = mapOf(settings(Made.day, it)[1].suggestions.single().subject to java.time.LocalDate.of(2026, 12, 31))) }
        assertEquals(7.2, settings(Made.day, state)[1].at(400).snoozed!!.suggested, 0.0)
        assertEquals("one marked done is nowhere", listOf(null, null), settings(Made.day, Made.dayRounds.copy(done = state.snoozes.keys))[1].at(400).let { listOf(it.suggestion, it.snoozed) })
    }

    @Test
    fun `a span over two programmed rates, or two suggested, is a suggestion for each`() {
        val profile = listOf(ProfileSegment(0, 800, 10_000, 36), ProfileSegment(120, 950, 10_000, 36))
        val basal = settings(Made.twoRatesInOneSpan, Made.rounds(profile))[0]
        assertEquals(listOf("12 to 2 AM 0.8 0.88", "2 to 4 AM 0.95 1.04"), basal.suggestions.map { "${hours(it.startMin, it.endMin)} ${it.current} ${it.suggested}" })
        assertEquals("the engine has one answer for both", listOf(null, null), basal.suggestions.map { it.engine })
        val moved = Made.settingFirst.copy(analyze = Made.settingFirst.analyze.copy(basal = Made.settingFirst.analyze.basal.map { if (it.slot >= 12) it.copy(recommended = 1.62) else it }))
        assertEquals(listOf("4 to 6 AM 1.44", "6 to 7:30 AM 1.62"), settings(moved)[0].suggestions.map { "${hours(it.startMin, it.endMin)} ${it.suggested}" })
    }

    @Test
    fun `what he said of one of several holds when its value moves a little`() {
        val tuning = FakeTuning(Made.rounds(Made.lockProfile))
        val (first, second, third) = settings(Made.severalMoves, tuning.state)[0].suggestions
        tuning.snooze(first.subject)
        tuning.done(third.subject)
        val next = settings(Made.severalMovesNextDay, tuning.state)[0].suggestions
        assertEquals(listOf(second.subject), next.map { it.subject })
        assertEquals(second.suggested + 0.002, next.single().suggested, 1e-9)
    }

    @Test
    fun `earlier changes are at the hours they were made for`() {
        val basal = settings(Made.withLists)[0]
        assertEquals(listOf(0.95 to 0.85, 1.25 to 1.4), basal.stretches.flatMap { it.changes }.distinct().map { it.before to it.after })
        val ratio = settings(Made.withLists, Made.rounds(Made.threeSegments))[1]
        assertEquals("11 AM to 2 PM is by day", listOf(0, 1), ratio.stretches.map { it.changes.size })
        assertTrue(basal.at(180).watched != null)
    }

    @Test
    fun `a reading far from the rest is not drawn, and everything else is on the scale`() {
        val ratio = settings(Made.day, Made.dayRounds)[1]
        val scale = Scale.of(ratio)!!
        assertEquals("it counts", 21.0, ratio.at(400).readings.maxOf { it.value }, 0.0)
        assertFalse(21.0 in scale)
        val lines = ratio.stretches.flatMap { listOfNotNull(it.programmed, it.suggestion?.suggested) + listOfNotNull(it.measured, it.possible).flatMap { e -> listOf(e.lo, e.hi) } }
        assertTrue(lines.all { it in scale })
        assertTrue(scale.ticks.size in 3..7 && scale.ticks.all { it.first in scale })
        assertEquals("one value all day still has room", true, Scale.of(settings(null)[2])!!.let { it.lo < 34 && it.hi > 34 })
    }

    @Test
    fun `an overnight test says something of the rates before 6 AM alone`() {
        val state = Made.rounds(Made.lockProfile).copy(testNights = Made.testNights(0.85))
        val basal = settings(null, state)[0]
        assertEquals(listOf(true, false), basal.stretches.map { it.atNight })
        assertEquals(listOf(0.85, null), basal.stretches.map { it.measured?.value })
    }
}
