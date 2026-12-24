package com.harmonichq.analysis.rules

import com.harmonichq.analysis.python.fmean
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.python.stdev

/** The usual figures for some readings, in mg/dL and percent, and rounded as they are shown. All but [n] are null where there is nothing to work them out from. */
data class GlucoseSummary(
    val n: Int,
    val inRange: Double?,
    val below: Double?,
    val above: Double?,
    val mean: Double?,
    /** The glucose management indicator: the A1c that this mean goes with. */
    val gmi: Double?,
    /** How much glucose varies: its standard deviation, as a part of the mean. */
    val variation: Double?,
)

fun summary(glucose: List<Double>): GlucoseSummary {
    if (glucose.isEmpty()) return GlucoseSummary(0, null, null, null, null, null, null)
    val mean = fmean(glucose)
    return GlucoseSummary(
        glucose.size,
        inRange = percent(glucose.count { it in LOW..HIGH }, glucose.size),
        below = percent(glucose.count { it < LOW }, glucose.size),
        above = percent(glucose.count { it > HIGH }, glucose.size),
        mean = round(mean, 1),
        gmi = round(3.31 + 0.02392 * mean, 1),
        variation = if (glucose.size < 2 || mean == 0.0) null else round(100.0 * stdev(glucose) / mean, 1),
    )
}

internal fun percent(times: Int, of: Int): Double = round(100.0 * times / of, 1)
