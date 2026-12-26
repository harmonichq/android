package com.harmonichq.analysis.insights

import com.harmonichq.analysis.basal.BasalHalfHour
import com.harmonichq.analysis.basal.basalAnalysis
import com.harmonichq.analysis.carbratio.BlockRatio
import com.harmonichq.analysis.carbratio.RATIO_DAYS
import com.harmonichq.analysis.carbratio.carbRatioAnalysis
import com.harmonichq.analysis.causes.Cause
import com.harmonichq.analysis.changes.Comparison
import com.harmonichq.analysis.changes.DAYS_TO_JUDGE
import com.harmonichq.analysis.changes.Figure
import com.harmonichq.analysis.changes.Side
import com.harmonichq.analysis.changes.WHOLE_PROFILE
import com.harmonichq.analysis.changes.WatchedChange
import com.harmonichq.analysis.changes.compare
import com.harmonichq.analysis.changes.doneSuggestions
import com.harmonichq.analysis.changes.waiting
import com.harmonichq.analysis.changes.watchedChanges
import com.harmonichq.analysis.estimates.Estimate
import com.harmonichq.analysis.evidence.Band
import com.harmonichq.analysis.evidence.Behind
import com.harmonichq.analysis.evidence.Evidence
import com.harmonichq.analysis.evidence.behind
import com.harmonichq.analysis.evidence.evidence
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime
import java.time.LocalDate

/** Everything that Insights and its Tuning show. Named as the app reads it. */
fun insightsShown(store: Rows): Map<String, Any?> {
    val history = History(store)
    val day = basalAnalysis(history, INSIGHTS_DAYS, joinAgreeing = true)
    val blocks = carbRatioAnalysis(history)
    val found = insights(history, day, blocks, doneSuggestions(store).waiting())
    // A pattern's evidence goes away while it is snoozed, and a habit's does not.
    val drawn = found.suggestions.filter { it.asks && (it.kind == "habit" || it.kind == "pattern" && !it.snoozed) }.map { it.subject }
    return mapOf(
        "guidance" to mapOf("candidates" to found.suggestions.map(::shown)),
        "findings" to mapOf("rows" to found.findings.map(::shown), "outcome_patterns" to found.patterns.map(::shown)),
        "analyze" to mapOf("basal" to day.mapNotNull(::shown), "ic_blocks" to blocks.mapNotNull(::shown)),
        "cases" to evidence(history, found).filterKeys { it in drawn }.map { (subject, of) -> subject.substringAfter(':') to shown(of) }.toMap(),
        "behind" to behind(history, found).filterKeys { it in drawn }.map { (subject, of) -> subject.substringAfter(':') to shown(of) }.toMap(),
        "changes" to changesShown(store, history),
    )
}

private fun shown(one: Behind) = mapOf(
    "events" to one.events.sortedByDescending { it.t }.map { mapOf("t" to iso(it.t), "told" to iso(it.told), "causes" to it.causes.map(Cause::key), "carbs" to it.carbs, "from" to it.from, "to" to it.to) },
    "causes" to one.causes.map { (cause, count) -> mapOf("key" to cause.key, "title" to cause.title, "count" to count, "line" to one.lines[cause]?.map(::shown)) },
)

private fun shown(one: Suggestion) = mapOf(
    "subject" to one.subject, "kind" to one.kind, "title" to one.title, "units" to one.units, "priority" to one.priority, "admitted" to one.asks, "queued" to one.queued,
    "set_aside" to one.snoozed, "decided_at" to one.snoozedAt, "acknowledgment" to if (one.waiting) mapOf("state" to "waiting") else null, "state_token" to one.token,
)

private fun shown(one: Finding) = mapOf(
    "id" to one.id, "kind" to one.kind, "title" to one.title, "chips" to one.chips, "count_sentences" to one.tally?.let { listOf(shown(it)) }, "parameter" to one.parameter?.key,
    "span" to one.start?.let { mapOf("start_min" to it, "end_min" to one.end) }, "members" to one.starts.map { mapOf("start_min" to it) }.ifEmpty { null },
    "served_as" to one.patternTally?.let { mapOf("count_sentences" to listOf(shown(it))) },
)

private fun shown(one: Tally) = mapOf("count" to one.seen.times, "denominator" to one.seen.of, "noun" to one.of.noun)

private fun shown(one: Pattern) = mapOf(
    "key" to one.kind.key, "title" to one.kind.title, "collapse" to if (one.isOneHabit) "collapse_to_member" else "remain_pattern", "action" to one.action, "wide" to one.wide,
)

/** The nights that an estimate of the basal rate needs. The range of one or two is no measure of how well it is known. */
private const val FEWEST_NIGHTS = 3

