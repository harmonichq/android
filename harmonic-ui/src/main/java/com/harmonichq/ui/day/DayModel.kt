package com.harmonichq.ui.day

import com.harmonichq.ui.tuning.CARB_RISE_TEST
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One row of the day's list and one mark on its chart, as the website's Day sorts the engine's
 * answers: a bolus with carbs is a Meal, one without a Correction, or Suggested when he delivered
 * it from a suggestion, or Pre-bolus when he gave it as one; a carb log entry is Carbs; the
 * pump's site change is Site change; and a moment the engine counted toward a habit is a Pattern,
 * unless a bolus sits in the same minute, which then carries the habits' titles itself.
 */
internal sealed class DayEvent(val t: LocalDateTime) {
    class Meal(t: LocalDateTime, val insulin: Double, val carbs: Double, val habits: List<String>) : DayEvent(t)
    class Correction(t: LocalDateTime, val insulin: Double, val habits: List<String>, val suggested: Boolean = false) : DayEvent(t)
    /** [minutes] to its meal, or null when it ended without one. */
    class PreBolus(t: LocalDateTime, val insulin: Double, val minutes: Int?) : DayEvent(t)
    class Carbs(t: LocalDateTime, val grams: Double?, val ofRound: Boolean = false) : DayEvent(t)
    class Site(t: LocalDateTime) : DayEvent(t)
    class Pattern(t: LocalDateTime, val habits: List<String>) : DayEvent(t)

    /** What the list calls it: the kind, then any habits, as the website prints them. */
    val name: String
        get() = when (this) {
            is Meal -> (listOf("Meal") + habits).joinToString(" · ")
            is Correction -> (listOf(if (suggested) "Suggested" else "Correction") + habits).joinToString(" · ")
            is PreBolus -> "Pre-bolus"
            is Carbs -> if (ofRound) CARB_RISE_TEST else "Carbs"
            is Site -> "Site change"
            is Pattern -> habits.joinToString(" · ")
        }
}

/** The day's events in time order. */
internal fun DayAnswer.events(): List<DayEvent> {
    val minute = { t: LocalDateTime -> t.withSecond(0).withNano(0) }
    // The findings by minute, each with its habits' titles once.
    val habits = linkedMapOf<LocalDateTime, Pair<LocalDateTime, MutableList<String>>>()
    for (f in findings) {
        val at = habits.getOrPut(minute(f.t)) { f.t to mutableListOf() }
        for (l in f.levers) if (l.title !in at.second) at.second.add(l.title)
    }
    val boluses = timeline.boluses.map { b ->
        val counted = habits.remove(minute(b.t))?.second.orEmpty()
        val carbs = b.carbs
        if (b.preBolus) DayEvent.PreBolus(b.t, b.insulin, b.minutes)
        else if (carbs != null && carbs > 0) DayEvent.Meal(b.t, b.insulin, carbs, counted) else DayEvent.Correction(b.t, b.insulin, counted, b.suggested)
    }
    val patterns = habits.values.map { (t, titles) -> DayEvent.Pattern(t, titles) }
    val logged = carbEntries.map { DayEvent.Carbs(it.t, it.grams, it.ofRound) }
    val sites = timeline.pumpEvents.filter { it.eventType == PumpEvent.SITE_CHANGE }.map { DayEvent.Site(it.t) }
    return (boluses + logged + sites + patterns).sortedBy { it.t }
}

/** The unanswered prompts of one detector, in served order. */
internal fun List<Prompt>.open(detector: String? = null) = filter { it.answer == null && (detector == null || it.detector == detector) }

internal object DayText {
    private val header = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
    private val clock = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

    /** "Sun, May 25". */
    fun date(d: LocalDate): String = header.format(d)

    /** A date in the picker: the day of the month, "May 1" on the first. */
    fun pickerDate(d: LocalDate): String = if (d.dayOfMonth == 1) month.format(d) else d.dayOfMonth.toString()
    private val month = DateTimeFormatter.ofPattern("MMM d", Locale.US)

    /** "6:55 AM". */
    fun time(t: LocalDateTime): String = clock.format(t)

    /** "Sat, May 24, 10:35 PM". */
    fun dateTime(t: LocalDateTime): String = "${header.format(t)}, ${time(t)}"

    /** [v] to [places] decimals, with a point whatever the phone's language. */
    fun fixed(v: Double, places: Int): String = BigDecimal.valueOf(v).setScale(places, RoundingMode.HALF_UP).toPlainString()

    /** A whole number: grams, a reading. */
    fun whole(v: Double): String = BigDecimal.valueOf(v).setScale(0, RoundingMode.HALF_UP).toPlainString()
}
