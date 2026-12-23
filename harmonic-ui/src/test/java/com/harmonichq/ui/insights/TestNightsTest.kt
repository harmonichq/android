package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Basal from overnight tests and everyday nights together. Every value is made up. */
class TestNightsTest {
    private val everyday = InsightsModel.of(Made.threeNights)
    private fun overnight(insights: InsightsModel?, vararg rates: Double, programmed: List<ProfileSegment> = Made.lockProfile, nights: List<TuningReading> = Made.testNights(*rates)) =
        tuning(insights, TuningState(programmed, testNights = nights)).first { it.setting == Setting.Basal }.stretches

    @Test
    fun `one overnight test alone is 34 percent either way, and four half that`() {
        val one = overnight(null, 1.0)[0].measured!!
        assertEquals(34.0, one.margin!!, 1e-6)
        assertEquals(0.66 to 1.34, one.lo to one.hi)
        assertEquals(17.0, overnight(null, 1.0, 1.0, 1.0, 1.0)[0].measured!!.margin!!, 1e-6)
    }

    @Test
    fun `it pulls history's figure toward it by what each is worth, and narrows the range where they agree`() {
        val before = overnight(everyday)[0].measured!!
        assertEquals(26.0, before.margin!!, 0.5)
        val after = overnight(everyday, 0.75)[0]
        assertEquals("history counts for (34 / 26)² nights", (0.75 + 0.93 * 1.74) / 2.74, after.measured!!.value, 0.01)
        assertTrue(overnight(everyday, 0.89)[0].measured!!.margin!! < before.margin!!)
        assertTrue("a fifth off, they do not agree", after.measured.margin!! > before.margin!!)
        assertEquals("its readings are the everyday ones", 3, after.readings.size)
    }

    @Test
    fun `nights that disagree widen it`() {
        val agree = overnight(null, 0.9, 0.9, 0.9)[0].measured!!.margin!!
        assertTrue(overnight(null, 0.6, 0.9, 1.2)[0].measured!!.margin!! > agree * 1.5)
    }

    @Test
    fun `an overnight test that history has as well counts once`() {
        val same = everyday.basal.parts.first().readings.first().at!!.toLocalDate()
        val alone = overnight(everyday)[0].measured!!
        val nights = (34 / alone.margin!!).let { it * it } * 2 / 3
        assertEquals("two of the three nights are left", (1.2 + alone.value * nights) / (1 + nights), overnight(everyday, nights = listOf(TuningReading(same.atTime(0, 0), 1.2)))[0].measured!!.value, 1e-9)
    }

    @Test
    fun `each programmed rate is as far off as the night was`() {
        val two = listOf(ProfileSegment(0, 800, 10_000, 40), ProfileSegment(180, 1_000, 10_000, 40))
        assertEquals(listOf(0.9, 1.1), overnight(null, 1.0, programmed = two).map { Math.round(it.measured!!.value * 100) / 100.0 })
        assertEquals("1.10 is the furthest", 1.48, night(null, TuningState(two, testNights = Made.testNights(1.0))).range!!.hi, 1e-9)
    }

    @Test
    fun `history measured at another rate still counts`() {
        val moved = listOf(ProfileSegment(0, 950, 10_000, 40))
        assertEquals(overnight(everyday, 0.75)[0].measured!!.value, overnight(everyday, 0.75, programmed = moved)[0].measured!!.value, 1e-6)
        assertTrue("nor does it need the pump's rates", overnight(everyday, 0.75, programmed = emptyList())[0].measured != null)
    }

    @Test
    fun `its report shows before and after, the same once it is kept`() {
        val state = TuningState(Made.lockProfile, testNights = emptyList())
        val test = Made.testNights(0.89).single()
        val shown = withNight(everyday, state, test)
        assertEquals(overnight(everyday) to overnight(everyday, 0.89), shown.before.stretches to shown.after.stretches)
        assertTrue(shown.afterMargin!! < shown.beforeMargin!!)
        val again = withNight(everyday, state.copy(testNights = listOf(test)), test)
        assertEquals(shown.before to shown.after, again.before to again.after)
        assertNull(withNight(null, state, null).beforeMargin)
    }

    @Test
    fun `a night's row says how far it drifted`() {
        assertEquals("Drift −12 mg/dL", TuningReading(LocalDateTime.of(2026, 11, 3, 0, 0), 0.8, drift = -12.2).made)
    }
}
