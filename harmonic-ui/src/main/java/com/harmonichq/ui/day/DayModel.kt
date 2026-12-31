package com.harmonichq.ui.day

import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.tuning.CARB_RISE_TEST
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * One row of the day's list and one mark on its chart, as the website's Day sorts the engine's
 * answers: a bolus with carbs is a Meal, one without a Correction, or Control-IQ when that gave it by
 * itself, or Suggested when he delivered it from a suggestion, or Pre-bolus when he gave it as one; a carb log entry is Carbs; the
 * pump's site change is Site change; and a moment the engine counted toward a habit is a Pattern,
 * unless a bolus sits in the same minute, which then carries the habits' titles itself.
 */
internal sealed class DayEvent(val t: LocalDateTime, val stretch: Int) {
    class Meal(t: LocalDateTime, val insulin: Double, val carbs: Double, val habits: List<String>, stretch: Int = 0, val extended: String? = null) : DayEvent(t, stretch)
    class Correction(t: LocalDateTime, val insulin: Double, val habits: List<String>, val suggested: Boolean = false, stretch: Int = 0, val controlIq: Boolean = false, val extended: String? = null) : DayEvent(t, stretch)
    /** [minutes] to its meal, or null when it ended without one. */
    class PreBolus(t: LocalDateTime, val insulin: Double, val minutes: Int?, stretch: Int = 0) : DayEvent(t, stretch)
    class Carbs(val entry: CarbEntry) : DayEvent(entry.t, entry.stretch) {
        val grams: Double? get() = entry.grams
        /** He can change or remove it here. A round's own carbs are what its result is worked out from: its Undo takes them out. */
        val changeable: Boolean get() = !entry.ofRound
    }
    class Site(t: LocalDateTime, stretch: Int = 0) : DayEvent(t, stretch)
    class Pattern(t: LocalDateTime, val habits: List<String>, stretch: Int = 0) : DayEvent(t, stretch)

    /** What the list calls it: the kind, or a pattern's first habit. */
    val name: String
        get() = when (this) {
            is Meal -> "Meal"
            is Correction -> if (suggested) "Suggested" else if (controlIq) "Control-IQ" else "Correction"
            is PreBolus -> "Pre-bolus"
            is Carbs -> if (entry.ofRound) CARB_RISE_TEST else "Carbs"
            is Site -> "Site change"
            is Pattern -> habits.first()
        }

    /** The small lines under its name: how its later part went, and each habit it counted toward. */
    val under: List<String> get() = listOfNotNull(when (this) { is Meal -> extended; is Correction -> extended; else -> null }) + causes

    /** Each habit it counted toward. */
    val causes: List<String> get() = when (this) { is Meal -> habits; is Correction -> habits; is Pattern -> habits; else -> emptyList() }
}

/**
 * An event that Insights opened a day on: it is marked on the chart at [t], and in the list at [told], the row with any of its [causes].
 */
data class EventMark(val t: LocalDateTime, val told: LocalDateTime, val causes: List<String>) {
    internal fun row(events: List<DayEvent>): DayEvent? =
        events.firstOrNull { e -> e.t.truncatedTo(ChronoUnit.MINUTES) == told.truncatedTo(ChronoUnit.MINUTES) && e.causes.any { it in causes } }
}

/** How an extended bolus's later part went, in the row's words; null for any other bolus. */
private val Bolus.laterPart: String?
    get() = when {
        !extended -> null
        running -> "Extended, so far"
        laterMinutes == null -> "Extended, part missing"
        laterMinutes <= 0 -> "Extended" // Stopped before its later part, or the clock was set back while it ran.
        else -> "Extended, ${listOfNotNull((laterMinutes / 60).takeIf { it > 0 }?.let { "$it h" }, (laterMinutes % 60).takeIf { it > 0 }?.let { "$it min" }).joinToString(" ")}"
    }

