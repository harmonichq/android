package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.hypot

/** Carb ratio from its tests and everyday meals together, and held back by the correction factor. Every value is made up. */
class RatioTestsTest {
    /** 34 meals that give 9.6, 8.0 to 11.2, for the programmed 10.0. */
    private val everyday = InsightsModel.of(Made.severalMoves)
    private val known = Estimate(45.0, 45.0, 45.0, margin = 0.0)

    private fun ratio(insights: InsightsModel?, tests: List<TuningReading>, factor: Estimate? = known, programmed: List<ProfileSegment> = Made.oneSegment) =
        tuning(insights, TuningState(programmed, correctionFactor = factor, ratioTests = tests, factorWithoutNights = factor)).first { it.setting == Setting.CarbRatio }

    @Test
    fun `one test alone is 34 percent either way, and four half that`() {
        val one = ratio(null, Made.ratioTests(10.0))
        assertEquals(1, one.readings)
        assertEquals(34.0, one.whole.range!!.margin!!, 1e-6)
        assertEquals(6.6 to 13.4, one.whole.range!!.let { it.lo to it.hi })
        assertEquals(17.0, ratio(null, Made.ratioTests(10.0, 10.0, 10.0, 10.0)).whole.range!!.margin!!, 1e-6)
    }

    @Test
    fun `with meals it counts readings, each by what it is worth`() {
        val s = ratio(everyday, Made.ratioTests(8.8))
        assertEquals(35, s.readings)
        assertEquals(listOf("Tests" to "8.8", "Everyday meals" to "9.6"), s.whole.sources.map { it.name to it.value })
        val meals = everyday.carbRatio.parts.single().estimate!!.let { (34 / it.margin!!).let { w -> w * w } }
        assertEquals((8.8 + 9.6 * meals) / (1 + meals), s.whole.measured.single(), 1e-9)
        assertEquals(34, ratio(everyday, emptyList()).readings)
    }

    @Test
    fun `the meal that was a test's own counts once`() {
        val meal = everyday.carbRatio.parts.single().readings.first()
        val s = ratio(everyday, listOf(TuningReading(meal.at!!.plusMinutes(4), 8.8, 20.0, 118.0, 131.0)))
        assertEquals(34, s.readings)
        assertEquals(33, s.whole.sources.last().readings.size)
    }

    @Test
    fun `a test is of the ratio the pump has at its time of day`() {
        val two = listOf(ProfileSegment(0, 800, 10_000, 40), ProfileSegment(720, 800, 8_000, 40))
        val s = ratio(null, listOf(TuningReading(LocalDateTime.of(2026, 12, 3, 9, 0), 11.0), TuningReading(LocalDateTime.of(2026, 12, 4, 14, 0), 7.0)), programmed = two)
        assertEquals(listOf(11.0, 7.0), s.whole.measured)
        assertEquals("a morning with no test has none", listOf(7.0), ratio(null, Made.ratioTests(7.0), programmed = two).whole.measured)
        assertEquals("nor does it need the pump's ratios", listOf(7.0), ratio(null, Made.ratioTests(7.0), programmed = emptyList()).whole.measured)
    }

    @Test
    fun `the correction factor widens every range, and one never tested as a single test would`() {
        val alone = ratio(everyday, emptyList()).whole.range!!
        for ((factor, by) in listOf(Estimate(45.0, 38.0, 52.0, margin = 14.0) to 14.0, null to 34.0)) {
            val s = ratio(everyday, emptyList(), factor).whole
            assertEquals(hypot(alone.margin!!, by), s.range!!.margin!!, 1e-9)
            assertTrue(s.range!!.lo < alone.lo && s.range!!.hi > alone.hi)
            assertEquals("the figure itself does not move", listOf(9.6), s.measured)
        }
        assertEquals("a factor known exactly leaves it", 8.0 to 11.2, alone.lo to alone.hi)
    }

    @Test
    fun `nothing is suggested while the correction factor is outside the Goal, nor inside the wider range`() {
        // 8.6 in 7.4 to 9.8, for the programmed 10.0.
        val moves = InsightsModel.of(Made.bothSettings)
        fun suggested(margin: Double?) = ratio(moves, emptyList(), margin?.let { Estimate(45.0, 40.0, 50.0, margin = it) }).suggestions.size
        assertEquals(1, suggested(1.0))
        assertEquals("never tested", 0, suggested(null))
        assertEquals(0, suggested(10.1))
        assertEquals("the wider range reaches 10.0", 0, suggested(9.9))
    }

