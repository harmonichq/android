package com.harmonichq.analysis.overview

import com.harmonichq.analysis.python.fmean
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.python.stdev
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rules.HIGH
import com.harmonichq.analysis.rules.LOW
import com.harmonichq.analysis.rules.Windows
import com.harmonichq.analysis.rules.falseLows
import com.harmonichq.analysis.rules.without
import kotlin.time.Duration.Companion.days

/**
 * How glucose has been, and in the same number of days before: Overview's Outcomes, by the days of each window. Its windows end
 * at the last reading, basal record or bolus, and not with the day as the other cards' do ([Windows]). A low that was not real is left out of it.
 */
fun outcomes(store: Rows): Map<Int, Map<String, Any?>> {
    val dosed = History(store).latestBasalOrBolus()
    val last = listOfNotNull(dosed, History(store).latestReadingOrBasal()).maxOrNull()
    // From two days before the earliest, for a slot or a false low that runs over its start.
    val history = History(store, last?.minus((2 * Windows.DAYS.max() + 2).days), null)
    val recorded = history.readings()
    val end = listOfNotNull(dosed, recorded.lastOrNull()?.t).maxOrNull()
    val readings = recorded.without(falseLows(recorded, history.promptResponses))
    return Windows.DAYS.associate { days ->
        val start = end?.minus(days.days)
        val (before, within) = readings.filter { it.t >= start!! - days.days }.partition { it.t < start!! }
        days to period(days, within) + ("previous" to period(days, before))
    }
}

private fun period(days: Int, readings: List<CgmReading>): Map<String, Any?> = mapOf(
    "window_days" to days,
    "span_start" to readings.firstOrNull()?.let { "${it.t}" },
    "span_end" to readings.lastOrNull()?.let { "${it.t}" },
    "metrics" to metrics(readings.mapNotNull { it.bg }),
)

private fun metrics(glucose: List<Double>): Map<String, Any?> {
    fun share(counts: (Double) -> Boolean) = if (glucose.isEmpty()) null else round(100.0 * glucose.count(counts) / glucose.size, 1)
    val mean = if (glucose.isEmpty()) null else fmean(glucose)
    return mapOf(
        "n_readings" to glucose.size,
        "tir" to share { it in LOW..HIGH },
        "tbr_lvl1" to share { it < LOW },
        "tbr_lvl2" to share { it < 54.0 },
        "tar_lvl1" to share { it > HIGH },
        "tar_lvl2" to share { it > 250.0 },
        "mean_glucose" to mean?.let { round(it, 1) },
        "gmi" to mean?.let { round(3.31 + 0.02392 * it, 1) },
        "cv" to if (glucose.size < 2) null else round(100.0 * stdev(glucose) / mean!!, 1),
    )
}
