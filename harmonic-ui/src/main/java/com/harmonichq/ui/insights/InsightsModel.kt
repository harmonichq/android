package com.harmonichq.ui.insights

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What Insights draws, read from the engine's [InsightsAnswers] as the website's Queue and
 * Changes models read them (`frontend/ui/queue-model.ts`, `changes-model.ts`). Nothing here works
 * out a verdict: which patterns show and their order are the engine's `queued` and
 * `priority`, a setting's blocks are the ones it admitted, and End follows its
 * `can_finish_trial`. The model only picks served fields and prints them.
 */
data class InsightsModel(
    val watched: WatchedChange?,
    /** The patterns and habits, in the engine's order. */
    val patterns: List<PatternSuggestion>,
    val basal: Everyday = Everyday(),
    val carbRatio: Everyday = Everyday(),
    val previous: List<PreviousChange> = emptyList(),
    val snoozed: List<SnoozedSuggestion> = emptyList(),
) {
    companion object {
        fun of(answers: InsightsAnswers) = InsightsModel(
            watched(answers), ranking(answers), basal(answers), carbRatio(answers),
            previous(answers), snoozed(answers),
        )
    }
}

/** What the engine reads from everyday history for a setting: every part of the day it measured or asks to move, and its suggestions, in the day's order. */
data class Everyday(val parts: List<Part> = emptyList(), val suggestions: List<SettingSuggestion> = emptyList()) {
    /** One part of the day, [programmed] to one value: its [estimate], if it has one, from [readings], one for each night or meal. */
    data class Part(val startMin: Int, val endMin: Int, val programmed: Double, val estimate: Estimate?, val readings: List<TuningReading>)
}

/** How long a snooze lasts: the website's Snoozed list dates each one fourteen days after it was made. */
const val SNOOZE_DAYS = 14L

/** A Trial's result, in the glossary's words: the engine's saved verdict on its target metric. */
enum class Result(val word: String) { Better("Better"), Worse("Worse"), Unclear("Unclear") }

/** The engine's assessment states, in the glossary's result words. */
private val Results = mapOf("favorable" to Result.Better, "concerning" to Result.Worse, "unclear" to Result.Unclear)

/** An earlier Trial: its setting and block, old → new, the day it changed, and its saved result if any. */
data class PreviousChange(
    val id: String,
    val title: String,
    val startMin: Int?,
    val endMin: Int?,
    val before: Double,
    val after: Double,
    val units: String,
    val decimals: Int,
    val date: LocalDate,
    val result: Result?,
)

/** A snoozed suggestion, as its row reads, until [until]. */
data class SnoozedSuggestion(val suggestion: Suggestion, val until: LocalDate)

/** Which way glucose went wrong in a pattern: its findings row's `highs` or `lows` chip. */
enum class Tone { High, Low }

sealed interface Suggestion {
    val subject: String
    val title: String
}

/**
 * A pattern, or a standalone habit drawn as one: its served count of its denominator, its
 * level against Typical's, and the trace chart. Each is null when the engine serves none.
 */
data class PatternSuggestion(
    override val subject: String,
    override val title: String,
    val tone: Tone,
    val count: CountSentence?,
    val impact: Impact?,
    val traces: Traces?,
) : Suggestion

/**
 * The pattern's Peak (highs) or Nadir (lows): the highest or lowest of its served median from
 * the start on, and Typical's, each a glucose level (the coordinator's 2026-12-16 entry).
 */
data class Impact(val peak: Boolean, val own: Double, val typical: Double) {
    val label get() = if (peak) "Peak" else "Nadir"
    /** Own against Typical, as printed: whole mg/dL, the arrow carrying the sign. */
    val change get() = Change.of(typical, own, decimals = 0, good = if (peak) Good.Down else Good.Up)
}

/**
 * A setting suggestion on its block: the programmed value → the suggestion, the estimate in its
 * range (the engine's, or what tuning rounds measured; none when it rests on lows alone), and the readings
 * behind it, by source. [subject] holds the hours it starts at, the programmed value and which way, so another change is another suggestion.
 *
 * [engine] is the engine's own subject, for the one suggestion of a setting: a Snooze or a Done there is of all that the
 * setting's card asks for. It is null for one of several, and for the rounds': what he says of those the phone keeps.
 */
data class SettingSuggestion(
    override val subject: String,
    override val title: String,
    val startMin: Int,
    val endMin: Int,
    val current: Double,
    val suggested: Double,
    val estimate: Estimate?,
    val units: String,
    val decimals: Int,
    val sources: List<Source>,
    val engine: String? = null,
) : Suggestion

/**
 * The Trial being watched: its setting and block, [before] → [after], its days so far of those
 * it needs, and its comparison when the engine serves one. [canEnd] is the engine's.
 */
