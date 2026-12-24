package com.harmonichq.analysis.changes

import com.harmonichq.analysis.rows.DayPart
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.Snapshot
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.changes
import com.harmonichq.analysis.rows.ratioBlocks
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** The same as `changes_answers.py`, from Kotlin. */
fun changesAnswers(store: Rows): Map<String, Any?> {
    val history = History(store)
    val now = history.latestRecord()!!
    return mapOf(
        "saved" to trials(store).map { listOf(it.id, compared(compare(it, history, minOf(now, it.endedAt ?: now)))) },
        "better" to steady(better = true),
        "worse" to steady(better = false),
        "tried" to tried(history.snapshots).map { (trial, until) -> listOf(trial.id, "$until", compared(compare(trial, history, until))) },
    )
}

private fun compared(comparison: Comparison?): List<Any?>? = comparison?.run {
    listOf(readable, side(before), side(after), outcomes.map { listOf(it.figure.key, it.figure.unit, it.before, it.after, it.verdict.text, it.difference?.let { (low, high) -> mapOf("from" to low, "to" to high) }) })
}

private fun side(of: Side) = listOf("${of.span.start}", "${of.span.end}", of.readings, of.enough, of.episodes, of.curve.map { listOf(it.minute, it.low, it.median, it.high) })

private fun tried(snapshots: List<Snapshot>): List<Pair<Trial, WallTime>> = changes(snapshots).map { it.at }.distinct().takeLast(4).flatMap { at ->
    class Of(val parameter: Parameter?, val slot: Int? = null, val block: DayPart? = null, val segments: List<Int>? = null)
    val ratios = ratioBlocks(snapshots.first { it.capturedAt == at }.schedule(Parameter.CARB_RATIO))
    val of = listOf(Of(null)) + Parameter.entries.map { Of(it) } +
        listOf(Of(Parameter.BASAL_RATE, 1410), Of(Parameter.BASAL_RATE, 1320, DayPart(1320, 360)), Of(Parameter.CORRECTION_FACTOR, 360)) +
        ratios.map { Of(Parameter.CARB_RATIO, null, DayPart(it.start, it.end), it.segments) }
    of.flatMapIndexed { i, one ->
        val trial = Trial("$at $i", one.parameter, one.slot, one.block, one.segments, at, null, null, Basis(at, if (i % 2 == 1) 45.0 else null), null)
        (if (i % 3 == 0) listOf(17, 95) else listOf(6, 40)).map { trial to at + it.days }
    }
}

/** Eighty days with basal alone at night and one meal at noon, with a change on the fortieth, as `_Steady` in Python has them. */
private fun steady(better: Boolean): List<Any?> {
    val start = WallTime.parse("2026-08-01 00:00:00")
    val change = start + 40.days
    val read = change + 540.minutes
    fun bad(day: Int) = day * 5 % 7 < if ((day < 40) == better) 4 else 1
    fun glucose(i: Int): Int {
        val day = i / 288
        return when {
            i % 288 in 12 until 18 && bad(day) -> 62 + day % 5
            i % 288 in 150 until 180 && bad(day) -> 200 + day * 11 % 40
            else -> 110 + Math.floorMod(Math.floorDiv(i - 144, 288) * 3, 20)
        }
    }
    fun settings(at: WallTime, basal: Double, factor: Int, ratio: Double, target: Int) =
        listOf("$at", 0L, "", 0L, listOf(0 to 8.0, 660 to ratio, 1080 to 8.0).joinToString(prefix = "[", postfix = "]") { (from, of) -> "[$from, $basal, $factor, $of, $target]" }, null, null, null, null)
    val history = History { sql, _ ->
        when (sql.substringAfter(" FROM ").substringBefore(' ')) {
            "cgm_readings" -> (0 until 80 * 288).filterNot { it / 288 % 9 == 0 && it % 288 in 60 until 200 }.map { listOf("${start + (5 * it).minutes}", glucose(it).toDouble()) }
            "basal_events" -> (0 until 80 * 288).map { i -> (if (i < 40 * 288 + 98) 0.8 else 0.7).let { listOf("${start + (5 * i).minutes}", "algorithmDelivery", 5.0, it, it) } }
            "bolus_events" -> (0 until 80).map { day ->
                val bolus = mapOf(0 to "${start + day.days + 720.minutes}", 1 to "Completed", 2 to 4.0, 4 to 40.0, 5 to if (day % 2 == 1) 100.0 + day else null,
                    14 to if (day < 40) 50.0 else 45.0, 15 to if (day < 40) 10.0 else 9.0, 17 to day.toLong())
                List(18) { bolus[it] }
            }
            "profile_settings" -> listOf(settings(start - 1.days, 0.8, 50, 10.0, 110), settings(read, 0.7, 45, 9.0, 100), settings(start + 60.days, 0.7, 45, 9.0, 110))
            else -> emptyList()
        }
    }

    fun of(parameter: Parameter?, at: WallTime = read, slot: Int? = null, block: DayPart? = null, segments: List<Int>? = null, before: Double? = null, after: Double? = null) =
        Trial("", parameter, slot, block, segments, at, before, after, null, null)
    fun basal(slot: Int?, block: DayPart? = null, at: Int = 540, before: Double? = 0.8, after: Double? = 0.7) = of(Parameter.BASAL_RATE, change + at.minutes, slot, block, null, before, after)
    fun ratio(segments: List<Int>?) = of(Parameter.CARB_RATIO, read, 660, DayPart(660, 1080), segments, 10.0, 9.0)
    val noon = change + 720.minutes
    val night = DayPart(1320, 360)
    val trials = listOf(
        of(null), of(Parameter.CORRECTION_FACTOR), of(Parameter.TARGET), basal(1320, night), basal(180), basal(null), ratio(listOf(660)), ratio(listOf(660, 700)), ratio(null),
        of(Parameter.CARB_RATIO, noon), of(Parameter.CORRECTION_FACTOR, noon), of(Parameter.CORRECTION_FACTOR, noon, 720), of(Parameter.TARGET, noon),
        basal(480, at = 490), basal(1320, night, at = 1320),
        basal(480, at = 480), basal(480, at = 480, before = 0.9), basal(480, at = 480, after = 0.6), basal(480, at = 480, before = null, after = null),
    )
    return trials.flatMapIndexed { i, trial ->
        listOf(41, 52, 80).map { days -> compared(compare(trial.copy(basis = Basis(read, if (i % 2 == 1) 48.0 else null)), history, start + days.days)) }
    }
}
