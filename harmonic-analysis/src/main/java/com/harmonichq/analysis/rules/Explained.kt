package com.harmonichq.analysis.rules

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.WallTime
import kotlin.time.Duration.Companion.minutes

/** Why a rule does not find what it looks for. */
enum class Silence {
    /** Nothing to judge by: too few readings, no settings, or no suspend after the meal. */
    TOO_FEW_READINGS,
    /** What it looks for did not happen. */
    DID_NOT_HAPPEN,
    /** It happened, but by less than the rule asks for. */
    NOT_BY_ENOUGH,
    /** A low or a suspend just before explains it, or the rebound of a low. */
    EXPLAINED,
    EARLIER_BOLUS,
    ALREADY_HIGH,
    STAYED_IN_RANGE,
    /** No low came in the time that the rule looks at. */
    NO_LOW_FOLLOWED,
    /** A meal at the low explains the rise after it. */
    MEAL_AT_THE_LOW,
}

/** How old a reading may be and still say what glucose is. */
internal val STALE = 10.minutes

internal fun GlucoseSeries.slopeBefore(t: WallTime): Double? = slope(t, 20.minutes)

/** Each suspend by Control-IQ, from its first record to its last. Records up to 15 minutes apart are one suspend. */
fun suspends(basal: List<BasalEvent>): List<Span> = buildList {
    for (record in basal) {
        if (!record.suspended) continue
        val open = lastOrNull()
        if (open != null && record.t - open.end <= SAME_SUSPEND) this[lastIndex] = Span(open.start, record.t) else add(Span(record.t, record.t))
    }
}

/** Whether a low, or a suspend by Control-IQ that has ended, comes up to 90 minutes before [t]. */
internal fun explained(t: WallTime, readings: List<CgmReading>, basal: List<BasalEvent>): Boolean {
    val from = t - 90.minutes
    return readings.between(from, t).any { it.bg != null && it.bg <= LOW } ||
        suspends(basal.between(from, t + SAME_SUSPEND) { it.t }).any { it.end <= t }
}

private val SAME_SUSPEND = 15.minutes

private val BasalEvent.suspended: Boolean
    get() = deliveryType == "algorithmDelivery (control-iq suspension)" || rate == 0.0 && programmed != null && programmed > 0
