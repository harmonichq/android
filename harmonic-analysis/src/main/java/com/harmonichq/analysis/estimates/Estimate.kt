package com.harmonichq.analysis.estimates

import com.harmonichq.analysis.python.PythonRandom
import com.harmonichq.analysis.python.median
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.python.sum
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/** A range is the middle 80% of what it could be: a wider one says less, and this is advice. */
private const val INSIDE = 0.8
private const val RESAMPLES = 1000
private const val SEED = 12345

/** Half of a range past this part of the value is a wide one. */
private const val WIDE = 0.25
private const val FEWEST = 3

/** A value worked out from [n] nights, or runs of meals, and the range it is likely in. All three are null where there is none. */
data class Estimate(val value: Double?, val lo: Double?, val hi: Double?, val n: Int) {
    /** Whether it is too loose to lean on: under three samples, or a range past a quarter of the value either way. */
    val wide: Boolean get() = value == null || n < FEWEST || lo == null || hi == null || tooWide(value, lo, hi)

    /** Whether [set] is outside the range, whose ends are first taken to the step that the pump takes the setting in. */
    fun excludes(set: Double?, atPumpStep: (Double) -> Double): Boolean =
        set != null && lo != null && hi != null && !(atPumpStep(lo) <= set && set <= atPumpStep(hi))

    companion object {
        /** No value, from [n] samples. */
        fun none(n: Int = 0) = Estimate(null, null, null, n)
    }
}

/** The median of [samples], one from each night. */
fun medianEstimate(samples: List<Double>): Estimate {
    if (samples.isEmpty()) return Estimate.none()
    // The one sample of a single night is its own range, and as it is, not rounded.
    if (samples.size == 1) return Estimate(round(samples[0], 4), samples[0], samples[0], 1)
    val (lo, hi) = resampled(samples) { median(it) }!!
    return Estimate(round(median(samples), 4), lo, hi, samples.size)
}

/** Two amounts whose ratio is asked for, such as the carbs of a meal and the insulin that they took. */
data class Part(val over: Double, val under: Double)

/** The ratio of all of [groups] together. A group's parts stay together, as the meals of one run do, and its size is counted in groups. */
fun ratioEstimate(groups: List<List<Part>>): Estimate {
    val filled = groups.filter { it.isNotEmpty() }
    val value = ratio(filled) ?: return Estimate.none(filled.size)
    val range = resampled(filled, ::ratio)
    return Estimate(round(value, 4), range?.first, range?.second, filled.size)
}

private fun ratio(groups: List<List<Part>>): Double? {
    val parts = groups.flatten()
    val under = sum(parts.map { it.under })
    return if (under == 0.0) null else sum(parts.map { it.over }) / under
}

/** The range of a [statistic] over a thousand draws of as many samples, with repeats. A draw without one is left out, and it is null where all are. */
private fun <T> resampled(samples: List<T>, statistic: (List<T>) -> Double?): Pair<Double, Double>? {
    val found = draws(samples).mapNotNull(statistic)
    return if (found.isEmpty()) null else rangeOf(found)
}

/** [samples] drawn from themselves a thousand times, the same draws each time that it is asked. */
internal fun <T> draws(samples: List<T>): List<List<T>> {
    val random = PythonRandom(SEED)
    return List(RESAMPLES) { List(samples.size) { samples[random.randrange(samples.size)] } }
}

/** The middle 80% of [values]. */
internal fun rangeOf(values: List<Double>): Pair<Double, Double> {
    val sorted = values.sorted()
    val tail = (1.0 - INSIDE) / 2.0
    return round(sorted[(tail * sorted.size).toInt()], 4) to round(sorted[min(sorted.size - 1, ((1.0 - tail) * sorted.size).toInt())], 4)
}

/** How often something happened: [times] out of [of], with the range that its true rate is likely in (Wilson's). */
data class Frequency(val times: Int, val of: Int) {
    val rate: Double get() = if (of == 0) 0.0 else times.toDouble() / of
    val lo: Double get() = range(INSIDE_Z).first
    val hi: Double get() = range(INSIDE_Z).second
    val wide: Boolean get() = of < FEWEST || tooWide(rate, lo, hi)

    /** The range that reaches as far out as [z] does in a normal spread. */
    fun range(z: Double): Pair<Double, Double> {
        if (of == 0) return 0.0 to 1.0
        val spread = 1 + z * z / of
        val middle = (rate + z * z / (2 * of)) / spread
        val reach = z * sqrt(rate * (1 - rate) / of + z * z / (4.0 * of * of)) / spread
        return middle - reach to middle + reach
    }

    private companion object {
        /** How far out the middle 80% of a normal spread reaches. */
        const val INSIDE_Z = 1.2816
    }
}

private fun tooWide(value: Double, lo: Double, hi: Double) = (hi - lo) / 2.0 > WIDE * if (value == 0.0) 1.0 else abs(value)
