package com.harmonichq.ui.day

import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * Where each time of a day falls across its chart, in seconds from its left edge: midnight to midnight,
 * or, on a day the phone's clock changed, its stretches one after another as they were lived, so the
 * day is as long as it was and no hour is drawn over another or left empty (#181).
 */
internal class DayAxis(day: DayAnswer) {
    private val stretches = day.timeline.stretches.ifEmpty {
        listOf(Stretch(day.date.atStartOfDay(), day.date.plusDays(1).atStartOfDay(), null, null))
    }
    private val lengths = stretches.map { ChronoUnit.SECONDS.between(it.start, it.end) }
    private val starts = lengths.runningFold(0L, Long::plus)

    /** The day's length in seconds: 86,400 with no clock change. */
    val length: Long = starts.last()

    fun at(t: LocalDateTime, stretch: Int): Long = starts[stretch] + ChronoUnit.SECONDS.between(stretches[stretch].start, t)

    /** The same where the stretch is not known: of two that had [t], the last, as the analysis has it. Null where the day had no such time. */
    fun at(t: LocalDateTime): Long? = stretches.indexOfLast { t >= it.start && t <= it.end }.takeIf { it >= 0 }?.let { at(t, it) }

    /**
     * Whether time ran straight on from [stretch] into the next, through one move of the clock. It does not
     * where another day came between: the clock crossed midnight, and came back by a move the other way.
     */
    fun runsOn(stretch: Int): Boolean = stretches[stretch].after.let { it != null && it == stretches[stretch + 1].before }

    /** Where the clock moved, and by how many minutes. */
    val moves: List<Pair<Long, Int>> = buildList {
        stretches.forEachIndexed { i, s ->
            s.before?.let { add(starts[i] to it) }
            s.after?.let { if (i == stretches.lastIndex || !runsOn(i)) add(starts[i + 1] to it) }
        }
    }

    /** Midnight and every sixth hour the day had, with its words, in the order lived. */
    val hours: List<Pair<Long, String>> = stretches.flatMapIndexed { i, s ->
        (0..24 step 6).map { day.date.atStartOfDay().plusHours(it.toLong()) }.filter { it >= s.start && it <= s.end }
            .map { at(it, i) to HOURS.getValue(it.hour) }
    }.distinct()

    /** [span] of the wall clock wherever the day had some of it, in one piece where time ran on. */
    fun spans(span: Span): List<LongRange> = stretches.mapIndexedNotNull { i, s ->
        val from = maxOf(span.start, s.start)
        val to = minOf(span.end, s.end)
        if (to > from) at(from, i)..at(to, i) else null
    }.fold(emptyList()) { found, next ->
        if (found.lastOrNull()?.last == next.first) found.dropLast(1) + listOf(found.last().first..next.last) else found + listOf(next)
    }

    private companion object {
        val HOURS = mapOf(0 to "12 AM", 6 to "6 AM", 12 to "12 PM", 18 to "6 PM")
    }
}
