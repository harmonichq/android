package com.harmonichq.data

import android.content.Context
import com.harmonichq.clock.PumpClock
import com.harmonichq.ui.day.DayAnswer
import com.harmonichq.ui.now.PreBolus
import org.json.JSONObject
import java.io.File
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pre-boluses' record on the phone (#54): one JSON line when the pump took one ("start": its dose,
 * target and Below target), when its Finish was sent ("finish": carbs, dose, what came off for the pre-bolus and the
 * suggestions after it, and the minutes between), when X ended it ("ended"), when Undo brought it back ("undone"), and when it
 * lapsed ("lapsed", 30 minutes after it was sent), and each suggested bolus sent while it was pending ("suggested", written before
 * the pump is asked: its bolus, dose and what of that went below the usual target, #399). Now reads the one pending; Day names its bolus
 * "Pre-bolus" with the minutes to its meal.
 */
object PreBolusRecord {
    /** One line; the fields a kind does not use are 0. [t] is epoch ms. */
    data class Line(
        val kind: String,
        val id: String,
        val t: Long,
        val hundredths: Int = 0,
        val target: Int = 0,
        val belowTarget: Int = 0,
        val carbs: Int = 0,
        val preBolusLine: Int = 0,
        val minutes: Int = 0,
        val bolusId: String = "",
    )

    fun file(context: Context) = File(context.filesDir, "harmonic-prebolus/runs.jsonl")

    /**
     * The file's lines, read once and kept until the next write: the watch looks for a pending
     * pre-bolus every second, and every write is this object's, in this process.
     */
    @Synchronized
    fun read(context: Context): List<Line> {
        val f = file(context)
        kept?.takeIf { it.first == f }?.let { return it.second }
        val lines = if (!f.exists()) emptyList() else f.readLines().mapNotNull { runCatching { parse(JSONObject(it)) }.getOrNull() }
        kept = f to lines
        return lines
    }

    private var kept: Pair<File, List<Line>>? = null

    @Synchronized
    private fun append(context: Context, line: Line) {
        try {
            val f = file(context)
            f.parentFile?.mkdirs()
            f.appendText(json(line).toString() + "\n")
        } finally {
            kept = null
        }
    }

    /** The pump took a pre-bolus at [t]. */
    fun start(context: Context, id: String, t: Long, hundredths: Int, target: Int, belowTarget: Int) =
        append(context, Line(START, id, t, hundredths, target, belowTarget))

    /** The pump took [p]'s Finish at [t]. */
    fun finish(context: Context, p: PreBolus, t: Long, hundredths: Int, carbs: Int, preBolusLine: Int) =
        append(context, Line(FINISH, p.id, t, hundredths, carbs = carbs, preBolusLine = preBolusLine, minutes = ((t - p.sentMs) / 60_000.0).roundToInt()))

    /** The suggested bolus [bolusId] is being sent at [t] while [p] was pending, [belowTarget] of its [hundredths] below the usual target. */
    fun suggested(context: Context, p: PreBolus, t: Long, bolusId: String, hundredths: Int, belowTarget: Int) =
        append(context, Line(SUGGESTED, p.id, t, hundredths, belowTarget = belowTarget, bolusId = bolusId))

    /** The suggested boluses sent, or tried, while the pre-bolus [id] was pending. */
    fun suggested(context: Context, id: String): List<Line> = read(context).filter { it.kind == SUGGESTED && it.id == id }

    fun end(context: Context, p: PreBolus, t: Long) = append(context, Line(ENDED, p.id, t))
    fun undo(context: Context, p: PreBolus, t: Long) = append(context, Line(UNDONE, p.id, t))

    /** The pre-bolus pending at [nowMs], after writing down any that lapsed since. */
    fun pending(context: Context, nowMs: Long): PreBolus? {
        val lines = read(context)
        for (l in lapsed(lines, nowMs)) append(context, l)
        return pending(lines, nowMs)
    }

    /** The pre-bolus [lines] leave pending at [nowMs]: sent under 30 minutes ago, not finished, and not ended unless undone. */
    fun pending(lines: List<Line>, nowMs: Long): PreBolus? =
        open(lines).lastOrNull { nowMs - it.t < PreBolus.LAPSES_AFTER_MS }
            ?.let { PreBolus(it.id, it.t, it.hundredths, it.target, it.belowTarget) }

    /** A "lapsed" line for each pre-bolus [lines] leave open past 30 minutes, at the minute it lapsed. */
    fun lapsed(lines: List<Line>, nowMs: Long): List<Line> =
        open(lines).filter { nowMs - it.t >= PreBolus.LAPSES_AFTER_MS }.map { Line(LAPSED, it.id, it.t + PreBolus.LAPSES_AFTER_MS) }

    /** The starts still open: neither finished, lapsed, nor ended without an Undo after. */
    private fun open(lines: List<Line>): List<Line> {
        val starts = linkedMapOf<String, Line>()
        val open = mutableSetOf<String>()
        for (l in lines) when (l.kind) {
            START -> { starts[l.id] = l; open += l.id }
            ENDED -> open -= l.id
            UNDONE -> if (l.id in starts && lines.none { it.id == l.id && it.kind in setOf(FINISH, LAPSED) }) open += l.id
            FINISH, LAPSED -> open -= l.id
        }
        return starts.values.filter { it.id in open }
    }

    /**
     * [day] with each bolus that was a pre-bolus marked, with the minutes to its Finish when it had
     * one: the same amount, given within [MATCH_MS] after it was sent. The day's times
     * are the phone's wall clock's, which [clock] places in time.
     */
    fun mark(day: DayAnswer, lines: List<Line>, clock: PumpClock, now: Instant): DayAnswer {
        val starts = lines.filter { it.kind == START }
        if (starts.isEmpty()) return day
        val boluses = day.timeline.boluses.map { b ->
            val at = clock.given(b.t, now)
            val start = starts.firstOrNull { at.any { ms -> ms - it.t in -MATCH_MS..MATCH_MS } && abs((b.insulin * 100).roundToInt() - it.hundredths) <= 1 }
            if (start == null || (b.carbs ?: 0.0) > 0.0) b
            else b.copy(preBolus = true, minutes = lines.firstOrNull { it.id == start.id && it.kind == FINISH }?.minutes)
        }
        return day.copy(timeline = day.timeline.copy(boluses = boluses))
    }

    internal fun json(l: Line) = JSONObject().apply {
        put("kind", l.kind); put("id", l.id); put("t", l.t)
        when (l.kind) {
            START -> { put("hundredths", l.hundredths); put("target", l.target); put("belowTarget", l.belowTarget) }
            FINISH -> { put("hundredths", l.hundredths); put("carbs", l.carbs); put("preBolusLine", l.preBolusLine); put("minutes", l.minutes) }
            SUGGESTED -> { put("bolusId", l.bolusId); put("hundredths", l.hundredths); put("belowTarget", l.belowTarget) }
        }
    }

    internal fun parse(o: JSONObject) = Line(
        o.getString("kind"), o.getString("id"), o.getLong("t"),
        o.optInt("hundredths"), o.optInt("target"), o.optInt("belowTarget"), o.optInt("carbs"), o.optInt("preBolusLine"), o.optInt("minutes"), o.optString("bolusId"),
    )

    const val START = "start"
    const val FINISH = "finish"
    const val ENDED = "ended"
    const val UNDONE = "undone"
    const val LAPSED = "lapsed"
    const val SUGGESTED = "suggested"

    /** A pre-bolus and its bolus are at most this far apart. */
    private const val MATCH_MS = 3 * 60_000L
}
