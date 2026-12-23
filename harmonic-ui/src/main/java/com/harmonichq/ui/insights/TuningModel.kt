package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment
import java.time.LocalDateTime
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** Tuning's three settings, in its order, and what a segment of the pump's profile has for each. */
enum class Setting(val title: String, val programmed: (ProfileSegment) -> Double) {
    OvernightBasal("Overnight basal", { it.basalMilliunits / 1000.0 }),
    CarbRatio("Carb ratio", { it.carbRatioThousandths / 1000.0 }),
    CorrectionFactor(CORRECTION_FACTOR, { it.correction.toDouble() }),
}

/**
 * One reading of a setting: when it began, and the [value] it gave; and what it was made of, as far as that is
 * known: [grams] of carbs, glucose [from] and [to], or how far it rose. [at] is null for a meal the engine served without its time.
 */
data class TuningReading(
    val at: LocalDateTime?, val value: Double, val grams: Double? = null, val from: Double? = null, val to: Double? = null, val rise: Double? = null,
) {
    /** "15 g · 58 → 152". */
    val made: String? get() = listOfNotNull(
        grams?.let { "${format(it, 0)} g" },
        if (from != null && to != null) "${format(from, 0)} → ${format(to, 0)}" else null,
        rise?.let { "Rise ${format(it, 0)} mg/dL" },
    ).joinToString(" · ").ifEmpty { null }
}

/** Where some of a setting's [readings] came from, and the [value] they give; null for lows, which give none. [units] and [decimals] are the readings' own where they are not the setting's. Not [counted], they are not in the range. */
data class Source(val name: String, val readings: List<TuningReading>, val value: String?, val units: String? = null, val decimals: Int? = null, val counted: Boolean = true)

internal const val EVERYDAY_NIGHTS = "Everyday nights"
internal const val EVERYDAY_MEALS = "Everyday meals"

/**
 * What was measured over some [hours], or all of the setting's: the [measured] value, or values where the
 * pump's differ, in [range], from [sources]; and what the pump has there ([programmed]), empty until that is known.
 * [measured] is empty and [range] null with no readings.
 */
data class Measurement(val hours: String?, val measured: List<Double>, val range: Estimate?, val programmed: List<Double>, val sources: List<Source>) {
    /** Every reading in the range, a dot each. */
    val dots get() = if (range == null) emptyList() else sources.filter { it.counted }.flatMap { s -> s.readings.map { it.value } }
}

/** One setting as Tuning draws it: the [whole] of it, from what ([evidence], "25 nights"); and its [suggestions], in the day's order; [profile] is all the pump has. */
data class SettingTuning(
    val setting: Setting,
    val units: String,
    val decimals: Int,
    val whole: Measurement,
    val evidence: String?,
    val suggestions: List<SettingSuggestion>,
    val profile: List<ProfileSegment>,
) {
    /** How [s] is headed: its hours, after "Basal" for daytime ones, which "Overnight basal" does not say. Nothing for the whole day. */
    fun heading(s: SettingSuggestion): String? =
        listOfNotNull("Basal".takeIf { setting == Setting.OvernightBasal && !s.atNight }, s.hours).joinToString(" ").ifEmpty { null }

    /** What stands beside Suggested when a value alone would not say it: the hours of the first of several, or of one for daytime hours. */
    val suggestedHours: String? get() = suggestions.firstOrNull()?.takeIf { suggestions.size > 1 || (setting == Setting.OvernightBasal && !it.atNight) }?.let(::heading)

    /** What the setting's page shows with [s] chosen: its hours' own evidence. */
    fun of(s: SettingSuggestion?): Measurement =
        if (s == null) whole else Measurement(s.hours, listOfNotNull(s.estimate?.value), s.estimate, profile.during(s.startMin, s.endMin).map(setting.programmed), s.sources)

    /** "10.0", or "8.0 to 10.0" where they differ. */
    fun lowToHigh(values: List<Double>): String? =
        values.takeIf { it.isNotEmpty() }?.let { listOf(it.min(), it.max()).map { v -> format(v, decimals) }.distinct().joinToString(" to ") }
}

