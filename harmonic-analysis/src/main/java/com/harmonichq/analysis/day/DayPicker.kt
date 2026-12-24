package com.harmonichq.analysis.day

import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rules.HIGH
import com.harmonichq.analysis.rules.LOW
import com.harmonichq.analysis.rules.falseLows
import com.harmonichq.analysis.rules.lows
import com.harmonichq.analysis.rules.without
import java.time.LocalDate
import java.time.YearMonth

/** A week of the months either side, which the picker's first and last weeks run into. */
private const val BESIDE = 7

/** Of a day's readings, one in this many is on its curve. */
private const val CURVE_STEP = 6

/** The date picker's days for [month], each with its curve, lows, highs and time in range, named as the app reads it. */
fun dayPicker(store: Rows, month: YearMonth): Map<String, Any?> {
    val days = month.atDay(1).toEpochDay() - BESIDE..month.atEndOfMonth().toEpochDay() + BESIDE
    // A low on the first day can be part of the rebound of a false one of the day before.
    var from = days.first - 1
    var until = days.last + 1
    fun read(from: Long, until: Long) = History(store, midnight(from), midnight(until)).readings()
    // A low that runs over an edge of what is read is read whole, a day at a time.
    var readings = read(from, until)
    while (startsLow(readings)) readings = (read(--from, from + 1).ifEmpty { break }) + readings
    while (startsLow(readings.asReversed())) readings = readings + read(until, ++until).ifEmpty { break }
    val lows = lows(readings.without(falseLows(readings, History(store).promptResponses))).groupingBy { it.nadir.t.day }.eachCount()
    val byDay = readings.filter { it.bg != null }.groupBy { it.t.day }
    return mapOf("month" to "$month", "days" to days.map { day ->
        val valued = byDay[day].orEmpty()
        mapOf(
            "iso" to "${LocalDate.ofEpochDay(day)}", "has_data" to valued.isNotEmpty(),
            "lows" to if (valued.isEmpty()) 0 else lows[day] ?: 0, "highs" to highs(valued),
            "tir" to if (valued.isEmpty()) 0 else round(valued.count { it.bg!! in LOW..HIGH }.toDouble() / valued.size * 100), "curve" to curve(valued),
        )
    })
}

private fun startsLow(readings: List<CgmReading>) = readings.firstOrNull { it.bg != null }?.let { it.bg!! <= LOW } ?: false

/** How many times glucose went above range, or was above it at the day's first reading. */
private fun highs(readings: List<CgmReading>) = readings.indices.count { i -> readings[i].bg!! > HIGH && (i == 0 || readings[i - 1].bg!! <= HIGH) }

/** The curve, by how much of the day has gone. It ends at the last reading. */
private fun curve(readings: List<CgmReading>): List<Map<String, Double?>> =
    readings.filterIndexed { i, _ -> i % CURVE_STEP == 0 || i == readings.lastIndex }.map {
        val second = (it.t - midnight(it.t.day)).inWholeSeconds
        mapOf("x" to round((second / 3600 + second / 60 % 60 / 60.0 + second % 60 / 3600.0) / 24, 4), "bg" to it.bg)
    }
