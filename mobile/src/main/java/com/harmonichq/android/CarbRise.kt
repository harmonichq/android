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
    /** A reading comes this often. */
    private val EVERY: Duration = Duration.ofMinutes(5)
    /** More readings missed than this in the [FLAT_FOR] before the carbs can hide a fall. */
    private const val MAY_MISS = 1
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
    fun riseBegan(points: List<Point>): Instant? = untilRisen(points)?.let { seen ->
        // Not the lowest of a long wait: glucose can have crept up since, and the test would be over before the carbs had acted.
        val lately = lately(seen)
        val lowest = lately.minOf { it.mgdl!! }
        lately.last { it.mgdl!! <= lowest + NEAR_LOWEST }.at
    }

    private fun lately(seen: List<Point>) = seen.filter { it.at >= seen.last().at - FLAT_FOR - WOBBLE }

    /** The readings up to the first that shows glucose has risen; null while none does. */
    private fun untilRisen(points: List<Point>): List<Point>? {
        val known = points.filter { it.mgdl != null }
        for (i in 1..known.lastIndex) {
            val lowest = known.subList(0, i + 1).minOf { it.mgdl!! }
            if (known[i].mgdl!! - lowest >= RISEN && known[i - 1].mgdl!! - lowest >= RISEN) return known.subList(0, i + 1)
        }
        return null
    }

    /** A straight line through readings: its value [atEnd] at [end], and its slope, mg/dL a second. */
    private class Line(val end: Instant, val atEnd: Double, val slope: Double) {
        /** A rise is not carried on: it may have stopped, and would then be taken off the carbs' own. */
        fun at(t: Instant) = atEnd + slope.coerceAtMost(0.0) * Duration.between(end, t).seconds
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

    /** The lines for carbs eaten [at]. Null too with more than [MAY_MISS] readings missed in the [FLAT_FOR] before. */
    private fun linesAtCarbs(points: List<Point>, at: Instant): List<Line>? {
        val before = points.filter { it.at <= at && it.mgdl != null }
        val last = before.lastOrNull()?.at ?: return null
        // Counted back from the last one, for he can eat between two, and then those due since.
        val due = 0..(FLAT_FOR.seconds / EVERY.seconds).toInt() - (Duration.between(last, at).seconds / EVERY.seconds).toInt()
        val came = before.map { (Duration.between(it.at, last).seconds / EVERY.seconds.toDouble()).roundToInt() }.distinct().count { it in due }
        return if (came > FLAT_FOR.seconds / EVERY.seconds - MAY_MISS) lines(points, at) else null
    }

    /**
     * What glucose did by itself before the carbs: its value [atCarbs], the steepest [fall], 0 or less, and the
     * steepest [rise], 0 or more, both mg/dL a second. Where the lines differ it is what makes the carbs' rise
     * read higher: one that reads low would ask for more insulin.
     */
    private class Drift(val atCarbs: Double, val fall: Double, val rise: Double, val steady: Boolean)

    /**
     * The test's carbs: logged as eaten [at], [toldAt] being the reading at which he was first told to eat. [dated] when they were
     * logged after glucose rose, so that [at] is by the readings. Either way they can have acted before [at].
     */
    class Eaten(val at: Instant, val toldAt: Instant = at, val dated: Boolean = false)

    private fun drift(points: List<Point>, eaten: Eaten): Drift? {
        val last = linesAtCarbs(points, eaten.at) ?: return null
        val known = if (eaten.dated) lines(points, eaten.toldAt) ?: return null else last
        // The carbs' own rise can hide a fall from the lines that end at them. So those that end while he waited count too,
        // for a fall alone. Only the last [FLAT_FOR] of a wait: a fall from before it says nothing of glucose at the carbs.
        val waited = points.filter { it.at >= maxOf(eaten.toldAt, eaten.at - FLAT_FOR - WOBBLE) && it.at <= eaten.at && it.mgdl != null }
        // He can have eaten well before the date of carbs logged late.
        if (eaten.dated && waited.any { linesAtCarbs(points, it.at) == null }) return null
        fun ending(at: List<Instant>) = at.distinct().flatMap { lines(points, it).orEmpty() }
        val lowest = ending(listOfNotNull(waited.minByOrNull { it.mgdl!! }?.at))
        // Glucose that crept up and then fell can have its lowest before the fall: that is taken off by the lines that end in it.
        // The date of carbs logged late can be before he ate, so for them these go on until the rise was seen.
        val seen = if (eaten.dated) untilRisen(points.filter { it.at >= eaten.toldAt }) ?: return null else emptyList()
        val all = last + ending((waited + seen.filter { it.at > eaten.at }).map { it.at })
        // A rise so slow that glucose was flat all the while can be a drift, and says nothing of when he ate.
        val ate = !eaten.dated || lately(seen).let { l -> l.maxOf { it.mgdl!! } - l.minOf { it.mgdl!! } > FLAT_WITHIN }
        return Drift(
            all.minOf { it.at(eaten.at) }, all.minOf { it.slope }.coerceAtMost(0.0), known.maxOf { it.slope }.coerceAtLeast(0.0),
            steady = ate && known.all { it.steady } && lowest.all { it.slope * FLAT_FOR.seconds >= STEADY.start },
        )
    }

    /** Whether carbs eaten at the last of [points] would leave no more drift than a test that counts can have. */
    fun isSteady(points: List<Point>): Boolean = points.lastOrNull()?.let { linesAtCarbs(points, it.at) }?.all { it.steady } == true

    /** What step 4 came to by [until]. */
    sealed interface Outcome {
        /** Glucose levelled off [mgdl] higher, with a fall before the carbs taken off and a rise left on. */
        data class Rise(val mgdl: Double) : Outcome
        data object NotLevel : Outcome
        data object NoReading : Outcome
    }

    fun outcome(points: List<Point>, eaten: Eaten, until: Instant): Outcome {
        val drift = drift(points, eaten) ?: return Outcome.NoReading
        val seen = points.filter { it.at <= until && it.at >= until - FLAT_FOR - WOBBLE }
        val whole = seen.size >= ENOUGH && seen.none { it.mgdl == null } &&
            (listOf(until - FLAT_FOR) + seen.map { it.at } + until).zipWithNext().none { (a, b) -> isGap(a, b) }
        if (!whole) return Outcome.NoReading
        fun off(slope: Double) = seen.map { it.mgdl!! - slope * Duration.between(eaten.at, it.at).seconds }
        val levels = off(drift.fall)
        // The drift alone, gone on or stopped, is no rise.
        val risen = off(drift.rise).average() - drift.atCarbs >= RISEN
        return if (drift.steady && risen && levels.max() - levels.min() <= FLAT_WITHIN) Outcome.Rise(levels.average() - drift.atCarbs) else Outcome.NotLevel
    }

    /** When step 4 ended, by the readings up to [now]: at the first that is level, or after [LATEST]. Null while it goes on. */
    fun finished(points: List<Point>, eaten: Eaten, now: Instant): Instant? =
        points.map { it.at }.firstOrNull { it >= eaten.at + SOONEST && it <= minOf(now, eaten.at + LATEST) && outcome(points, eaten, it) is Outcome.Rise }
            ?: (eaten.at + LATEST).takeIf { it <= now }

    /** How far glucose is above what it was when he ate. */
    fun riseSoFar(points: List<Point>, eaten: Eaten): Int? {
        val last = points.lastOrNull()?.takeIf { it.at > eaten.at }?.mgdl ?: return null
        val then = drift(points, eaten)?.atCarbs ?: return null
        return (last - then).roundToInt().coerceAtLeast(0)
    }

    /** How far a reading may be from its five minutes. */
    private val WOBBLE: Duration = Duration.ofMinutes(1)
}
