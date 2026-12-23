package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment
import com.harmonichq.ui.tuning.signed
import java.time.Duration
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Tuning's three settings, in its order, how each prints, and what a segment of the pump's profile has for it. */
enum class Setting(val title: String, val units: String, val decimals: Int, val programmed: (ProfileSegment) -> Double) {
    Basal("Basal", "U/h", 2, { it.basalMilliunits / 1000.0 }),
    CarbRatio("Carb ratio", "g/U", 1, { it.carbRatioThousandths / 1000.0 }),
    CorrectionFactor(CORRECTION_FACTOR, "mg/dL/U", 0, { it.correction.toDouble() });

    fun print(value: Double) = format(value, decimals)

    /** "8.0 → 7.2". */
    fun print(from: Double, to: Double) = "${print(from)} → ${print(to)}"
}

/**
 * One reading of a setting: when it began, and the [value] it gave; and what it was made of, as far as that is
 * known: [grams] of carbs, glucose [from] and [to], how far it rose, or its [drift] over a night, mg/dL. [at] is null for a meal the engine served without its time.
 * [share] is how much of a meal the hours it was read for have, by its carbs: one eaten together with a later one can belong to two.
 */
data class TuningReading(
    val at: LocalDateTime?, val value: Double, val grams: Double? = null, val from: Double? = null, val to: Double? = null, val rise: Double? = null, val drift: Double? = null, val share: Double = 1.0,
) {
    /** "15 g · 58 → 152". */
    val made: String? get() = listOfNotNull(
        grams?.let { "${format(it, 0)} g" },
        if (from != null && to != null) "${format(from, 0)} → ${format(to, 0)}" else null,
        rise?.let { "Rise ${format(it, 0)} mg/dL" },
        drift?.let { "Drift ${signed(it.roundToInt())} mg/dL" },
    ).joinToString(" · ").ifEmpty { null }

    /** The minute of the day it began. */
    val minute: Int? get() = at?.let { it.hour * 60 + it.minute }
}

/** Where some of the correction factor's [readings] came from, and the [value] they give. Not [counted], they are not in the range. */
data class Source(val name: String, val readings: List<TuningReading>, val value: String?, val counted: Boolean = true)

const val CARB_RISE_TESTS = "Carb-rise tests"
const val OVERNIGHT_CORRECTIONS = "Overnight corrections"
const val AFTER_TEST_CORRECTIONS = "After-test corrections"
const val RESCUE_CARBS = "Rescue carbs"

/** Minutes of the day, [from] one [until] another, never past midnight. */
data class Hours(val from: Int, val until: Int) {
    operator fun contains(minute: Int) = minute in from until until
}

/** When hours in one or two pieces begin and end: past midnight, the end is the earlier. */
val List<Hours>.start get() = last().from
val List<Hours>.end get() = first().until

/** The day's [cells] with neighbours that hold the same joined, across midnight too: those then come first, as two pieces. */
fun <T> joined(cells: List<Pair<Hours, T>>): List<Pair<List<Hours>, T>> {
    val day = cells.fold(emptyList<Pair<Hours, T>>()) { done, (hours, holds) ->
        val last = done.lastOrNull()
        if (last != null && last.second == holds) done.dropLast(1) + (Hours(last.first.from, hours.until) to holds) else done + (hours to holds)
    }
    if (day.size < 2 || day.first().second != day.last().second) return day.map { (hours, holds) -> listOf(hours) to holds }
    return listOf(listOf(day.first().first, day.last().first) to day.first().second) + day.subList(1, day.size - 1).map { (hours, holds) -> listOf(hours) to holds }
}

/**
 * A time of day the pump has one value for: its [hours], two pieces when it runs past midnight, and what is known of them. [programmed] is null until the
 * pump's values are known. [measured] is what readings and tests make it, and [possible], for the carb ratio, how far that moves with the correction factor's own ±.
 * [readings] are the everyday ones that began in these hours. A [suggestion] waits for an answer and a [snoozed] one has been set aside; [watched] and [changes] are the Trials of these hours.
 */