data class WatchedChange(
    val trialId: String,
    val title: String,
    val startMin: Int?,
    val endMin: Int?,
    val before: Double,
    val after: Double,
    val units: String,
    val decimals: Int,
    val daysElapsed: Int,
    val daysRequired: Int,
    val canEnd: Boolean,
    val comparison: Comparison?,
    val rows: List<MetricRow>,
)

/** One metric's before → after, printed to [decimals] in [unit], with its change. */
data class MetricRow(val name: String, val before: Double, val after: Double?, val unit: String, val decimals: Int, val change: Change?)

/** Which way a metric moves when it gets better: the website's `direction.ts` table. */
enum class Good { Up, Down }

/**
 * After against before, as printed: the amount, always positive, its arrow, and whether that
 * way is the better one for its metric. Neither arrow nor colour when it prints as zero.
 */
data class Change(val up: Boolean?, val favorable: Boolean?, val amount: Double, val decimals: Int) {
    companion object {
        fun of(before: Double, after: Double, decimals: Int, good: Good): Change {
            val amount = abs(after - before)
            if (format(amount, decimals) == format(0.0, decimals)) return Change(null, null, amount, decimals)
            val up = after > before
            return Change(up, up == (good == Good.Up), amount, decimals)
        }
    }
}

// --- Reading the answers ------------------------------------------------------

/** The units and decimals each profile setting prints in, as the pump profile prints it. */
private val SettingFormats = mapOf("basal_rate" to ("U/h" to 2), "carb_ratio" to ("g/U" to 1))

/** Each setting's glossary name, as Changes names a Trial. */
private val SettingNames = mapOf("basal_rate" to "Basal", "carb_ratio" to "I:C")

/**
 * The patterns and habits in the engine's order: the candidates it queued, by priority, highest
 * first, an exact tie broken by subject as the engine breaks it. One the screen cannot draw is
 * left out, never fatal.
 */
private fun ranking(a: InsightsAnswers): List<PatternSuggestion> =
    a.guidance.candidates
        .filter { it.queued }
        .sortedWith(compareByDescending<Candidate> { it.priority ?: 0 }.thenBy { it.subject })
        .flatMap { suggestions(a, it) }.filterIsInstance<PatternSuggestion>()

private fun basal(a: InsightsAnswers) = Everyday(
    a.analyze.basal.map { s -> Everyday.Part(s.slot * 30, s.slot * 30 + 30, s.current, s.estimate, nights(s)) },
    suggested(a, "setting:basal_rate"),
)

private fun carbRatio(a: InsightsAnswers) = Everyday(
    a.analyze.icBlocks.map { b -> Everyday.Part(b.startMin, b.endMin, b.currentValues.first(), b.estimate, meals(b)) },
    suggested(a, "setting:carb_ratio"),
)

/** A half hour's nights, each at when it began. */
private fun nights(s: BasalSlot) = s.nightRoster.map {
    TuningReading(LocalDate.parse(it.date).atStartOfDay().plusMinutes(s.slot * 30L), it.deliveredRate, from = it.entry, to = it.exit)
}

private fun meals(b: IcBlock) = b.countedRuns.map { TuningReading(it.t?.let(LocalDateTime::parse), it.trueIc, it.carbs, it.startBg, it.outcomeBg) }

/** The suggestions the engine queued for a setting: a range excludes the programmed value, or it is a lower basal for recurring lows where nothing was measured. */
private fun suggested(a: InsightsAnswers, subject: String): List<SettingSuggestion> =
    a.guidance.candidates.firstOrNull { it.subject == subject && it.queued }?.let { suggestions(a, it) }.orEmpty().filterIsInstance<SettingSuggestion>()

/** What a candidate suggests: a pattern or habit one thing, a setting one for each block of the day that asks for a move. */
private fun suggestions(a: InsightsAnswers, c: Candidate): List<Suggestion> = when {
    c.kind == "pattern" -> listOfNotNull(pattern(a, c))
    c.kind == "habit" -> listOfNotNull(habit(a, c))
    c.subject == "setting:basal_rate" -> basal(a, c)
    c.subject == "setting:carb_ratio" -> carbRatio(a, c)
    // The engine reads everyday history, which never gives a correction factor to advise: only a tuning
    // round may (docs/adr/adr-228-measured-correction-factor.md). A kind the app does not know is not drawn.
    else -> emptyList()
}.let { all -> if (all.size == 1 || c.setAside) all.map { (it as? SettingSuggestion)?.copy(engine = c.subject) ?: it } else all }

private fun toneOf(row: FindingRow) = if ("highs" in row.chips) Tone.High else Tone.Low

