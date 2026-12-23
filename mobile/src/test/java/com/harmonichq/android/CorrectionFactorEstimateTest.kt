package com.harmonichq.android

import com.harmonichq.android.ReadingSource.CARB_RISE_TEST
import com.harmonichq.android.ReadingSource.FOLLOW_UP_CORRECTION
import com.harmonichq.android.ReadingSource.OVERNIGHT_CORRECTION_ROUND
import com.harmonichq.ui.insights.Estimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.roundToInt

/** The correction factor from made-up readings, each worked out by hand from docs/adr/adr-229-correction-factor-estimate.md. */
class CorrectionFactorEstimateTest {
    private val at = Instant.parse("2026-01-05T15:00:00Z")

    private fun reading(value: Double, source: ReadingSource = CARB_RISE_TEST, unit: ReadingUnit = ReadingUnit.MGDL_PER_UNIT, weight: Double = 1.0, at: Instant = this.at) =
        Reading(source, TuningSetting.CORRECTION_FACTOR, value, unit, weight, at)

    private fun tests(vararg values: Int) = values.map { reading(it.toDouble()) }

    private fun of(readings: List<Reading>, ratio: Double? = 10.0) = CorrectionFactorEstimate.of(readings) { ratio }

    private fun range(readings: List<Reading>) = of(readings)!!.estimate.let { listOf(it.lo.toInt(), it.value.roundToInt(), it.hi.toInt()) }

    @Test
    fun `no readings give nothing`() = assertNull(of(emptyList()))

    @Test
    fun `one test is taken as 34 percent either way`() {
        val one = of(tests(40))!!
        assertEquals(Estimate(40.0, 26.0, 54.0, margin = 34.0), one.estimate) // 40 ± 13.6, outward
        assertEquals(listOf(40.0), one.tests)
    }

    @Test
    fun `a rise per gram counts times the carb ratio at the time it was read`() {
        val later = at.plusSeconds(3600)
        val rises = listOf(reading(4.0, unit = ReadingUnit.MGDL_PER_GRAM), reading(5.0, unit = ReadingUnit.MGDL_PER_GRAM, at = later))
        val measured = CorrectionFactorEstimate.of(rises) { if (it == later) 8.0 else 10.0 }!!
        assertEquals(listOf(40.0, 40.0), measured.tests)
        assertNull("the carb ratio is not known", of(rises, ratio = null))
    }

    @Test
    fun `tests that agree narrow with their number, and twelve fill the bar`() {
        assertEquals(listOf(30, 38, 46), range(tests(38, 38, 38))) // 34 / √3 is 19.6 %
        assertEquals(20, of(tests(38, 38, 38))!!.estimate.margin!!.roundToInt())
        assertTrue(of(tests(*IntArray(11) { 40 }))!!.estimate.margin!! > 10)
        assertTrue(of(tests(*IntArray(12) { 40 }))!!.estimate.margin!! < 10)
    }

    @Test
    fun `tests that disagree widen it`() {
        // Median 40; off by 10, 0 and 20, so 1.25 x 30 / 2 is 18.75, and twice that over √3 is 21.65.
        assertEquals(listOf(18, 40, 62), range(tests(30, 40, 60)))
    }

    @Test
    fun `one wild test does not move the middle`() {
        assertEquals(40.0, of(tests(38, 39, 40, 41, 120))!!.estimate.value, 0.0)
        assertEquals("nothing is under none", 0.0, of(tests(20, 200))!!.estimate.lo, 0.0)
    }

    @Test
    fun `weak readings alone give nothing`() {
        assertNull(of(List(30) { reading(40.0, FOLLOW_UP_CORRECTION) }))
        assertNull(of(listOf(reading(40.0).copy(counted = false), reading(40.0, FOLLOW_UP_CORRECTION))))
    }

    @Test
    fun `a weak reading adds a quarter of a test, whatever weight it was kept with`() {
        val margin = of(tests(40) + reading(40.0, FOLLOW_UP_CORRECTION, weight = 1.0))!!.estimate.margin!!
        assertEquals(30.41, margin, 0.01) // 34 / √1.25
        assertEquals(32.42, of(tests(40) + reading(40.0, FOLLOW_UP_CORRECTION, weight = 0.1))!!.estimate.margin!!, 0.01) // 34 / √1.1
        assertEquals("they are not tests", 1, of(tests(40) + reading(40.0, FOLLOW_UP_CORRECTION))!!.tests.size)
    }

    @Test
    fun `weak readings together count for no more than the tests`() {
        val many = of(tests(40) + List(100) { reading(40.0, FOLLOW_UP_CORRECTION) })!!.estimate
        assertEquals(24.04, many.margin!!, 0.01) // 34 / √2
        assertEquals("the median is halfway", 45.0, of(tests(40) + List(100) { reading(50.0, FOLLOW_UP_CORRECTION) })!!.estimate.value, 0.0)
    }

