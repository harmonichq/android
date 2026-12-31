package com.harmonichq.analysis.overview

import com.harmonichq.analysis.day.InsulinTotals
import com.harmonichq.analysis.day.LONGEST_BASAL
import com.harmonichq.analysis.day.insulinTotals
import com.harmonichq.analysis.python.sum
import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CarbEntry
import com.harmonichq.analysis.rules.Span
import com.harmonichq.analysis.rules.Windows
import com.harmonichq.analysis.rules.wallMinutes
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.microseconds

/** The pump's code for a bolus sent from the app. The pump marks the size of each of them as changed, whether it was or not (#328). */
private const val FROM_THE_APP = 4

/** How a bolus was given, by the pump's code. One with any other code is in no row. */
private val METHODS = mapOf("standard" to setOf(0, FROM_THE_APP), "extended" to setOf(1, 5), "quick" to setOf(2), "control_iq" to setOf(3, 6))

private val NOTHING = InsulinTotals(0.0, 0.0, 0.0, 0.0, null)

/** Overview's insulin and boluses, by the days of each window: averages over the days on which any insulin was given. */
fun insulin(windows: Windows): Map<Int, Map<String, Any?>> = Windows.DAYS.associateWith { days ->
    val history = windows.history ?: return@associateWith averages(NOTHING, 0, emptyList(), emptyList())
    val span = Span(windows.end!! - days.days, windows.end)
    val basal = history.basal(span.start - LONGEST_BASAL)
    val boluses = history.boluses(span.start).filter { it.units != null && it.units > 0 }
    val given = basal.flatMap { daysOf(it, span) } + boluses.map { it.t.day }
    averages(insulinTotals(basal, boluses.filter { !it.sizeChanged }, span, null) ?: NOTHING, given.distinct().size, boluses, history.carbEntries(span.start))
}

/** The days that [record] ran on within [span]. */
private fun daysOf(record: BasalEvent, span: Span): Iterable<Long> {
    val start = maxOf(record.t, span.start)
    val end = minOf(record.t + wallMinutes(record.minutes ?: 0.0), span.end)
    return if (end > start) start.day..(end - 1.microseconds).day else emptyList()
}

/** Whether Connor changed, on the pump, the size that it worked out. */
private val BolusEvent.sizeChanged: Boolean get() = overridden == 1 && automatic != true && options != FROM_THE_APP

/** [totals] is without the boluses whose size was changed: those are a row of their own. */
private fun averages(totals: InsulinTotals, days: Int, boluses: List<BolusEvent>, entries: List<CarbEntry>): Map<String, Any?> {
    fun daily(total: Number) = if (days == 0) null else total.toDouble() / days
    fun share(part: Number, total: Number) = if (total.toDouble() == 0.0) null else part.toDouble() / total.toDouble()
    fun part(units: Double, total: Double) = mapOf("units" to daily(units), "share" to share(units, total))
    fun count(boluses: Int, total: Int) = mapOf("count" to daily(boluses), "share" to share(boluses, total))

    val changed = sum(boluses.filter { it.sizeChanged }.map { it.units!! })
    val byType = mapOf("food" to totals.meal, "correction" to totals.correction, "override" to changed, "control_iq" to totals.controlIq)
    val byMethod = METHODS.mapValues { (_, codes) -> boluses.filter { it.options in codes }.fold(0.0) { all, bolus -> all + bolus.units!! } }
    val dose = totals.total + changed
    val ofBoluses = sum(byType.values)
    val automatic = boluses.count { it.automatic == true }
    return mapOf(
        "delivery_days" to days,
        "daily_dose" to mapOf("units" to daily(dose)),
        "basal" to part(totals.basal, dose),
        "bolus" to part(ofBoluses, dose),
        "boluses" to mapOf("count" to daily(boluses.size), "manual" to count(boluses.size - automatic, boluses.size), "control_iq" to count(automatic, boluses.size)),
        "carbs" to mapOf("grams" to daily(sum(boluses.mapNotNull { it.carbs }) + sum(entries.mapNotNull { it.grams }))),
        "by_type" to byType.mapValues { part(it.value, ofBoluses) },
        "by_method" to byMethod.mapValues { part(it.value, ofBoluses) },
    )
}