data class Stretch(
    val hours: List<Hours>,
    val programmed: Double?,
    val measured: Estimate?,
    val possible: Estimate? = null,
    val readings: List<TuningReading> = emptyList(),
    val suggestion: SettingSuggestion? = null,
    val snoozed: SettingSuggestion? = null,
    val watched: WatchedChange? = null,
    val changes: List<PreviousChange> = emptyList(),
) {
    operator fun contains(minute: Int) = hours.any { minute in it }

    /** Whether an overnight test has anything to say of it: it starts before 6 AM. */
    val atNight get() = hours.any { it.from < NIGHT_ENDS }
}

/** One setting as Tuning draws it: the day's [stretches], in its order, and the [tests] whose readings count, a ring each. */
data class SettingTuning(val setting: Setting, val stretches: List<Stretch>, val tests: List<TuningReading> = emptyList()) {
    val suggestions get() = stretches.mapNotNull { it.suggestion }
    val snoozed get() = stretches.mapNotNull { it.snoozed }
    val watched get() = stretches.firstNotNullOfOrNull { it.watched }

    /** "8.0 to 12.0", or null while the pump's values are not known. */
    val onPump: String? get() = stretches.mapNotNull { it.programmed }.takeIf { it.isNotEmpty() }?.let { all -> listOf(all.min(), all.max()).map(setting::print).distinct().joinToString(" to ") }

    /** Those of [tests] taken in [stretch]'s hours, or for basal all of them: a night is one reading of every rate in it. */
    fun tests(stretch: Stretch) = if (setting == Setting.Basal) tests else tests.filter { it.minute?.let(stretch::contains) == true }

    /** The stretch his page opens on: the first with a suggestion, else one watched, else one snoozed, as the tab has it, else the day's first. */
    val first get() = listOf<(Stretch) -> Boolean>({ it.suggestion != null }, { it.watched != null }, { it.snoozed != null }).firstNotNullOfOrNull { said -> stretches.indexOfFirst(said).takeIf { it >= 0 } } ?: 0
}

/** The day's stretches of the three settings, in Tuning's order. [insights] is null before the engine's first answers. */
fun tuning(insights: InsightsModel?, state: TuningState): List<SettingTuning> = Setting.entries.map { setting ->
    val everyday = when (setting) {
        Setting.Basal -> insights?.basal
        Setting.CarbRatio -> insights?.carbRatio
        Setting.CorrectionFactor -> null
    } ?: Everyday()
    // Nothing is suggested while the pump's own values are not known, nor for hours whose value has changed since: the engine's answer can be older than the phone's profile.
    fun current(s: SettingSuggestion) = state.programmed.isNotEmpty() &&
        state.programmed.during(s.startMin, s.endMin).all { setting.programmed(it) printsAs s.current }
    val all = (if (setting == Setting.CorrectionFactor) state.suggestions else everyday.suggestions).filter { it.subject !in state.done && current(it) }
    val (aside, open) = all.partition { it.subject in state.snoozes }
    val snoozed = aside + insights?.snoozed.orEmpty().mapNotNull { it.suggestion as? SettingSuggestion }.filter { it.setting == setting && current(it) }
    val profile = state.programmed.mapIndexed { i, s -> Hours(s.startMinutes, state.programmed.end(i)) to setting.programmed(s) }

    SettingTuning(
        setting,
        cut(profile, everyday.parts, open + snoozed).map { (hours, held) ->
            val (value, s) = held
            val programmed = value.takeIf { profile.isNotEmpty() }
            val known = when (setting) {
                Setting.Basal -> Known(basal(hours, programmed, everyday.parts, state))
                Setting.CarbRatio -> carbRatio(hours, programmed, everyday.parts, state)
                Setting.CorrectionFactor -> Known(state.correctionFactor)
            }
            fun ours(from: Int?, until: Int?) = from == null || until == null || hours.any { overlap(it, from, until) }
            Stretch(
                hours, programmed, known.measured, known.possible, if (setting == Setting.Basal) nights(everyday.parts.filter { it.startMin in hours }, hours.evening) else meals(everyday.parts, hours),
                s.takeIf { it in open }, s.takeIf { it in snoozed },
                insights?.watched?.takeIf { it.setting == setting && ours(it.startMin, it.endMin) },
                insights?.previous.orEmpty().filter { it.setting == setting && ours(it.startMin, it.endMin) },
            )
        },
        when (setting) {
            Setting.Basal -> state.testNights
            Setting.CarbRatio -> state.ratioTests
            Setting.CorrectionFactor -> state.sources.filter { it.counted }.flatMap { it.readings }
        },
    )
}

