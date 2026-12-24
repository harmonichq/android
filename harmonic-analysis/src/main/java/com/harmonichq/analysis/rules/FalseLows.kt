package com.harmonichq.analysis.rules

import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.PromptResponse
import com.harmonichq.analysis.rows.WallTime
import kotlin.time.Duration.Companion.minutes

/** A low that Connor answered was not real, asked about at [anchor]. [span] is all of it, from the start of its fall to the end of its rebound. */
data class FalseLow(val anchor: WallTime, val span: Span)

/** Each low answered as not real, by when it starts. One whose readings are gone, or no longer low, is left out. */
fun falseLows(readings: List<CgmReading>, responses: List<PromptResponse>): List<FalseLow> {
    val valued = readings.filter { it.bg != null }
    return responses.filter { it.detector == "low" && it.answer == "false-low" }
        .mapNotNull { response -> excursion(valued, response.anchor)?.let { FalseLow(response.anchor, it) } }.sortedBy { it.span.start }
}

/** The readings less those of [falseLows], which no analysis may count. */
fun List<CgmReading>.without(falseLows: List<FalseLow>): List<CgmReading> {
    if (falseLows.isEmpty()) return this
    val kept = ArrayList<CgmReading>(size)
    var next = 0
    for (span in falseLows.map { it.span }.joined()) {
        kept += subList(next, maxOf(next, firstIndex { it.t >= span.start }))
        next = firstIndex { it.t > span.end }
    }
    return kept.apply { addAll(this@without.subList(next, this@without.size)) }
}

/** The whole of the low nearest to [anchor], or null with no low reading within 15 minutes of it. Every reading has a value. */
private fun excursion(readings: List<CgmReading>, anchor: WallTime): Span? {
    fun low(i: Int) = readings[i].bg!! <= LOW
    val near = (readings.firstIndex { it.t >= anchor - 15.minutes } until readings.firstIndex { it.t > anchor + 15.minutes })
        .filter(::low).minByOrNull { (readings[it].t - anchor).absoluteValue } ?: return null
    var first = near
    while (first > 0 && low(first - 1) && readings[first].t - readings[first - 1].t <= LOW_GAP) first--
    var last = near
    while (last < readings.lastIndex && low(last + 1) && readings[last + 1].t - readings[last].t <= LOW_GAP) last++
    val nadir = readings.subList(first, last + 1).minBy { it.bg!! }.t

    // Back up the fall, while each reading before is 4 mg/dL or more higher, for two hours at most.
    var start = first
    while (start > 0) {
        val before = readings[start - 1]
        if (readings[start].t - before.t > LOW_GAP || before.t < readings[first].t - 120.minutes || before.bg!! - readings[start].bg!! < 4.0) break
        start--
    }
    return Span(readings[start].t, reboundAfter(nadir, readings)?.end ?: nadir)
}
