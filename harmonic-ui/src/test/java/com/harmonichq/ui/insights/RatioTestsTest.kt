package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Carb ratio from its tests and everyday meals together, and how far the correction factor moves it (docs/adr/adr-283-tuning-by-time.md). Every value is made up. */
class RatioTestsTest {
    /** 34 meals that give 9.6, 8.0 to 11.2, for the programmed 10.0. */
    private val everyday = InsightsModel.of(Made.severalMoves)
    private fun factor(margin: Double, value: Double = 45.0) = Estimate(value, value * (1 - margin / 100), value * (1 + margin / 100), margin = margin)

    private fun ratio(insights: InsightsModel?, tests: List<TuningReading>, factor: Estimate? = factor(0.0), programmed: List<ProfileSegment> = Made.oneSegment) =
        tuning(insights, TuningState(programmed, correctionFactor = factor, ratioTests = tests, factorWithoutNights = factor)).first { it.setting == Setting.CarbRatio }.stretches

    /** [everyday], of whose 1 / ratio this much is glucose over the factor. */
    private fun byFactor(share: Double) = InsightsModel.of(Made.severalMoves.copy(analyze = Made.severalMoves.analyze.run { copy(icBlocks = icBlocks.map { it.copy(byFactor = share) }) }))

    @Test
    fun `one test alone is 34 percent either way, and four half that`() {
        val one = ratio(null, Made.ratioTests(10.0)).single().measured!!
        assertEquals(34.0, one.margin!!, 1e-6)
        assertEquals(6.6 to 13.4, one.lo to one.hi)
        assertEquals(17.0, ratio(null, Made.ratioTests(10.0, 10.0, 10.0, 10.0)).single().measured!!.margin!!, 1e-6)
    }

    @Test
    fun `with meals each counts by what it is worth, and the readings are the meals`() {
        val s = ratio(everyday, Made.ratioTests(8.8)).single()
        assertEquals(34, s.readings.size)
        val meals = everyday.carbRatio.parts.single().estimate!!.let { (34 / it.margin!!).let { w -> w * w } }
        assertEquals((8.8 + 9.6 * meals) / (1 + meals), s.measured!!.value, 1e-9)
    }

    @Test
    fun `the meal that was a test's own counts once`() {
        val meal = everyday.carbRatio.parts.single().readings.first()
        val meals = everyday.carbRatio.parts.single().estimate!!.let { (34 / it.margin!!).let { w -> w * w } } * 33 / 34
        val s = ratio(everyday, listOf(TuningReading(meal.at!!.plusMinutes(4), 8.8, 20.0, 118.0, 131.0))).single()
        assertEquals((8.8 + 9.6 * meals) / (1 + meals), s.measured!!.value, 1e-9)
    }

    @Test
    fun `a test is of the ratio the pump has at its time of day`() {
        val two = listOf(ProfileSegment(0, 800, 10_000, 40), ProfileSegment(720, 800, 8_000, 40))
        val s = ratio(null, listOf(TuningReading(LocalDateTime.of(2026, 12, 3, 9, 0), 11.0), TuningReading(LocalDateTime.of(2026, 12, 4, 14, 0), 7.0)), programmed = two)
        assertEquals(listOf(11.0, 7.0), s.map { it.measured!!.value })
        assertEquals("a morning with no test has none", listOf(null, 7.0), ratio(null, Made.ratioTests(7.0), programmed = two).map { it.measured?.value })
        assertEquals("nor does it need the pump's ratios", listOf(7.0), ratio(null, Made.ratioTests(7.0), programmed = emptyList()).map { it.measured?.value })
    }

