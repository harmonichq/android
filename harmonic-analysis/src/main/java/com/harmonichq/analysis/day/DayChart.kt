package com.harmonichq.analysis.day

import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.SleepSchedule
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.Span
import com.harmonichq.analysis.rules.minutesSince
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** One [day] (in days since 1970) as Day shows it: what it draws, and what was found in it ([dayFindings]). Named as the app reads it. */
fun dayShown(store: Rows, day: Long): Map<String, Any?> = dayChart(store, day) + ("findings" to dayFindings(store, day))

/** What Day draws of [day]. On a day the phone's clock changed, in the order lived. */
internal fun dayChart(store: Rows, day: Long): Map<String, Any?> {
    val span = Span(midnight(day), midnight(day + 1))
    val history = History(store, span.start - LONGEST_BASAL, span.end)
    val readings = history.readings(span.start, span.end)
    val boluses = history.boluses(span.start, span.end)
    val basal = history.basal(span.start, span.end)
    val pumpEvents = history.pumpEvents(span.start, span.end)
    val carbs = history.carbEntries(span.start, span.end)
    val totals = insulinTotals(history.basal(), boluses, span, history.programmedBasalBefore(span.start - LONGEST_BASAL))
    val lived = LivedDay.of(store, span)

    /** Each of [rows], and with it where it goes on a day the clock changed. */
    fun <T> placed(table: String, rows: List<T>, time: (T) -> WallTime) = lived?.places(table, rows, time) ?: rows.map { it to null }
    fun at(t: WallTime, place: Place?) = if (place == null) mapOf("t" to "$t") else mapOf("t" to "${place.t}", "stretch" to place.stretch)

    return mapOf(
        "timeline" to mapOf(
            "cgm" to (lived?.readings() ?: readings.map { it to null }).map { (reading, place) -> at(reading.t, place) + ("bg" to reading.bg) },
            "boluses" to placed("bolus_events", boluses.filter { it.delivered }) { it.t }.map { (bolus, place) ->
                at(bolus.t, place) + mapOf(
                    "insulin" to bolus.units, "carbs" to bolus.carbs, "bg" to bolus.bg,
                    "extended" to bolus.isExtended, "control_iq" to (bolus.automatic == true),
                ) + laterPart(bolus)
            },
            "basal" to placed("basal_events", basal) { it.t }.map { (record, place) ->
                at(record.t, place) + mapOf(
                    "delivery_type" to record.deliveryType, "duration_mins" to record.minutes,
                    "basal_rate" to record.rate, "profile_basal_rate" to record.programmed,
                )
            },
            "pump_events" to placed("pump_events", pumpEvents) { it.t }.map { (event, place) ->
                at(event.t, place) + mapOf("event_type" to event.type, "duration_mins" to event.minutes)
            },
            "sleep_windows" to sleep(history.latestSnapshot?.sleep.orEmpty(), span).map { mapOf("start" to "${it.start}", "end" to "${it.end}") },
            "insulin_totals" to totals?.let {
                mapOf(
                    "basal" to it.basal, "meal" to it.meal, "correction" to it.correction, "control_iq_bolus" to it.controlIq,
                    "total" to it.total, "basal_programmed" to it.programmed,
                )
            },
        ) + if (lived == null) emptyMap() else mapOf(
            "stretches" to lived.stretches.map { mapOf("start" to "${it.span.start}", "end" to "${it.span.end}", "before" to it.before, "after" to it.after) },
        ),
        "carb_entries" to carbs.zip(lived?.carbPlaces(carbs.map { it.id to it.t }) ?: carbs.map { null }) { entry, place ->
            at(entry.t, place) + mapOf("id" to entry.id, "grams" to entry.grams, "certainty" to entry.certainty, "source" to entry.source, "note" to entry.note)
        },
        // The profile's rate as the day began, for a suspend with no rate of its own that runs over midnight.
        "profile_rate_before" to history.programmedBasalBefore(span.start),
    )
}

/** How the later part of an extended [bolus] went: the minutes it took, or that it runs. Nothing where that part is not known (#324). */
private fun laterPart(bolus: BolusEvent): Map<String, Any?> {
    val ended = bolus.ended
    return when {
        bolus.extended != 1 || ended == null -> emptyMap()
        bolus.completion == null -> mapOf("running" to true)
        else -> mapOf("later_mins" to ended.minutesSince(bolus.t))
    }
}

internal fun midnight(day: Long) = WallTime(0) + day.toInt().days

/** When [schedules] have the pump asleep during [span], in order. */
private fun sleep(schedules: List<SleepSchedule>, span: Span): List<Span> = (span.start.day - 1..span.end.day).flatMap { day ->
    // Day 0, in 1970, was a Thursday.
    schedules.filter { Math.floorMod(day + 3, 7L).toInt() in it.days }.map {
        val end = midnight(if (it.end <= it.start) day + 1 else day) + it.end.minutes
        Span(maxOf(midnight(day) + it.start.minutes, span.start), minOf(end, span.end))
    }
}.filter { it.start < it.end }.sortedWith(compareBy(Span::start, Span::end))
