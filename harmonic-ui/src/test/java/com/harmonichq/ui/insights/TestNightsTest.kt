package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Overnight basal from Test nights and everyday nights together. Every value is made up. */
class TestNightsTest {
    private val everyday = InsightsModel.of(Made.threeNights)
    private fun overnight(insights: InsightsModel?, vararg rates: Double, programmed: List<ProfileSegment> = Made.lockProfile, nights: List<TuningReading> = Made.testNights(*rates)) =
        tuning(insights, TuningState(programmed, testNights = nights)).first { it.setting == Setting.OvernightBasal }

    @Test
    fun `one Test night alone is 34 percent either way, and four half that`() {
        val one = overnight(null, 1.0)
        assertEquals("1 night", one.evidence)
        assertEquals(34.0, one.whole.range!!.margin!!, 1e-6)
        assertEquals(0.66 to 1.34, one.whole.range!!.let { it.lo to it.hi })
        assertEquals(17.0, overnight(null, 1.0, 1.0, 1.0, 1.0).whole.range!!.margin!!, 1e-6)
    }

    @Test
    fun `it pulls history's figure toward it by what each is worth, and narrows the range where they agree`() {
        val before = overnight(everyday).whole.range!!
        assertEquals(26.0, before.margin!!, 0.5)
        val after = overnight(everyday, 0.75)
        assertEquals("history counts for (34 / 26)² nights", (0.75 + 0.93 * 1.74) / 2.74, after.whole.measured.single(), 0.01)
        assertTrue(overnight(everyday, 0.89).whole.range!!.margin!! < before.margin!!)
        assertTrue("a fifth off, they do not agree", after.whole.range!!.margin!! > before.margin!!)
        assertEquals("4 nights", after.evidence)
        assertEquals(listOf("Test nights" to "0.75", "Everyday nights" to "0.93"), after.whole.sources.map { it.name to it.value })
        assertEquals(listOf(0.75, .80, .92, 1.07), after.whole.dots.sorted().map { Math.round(it * 100) / 100.0 })
    }

    @Test
    fun `nights that disagree widen it`() {
        val agree = overnight(null, 0.9, 0.9, 0.9).whole.range!!.margin!!
        assertTrue(overnight(null, 0.6, 0.9, 1.2).whole.range!!.margin!! > agree * 1.5)
    }

    @Test
    fun `a Test night that history has as well counts once`() {
        val same = everyday.basal.parts.first().readings.first().at!!.toLocalDate()
        val s = overnight(everyday, nights = listOf(TuningReading(same.atTime(0, 0), 0.9)))
        assertEquals("3 nights", s.evidence)
        assertEquals(2, s.whole.sources.last().readings.size)
    }

    @Test
    fun `each programmed rate is as far off as the night was`() {
        val two = listOf(ProfileSegment(0, 800, 10_000, 40), ProfileSegment(180, 1_000, 10_000, 40))
        val s = overnight(null, 1.0, programmed = two)
        assertEquals(listOf(0.9, 1.1), s.whole.measured.map { Math.round(it * 100) / 100.0 })
        assertEquals("1.10 is the furthest", 1.48, s.whole.range!!.hi, 1e-9)
    }

    @Test
    fun `history measured at another rate still counts`() {
        val moved = listOf(ProfileSegment(0, 950, 10_000, 40))
        assertEquals(overnight(everyday, 0.75).whole.measured.single(), overnight(everyday, 0.75, programmed = moved).whole.measured.single(), 1e-6)
        assertEquals("nor does it need the pump's rates", 1, overnight(everyday, 0.75, programmed = emptyList()).whole.measured.size)
    }

    @Test
    fun `with no Test night nothing changes, and its report shows before and after`() {
        val state = TuningState(Made.lockProfile, testNights = emptyList())
        val (before, after) = withNight(everyday, state, Made.testNights(0.89).single())
        assertEquals(overnight(everyday), before)
        assertEquals(overnight(everyday, 0.89), after)
        val (again, counted) = withNight(everyday, state.copy(testNights = Made.testNights(0.89)), Made.testNights(0.89).single())
        assertEquals("the same once it is kept", before to after, again to counted)
        assertNull(withNight(null, state, null).first.whole.range)
    }

    @Test
    fun `a night's row says how far it drifted`() {
        assertEquals("Drift −12 mg/dL", TuningReading(LocalDateTime.of(2026, 11, 3, 0, 0), 0.8, drift = -12.2).made)
    }
}
