package com.harmonichq.android

import com.harmonichq.android.CarbRatio.Outcome
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a carb ratio round comes to, by made-up readings. */
class CarbRatioTest {
    private val bolusAt = Instant.parse("2026-12-03T14:40:00Z")

    /** Readings every five minutes from 40 minutes before the bolus until three hours after it. */
    private fun outcome(without: Set<Int> = emptySet(), glucose: (Int) -> Double?) =
        CarbRatio.outcome((-40..180 step 5).filter { it !in without }.map { CarbRise.Point(bolusAt + Duration.ofMinutes(it.toLong()), glucose(it)) }, bolusAt)

    private fun meal(before: (Int) -> Double, after: (Int) -> Double) = { m: Int -> if (m <= 0) before(m) else if (m < 150) 160.0 else after(m) }
    private fun change(o: Outcome) = (o as Outcome.Level).change

    @Test
    fun `level before and after is the change between`() {
        assertEquals(Outcome.Level(118.0, 131.0, 13.0), outcome(glucose = meal({ 118.0 }, { 131.0 })))
    }

    @Test
    fun `a rise before the bolus is taken off and a fall is left on, for either would ask for more insulin`() {
        assertEquals("2 an hour over three", 13.0 - 6.0, change(outcome(glucose = meal({ 118 + it / 30.0 }, { 131.0 }))), 0.1)
        assertEquals(13.0, change(outcome(glucose = meal({ 118 - it / 30.0 }, { 131.0 }))), 0.1)
    }

    @Test
    fun `the end is read as the lower of its line and its mean`() {
        assertEquals("falling: where it has come to", 10.0, change(outcome(glucose = meal({ 118.0 }, { 128 + (180 - it) / 5.0 }))), 0.1)
        assertEquals("rising: the mean", 13.0, change(outcome(glucose = meal({ 118.0 }, { 128 + (it - 150) / 5.0 }))), 0.1)
    }

    @Test
    fun `moving before or after is not counted`() {
        assertEquals(Outcome.NotSteady, outcome(glucose = meal({ 118 + it / 2.0 }, { 131.0 })))
        assertEquals(Outcome.NotLevel, outcome(glucose = meal({ 118.0 }, { 131 + (it - 150) / 2.0 })))
    }

    @Test
    fun `one missed reading is none, and two are`() {
        val level = meal({ 118.0 }, { 131.0 })
        assertTrue(outcome(setOf(165), level) is Outcome.Level)
        assertTrue(outcome(setOf(-15), level) is Outcome.Level)
        assertEquals(Outcome.NoReading, outcome(setOf(160, 165), level))
        assertEquals(Outcome.NoReading, outcome(setOf(-15, -10), level))
        assertEquals("under 40, and over 400", listOf(Outcome.NoReading, Outcome.NoReading), listOf(39.0, null).map { off -> outcome { if (it == 170) off else level(it) } })
    }

    @Test
    fun `the units are the bolus's that has acted, and the change's by the correction factor`() {
        val level = CarbRatio.units(2.0, 0.0, 40.0)!!
        assertEquals("a little is still to act", 1.94, level, 0.01)
        assertEquals(level + 0.25, CarbRatio.units(2.0, 10.0, 40.0)!!, 1e-9)
        assertEquals(level - 0.25, CarbRatio.units(2.0, -10.0, 40.0)!!, 1e-9)
    }

    @Test
    fun `a rise counts up to half the bolus and a fall up to a quarter`() {
        assertNotNull(CarbRatio.units(2.0, 40.0, 40.0)); assertNull(CarbRatio.units(2.0, 41.0, 40.0))
        assertNotNull(CarbRatio.units(2.0, -20.0, 40.0)); assertNull(CarbRatio.units(2.0, -21.0, 40.0))
    }

    @Test
    fun `a correction in the bolus with a correction factor that is too high does not count`() {
        // 20 g at 10 and 130 mg/dL at 40 are 5.25 U. By a true 30 glucose falls 93.
        assertNull(CarbRatio.units(5.25, -93.0, 40.0))
    }

    private fun kept(change: Double?, factor: Double?) = Reading(
        ReadingSource.CARB_RATIO_ROUND, TuningSetting.CARB_RATIO, 20 / CarbRatio.units(2.0, 12.0, 40.0)!!, ReadingUnit.GRAMS_PER_UNIT, 1.0, bolusAt,
        correctionFactor = factor, grams = 20.0, units = 2.0, from = 118.0, to = 131.0, change = change,
    )

    @Test
    fun `a kept test is worked out again by the correction factor known now`() {
        val at50 = 20 / CarbRatio.units(2.0, 12.0, 50.0)!!
        assertEquals(at50, CarbRatio.reading(kept(12.0, 40.0), ZoneOffset.UTC, 50.0)!!.value, 1e-9)
        assertEquals("its change from what else it was kept with", at50, CarbRatio.reading(kept(null, 40.0), ZoneOffset.UTC, 50.0)!!.value, 1e-9)
        assertEquals("with none known now, its own", kept(12.0, 40.0).value, CarbRatio.reading(kept(12.0, 40.0), ZoneOffset.UTC, null)!!.value, 1e-9)
        assertNull("12 at 11 a unit is over half of 2 units", CarbRatio.reading(kept(12.0, 40.0), ZoneOffset.UTC, 11.0))
    }
}
