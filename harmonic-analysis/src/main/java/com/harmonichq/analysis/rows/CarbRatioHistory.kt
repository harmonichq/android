package com.harmonichq.analysis.rows

import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.python.repr
import java.math.BigDecimal
import java.util.Base64

/** A part of the day at one carb ratio, in minutes since midnight. It runs past midnight where [end] is not after [start]. */
data class RatioBlock(
    val start: Int,
    val end: Int,
    /** Null where the pump's own value is not a ratio, which then proves nothing. */
    val ratio: Double?,
    /** Where each of the profile's segments in it starts. */
    val segments: List<Int>,
) {
    operator fun contains(minute: Int): Boolean = if (end > start) minute in start until end else minute >= start || minute < end

    fun overlaps(from: Int, to: Int): Boolean =
        arcs(start, end).any { a -> arcs(from, to).any { b -> maxOf(a.first, b.first) <= minOf(a.last, b.last) } }

    private fun arcs(from: Int, to: Int) = if (to > from) listOf(from until to) else listOf(from until DAY, 0 until to)
}

/** A block of the day and its carb ratio at some time in the past, which meals of that time are evidence for. */
data class PastBlock(val start: Int, val end: Int, val ratio: Double) {
    /** Its name in the app's answers, which is the same whenever it is worked out. */
    val id: String get() = name("ich1_", listOf(start, end, ratioText(ratio)))
}

/** The boluses of one meal, or of several run together, with the ratio that the pump put on each. */
class MealRunEvidence(val start: WallTime, val end: WallTime, val boluses: List<Pair<WallTime, Double?>>)

/** [until] is when the settings changed next, or null where they have not. */
data class ProvenRun(val block: PastBlock, val until: WallTime?)

private const val DAY = 1440

/** The name of a run of meals in the app's answers, from the time of its first bolus. */
fun mealRunId(start: WallTime): String = name("icr1_", listOf(start.toString().replace(' ', 'T')))

private fun name(prefix: String, of: List<Any>) =
    prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(json(of, compact = true).toByteArray(Charsets.US_ASCII))

private fun ratioText(ratio: Double) = BigDecimal(repr(ratio)).stripTrailingZeros().toPlainString()

/** The day's blocks of one carb ratio each, the last joined to the first where they are the same. */
fun ratioBlocks(schedule: List<Programmed>): List<RatioBlock> {
    val sorted = schedule.sortedWith(compareBy(Programmed::start, Programmed::value))
    val blocks = ArrayList<RatioBlock>()
    sorted.forEachIndexed { i, segment ->
        val end = sorted.getOrNull(i + 1)?.start ?: DAY
        val ratio = segment.value.takeIf { it > 0 }
        val last = blocks.lastOrNull()
        if (last != null && last.ratio == ratio) blocks[blocks.lastIndex] = last.copy(end = end, segments = last.segments + segment.start)
        else blocks += RatioBlock(segment.start, end, ratio, listOf(segment.start))
    }
    if (blocks.size > 1 && blocks.first().ratio == blocks.last().ratio) {
        val tail = blocks.removeAt(blocks.lastIndex)
        blocks[0] = blocks[0].let { it.copy(start = tail.start, segments = tail.segments + it.segments) }
    }
    return blocks
}

private class Interval(val start: WallTime, val profile: Int, val blocks: List<RatioBlock>)

/**
 * The runs, by when each started, that are proof of one block's carb ratio: all of the run is inside one stretch of
 * unchanged settings and one block, and the pump put that block's ratio on every bolus. A switch of profile ends a
 * stretch even where the new one has the same ratios. The rest are left out.
 */
fun proveRuns(runs: List<MealRunEvidence>, snapshots: List<Snapshot>): Map<WallTime, ProvenRun> {
    val intervals = ArrayList<Interval>()
    for (snapshot in snapshots.sortedBy { it.capturedAt }) {
        val blocks = ratioBlocks(snapshot.schedule(Parameter.CARB_RATIO))
        if (intervals.lastOrNull()?.let { it.profile == snapshot.activeProfile && it.blocks == blocks } != true) {
            intervals += Interval(snapshot.capturedAt, snapshot.activeProfile, blocks)
        }
    }
    val proven = LinkedHashMap<WallTime, ProvenRun>()
    for (run in runs.sortedBy { it.start }) {
        val i = intervals.indexOfLast { it.start <= run.start }
        if (i < 0) continue
        val until = intervals.getOrNull(i + 1)?.start
        if (until != null && run.end >= until) continue
        val block = run.boluses.map { (t, _) -> intervals[i].blocks.firstOrNull { t.minuteOfDay in it } }.distinct().singleOrNull() ?: continue
        val ratio = block.ratio ?: continue
        if (run.boluses.all { it.second == ratio }) proven[run.start] = ProvenRun(PastBlock(block.start, block.end, ratio), until)
    }
    return proven
}

/** The ratios that [schedule] has now over a past block's part of the day, lowest first, or none where one of them is not a ratio. */
fun ratiosNow(past: PastBlock, schedule: List<Programmed>): List<Double> {
    val blocks = ratioBlocks(schedule).filter { it.overlaps(past.start, past.end) }
    return if (blocks.any { it.ratio == null }) emptyList() else blocks.mapNotNull { it.ratio }.distinct().sorted()
}
