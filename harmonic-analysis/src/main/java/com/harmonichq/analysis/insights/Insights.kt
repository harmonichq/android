package com.harmonichq.analysis.insights

import com.harmonichq.analysis.basal.BasalHalfHour
import com.harmonichq.analysis.basal.basalAnalysis
import com.harmonichq.analysis.carbratio.BlockRatio
import com.harmonichq.analysis.carbratio.carbRatioAnalysis
import com.harmonichq.analysis.causes.Episode
import com.harmonichq.analysis.causes.answersKnown
import com.harmonichq.analysis.causes.episodes
import com.harmonichq.analysis.changes.doneSuggestions
import com.harmonichq.analysis.changes.waiting
import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.Snooze
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.falseLows
import com.harmonichq.analysis.rules.without
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.microseconds

/** What Insights is made of: all there is to suggest, the patterns behind it, and each thing found, in order. The patterns are counted in [episodes]. */
class Insights(val suggestions: List<Suggestion>, val patterns: List<Pattern>, val findings: List<Finding>, internal val episodes: List<Episode>)

/** The days that patterns are looked for in, and that the basal rates are measured over. */
const val INSIGHTS_DAYS = 30

/** What Insights is made of, from the [store] as it is now. */
fun insights(store: Rows): Insights {
    val history = History(store)
    return insights(history, basalAnalysis(history, INSIGHTS_DAYS, joinAgreeing = true), carbRatioAnalysis(history), doneSuggestions(store).waiting())
}

/**
 * The patterns of the last [INSIGHTS_DAYS] days, and what to suggest, in order. [day] is what the same days say of the
 * basal rates, and [blocks] what the history says of the carb ratios. [waiting] are the settings whose suggestion was
 * marked as done and waits for the pump.
 */
fun insights(history: History, day: List<BasalHalfHour>, blocks: List<BlockRatio>, waiting: Set<Parameter>): Insights {
    val last = LastDays.of(history) ?: return Insights(emptyList(), emptyList(), emptyList(), emptyList())
    val factors = CorrectionFactors(history.snapshots)
    val answers = answersKnown(history.promptResponses, last.from, last.now)
    fun told(upToNext: Boolean) = episodes(last.readings, last.basal, last.boluses, factors, answers, upToNext)

    // The engine counts how often on episodes that are each judged by more of what came after.
    return insights(told(upToNext = true), told(upToNext = false), day, blocks, dailyInsulin(last.basal, last.boluses), history.snoozes, waiting)
}

/** What patterns are looked for in: the [INSIGHTS_DAYS] days up to the last reading, without the false lows. */
internal class LastDays private constructor(val now: WallTime, history: History) {
    val from: WallTime = now - INSIGHTS_DAYS.days
    private val end = now + 1.microseconds
    val readings: List<CgmReading> = history.readings(from, end).without(falseLows(history.readings(), history.promptResponses))
    val basal: List<BasalEvent> = history.basal(from, end)
    val boluses: List<BolusEvent> = history.boluses(from, end)

    companion object {
        /** Null where nothing is recorded. */
        fun of(history: History): LastDays? = history.lastReadingOrBasal()?.let { LastDays(it, history) }
    }
}

/** The same from the episodes: habits come from [episodes], and how often from [counted]. [daily] is the insulin of a usual day. */
internal fun insights(
    episodes: List<Episode>, counted: List<Episode>, day: List<BasalHalfHour>, blocks: List<BlockRatio>, daily: Double, snoozes: List<Snooze>, waiting: Set<Parameter>,
): Insights {
    val basalPriority = basalPriority(day, daily)
    val ratioPriority = carbRatioPriority(blocks, daily)
    val habits = habits(episodes)
    val patterns = patterns(counted, habits, blocks, ratioPriority)
    val suggestions = suggestions(day, basalPriority, blocks, ratioPriority, habits, patterns, snoozes, waiting)
    val asking = suggestions.filter { it.asks }.map { it.subject }.toSet()
    return Insights(suggestions, patterns, findings(day, basalPriority, blocks, ratioPriority, counted, habits, patterns, asking), counted)
}
