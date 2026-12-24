package com.harmonichq.analysis.changes

import com.harmonichq.analysis.rows.DayPart
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.Snapshot
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.basalHeld
import com.harmonichq.analysis.rows.changes
import com.harmonichq.analysis.rows.heldByBoluses
import com.harmonichq.analysis.rows.ratioBlocks
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The same as `changes_answers.py`, from Kotlin. */
fun changesAnswers(store: Rows): Map<String, Any?> {
    val history = History(store)
    val now = history.latestRecord()!!
    val watched = watchedChanges(store, history)
    return mapOf(
        "pump" to pumpChanges(history.snapshots).map { change ->
            listOf("${change.at}", "${change.readBefore}", change.moved.entries.associate { (parameter, moved) -> parameter.key to moved.map { listOf(it.part.start, it.part.end, it.before, it.after) } })
        },
        "watched" to watched.all.map { (trial, days) ->
            listOf(
                trial.id, trial.parameter?.key ?: "profile", trial.block?.let { listOf(it.start, it.end) }, "${trial.changedAt}", trial.before, trial.after, days,
                trial.ending?.verdicts?.entries?.associate { (figure, verdict) -> figure.key to verdict.text }.orEmpty(),
                compared(compare(trial, history, minOf(now, trial.ending?.at ?: now))),
            )
        },
        "active" to listOf(watched.active?.trial?.id, watched.canEnd),
        "reconciled" to listOf(emptyList<Trial>() to emptyList(), trials(store).map { it.copy(ending = null) } to doneSuggestions(store)).map { (saved, done) ->
            val all = (done + madeUp(history.snapshots)).sortedByDescending { it.at }
            saved(reconciled(saved, all, null, history)) + ("waiting" to all.waiting().map { "setting:${it.key}" }.sorted())
        },
        "restless" to List(6) { Restless(it).looked() },
        "half_hours" to asOneChange(halfHours()).map { (of, part) -> listOf(of, part?.let { listOf(it.start, it.end) }) },
        "better" to steady(better = true),
        "worse" to steady(better = false),
        "tried" to tried(history.snapshots).map { (trial, until) -> listOf(trial.id, "$until", compared(compare(trial, history, until))) },
    )
}

/** A suggestion marked as done two hours before each change of the pump's settings, and one after the last. */
private fun madeUp(snapshots: List<Snapshot>): List<DoneSuggestion> = pumpChanges(snapshots).map { it.at }.let { pump -> pump.map { it - 2.hours } + pump.takeLast(1).map { it + 2.hours } }
    .mapIndexed { i, at -> Parameter.entries[i % 4].let { DoneSuggestion(at, it, listOf(it to i * 200 % 1440), DoneState.WAITING) } }

private fun saved(of: Reconciled) = mapOf(
    "new" to of.new.sortedBy { it.id }.map {
        listOf(
            it.id, it.parameter?.key ?: "profile", it.slot?.let(::clock), it.block?.let { block -> listOf(block.start, block.end) }, it.segments,
            "${it.changedAt}", it.before, it.after, it.basis?.let { basis -> "${basis.settingsReadAt}" },
        )
    },
    "ended" to of.ended.toSortedMap().map { (id, it) -> listOf(id, it.how.key, "${it.at}", it.verdicts.entries.associate { (figure, verdict) -> figure.key to verdict.text }) },
    "watched" to listOf(of.watched?.id, of.watched?.let { "${it.changedAt}" }),
    "settled" to of.settled.map { listOf("${it.suggestion.at}", it.onPump, "${it.readAt}") },
)

/** A hundred days with twenty changes, as `_Restless` in Python has them. */
private class Restless(private val seed: Int) {
    private val start = WallTime.parse("2026-08-01 00:00:00")
    private val values = mapOf(
        Parameter.BASAL_RATE to listOf(0.8, 0.7, 0.9), Parameter.CORRECTION_FACTOR to listOf(50.0, 45.0, 55.0),
        Parameter.CARB_RATIO to listOf(10.0, 9.0, 11.0), Parameter.TARGET to listOf(110.0, 100.0, 120.0),
    )
    private val changes = List(20) { k -> (k - if (k % 5 == 4) 1 else 0).let { j -> (j * j * j * 977 + seed * 3571 + j * 7919) % 143000 + 400 * (k - j) } to k }.sortedWith(compareBy({ it.first }, { it.second }))

    private fun at(minute: Int): List<Map<Parameter, Double>> {
        val quarters = List(4) { values.mapValues { (_, of) -> of[0] }.toMutableMap() }
        for ((_, k) in changes.takeWhile { it.first <= minute }) {
            val parameter = Parameter.entries[(k * 5 / 3 + seed) % 4]
            for (quarter in 0..k % 3) quarters[(k + quarter) % 4][parameter] = values.getValue(parameter)[(k / 2 + seed) % 3]
        }
        return quarters
    }

    private fun programmed(minute: Int) = at(minute)[minute % 1440 / 360]

