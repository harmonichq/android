package com.harmonichq.android

import com.harmonichq.suggestions.ForecastSuggestion
import java.time.Duration
import java.time.Instant
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Whether a carb ratio change was for the better: whether what meals needed since is nearer the new ratio than the old one, with the highs
 * and lows after them no worse. Nothing shows it yet. docs/adr/adr-311-carb-ratio-verdict.md has the method, its reasons and what it cannot see.
 */
internal object CarbRatioVerdict {
    enum class Verdict { BETTER, WORSE, STILL_MEASURING }

    /**
     * A meal, or meals too close together to tell apart, with every bolus in the changed hours and under one ratio: the [carbs] eaten, those for a low
     * included, and the [units] they needed. That is the engine's ledger of it (`run_burdens` in its `ic.py`), and [unitsFromBefore]. [risk] is null with too few readings.
     */
    data class Meal(val at: Instant, val carbs: Double, val units: Double, val risk: Double?)

    /** A carb ratio test's grams and the units that would have ended level, by [CarbRatio.units]. */
    data class Test(val at: Instant, val grams: Double, val units: Double)

    /**
     * What the meals and tests up to [at] came to. [ratio] is what they needed, and [low] to [high] the range it is in, which holds however often one looks: null while there is no end to it.
     * [riskBefore] and [riskAfter] are the usual meal's.
     */
    data class Result(
        val verdict: Verdict, val at: Instant?, val meals: Int, val tests: Int, val ratio: Double?, val low: Double?, val high: Double?,
        val riskBefore: Double?, val riskAfter: Double?,
    )

    /**
     * Looks after each of [after] and [tests], in the order they came, and stops at the first that settles it: a verdict once given stands.
     * [before] are the meals under the [old] ratio, for their risk alone.
     */
    fun of(old: Double, new: Double, before: List<Meal>, after: List<Meal>, tests: List<Test> = emptyList()): Result {
        val risksBefore = Spread().apply { before.forEach { m -> m.risk?.let { add(sqrt(it)) } } }
        val risksAfter = Spread()
        val needed = Spread()
        var meals = 0
        fun look(at: Instant?, tested: Int): Result {
            val off = needed.within(needed.weight, PRIOR_GRAMS, needed.count - 1)
            val least = needed.mean - off
            val most = needed.mean + off
            // Units a gram: the most units are the lowest ratio.
            val low = if (most.isFinite()) 1 / most else null
            val high = if (most.isFinite() && least > 0) 1 / least else null
            val middle = (old + new) / 2
            val above = low != null && low > middle
            val below = high != null && high < middle
            val nearerNew = if (new > old) above else below
            val nearerOld = if (new > old) below else above
            val verdict = when {
                nearerOld || risksAfter.clearlyOver(risksBefore) -> Verdict.WORSE
                nearerNew && !risksAfter.seemsOver(risksBefore) -> Verdict.BETTER
                else -> Verdict.STILL_MEASURING
            }
            fun Spread.usual() = if (count == 0) null else mean * mean
            return Result(verdict, at, meals, tested, if (needed.count == 0) null else 1 / needed.mean, low, high, risksBefore.usual(), risksAfter.usual())
        }
        var result = look(null, 0)
        val inOrder = after.map { it.at to it } + tests.map { it.at to it }
        for ((at, one) in inOrder.sortedBy { it.first }) {
            when (one) {
                is Meal -> {
                    meals++
                    needed.add(one.units / one.carbs, one.carbs)
                    one.risk?.let { risksAfter.add(sqrt(it)) }
                }
                is Test -> needed.add(one.units / one.grams, TEST_GRAMS)
            }
            result = look(at, needed.count - meals)
            if (result.verdict != Verdict.STILL_MEASURING) break
        }
        return result
    }

    /**
     * The blood glucose risk index, lows and highs together (LBGI + HBGI), of the [readings] in mg/dL from the first bolus to five hours after the last, [span] in all.
     * Null when under seven in ten are there.
     */
    fun risk(readings: List<Double>, span: Duration): Double? {
        if (readings.isEmpty() || readings.size < ENOUGH * span.toMinutes() / 5) return null
        return readings.sumOf { 10 * (1.509 * (ln(max(it, LOWEST)).pow(1.084) - 5.381)).pow(2) } / readings.size
    }

    /** The units of [boluses], each with when it was given, that were still to act [at] a meal: the engine's ledger does not count them. */
    fun unitsFromBefore(boluses: List<Pair<Instant, Double>>, at: Instant): Double =
        boluses.filter { it.first < at }.sumOf { (given, units) -> units * ForecastSuggestion.shareStillToAct(Duration.between(given, at).toMillis() / 60_000.0) }

    /** Values with weights: a value of twice the weight is taken to vary half as much, in squares. */
    private class Spread {
        var count = 0; private set
        var weight = 0.0; private set
        var mean = 0.0; private set
        private var squares = 0.0

        fun add(value: Double, by: Double = 1.0) {
            count++
            weight += by
            val from = value - mean
            mean += from * by / weight
            squares += by * from * (value - mean)
        }

        /**
         * How far off a mean may be that is worth [information] in weight, by this spread, of [freedom] degrees. It holds at every look at once, for
         * [ODDS] to 1: the t-test's confidence sequence with a normal prior worth [prior]. Infinite while it has no end.
         */
        fun within(information: Double, prior: Double, freedom: Int, others: Double = 0.0): Double {
            if (freedom < 1) return Double.POSITIVE_INFINITY
            val share = prior / (information + prior)
            val reach = (ODDS / sqrt(share)).pow(2.0 / (freedom + 1))
            if (share * reach >= 1) return Double.POSITIVE_INFINITY
            return sqrt((squares + others) * (reach - 1) / (1 - share * reach) / information)
        }

        /** Whether the mean is over [other]'s, sure however often one looks. */
        fun clearlyOver(other: Spread): Boolean =
            count > 0 && other.count > 0 && mean - other.mean > within(both(other), PRIOR_MEALS, count + other.count - 2, other.squares)

        /** Whether it is over it by more than its standard error. */
        fun seemsOver(other: Spread): Boolean {
            val freedom = count + other.count - 2
            return count > 0 && other.count > 0 && freedom > 0 && mean - other.mean > sqrt((squares + other.squares) / freedom / both(other))
        }

        private fun both(other: Spread) = weight * other.weight / (weight + other.weight)
    }

    /** How sure it has to be: 20 to 1, so that in 100 changes with nothing between the two ratios no more than about 5 are ever judged by it. */
    private const val ODDS = 20.0

    /** A test is off by 17 % (docs/adr/adr-229-correction-factor-estimate.md), as everyday meals of this many grams together are. */
    private const val TEST_GRAMS = 130.0

    /** Where the range is at its narrowest for what it holds: it stays true with any other number, and only takes longer. */
    private const val PRIOR_GRAMS = 1000.0
    private const val PRIOR_MEALS = 6.0

    private const val ENOUGH = 0.7

    /** The index is of 20 mg/dL and up. */
    private const val LOWEST = 20.0
}