/** How much of the report's bar is filled: full at ±10 %, a quarter at ±20 % (docs/design/tuning.md). */
fun barFill(margin: Double?): Float = if (margin == null) 0f else (10 / margin).let { it * it }.coerceAtMost(1.0).toFloat()

/**
 * The three settings, in Tuning's order. Overnight basal and carb ratio are what the engine reads from
 * everyday history, until they have rounds of their own (#223, #224). [insights] is null before the engine's
 * first answers. Nothing is suggested while the pump's own values are not known, nor from history for hours whose
 * programmed value has changed since: the engine's answer can be older than the phone's profile.
 */
fun tuning(insights: InsightsModel?, state: TuningState): List<SettingTuning> {
    val basal = insights?.basal ?: Everyday()
    val ratio = insights?.carbRatio ?: Everyday()
    fun open(all: List<SettingSuggestion>) = all.filter { state.programmed.isNotEmpty() && it.subject !in state.done && it.subject !in state.snoozes }
    fun current(setting: Setting, all: List<SettingSuggestion>) =
        open(all).filter { s -> state.programmed.during(s.startMin, s.endMin).all { (setting.programmed(it) * 1000).roundToInt() == (s.current * 1000).roundToInt() } }
    val night = state.programmed.filterIndexed { i, s -> inNight(s.startMinutes, state.programmed.end(i)) }
    return listOf(
        everyday(Setting.OvernightBasal, "U/h", 2, "night", EVERYDAY_NIGHTS, basal.parts.filter { it.startMin < NIGHT_ENDS }, night, state.programmed, current(Setting.OvernightBasal, basal.suggestions)),
        everyday(
            Setting.CarbRatio, "g/U", 1, "meal", EVERYDAY_MEALS, ratio.parts, state.programmed, state.programmed,
            if (state.programmed.eachRatioMeasured(ratio.parts)) current(Setting.CarbRatio, ratio.suggestions) else emptyList(),
        ) { it.readings.size.coerceAtLeast(1) },
        SettingTuning(
            Setting.CorrectionFactor, "mg/dL/U", 0,
            Measurement(null, listOfNotNull(state.correctionFactor?.value), state.correctionFactor, state.programmed.map(Setting.CorrectionFactor.programmed), state.sources),
            state.correctionFactor?.let { counted(state.tests, "test") }, open(state.suggestions), state.programmed,
        ),
    )
}

/** Every suggestion set aside, the engine's and those the phone keeps. */
internal fun snoozed(insights: InsightsModel?, state: TuningState): List<SnoozedSuggestion> =
    insights?.snoozed.orEmpty() +
        (insights?.run { basal.suggestions + carbRatio.suggestions }.orEmpty() + state.suggestions).mapNotNull { s -> state.snoozes[s.subject]?.let { SnoozedSuggestion(s, it) } }

/** Whether each carb ratio on the pump has an estimate at some of its hours: until then none is suggested. */
private fun List<ProfileSegment>.eachRatioMeasured(parts: List<Everyday.Part>): Boolean {
    val measured = parts.filter { it.estimate != null }.flatMap { during(it.startMin, it.endMin) }.map(Setting.CarbRatio.programmed).toSet()
    return all { Setting.CarbRatio.programmed(it) in measured }
}

/**
 * A setting as [parts] of the day measure it, against the pump's in its [hours]. One figure for each programmed
 * value, the mean of its parts by how long they are (all half hours, for basal) or how many meals they had, in their
 * [rangeOf]; a part with no estimate has no share in either. A night is one reading, whatever half hours it was measured in.
 */
