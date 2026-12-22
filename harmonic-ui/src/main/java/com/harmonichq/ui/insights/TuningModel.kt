package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment

/**
 * One setting as Tuning draws it: the [measured] value, or values where the pump's differ through the day, in
 * [range], from what ([evidence], "25 nights"); the values the active profile has for it ([programmed]); and its
 * [suggestions], each a line under its bar. [measured] is empty and [range] null with no readings.
 */
data class SettingTuning(
    val name: String,
    val units: String,
    val decimals: Int,
    val measured: List<Double>,
    val range: Estimate?,
    val evidence: String,
    val programmed: List<Double>,
    /** Nothing asks for a move, and what was measured includes every programmed value it is of. */
    private val agrees: Boolean,
    val suggestions: List<SettingSuggestion>,
    /** What a suggestion for daytime hours is of, when [name] is the night's. */
    private val byDay: String? = null,
) {
    /** How [s]'s line is headed: its hours, after what it is of when [name] does not say. Nothing for the whole day. */
    fun heading(s: SettingSuggestion): String? = listOfNotNull(byDay.takeIf { !s.atNight }, s.hours).joinToString(" ").ifEmpty { null }

    val looksRight get() = suggestions.isEmpty() && agrees

    /** The value beside Suggested: none with more than one suggestion, or with one for daytime hours. */
    val suggested get() = suggestions.singleOrNull()?.takeIf { it.atNight }?.let { format(it.suggested, decimals) }

    val measuredText get() = lowToHigh(measured)
    val programmedText get() = lowToHigh(programmed)

    /** "10.0", or "8.0 to 10.0" where they differ. */
    private fun lowToHigh(values: List<Double>) =
        values.takeIf { it.isNotEmpty() }?.let { listOf(it.min(), it.max()).map { v -> format(v, decimals) }.distinct().joinToString(" to ") }
}

/** How much of a bar is filled: full at ±10 %, a quarter at ±20 % (docs/design/tuning.md). */
fun barFill(margin: Double?): Float = if (margin == null) 0f else (10 / margin).let { it * it }.coerceAtMost(1.0).toFloat()

/**
 * The three settings, in Tuning's order. Overnight basal and carb ratio are what the engine reads from
 * everyday history, until they have rounds of their own (#223, #224). [insights] is null before the engine's
 * first answers.
 */
fun tuning(insights: InsightsModel?, state: TuningState): List<SettingTuning> {
    val basal = insights?.basal ?: Everyday()
    val ratio = insights?.carbRatio ?: Everyday()
    return listOf(
        everyday(
            "Overnight basal", "U/h", 2, "night", basal.parts.filter { it.startMin < NIGHT_ENDS }, state.programmed, { it.basalMilliunits / 1000.0 },
            state.programmed.filterIndexed { i, s -> inNight(s.startMinutes, state.programmed.end(i)) }, basal.suggestion, byDay = "Basal",
        ),
        everyday("Carb ratio", "g/U", 1, "meal", ratio.parts, state.programmed, { it.carbRatioThousandths / 1000.0 }, state.programmed, ratio.suggestion) { it.seen.size.coerceAtLeast(1) },
        SettingTuning(
            CORRECTION_FACTOR, "mg/dL/U", 0, listOfNotNull(state.correctionFactor?.value), state.correctionFactor, counted(state.tests, "test"),
            state.programmed.map { it.correction.toDouble() },
            agrees = state.correctionFactor?.let { e -> state.programmed.isNotEmpty() && state.programmed.all { e.includes(it.correction.toDouble()) } } ?: false,
            state.suggestions,
        ),
    )
}

/**
 * A setting as [parts] of the day measure it. One figure for each programmed value, the mean of its parts by how
 * long they are (all half hours, for basal) or how many meals they had. The range is the least precise part's, so
 * that the bar never claims more than any part has. It agrees when no part asks for a move and each includes
 * what [profile] has at its hours: the engine also asks for none while it has too little to go on.
 */
private fun everyday(
    name: String, units: String, decimals: Int, noun: String, parts: List<Everyday.Part>, profile: List<ProfileSegment>, value: (ProfileSegment) -> Double,
    covered: List<ProfileSegment>, suggestion: SettingSuggestion?, byDay: String? = null, weigh: (Everyday.Part) -> Int = { 1 },
) = SettingTuning(
    name, units, decimals,
    measured = parts.groupBy { it.programmed }.values.map { same -> same.sumOf { it.estimate.value * weigh(it) } / same.sumOf { weigh(it) } },
    range = parts.map { it.estimate }.maxByOrNull { it.margin ?: Double.MAX_VALUE },
    evidence = counted(parts.flatMap { it.seen }.toSet().size, noun),
    programmed = covered.map(value),
    agrees = parts.isNotEmpty() && profile.isNotEmpty() && parts.all { p -> !p.assertsMove && profile.during(p.startMin, p.endMin).all { p.estimate.includes(value(it)) } },
    listOfNotNull(suggestion), byDay,
)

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
