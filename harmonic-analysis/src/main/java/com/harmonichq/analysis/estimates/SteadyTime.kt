package com.harmonichq.analysis.estimates

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CarbEntry
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.PumpEvent
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.BolusOnBoard
import com.harmonichq.analysis.rules.GlucoseSeries
import com.harmonichq.analysis.rules.InsulinCurve
import com.harmonichq.analysis.rules.Span
import com.harmonichq.analysis.rules.firstIndex
import com.harmonichq.analysis.rules.goneAt
import com.harmonichq.analysis.rules.joined
import com.harmonichq.analysis.rules.wallMinutes
import kotlin.math.abs
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.minutes

/** One minute at which basal alone held glucose level: what it gave, and what the profile had set. Rates are in units an hour. */
data class SteadyMinute(val t: WallTime, val rate: Double, val programmed: Double?)

/** Why a minute does not show what basal does, the first of these that holds. [key] is the engine's name for it. */
enum class Unsteady(val key: String) {
    LOW_OR_STOPPED("below_range_or_suspended"),
    HIGH("above_range"),
    INSULIN("insulin_acting"),
    CARBS("carb_log"),
    OTHER("other"),
}

/** When basal alone held glucose level: from 70 to 180 and flat, with insulin going in, no bolus acting, no carbs and no pump event near. */
class SteadyTime(
    basal: List<BasalEvent>,
    readings: List<CgmReading>,
    boluses: List<BolusEvent>,
    events: List<PumpEvent>,
    entries: List<CarbEntry>,
) {
    private val basal = basal.sortedBy { it.t }
    private val onBoard = BolusOnBoard(boluses, CURVE)
    private val glucose = GlucoseSeries(readings, 10.minutes)
    private val eventful = events.filter { it.type in DISTURBS }
        .map { Span(it.t - 60.minutes, it.t + wallMinutes(it.minutes ?: 0.0) + 60.minutes) }.joined()
    private val fed = entries.map { Span(it.t - 15.minutes, it.fedUntil()) }.joined()

    /** The first and last minute that there is anything of. */
    private val known: Span? = (basal.map { it.t } + readings.filter { it.bg != null }.map { it.t }).takeIf { it.isNotEmpty() }
        ?.let { times -> Span(WallTime(times.min().micros.let { it - Math.floorMod(it, MINUTE) }), times.max()) }

    /** The steady minutes from [from] and before [until], or all of them. */
    fun minutes(from: WallTime? = null, until: WallTime? = null): List<SteadyMinute> {
        if (known == null) return emptyList()
        // The minutes are those of the first record, not of the time asked from.
        val skipped = if (from == null || from <= known.start) 0 else -Math.floorDiv(known.start.micros - from.micros, MINUTE)
        val end = if (until == null) known.end else minOf(known.end, until - 1.microseconds)
        return generateSequence(known.start + skipped.toInt().minutes) { it + 1.minutes }.takeWhile { it <= end }
            .filter { why(it) == null }.map { t -> basalAt(t)!!.let { SteadyMinute(t, it.delivered, it.programmed) } }.toList()
    }

    /** What kept a half hour of [day] from having a steady minute: of the reasons that any minute in it had, the first in [Unsteady]. */
    fun whyNone(day: Long, halfHour: Int): Unsteady {
        val start = WallTime(0) + day.toInt().days + (halfHour * 30).minutes
        return (0 until 30).map { start + it.minutes }.filter { known != null && it >= known.start && it <= known.end }.mapNotNull(::why).minOrNull()
            ?: Unsteady.OTHER
    }

    private fun why(t: WallTime): Unsteady? {
        val rate = basalAt(t)?.delivered
        val bg = glucose.nearest(t)
        return when {
            rate != null && rate <= 0 || bg != null && bg < 70.0 -> Unsteady.LOW_OR_STOPPED
            bg != null && bg > 180.0 -> Unsteady.HIGH
            onBoard.at(t) > 0.1 -> Unsteady.INSULIN
            fed.hold(t) -> Unsteady.CARBS
            rate == null || bg == null || eventful.hold(t) -> Unsteady.OTHER
            abs(glucose.slope(t, 30.minutes) ?: return Unsteady.OTHER) > 0.5 -> Unsteady.OTHER
            else -> null
        }
    }

    private fun basalAt(t: WallTime): BasalEvent? = basal.getOrNull(basal.firstIndex { it.t > t } - 1)?.takeIf { t < it.t + wallMinutes(it.minutes ?: 0.0) }

    private companion object {
        const val MINUTE = 60_000_000L

        /** A shorter one than for insulin on board: when a bolus no longer moves glucose. */
        val CURVE = InsulinCurve(75.0, 180.0)

        val DISTURBS = setOf(PumpEvent.SITE_CHANGE, "Empty Cartridge/Pump Shutdown", "User Suspended", "Exercise")
        val STOPPED = setOf("manual suspension", "algorithmDelivery (control-iq suspension)")

        val BasalEvent.delivered: Double get() = if (deliveryType in STOPPED) 0.0 else rate ?: 0.0

        /** The last moment that carbs could still move glucose: 45 minutes after they have gone, or two hours where the amount is not known. */
        fun CarbEntry.fedUntil(): WallTime = if (grams == null) t + 120.minutes else goneAt?.let { it + 45.minutes - 1.microseconds } ?: t

        /** Whether one of these spans, in order and apart, has [t] in it. */
        fun List<Span>.hold(t: WallTime): Boolean = getOrNull(firstIndex { it.start > t } - 1)?.let { t <= it.end } ?: false
    }
}
