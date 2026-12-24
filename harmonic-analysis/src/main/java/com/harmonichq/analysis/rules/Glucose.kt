package com.harmonichq.analysis.rules

import com.harmonichq.analysis.python.sum
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.WallTime
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

internal const val LOW = 70.0
internal const val HIGH = 180.0

/** Readings of a low, or of a high, further apart than this are of two. */
internal val LOW_GAP = 30.minutes

/** One low: its lowest reading, the first of them where there are more, and its first and last. */
data class Low(val nadir: CgmReading, val start: WallTime, val end: WallTime)

/** One high, of 250 or more: its highest reading, the first of them where there are more, and its first and last. */
data class High(val peak: CgmReading, val start: WallTime, val end: WallTime)

/** The lows in [readings]: each run of readings at 70 or under, ended by one above it or by more than 30 minutes with none. */
fun lows(readings: List<CgmReading>): List<Low> = runs(readings) { it <= LOW }.map { run -> Low(run.minBy { it.bg!! }, run.first().t, run.last().t) }

/** The highs in [readings] that a cause is looked for: each run of readings at 250 or over, ended as a low is. */
fun highs(readings: List<CgmReading>): List<High> = runs(readings) { it >= 250.0 }.map { run -> High(run.maxBy { it.bg!! }, run.first().t, run.last().t) }

private inline fun runs(readings: List<CgmReading>, isPast: (Double) -> Boolean): List<List<CgmReading>> {
    val runs = ArrayList<MutableList<CgmReading>>()
    var open = false
    for (reading in readings) {
        if (reading.bg == null) continue
        val past = isPast(reading.bg)
        if (past) {
            if (open && reading.t - runs.last().last().t <= LOW_GAP) runs.last() += reading else runs += mutableListOf(reading)
        }
        open = past
    }
    return runs
}

/** Glucose at any moment, from [readings], where one is no more than [stale] from it. */
class GlucoseSeries(readings: List<CgmReading>, private val stale: Duration) {
    private val readings = readings.filter { it.bg != null }

    /** The reading nearest to [t], and of two as near the earlier. */
    fun nearest(t: WallTime): Double? {
        val next = readings.firstIndex { it.t >= t }
        return listOfNotNull(readings.getOrNull(next - 1), readings.getOrNull(next)).filter { (it.t - t).absoluteValue <= stale }
            .minByOrNull { (it.t - t).absoluteValue }?.bg
    }

    /**
     * How fast glucose changed over the [window] up to [t], in mg/dL a minute, by least squares. Null with fewer than
     * three readings, or with readings over less than half of it.
     */
    fun slope(t: WallTime, window: Duration): Double? {
        val within = readings.between(t - window, t)
        if (within.size < 3 || within.last().t.minutesSince(t) - within.first().t.minutesSince(t) < 0.5 * (window.inWholeMicroseconds / 1e6 / 60)) return null
        return Line.through(within, t)?.slope
    }
}

/** The least squares line through some readings. */
internal class Line private constructor(val slope: Double, private val meanX: Double, private val meanY: Double) {
    /** Where it is at the moment that its minutes count from. */
    val start: Double get() = meanY - slope * meanX

    companion object {
        /** Through [readings], in minutes from [from]. Null where all are at one time. */
        fun through(readings: List<CgmReading>, from: WallTime): Line? {
            val xs = readings.map { it.t.minutesSince(from) }
            val ys = readings.map { it.bg!! }
            val meanX = sum(xs) / xs.size
            val meanY = sum(ys) / ys.size
            val spread = sum(xs.map { (it - meanX) * (it - meanX) })
            if (spread == 0.0) return null
            return Line(sum(xs.indices.map { (xs[it] - meanX) * (ys[it] - meanY) }) / spread, meanX, meanY)
        }
    }
}

/** What came after a low: the highest reading ([peak]) before it was over, and when it was over ([end]). */
data class Rebound(val peak: CgmReading?, val end: WallTime)

/**
 * The rebound from a low whose lowest reading was at [nadir], over the three hours after it, and never past [stopAt],
 * the bolus of a next meal. It is over sooner once glucose settles between 70 and 180, once it is under 70 again
 * after having been back, or where no reading comes for more than 90 minutes. Null with no reading in that time.
 */
fun reboundAfter(nadir: WallTime, readings: List<CgmReading>, stopAt: WallTime? = null): Rebound? {
    val horizon = nadir + 180.minutes
    val stops = stopAt != null && stopAt <= horizon
    val after = readings.between(nadir, if (stops) stopAt else horizon).filter { it.bg != null && it.t > nadir }
    if (after.isEmpty()) return null
    var peak: CgmReading? = null
    var previous = nadir
    var back = false
    after.forEachIndexed { i, reading ->
        val bg = reading.bg!!
        if (reading.t - previous > 90.minutes) return Rebound(peak, previous)
        previous = reading.t
        if (bg < LOW) {
            if (back) return Rebound(peak, reading.t)
        } else if (bg <= HIGH) {
            back = true
            if (settles(after.subList(i, after.size))) return Rebound(peak, reading.t)
        }
        if (peak == null || bg > peak.bg!!) peak = reading
    }
    return Rebound(peak, if (stops) stopAt else after.last().t)
}

/** Whether glucose rests for the first 30 minutes of [readings]: all between 70 and 180, level, and none far from the level. */
private fun settles(readings: List<CgmReading>): Boolean {
    val start = readings[0].t
    val rest = readings.takeWhile { it.t - start <= 30.minutes }
    if (rest.last().t - start < 30.minutes || rest.any { it.bg!! !in LOW..HIGH }) return false
    val line = Line.through(rest, start)!!
    return abs(line.slope) <= 0.2 && rest.all { abs(it.bg!! - (line.slope * it.t.minutesSince(start) + line.start)) <= 20.0 }
}
