package com.harmonichq.analysis.estimates

import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.rows.basalAtPumpStep
import java.math.BigInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What the measured basal rate says of the set one. [moves] is whether it is a change to make. */
enum class Verdict(val text: String, val moves: Boolean = false) {
    NO_DATA("no data"),
    NO_BASELINE("no baseline"),
    NO_CHANGE("no change"),
    INSUFFICIENT("insufficient evidence"),
    RAISE("raise", true),
    LOWER("lower", true),
    CAPPED_RAISE("capped (raise)", true),
    CAPPED_LOWER("capped (lower)", true),
    LOWS_LOWER("lower (recurring lows)", true),
}

/** A basal [rate], and why. Only where the [verdict] moves is the rate one to set. */
data class BasalStep(val rate: Double?, val verdict: Verdict)

/** The most that one step changes a rate by, as a part of it. */
private const val MOST = 0.2
private const val LOWEST_RATE = 0.1
private const val HIGHEST_RATE = 3.0

/** A smaller change than this is not worth making. */
private const val SMALLEST = 0.05

/**
 * The next basal rate for one time of day, from the one [set] and what was [measured]: at most a fifth away, and only
 * where the nights as a whole point the same way ([direction], from [directions]) and the measured range leaves the set
 * rate out. [lowsRecur] says that lows keep happening then. They bring a lower rate without the nights' agreement, and
 * with nothing measured the full fifth. They never hold a raise back, and never cause one.
 */
fun basalStep(set: Double?, measured: Estimate, direction: Int, lowsRecur: Boolean): BasalStep {
    val step = towards(set, measured, direction)
    val lower = if (lowsRecur && set != null) lowered(set, measured) else null
    return if (lower == null) step else BasalStep(lower, Verdict.LOWS_LOWER)
}

private fun towards(set: Double?, measured: Estimate, direction: Int): BasalStep {
    val aim = (measured.value ?: return BasalStep(null, Verdict.NO_DATA)).asRate()
    if (set == null) return BasalStep(round(aim, 3), Verdict.NO_BASELINE)
    val rate = max(set * (1.0 - MOST), min(set * (1.0 + MOST), aim))
    val change = rate - set
    if (abs(change) < SMALLEST) return BasalStep(set, Verdict.NO_CHANGE)
    val capped = abs(rate - aim) > 1e-9
    val verdict = when {
        direction != (if (change > 0) 1 else -1) || !measured.excludes(set, ::basalAtPumpStep) -> Verdict.INSUFFICIENT
        change > 0 -> if (capped) Verdict.CAPPED_RAISE else Verdict.RAISE
        else -> if (capped) Verdict.CAPPED_LOWER else Verdict.LOWER
    }
    return BasalStep(round(rate, 3), verdict)
}

/** The lower rate that lows ask for, or null where the measured rate does not agree or the change is too small. */
private fun lowered(set: Double, measured: Estimate): Double? {
    val lowest = (set * (1.0 - MOST)).asRate()
    val rate = when {
        measured.value == null -> lowest
        measured.value >= set || !measured.excludes(set, ::basalAtPumpStep) -> return null
        else -> max(measured.value, lowest).asRate()
    }
    return if (set - rate < min(SMALLEST, set * MOST) - 1e-9) null else round(rate, 3)
}

private fun Double.asRate() = max(LOWEST_RATE, min(HIGHEST_RATE, this))

/** Fewer nights than this never point either way. */
private const val FEWEST_NIGHTS = 8

/** How often the times of day that are found to point one way may be wrong. */
private const val FALSE_FINDINGS = 0.05

/**
 * Which way the nights point at each time of day: 1 for a higher rate, -1 for a lower one, and no entry where they do
 * not agree. [nights] has a list for each time of day, with 1 for a night that took more than the set rate and -1 for
 * one that took less. All times of day are tested at once, so that some do not pass by luck (Benjamini and Hochberg's).
 */
fun directions(nights: List<List<Int>>): Map<Int, Int> {
    val tests = nights.flatMapIndexed { slot, signs ->
        val ups = signs.count { it > 0 }
        val enough = signs.size >= FEWEST_NIGHTS
        listOf(
            Triple(if (enough) chance(signs.size, 0..ups) else 1.0, slot, -1),
            Triple(if (enough) chance(signs.size, ups..signs.size) else 1.0, slot, 1),
        )
    }
    val limit = tests.map { it.first }.sorted().filterIndexed { i, chance -> chance <= FALSE_FINDINGS * (i + 1) / tests.size }.lastOrNull()
        ?: return emptyMap()
    return tests.filter { it.first <= limit }.associate { it.second to it.third }
}

/** How likely a fair coin is to fall heads up a number of times within [heads] out of [n]. */
private fun chance(n: Int, heads: IntRange): Double {
    var ways = BigInteger.ONE
    var within = BigInteger.ZERO
    for (i in 0..n) {
        if (i in heads) within += ways
        ways = ways * (n - i).toBigInteger() / (i + 1).toBigInteger()
    }
    return Math.scalb(within.toDouble(), -n)
}
