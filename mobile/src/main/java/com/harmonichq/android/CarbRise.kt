package com.harmonichq.android

import com.harmonichq.ui.tuning.RoundNow
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt

/**
 * A carb-rise test's numbers: when glucose is flat, has risen and has levelled off, how far it rose, and
 * what is too much at Start. docs/adr/adr-221-carb-rise-test.md gives the reason for each.
 */
internal object CarbRise {
    /** Units on board, by the pump's own figure, over which a test cannot start. */
    const val MAX_ON_BOARD = 0.30
    /** Carbs eaten less long ago than this stand in the way of a start. */
    val CARBS_GONE_AFTER: Duration = Duration.ofHours(4)
    /** A reading older than this is not current, and two further apart, by more than they wobble, have a gap between them. */
    val GAP: Duration = Duration.ofMinutes(10)
    /** How long glucose is flat before he eats, and once it has levelled off. */
    val FLAT_FOR: Duration = Duration.ofMinutes(RoundNow.FLAT_FOR.toLong())
    /** Flat is no more than this, mg/dL, between the highest and lowest of any [FLAT_FOR]. */
    private const val FLAT_WITHIN = 10.0
    /** The most glucose may drift before the carbs, mg/dL in [FLAT_FOR]: down as flat allows, and up half of it, for a rise is left on. */
    private val STEADY = -FLAT_WITHIN..FLAT_WITHIN / 2
    /** This much, mg/dL, above the lowest is a rise, when two readings in a row are. */
    private const val RISEN = 15.0
    /** The rise began at the last reading this near the lowest, mg/dL. */
    private const val NEAR_LOWEST = 3.0
    /** Glucose this much lower, mg/dL, than [FALLING_OVER] ago is falling. */
    private const val FALLING = 8.0
    private val FALLING_OVER: Duration = Duration.ofMinutes(15)
    /** The most of the flat stretch before the carbs that the drift is worked out from. */
    private val DRIFT_OVER: Duration = Duration.ofMinutes(60)
    /** Fewer readings than this in half an hour say nothing. */
    private const val ENOUGH = 4
    /** Step 4 ends this long after the carbs at the soonest, and at the latest. */
    val SOONEST: Duration = Duration.ofMinutes(RoundNow.LEVEL_AFTER.toLong())
    val LATEST: Duration = Duration.ofMinutes(RoundNow.LEVEL_BY.toLong())
    /** "Not today" after this long at step 2. */
    val NOT_TODAY_AFTER: Duration = Duration.ofHours(2)

    /** A reading; [mgdl] is null for one the sensor gives no number, over 400. */
    data class Point(val at: Instant, val mgdl: Double?)

    /** Since when glucose has been flat up to its current reading; null when that one is old, or has no number. */
    fun flatSince(points: List<Point>, now: Instant): Instant? {
        val last = points.lastOrNull()?.takeIf { it.mgdl != null && it.at + GAP >= now } ?: return null
        var since = last.at
        for (i in points.lastIndex - 1 downTo 0) {
            val from = points[i]
            if (from.mgdl == null || isGap(from.at, points[i + 1].at)) break
            val window = points.subList(i, points.size).takeWhile { it.at <= from.at + FLAT_FOR + WOBBLE }.map { it.mgdl!! }
            if (window.max() - window.min() > FLAT_WITHIN) break
            since = from.at
        }
        return since
    }

    /** One missed reading is none, though the next comes seconds late. */
    private fun isGap(from: Instant, to: Instant) = from + GAP + WOBBLE < to

    /** Whole minutes from [from] to [to]: readings come seconds early or late. */
    fun minutes(from: Instant, to: Instant): Int = (Duration.between(from, to).seconds / 60.0).roundToInt()

    fun isFalling(points: List<Point>): Boolean {
        val last = points.lastOrNull()?.mgdl ?: return false
        val before = points.lastOrNull { it.at <= points.last().at - FALLING_OVER + WOBBLE }?.takeIf { it.at >= points.last().at - FALLING_OVER - GAP }
        return before?.mgdl != null && before.mgdl - last >= FALLING
    }

