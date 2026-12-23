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
    /** Fewer readings than this in half an hour say nothing. */
    private const val ENOUGH = 4
    /** The drift is worked out over this as well as [FLAT_FOR], for one that turned meanwhile, and from no fewer readings than [ENOUGH_FOR_TURN]. */
    private val TURN_OVER: Duration = Duration.ofMinutes(15)
    private const val ENOUGH_FOR_TURN = 3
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

    /** A straight line through readings: its value [atEnd] at [end], and its slope, mg/dL a second. */
    private class Line(val end: Instant, val atEnd: Double, val slope: Double) {
        fun at(t: Instant) = atEnd + slope * Duration.between(end, t).seconds
        val steady get() = slope * FLAT_FOR.seconds in STEADY
    }

    /** The lines through the last [FLAT_FOR] and the last [TURN_OVER] of the readings up to [end]. Null with too few. */
    private fun lines(points: List<Point>, end: Instant): List<Line>? {
        val before = points.filter { it.at <= end }
        val last = before.lastOrNull()?.at ?: return null
        return listOf(FLAT_FOR to ENOUGH, TURN_OVER to ENOUGH_FOR_TURN).map { (over, enough) ->
            val used = before.filter { it.at >= last - over - WOBBLE && it.mgdl != null }.map { Duration.between(end, it.at).seconds.toDouble() to it.mgdl!! }
            if (used.size < enough) return null
            val (x, y) = used.map { it.first }.average() to used.map { it.second }.average()
            val slope = used.sumOf { (it.first - x) * (it.second - y) } / used.sumOf { (it.first - x) * (it.first - x) }
            Line(end, y - slope * x, slope)
        }
    }

    /**
     * What glucose did by itself before the carbs: its value [atCarbs], the steepest [fall], 0 or less, and the
     * steepest [rise], 0 or more, both mg/dL a second. Where the lines differ it is what makes the carbs' rise
     * read higher: one that reads low would ask for more insulin.
     */
    private class Drift(val atCarbs: Double, val fall: Double, val rise: Double, val steady: Boolean)

    /** [knownTo] is the last reading known to be before the carbs: earlier than [carbsAt] when they were logged after glucose rose. */
    private fun drift(points: List<Point>, carbsAt: Instant, knownTo: Instant): Drift? {
        val known = lines(points, knownTo) ?: return null
        // A fall that began after [knownTo] counts too, down to its lowest reading: a rise since then may be the carbs' own.
        val lowest = points.filter { it.at > knownTo && it.at <= carbsAt && it.mgdl != null }.minByOrNull { it.mgdl!! }
        val all = known + lowest?.let { lines(points, it.at) }.orEmpty()
        val fall = all.minOf { it.slope }.coerceAtMost(0.0)
        return Drift(all.minOf { it.at(carbsAt) }, fall, known.maxOf { it.slope }.coerceAtLeast(0.0), known.all { it.steady } && fall * FLAT_FOR.seconds in STEADY)
    }

    /** Whether carbs eaten at the last of [points] would leave no more drift than a test that counts can have. */
    fun isSteady(points: List<Point>): Boolean = points.lastOrNull()?.let { lines(points, it.at) }?.all { it.steady } == true

    /** What step 4 came to by [until]. */
    sealed interface Outcome {
        /** Glucose levelled off [mgdl] higher, with a fall before the carbs taken off and a rise left on. */
        data class Rise(val mgdl: Double) : Outcome
        data object NotLevel : Outcome
        data object NoReading : Outcome
    }

    fun outcome(points: List<Point>, carbsAt: Instant, until: Instant, knownTo: Instant = carbsAt): Outcome {
        val drift = drift(points, carbsAt, knownTo) ?: return Outcome.NoReading
        val seen = points.filter { it.at <= until && it.at >= until - FLAT_FOR - WOBBLE }
        val whole = seen.size >= ENOUGH && seen.none { it.mgdl == null } &&
            (listOf(until - FLAT_FOR) + seen.map { it.at } + until).zipWithNext().none { (a, b) -> isGap(a, b) }
        if (!whole) return Outcome.NoReading
        fun off(slope: Double) = seen.map { it.mgdl!! - slope * Duration.between(carbsAt, it.at).seconds }
        val levels = off(drift.fall)
        // The drift alone, gone on or stopped, is no rise.
        val risen = off(drift.rise).average() - drift.atCarbs >= RISEN
        return if (drift.steady && risen && levels.max() - levels.min() <= FLAT_WITHIN) Outcome.Rise(levels.average() - drift.atCarbs) else Outcome.NotLevel
    }

    /** When step 4 ended, by the readings up to [now]: at the first that is level, or after [LATEST]. Null while it goes on. */
    fun finished(points: List<Point>, carbsAt: Instant, now: Instant, knownTo: Instant = carbsAt): Instant? =
        points.map { it.at }.firstOrNull { it >= carbsAt + SOONEST && it <= minOf(now, carbsAt + LATEST) && outcome(points, carbsAt, it, knownTo) is Outcome.Rise }
            ?: (carbsAt + LATEST).takeIf { it <= now }

    /** How far glucose is above what it was when he ate. */
    fun riseSoFar(points: List<Point>, carbsAt: Instant, knownTo: Instant = carbsAt): Int? {
        val last = points.lastOrNull()?.takeIf { it.at > carbsAt }?.mgdl ?: return null
        val then = drift(points, carbsAt, knownTo)?.atCarbs ?: return null
        return (last - then).roundToInt().coerceAtLeast(0)
    }

    /** How far a reading may be from its five minutes. */
    private val WOBBLE: Duration = Duration.ofMinutes(1)
}