/** Every suggestion set aside, the engine's and those the phone keeps. */
internal fun snoozed(insights: InsightsModel?, state: TuningState): List<SnoozedSuggestion> = insights?.snoozed.orEmpty() +
    (insights?.run { basal.suggestions + carbRatio.suggestions }.orEmpty() + state.suggestions).mapNotNull { s -> state.snoozes[s.subject]?.let { SnoozedSuggestion(s, it) } }

private infix fun Double.printsAs(other: Double) = (this * 1000).roundToInt() == (other * 1000).roundToInt()

/**
 * The day cut wherever the pump's value changes, or a suggestion begins or ends, with neighbours that have the same of both joined. While the pump's [profile] is
 * not known, wherever the value the engine read its [parts] at did.
 */
private fun cut(profile: List<Pair<Hours, Double>>, parts: List<Everyday.Part>, suggestions: List<SettingSuggestion>): List<Pair<List<Hours>, Pair<Double?, SettingSuggestion?>>> {
    val inOrder = parts.sortedBy { it.startMin }
    val starts = (listOf(0) + profile.map { it.first.from }.ifEmpty { inOrder.map { it.startMin } } + suggestions.flatMap { listOf(it.startMin % DAY, it.endMin % DAY) }).distinct().sorted()
    return joined(starts.mapIndexed { i, from ->
        val hours = Hours(from, starts.getOrElse(i + 1) { DAY })
        val value = if (profile.isNotEmpty()) profile.lastOrNull { it.first.from <= from }?.second else (inOrder.lastOrNull { it.startMin <= from } ?: inOrder.lastOrNull())?.programmed
        hours to (value to suggestions.firstOrNull { overlap(hours, it.startMin, it.endMin) })
    })
}

private class Known(val measured: Estimate?, val possible: Estimate? = null)

private operator fun List<Hours>.contains(minute: Int) = any { minute in it }

// --- Basal --------------------------------------------------------------------

/** Where hours that go on past midnight begin, in the evening; [DAY] where they do not. */
private val List<Hours>.evening get() = if (size > 1) last().from else DAY

/** The day whose night a reading is of: one from the [evening] before midnight is of the next day's. */
private fun TuningReading.night(evening: Int) = at?.toLocalDate()?.plusDays(if (minute!! >= evening) 1 else 0)

/** Each night's half hours in [parts] as one reading, across midnight from the [evening]: their mean, from glucose as the first began to as the last ended. */
private fun nights(parts: List<Everyday.Part>, evening: Int = DAY) = parts.filter { it.estimate != null }.flatMap { it.readings }.groupBy { it.night(evening) }.values.map { night ->
    val inOrder = night.sortedBy { it.at }
    TuningReading(inOrder.first().at, night.map { it.value }.average(), from = inOrder.first().from, to = inOrder.last().to)
}

/** Basal over [hours]: the mean of its half hours and, where they start before 6 AM, the overnight tests with it. */
private fun basal(hours: List<Hours>, programmed: Double?, parts: List<Everyday.Part>, state: TuningState): Estimate? {
    val here = parts.filter { it.startMin in hours && it.estimate != null }
    val everyday = here.mapNotNull { it.estimate }.takeIf { it.isNotEmpty() }?.let { all -> rangeOf(listOf(all.map { it.value }.average()), all, Setting.Basal.decimals) }
    return if (hours.none { it.from < NIGHT_ENDS }) everyday else withNights(everyday, nights(here, hours.evening), state.testNights, (programmed ?: state.programmed.meanAtNight) - state.programmed.meanAtNight, hours.evening)
}

/**
 * [everyday], what the [kept] nights measured, taken together with the overnight tests (docs/adr/adr-223-overnight-basal.md). A test measures the night as
 * a whole: how far off that is, a rate that is [apart] from the night's mean is too. A night that was a test is not an everyday one too.
 */
private fun withNights(everyday: Estimate?, kept: List<TuningReading>, tests: List<TuningReading>, apart: Double, evening: Int = DAY): Estimate? {
    val dates = tests.map { it.at?.toLocalDate() }
    return withTests(everyday, share(kept) { it.night(evening) !in dates }, tests.map { max(0.0, it.value + apart) }, Setting.Basal.decimals)
}

