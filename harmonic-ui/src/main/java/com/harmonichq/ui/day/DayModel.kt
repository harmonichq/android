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

/**
 * One row of the day's list and one mark on its chart, as the website's Day sorts the engine's
 * answers: a bolus with carbs is a Meal, one without a Correction, or Control-IQ when that gave it by
 * itself, or Suggested when he delivered it from a suggestion, or Pre-bolus when he gave it as one; a carb log entry is Carbs; the
 * pump's site change is Site change; and a moment the engine counted toward a habit is a Pattern,
 * unless a bolus sits in the same minute, which then carries the habits' titles itself.
 */
internal sealed class DayEvent(val t: LocalDateTime, val stretch: Int) {
    class Meal(t: LocalDateTime, val insulin: Double, val carbs: Double, val habits: List<String>, stretch: Int = 0, val extended: String? = null, val corrected: Double = 0.0) : DayEvent(t, stretch)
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

    /** The units it gave, and the grams it was for; null where it has none. */
    val units: Double? get() = when (this) { is Meal -> insulin; is Correction -> insulin; is PreBolus -> insulin; else -> null }
    val food: Double? get() = when (this) { is Meal -> carbs; is Carbs -> grams; else -> null }

    /** Whether the row [name] of the day's table counts it. */
    fun isOf(name: String) = this.name == name || name in causes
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
        else if (carbs != null && carbs > 0) DayEvent.Meal(b.t, b.insulin, carbs, counted, b.stretch, b.laterPart, b.corrected) else DayEvent.Correction(b.t, b.insulin, counted, b.suggested, b.stretch, b.controlIq, b.laterPart)
    }
    val patterns = habits.values.map { (f, titles) -> DayEvent.Pattern(f.t, titles, f.stretch) }
    val logged = carbEntries.map { DayEvent.Carbs(it) }
    val sites = timeline.pumpEvents.filter { it.eventType == PumpEvent.SITE_CHANGE }.map { DayEvent.Site(it.t, it.stretch) }
    return (boluses + logged + sites + patterns).sortedWith(compareBy({ it.stretch }, { it.t }))
}

/**
 * A kind of event or a pattern of the day by its [name] in the list: how many there were ([count]), and the grams and hundredths
 * of a unit they add up to. [units] is null for one that has none, or where how much is not known. [under] is what it is made of.
 */
internal class DayRow(val name: String, val of: Of, val count: Int, val grams: Int? = null, val units: Int? = null, val under: String? = null) {
    enum class Of { Insulin, Carbs, Pattern }
}

/** The day's kinds of event and its patterns, its [carbs] in grams and its [insulin] in hundredths of a unit; null on a day with no record of any. */
internal class DayTable(val rows: List<DayRow>, val carbs: Int?, val insulin: Int?)

internal const val CONTROL_IQ = "Control-IQ"

/**
 * [events] of the day by what the list calls them, then by the patterns they counted toward. Control-IQ is its automatic boluses
 * plus the basal given above the pump profile, less what was held back, as the chart draws it: a suspend holds back the whole
 * rate, whoever suspended, and time with no pump record counts for neither.
 */
internal fun DayAnswer.table(events: List<DayEvent>): DayTable {
    val totals = timeline.insulinTotals
    val rows = events.groupBy { it.name }.mapNotNull { (name, of) ->
        when {
            of[0] is DayEvent.Carbs -> DayRow(name, DayRow.Of.Carbs, of.size, of.grams())
            of[0].units == null -> null
            name == CONTROL_IQ -> {
                val boluses = of.sumOf { it.units!! }
                val own = hundredths(boluses)
                val all = totals?.basalProgrammed?.let { hundredths(boluses + totals.basal - it) }
                DayRow(name, DayRow.Of.Insulin, of.size, units = all, under = "Boluses ${DayText.hundredths(own)}, basal ${all?.let { DayText.hundredths(it - own) } ?: "–"}")
            }
            else -> {
                val units = hundredths(of.sumOf { it.units!! })
                val corrected = hundredths(of.sumOf { (it as? DayEvent.Meal)?.corrected ?: 0.0 })
                DayRow(name, DayRow.Of.Insulin, of.size, of.grams(), units, if (corrected > 0) "Food ${DayText.hundredths(units - corrected)}, correction ${DayText.hundredths(corrected)}" else null)
            }
        }
    }
    val patterns = events.flatMap { it.causes }.groupingBy { it }.eachCount().map { (name, count) -> DayRow(name, DayRow.Of.Pattern, count) }
    // The everyday ones first, then the patterns, then what few days have.
    val (everyday, rest) = rows.partition { it.name in EVERYDAY }
    return DayTable(
        everyday.sortedBy { EVERYDAY.indexOf(it.name) } + patterns + rest,
        if (totals == null && rows.isEmpty()) null else rows.sumOf { it.grams ?: 0 }, totals?.let { hundredths(it.total) },
    )
}

private val EVERYDAY = listOf("Meal", "Correction", CONTROL_IQ)

private fun List<DayEvent>.grams(): Int? = mapNotNull { it.food }.takeIf { it.isNotEmpty() }?.let { DayText.whole(it.sum()).toInt() }

private fun hundredths(units: Double): Int = BigDecimal.valueOf(units).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toInt()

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
