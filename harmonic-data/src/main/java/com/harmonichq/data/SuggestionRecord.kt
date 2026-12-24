package com.harmonichq.data

import android.content.Context
import com.harmonichq.clock.PumpClock
import com.harmonichq.ui.day.DayAnswer
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Suggested boluses' record on the phone: one JSON line per offer, delivery, dismissal and lapse,
 * with the forecast's figures at that moment (docs/suggestions.md). The phone writes it; Day reads which
 * boluses were delivered suggestions, to name them "Suggested" and count them apart from Correction.
 */
object SuggestionRecord {
    fun file(context: Context) = File(context.filesDir, "harmonic-suggestions/runs.jsonl")

    fun append(context: Context, line: JSONObject) {
        val f = file(context)
        f.parentFile?.mkdirs()
        f.appendText(line.toString() + "\n")
    }

    /** The suggestions the pump took: when each was sent (epoch ms) and its hundredths: what he asked for, where he changed it on the watch. */
    fun delivered(context: Context): List<Pair<Long, Int>> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
            .filter { it.optString("kind") == "delivered" && it.optString("outcome") == "sent" }
            .map { it.getLong("t") to it.optInt("asked", it.getInt("hundredths")) }
    }

    /**
     * [day] with each bolus that was a delivered suggestion marked: the same amount, given within
     * [MATCH_MS] after it was sent, and their units moved from the Insulin card's Correction to
     * Suggested. The day's times are the phone's wall clock's, which [clock] places in time.
     */
    fun mark(day: DayAnswer, delivered: List<Pair<Long, Int>>, clock: PumpClock, now: Instant): DayAnswer {
        if (delivered.isEmpty()) return day
        val boluses = day.timeline.boluses.map { b ->
            val at = clock.given(b.t, now)
            val match = delivered.any { (sent, h) -> at.any { it - sent in -MATCH_MS..MATCH_MS } && abs((b.insulin * 100).roundToInt() - h) <= 1 }
            if (match && (b.carbs ?: 0.0) <= 0.0) b.copy(suggested = true) else b
        }
        val units = boluses.filter { it.suggested }.sumOf { it.insulin }
        val totals = day.timeline.insulinTotals?.let {
            // The engine's Correction is its own sum: never let the phone's take it below zero.
            it.copy(correction = (it.correction - units).coerceAtLeast(0.0), suggested = it.suggested + units)
        }
        return day.copy(timeline = day.timeline.copy(boluses = boluses, insulinTotals = totals))
    }

    /** A delivered suggestion and its bolus are at most this far apart. */
    private const val MATCH_MS = 3 * 60_000L

}

/**
 * The moments (epoch ms) a bolus stored under the wall-clock time [t] can have been given: when the phone's
 * clock read it, whatever zone it was in then (#181). Where the phone kept no offset, as its zone reads it now too.
 */
internal fun PumpClock.given(t: LocalDateTime, now: Instant): List<Long> {
    val read = phoneRead(t, now)
    val known = read.isNotEmpty() && read.all(::phoneKeptSince)
    return (if (known) read else read + t.atZone(zone).toInstant()).map { it.toEpochMilli() }
}