    @Test
    fun `the overnight corrections never bring one nearer, whichever way it goes`() {
        val moves = InsightsModel.of(Made.bothSettings)
        val stronger = moves.carbRatio.suggestions.single()
        val weaker = stronger.copy(suggested = 11.0, estimate = Estimate(12.0, 11.5, 12.5))
        fun suggested(s: SettingSuggestion, without: Double?): List<Double> {
            fun factor(margin: Double) = Estimate(45.0, 40.0, 50.0, margin = margin)
            val state = TuningState(Made.oneSegment, correctionFactor = factor(1.0), factorWithoutNights = without?.let(::factor), snoozes = mapOf("setting:carb_ratio:snoozed" to LocalDate.of(2026, 12, 31)))
            val insights = moves.copy(carbRatio = moves.carbRatio.copy(suggestions = listOf(s, s.copy(subject = "setting:carb_ratio:snoozed"))))
            val shown = tuning(insights, state).first { it.setting == Setting.CarbRatio }.suggestions.map { it.suggested }
            assertEquals("the same in Snoozed", shown, snoozed(insights, state).map { (it.suggestion as SettingSuggestion).suggested })
            return shown
        }
        assertEquals(listOf(stronger.suggested), suggested(stronger, 1.0))
        assertEquals(listOf(11.0), suggested(weaker, 1.0))
        for (without in listOf(null, 10.1)) {
            assertEquals(emptyList<Double>(), suggested(stronger, without))
            assertEquals(emptyList<Double>(), suggested(weaker, without))
        }
    }

    @Test
    fun `its range is as wide as the correction factor's without the overnight corrections, or wider where they lie apart`() {
        fun margin(all: Double, without: Double?) = tuning(
            everyday, TuningState(Made.oneSegment, correctionFactor = known.copy(margin = all), factorWithoutNights = without?.let { known.copy(margin = it) }),
        ).first { it.setting == Setting.CarbRatio }.whole.range!!.margin!!
        val own = margin(0.0, 0.0)
        assertEquals(hypot(own, 14.0), margin(9.0, 14.0), 1e-9)
        assertEquals(hypot(own, 16.0), margin(16.0, 14.0), 1e-9)
        assertEquals("nights alone are no test of it", hypot(own, 34.0), margin(9.0, null), 1e-9)
    }

    @Test
    fun `a carb ratio held back is not in Snoozed either, kept by the phone or by the engine`() {
        val moves = InsightsModel.of(Made.bothSettings)
        val s = moves.carbRatio.suggestions.single()
        val until = LocalDate.of(2026, 12, 31)
        fun listed(insights: InsightsModel, margin: Double?, vararg subjects: String) = snoozed(
            insights,
            margin?.let { Estimate(45.0, 40.0, 50.0, margin = it) }.let { TuningState(Made.oneSegment, correctionFactor = it, snoozes = subjects.associateWith { until }, factorWithoutNights = it) },
        ).map { it.suggestion.title }
        assertEquals(listOf(s.title), listed(moves, 1.0, s.subject))
        assertEquals(emptyList<String>(), listed(moves, 10.1, s.subject))
        assertEquals(emptyList<String>(), listed(moves, null, s.subject))
        val engines = moves.copy(snoozed = listOf(SnoozedSuggestion(s, until)))
        assertEquals(listOf(s.title), listed(engines, 1.0))
        assertEquals(emptyList<String>(), listed(engines, null))
    }

    @Test
    fun `its report shows before and after, the same once it is kept`() {
        val test = Made.ratioTests(8.8).single()
        val state = TuningState(Made.oneSegment, correctionFactor = known, factorWithoutNights = known)
        val shown = withRatioTest(everyday, state, test)
        assertEquals(ratio(everyday, emptyList()) to ratio(everyday, listOf(test)), shown)
        assertEquals(shown, withRatioTest(everyday, state.copy(ratioTests = listOf(test)), test))
        assertTrue(shown.second.whole.range!!.margin!! < shown.first.whole.range!!.margin!!)
        assertNull(withRatioTest(null, state, null).first.whole.range)
    }

    @Test
    fun `a test's row says what it was made of`() {
        assertEquals("20 g · 118 → 131", Made.ratioTests(8.8).single().made)
    }
}
