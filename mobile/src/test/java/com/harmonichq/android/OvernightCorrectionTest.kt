package com.harmonichq.android

import com.harmonichq.android.OvernightCorrection.Outcome
import com.harmonichq.suggestions.ForecastSuggestion
import java.time.Duration
import java.time.Instant
import kotlin.math.cos
import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An overnight correction's numbers, over made-up nights. */
class OvernightCorrectionTest {
    private val bolusAt = Instant.parse("2026-12-10T23:00:00Z")
    private val morning = Instant.parse("2026-12-11T06:00:00Z")

    /** Glucose every five minutes from an hour before the bolus, by the hours since it. */
    private fun night(until: Instant = morning, glucose: (Double) -> Double?) =
        (-60L..Duration.between(bolusAt, until).toMinutes() step 5).map { m -> CarbRise.Point(bolusAt + Duration.ofMinutes(m), glucose(m / 60.0)) }

    /** What [units] have done, at a [factor], by so many hours. */
    private fun fallen(hours: Double, units: Double = 2.5, factor: Double = 45.0) = if (hours <= 0) 0.0 else units * factor * (1 - ForecastSuggestion.shareStillToAct(hours * 60))
    private fun outcome(until: Instant = morning, glucose: (Double) -> Double?) = OvernightCorrection.outcome(night(until, glucose), bolusAt, until)
    private fun basal(at: Instant, programmed: Double = 0.85, given: Double = programmed) = OvernightBasal.Basal(at, programmed, temporary = false, stopped = given == 0.0, suspended = false, given = given)

    @Test
    fun `a clean night gives the drop its insulin made`() {
        val drop = outcome { 236 - fallen(it) } as Outcome.Drop
        assertEquals(236.0, drop.before, 0.5)
        assertEquals(112.5, drop.before - drop.after, 1.0)
        assertEquals(45.0, OvernightCorrection.factor(drop, 2.5, 47.0)!!, 0.5)
    }

    @Test
    fun `glucose that moved at the bolus, rose again or was still falling gives none`() {
        assertEquals(Outcome.NotSteady, outcome { if (it <= 0) 236 - 30 * it else 236 - fallen(it) })
        assertEquals("a late meal", Outcome.NotLevel, outcome { 236 - fallen(it) + if (it > 2) 40 * (1 - exp(-(it - 2))) else 0.0 })
        assertEquals("it rises first", Outcome.NotLevel, outcome { 236 - fallen(it) + if (it > 0) 60 * minOf(it / 0.5, 1.0) else 0.0 })
        assertEquals("still falling", Outcome.NotLevel, outcome { 236 - fallen(it) - if (it > 5) 14 * (it - 5) else 0.0 })
        assertTrue("a sensor's wander", outcome { 236 - fallen(it) + 4 * cos(it * 3) } is Outcome.Drop)
    }

    @Test
    fun `a hole of over 30 minutes, or a sensor that said only LOW or HIGH, is no reading`() {
        assertEquals(Outcome.NoReading, OvernightCorrection.outcome(night { 236 - fallen(it) }.filterNot { it.at > bolusAt + Duration.ofHours(3) && it.at < bolusAt + Duration.ofMinutes(215) }, bolusAt, morning))
        assertTrue(OvernightCorrection.outcome(night { 236 - fallen(it) }.filterNot { it.at > bolusAt + Duration.ofHours(3) && it.at < bolusAt + Duration.ofMinutes(210) }, bolusAt, morning) is Outcome.Drop)
        assertEquals(Outcome.NoReading, outcome { if (it in 1.0..1.05) null else 236 - fallen(it) })
        assertEquals(Outcome.NoReading, outcome { if (it in 4.0..4.05) 39.0 else 236 - fallen(it) })
        assertEquals("no half hour at the end", Outcome.NoReading, OvernightCorrection.outcome(night { 236 - fallen(it) }.filter { it.at < morning - Duration.ofMinutes(25) }, bolusAt, morning))
    }

    @Test
    fun `the units are all that was at work`() {
        val start = bolusAt - Duration.ofMinutes(10)
        val steady = listOf(basal(start - Duration.ofHours(3)))
        fun units(basal: List<OvernightBasal.Basal> = steady, automatic: List<Pair<Instant, Double>> = emptyList()) = OvernightCorrection.units(2.5, automatic, basal, start, bolusAt, morning)
        assertEquals(2.5, units(), 1e-9)
        assertEquals("Control-IQ's own bolus", 3.0, units(automatic = listOf(bolusAt + Duration.ofMinutes(5) to 0.5)), 1e-9)
        assertEquals("one before his has begun to act", 2.5 + 0.5 * ForecastSuggestion.shareStillToAct(8.0), units(automatic = listOf(bolusAt - Duration.ofMinutes(8) to 0.5)), 1e-9)
        assertEquals("more basal than programmed", 2.5 + 0.5, units(steady + basal(bolusAt, given = 1.85) + basal(bolusAt + Duration.ofMinutes(30))), 1e-9)
        assertEquals("less", 2.5 - 0.425, units(steady + basal(bolusAt, given = 0.0) + basal(bolusAt + Duration.ofMinutes(30))), 1e-9)
        val hour = listOf(basal(start - Duration.ofHours(3)), basal(start - Duration.ofMinutes(60), given = 1.85), basal(start - Duration.ofMinutes(30)))
        assertEquals("more before Start is left out, which reads high", 2.5, units(hour), 1e-9)
        val missed = listOf(basal(start - Duration.ofHours(3)), basal(start - Duration.ofMinutes(14), given = 0.0), basal(start))
        assertEquals("less before Start is taken off", 2.5 - 0.85 * 14 / 60 * ForecastSuggestion.shareStillToAct(24.0), units(missed), 1e-9)
    }