/** A pattern, read through its own findings row or, when it collapses to its one habit, that row's `served_as`. */
private fun pattern(a: InsightsAnswers, c: Candidate): PatternSuggestion? {
    val key = c.subject.substringAfter(':')
    val outcome = a.findings.outcomePatterns.firstOrNull { it.key == key }
    val member = outcome?.action?.takeIf { outcome.collapse == "collapse_to_member" }?.let { "finding:${it.substringAfter(':')}" }
    val row = a.findings.rows.firstOrNull { it.id == (member ?: "pattern:$key") } ?: return null
    val sentences = if (member != null) row.servedAs?.countSentences else row.countSentences
    val tone = toneOf(row)
    val traces = a.cases[key]?.traces
    return PatternSuggestion(c.subject, outcome?.title ?: row.title, tone, sentences?.firstOrNull(), traces?.let { impact(it, tone) }, traces)
}

/** A standalone habit: its case file's own count, drawn as a pattern is. */
private fun habit(a: InsightsAnswers, c: Candidate): PatternSuggestion? {
    val key = c.subject.substringAfter(':')
    val case = a.cases[key] ?: return null
    val summary = case.summary ?: return null
    val row = a.findings.rows.firstOrNull { it.id == "finding:$key" } ?: return null
    return PatternSuggestion(c.subject, c.title, toneOf(row), CountSentence(summary.claimed, summary.denominator, summary.noun), null, case.traces)
}

/** Each cohort's served median at its highest (highs) or lowest (lows) bin from the start on. */
private fun impact(t: Traces, tone: Tone): Impact? {
    val peak = tone == Tone.High
    fun extreme(bins: List<TraceBin>) = bins.filter { it.minute >= 0 }.map { it.median }.let { if (peak) it.maxOrNull() else it.minOrNull() }
    val own = extreme(t.pattern) ?: return null
    val typical = extreme(t.typical) ?: return null
    return Impact(peak, own, typical)
}

/**
 * One for each run of an admitted block of basal that has one programmed rate and one suggested, as printed: a block can cover
 * several of either. Its evidence is that of its first slot that was measured, or its lows where none was.
 */
private fun basal(a: InsightsAnswers, c: Candidate): List<SettingSuggestion> {
    val rows = a.findings.rows.filter { it.kind == "setting" && it.parameter == "basal_rate" && !it.members.isNullOrEmpty() }
    val (units, decimals) = SettingFormats.getValue("basal_rate")
    val runs = rows.mapNotNull { it.span }.sortedBy { it.startMin }.flatMap { span ->
        val slots = a.analyze.basal.filter { it.assertsMove && it.recommended != null && it.slot * 30 in span.startMin until span.endMin }.sortedBy { it.slot }
        slots.fold(emptyList<List<BasalSlot>>()) { runs, s ->
            val last = runs.lastOrNull()?.last()
            val same = last != null && last.slot + 1 == s.slot && last.current == s.current && format(last.recommended!!, decimals) == format(s.recommended!!, decimals)
            if (same) runs.dropLast(1) + listOf(runs.last() + s) else runs + listOf(listOf(s))
        }
    }
    return runs.map { run ->
        val slot = run.firstOrNull { it.estimate != null } ?: run.first()
        val (start, end) = run.first().slot * 30 to run.last().slot * 30 + 30
        val to = slot.recommended!!
        // Only lows to go by: the nights that had one, each at its lowest.
        val lows = run.flatMap { it.lows }.map { TuningReading(LocalDateTime.parse(it.t), it.bg) }.groupBy { it.at!!.toLocalDate() }.values.map { night -> night.minBy { it.value } }
        SettingSuggestion(
            change(c, start, slot.current, to), c.title, start, end, slot.current, to, slot.estimate, c.units ?: units, decimals,
            listOf(if (slot.estimate != null) Source(EVERYDAY_NIGHTS, nights(slot), format(slot.estimate.value, decimals)) else Source("Lows", lows, null, "mg/dL", 0)),
        )
    }
}

/** One for each carb-ratio block the engine stages a move for. */
private fun carbRatio(a: InsightsAnswers, c: Candidate): List<SettingSuggestion> {
    val units = c.units ?: return emptyList()
    val (_, decimals) = SettingFormats.getValue("carb_ratio")
    return a.analyze.icBlocks.filter { it.assertsMove }.sortedBy { it.startMin }.mapNotNull { block ->
        val from = block.currentValues.first()
        val to = block.recommended ?: return@mapNotNull null
        SettingSuggestion(
            change(c, block.startMin, from, to), SettingNames.getValue("carb_ratio"), block.startMin, block.endMin, from, to, block.estimate, units, decimals,
            listOf(Source(EVERYDAY_MEALS, meals(block), format(block.estimate.value, decimals))),
        )
    }
}

/** What the phone keeps his answer by. The value suggested moves a little from day to day, so it is only which way. */
private fun change(c: Candidate, startMin: Int, from: Double, to: Double) = "${c.subject}:$startMin:$from ${if (to > from) "raise" else "lower"}"

