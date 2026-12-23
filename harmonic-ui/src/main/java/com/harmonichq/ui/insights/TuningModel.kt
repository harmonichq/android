package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment
import com.harmonichq.ui.tuning.signed
import java.time.Duration
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Tuning's three settings, in its order, and what a segment of the pump's profile has for each. */
enum class Setting(val title: String, val programmed: (ProfileSegment) -> Double) {
    OvernightBasal("Overnight basal", { it.basalMilliunits / 1000.0 }),
    CarbRatio("Carb ratio", { it.carbRatioThousandths / 1000.0 }),
    CorrectionFactor(CORRECTION_FACTOR, { it.correction.toDouble() }),
}

/**
 * One reading of a setting: when it began, and the [value] it gave; and what it was made of, as far as that is
 * known: [grams] of carbs, glucose [from] and [to], how far it rose, or its [drift] over a night, mg/dL. [at] is null for a meal the engine served without its time.
 */
data class TuningReading(
    val at: LocalDateTime?, val value: Double, val grams: Double? = null, val from: Double? = null, val to: Double? = null, val rise: Double? = null, val drift: Double? = null,
) {
    /** "15 g · 58 → 152". */
    val made: String? get() = listOfNotNull(
        grams?.let { "${format(it, 0)} g" },
        if (from != null && to != null) "${format(from, 0)} → ${format(to, 0)}" else null,
        rise?.let { "Rise ${format(it, 0)} mg/dL" },
        drift?.let { "Drift ${signed(it.roundToInt())} mg/dL" },
    ).joinToString(" · ").ifEmpty { null }
}

/** Where some of a setting's [readings] came from, and the [value] they give; null for lows, which give none. [units] and [decimals] are the readings' own where they are not the setting's. Not [counted], they are not in the range. */
data class Source(val name: String, val readings: List<TuningReading>, val value: String?, val units: String? = null, val decimals: Int? = null, val counted: Boolean = true)

internal const val TEST_NIGHTS = "Test nights"
internal const val EVERYDAY_NIGHTS = "Everyday nights"
internal const val EVERYDAY_MEALS = "Everyday meals"
internal const val RATIO_TESTS = "Tests"
const val CARB_RISE_TESTS = "Carb-rise tests"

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

/**
 * The three settings, in Tuning's order. Carb ratio is what the engine reads from
 * everyday history and its own tests, as well as the correction factor is known, and overnight basal that and the Test nights. [insights] is null before the engine's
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
        basal.parts.filter { it.startMin < NIGHT_ENDS }.let { parts ->
            everyday(Setting.OvernightBasal, "U/h", 2, "night", EVERYDAY_NIGHTS, parts, night, state.programmed, current(Setting.OvernightBasal, basal.suggestions))
                .withTestNights(state.testNights, parts, night)
        },
        everyday(
            Setting.CarbRatio, "g/U", 1, "meal", EVERYDAY_MEALS, ratio.parts, state.programmed, state.programmed,
            if (state.programmed.eachRatioMeasured(ratio.parts, state.ratioTests)) current(Setting.CarbRatio, ratio.suggestions) else emptyList(),
        ) { it.readings.size.coerceAtLeast(1) }.withRatioTests(state.ratioTests, ratio.parts).heldBack(state),
        SettingTuning(
            Setting.CorrectionFactor, "mg/dL/U", 0,
            Measurement(null, listOfNotNull(state.correctionFactor?.value), state.correctionFactor, state.programmed.map(Setting.CorrectionFactor.programmed), state.sources),
            state.correctionFactor?.let { counted(state.tests, "test") }, open(state.suggestions), state.programmed,
        ),
    )
}

/** Every suggestion set aside, the engine's and those the phone keeps. A carb ratio that would not be suggested now is none. */
internal fun snoozed(insights: InsightsModel?, state: TuningState): List<SnoozedSuggestion> {
    val all = insights?.snoozed.orEmpty() +
        (insights?.run { basal.suggestions + carbRatio.suggestions }.orEmpty() + state.suggestions).mapNotNull { s -> state.snoozes[s.subject]?.let { SnoozedSuggestion(s, it) } }
    return all.filter { (s, _) -> s !is SettingSuggestion || !s.subject.startsWith(CARB_RATIO_SUBJECT) || s.heldBack(state) != null }
}

/** What the subject of every carb ratio suggestion begins with, as the engine names it. */
private const val CARB_RATIO_SUBJECT = "setting:carb_ratio"

