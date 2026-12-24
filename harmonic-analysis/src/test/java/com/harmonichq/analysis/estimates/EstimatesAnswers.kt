package com.harmonichq.analysis.estimates

import com.harmonichq.analysis.rows.CarbEntry
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.basalAtPumpStep
import com.harmonichq.analysis.rows.carbRatioAtPumpStep
import kotlin.math.min
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The same as `estimates_answers.py`, from Kotlin. */
fun estimatesAnswers(history: History): Map<String, Any?> {
    val readings = history.readings()
    val boluses = history.boluses()
    val rates = history.basal().mapNotNull { it.rate }
    fun <T> List<T>.from(start: Int, count: Int) = subList(min(start, size), min(start + count, size))
    val samples = (0 until 13).flatMap { n -> (n until rates.size step rates.size / 25).map { rates.from(it, n) } } +
        listOf(rates.takeLast(40), rates.takeLast(200).filterIndexed { i, _ -> i % 7 == 0 })
    val medians = samples.map(::medianEstimate)
    val parts = boluses.map { Part(it.carbs ?: 0.0, it.units ?: 0.0) }
    val groups = listOf(0, 1, 2, 3, 5, 9, 20).flatMap { n ->
        (parts.indices step parts.size / 9).map { at -> List(n) { parts.from(at + it * 3, it % 4) } }
    } + listOf(listOf(listOf(Part(5.0, 0.0)), listOf(Part(3.0, 0.0), Part(2.0, 0.0))), listOf(listOf(Part(5.0, 0.0)), listOf(Part(3.0, 1.0)), listOf(Part(4.0, 0.0))))
    val signs = List(40) { k -> List(48) { slot -> List(slot * k % 90) { n -> if ((n * n + slot * 7 + k) % 11 > k % 12) 1 else -1 } } }
    val lows = causedLows(readings, boluses)
    val last = readings.last().t
    val changes = listOf(emptyMap(), (0 until 48 step 2).associateWith { last - (it * 3).days }, (0 until 48).associateWith { last - 1.days })
    val madeUp = boluses.mapIndexedNotNull { i, bolus ->
        CarbEntry(
            i.toLong(), bolus.t + (i % 7 * 45).minutes, if (i % 11 == 0) null else i % 40 * 0.7, "unknown",
            listOf("manual", "manual", "rise-prompt", "low-prompt")[i % 4], null, bolus.t,
        ).takeIf { i % 5 == 0 }
    }
    return mapOf(
        "medians" to medians.map(::estimate),
        "ratios" to groups.map { estimate(ratioEstimate(it)) },
        "excludes" to every(3, medians).flatMap { e ->
            listOf(::basalAtPumpStep, ::carbRatioAtPumpStep).map { step ->
                listOf(null, e.lo, e.hi, e.value, (e.lo ?: 0.0) - 0.0006, (e.hi ?: 0.0) + 0.0006, 0.5, 9.0).map { e.excludes(it, step) }
            }
        },
        "frequencies" to (0 until 45).flatMap { n -> (0..n).map { k -> Frequency(k, n).let { listOf(it.rate, it.lo, it.hi, it.wide) } } },
        "steps" to every(2, medians).flatMap { e ->
            listOf(null, 0.0, 0.1, 0.15, 0.55, e.value, (e.value ?: 0.4).let { if (it == 0.0) 0.4 else it } * 1.04, 1.3, 3.0, 4.0).flatMap { set ->
                listOf(-1, 0, 1).flatMap { direction ->
                    listOf(false, false, true).map { recur -> basalStep(set, e, direction, recur).let { listOf(it.rate, it.verdict.text, it.verdict.moves) } }
                }
            }
        },
        "directions" to signs.map { of -> directions(of).toSortedMap().map { listOf(it.key, it.value) } },
        "lows" to lows.map { listOf(text(it.t), it.bg, it.onBoard, it.cause.name, it.bolus?.let { bolus -> text(bolus.t) }, it.bolusUnits) },
        "night_lows" to listOf(10, 30, 90, 400).flatMap { back ->
            changes.map { since ->
                val nights = NightLows(lows.filter { it.t >= last - back.days }, since)
                List(48) { listOf(nights.recurAt(it), nights.at(it).map { low -> "${low.t}" }) }
            }
        },
        "steady" to listOf(history.carbEntries(), madeUp).flatMap { of -> listOf(20, 40, 60, 200).map { steady(history, of, last - it.days, last - (it - 20).days) } },
        "nothing_known" to listOf(SteadyTime(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()).minutes().size),
    )
}

private fun steady(history: History, entries: List<CarbEntry>, start: WallTime, end: WallTime): Map<String, Any?> {
    fun <T> near(rows: List<T>, time: (T) -> WallTime) = rows.filter { time(it) >= start - 1.days && time(it) <= end }
    val time = SteadyTime(near(history.basal()) { it.t }, near(history.readings()) { it.t }, near(history.boluses()) { it.t }, near(history.pumpEvents()) { it.t }, near(entries) { it.t })
    fun minutes(from: WallTime? = null, until: WallTime? = null) = time.minutes(from, until).map { listOf(text(it.t), it.rate, it.programmed) }
    return mapOf(
        "all" to minutes(), "some" to minutes(start + 7.minutes + 18.seconds, end - 1.days), "from" to minutes(end - 1.days), "until" to minutes(until = start + 1.days),
        "why" to (-2 until (end - start).inWholeDays.toInt() + 2).flatMap { n -> List(48) { time.whyNone((start + n.days).day, it).key } },
    )
}

private fun estimate(of: Estimate) = listOf(of.value, of.lo, of.hi, of.n, of.wide)

private fun <T> every(n: Int, of: List<T>) = of.filterIndexed { i, _ -> i % n == 0 }

private fun text(t: WallTime): String = t.toString() + "." + Math.floorMod(t.micros, 1_000_000L).toString().padStart(6, '0')
