package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment

/**
 * One setting as Tuning draws it: what was [measured], from what ([evidence], "25 nights"), the values the
 * active profile has for it ([programmed]), and its [suggestions], each a line under its bar.
 */
data class SettingTuning(
    val name: String,
    val units: String,
    val decimals: Int,
    val measured: Estimate?,
    val evidence: String?,
    val programmed: List<Double>,
    val suggestions: List<SettingSuggestion>,
    /** What a suggestion for daytime hours is of, when [name] is the night's. */
    private val byDay: String? = null,
) {
    /** How [s]'s line is headed: its hours, after what it is of when [name] does not say. Nothing for the whole day. */
    fun heading(s: SettingSuggestion): String? = listOfNotNull(byDay.takeIf { !s.atNight }, s.hours).joinToString(" ").ifEmpty { null }

    /** The range includes every programmed value, and nothing is suggested. */
    val looksRight get() = suggestions.isEmpty() && measured != null && programmed.isNotEmpty() && programmed.all(measured::includes)

    /** The value beside Suggested: none with more than one suggestion, or with one for daytime hours. */
    val suggested get() = suggestions.singleOrNull()?.takeIf { it.atNight }?.let { format(it.suggested, decimals) }

    /** "10.0", or "8.0 to 10.0" where the profile's segments differ. */
    val programmedText get() = programmed.takeIf { it.isNotEmpty() }?.let { listOf(it.min(), it.max()).map { v -> format(v, decimals) }.distinct().joinToString(" to ") }
}

/** How much of a bar is filled: full at ±10 %, a quarter at ±20 % (docs/design/tuning.md). */
fun barFill(margin: Double?): Float = if (margin == null) 0f else (10 / margin).let { it * it }.coerceAtMost(1.0).toFloat()

/**
 * The three settings, in Tuning's order. Overnight basal and carb ratio are what the engine reads from
 * everyday history, until they have rounds of their own (#223, #224): the estimate behind its suggestion,
 * while it has one. [insights] is null before the engine's first answers.
 */
fun tuning(insights: InsightsModel?, state: TuningState): List<SettingTuning> {
    val basal = insights?.basal
    val night = basal?.evidence?.takeIf { it.atNight }
    val ratio = insights?.carbRatio
    return listOf(
        SettingTuning(
            "Overnight basal", "U/h", 2, night?.estimate, night?.let { counted(it.count, "night") },
            state.programmed.filterIndexed { i, s -> inNight(s.startMinutes, state.programmed.end(i)) }.map { it.basalMilliunits / 1000.0 },
            listOfNotNull(basal?.suggestion), byDay = "Basal",
        ),
        SettingTuning(
            "Carb ratio", "g/U", 1, ratio?.evidence?.estimate, ratio?.let { counted(it.evidence.count, "meal") },
            state.programmed.map { it.carbRatioThousandths / 1000.0 }, listOfNotNull(ratio?.suggestion),
        ),
        SettingTuning(
            CORRECTION_FACTOR, "mg/dL/U", 0, state.correctionFactor, counted(state.tests, "test"),
            state.programmed.map { it.correction.toDouble() }, state.suggestions,
        ),
    )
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
