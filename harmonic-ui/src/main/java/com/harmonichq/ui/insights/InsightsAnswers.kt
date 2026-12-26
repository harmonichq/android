package com.harmonichq.ui.insights

import java.time.LocalDateTime

/**
 * The engine's answers Insights reads, in the shapes Harmonic's API serves them
 * (`ciq_autotune/api.py`), cut to the fields this screen prints. Each class names the read it
 * comes from; each property keeps its served field's meaning, in Kotlin's spelling.
 *
 * - [guidance]: `GET /api/guidance`, its `candidates`.
 * - [findings]: `GET /api/diagnose/findings`, its `rows` and `outcome_patterns`.
 * - [analyze]: `GET /api/analyze`, its `basal` slots and `ic_blocks`.
 * - [cases]: `GET /api/diagnose/finding-case-file`, by pattern or habit key.
 * - [behind]: what each pattern or habit counts, by its key. Only the app's own engine has it.
 * - [changes]: the watched change's `admission` and the Trial roster from `GET /api/verify/trials`.
 *
 * Every verdict here is the engine's, read as served: whether a candidate is queued, its
 * priority, which setting blocks it admitted, whether a Trial can end. Nothing in the app
 * works one out again.
 */
data class InsightsAnswers(
    val guidance: Guidance,
    val findings: Findings,
    val analyze: Analyze = Analyze(),
    val cases: Map<String, CaseFile> = emptyMap(),
    val changes: Changes = Changes(),
    val behind: Map<String, Behind> = emptyMap(),
)

// --- GET /api/guidance --------------------------------------------------------

data class Guidance(val candidates: List<Candidate>)

/**
 * One `guidance.candidates` entry. [queued] is the engine's admission into the queue, [setAside]
 * a snooze, [decidedAt] when that snooze was made (`YYYY-MM-DD HH:MM:SS`), [acknowledgment] a
 * Done's state (`waiting`, `not_on_pump`).
 */
data class Candidate(
    val subject: String,
    val kind: String,
    val title: String,
    val units: String? = null,
    val priority: Int? = null,
    val admitted: Boolean = true,
    val queued: Boolean = true,
    val setAside: Boolean = false,
    val decidedAt: String? = null,
    val acknowledgment: Acknowledgment? = null,
)

data class Acknowledgment(val state: String)

// --- GET /api/diagnose/findings ----------------------------------------------

data class Findings(val rows: List<FindingRow>, val outcomePatterns: List<OutcomePattern> = emptyList())

/** One `findings.rows` entry: a pattern, a habit (`finding:<key>`) or a setting block. */
data class FindingRow(
    val id: String,
    val kind: String,
    val title: String,
    val chips: List<String> = emptyList(),
    val countSentences: List<CountSentence>? = null,
    val parameter: String? = null,
    val span: Span? = null,
    val members: List<SettingMember>? = null,
    /** A pattern served as its one habit: the habit row's `served_as` carries the pattern's count. */
    val servedAs: ServedAs? = null,
)

data class CountSentence(val count: Int, val denominator: Int, val noun: String)

data class ServedAs(val countSentences: List<CountSentence>? = null)

/** A setting row's time block, minutes since midnight. */
data class Span(val startMin: Int, val endMin: Int)

/** One block of a setting row's `members`: the blocks the engine admitted for a move. */
data class SettingMember(val startMin: Int)

/**
 * One `findings.outcome_patterns` entry. [collapse] `collapse_to_member` means the pattern is
 * served as its one habit, [action] (`habit:<key>`); [wide] is the engine's Uncertain verdict.
 */
data class OutcomePattern(
    val key: String,
    val title: String,
    val collapse: String = "remain_pattern",
    val action: String? = null,
    val wide: Boolean = false,
)

// --- GET /api/analyze ---------------------------------------------------------

data class Analyze(val basal: List<BasalSlot> = emptyList(), val icBlocks: List<IcBlock> = emptyList())

/**
 * One `analyze.basal` half-hour slot: [slot] is its index, start minute ÷ 30. [assertsMove] is whether it stages
 * a move to [recommended]; without one, it may still disagree with [current]. [estimate] is null only with a move:
 * recurring lows lower a slot that has too few nights to measure.
 */
data class BasalSlot(
    val slot: Int,
    val current: Double,
    val recommended: Double?,
    val days: Int,
    val assertsMove: Boolean,
    val estimate: Estimate?,
    val nightRoster: List<Night>,
    /** The lows in this half hour, where it has a move. */
    val lows: List<Low> = emptyList(),
)

/**
 * A value in its range. [margin] is how far the range reaches either way, in percent of the value:
 * half its width, unless whoever worked the range out knows better. None when the value is nothing.
 */
data class Estimate(
    val value: Double,
    val lo: Double,
    val hi: Double,
    val margin: Double? = if (value > 0) (hi - lo) / 2 / value * 100 else null,
) {
    fun includes(programmed: Double) = programmed in lo..hi
}

/** One night the slot's estimate counts: `evidence.night_roster`, with glucose as its half hour began and ended. */
data class Night(val date: String, val deliveredRate: Double, val entry: Double? = null, val exit: Double? = null)