private val List<ProfileSegment>.meanAtNight get() = indices.sumOf { i -> Setting.Basal.programmed(this[i]) * (min(end(i), NIGHT_ENDS) - this[i].startMinutes).coerceAtLeast(0) } / NIGHT_ENDS

/** The night as a whole, midnight to 6 AM: every rate [programmed] in it, and the one [range] measured round them all. */
internal data class WholeNight(val programmed: List<Double>, val range: Estimate?)

internal fun night(insights: InsightsModel?, state: TuningState): WholeNight {
    val known = insights?.basal?.parts.orEmpty().filter { it.startMin < NIGHT_ENDS && it.estimate != null }
    val programmed = state.programmed.filter { it.startMinutes < NIGHT_ENDS }.map(Setting.Basal.programmed)
    val mean = state.programmed.meanAtNight
    fun everyday(parts: List<Everyday.Part>, apart: Double = 0.0) = parts.mapNotNull { it.estimate }.takeIf { it.isNotEmpty() }?.let { all -> rangeOf(listOf(max(0.0, all.map { it.value }.average() + apart)), all, Setting.Basal.decimals) }
    val each = if (state.testNights.isEmpty()) known.groupBy { it.programmed }.values.mapNotNull(::everyday)
    else programmed.distinct().ifEmpty { listOf(mean) }.mapNotNull { rate ->
        // Measured at other rates than there are now, what history has is for the night as a whole too.
        val same = known.filter { it.programmed printsAs rate }
        withNights(if (same.isEmpty()) everyday(known, rate - mean) else everyday(same), nights(known), state.testNights, rate - mean)
    }
    return WholeNight(programmed, rangeOf(each.map { it.value }, each, Setting.Basal.decimals))
}

/** Whether the overnight basal is known to hold, which an overnight correction needs: [NotTested] until two overnight tests in a row say so, and [OutsideRange] while the pump has any rate in the night outside what was measured. */
enum class BasalHeld { Known, NotTested, OutsideRange }

fun basalHeld(insights: InsightsModel?, state: TuningState): BasalHeld {
    if (!state.nightsHold) return BasalHeld.NotTested
    val night = night(insights, state)
    return if (night.range != null && night.programmed.isNotEmpty() && night.programmed.all(night.range::includes)) BasalHeld.Known else BasalHeld.OutsideRange
}

// --- Carb ratio ---------------------------------------------------------------

/** The meals that began in [hours], each once: two parts of the day can share one. One served without its time is only ever its own part's. */
private fun meals(parts: List<Everyday.Part>, hours: List<Hours>): List<TuningReading> {
    val (timed, not) = parts.flatMap { p -> p.readings.map { p to it } }.partition { it.second.at != null }
    return timed.map { it.second }.distinctBy { it.at }.filter { it.minute!! in hours } + not.filter { (p, _) -> hours.any { overlap(it, p.startMin, p.endMin) } }.map { it.second }
}

/**
 * The carb ratio over [hours]: what everyday meals make it, each by its share, and its own tests with them (docs/adr/adr-224-carb-ratio-round.md). The meal that was a test's
 * own is not an everyday one too. Then how far that moves with the correction factor (docs/adr/adr-283-tuning-by-time.md).
 */
