package com.harmonichq.android

import com.harmonichq.android.CarbRatioVerdict.Meal
import com.harmonichq.android.CarbRatioVerdict.Test as RatioTest
import com.harmonichq.android.CarbRatioVerdict.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.util.Random
import kotlin.math.exp
import kotlin.math.sqrt

/** Every number is made up. */
class CarbRatioVerdictTest {
    private val start = Instant.parse("2026-01-01T12:00:00Z")

    /** Meals a day apart that needed 60 g over each of [ratios], with [risk]. */
    private fun meals(ratios: List<Double>, risk: Double? = 5.0) = ratios.mapIndexed { i, r -> Meal(start + Duration.ofDays(i.toLong()), 60.0, 60 / r, risk?.plus(i % 2)) }

    private fun around(ratio: Double, count: Int, risk: Double? = 5.0) = meals(List(count) { ratio * if (it % 2 == 0) 0.9 else 1.1 }, risk)

    @Test
    fun `better when meals need the new ratio and the risk is the same`() {
        val r = CarbRatioVerdict.of(10.0, 12.0, around(10.0, 20), around(12.5, 60))
        assertEquals(Verdict.BETTER, r.verdict)
        assertTrue("it stops as soon as it is sure, after ${r.meals}", r.meals in 5..59)
        assertTrue("${r.low}", r.low!! > 11)
        assertEquals(start + Duration.ofDays(r.meals - 1L), r.at)
    }

    @Test
    fun `worse when meals need the old ratio, for a change either way`() {
        assertEquals(Verdict.WORSE, CarbRatioVerdict.of(10.0, 12.0, around(10.0, 20), around(9.5, 60)).verdict)
        assertEquals(Verdict.WORSE, CarbRatioVerdict.of(12.0, 10.0, around(10.0, 20), around(12.5, 60)).verdict)
        assertEquals(Verdict.BETTER, CarbRatioVerdict.of(12.0, 10.0, around(10.0, 20), around(9.5, 60)).verdict)
    }

    @Test
    fun `still measuring halfway between, and with nothing or one meal`() {
        assertEquals(Verdict.STILL_MEASURING, CarbRatioVerdict.of(10.0, 12.0, around(10.0, 20), around(11.0, 200)).verdict)
        val one = CarbRatioVerdict.of(10.0, 12.0, around(10.0, 20), around(20.0, 1))
        assertEquals(Verdict.STILL_MEASURING, one.verdict)
        assertNull(one.low)
        val none = CarbRatioVerdict.of(10.0, 12.0, emptyList(), emptyList())
        assertEquals(Verdict.STILL_MEASURING, none.verdict)
        assertNull(none.ratio)
    }

    @Test
    fun `a clearly higher risk is worse, whatever the ratio`() {
        assertEquals(Verdict.WORSE, CarbRatioVerdict.of(10.0, 12.0, around(10.0, 30), around(12.5, 60, risk = 14.0)).verdict)
    }

    @Test
    fun `a risk that only seems higher holds Better back`() {
        // Every other meal at 8 or 0.5 before, and a little higher since.
        fun uneven(ratio: Double, count: Int, more: Double) = around(ratio, count).mapIndexed { i, m -> m.copy(risk = (if (i % 2 == 0) 0.5 else 8.0) + more) }
        val held = CarbRatioVerdict.of(10.0, 12.0, uneven(10.0, 30, 0.0), uneven(12.5, 30, 1.5))
        assertEquals(Verdict.STILL_MEASURING, held.verdict)
        assertTrue("sure of the ratio all the same", held.low!! > 11)
        assertEquals(Verdict.BETTER, CarbRatioVerdict.of(10.0, 12.0, uneven(10.0, 30, 0.0), uneven(12.5, 30, 0.0)).verdict)
    }

    @Test
    fun `tests alone settle it, and each is worth more than a small meal`() {
        fun tests(count: Int) = List(count) { RatioTest(start + Duration.ofDays(it.toLong()), 20.0, 20 / (13.0 * if (it % 2 == 0) 0.9 else 1.1)) }
        val alone = CarbRatioVerdict.of(10.0, 12.0, emptyList(), emptyList(), tests(40))
        assertEquals(Verdict.BETTER, alone.verdict)
        assertEquals(0, alone.meals)
        val byMeals = CarbRatioVerdict.of(10.0, 12.0, emptyList(), around(13.0, 40, risk = null)).meals
        assertTrue("${alone.tests} tests, $byMeals meals", alone.tests < byMeals)
    }