    /** When glucose began to rise, by the readings since the round first said eat; null while it has not. */
    fun riseBegan(points: List<Point>): Instant? {
        val known = points.filter { it.mgdl != null }
        for (i in 1..known.lastIndex) {
            val lowest = known.subList(0, i + 1).minOf { it.mgdl!! }
            if (known[i].mgdl!! - lowest >= RISEN && known[i - 1].mgdl!! - lowest >= RISEN)
                return known.subList(0, i).last { it.mgdl!! <= lowest + NEAR_LOWEST }.at
        }
        return null
    }

    /** What glucose did by itself before the carbs: its value [atCarbs] and its slope, mg/dL a second. */
    private class Drift(val carbsAt: Instant, val atCarbs: Double, val slope: Double) {
        val steady get() = slope * FLAT_FOR.seconds in STEADY
        fun off(p: Point) = p.mgdl?.let { it - slope * Duration.between(carbsAt, p.at).seconds }
    }

    /** The straight line through the flat stretch before the carbs, or its last half hour. Null with too few readings. */
    private fun drift(points: List<Point>, carbsAt: Instant): Drift? {
        val before = points.filter { it.at <= carbsAt }
        val from = minOf(flatSince(before, carbsAt) ?: carbsAt, carbsAt - FLAT_FOR - WOBBLE).coerceAtLeast(carbsAt - DRIFT_OVER - WOBBLE)
        val used = before.filter { it.at >= from && it.mgdl != null }.map { Duration.between(carbsAt, it.at).seconds.toDouble() to it.mgdl!! }
        if (used.size < ENOUGH) return null
        val (x, y) = used.map { it.first }.average() to used.map { it.second }.average()
        val slope = used.sumOf { (it.first - x) * (it.second - y) } / used.sumOf { (it.first - x) * (it.first - x) }
        return Drift(carbsAt, y - slope * x, slope)
    }

    /** Whether carbs eaten at the last of [points] would leave no more drift than a test that counts can have. */
    fun isSteady(points: List<Point>): Boolean = points.lastOrNull()?.let { drift(points, it.at) }?.steady == true

    /** What step 4 came to by [until]. */
    sealed interface Outcome {
        /** Glucose levelled off [mgdl] higher, with a fall before the carbs taken off and a rise left on. */
        data class Rise(val mgdl: Double) : Outcome
        data object NotLevel : Outcome
        data object NoReading : Outcome
    }

    fun outcome(points: List<Point>, carbsAt: Instant, until: Instant): Outcome {
        val drift = drift(points, carbsAt) ?: return Outcome.NoReading
        val seen = points.filter { it.at <= until && it.at >= until - FLAT_FOR - WOBBLE }
        val whole = seen.size >= ENOUGH && seen.none { it.mgdl == null } &&
            (listOf(until - FLAT_FOR) + seen.map { it.at } + until).zipWithNext().none { (a, b) -> isGap(a, b) }
        if (!whole) return Outcome.NoReading
        val asSeen = seen.map { it.mgdl!! }
        val driftOff = seen.map { drift.off(it)!! }
        // Whether the drift went on or stopped is not known. The higher of the two never reads low, which would ask for more insulin.
        val levels = if (drift.slope < 0) driftOff else asSeen
        // The drift alone, gone on or stopped, is no rise.
        val risen = minOf(asSeen.average(), driftOff.average()) - drift.atCarbs >= RISEN
        return if (drift.steady && risen && levels.max() - levels.min() <= FLAT_WITHIN) Outcome.Rise(levels.average() - drift.atCarbs) else Outcome.NotLevel
    }

    /** When step 4 ended, by the readings up to [now]: at the first that is level, or after [LATEST]. Null while it goes on. */
    fun finished(points: List<Point>, carbsAt: Instant, now: Instant): Instant? =
        points.map { it.at }.firstOrNull { it >= carbsAt + SOONEST && it <= minOf(now, carbsAt + LATEST) && outcome(points, carbsAt, it) is Outcome.Rise }
            ?: (carbsAt + LATEST).takeIf { it <= now }

    /** How far glucose is above what it was when he ate. */
    fun riseSoFar(points: List<Point>, carbsAt: Instant): Int? {
        val last = points.lastOrNull()?.takeIf { it.at > carbsAt }?.mgdl ?: return null
        val then = drift(points, carbsAt)?.atCarbs ?: return null
        return (last - then).roundToInt().coerceAtLeast(0)
    }

    /** How far a reading may be from its five minutes. */
    private val WOBBLE: Duration = Duration.ofMinutes(1)
}
