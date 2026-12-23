package com.harmonichq.android

import com.harmonichq.ui.insights.Estimate
import java.time.Instant
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The correction factor the tuning rounds have measured, in mg/dL per unit: its [estimate], and the value
 * each round gave ([tests]). [withoutNights] is the estimate with the overnight corrections left out, null without a carb-rise test: something unseen can make every night
 * read wrong the same way, so a stronger factor has to hold by that too, and all but the correction factor itself goes by it alone. The method and its reasons are docs/adr/adr-229-correction-factor-estimate.md.
 * [leftOut] are the sources of weak readings that disagree with the rounds, which are in none of it (docs/adr/adr-222-after-test-corrections.md).
 */
internal class CorrectionFactorEstimate private constructor(val estimate: Estimate, val tests: List<Double>, val withoutNights: Estimate?, val leftOut: Set<ReadingSource>) {
    private class Counted(val value: Double, val weight: Double, val source: ReadingSource)

    /**
     * What the pump's [programmed] value should become: one step of 10 % toward the measured one, which it
     * never passes. Null when the range includes [programmed].
     * A lower one, which asks for more insulin, is no lower than [withoutNights] alone makes it, and none when that makes none.
     */
    fun step(programmed: Int): Int? {
        val to = step(programmed, estimate) ?: return null
        return if (to > programmed) to else withoutNights?.let { step(programmed, it) }?.takeIf { it < programmed }?.let { max(it, to) }
    }

    /** Whether the overnight corrections ask for a lower value than [step] gives, or give one where it gives none. */
    fun strongerWaits(programmed: Int) = step(programmed, estimate).let { it != null && it < programmed && it != step(programmed) }

    private fun step(programmed: Int, measured: Estimate): Int? {
        if (measured.includes(programmed.toDouble())) return null
        val step = max(1, programmed / 10)
        return if (measured.value > programmed) min(programmed + step, floor(measured.value).toInt()) else max(programmed - step, ceil(measured.value).toInt())
    }

    companion object {
        /** What one test is taken to be off by, however well a few agree: twelve then come to ±10 %. */
        private const val ONE_TEST_OFF_BY = 0.17

        /** How many times the expected error the range reaches either way: about 95 in 100. */
        private const val REACH = 2.0

        /** The usual distance from the middle, times this, is a standard deviation. */
        private const val DEVIATION = 1.25

        /** The most a reading that is not a round's counts for, in tests. */
        private const val WEAK = 0.25

        /** Fewer weak readings than this from a source do not show that it disagrees. */
        private const val DISAGREE = 3

        private val ROUNDS = setOf(ReadingSource.CARB_RISE_TEST, ReadingSource.OVERNIGHT_CORRECTION_ROUND)

        /** Null until a round has given a reading. A rise per gram is taken times the carb ratio kept with it, or else the one [ratioAt] its time, and left out when neither is known. */
        fun of(readings: List<Reading>, ratioAt: (Instant) -> Double?): CorrectionFactorEstimate? {
            val (nights, others) = readings.partition { it.source == ReadingSource.OVERNIGHT_CORRECTION_ROUND }
            val all = readings.filter { it.setting == TuningSetting.CORRECTION_FACTOR && it.counted }.mapNotNull { r ->
                val value = value(r, ratioAt) ?: return@mapNotNull null
                Counted(value, min(r.weight, if (r.source in ROUNDS) 1.0 else WEAK), r.source)
            }.filter { it.value > 0 && it.weight > 0 }
            val (rounds, weaker) = all.partition { it.source in ROUNDS }
            if (rounds.isEmpty()) return null
            val alone = estimate(rounds, rounds)
            val leftOut = weaker.groupBy { it.source }.filterValues { disagrees(it, alone) }.keys
            val weak = weaker.filter { it.source !in leftOut }
            val share = min(1.0, rounds.sumOf { it.weight } / weak.sumOf { it.weight })
            val counted = rounds + weak.map { Counted(it.value, it.weight * share, it.source) }
            val estimate = estimate(counted, rounds)
            return CorrectionFactorEstimate(estimate, rounds.map { it.value }, if (nights.isEmpty()) estimate else of(others, ratioAt)?.estimate, leftOut)
        }

        /** Whether all of a source's readings are to the same side of what the rounds [alone] give, and their middle one is outside its range. */
        private fun disagrees(source: List<Counted>, alone: Estimate) =
            source.size >= DISAGREE && (source.all { it.value > alone.value } || source.all { it.value < alone.value }) && !alone.includes(median(source))

        /** What the [counted] readings give, never surer than the [rounds] among them are of each other. */
        private fun estimate(counted: List<Counted>, rounds: List<Counted>): Estimate {
            val middle = median(counted)
            // A reading of a quarter of a test's weight is expected to be off by twice as much.
            fun off(by: List<Counted>, least: Double): Double {
                val spread = if (by.size == 1) 0.0 else DEVIATION * by.sumOf { sqrt(it.weight) * abs(it.value - middle) } / (by.size - 1)
                return REACH * max(spread, least) / sqrt(by.sumOf { it.weight })
            }
            // Weak readings that agree never hide how far apart the rounds are.
            val off = max(off(counted, ONE_TEST_OFF_BY * middle), off(rounds, 0.0))
            // The pump holds whole numbers. Rounded outward, the range on screen is the one judged by, and never narrower.
            return Estimate(middle, max(0.0, floor(middle - off)), ceil(middle + off), margin = off / middle * 100)
        }

        /** What [r] alone makes the correction factor, or null when that is not known. */
        fun value(r: Reading, ratioAt: (Instant) -> Double?): Double? = when (r.unit) {
            ReadingUnit.MGDL_PER_UNIT -> r.value
            ReadingUnit.MGDL_PER_GRAM -> (r.carbRatio ?: ratioAt(r.at))?.let { it * r.value }
            ReadingUnit.GRAMS_PER_UNIT, ReadingUnit.MGDL_PER_HOUR -> null
        }

        /** The value with half the weight on each side of it; halfway between two that share the middle. */
        private fun median(counted: List<Counted>): Double {
            val sorted = counted.sortedBy { it.value }
            val half = sorted.sumOf { it.weight } / 2
            var below = 0.0
            sorted.forEachIndexed { i, c ->
                below += c.weight
                if (abs(below - half) < 1e-9) return (c.value + sorted[i + 1].value) / 2
                if (below > half) return c.value
            }
            return sorted.last().value
        }
    }
}