/** The active Trial, when the engine's admission names one. A Focus has no card on the phone. */
private fun watched(a: InsightsAnswers): WatchedChange? {
    val ch = a.changes
    if (ch.activeKind != "trial") return null
    val t = ch.trials.firstOrNull { it.id == ch.activeId } ?: return null
    val (units, decimals) = SettingFormats[t.parameter] ?: return null
    val before = t.before ?: return null
    val after = t.after ?: return null
    return WatchedChange(
        trialId = t.id,
        title = SettingNames.getValue(t.parameter),
        startMin = t.block?.first,
        endMin = t.block?.second,
        before = before,
        after = after,
        units = units,
        decimals = decimals,
        // A matured Trial has every day it needs, however long it has run since.
        daysElapsed = if (t.state == "maturing") t.maturing.daysElapsed else t.maturing.daysRequired,
        daysRequired = t.maturing.daysRequired,
        canEnd = ch.canFinishTrial,
        comparison = t.reassessment,
        rows = t.reassessment?.let(::metricRows).orEmpty(),
    )
}

/** Every Trial but the active one, newest first; one the app cannot name or print is left out. */
private fun previous(a: InsightsAnswers): List<PreviousChange> =
    a.changes.trials.filter { it.id != a.changes.activeId }.mapNotNull { t ->
        val (units, decimals) = SettingFormats[t.parameter] ?: return@mapNotNull null
        val saved = t.ending?.outcomes?.firstOrNull { it.key in t.targetMetrics }
        PreviousChange(
            t.id, SettingNames.getValue(t.parameter), t.block?.first, t.block?.second,
            t.before ?: return@mapNotNull null, t.after ?: return@mapNotNull null, units, decimals,
            served(t.changedAt).toLocalDate(), saved?.let { Results[it.state] },
        )
    }.sortedByDescending { it.date }

/** Each snoozed candidate as its row reads, until fourteen days after the engine's served decision time. */
private fun snoozed(a: InsightsAnswers): List<SnoozedSuggestion> =
    a.guidance.candidates.filter { it.setAside }.flatMap { c ->
        val at = c.decidedAt ?: return@flatMap emptyList()
        suggestions(a, c).map { SnoozedSuggestion(it, served(at).toLocalDate().plusDays(SNOOZE_DAYS)) }
    }

/** A served time, `YYYY-MM-DD HH:MM:SS`. */
private fun served(at: String) = LocalDateTime.parse(at, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

/** In range, Below 70, Above 180 and Mean, each as the engine serves it; GMI and the reading count are left out (u2-open). */
private val Metrics = listOf(
    Triple("tir", "In range", Good.Up),
    Triple("tbr", "Below 70", Good.Down),
    Triple("tar", "Above 180", Good.Down),
    Triple("mean", "Mean", Good.Down),
)

private fun metricRows(c: Comparison): List<MetricRow> = Metrics.mapNotNull { (key, name, good) ->
    val row = c.outcomes.firstOrNull { it.key == key } ?: return@mapNotNull null
    val before = row.before ?: return@mapNotNull null
    // Glucose in whole mg/dL; the shares to one decimal.
    val decimals = if (row.unit == "mg/dL") 0 else 1
    MetricRow(name, before, row.after, row.unit, decimals, row.after?.let { Change.of(before, it, decimals, good) })
}

// --- Printing -----------------------------------------------------------------

/** A number to [decimals] places, half away from zero, as the website prints it. */
fun format(value: Double, decimals: Int): String =
    if (decimals == 0) value.roundToInt().toString() else java.math.BigDecimal(value).setScale(decimals, java.math.RoundingMode.HALF_UP).toPlainString()

/** A time block on the clock: "2 to 5 AM", "4 to 7:30 AM", "10 AM to 2 PM". */
fun block(startMin: Int, endMin: Int): String {
    val (s, sHalf) = clock(startMin)
    val (e, eHalf) = clock(endMin)
    return if (sHalf == eHalf) "$s to $e $eHalf" else "$s $sHalf to $e $eHalf"
}

/** A minute of the day as "7:30" with its "AM" or "PM", the hour alone on the hour. */
fun clock(minute: Int): Pair<String, String> {
    val m = ((minute % 1440) + 1440) % 1440
    val h = m / 60
    val hour = if (h % 12 == 0) 12 else h % 12
    val time = if (m % 60 == 0) "$hour" else "$hour:${(m % 60).toString().padStart(2, '0')}"
    return time to if (h < 12) "AM" else "PM"
}

/** A minute of the day alone: "4 AM", "2:14 AM". */
fun time(minute: Int): String = clock(minute).let { (time, half) -> "$time $half" }

/** A date as Insights prints it: "Oct 14". */
fun day(date: LocalDate): String = date.format(DateTimeFormatter.ofPattern("MMM d", Locale.US))
