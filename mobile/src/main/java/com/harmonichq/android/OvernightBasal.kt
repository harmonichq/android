package com.harmonichq.android

import com.harmonichq.suggestions.PumpProfile
import com.harmonichq.ui.insights.TuningReading
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * An overnight basal round's numbers: when bedtime is, how far glucose drifted, when a night says nothing, the
 * rate that would have held, and when the basal is known to hold. docs/adr/adr-223-overnight-basal.md gives the reason for each.
 */
internal object OvernightBasal {
    /** The setting's hours, midnight to 6 AM. */
    private const val MORNING = 6 * 60
    private const val DAY = 24 * 60
    /** A night counts with this much measured, so none starts, and step 1 lapses, this long before morning. */
    val COUNTS_WITH: Duration = Duration.ofHours(3)
    /** The glucose, mg/dL, a round is offered at. */
    val GLUCOSE = 70..180
    /** Bedtime is this either side of the Sleep schedule's start. */
    private const val EITHER_SIDE = 60
    /** Bedtime with no Sleep schedule tonight: 10 PM to midnight. */
    private val NO_SCHEDULE = 22 * 60..DAY
    /** A Sleep schedule that starts from 6 PM on, or by 3 AM, is tonight's. */
    private const val EVENING = 18 * 60
    /** Longer than this with no reading, at either end too, is no reading. */
    private val NO_READING_AFTER: Duration = Duration.ofMinutes(30)
    /** Half an hour's mean further than this, mg/dL, from the straight line is not steady. */
    private const val STEADY_WITHIN = 15.0
    /** The waiting step says a drift once it has this much to go by. */
    private val DRIFT_AFTER: Duration = Duration.ofHours(1)
    /** Basal missed this long before a night still raises glucose in it. */
    val BEFORE: Duration = Duration.ofHours(2)
    /** The most of it that can be missed. */
    private val STOPPED_WITHIN: Duration = Duration.ofMinutes(15)
    /** The most a drift can be, mg/dL per hour either way, for the basal to hold. */
    private const val SMALL_DRIFT = 2.5

    /** One of the pump's Sleep schedules: when it starts, in minutes after midnight, and on which days. */
    data class Sleep(val startMin: Int, val days: Set<DayOfWeek>)

    /** A night as real moments: when bedtime [opens] and [closes], and its midnight and morning. [evening] is the day it began on. */
    data class Night(val evening: LocalDate, val opens: Instant, val closes: Instant, val midnight: Instant, val morning: Instant) {
        val lastStart: Instant get() = morning - COUNTS_WITH
    }

    /** The night it is [now], or the next one by day, when the pump's clock reads [wall]. Of several schedules that start tonight, the last counts. */
    fun night(now: Instant, wall: LocalDateTime, schedules: List<Sleep>): Night {
        val evening = wall.minusHours(12).toLocalDate()
        fun at(minute: Int) = now + Duration.between(wall, evening.atStartOfDay().plusMinutes(minute.toLong()))
        val latest = DAY + MORNING - COUNTS_WITH.toMinutes().toInt()
        val asleep = schedules.mapNotNull { s ->
            when {
                s.startMin >= EVENING && evening.dayOfWeek in s.days -> s.startMin
                s.startMin + DAY <= latest && evening.plusDays(1).dayOfWeek in s.days -> s.startMin + DAY
                else -> null
            }
        }.maxOrNull()
        val (from, until) = if (asleep == null) NO_SCHEDULE.first to NO_SCHEDULE.last else asleep - EITHER_SIDE to min(asleep + EITHER_SIDE, latest)
        return Night(evening, at(from), at(until), at(DAY), at(DAY + MORNING))
    }

    /** A reading; [mgdl] is null for one the sensor gives no number, under 40 or over 400. */
    data class Point(val at: Instant, val mgdl: Double?)

    sealed interface Outcome {
        /** The straight line through the readings, mg/dL per hour. */
        data class Drift(val perHour: Double) : Outcome
        data object NotSteady : Outcome
        data object NoReading : Outcome
    }

    /** What glucose did over the hours measured. */
    fun outcome(points: List<Point>, from: Instant, until: Instant): Outcome {
        val inside = points.filter { it.at in from..until }
        val gap = (listOf(from) + inside.map { it.at } + until).zipWithNext { a, b -> Duration.between(a, b) }.any { it > NO_READING_AFTER }
        if (gap || inside.any { it.mgdl == null }) return Outcome.NoReading
        val line = lineThrough(inside)
        // The last reading, on the hour, is of the half hour before it: one alone decides nothing.
        val last = (Duration.between(from, until).toMinutes() - 1) / 30
        val halfHours = inside.groupBy { minOf(Duration.between(from, it.at).toMinutes() / 30, last) }.values
        val steady = halfHours.all { half -> abs(half.map { it.mgdl!! - line.at(it.at) }.average()) <= STEADY_WITHIN }
        return if (steady) Outcome.Drift(line.perHour) else Outcome.NotSteady
    }

    /** How far glucose has drifted since [from], mg/dL; null until there is enough to go by. */
    fun driftSoFar(points: List<Point>, from: Instant): Double? {
        val inside = points.filter { it.at >= from && it.mgdl != null }
        val over = if (inside.isEmpty()) return null else Duration.between(inside.first().at, inside.last().at)
        return if (over < DRIFT_AFTER) null else lineThrough(inside).perHour * hours(over)
    }