private fun everyday(
    setting: Setting, units: String, decimals: Int, noun: String, source: String, parts: List<Everyday.Part>, hours: List<ProfileSegment>, profile: List<ProfileSegment>,
    suggestions: List<SettingSuggestion>, weigh: (Everyday.Part) -> Int = { 1 },
): SettingTuning {
    val known = parts.mapNotNull { p -> p.estimate?.let { p to it } }
    val measured = known.groupBy { (p, _) -> p.programmed }.values.map { same -> same.sumOf { (p, e) -> e.value * weigh(p) } / same.sumOf { (p, _) -> weigh(p) } }
    val readings = known.flatMap { it.first.readings }.let { all -> if (setting == Setting.OvernightBasal) nights(all) else all }
    val sources = if (readings.isEmpty()) emptyList() else listOf(Source(source, readings, format(measured.average(), decimals)))
    return SettingTuning(
        setting, units, decimals, Measurement(null, measured, rangeOf(measured, known.map { it.second }, decimals), hours.map(setting.programmed), sources),
        counted(readings.size, noun).takeIf { known.isNotEmpty() }, suggestions, profile,
    )
}

/** Each night's half hours as one reading: their mean, from glucose as the first began to as the last ended. */
private fun nights(halfHours: List<TuningReading>) = halfHours.groupBy { it.at?.toLocalDate() }.values.map { night ->
    val inOrder = night.sortedBy { it.at }
    TuningReading(inOrder.first().at, night.map { it.value }.average(), from = inOrder.first().from, to = inOrder.last().to)
}

/**
 * The range shown with [measured]: one part's own, or for several the figures and the least precise part's
 * margin either way, rounded outward to what is printed. The band never claims more than any part has.
 */
private fun rangeOf(measured: List<Double>, parts: List<Estimate>, decimals: Int): Estimate? {
    val least = parts.maxByOrNull { it.margin ?: Double.MAX_VALUE } ?: return null
    if (parts.size == 1) return least
    // A part measured as nothing has no margin to go by: then it is all that the parts' ranges cover.
    val margin = least.margin ?: return least.copy(lo = parts.minOf { it.lo }, hi = parts.maxOf { it.hi })
    val unit = 10.0.pow(decimals)
    // The hair keeps a figure that prints exactly from being rounded a step further.
    val lo = floor(measured.min() * (1 - margin / 100) * unit + HAIR) / unit
    val hi = ceil(measured.max() * (1 + margin / 100) * unit - HAIR) / unit
    return Estimate(measured.average(), max(0.0, lo), hi, margin = margin)
}

private const val HAIR = 1e-6

/** The segments in force at any time from [startMin] to [endMin], which can be past midnight. */
private fun List<ProfileSegment>.during(startMin: Int, endMin: Int): List<ProfileSegment> {
    val until = if (endMin <= startMin) endMin + DAY else endMin
    return filterIndexed { i, s -> listOf(0, DAY).any { s.startMinutes + it < until && end(i) + it > startMin } }
}

const val CORRECTION_FACTOR = "Correction factor"

/** When segment [i] of a profile ends: at the next one, or midnight. */
fun List<ProfileSegment>.end(i: Int): Int = getOrNull(i + 1)?.startMinutes ?: DAY

private const val DAY = 24 * 60

/** The night is midnight to 6 AM, and a block belongs to it when any of it falls there. */
private const val NIGHT_ENDS = 6 * 60

private fun inNight(startMin: Int, endMin: Int) = startMin < NIGHT_ENDS || endMin in 1..startMin || endMin > DAY

/** Whether its hours are the night's, or the whole day. */
private val SettingSuggestion.atNight get() = inNight(startMin, endMin)

/** Its hours, or none for the whole day. */
internal val SettingSuggestion.hours get() = if ((endMin - startMin) % DAY == 0) null else block(startMin, endMin)

private fun counted(n: Int, noun: String) = if (n == 1) "1 $noun" else "$n ${noun}s"