private fun carbRatio(hours: List<Hours>, programmed: Double?, parts: List<Everyday.Part>, state: TuningState): Known {
    val decimals = Setting.CarbRatio.decimals
    val near = parts.filter { p -> p.estimate != null && hours.any { overlap(it, p.startMin, p.endMin) } }
    val here = near.filter { programmed != null && it.programmed printsAs programmed }.ifEmpty { near }
    fun weight(p: Everyday.Part) = p.readings.sumOf { it.share }.coerceAtLeast(HAIR)
    fun mean(of: (Everyday.Part) -> Double) = here.sumOf { of(it) * weight(it) } / here.sumOf(::weight)
    val everyday = if (here.isEmpty()) null else rangeOf(listOf(mean { it.estimate!!.value }), here.map { it.estimate!! }, decimals)
    val tests = state.ratioTests.filter { t -> t.minute?.let { it in hours } == true }
    val kept = share(here.flatMap { it.readings }) { meal -> tests.none { it.at != null && meal.at != null && abs(Duration.between(it.at, meal.at).toMinutes()) <= SAME_MEAL } }
    val measured = withTests(everyday, kept, tests.map { it.value }, decimals) ?: return Known(null)

    val meals = if (tests.isEmpty()) 1.0 else asTests(everyday, kept)
    if (meals > 0 && here.any { it.byFactor == null }) return Known(measured)
    val all = meals + tests.size
    // The part of 1 / ratio that is the change of glucose divided by the correction factor: the pump's for a meal, and the measured one, where there is one, for a test.
    val byPumps = if (meals > 0) mean { it.byFactor!! } * meals / all else 0.0
    val byMeasured = tests.sumOf { t ->
        val factor = state.factorWithoutNights?.value ?: state.programmed.inForce(t)?.let(Setting.CorrectionFactor.programmed) ?: return Known(measured)
        ((t.to ?: 0.0) - (t.from ?: 0.0)) / factor / (t.grams ?: return Known(measured))
    } / all
    val moves = listOf(-1, 1).flatMap { way ->
        // Tests that lie far apart can be off by more than the factor itself: it is still above none.
        val off = max(0.1, 1 + way * (state.factorMargin ?: TEST_OFF_BY) / 100)
        val pumps = state.factorWithoutNights?.let { f -> state.programmed.filterIndexed { i, s -> hours.any { overlap(it, s.startMinutes, state.programmed.end(i)) } }.map { f.value * off / Setting.CorrectionFactor.programmed(it) } }
        pumps.orEmpty().ifEmpty { listOf(off) }.map { byPumps * (1 / it - 1) + byMeasured * (1 / off - 1) }
    }
    // Never more than ten times the ratio, where so little insulin would be left that there is none to speak of.
    fun moved(ratio: Double) = moves.map { 1 / max(1 / ratio + it, 0.1 / ratio) }
    val lo = max(measured.lo, HAIR)
    return Known(measured, measured.copy(lo = min(measured.lo, outward(moved(lo).min(), decimals, up = false)), hi = max(measured.hi, outward(moved(measured.hi).max(), decimals, up = true)), margin = null))
}

/** A meal the engine has within this many minutes of a test's bolus is the test's own. */
private const val SAME_MEAL = 30

/** The segment in force at the time of day [r] was taken. */
private fun List<ProfileSegment>.inForce(r: TuningReading) = r.minute?.let { at -> lastOrNull { it.startMinutes <= at } }

/** The correction factor's ±, %, that a carb ratio goes by: with the overnight corrections left out, which never narrow it but, where they lie apart, may widen it. Null before any carb-rise test. */
private val TuningState.factorMargin get() = factorWithoutNights?.margin?.let { max(it, correctionFactor?.margin ?: it) }

// --- Before and after a round -------------------------------------------------

/** A setting [before] a round and, with it counted, [after], each with its ± there, %; and the round's own [reading]. */
internal class Rounded(val before: SettingTuning, val beforeMargin: Double?, val after: SettingTuning, val afterMargin: Double?, val reading: TuningReading?)

internal fun withNight(insights: InsightsModel?, state: TuningState, night: TuningReading?): Rounded {
    val others = state.testNights.filter { it.at != night?.at }
    val (before, after) = listOf(others, others + listOfNotNull(night)).map { state.copy(testNights = it) }
    return Rounded(tuning(insights, before)[0], night(insights, before).range?.margin, tuning(insights, after)[0], night(insights, after).range?.margin, night)
}

/** Its ± is that of the time of day the test was taken. */
internal fun withRatioTest(insights: InsightsModel?, state: TuningState, test: TuningReading?): Rounded {
    val others = state.ratioTests.filter { it.at != test?.at }
    val (before, after) = listOf(others, others + listOfNotNull(test)).map { tuning(insights, state.copy(ratioTests = it))[1] }
    fun SettingTuning.margin() = (stretches.firstOrNull { s -> test?.minute?.let(s::contains) == true } ?: stretches.first()).measured?.margin
    return Rounded(before, before.margin(), after, after.margin(), test)
}

internal fun withFactor(state: TuningState, before: Estimate?, after: Estimate?, reading: TuningReading?): Rounded {
    fun of(estimate: Estimate?) = tuning(null, state.copy(correctionFactor = estimate))[2]
    return Rounded(of(before), before?.margin, of(after), after?.margin, reading)
}

// --- Ranges -------------------------------------------------------------------