    private fun lineThrough(points: List<Point>) = StraightLine.through(points.map { it.at to it.mgdl!! })

    fun hours(d: Duration) = d.toMillis() / 3_600_000.0

    /** What the pump gave [at] a time: the [programmed] rate, U/h, and whether it was a [temporary] rate or [stopped]: [suspended], or a rate of none. */
    data class Basal(val at: Instant, val programmed: Double, val temporary: Boolean, val stopped: Boolean, val suspended: Boolean)

    /** What was in force from [from] on: the record before it, and those after. */
    fun since(basal: List<Basal>, from: Instant) = listOfNotNull(basal.lastOrNull { it.at <= from }) + basal.filter { it.at > from }

    /** Whether the basal was stopped for longer than [STOPPED_WITHIN] in all of the [BEFORE] until [began]; null with no record from before them. */
    fun missedBefore(basal: List<Basal>, began: Instant): Boolean? {
        val from = began - BEFORE
        if (basal.none { it.at <= from }) return null
        val each = since(basal, from).filter { it.at < began }
        return each.zip(each.drop(1).map { it.at } + began).filter { (b, _) -> b.stopped }
            .fold(Duration.ZERO) { sum, (b, until) -> sum + Duration.between(maxOf(b.at, from), until) } > STOPPED_WITHIN
    }

    /**
     * What of the [basal] spoils a round he started [since], with Control-IQ off from [off] on: a temporary rate, or one stopped. Until he has turned Control-IQ off,
     * it may cut the basal to none for a little while. Null for nothing.
     */
    fun spoiledBy(basal: List<Basal>, since: Instant, off: Instant): Verdict? {
        val missed = missedBefore(basal, off) ?: return Verdict.Spoiled(SpoiledBy.HISTORY_MISSING)
        val sinceStart = since(basal, since)
        return when {
            sinceStart.any { it.temporary } -> Verdict.NightSpoiled(NightSpoiledBy.TEMPORARY_BASAL)
            missed || sinceStart.any { it.suspended || it.stopped && it.at > off } -> Verdict.NightSpoiled(NightSpoiledBy.BASAL_STOPPED)
            else -> null
        }
    }

    /** The programmed rates from [from] to [until], each from a minute after [midnight], and their mean; null with no record from before [from]. */
    fun programmed(basal: List<Basal>, midnight: Instant, from: Instant, until: Instant): Pair<List<BasalFrom>, Double>? {
        val first = basal.lastOrNull { it.at <= from } ?: return null
        val after = basal.filter { it.at > from && it.at < until }
        val each = listOf(from to first.programmed) + after.map { it.at to it.programmed }
        val total = each.zip(each.drop(1).map { it.first } + until) { (at, rate), next -> rate * hours(Duration.between(at, next)) }.sum()
        val rates = each.map { (at, rate) -> BasalFrom(Duration.between(midnight, at).toMinutes().toInt(), rate) }
        return rates.filterIndexed { i, r -> i == 0 || r.rate != rates[i - 1].rate } to total / hours(Duration.between(from, until))
    }

    /** The rate that would have held: the one programmed, and what the drift asks for. The pump cannot give less than none. */
    fun wouldHold(night: Reading): Double? {
        val rate = night.basalRate ?: return null
        return max(0.0, rate + night.value / (night.correctionFactor ?: return null))
    }

    /** A Test night as Tuning has it, its value the rate that [wouldHold]. */
    fun reading(night: Reading, zone: ZoneId): TuningReading? =
        wouldHold(night)?.let { TuningReading(night.at.atZone(zone).toLocalDateTime(), it, drift = night.value * (night.hours ?: return null)) }

    /**
     * Whether the overnight basal in [profile] is known to hold: the two latest counted Test nights each had a small drift. One measured at another
     * rate than is programmed now, at any of its hours, does not count toward the two. That every rate is inside the range as well is for whoever has the range.
     */
    fun holds(readings: List<Reading>, profile: PumpProfile): Boolean {
        val latest = readings.filter { it.source == ReadingSource.OVERNIGHT_BASAL_ROUND && it.counted }.sortedBy { it.at }.filter { it.isOf(profile) }.takeLast(2)
        return latest.size == 2 && latest.all { abs(it.value) <= SMALL_DRIFT }
    }

    private fun Reading.isOf(profile: PumpProfile): Boolean {
        val from = basal.firstOrNull()?.minute ?: return false
        val until = min(MORNING, from + ((hours ?: return false) * 60).toInt())
        fun measuredAt(minute: Int) = (basal.lastOrNull { it.minute <= minute } ?: basal.first()).rate
        return from < until && (from until until).all { m ->
            val now = profile.basalRateAt(m) ?: return false
            (m - STAMPED_WITHIN..m + STAMPED_WITHIN).any { abs(now - measuredAt(it)) < SAME }
        }
    }

    /** A change of the rate is known from the pump's next basal record, one every five minutes: this many minutes with one missing. */
    private const val STAMPED_WITHIN = 10

    /** The pump keeps thousandths. */
    private const val SAME = 0.0005
}