/** Null for a half hour with neither an estimate nor a change, and for one with no rate set, as there is nothing to hold it to. */
private fun shown(one: BasalHalfHour): Map<String, Any?>? {
    val estimate = one.measured.takeIf { one.nights.size >= FEWEST_NIGHTS }?.let(::shown)
    val moves = one.step.verdict.moves
    if (one.set == null || !moves && estimate == null) return null
    return mapOf(
        "slot" to one.index, "current" to one.set, "recommended" to one.step.rate, "days" to one.nights.size, "asserts_move" to moves, "estimate" to estimate,
        "night_roster" to one.nights.map {
            mapOf("date" to "${LocalDate.ofEpochDay(it.day)}", "delivered_rate" to it.rate, "glucose_entry" to it.startGlucose, "glucose_exit" to it.endGlucose)
        },
        // Lows that recur ask for a lower rate with no estimate.
        "lows" to if (moves) one.lows.map { mapOf("t" to iso(it.t), "bg" to it.bg) } else emptyList(),
    )
}

/** Null for a block with no estimate or no ratio set. A change of the ratio always has its estimate. */
private fun shown(one: BlockRatio): Map<String, Any?>? {
    val estimate = shown(one.measured) ?: return null
    val ratio = one.block.ratio ?: return null
    return mapOf(
        "block_id" to one.block.start, "start_min" to one.block.start, "end_min" to one.block.end, "current_values" to listOf(ratio), "recommended" to one.suggested,
        "asserts_move" to one.moves, "estimate" to estimate, "by_factor" to one.fromGlucose, "low_days" to one.lowDays, "window_days" to RATIO_DAYS,
        "counted_runs" to one.runs.map { (run, shares) ->
            mapOf(
                "t" to iso(run.t), "true_ic" to run.ratio, "share" to shares.getValue(one.block.start),
                "carbs" to run.carbs, "start_bg" to run.startGlucose, "outcome_bg" to run.endGlucose,
            )
        },
    )
}

private fun shown(one: Estimate): Map<String, Any?>? = if (one.value == null || one.lo == null || one.hi == null) null else mapOf("value" to one.value, "lo" to one.lo, "hi" to one.hi)

/** Only a habit has a count of its own. */
private fun shown(one: Evidence): Map<String, Any?> = listOfNotNull(
    "traces" to mapOf("anchor" to one.start.key, "window_min" to listOf(one.minutes.first, one.minutes.last), "pattern" to one.own.map(::shown), "typical" to one.usual.map(::shown)),
    one.tally?.let { "summary" to mapOf("claimed" to it.seen.times, "denominator" to it.seen.of, "noun" to it.of.noun) },
).toMap()

private fun shown(one: Band) = mapOf("minute" to one.minute, "median" to one.median, "p25" to one.quarter, "p75" to one.threeQuarters)

private fun changesShown(store: Rows, history: History): Map<String, Any?> {
    val watched = watchedChanges(store, history)
    val active = watched.active?.trial
    val comparison = active?.let { compare(it, history, history.latestRecord()!!) }?.takeIf { it.readable }
    return mapOf(
        "active_id" to active?.id, "active_kind" to active?.let { "trial" }, "can_finish_trial" to watched.canEnd,
        "trials" to watched.all.map { of -> shown(of, comparison.takeIf { of.trial == active }) },
    )
}

private fun shown(one: WatchedChange, comparison: Comparison?) = one.trial.let { trial ->
    mapOf(
        "id" to trial.id, "parameter" to (trial.parameter?.key ?: WHOLE_PROFILE), "before" to trial.before, "after" to trial.after, "block" to trial.block?.let { listOf(it.start, it.end) },
        "changed_at" to "${trial.changedAt}", "state" to if (one.complete) "complete" else "maturing",
        "maturing" to mapOf("days_elapsed" to one.days, "days_required" to DAYS_TO_JUDGE), "target_metrics" to judgedBy(trial.parameter),
        "ending" to trial.ending?.verdicts?.ifEmpty { null }?.let { mapOf("outcomes" to it.map { (figure, verdict) -> mapOf("key" to figure.key, "state" to verdict.text) }) },
        "reassessment" to comparison?.let {
            mapOf(
                "outcomes" to it.outcomes.map { of -> mapOf("key" to of.figure.key, "unit" to of.figure.unit, "before" to of.before, "after" to of.after) },
                "before" to shown(it.before), "after" to shown(it.after),
            )
        },
    )
}

/** The figures that say how a change went. The engine names a figure for meals that no comparison has, so a carb ratio's never says. */
private fun judgedBy(parameter: Parameter?): List<String> = when (parameter) {
    Parameter.BASAL_RATE -> listOf(Figure.BELOW.key)
    Parameter.CARB_RATIO -> listOf(MEALS)
    Parameter.CORRECTION_FACTOR, Parameter.TARGET -> listOf(Figure.IN_RANGE.key)
    null -> listOf(Figure.IN_RANGE.key, MEALS)
}

private const val MEALS = "arc"

private fun iso(t: WallTime) = "$t".replace(' ', 'T')

private fun shown(one: Side) = mapOf("episodes" to one.episodes, "bins" to one.curve.map { mapOf("t" to it.minute, "median" to it.median, "p25" to it.low, "p75" to it.high) })