/** How much of [readings] is left once those that [stays] turns down are out, from 0 to 1. */
private fun share(readings: List<TuningReading>, stays: (TuningReading) -> Boolean) =
    readings.sumOf { it.share }.let { all -> if (all > 0) readings.filter(stays).sumOf { it.share } / all else 0.0 }

/** How many tests an [everyday] figure counts for, as many as its own ± is worth, with only [kept] of its readings left in it. */
private fun asTests(everyday: Estimate?, kept: Double) = everyday?.margin?.let { kept * (TEST_OFF_BY / it).pow(2) } ?: 0.0

/** An [everyday] figure and [tests] as one: a test is taken to be off by [TEST_OFF_BY] either way. */
private fun withTests(everyday: Estimate?, kept: Double, tests: List<Double>, decimals: Int): Estimate? {
    if (tests.isEmpty()) return everyday
    val values = tests.map { it to 1.0 } + listOfNotNull(everyday?.let { it.value to asTests(it, kept) }?.takeIf { it.second > 0 })
    val weight = values.sumOf { it.second }
    val middle = values.sumOf { (v, w) -> v * w } / weight
    val apart = if (values.size == 1) 0.0 else DEVIATION * values.sumOf { (v, w) -> sqrt(w) * abs(v - middle) } / (values.size - 1)
    val off = max(TEST_OFF_BY / 100 * middle, REACH * apart) / sqrt(weight)
    return Estimate(middle, outward(middle - off, decimals, up = false), outward(middle + off, decimals, up = true), margin = if (middle > 0) off / middle * 100 else null)
}

/** The ± one test is taken to have, %, as ADR 229 has it for a carb-rise test; and its two numbers for how far apart values lie. */
private const val TEST_OFF_BY = 34.0
private const val REACH = 2.0
private const val DEVIATION = 1.25

/**
 * The range shown with [measured]: one part's own, or for several the figures and the least precise part's
 * margin either way, rounded outward to what is printed. It never claims more than any part has.
 */
private fun rangeOf(measured: List<Double>, parts: List<Estimate>, decimals: Int): Estimate? {
    val least = parts.maxByOrNull { it.margin ?: Double.MAX_VALUE } ?: return null
    if (parts.size == 1) return least.copy(value = measured.single())
    // A part measured as nothing has no margin to go by: then it is all that the parts' ranges cover.
    val margin = least.margin ?: return Estimate(measured.average(), parts.minOf { it.lo }, parts.maxOf { it.hi }, margin = null)
    return Estimate(measured.average(), outward(measured.min() * (1 - margin / 100), decimals, up = false), outward(measured.max() * (1 + margin / 100), decimals, up = true), margin = margin)
}

/** [value], never under nothing, at the next step of what is printed. The hair keeps one that prints exactly from being rounded a step further. */
private fun outward(value: Double, decimals: Int, up: Boolean): Double {
    val unit = 10.0.pow(decimals)
    return max(0.0, if (up) ceil(value * unit - HAIR) / unit else floor(value * unit + HAIR) / unit)
}

private const val HAIR = 1e-6

// --- Hours --------------------------------------------------------------------

/** Whether [hours] have anything of those from [startMin] to [endMin], which can be past midnight. */
private fun overlap(hours: Hours, startMin: Int, endMin: Int): Boolean {
    val until = if (endMin <= startMin) endMin + DAY else endMin
    return listOf(0, DAY).any { hours.from + it < until && hours.until + it > startMin }
}

/** The segments in force at any time from [startMin] to [endMin], which can be past midnight. */
private fun List<ProfileSegment>.during(startMin: Int, endMin: Int): List<ProfileSegment> = filterIndexed { i, s -> overlap(Hours(s.startMinutes, end(i)), startMin, endMin) }

const val CORRECTION_FACTOR = "Correction factor"

/** When segment [i] of a profile ends: at the next one, or midnight. */
fun List<ProfileSegment>.end(i: Int): Int = getOrNull(i + 1)?.startMinutes ?: DAY

internal const val DAY = 24 * 60

/** The night is midnight to 6 AM. */
internal const val NIGHT_ENDS = 6 * 60

/** "12 AM to 12 PM", or null for the whole day. */
internal fun hours(startMin: Int, endMin: Int) = if ((endMin - startMin) % DAY == 0) null else block(startMin, endMin)
internal val List<Hours>.words get() = hours(start, end)