    @Test
    fun `weak readings that all lie to one side, with their middle one outside the tests' range, are left out`() {
        val low = List(3) { reading(20.0, FOLLOW_UP_CORRECTION) } // one test of 40 is 26 to 54
        val with = of(tests(40) + low)!!
        assertEquals(setOf(FOLLOW_UP_CORRECTION), with.leftOut)
        assertEquals(of(tests(40))!!.estimate, with.estimate)
        assertEquals(of(tests(40))!!.estimate, with.withoutNights)
        assertEquals("above it too", setOf(FOLLOW_UP_CORRECTION), of(tests(40) + List(3) { reading(60.0, FOLLOW_UP_CORRECTION) })!!.leftOut)
    }

    @Test
    fun `without the nights, they are held against the carb-rise tests alone`() {
        // With the nights the tests give 60, 47 to 73, and 40 disagrees; the one test alone is 26 to 54.
        val both = of(tests(40) + nights(60, 60, 60, 60) + List(3) { reading(39.0, FOLLOW_UP_CORRECTION) })!!
        assertEquals(setOf(FOLLOW_UP_CORRECTION), both.leftOut)
        assertEquals(of(tests(40) + List(3) { reading(39.0, FOLLOW_UP_CORRECTION) })!!.estimate, both.withoutNights)
        assertEquals(39.0, both.withoutNights!!.value, 1.0)
    }

    @Test
    fun `they count while there are two, while one is to the other side, or while their middle one is in the range`() {
        fun leftOut(vararg values: Double) = of(tests(40) + values.map { reading(it, FOLLOW_UP_CORRECTION) })!!.leftOut
        assertEquals(emptySet<ReadingSource>(), leftOut(20.0, 20.0))
        assertEquals(emptySet<ReadingSource>(), leftOut(20.0, 20.0, 20.0, 41.0))
        assertEquals("one at the tests' own value is to no side", emptySet<ReadingSource>(), leftOut(20.0, 20.0, 20.0, 40.0))
        assertEquals(emptySet<ReadingSource>(), leftOut(20.0, 30.0, 30.0))
        assertEquals(setOf(FOLLOW_UP_CORRECTION), leftOut(20.0, 20.0, 30.0))
    }

    @Test
    fun `weak readings that agree never hide how far apart the tests are`() {
        val apart = tests(30, 40, 60)
        assertEquals(listOf(18, 40, 62), range(apart + List(12) { reading(40.0, FOLLOW_UP_CORRECTION) }))
        assertEquals(of(apart)!!.estimate.margin!!, of(apart + List(12) { reading(40.0, FOLLOW_UP_CORRECTION) })!!.estimate.margin!!, 1e-9)
    }

    @Test
    fun `the carb ratio kept with a reading comes before today's`() {
        val kept = reading(4.0, unit = ReadingUnit.MGDL_PER_GRAM).copy(carbRatio = 9.0)
        assertEquals(listOf(36.0), of(listOf(kept))!!.tests)
        assertEquals("today's is not needed", listOf(36.0), of(listOf(kept), ratio = null)!!.tests)
    }

    @Test
    fun `an overnight correction round measures it too`() {
        assertEquals(1, of(listOf(reading(40.0, OVERNIGHT_CORRECTION_ROUND)))!!.tests.size)
        assertNull(of(listOf(reading(40.0, OVERNIGHT_CORRECTION_ROUND, weight = 0.0))))
    }

    // What it suggests

    private fun nights(vararg values: Int) = values.map { reading(it.toDouble(), OVERNIGHT_CORRECTION_ROUND) }

    private val measured = of(tests(38, 38, 38))!! // 30 to 46

    @Test
    fun `a programmed value in the range is left alone, its ends included`() {
        for (programmed in listOf(30, 34, 46)) assertNull(measured.step(programmed))
        assertTrue(measured.estimate.includes(30.0))
        assertFalse(measured.estimate.includes(29.0))
    }

    @Test
    fun `one outside it moves one 10 percent step, never more`() {
        assertEquals(22, measured.step(20))
        assertEquals(27, measured.step(25)) // 27.5 is more than the pump's whole numbers can hold
        assertEquals(54, measured.step(60))
        assertEquals("the smallest the pump has", 6, measured.step(5))
    }

    @Test
    fun `the step stops at the measured value`() {
        val tight = of(List(100) { reading(41.6) })!! // 40 to 44
        assertEquals(41, tight.step(39)) // 42.9 would pass 41.6
        assertEquals(42, tight.step(45)) // 40.5 would pass it
    }

    @Test
    fun `overnight corrections alone never ask for more insulin, however many agree, and can ask for less`() {
        for (count in 1..12) {
            val nights = of(nights(*IntArray(count) { 30 }))!!
            assertNull("nothing without them", nights.withoutNights)
            for (programmed in 30..90) assertNull(nights.step(programmed))
            assertEquals(16, nights.step(15))
            assertEquals(listOf(true, false, false), listOf(90, 31, 15).map(nights::strongerWaits))
        }
    }

    @Test
    fun `with them a step to more insulin is no longer than it is with them left out`() {
        val without = tests(*IntArray(16) { 46 }, *IntArray(14) { 40 }) // 46, 43 to 49
        assertEquals(46, of(without)!!.step(50))
        val both = of(without + nights(40, 40, 40))!!
        assertEquals("the middle has moved", 40.0, both.estimate.value, 0.0)
        assertEquals(46, both.step(50))
        assertTrue("shortened, from 45", both.strongerWaits(50))
        assertFalse(of(without)!!.strongerWaits(50))
    }
}
