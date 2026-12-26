package com.harmonichq.suggestions

import com.harmonichq.clock.PumpClock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.max

/** Insulin was stopped on the pump by the wearer [from] one moment [until] another, and what it missed may be made up ([MissedBasal.stop]). */
data class BasalStop(val from: Instant, val until: Instant)

/** What of the pump's history tells of its stops. */
class StopLog(
    /** By sequence number. */
    val records: Map<Long, Record>,
    /** The sequence number of the pump's newest record, asked at this reading; null when it did not answer. */
    val newest: Long?,
    /** Whether the phone has every record of the pump's in this range. */
    val has: (LongRange) -> Boolean,
) {
    /** One record, by the pump's own clock: seconds since 2008. */
    data class Record(val kind: Kind, val pumpTimeSec: Long)

    enum class Kind {
        STOPPED_BY_WEARER,
        /** Stopped by an alarm, a fault or the pump itself, or it does not say. */
        STOPPED,
        RESUMED,
        /** A cartridge, tubing or cannula was filled. */
        SITE,
        /** Control-IQ's Exercise was turned on or off. */
        EXERCISE,
        /** Anything else: it only helps to date the rest. */
        OTHER,
    }
}

/**
 * Basal missed while the wearer had insulin stopped on the pump, for the next suggested bolus to make up
 * (#378, docs/design/missed-basal.md). It is a part of what [ForecastSuggestion] finds needed, never a suggestion of its own.
 */
object MissedBasal {
    /**
     * The last stop, when it is one to make up at [now]: the wearer's own, at least [SHORTEST] long and over, with no refill or site
     * change since [SITE_BEFORE] before it, and with Exercise off now and for the [EXERCISE_BEFORE] before it ended. Null otherwise,
     * and whenever that is not known: [exercising] is null when the pump did not say, and any record can be the one that rules it out.
     */
    fun stop(log: StopLog, clock: PumpClock, now: Instant, exercising: Boolean?): BasalStop? {
        class Placed(val seq: Long, val kind: StopLog.Kind, val dated: PumpClock.Dated?) {
            fun since(moment: Instant) = dated != null && dated.at >= moment
        }
        val inOrder = log.records.toSortedMap()
        val all = inOrder.entries.zip(clock.inSequence(inOrder.values.map { it.pumpTimeSec }, now)) { (seq, r), dated -> Placed(seq, r.kind, dated) }

        val end = all.indexOfLast { it.kind in STOPS_OR_GOES }.takeIf { it >= 0 && all[it].kind == StopLog.Kind.RESUMED } ?: return null
        val stops = all.subList(0, end).takeLastWhile { it.kind != StopLog.Kind.RESUMED }.filter { it.kind in STOPS_OR_GOES }
        if (stops.isEmpty() || stops.any { it.kind != StopLog.Kind.STOPPED_BY_WEARER }) return null
        val from = stops.first().dated?.at ?: return null
        val until = minOf(all[end].dated?.at ?: return null, now) // The clocks wobble: one dated seconds ahead is over.
        if (Duration.between(from, until) < SHORTEST) return null

        // From the last record before all that can rule it out, the phone must have each one, and know when it was.
        val siteFrom = from - SITE_BEFORE
        val exerciseFrom = until - EXERCISE_BEFORE
        val first = all.indexOfLast { it.dated != null && it.dated.at <= minOf(siteFrom, exerciseFrom) }
        if (first < 0 || log.newest == null || !log.has(all[first].seq..log.newest)) return null
        val since = all.drop(first)
        if (since.any { it.dated == null || Duration.between(it.dated.at, it.dated.latest) > WOBBLE }) return null

        if (since.any { it.kind == StopLog.Kind.SITE && it.since(siteFrom) }) return null
        // With no change of it since then, Exercise has been all along as it is now.
        if (exercising != false || since.any { it.kind == StopLog.Kind.EXERCISE && it.since(exerciseFrom) }) return null
        return BasalStop(from, until)
    }

    /** Whether the last stop in [log] is not known to be over, or was lately: the pump is then to be asked for its newest records. */
    fun awaits(log: StopLog, clock: PumpClock, now: Instant): Boolean {
        val last = log.records.toSortedMap().values.lastOrNull { it.kind in STOPS_OR_GOES } ?: return false
        return last.kind != StopLog.Kind.RESUMED || Duration.between(clock.instant(last.pumpTimeSec), now) <= STANDS + GOOD_FOR
    }

    /**
     * The basal missed in [inputs]' stop less the rise in glucose since it began, which the forecast has in it already, in units and never under zero.
     * None once a reading is over [STANDS] after the stop or a bolus has come since, nor with [glucose] low, the [lowest] forecast below target,
     * or a reading since the stop began more than [FELL_MGDL] below the one it began at.
     */
    internal fun units(inputs: SuggestionInputs, glucose: Double, scheduled: Scheduled, lowest: Double): Double {
        val stop = inputs.stop ?: return 0.0
        val newest = inputs.glucose.maxOf { it.time }
        if (newest < stop.until || newest > stop.until + STANDS) return 0.0
        if (glucose <= scheduled.lowThreshold || !(lowest >= scheduled.target)) return 0.0
        if (inputs.boluses.any { it.time >= stop.until - WOBBLE }) return 0.0 // None can come while it is stopped.
        val began = inputs.glucose.filter { it.accepted && it.time <= stop.from }.maxByOrNull { it.time }
            ?.takeIf { Duration.between(it.time, stop.from) <= BEGAN_WITHIN } ?: return 0.0
        if (inputs.glucose.any { it.time > began.time && it.mgdl < began.mgdl - FELL_MGDL }) return 0.0
        val rise = max(0.0, glucose - began.mgdl)
        return max(0.0, scheduled(inputs.profile, stop) - rise / scheduled.correctionFactor)
    }

    /** The profile's basal over [stop], in units; none when a part of it has no rate. */
    private fun scheduled(profile: PumpProfile, stop: BasalStop): Double {
        val zone = ZoneId.systemDefault()
        var units = 0.0
        var at = stop.from
        while (at < stop.until) {
            val time = at.atZone(zone)
            val next = minOf(at.truncatedTo(ChronoUnit.MINUTES).plusSeconds(60), stop.until)
            units += (profile.basalRateAt(time.hour * 60 + time.minute) ?: return 0.0) * ForecastSuggestion.minutes(at, next) / 60
            at = next
        }
        return units
    }

    private val STOPS_OR_GOES = setOf(StopLog.Kind.STOPPED_BY_WEARER, StopLog.Kind.STOPPED, StopLog.Kind.RESUMED)
    private val SHORTEST: Duration = Duration.ofMinutes(30)
    private val STANDS: Duration = Duration.ofMinutes(15)
    private val SITE_BEFORE: Duration = Duration.ofMinutes(30)
    private val EXERCISE_BEFORE: Duration = Duration.ofHours(3)
    private const val FELL_MGDL = 20

    /** The reading a stop began at is the last before it, no older than this: one reading may be missing. */
    private val BEGAN_WITHIN: Duration = Duration.ofMinutes(10)

    /** How long after its reading a suggestion can still be worked out from it. */
    private val GOOD_FOR: Duration = Duration.ofMinutes(10)

    /** Two moments of a pump time this close are its clock's wobble. */
    private val WOBBLE: Duration = Duration.ofSeconds(60)

    /** The most of the profile's basal, in minutes, that a bolus with missed basal in it may come to. */
    internal const val LARGEST_MINUTES = 30
}
