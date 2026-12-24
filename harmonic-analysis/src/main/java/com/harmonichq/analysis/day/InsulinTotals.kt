package com.harmonichq.analysis.day

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.Span
import com.harmonichq.analysis.rules.wallMinutes
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** The insulin of a stretch of time, in units. */
data class InsulinTotals(
    val basal: Double,
    val meal: Double,
    val correction: Double,
    /** Boluses that Control-IQ gave by itself. */
    val controlIq: Double,
    /** What the profile had programmed, whatever was given. Null where that is not known throughout. It is not part of [total]. */
    val programmed: Double?,
) {
    val total: Double get() = basal + meal + correction + controlIq
}

/** How long one basal record counts for at most, so a stretch's basal starts with the records from this long before it. */
internal val LONGEST_BASAL = 10.minutes

/**
 * What was given during [span], its end not in it. [basal] is in time order, from [LONGEST_BASAL] before it, and
 * [boluses] are its own. [programmedBefore] is the profile's rate before the first of [basal], for one that does not
 * say its own. Null with no insulin at all.
 */
fun insulinTotals(basal: List<BasalEvent>, boluses: List<BolusEvent>, span: Span, programmedBefore: Double?): InsulinTotals? {
    var given = 0.0
    var programmed = 0.0
    var known = true
    var any = false
    var rate = programmedBefore
    for (record in basal) {
        if (record.programmed != null) rate = record.programmed
        if (record.minutes == null || record.minutes == 0.0) continue
        val within = minOf(record.t + wallMinutes(record.minutes), span.end) - maxOf(record.t, span.start)
        if (within <= Duration.ZERO) continue
        any = true
        val hours = within.inWholeMicroseconds / 1e6 / 3600
        given += (record.rate ?: 0.0) * hours
        if (rate == null) known = false else programmed += rate * hours
    }
    var meal = 0.0
    var correction = 0.0
    var controlIq = 0.0
    val delivered = boluses.filter { it.delivered }
    for (bolus in delivered) {
        val units = bolus.units!!
        if (bolus.automatic == true) {
            controlIq += units
        } else {
            val forFood = foodUnits(bolus)
            meal += forFood
            correction += units - forFood
        }
    }
    return if (any || delivered.isNotEmpty()) InsulinTotals(given, meal, correction, controlIq, programmed.takeIf { known }) else null
}

internal val BolusEvent.delivered: Boolean get() = units != null && units != 0.0

/** The part of what [bolus] gave that was for food: split as it was asked for, or else all of it with carbs and none without. */
internal fun foodUnits(bolus: BolusEvent): Double {
    val food = maxOf(bolus.foodUnits ?: 0.0, 0.0)
    val correction = maxOf(bolus.correctionUnits ?: 0.0, 0.0)
    if (food + correction > 0) return bolus.units!! * food / (food + correction)
    return if (bolus.carbs != null && bolus.carbs != 0.0) bolus.units!! else 0.0
}
