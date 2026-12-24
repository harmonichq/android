package com.harmonichq.analysis.rules

import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.WallTime
import kotlin.math.floor
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/** A stretch of time, both ends in it. */
data class Span(val start: WallTime, val end: WallTime)

/** The same time in fewer spans: in order, and those that overlap or touch as one. */
internal fun List<Span>.joined(): List<Span> = buildList {
    for (span in this@joined.sortedBy { it.start }) {
        val last = lastOrNull()
        if (last != null && span.start <= last.end) this[lastIndex] = Span(last.start, maxOf(last.end, span.end)) else add(span)
    }
}

/** The rows from [from] to [to], both in it. The rows are in time order. */
internal inline fun <T> List<T>.between(from: WallTime, to: WallTime, crossinline time: (T) -> WallTime): List<T> {
    val start = firstIndex { time(it) >= from }
    return subList(start, maxOf(start, firstIndex { time(it) > to }))
}

internal fun List<CgmReading>.between(from: WallTime, to: WallTime): List<CgmReading> = between(from, to) { it.t }

/** The first row that [isPast] holds for, or the size where it does for none. It holds for every row after one it holds for. */
internal inline fun <T> List<T>.firstIndex(crossinline isPast: (T) -> Boolean): Int = binarySearch { if (isPast(it)) 1 else -1 }.inv()

/** The minutes since [earlier]. */
internal fun WallTime.minutesSince(earlier: WallTime): Double = (micros - earlier.micros) / 1e6 / 60

/** Python's `timedelta(minutes=minutes)`, of zero or more: to the microsecond, a half to the even one. */
internal fun wallMinutes(minutes: Double): Duration {
    val whole = floor(minutes)
    val part = (minutes - whole) * 60e6
    val micros = whole.toLong() * 60_000_000 + floor(part).toLong()
    val rest = part - floor(part)
    return (micros + if (rest == 0.5) micros and 1 else Math.rint(rest).toLong()).microseconds
}