    @Test
    fun `Possible is how far the meals move with the correction factor, for the pump's own factor`() {
        // One that is k times the pump's 34 makes 1 / ratio less by the glucose's part of it times 1 - 1 / k.
        fun moved(ratio: Double, part: Double, k: Double) = 1 / (1 / ratio + part * (1 / k - 1))
        val s = ratio(byFactor(0.01), emptyList(), factor(20.0, value = 40.0)).single()
        assertEquals("the figure and what was measured do not move", listOf(9.6, 8.0, 11.2), s.measured!!.let { listOf(it.value, it.lo, it.hi) })
        assertEquals(moved(8.0, 0.01, 40 * 0.8 / 34), s.possible!!.lo, 0.1)
        assertEquals(moved(11.2, 0.01, 40 * 1.2 / 34), s.possible.hi, 0.1)
        assertTrue("never less than was measured", s.possible.lo <= 8.0 && s.possible.hi >= 11.2)
        assertTrue("it holds what it moved to", s.possible.hi >= moved(11.2, 0.01, 40 * 1.2 / 34) - 1e-6)
    }

    @Test
    fun `before any carb-rise test the factor could be a third off either way, and still the meals move by their own part`() {
        val s = ratio(byFactor(0.001), emptyList(), factor = null).single()
        assertEquals(listOf(7.9, 11.3), s.possible!!.let { listOf(it.lo, it.hi) }) // 1 / (1 / 8.0 + 0.001 * 0.52) is 7.97, and 1 / (1 / 11.2 - 0.001 * 0.25) is 11.23
        assertEquals("a factor known exactly moves nothing but by what the pump's is off", 8.0, ratio(byFactor(0.0), emptyList()).single().possible!!.lo, 0.0)
        assertNull("an answer from before it was served has none", ratio(everyday, emptyList()).single().possible)
    }

    @Test
    fun `a test moves by its own glucose, at the measured factor`() {
        val s = ratio(null, Made.ratioTests(10.0), factor(20.0)).single() // 20 g, 118 to 131
        val part = 13.0 / 45 / 20
        assertEquals(1 / (1 / 13.4 + part * (1 / 1.2 - 1)), s.possible!!.hi, 0.1)
        assertEquals(1 / (1 / 6.6 + part * (1 / 0.8 - 1)), s.possible.lo, 0.1)
    }

    @Test
    fun `a carb ratio is suggested whatever is known of the correction factor`() {
        val moves = InsightsModel.of(Made.bothSettings)
        for (known in listOf(null, factor(1.0), factor(34.0))) assertEquals(listOf(9.0), ratio(moves, emptyList(), known).mapNotNull { it.suggestion?.suggested })
    }

    @Test
    fun `overnight corrections never narrow what is possible, but may widen it where they lie apart`() {
        val insights = byFactor(0.04)
        fun possible(all: Double, without: Double?) = tuning(insights, TuningState(Made.oneSegment, correctionFactor = factor(all), factorWithoutNights = without?.let { factor(it) }))[1].stretches.single().possible!!.let { it.hi - it.lo }
        assertEquals(possible(14.0, 14.0), possible(9.0, 14.0), 0.0)
        assertTrue(possible(20.0, 14.0) > possible(14.0, 14.0))
    }

    @Test
    fun `its report shows before and after, the same once it is kept`() {
        val test = Made.ratioTests(8.8).single()
        val state = TuningState(Made.oneSegment, correctionFactor = factor(0.0), factorWithoutNights = factor(0.0))
        val shown = withRatioTest(everyday, state, test)
        assertEquals(ratio(everyday, emptyList()) to ratio(everyday, listOf(test)), shown.before.stretches to shown.after.stretches)
        val again = withRatioTest(everyday, state.copy(ratioTests = listOf(test)), test)
        assertEquals(shown.before to shown.after, again.before to again.after)
        assertTrue(shown.afterMargin!! < shown.beforeMargin!!)
        assertNull(withRatioTest(null, state, null).beforeMargin)
    }

    @Test
    fun `a test's row says what it was made of`() {
        assertEquals("20 g · 118 → 131", Made.ratioTests(8.8).single().made)
    }
}