    @Test
    fun `the risk index is none at its middle, and counts a low for more than a high as far off`() {
        val hour = Duration.ofHours(1)
        assertEquals(0.0, CarbRatioVerdict.risk(List(12) { 112.5 }, hour)!!, 0.01)
        assertTrue(CarbRatioVerdict.risk(List(12) { 60.0 }, hour)!! > 2 * CarbRatioVerdict.risk(List(12) { 165.0 }, hour)!!)
        // By hand: ln 50 = 3.912, to the 1.084 is 4.387; 1.509 x (4.387 - 5.381) = -1.500; ten times its square is 22.5.
        assertEquals(22.5, CarbRatioVerdict.risk(List(12) { 50.0 }, hour)!!, 0.1)
        assertNull(CarbRatioVerdict.risk(List(8) { 112.5 }, hour))
    }

    @Test
    fun `insulin from before a meal is what the suggestions' curve has left of it`() {
        val boluses = listOf(start - Duration.ofHours(1) to 2.0, start - Duration.ofHours(5) to 9.0, start to 6.0)
        assertEquals(0.96, CarbRatioVerdict.unitsFromBefore(boluses, start), 1e-9)
    }

    /**
     * How often it is wrong when it looks after every meal, for 400 meals: about a year and a half. What a meal needs varies as ADR 311 has it, by a lopsided amount,
     * and the risk is as uneven. Prints the table in the ADR.
     */
    @Test
    fun `few false verdicts over many looks`() {
        // How far the truth is from the old ratio, in steps of the change: 0 is the old ratio and 1 the new one.
        val rates = listOf(0.0, 0.5, 1.0, 2.0).associateWith { simulate(it) }
        rates.forEach { (truth, r) -> println("SIM truth at $truth: $r") }
        assertTrue("${rates[0.0]}", rates.getValue(0.0).better <= 0.05)
        assertTrue("${rates[0.5]}", rates.getValue(0.5).run { better + worse } <= 0.10)
        assertTrue("${rates[1.0]}", rates.getValue(1.0).worse <= 0.06)
        assertTrue("it does get there: ${rates[2.0]}", rates.getValue(2.0).better > 0.9)
        val tested = simulate(1.0, bias = 0.0, tests = true)
        println("SIM tests only, truth at 1.0: $tested")
        listOf(-0.1, -0.05, 0.05).forEach { println("SIM truth at the new ratio, everything read ${it * 100} % off: ${simulate(1.0, it)}") }
    }

    private data class Rates(val better: Double, val worse: Double, val still: Double, val usualCount: Int?)

    private fun simulate(truth: Double, bias: Double = 0.0, tests: Boolean = false, runs: Int = 1000, count: Int = 400): Rates {
        val random = Random(311)
        val ratio = 10.0 + truth
        fun lopsided(by: Double) = exp(by * random.nextGaussian() - by * by / 2)
        fun meal(i: Int): Meal {
            val carbs = 30 + 90 * random.nextDouble()
            return Meal(start + Duration.ofHours(12L * i), carbs, carbs / (ratio * (1 + bias)) * lopsided(0.17 * sqrt(130 / carbs)), 5 * lopsided(0.8))
        }
        val results = List(runs) {
            if (tests) CarbRatioVerdict.of(10.0, 11.0, emptyList(), emptyList(), List(count) { RatioTest(start + Duration.ofDays(it.toLong()), 20.0, 20 / ratio * lopsided(0.17)) })
            else CarbRatioVerdict.of(10.0, 11.0, List(60, ::meal), List(count, ::meal))
        }
        fun share(verdict: Verdict) = results.count { it.verdict == verdict } / runs.toDouble()
        return Rates(share(Verdict.BETTER), share(Verdict.WORSE), share(Verdict.STILL_MEASURING), results.map { if (it.verdict == Verdict.STILL_MEASURING) Int.MAX_VALUE else it.meals + it.tests }.sorted()[runs / 2].takeIf { it < Int.MAX_VALUE })
    }
}
