package com.harmonichq.analysis.changes

import com.harmonichq.analysis.estimates.Frequency
import com.harmonichq.analysis.python.PythonRandom
import com.harmonichq.analysis.python.median
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rules.HIGH
import com.harmonichq.analysis.rules.LOW
import com.harmonichq.analysis.rules.percent
import com.harmonichq.analysis.rules.summary
import java.math.BigInteger
import kotlin.math.sqrt

/** A figure that is compared. [key] is its name in the app's answers. */
enum class Figure(val key: String, val unit: String) {
    IN_RANGE("tir", "%"), BELOW("tbr", "%"), ABOVE("tar", "%"), MEAN("mean", "mg/dL"), GMI("gmi", "%"), VARIATION("cv", "%"),

    /** The nights with glucose under 70. For a basal rate alone. */
    LOW_NIGHTS("nights_with_low", "%"),

    /** The middle meal's, for a carb ratio alone. */
    MEAL_PEAK("peak", "mg/dL"), MEAL_LOW("nadir", "mg/dL"), MEAL_START("bg0", "mg/dL")
}

/** Whether a figure got better or worse. One with no better way to go has none. */
enum class Verdict(val text: String) { BETTER("favorable"), WORSE("concerning"), UNCLEAR("unclear"), NONE("context") }

/** One [figure] on both sides of a change. [difference] is the range that the true difference is likely in, where it can be told. */
data class Outcome(val figure: Figure, val before: Double?, val after: Double?, val verdict: Verdict, val difference: Pair<Double, Double>? = null)

/** Every figure for a change of [parameter]. None is better or worse until there is enough on both sides. */
internal fun outcomes(parameter: Parameter?, before: Found, after: Found): List<Outcome> {
    val (then, now) = listOf(before, after).map { side -> summary(side.readings.map { it.bg!! }) }
    fun plain(figure: Figure, before: Double?, after: Double?) = Outcome(figure, before, after, Verdict.NONE)
    return buildList {
        add(share(Figure.IN_RANGE, then.inRange, now.inRange, before, after, moreIsBetter = true) { it in LOW..HIGH })
        add(share(Figure.BELOW, then.below, now.below, before, after) { it < LOW })
        add(share(Figure.ABOVE, then.above, now.above, before, after) { it > HIGH })
        add(plain(Figure.MEAN, then.mean, now.mean))
        add(plain(Figure.GMI, then.gmi, now.gmi))
        add(plain(Figure.VARIATION, then.variation, now.variation))
        if (parameter == Parameter.BASAL_RATE) add(lowNights(before, after))
        if (parameter == Parameter.CARB_RATIO) {
            fun middle(figure: Figure, of: (MealGlucose) -> Double?) = add(plain(figure, before.meals.middle(of), after.meals.middle(of)))
            middle(Figure.MEAL_PEAK) { it.peak }
            middle(Figure.MEAL_LOW) { it.low }
            middle(Figure.MEAL_START) { it.start }
        }
    }
}

private fun List<MealGlucose>.middle(of: (MealGlucose) -> Double?): Double? = mapNotNull(of).ifEmpty { null }?.let(::median)

/** The share of the readings that [counts]. Its likely range comes from drawing days, since the readings of one day go together. */
private fun share(figure: Figure, then: Double?, now: Double?, before: Found, after: Found, moreIsBetter: Boolean = false, counts: (Double) -> Boolean): Outcome {
    val sides = listOf(before, after).map { side -> side.readings.groupBy { it.t.day }.values.map { day -> Frequency(day.count { counts(it.bg!!) }, day.size) } }
    if (then == null || now == null || sides.any { it.size < FEWEST_DAYS }) return Outcome(figure, then, now, Verdict.UNCLEAR)
    val random = PythonRandom(SEED)
    val differences = List(RESAMPLES) {
        val (one, other) = sides.map { days -> random.choices(days, days.size).let { drawn -> percent(drawn.sumOf { it.times }, drawn.sumOf { it.of }) } }
        other - one
    }.sorted()
    val low = differences.at(0.025)
    val high = differences.at(0.975)
    val sure = before.side.enough && after.side.enough && minOf(before.coveredDays, after.coveredDays) >= FEWEST_DAYS && low != high && (low > 0 || high < 0)
    return Outcome(figure, then, now, if (!sure) Verdict.UNCLEAR else if (low > 0 == moreIsBetter) Verdict.BETTER else Verdict.WORSE, low to high)
}

private const val FEWEST_DAYS = 2
private const val RESAMPLES = 2000
private const val SEED = 387

/** The value a [part] of the way along a sorted list, between two of them where it falls there. */
private fun List<Double>.at(part: Double): Double {
    val position = (size - 1) * part
    val below = position.toInt()
    return this[below] + (this[minOf(below + 1, size - 1)] - this[below]) * (position - below)
}

private fun lowNights(before: Found, after: Found): Outcome {
    val (then, now) = listOf(before, after).map { side -> Frequency(side.lowNights.count { it }, side.lowNights.size) }
    fun percent(of: Frequency) = if (of.of == 0) null else 100.0 * of.times / of.of
    if (then.of == 0 || now.of == 0) return Outcome(Figure.LOW_NIGHTS, percent(then), percent(now), Verdict.UNCLEAR)
    val (low, high) = difference(now, then)
    val sure = before.side.enough && after.side.enough && (low > 0 || high < 0) && chance(now, then) < 0.05
    return Outcome(Figure.LOW_NIGHTS, percent(then), percent(now), if (!sure) Verdict.UNCLEAR else if (high < 0) Verdict.BETTER else Verdict.WORSE, 100 * low to 100 * high)
}

/** How far out the middle 95% of a normal spread reaches. */
private const val INSIDE_95 = 1.959963984540054

/** The range that [a] less [b] is likely in (Newcombe's). */
private fun difference(a: Frequency, b: Frequency): Pair<Double, Double> {
    val (aLow, aHigh) = a.range(INSIDE_95)
    val (bLow, bHigh) = b.range(INSIDE_95)
    fun reach(one: Double, other: Double) = sqrt(one * one + other * other)
    val between = a.rate - b.rate
    return between - reach(a.rate - aLow, bHigh - b.rate) to between + reach(aHigh - a.rate, b.rate - bLow)
}

/** How often two rates this far apart or further would come by chance, were there no difference (Fisher's exact test). */
private fun chance(a: Frequency, b: Frequency): Double {
    val times = a.times + b.times
    val ways = (maxOf(0, times - b.of)..minOf(a.of, times)).associateWith { (choose(a.of, it) * choose(b.of, times - it)).toDouble() }
    // A little more than its own, for two that are equal but for their last digits.
    val most = ways.getValue(a.times) * (1 + 1e-7)
    return ways.values.filter { it <= most }.sum() / choose(a.of + b.of, times).toDouble()
}

private fun choose(of: Int, some: Int): BigInteger = (1..some).fold(BigInteger.ONE) { ways, i -> ways * (of - some + i).toBigInteger() / i.toBigInteger() }