/** The day's events in the order they were lived. */
internal fun DayAnswer.events(): List<DayEvent> {
    val minute = { t: LocalDateTime, stretch: Int -> stretch to t.withSecond(0).withNano(0) }
    // The findings by minute, each with its habits' titles once.
    val habits = linkedMapOf<Pair<Int, LocalDateTime>, Pair<Finding, MutableList<String>>>()
    for (f in findings) {
        val at = habits.getOrPut(minute(f.t, f.stretch)) { f to mutableListOf() }
        for (l in f.levers) if (l.title !in at.second) at.second.add(l.title)
    }
    val boluses = timeline.boluses.map { b ->
        val counted = habits.remove(minute(b.t, b.stretch))?.second.orEmpty()
        val carbs = b.carbs
        if (b.preBolus) DayEvent.PreBolus(b.t, b.insulin, b.minutes, b.stretch)
        else if (carbs != null && carbs > 0) DayEvent.Meal(b.t, b.insulin, carbs, counted, b.stretch, b.laterPart) else DayEvent.Correction(b.t, b.insulin, counted, b.suggested, b.stretch, b.controlIq, b.laterPart)
    }
    val patterns = habits.values.map { (f, titles) -> DayEvent.Pattern(f.t, titles, f.stretch) }
    val logged = carbEntries.map { DayEvent.Carbs(it) }
    val sites = timeline.pumpEvents.filter { it.eventType == PumpEvent.SITE_CHANGE }.map { DayEvent.Site(it.t, it.stretch) }
    return (boluses + logged + sites + patterns).sortedWith(compareBy({ it.stretch }, { it.t }))
}

/**
 * The Insulin card's parts in hundredths of a unit, as printed; they add up to [total]. [basal] is what
 * the pump profile's own rates would have delivered, and [controlIq] its automatic boluses plus the basal
 * given above the profile, less what was held back, as the chart draws it: a suspend holds back the whole
 * rate, whoever suspended, and time with no pump record counts for neither. Both are null where the
 * profile's rate is not known, and [undivided] is then the two together.
 */
internal class InsulinParts(val total: Int, val basal: Int?, val meal: Int, val correction: Int, val suggested: Int, val controlIq: Int?, val undivided: Int) {
    /** Basal's piece of the bar: less what Control-IQ held back beyond all it gave. */
    val basalDrawn: Int get() = (basal ?: 0) + minOf(controlIq ?: 0, 0)
}

internal fun InsulinTotals.parts(): InsulinParts {
    val whole = hundredths(total)
    val programmed = basalProgrammed
    return if (programmed == null) {
        val (undivided, meal, correction, suggested) = split(whole, basal + controlIqBolus, meal, correction, suggested)
        InsulinParts(whole, null, meal, correction, suggested, null, undivided)
    } else {
        val (profile, meal, correction, suggested, controlIq) = split(whole, programmed, meal, correction, suggested, controlIqBolus + basal - programmed)
        InsulinParts(whole, profile, meal, correction, suggested, controlIq, 0)
    }
}

private fun hundredths(units: Double): Int = BigDecimal.valueOf(units).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toInt()

/**
 * [units] in hundredths that add up to [whole]: each rounded down, and those with the most cut off rounded up instead. A part
 * a hair under a whole hundredth, as sums of doubles are, is that hundredth.
 */
private fun split(whole: Int, vararg units: Double): List<Int> {
    val down = units.map { floor(it * 100 + 1e-6).toInt() }
    val up = units.indices.sortedByDescending { units[it] * 100 - down[it] }.take((whole - down.sum()).coerceAtLeast(0))
    return down.mapIndexed { i, n -> if (i in up) n + 1 else n }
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

    /** "Clock back 3 h", "Clock ahead 5 h 30 min": the phone's clock moved by [minutes]. */
    fun clockMoved(minutes: Int): String {
        val (h, min) = abs(minutes).let { it / 60 to it % 60 }
        return listOfNotNull(if (minutes < 0) "Clock back" else "Clock ahead", "$h h".takeIf { h > 0 }, "$min min".takeIf { min > 0 }).joinToString(" ")
    }

    /** [v] to [places] decimals, with a point whatever the phone's language. */
    fun fixed(v: Double, places: Int): String = BigDecimal.valueOf(v).setScale(places, RoundingMode.HALF_UP).toPlainString()

    /** Units held in hundredths: "15.80", "−2.41". */
    fun hundredths(n: Int): String = (if (n < 0) "−" else "") + NowModel.hundredths(abs(n))

    /** A whole number: grams, a reading. */
    fun whole(v: Double): String = BigDecimal.valueOf(v).setScale(0, RoundingMode.HALF_UP).toPlainString()
}