    private val history = History { sql, _ ->
        when (sql.substringAfter(" FROM ").substringBefore(' ')) {
            "(SELECT" -> listOf(listOf("${start + 100.days}"))
            "basal_events" -> (10 until 144000 step 30).map { listOf("${start + it.minutes}", "algorithmDelivery", 30.0, 0.8, programmed(it)[Parameter.BASAL_RATE]) }
            "bolus_events" -> List(100) { day -> listOf(420, 750, 1110, 1300).map { day * 1440 + it } }.flatten().map { m ->
                val of = programmed(m)
                val bolus = mapOf(0 to "${start + m.minutes}", 1 to "Completed", 2 to 4.0, 4 to 40.0, 14 to of[Parameter.CORRECTION_FACTOR], 15 to of[Parameter.CARB_RATIO], 16 to of[Parameter.TARGET], 17 to m.toLong())
                List(18) { bolus[it] }
            }
            "profile_settings" -> (55 * 1440 until 144000 step 180).map { m ->
                val segments = at(m).mapIndexed { i, of -> "[${i * 360}, ${of[Parameter.BASAL_RATE]}, ${of[Parameter.CORRECTION_FACTOR]!!.toInt()}, ${of[Parameter.CARB_RATIO]}, ${of[Parameter.TARGET]!!.toInt()}]" }
                listOf("${start + m.minutes}", 0L, "", 0L, "$segments", null, null, null, null)
            }
            else -> emptyList()
        }
    }

    private fun trial(id: String, parameter: Parameter?, slot: Int?, block: DayPart?, at: WallTime, before: Double?, after: Double?) = Trial(id, parameter, slot, block, null, at, before, after, null, null)

    private fun look(saved: List<Trial>) = reconciled(saved.sortedBy { it.id }.sortedByDescending { it.changedAt }, emptyList(), null, history).let { of ->
        listOf(
            of.new.sortedBy { it.id }.map { listOf(it.id, it.slot?.let(::clock), it.block?.let { block -> listOf(block.start, block.end) }, "${it.changedAt}", it.before, it.after) },
            of.ended.toSortedMap().map { (id, it) -> listOf(id, it.how.key, "${it.at}") },
        )
    }

    fun looked(): List<Any?> {
        val old = seenChanges(history, emptyList()).sortedWith(compareBy({ it.at }, { it.parameter?.key ?: "profile" }, { it.slot?.let(::clock).orEmpty() }, { it.after ?: 0.0 })).flatMapIndexed { i, one ->
            when {
                one.onPump == null -> one.halfHours.ifEmpty { listOf(one) }.map { trial("$i ${it.slot?.let(::clock) ?: "None"}", it.parameter, it.slot, null, if (i % 3 > 0) it.firstThatDay!! else it.at, it.before, it.after) }
                i % 2 == 1 -> listOf(trial("$i", one.parameter, one.slot, null, one.at - 60.minutes, one.before, one.after))
                else -> emptyList()
            }
        }
        val pump = pumpChanges(history.snapshots).flatMapIndexed { i, change ->
            change.moved.flatMap { (parameter, moved) -> moved.map { trial("pump $i ${parameter.key} ${it.part.start}", parameter, it.part.start, it.part.takeIf { parameter == Parameter.CARB_RATIO }, change.at, it.before, it.after) } }
        }
        val boluses = history.boluses()
        val held = listOf(
            Triple(Parameter.CORRECTION_FACTOR, null, heldByBoluses(boluses) { it.correctionFactor }), Triple(Parameter.CARB_RATIO, null, heldByBoluses(boluses) { it.carbRatio }),
            Triple(Parameter.TARGET, null, heldByBoluses(boluses) { it.target }),
        ) + (0 until 48 step 13).map { Triple(Parameter.BASAL_RATE, it * 30, basalHeld(history.basal(), it * 30)) }
        val given = held.flatMap { (parameter, slot, of) ->
            of.zipWithNext().mapIndexed { i, (before, after) ->
                trial("given $i ${parameter.key} ${slot?.let(::clock) ?: "None"}", parameter, slot, null, if (i % 2 == 1) after.firstThatDay else after.start, before.value, after.value)
            }
        }
        return listOf(look(emptyList()), look(old + pump + given))
    }
}

private fun clock(minute: Int) = "%02d:%02d".format(minute / 60, minute % 60)

/** Half hours that changed by themselves, in runs, over midnight, twice over, and all day. */
private fun halfHours(): List<HalfHour<Int>> = List(400) { i ->
    val day = i / 50 * 5
    val rate = if (i % 50 * (i / 50) % 11 < 8) 0.8 else 0.9
    HalfHour(i * 7 % 48, WallTime.parse("2026-08-01 00:00:00") + (day * 1440 + i * i % 1700).minutes, rate, 0.7, i)
} + List(48) { HalfHour((it + 20) % 48, WallTime.parse("2026-12-01 00:00:00") + (it * 30).minutes, 0.8, 0.7, 400 + it) }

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