/** One low, at its lowest: `evidence.harm.lows`. */
data class Low(val t: String, val bg: Double)

/**
 * One `analyze.ic_blocks` carb-ratio block with an estimate, [assertsMove] as a [BasalSlot]'s. Its runs are `evidence.counted_runs`.
 * [byFactor] is how much of 1 / estimate is the change of glucose divided by the correction factor, and [lowDays] on how many of [windowDays] there was a low after its meals.
 */
data class IcBlock(
    val blockId: Int,
    val startMin: Int,
    val endMin: Int,
    val currentValues: List<Double>,
    val recommended: Double?,
    val assertsMove: Boolean,
    val estimate: Estimate,
    val countedRuns: List<MealRun>,
    val byFactor: Double? = null,
    val lowDays: Int? = null,
    val windowDays: Int? = null,
)

/** One counted meal run, from [t]: its [carbs], glucose before and after, and the [share] of it that is this block's. */
data class MealRun(val trueIc: Double, val t: String? = null, val carbs: Double? = null, val startBg: Double? = null, val outcomeBg: Double? = null, val share: Double = 1.0)

// --- GET /api/diagnose/finding-case-file -------------------------------------

/**
 * A pattern's or habit's case file. [traces] is the trace chart; [summary] is a standalone habit's
 * own count (its `claimed` of `denominator`).
 */
data class CaseFile(val traces: Traces, val summary: CaseSummary? = null)

data class CaseSummary(val claimed: Int, val denominator: Int, val noun: String)

/** `traces`: every episode aligned at [anchor], drawn over [windowMin], the pattern's bins against Typical's. */
data class Traces(
    val anchor: String,
    val windowMin: Pair<Int, Int>,
    val pattern: List<TraceBin>,
    val typical: List<TraceBin>,
)

/** One served 5-minute bin: its median and 25–75 band. */
data class TraceBin(val minute: Int, val median: Double, val p25: Double, val p75: Double)

// --- What a pattern counts ---------------------------------------------------

/** Every one of the [events] in a pattern's count, the newest first, and its [causes], the most frequent first. An event with two causes counts for both. */
data class Behind(val events: List<PatternEvent>, val causes: List<PatternCause>)

/**
 * One time a pattern came up, at [t], by its [causes]' keys. Glucose went from [from] at the chart's start [to] its highest
 * or lowest. [told] is when Day tells of its causes, mostly the same as [t]. [carbs] are a meal's.
 */
data class PatternEvent(val t: LocalDateTime, val told: LocalDateTime, val causes: List<String>, val carbs: Double? = null, val from: Double? = null, val to: Double? = null)

/** One cause, how many of the events have it, and their [line], empty where they are too few. Null for the only cause: the pattern's own line is its. */
data class PatternCause(val key: String, val title: String, val count: Int, val line: List<TraceBin>? = null)

// --- The watched change and the Trial roster ---------------------------------

/**
 * `admission`: which change is active ([activeKind] `trial` or `focus`), and whether the engine
 * accepts End now ([canFinishTrial]). [trials] is the Trial roster.
 */
data class Changes(
    val activeId: String? = null,
    val activeKind: String? = null,
    val canFinishTrial: Boolean = false,
    val trials: List<Trial> = emptyList(),
)

/**
 * One Trial: the setting it changed, [before] → [after], across [block] (minutes since midnight),
 * from [changedAt]. [state] is `maturing` or `complete`; [maturing] its days so far of those it
 * needs. [reassessment] is its before-and-after comparison, null until one is available.
 * [targetMetrics] are the metrics its result reads; [ending] is what its ending saved.
 */
data class Trial(
    val id: String,
    val parameter: String,
    val before: Double?,
    val after: Double?,
    val block: Pair<Int, Int>?,
    val changedAt: String,
    val state: String,
    val maturing: Maturing,
    val reassessment: Comparison? = null,
    val targetMetrics: List<String> = emptyList(),
    val ending: Ending? = null,
)

/** `ending.assessment.outcomes`: each metric's verdict as the ending saved it. */
data class Ending(val outcomes: List<Assessed>)

/** One saved verdict: its metric's key and `assessment.state` (`favorable`, `concerning`, `unclear`). */
data class Assessed(val key: String, val state: String)

data class Maturing(val daysElapsed: Int, val daysRequired: Int)

/** `reassessment`: each metric's before and after ([outcomes]), and each arm's glucose trace. */
data class Comparison(val outcomes: List<OutcomeRow>, val before: ArmTrace, val after: ArmTrace)

/** One `outcomes` row: `tir`, `tbr`, `tar`, `mean` and the rest, in [unit]; after is null until read. */
data class OutcomeRow(val key: String, val unit: String, val before: Double?, val after: Double?)

/** One arm's `views.<arm>.trace`: how many [episodes] (nights) it draws, and its bins by minute from the block's start. */
data class ArmTrace(val episodes: Int, val bins: List<ArmBin>)

data class ArmBin(val t: Int, val median: Double, val p25: Double, val p75: Double)
