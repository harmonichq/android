package com.harmonichq.analysis.insights

import com.harmonichq.analysis.basal.BasalHalfHour
import com.harmonichq.analysis.carbratio.BlockRatio
import com.harmonichq.analysis.causes.Cause
import com.harmonichq.analysis.causes.Episode
import com.harmonichq.analysis.estimates.Frequency
import com.harmonichq.analysis.rows.Parameter

/** [seen] out of so many [of], such as 9 of 60 meals. */
data class Tally(val seen: Frequency, val of: CountedOver)

/** One line of what was found: a part of the day whose setting is to change, a habit or a pattern. */
data class Finding(
    val id: String,
    val title: String,
    /** What it is told of with: `highs`, `lows`, `meals` or `corrections`. */
    val chips: List<String>,
    /** Null for a setting, and for a pattern that asks for nothing. */
    val tally: Tally? = null,
    /** Set for a setting, with the [start] and [end] of its part of the day in minutes since midnight, and [starts], each time in it that is set by itself. */
    val parameter: Parameter? = null,
    val start: Int? = null,
    val end: Int? = null,
    val starts: List<Int> = emptyList(),
    /** For a habit that stands for the pattern that it alone is behind, the pattern's own. */
    val patternTally: Tally? = null,
) {
    val kind: String get() = if (parameter != null) "setting" else if (id.startsWith("pattern:")) "pattern" else "habit"
}

/** A finding and its place. One [under] another comes straight after it. */
private class Placed(val finding: Finding, val priority: Int?, val times: Int = 0, var under: Placed? = null) {
    private fun own(): List<Comparable<*>> =
        listOf(if (priority != null) 0 else if (finding.parameter != null) 1 else 2, -(priority ?: 0), -times, finding.start ?: DAY, finding.title)

    fun place(): List<Comparable<*>> = under?.let { it.place() + 1 + own() } ?: (own() + 0)
}

private const val DAY = 1440

private val inOrder = Comparator<List<Comparable<*>>> { a, b ->
    for (i in 0 until minOf(a.size, b.size)) compareValues(a[i], b[i]).let { if (it != 0) return@Comparator it }
    a.size - b.size
}

/**
 * What was found, in the order that Insights has it: by priority, with a pattern under the change of a setting that it
 * asks for, and a habit under its pattern. A habit in no pattern is only there where a suggestion of it, by its name
 * in [asking], asks for something.
 */
internal fun findings(
    day: List<BasalHalfHour>, basalPriority: Int, blocks: List<BlockRatio>, ratioPriority: Int, episodes: List<Episode>, habits: List<Habit>, patterns: List<Pattern>, asking: Set<String>,
): List<Finding> {
    val ratios = blocks.filter { it.moves }.map { it to Placed(ratioFinding(it), ratioPriority) }
    val found = episodes.mapNotNull { it.driver?.cause }.groupingBy { it }.eachCount().map { (cause, times) ->
        val tally = Tally(Frequency(times, count(episodes, cause.countedOver)), cause.countedOver)
        cause to Placed(Finding("finding:${cause.key}", cause.title, cause.chips, tally), habits.firstOrNull { it.cause == cause }?.priority, times)
    }.toMap()
    val placed = patterns.filter { !it.isOneHabit }.map { pattern ->
        val one = Placed(Finding(pattern.kind.subject, pattern.kind.title, pattern.kind.chips, pattern.tally.takeIf { pattern.action != null }), pattern.priority)
        if (pattern.byRatio) one.under = ratios.filter { (block, _) -> pattern.kind.answeredBy(block.raises) }.map { it.second }.minWith(compareBy(inOrder) { it.place() })
        pattern.kind.causes.forEach { found[it]?.under = one }
        one
    }
    val alone = patterns.filter { it.isOneHabit }.associateBy { it.habit!!.cause }
    val shown = found.filter { (cause, of) -> of.under != null || cause in alone || cause.habit in asking }.map { (cause, of) ->
        alone[cause]?.let { Placed(of.finding.copy(patternTally = it.tally), of.priority, of.times) } ?: of
    }
    return (basalFindings(day).map { Placed(it, basalPriority) } + ratios.map { it.second } + shown + placed).sortedWith(compareBy(inOrder) { it.place() }).map { it.finding }
}

private val Pattern.tally get() = Tally(seen, kind.over)

private val Cause.chips: List<String>
    get() = listOfNotNull(
        if (bringsHigh) "highs" else "lows", "meals".takeIf { countedOver == CountedOver.MEALS }, "corrections".takeIf { countedOver == CountedOver.PAIRS_OF_CORRECTIONS },
    )

private fun basalFindings(day: List<BasalHalfHour>): List<Finding> {
    val parts = ArrayList<MutableList<BasalHalfHour>>()
    for (half in day.filter { it.step.verdict.moves }) {
        val last = parts.lastOrNull()?.last()
        if (last != null && last.index + 1 == half.index && last.raises == half.raises) parts.last() += half else parts += mutableListOf(half)
    }
    return parts.map { part ->
        val start = part[0].index * 30
        val end = part.last().index * 30 + 30
        settingFinding("basal:$start-$end", "Basal", Parameter.BASAL_RATE, start, end, part[0].raises, if (part[0].raises) "highs" else "lows", part.map { it.index * 30 })
    }
}

private val BasalHalfHour.raises get() = step.rate!! > set!!

/** More of a ratio is less insulin, so it is lows that ask for it. */
private fun ratioFinding(of: BlockRatio) =
    settingFinding("ic:${of.block.start}", "Carb ratio", Parameter.CARB_RATIO, of.block.start, of.block.end, of.raises, if (of.raises) "lows" else "highs", listOf(of.block.start))

private fun settingFinding(id: String, name: String, parameter: Parameter, start: Int, end: Int, raise: Boolean, chip: String, starts: List<Int>): Finding {
    val time = if ((start + 30) % DAY == end % DAY) clock(start) else "${clock(start)} to ${clock(end)}"
    return Finding(id, "$name $time · ${if (raise) "raise" else "lower"}", listOf(chip), null, parameter, start, end, starts)
}

private fun clock(minute: Int) = "%02d:%02d".format(minute / 60, minute % 60)