/** Whether each carb ratio on the pump has an estimate, or a test, at some of its hours: until then none is suggested. */
private fun List<ProfileSegment>.eachRatioMeasured(parts: List<Everyday.Part>, tests: List<TuningReading>): Boolean {
    val measured = (parts.filter { it.estimate != null }.flatMap { during(it.startMin, it.endMin) } + tests.mapNotNull(::inForce)).map(Setting.CarbRatio.programmed).toSet()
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

/** Overnight basal's range before [night] and, with it counted, after, for its report. */
internal fun withNight(insights: InsightsModel?, state: TuningState, night: TuningReading?): Pair<SettingTuning, SettingTuning> {
    val others = state.testNights.filter { it.at != night?.at }
    fun of(nights: List<TuningReading>) = tuning(insights, state.copy(testNights = nights)).first { it.setting == Setting.OvernightBasal }
    return of(others) to of(others + listOfNotNull(night))
}

/**
 * Overnight basal with [nights], its Test nights, taken together with what the everyday [parts] of the night measured
 * (docs/adr/adr-223-overnight-basal.md). A Test night is taken to be off by [TEST_OFF_BY] either way, and history's figure counts for as many
 * of them as its own ± is worth, less those of its nights that were Test nights. A Test night measures the night as a whole: how far off that is, each programmed rate is.
 */
private fun SettingTuning.withTestNights(nights: List<TuningReading>, parts: List<Everyday.Part>, hours: List<ProfileSegment>): SettingTuning {
    if (nights.isEmpty()) return this
    val dates = nights.map { it.at?.toLocalDate() }
    val history = whole.sources.singleOrNull()
    val kept = history?.readings.orEmpty().filter { it.at?.toLocalDate() !in dates }
    val share = if (history == null) 0.0 else kept.size.toDouble() / history.readings.size
    val programmed = hours.map { s -> setting.programmed(s) to profile.minutesAtNight(s) }
    val mean = programmed.sumOf { (rate, minutes) -> rate * minutes } / NIGHT_ENDS
    val known = parts.mapNotNull { p -> p.estimate?.let { p to it } }
    val rates = programmed.map { it.first }.distinct().ifEmpty { listOf(mean) }
    val each = rates.map { rate ->
        // Measured at other rates than there are now, what history has is for the night as a whole too.
        val (same, shift) = known.filter { abs(it.first.programmed - rate) < HAIR }.ifEmpty { null }?.let { it to 0.0 } ?: (known to rate - mean)
        val everyday = rangeOf(listOf(same.map { it.second.value }.average() + shift), same.map { it.second }, decimals)
            ?.let { e -> e.margin?.let { listOf(max(0.0, e.value) to share * (TEST_OFF_BY / it).pow(2)) } }
        together(nights.map { max(0.0, it.value + rate - mean) to 1.0 } + everyday.orEmpty())
    }
    val sources = listOf(Source(TEST_NIGHTS, nights, format(nights.map { it.value }.average(), decimals))) + listOfNotNull(history?.copy(readings = kept)?.takeIf { kept.isNotEmpty() })
    val measured = each.map { it.value }
    return copy(whole = whole.copy(measured = measured, range = rangeOf(measured, each, decimals), sources = sources), evidence = counted(nights.size + kept.size, "night"))
}

/** Whether the overnight basal is known to hold, which an overnight correction needs: [NotTested] until two Test nights in a row say so, and [OutsideRange] while the pump has any rate in the night outside what was measured. */
enum class BasalHeld { Known, NotTested, OutsideRange }

fun basalHeld(insights: InsightsModel?, state: TuningState): BasalHeld {
    if (!state.nightsHold) return BasalHeld.NotTested
    val night = tuning(insights, state).first { it.setting == Setting.OvernightBasal }.whole
    return if (night.range != null && night.programmed.isNotEmpty() && night.programmed.all(night.range::includes)) BasalHeld.Known else BasalHeld.OutsideRange
}

/** The correction factor with [estimate] as its range, for a report's before and after. */
internal fun withFactor(state: TuningState, estimate: Estimate?): SettingTuning = tuning(null, state.copy(correctionFactor = estimate)).first { it.setting == Setting.CorrectionFactor }

/** Carb ratio's range before [test] and, with it counted, after, for its report. */
internal fun withRatioTest(insights: InsightsModel?, state: TuningState, test: TuningReading?): Pair<SettingTuning, SettingTuning> {
    val others = state.ratioTests.filter { it.at != test?.at }
    fun of(tests: List<TuningReading>) = tuning(insights, state.copy(ratioTests = tests)).first { it.setting == Setting.CarbRatio }
    return of(others) to of(others + listOfNotNull(test))
}

/**
 * Carb ratio with [tests], its rounds, taken together with what the everyday [parts] of the day measured, as [withTestNights] does
 * (docs/adr/adr-224-carb-ratio-round.md). A test measures the ratio the pump has at its time of day. The meal that was a test's own is not an everyday one too.
 */
private fun SettingTuning.withRatioTests(tests: List<TuningReading>, parts: List<Everyday.Part>): SettingTuning {
    if (tests.isEmpty()) return this
    val history = whole.sources.singleOrNull()
    val kept = history?.readings.orEmpty().filter { meal -> tests.none { it.at != null && meal.at != null && abs(Duration.between(it.at, meal.at).toMinutes()) <= SAME_MEAL } }
    val share = if (history == null) 0.0 else kept.size.toDouble() / history.readings.size
    val known = parts.mapNotNull { p -> p.estimate?.let { p to it } }
    val each = profile.map(setting.programmed).distinct().mapNotNull { ratio ->
        val here = known.filter { (p, _) -> abs(p.programmed - ratio) < HAIR }.ifEmpty { known.filter { (p, _) -> profile.during(p.startMin, p.endMin).any { setting.programmed(it) == ratio } } }
        val meals = here.sumOf { (p, _) -> p.readings.size.coerceAtLeast(1) }
        val everyday = rangeOf(listOf(here.sumOf { (p, e) -> e.value * p.readings.size.coerceAtLeast(1) } / meals), here.map { it.second }, decimals)
            ?.let { e -> e.margin?.let { e.value to share * (TEST_OFF_BY / it).pow(2) } }
        val values = tests.filter { t -> profile.inForce(t)?.let(setting.programmed) == ratio }.map { it.value to 1.0 } + listOfNotNull(everyday?.takeIf { it.second > 0 })
        if (values.isEmpty()) null else together(values)
    }
    // While the pump's ratios are not known, the tests are of the day as a whole.
    val all = each.ifEmpty { listOf(together(tests.map { it.value to 1.0 })) }
    val sources = listOf(Source(RATIO_TESTS, tests, format(tests.map { it.value }.average(), decimals))) + listOfNotNull(history?.copy(readings = kept)?.takeIf { kept.isNotEmpty() })
    val measured = all.map { it.value }
    return copy(
        whole = whole.copy(measured = measured, range = rangeOf(measured, all, decimals), sources = sources),
        evidence = if (kept.isEmpty()) counted(tests.size, "test") else counted(tests.size + kept.size, "reading"),
    )
}

/** A meal the engine has within this many minutes of a test's bolus is the test's own. */
private const val SAME_MEAL = 30

/** The segment in force at the time of day [r] was taken. */
private fun List<ProfileSegment>.inForce(r: TuningReading) = r.at?.let { at -> lastOrNull { it.startMinutes <= at.hour * 60 + at.minute } }

/**
 * Carb ratio as well as the correction factor is known, by its ± in [state]: null before any test of it, which is taken as one test's. Every range is as much wider,
 * for a ratio is worked out with that factor.
 */
private fun SettingTuning.heldBack(state: TuningState) =
    copy(whole = whole.copy(range = whole.range?.wider(state.correctionFactor?.margin, decimals, whole.measured)), suggestions = suggestions.mapNotNull { it.heldBack(state) })

/** This carb ratio's suggestion, held back by the correction factor; one that asks for more insulin, by the factor without its overnight corrections too. */
private fun SettingSuggestion.heldBack(state: TuningState): SettingSuggestion? =
    heldBack(state.correctionFactor?.margin)?.takeIf { suggested >= current || heldBack(state.factorByDay?.margin) != null }

/** This carb ratio's suggestion with its wider range; null while the factor is outside the Goal, or where that range reaches the pump's value. */
private fun SettingSuggestion.heldBack(factorMargin: Double?): SettingSuggestion? =
    if ((factorMargin ?: TEST_OFF_BY) > GOAL) null else copy(estimate = estimate?.wider(factorMargin, decimals)).takeIf { it.estimate?.includes(current) != true }

private fun Estimate.wider(factorMargin: Double?, decimals: Int, measured: List<Double> = listOf(value)): Estimate {
    val margin = margin?.let { hypot(it, factorMargin ?: TEST_OFF_BY) } ?: return this
    val unit = 10.0.pow(decimals)
    return copy(
        lo = min(lo, max(0.0, floor(measured.min() * (1 - margin / 100) * unit + HAIR) / unit)), hi = max(hi, ceil(measured.max() * (1 + margin / 100) * unit - HAIR) / unit), margin = margin,
    )
}

/** The ± of a well-measured setting, %. */
internal const val GOAL = 10.0

/** Values and how many tests each counts for, as one: their mean, in a range as wide as their number leaves it or, where that is more, as they lie apart. */
private fun SettingTuning.together(values: List<Pair<Double, Double>>): Estimate {
    val weight = values.sumOf { it.second }
    val middle = values.sumOf { (v, w) -> v * w } / weight
    val apart = if (values.size == 1) 0.0 else DEVIATION * values.sumOf { (v, w) -> sqrt(w) * abs(v - middle) } / (values.size - 1)
    val off = max(TEST_OFF_BY / 100 * middle, REACH * apart) / sqrt(weight)
    val unit = 10.0.pow(decimals)
    return Estimate(middle, max(0.0, floor((middle - off) * unit + HAIR) / unit), ceil((middle + off) * unit - HAIR) / unit, margin = if (middle > 0) off / middle * 100 else null)
}

/** The ± one Test night, or one carb ratio test, is taken to have, %, as ADR 229 has it for a carb-rise test; and its two numbers for how far apart values lie. */
private const val TEST_OFF_BY = 34.0
private const val REACH = 2.0
private const val DEVIATION = 1.25

/** How many minutes of midnight to 6 AM segment [s] is in force. */
private fun List<ProfileSegment>.minutesAtNight(s: ProfileSegment) = (minOf(end(indexOf(s)), NIGHT_ENDS) - s.startMinutes).coerceAtLeast(0)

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
