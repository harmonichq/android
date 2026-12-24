package com.harmonichq.analysis.rules

import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CarbEntry
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.WallTime
import kotlin.time.Duration.Companion.minutes

/**
 * How long the carbs of an entry last, in minutes: fifteen before any are taken up, then 20 g an hour for a snack and
 * 40 g for a low treated. Null where the amount is not known.
 */
private val CarbEntry.lasts: Double? get() = grams?.let { 15.0 + it / (if (source == "rise-prompt") 20.0 else 40.0) * 60.0 }

/** When the carbs of an entry have gone. Null where the amount is not known, or there are none. */
val CarbEntry.goneAt: WallTime? get() = if (grams == null || grams <= 0) null else t + wallMinutes(lasts!!)

/** The time after each carb entry that Day marks as not fasting: until 45 minutes after its carbs have gone, or for five hours where the amount is not known. */
fun carbSpans(entries: List<CarbEntry>): List<Span> = entries.filter { it.grams == null || it.grams > 0 }
    .map { entry -> Span(entry.t, entry.t + (entry.lasts?.let { wallMinutes(it + 45.0) } ?: 300.minutes)) }.joined()

/**
 * A low that carbs headed off: an entry of Connor's own, with no reading of 75 or under in the 30 minutes either side.
 * [bolus] is the one that drove glucose down, with [onBoard] units of it still to act then. Null where none had enough.
 */
data class TreatedLow(val entry: CarbEntry, val bolus: BolusEvent?, val onBoard: Double) {
    /** Whether that bolus was for food, so its carb ratio is in question and not the correction factor. */
    val fromMeal: Boolean get() = bolus?.carbs != null && bolus.carbs > 0
}

fun treatedLows(entries: List<CarbEntry>, boluses: List<BolusEvent>, readings: List<CgmReading>): List<TreatedLow> {
    val curve = InsulinCurve.ACCOUNTING
    return entries.filter { entry ->
        entry.source == "manual" && readings.between(entry.t - 30.minutes, entry.t + 30.minutes).none { it.bg != null && it.bg <= 75.0 }
    }.map { entry ->
        boluses.between(entry.t - wallMinutes(curve.minutes), entry.t) { it.t }
            .map { it to BolusOnBoard(listOf(it), curve).at(entry.t) }.filter { it.second > 0.3 }.maxByOrNull { it.first.t }
            ?.let { (bolus, onBoard) -> TreatedLow(entry, bolus, round(onBoard, 3)) } ?: TreatedLow(entry, null, 0.0)
    }
}