    @Test
    fun `too small a drop, or far less than expected, gives no factor`() {
        fun factor(drop: Double, units: Double, known: Double) = OvernightCorrection.factor(Outcome.Drop(236.0, 236 - drop), units, known)
        assertNull(factor(39.0, 1.0, 45.0))
        assertNotNull(factor(40.0, 1.0, 45.0))
        assertNull("under three quarters of what is known", factor(84.0, 2.5, 45.0))
        assertNotNull(factor(85.0, 2.5, 45.0))
        assertNotNull("far more is the safe way to err", factor(200.0, 2.5, 45.0))
        assertNull(factor(60.0, 0.0, 45.0))
    }

    private fun reading(factor: Double) = Reading(ReadingSource.OVERNIGHT_CORRECTION_ROUND, TuningSetting.CORRECTION_FACTOR, factor, ReadingUnit.MGDL_PER_UNIT, 1.0, bolusAt)

    private fun estimate(readings: List<Reading>) = CorrectionFactorEstimate.of(readings) { null }!!

    /** What makes glucose rise besides, by the hours since the bolus, for sizes in mg/dL. */
    private val rises = mapOf<String, (Double, Double) -> Double>(
        "a steady rise, before the bolus too" to { h, size -> size / 5 * h },
        "a steady rise from the bolus on" to { h, size -> size / 5 * h.coerceAtLeast(0.0) },
        "a meal still digesting" to { h, size -> size * (1 - exp(-h / 1.5)) },
        "food at the bolus" to { h, size -> size * (1 - exp(-h.coerceAtLeast(0.0) / 1.5)) },
        "fast carbs at the bolus" to { h, size -> size * (1 - exp(-h.coerceAtLeast(0.0) / 0.75)) },
        "food an hour after it" to { h, size -> size * (1 - exp(-(h - 1).coerceAtLeast(0.0))) },
        "a rise at dawn" to { h, size -> size / 2 * (h - 3).coerceAtLeast(0.0) },
    )

    /** Every night of the sweep that counts, [each] with its name, the factor it read and the true one, which is the one known. */
    private fun sweep(each: (String, Double, Double) -> Unit) {
        for (hours in listOf(5L, 7L)) for (slower in listOf(1.0, 1.4)) for (factor in listOf(30.0, 45.0, 60.0, 80.0)) for (units in listOf(0.8, 1.2, 1.8, 2.5, 4.0)) {
            if (units * factor !in 45.0..180.0) continue
            for ((name, rise) in rises) for (size in 0..120 step 2) {
                val drop = outcome(bolusAt + Duration.ofHours(hours)) { 260 - fallen(it / slower, units, factor) + rise(it, size.toDouble()) } as? Outcome.Drop ?: continue
                each("$name of $size over $hours h at $factor and $units U, insulin $slower times as slow", OvernightCorrection.factor(drop, units, factor) ?: continue, factor)
            }
        }
    }

    /** The figures in the ADR's Limits. Too low is the way that asks for more insulin. */
    @Test
    fun `nothing that raises glucose takes a night that counts under 75 percent of the factor known, or makes nights suggest a stronger one`() {
        var worst = 1.0
        var counted = 0
        sweep { night, read, factor ->
            counted++
            worst = minOf(worst, read / factor)
            assertTrue("$night read $read", read >= factor * 0.75)
            assertTrue(night, estimate(listOf(reading(read))).estimate.includes(factor))
            // The same thing wrong on several nights, against a pump that is right, and with carb-rise tests that say so.
            for (nights in 1..6) for (tests in listOf(0, 4)) {
                val measured = estimate(List(nights) { reading(read) } + List(tests) { reading(factor).copy(source = ReadingSource.CARB_RISE_TEST) })
                measured.step(factor.toInt())?.let { assertTrue("$nights nights, $tests tests, $night: $it", it > factor) }
            }
        }
        assertTrue("$counted nights", counted > 4_000)
        assertEquals("the floor is what holds them", 0.75, worst, 0.005)
    }

    @Test
    fun `the review's two nights do not count`() {
        val fiveHours = bolusAt + Duration.ofHours(5)
        val drift = outcome(fiveHours) { 236 - fallen(it) + 9.5 * it } as Outcome.Drop
        assertEquals("the other rules let it by", 0.72, (drift.before - drift.after) / 2.5 / 45, 0.02)
        assertNull(OvernightCorrection.factor(drift, 2.5, 45.0))
        val food = outcome { 236 - fallen(it) + 33 * (1 - exp(-it.coerceAtLeast(0.0) / 1.0)) } as Outcome.Drop
        assertNull(OvernightCorrection.factor(food, 2.5, 45.0))
    }

    @Test
    fun `what brings glucose down besides reads high`() {
        for (size in 0..10) {
            val drop = outcome { 250 - fallen(it) - size * it.coerceAtLeast(0.0) } as? Outcome.Drop ?: continue
            assertTrue(OvernightCorrection.factor(drop, 2.5, 45.0)!! >= 45 * 0.97)
        }
    }
}
