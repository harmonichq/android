package com.harmonichq.ui.insights

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.ui.pump.ProfileSegment
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.exp

/** An engine for tests: it serves what it is told and records every write the screens make. */
class FakeInsights(answers: InsightsAnswers? = Made.patternFirst) : InsightsLink {
    override var answers by mutableStateOf(answers)
    override var updating by mutableStateOf(false)
    var refreshes = 0
    val writes = mutableListOf<String>()

    /** Whether the history can be written. */
    var saves = true
    override var unsaved by mutableStateOf(emptyMap<String, InsightsLink.Unsaved>())

    /** A write takes a while: it shows in [answers] until [settle] ends it, as in the app. */
    var slow = false
    override var isSaving by mutableStateOf(false)
    private val saving = mutableListOf<() -> Unit>()

    fun settle() {
        saving.reversed().forEach { it() }
        saving.clear()
        isSaving = false
    }

    override fun refresh() { refreshes++; unsaved = emptyMap() }
    /** The engine's clock, for the decision time a snooze records. */
    var now = "2026-12-17 09:00:00"

    override fun snooze(subject: String) = write("snooze", subject) { it.copy(setAside = true, queued = false, decidedAt = now) }
    override fun restore(subject: String) = write("restore", subject) { it.copy(setAside = false, queued = true, decidedAt = null) }
    override fun done(subject: String) = write("done", subject) { it }
    override fun endTrial(trialId: String) = write("end", trialId) { it }

    /** Shows a write at once, as the engine will leave its candidate; one that is not saved is taken back. */
    private fun write(what: String, subject: String, change: (Candidate) -> Candidate) {
        writes += "$what $subject"
        unsaved = unsaved - subject
        val was = answers
        if (saves || slow) answers = was?.copy(guidance = Guidance(was.guidance.candidates.map { if (it.subject == subject) change(it) else it }))
        saving += {
            if (!saves) {
                answers = was
                unsaved = unsaved + (subject to InsightsLink.Unsaved())
            }
        }
        if (slow) isSaving = true else settle()
    }
}

/** The rounds' side of Tuning for tests: it serves what it is told and records every write. */
class FakeTuning(state: TuningState = Made.rounds()) : TuningLink {
    override var state by mutableStateOf(state)
    val writes = mutableListOf<String>()

    override fun snooze(subject: String) {
        writes += "snooze $subject"
        state = state.copy(snoozes = state.snoozes + (subject to LocalDate.of(2026, 12, 31)))
    }

    override fun restore(subject: String) {
        writes += "restore $subject"
        state = state.copy(snoozes = state.snoozes - subject)
    }

    override fun done(subject: String) {
        writes += "done $subject"
        state = state.copy(done = state.done + subject)
    }

    override fun fastCarbs(grams: Int) {
        writes += "fast carbs $grams"
        state = state.copy(fastCarbs = grams)
    }

    override fun ratioCarbs(grams: Int) {
        writes += "ratio carbs $grams"
        state = state.copy(ratioCarbs = grams)
    }
}

/**
 * Made-up answers in the engine's shapes, as the design pictures draw them (`mockups/now.py`,
 * u1-queue and u2-open). Every number is made up.
 */
object Made {
    private fun bump(m: Int, centre: Double, width: Double) = exp(-((m - centre) / width).let { it * it })

    /** 5-minute bins over [window], a median curve with a band [spread] each side. */
    private fun bins(window: IntRange, spread: Double, median: (Int) -> Double) =
        window.step(5).map { m -> median(m).let { TraceBin(m, it, it - spread, it + spread) } }

    private val mealWindow = -30..240

    /** Highs after meals: Peak 231 against Typical's 160. */
    private val highsAfterMeals = CaseFile(
        Traces(
            anchor = "bolus",
            windowMin = -30 to 240,
            pattern = bins(mealWindow, 24.0) { 141 + 90 * bump(it, 95.0, 68.0) + 14 * bump(it, 220.0, 60.0) },
            typical = bins(mealWindow, 22.0) { 124 + 36 * bump(it, 125.0, 75.0) },
        ),
    )

    /** Highs after treating lows: Peak 83 over Typical's. */
    private val highsAfterTreatingLows = CaseFile(
        Traces(
            anchor = "nadir",
            windowMin = -30 to 180,
            pattern = bins(-30..180, 26.0) { 64 + 183 * bump(it, 95.0, 55.0) },
            typical = bins(-30..180, 22.0) { 64 + 100 * bump(it, 100.0, 60.0) },
        ),
    )

    /** Lows after meals: Nadir 68 under Typical's. */
    private val lowsAfterMeals = CaseFile(
        Traces(
            anchor = "bolus",
            windowMin = -30 to 240,
            pattern = bins(mealWindow, 18.0) { 150 - 88 * bump(it, 170.0, 50.0) },
            typical = bins(mealWindow, 20.0) { 150 - 20 * bump(it, 170.0, 60.0) },
        ),
    )

    // --- What is behind them, as `mockups/patterns.py` has it ---

    private const val UNDER = "carb_undercount"
    private const val LATE = "late_bolus"
    private val titles = mapOf(
        UNDER to "Carb undercount", LATE to "Late bolus", "meal_over_delivery" to "Meal over-delivery", "over_treated_low" to "Over-treated low",
        "correction_stacking" to "Correction stacking", "correction_on_iob" to "Correction on active insulin", "missed_meal" to "Missed / unannounced meal",
    )

    private fun event(day: Int, time: String, causes: String, from: Int?, to: Int, carbs: Int? = null, month: Int = 5) =
        LocalDateTime.parse("2025-%02d-%02dT%s:00".format(month, day, time)).let { PatternEvent(it, it, causes.split(" "), carbs?.toDouble(), from?.toDouble(), to.toDouble()) }

    /** [events], newest first, with each cause counted in them. */
    private fun behind(events: List<PatternEvent>, lines: Map<String, List<TraceBin>> = emptyMap()) = Behind(
        events,
        events.flatMap { it.causes }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second }.let { all -> all.map { (key, count) -> PatternCause(key, titles.getValue(key), count, if (all.size > 1) lines[key].orEmpty() else null) } },
    )

    /** 43 meals: 31 undercounted and 19 bolused late, 7 of them both. */
    private val mealsBehind = (
        listOf(
            event(25, "13:12", "$UNDER $LATE", 96, 222, 45), event(24, "19:18", UNDER, 131, 274, 64), event(24, "08:05", LATE, 164, 212, 30),
            event(22, "08:14", "$UNDER $LATE", 142, 268, 38), event(21, "18:50", UNDER, 118, 252, 71), event(20, "13:10", LATE, 158, 221, 45),
            event(19, "19:31", "$UNDER $LATE", 166, 291, 58), event(18, "09:22", LATE, 172, 208, 26), event(17, "12:15", LATE, 160, 219, 40),
        ) + (0 until 34).map { i -> event(16 - i / 3, listOf("19:05", "12:40", "08:10")[i % 3], if (i < 4) "$UNDER $LATE" else if (i < 12) LATE else UNDER, 120 + i, 205 + i * 2, 30 + i) }
        ).let { behind(it, mapOf(UNDER to bins(mealWindow, 24.0) { 134 + 104 * bump(it, 95.0, 68.0) }, LATE to bins(mealWindow, 20.0) { 164 + 54 * bump(it, 70.0, 60.0) })) }

    private val lowsTreated = behind((0 until 8).map { event(24 - it * 2, "02:%02d".format(10 + it), "over_treated_low", 62 - it, 214 + it * 5) })
    private val mealsLow = behind((0 until 6).map { event(23 - it * 3, "14:%02d".format(20 + it), "meal_over_delivery", 118 + it, 63 + it * 2, 48 + it) })

    private fun pattern(key: String, title: String, chip: String, count: Int, of: Int, noun: String) =
        FindingRow("pattern:$key", "pattern", title, chips = listOf(chip, noun), countSentences = listOf(CountSentence(count, of, noun)))

    private fun candidate(subject: String, kind: String, title: String, priority: Int, queued: Boolean = true, units: String? = null) =
        Candidate(subject, kind, title, units = units, priority = priority, queued = queued, admitted = queued)

    /** A half hour of so many nights in November, each delivering its rate. */
    private fun nights(rates: List<Double>) = rates.mapIndexed { i, rate -> Night("2026-11-%02d".format(i + 1), rate, 118.0 + i % 9, 109.0 + i % 13) }

    /** Meals from 1 November on, two a day, each finding its ratio. */
    private fun meals(ratios: List<Double>) = ratios.mapIndexed { i, ratio ->
        MealRun(ratio, "2026-11-%02d %s".format(1 + i / 2, if (i % 2 == 0) "08:15:00" else "18:40:00").replace(' ', 'T'), 30.0 + i % 5 * 9, 112.0 + i % 7, 126.0 + i % 11)
    }

    /** Basal 4 to 7:30 AM, 1.80 → 1.44 U/h: an estimate of 0.96 in 0.79 to 1.51 from 25 nights. */
    private val basalSlot = BasalSlot(
        slot = 8,
        current = 1.8,
        recommended = 1.44,
        days = 25,
        assertsMove = true,
        estimate = Estimate(0.9635, 0.7875, 1.514),
        nightRoster = listOf(.12, .2, .2, .31, .45, .58, .7, .82, .9, .96, .96, 1.0, 1.3, 1.36, 1.42, 1.5, 1.62, 1.7, 1.78, 1.86, 1.95, 2.05, 2.05, 2.12, 2.3)
            .let(::nights),
    )

    /** The other half hours of the night, as the engine serves them: each agrees with the pump, and asks for no move. */
    private val agreeing = List(12) { slot ->
        BasalSlot(slot, 1.8, 1.8, 30, assertsMove = false, Estimate(1.76, 1.62, 1.9), nights(List(30) { 1.5 + it * 0.02 }))
    }

    /** A night of which 4 AM on asks for [move]. */
    private fun night(move: BasalSlot) = agreeing.take(8) + (8..14).map { move.copy(slot = it) }

    /** Carb ratio rounds in December at 2:40 PM, a day apart: 20 g each, from 118 to 131. */
    fun ratioTests(vararg ratios: Double) = ratios.mapIndexed { i, ratio -> TuningReading(LocalDateTime.of(2026, 12, 3 + i, 14, 40), ratio, 20.0, 118.0, 131.0) }

    /** One carb ratio all day, from 34 meals: 9.6 in 8.6 to 10.6, which holds the programmed 10.0. */
    private val ratioAgrees = IcBlock(0, 0, 1440, listOf(10.0), 10.0, assertsMove = false, Estimate(9.6, 8.6, 10.6), meals(List(34) { 7.9 + it * 0.1 }), byFactor = 0.01)

    private fun answers(basalFirst: Boolean, highsAfterMealsCount: Pair<Int, Int>, watched: Boolean) = InsightsAnswers(
        guidance = Guidance(
            listOf(
                candidate("setting:basal_rate", "setting", "Basal", priority = 97, queued = basalFirst, units = "U/h"),
                // Not admitted: the engine queues no carb ratio move.
                candidate("setting:carb_ratio", "setting", "Carb ratio", priority = 0, queued = false, units = "g/U"),
                candidate("pattern:highs_after_meals", "pattern", "Highs after meals", priority = 91),
                candidate("pattern:highs_after_treating_lows", "pattern", "Highs after treating lows", priority = 30),
                candidate("pattern:lows_after_meals", "pattern", "Lows after meals", priority = 9),
                candidate("pattern:lows_after_correcting_highs", "pattern", "Lows after correcting highs", priority = 5),
            ),
        ),
        findings = Findings(
            rows = listOf(
                pattern("highs_after_meals", "Highs after meals", "highs", highsAfterMealsCount.first, highsAfterMealsCount.second, "meals"),
                pattern("highs_after_treating_lows", "Highs after treating lows", "highs", 8, 25, "lows"),
                pattern("lows_after_meals", "Lows after meals", "lows", 6, 137, "meals"),
                pattern("lows_after_correcting_highs", "Lows after correcting highs", "lows", 2, 25, "lows"),
                FindingRow("basal:240-450", "setting", "Basal", chips = listOf("lows"), parameter = "basal_rate", span = Span(240, 450), members = listOf(SettingMember(240), SettingMember(270))),
            ),
            outcomePatterns = listOf(
                OutcomePattern("highs_after_meals", "Highs after meals"),
                OutcomePattern("highs_after_treating_lows", "Highs after treating lows"),
                OutcomePattern("lows_after_meals", "Lows after meals"),
                OutcomePattern("lows_after_correcting_highs", "Lows after correcting highs"),
            ),
        ),
        analyze = Analyze(basal = night(basalSlot), icBlocks = listOf(ratioAgrees)),
        // Lows after correcting highs has no case file, so its row prints no Nadir.
        cases = mapOf(
            "highs_after_meals" to highsAfterMeals,
            "highs_after_treating_lows" to highsAfterTreatingLows,
            "lows_after_meals" to lowsAfterMeals,
        ),
        changes = if (watched) watching else Changes(),
        behind = mapOf("highs_after_meals" to mealsBehind, "highs_after_treating_lows" to lowsTreated, "lows_after_meals" to mealsLow),
    )

    private val beforeNights = listOf(142, 138, 134, 128, 122, 118, 114, 108, 102, 96, 92, 88, 86)
    private val afterNights = listOf(114, 116, 113, 114, 116, 119, 117, 122, 132, 128, 126, 125, 130)
    private fun arm(episodes: Int, medians: List<Int>) =
        ArmTrace(episodes, medians.mapIndexed { i, g -> ArmBin(i * 15, g.toDouble(), g - 20.0, g + 20.0) })

    /** Basal 2 to 5 AM, 1.80 → 1.00 U/h, day 6 of 14: 55 nights before, 5 after. */
    private val trial = Trial(
        id = "basal_rate-02-00-20261111000000",
        parameter = "basal_rate",
        before = 1.8,
        after = 1.0,
        block = 120 to 300,
        changedAt = "2026-11-11 00:00:00",
        state = "maturing",
        maturing = Maturing(daysElapsed = 6, daysRequired = 14),
        reassessment = Comparison(
            outcomes = listOf(
                OutcomeRow("tir", "%", 91.6, 98.3),
                OutcomeRow("tbr", "%", 5.8, 1.7),
                OutcomeRow("tar", "%", 2.6, 0.0),
                OutcomeRow("mean", "mg/dL", 114.6, 122.6),
                OutcomeRow("gmi", "%", 6.1, 6.2),
            ),
            before = arm(55, beforeNights),
            after = arm(5, afterNights),
        ),
    )

    /** The engine's admission while the Trial matures: active, and End not yet accepted. */
    private val watching = Changes(activeId = trial.id, activeKind = "trial", canFinishTrial = false, trials = listOf(trial))

    /** u1-queue: the watched change, then Highs after meals open first. */
    val patternFirst = answers(basalFirst = false, highsAfterMealsCount = 43 to 137, watched = true)

    /** Highs after meals on two meals: the engine gives a Pattern line only from three. */
    val tooFewForALine = answers(basalFirst = false, highsAfterMealsCount = 2 to 9, watched = true)
        .let { a -> a.copy(cases = a.cases.mapValues { (_, c) -> c.copy(traces = c.traces.copy(pattern = emptyList())) }, behind = mapOf("highs_after_meals" to behind(listOf(event(16, "19:02", UNDER, 132, 263, 60), event(6, "12:31", UNDER, 119, 214, 48))))) }

    /** Lows after correcting highs on seven lows, one with both causes. */
    val correctionsFirst = patternFirst.let { a ->
        val (stacked, active) = "correction_stacking" to "correction_on_iob"
        fun line(depth: Double) = bins(0..240, 18.0) { 214 - depth * (1 - exp(-(it / 95.0).let { t -> t * t })) }
        a.copy(
            guidance = Guidance(a.guidance.candidates.filter { it.subject == "pattern:lows_after_correcting_highs" }),
            findings = a.findings.copy(rows = listOf(pattern("lows_after_correcting_highs", "Lows after correcting highs", "lows", 7, 25, "lows"))),
            cases = mapOf("lows_after_correcting_highs" to CaseFile(Traces("correction", 0 to 240, line(150.0), line(96.0)))),
            behind = mapOf(
                "lows_after_correcting_highs" to behind(
                    listOf(
                        event(23, "03:36", stacked, 224, 58), event(19, "23:48", active, 206, 66), event(14, "16:20", "$stacked $active", 238, 61), event(9, "02:05", stacked, 211, 54),
                        event(4, "17:52", active, 197, 68), event(2, "01:27", stacked, 219, 63), event(28, "22:40", stacked, 202, 67, month = 4),
                    ),
                    mapOf(stacked to line(154.0), active to line(148.0)),
                ),
            ),
        )
    }

    /** Missed meals, the one habit that is listed by itself: four highs, which Day tells of where they are highest. */
    val missedMeal = patternFirst.copy(
        guidance = Guidance(listOf(candidate("habit:missed_meal", "habit", "Missed / unannounced meal", 40))),
        findings = Findings(listOf(FindingRow("finding:missed_meal", "habit", "Missed / unannounced meal", chips = listOf("highs"))), emptyList()),
        cases = mapOf(
            "missed_meal" to CaseFile(
                Traces("meal", -60 to 300, bins(-60..300, 16.0) { 126 + 134 * bump(it, 40.0, 80.0) }, bins(-60..300, 22.0) { 124 + 36 * bump(it, 125.0, 75.0) }),
                CaseSummary(4, 19, "highs"),
            ),
        ),
        behind = mapOf(
            "missed_meal" to behind(listOf(event(23, "15:20", "missed_meal", 252, 281), event(15, "21:45", "missed_meal", 251, 257), event(11, "16:05", "missed_meal", 250, 266), event(2, "20:30", "missed_meal", 250, 254)))
                .let { b -> b.copy(events = b.events.map { it.copy(told = it.t.plusMinutes(35)) }) },
        ),
    )

    /** u2-open, left: the basal suggestion open first, nothing watched. */
    val settingFirst = answers(basalFirst = true, highsAfterMealsCount = 41 to 136, watched = false)

    /** Earlier Trials: one the engine judged better, one unclear, one worse. */
    private val previousTrials = listOf(
        Triple(Triple("basal_rate-00-00-20261014000000", 0 to 120, 0.95 to 0.85), "2026-10-14 00:00:00", "favorable"),
        Triple(Triple("carb_ratio-11-00-20260920000000", 660 to 840, 9.0 to 8.0), "2026-09-20 00:00:00", "unclear"),
        Triple(Triple("basal_rate-05-00-20260902000000", 300 to 480, 1.25 to 1.4), "2026-09-02 00:00:00", "concerning"),
    ).map { (t, at, verdict) ->
        val (id, block, values) = t
        Trial(
            id = id, parameter = id.substringBefore('-'), before = values.first, after = values.second, block = block,
            changedAt = at, state = "complete", maturing = Maturing(14, 14),
            targetMetrics = listOf("tbr"), ending = Ending(listOf(Assessed("tbr", verdict))),
        )
    }

    /**
     * u3-more: the watched change and three earlier ones, and Lows after meals snoozed on
     * 17 Dec, so until 31 Dec.
     */
    val withLists = patternFirst.copy(
        guidance = Guidance(patternFirst.guidance.candidates.map {
            if (it.subject == "pattern:lows_after_meals") it.copy(queued = false, setAside = true, decidedAt = "2026-12-17 08:40:00") else it
        }),
        changes = watching.copy(trials = listOf(trial) + previousTrials),
    )

    /** The Trial has every day it needs, and the engine accepts End. */
    val matured = patternFirst.copy(
        changes = watching.copy(canFinishTrial = true, trials = listOf(trial.copy(state = "complete", maturing = Maturing(16, 14)))),
    )

    /** The same answers with a daytime basal suggestion, 2 to 5 PM, in place of the night's. */
    val daytimeBasal = settingFirst.copy(
        findings = settingFirst.findings.copy(rows = settingFirst.findings.rows.map { if (it.kind == "setting") it.copy(span = Span(840, 1020)) else it }),
        analyze = Analyze(basal = agreeing + (28..33).map { basalSlot.copy(slot = it) }, icBlocks = listOf(ratioAgrees)),
    )

    private fun InsightsAnswers.queued(subject: String, queued: Boolean) =
        copy(guidance = Guidance(guidance.candidates.map { if (it.subject == subject) it.copy(queued = queued, admitted = queued) else it }))

    /** Every estimate agrees with the pump, so the engine queues no setting and finds none to list. */
    val allAgrees = settingFirst.queued("setting:basal_rate", false).copy(
        findings = settingFirst.findings.copy(rows = settingFirst.findings.rows.filter { it.kind != "setting" }),
        analyze = Analyze(basal = agreeing, icBlocks = listOf(ratioAgrees)),
    )

    private val noNights = basalSlot.copy(days = 0, estimate = null, nightRoster = emptyList())

    /** Lows recur from 4 AM, where there are no clean nights: the engine queues its one full step down, with no estimate, on the lows of two nights. */
    val lowerForLows = settingFirst.copy(
        analyze = settingFirst.analyze.copy(
            basal = night(noNights).map { if (it.slot == 9) it.copy(lows = listOf(Low("2026-11-04T04:35:00", 61.0), Low("2026-11-09T04:40:00", 58.0), Low("2026-11-09T04:50:00", 52.0))) else it },
        ),
    )

    /** That one marked Done or snoozed: the half hours still ask for the move. */
    val lowerForLowsAnswered = lowerForLows.queued("setting:basal_rate", false)

    /** The same run, whose nights begin at 4:30. */
    val lowerPartMeasured = settingFirst.copy(analyze = settingFirst.analyze.copy(basal = night(basalSlot).map { if (it.slot == 8) noNights else it }))

    /** No clean nights at all, and nothing else measured. */
    val onlyLows = settingFirst.copy(analyze = Analyze(basal = List(7) { noNights.copy(slot = 8 + it) }))

    /** Half an hour in which every night delivered nothing: its estimate is 0. */
    val oneHalfHourAtZero = allAgrees.copy(analyze = allAgrees.analyze.copy(basal = agreeing.map { if (it.slot == 0) it.copy(estimate = Estimate(0.0, 0.0, 0.1)) else it }))

    /** A carb ratio range that excludes the programmed 10.0, held for want of meals. */
    val heldForMeals = allAgrees.copy(
        analyze = allAgrees.analyze.copy(icBlocks = listOf(IcBlock(0, 0, 1440, listOf(10.0), 10.0, assertsMove = false, Estimate(9.1093, 8.403, 9.8888), meals(List(16) { 8.0 + it * 0.15 })))),
    )

    /** [threeSegments]' two carb ratios, 10.0 past midnight and 8.0 by day: 9.8 from 10 meals, and 8.3 from 30, the less precise. */
    val twoRatios = allAgrees.copy(
        analyze = allAgrees.analyze.copy(
            icBlocks = listOf(
                IcBlock(0, 1080, 450, listOf(10.0), 10.0, assertsMove = false, Estimate(9.8, 9.2, 10.4), meals(List(10) { 9.3 + it * 0.1 })),
                IcBlock(1, 450, 1080, listOf(8.0), 8.0, assertsMove = false, Estimate(8.3, 7.3, 9.3), meals(List(30) { 7.0 + it * 0.09 })),
            ),
        ),
    )

    /** The basal suggestion snoozed on 17 Dec, so until 31 Dec. */
    val basalSnoozed = settingFirst.copy(
        guidance = Guidance(settingFirst.guidance.candidates.map { if (it.subject == "setting:basal_rate") it.copy(queued = false, setAside = true, decidedAt = "2026-12-17 08:40:00") else it }),
    )

    /** And a carb ratio one, all day: 8.6 in 7.4 to 9.8 from 31 meals, for the programmed 10.0. */
    val bothSettings = settingFirst.copy(
        guidance = Guidance(settingFirst.guidance.candidates.map { if (it.subject == "setting:carb_ratio") it.copy(queued = true, admitted = true, priority = 95) else it }),
        analyze = settingFirst.analyze.copy(
            icBlocks = listOf(IcBlock(0, 0, 1440, listOf(10.0), 9.0, assertsMove = true, Estimate(8.6, 7.4, 9.8), meals(List(31) { 7.0 + it * 0.11 }), byFactor = 0.01)),
        ),
    )

    // --- What the rounds measured: a profile of one segment, or of three ---

    val oneSegment = listOf(ProfileSegment(0, 1_800, 10_000, 34))
    val threeSegments = listOf(ProfileSegment(0, 1_800, 10_000, 30), ProfileSegment(450, 950, 8_000, 38), ProfileSegment(1080, 950, 10_000, 30))

    private fun tests(name: String, vararg values: Double, value: String, counted: Boolean = true) = Source(
        name,
        values.mapIndexed { i, v -> TuningReading(LocalDateTime.of(2026, 12, 4 + i * 3, 14 + i % 3, 10 + i * 7), v, 15.0, rise = v * 1.5) },
        value, counted = counted,
    )

    private val threeTests = tests("Carb-rise tests", 34.0, 38.0, 43.0, value = "38")
    private val fiveTests = tests("Carb-rise tests", 41.0, 43.0, 45.0, 48.0, 51.0, value = "45")

    /** Three tests: 38 in 30 to 46, which holds the programmed 34. */
    fun rounds(programmed: List<ProfileSegment> = oneSegment) =
        Estimate(38.0, 30.0, 46.0, margin = 19.63).let { TuningState(programmed, it, sources = listOf(threeTests), factorWithoutNights = it) }

    private fun correction(start: Int, end: Int, from: Int, to: Int) =
        SettingSuggestion("setting:correction_factor:$start:$from>$to", Setting.CorrectionFactor, start, end, from.toDouble(), to.toDouble())

    /** Five tests: 45 in 38 to 52, over the programmed 34. */
    val correctionSuggested = Estimate(45.0, 38.0, 52.0, margin = 15.2).let { e ->
        TuningState(oneSegment, e, listOf(fiveTests), listOf(correction(0, 1440, 34, 37)), factorWithoutNights = e)
    }

    /** The same five tests over a profile of three segments, of which the first and last are one stretch: the middle one's 38 is in the range. */
    val correctionAtNight = correctionSuggested.copy(programmed = threeSegments, suggestions = listOf(correction(1080, 450, 30, 33)))

    /** A test of each kind: one that counted, one spoiled, and none of the correction factor. */
    val lastTests = mapOf(Setting.Basal to LastTest(LocalDate.of(2026, 12, 14), 0.92), Setting.CarbRatio to LastTest(LocalDate.of(2026, 12, 9), null, spoiled = true))

    /** No round has counted. */
    val noRounds = TuningState(oneSegment)

    /** After-test corrections, which always come after a test: [counted] unless they disagree with it. */
    private fun afterTest(counted: Boolean) = tests("After-test corrections", 44.0, 45.0, 49.0, value = "45").let { o -> o.copy(readings = o.readings.map { it.copy(grams = null, rise = null, from = 186.0, to = 121.0) }, counted = counted) }

    // --- The lock sheets' own values (`mockups/rounds.py`), for pictures beside them ---

    private fun lockBasal(slots: IntRange, from: Double, to: Double, e: Estimate, rates: List<Double>, moves: Boolean = true) =
        slots.map { BasalSlot(it, from, to, rates.size, moves, e, nights(rates)) }

    /** What [severalMoves] was worked out for: 0.85 by night and 1.10 in the afternoon. */
    val lockProfile = listOf(ProfileSegment(0, 850, 10_000, 36), ProfileSegment(840, 1_100, 10_000, 36), ProfileSegment(1020, 850, 10_000, 36))

    /** Overnight basal asks for three moves, one by day; the night is 0.85 on the pump. */
    val severalMoves = settingFirst.copy(
        findings = settingFirst.findings.copy(
            rows = settingFirst.findings.rows.filter { it.kind != "setting" } + listOf(840 to 1020, 0 to 120, 240 to 360).map { (start, end) ->
                FindingRow("basal:$start-$end", "setting", "Basal", parameter = "basal_rate", span = Span(start, end), members = listOf(SettingMember(start)))
            },
        ),
        analyze = Analyze(
            basal = lockBasal(0..3, 0.85, 0.76, Estimate(0.69, 0.60, 0.78), listOf(.61, .65, .67, .69, .70, .73, .76, .80)) +
                lockBasal(4..7, 0.85, 0.85, Estimate(0.87, 0.80, 0.94), listOf(.80, .82, .85, .87, .88, .90, .92, .95), moves = false) +
                lockBasal(8..11, 0.85, 0.93, Estimate(1.02, 0.89, 1.15), listOf(.90, .94, .98, 1.01, 1.03, 1.07, 1.10, 1.16)) +
                lockBasal(28..33, 1.10, 0.99, Estimate(0.95, 0.85, 1.05), listOf(.88, .92, .95, .98, 1.02)),
            icBlocks = listOf(IcBlock(0, 0, 1440, listOf(10.0), 10.0, assertsMove = false, Estimate(9.6, 8.0, 11.2), meals(List(34) { 7.6 + it * 0.12 }))),
        ),
    )

    /** The overnight basal sheet's: three everyday nights, 0.93 give or take 26 %, and nothing to move. */
    val threeNights = settingFirst.copy(
        findings = settingFirst.findings.copy(rows = settingFirst.findings.rows.filter { it.kind != "setting" }),
        analyze = severalMoves.analyze.copy(basal = lockBasal(0..11, 0.85, 0.85, Estimate(0.93, 0.69, 1.17), listOf(.80, .92, 1.07), moves = false)),
    )

    /** An overnight basal of 0.93 give or take [margin] %, from [values], a night each, against [pump]'s rates. */
    private fun nightsOf(values: List<Double>, margin: Double, pump: List<Int>): Pair<InsightsAnswers, TuningState> {
        val slots = pump.flatMapIndexed { i, rate -> lockBasal(12 / pump.size * i until 12 / pump.size * (i + 1), rate / 1000.0, rate / 1000.0, Estimate(0.93, 0.93 - 0.93 * margin / 100, 0.93 + 0.93 * margin / 100), values, moves = false) }
        return threeNights.copy(analyze = threeNights.analyze.copy(basal = slots)) to noRounds.copy(programmed = pump.mapIndexed { i, rate -> ProfileSegment(i * 180, rate, 10_000, 36) })
    }

    /** Six nights, all in the range, and one rate on the pump. */
    val sixNights = nightsOf(listOf(.76, .88, .93, .97, 1.04, 1.13), 25.0, listOf(850))

    /** Thirty, eleven of them outside the range and one of those over 60 % off, and two rates. */
    val thirtyNights = nightsOf(
        listOf(.31, .52, .66, .71, .75, .79, .82, .84, .86, .87, .89, .90, .91, .92, .93, .94, .95, .96, .98, .99, 1.01, 1.03, 1.05, 1.07, 1.10, 1.14, 1.21, 1.30, 1.44, 1.52),
        16.0, listOf(800, 950),
    )

    /** [rates] that would have held, an overnight test each, on nights with none of the everyday ones. */
    fun testNights(vararg rates: Double) = rates.mapIndexed { i, r -> TuningReading(LocalDateTime.of(2026, 11, 10 + i * 2, 0, 0), r, drift = (r - 0.85) * 40 * 6) }

    /** Two rates in the night, 0.80 and from 3 AM 0.95, and [twoRatesAgree] measures each: 0.84 and 1.02, ±24 %, which holds both. Two carb ratios too. */
    val twoRates = listOf(ProfileSegment(0, 800, 10_000, 36), ProfileSegment(180, 950, 10_000, 36), ProfileSegment(450, 950, 8_000, 36), ProfileSegment(1080, 800, 10_000, 36))
    val twoRatesAgree = twoRatios.copy(
        analyze = twoRatios.analyze.copy(
            basal = lockBasal(0..5, 0.80, 0.80, Estimate(0.84, 0.64, 1.04), listOf(.70, .78, .82, .85, .90, .98), moves = false) +
                lockBasal(6..11, 0.95, 0.95, Estimate(1.02, 0.78, 1.26), listOf(.88, .95, 1.00, 1.04, 1.08, 1.16), moves = false),
        ),
    )

    /** One span of the engine's, midnight to 4 AM, over two programmed rates, 0.80 and from 2 AM 0.95: each is to be raised. */
    val twoRatesInOneSpan = severalMoves.copy(
        findings = severalMoves.findings.copy(rows = listOf(FindingRow("basal:0-240", "setting", "Basal", parameter = "basal_rate", span = Span(0, 240), members = listOf(SettingMember(0))))),
        analyze = Analyze(
            basal = lockBasal(0..3, 0.80, 0.88, Estimate(1.0, 0.9, 1.1), listOf(.95, 1.0, 1.05)) + lockBasal(4..7, 0.95, 1.04, Estimate(1.2, 1.1, 1.3), listOf(1.15, 1.2, 1.25)),
        ),
    )

    /** [severalMoves] a day later: each half hour's suggestion is a hair off. */
    val severalMovesNextDay = severalMoves.copy(analyze = severalMoves.analyze.copy(basal = severalMoves.analyze.basal.map { it.copy(recommended = it.recommended!! + 0.002) }))

    private val lockCorrections = listOf(
        tests("Carb-rise tests", 43.0, 46.0, 48.0, 50.0, value = "47"), tests("Overnight corrections", 47.0, value = "47").let { o -> o.copy(readings = o.readings.map { it.copy(grams = null, rise = null, from = 236.0, to = 118.0) }) },
        afterTest(counted = true),
    )

    /** The correction factor from every source it can have, 47 in 40 to 54, for the pump's 36. */
    val everySource = Estimate(47.0, 40.0, 54.0, margin = 14.0).let { e ->
        TuningState(lockProfile, e, lockCorrections, listOf(correction(0, 1440, 36, 39)), factorWithoutNights = e)
    }

    /** The same, with after-test corrections that disagree with the tests. */
    val leftOut = everySource.copy(sources = lockCorrections.dropLast(1) + afterTest(counted = false))

    // --- A whole day in three carb ratios, as docs/design/tuning-by-time.md draws it ---

    /** Meals between [from] and [until], spread over the hours and around [ratio]; [far] is one a long way off. */
    private fun mealsAround(ratio: Double, count: Int, from: Int, until: Int, far: Double? = null) = List(count) { i ->
        val minute = from + (until - from) * ((i * 0.618) % 1.0)
        val off = 1 + 0.28 * kotlin.math.sin(i * 1.9 + 1) * ((i % 5) + 1) / 5
        MealRun(if (i == 0 && far != null) far else ratio * off, LocalDateTime.of(2026, 10, 1, 0, 0).plusDays(i.toLong()).plusMinutes(minute.toLong()).toString(), 25.0 + i % 6 * 8, 110.0 + i % 9 * 3, 120.0 + i % 13 * 4)
    }

    private val dayProfile = listOf(
        ProfileSegment(0, 700, 12_000, 36), ProfileSegment(180, 850, 12_000, 36), ProfileSegment(390, 950, 8_000, 36), ProfileSegment(660, 800, 10_000, 36),
        ProfileSegment(1020, 900, 10_000, 36), ProfileSegment(1320, 700, 12_000, 36),
    )

    private val dayNights = (0..47).map { slot ->
        val on = when (slot) { in 0..5, in 44..47 -> 0.70; in 6..12 -> 0.85; in 13..21 -> 0.95; in 22..33 -> 0.80; else -> 0.90 }
        val held = on + if (slot in 6..12) 0.13 else 0.02
        BasalSlot(slot, on, if (slot in 6..12) 0.93 else on, 20, slot in 6..12, Estimate(held, held - 0.06, held + 0.06), nights(List(20) { held + 0.16 * kotlin.math.sin(it * 2.4) }))
    }

    /** Three ratios, the one past midnight in two pieces: breakfast's 8.0 is asked down a step, with lows after its meals; and seven basal stretches, of which one is asked up. */
    val day = settingFirst.queued("setting:carb_ratio", true).copy(
        findings = settingFirst.findings.copy(
            rows = settingFirst.findings.rows.filter { it.kind != "setting" } + FindingRow("basal:180-390", "setting", "Basal", parameter = "basal_rate", span = Span(180, 390), members = listOf(SettingMember(180))),
        ),
        analyze = Analyze(
            basal = dayNights,
            icBlocks = listOf(
                IcBlock(0, 1320, 390, listOf(12.0), 12.0, false, Estimate(11.7, 10.2, 13.2), mealsAround(11.7, 14, 1320, 1440) + mealsAround(11.7, 4, 200, 380), byFactor = 0.012, lowDays = 0, windowDays = 90),
                IcBlock(1, 390, 660, listOf(8.0), 7.2, true, Estimate(6.9, 6.3, 7.5), mealsAround(6.9, 44, 390, 660, far = 21.0), byFactor = 0.021, lowDays = 11, windowDays = 90),
                IcBlock(2, 660, 1320, listOf(10.0), 10.0, false, Estimate(10.3, 9.5, 11.1), mealsAround(10.3, 70, 660, 1320), byFactor = 0.008, lowDays = 6, windowDays = 90),
            ),
        ),
    )

    /** Its suggestion and the basal's set aside. */
    val daySnoozed = day.copy(guidance = Guidance(day.guidance.candidates.map { if (it.kind == "setting") it.copy(queued = false, setAside = true, decidedAt = "2026-12-17 08:40:00") else it }))

    /** Before any carb-rise test. */
    val dayRounds = TuningState(dayProfile, ratioTests = listOf(TuningReading(LocalDateTime.of(2026, 12, 3, 8, 10), 6.6, 20.0, 118.0, 131.0), TuningReading(LocalDateTime.of(2026, 12, 6, 14, 40), 10.8, 20.0, 121.0, 116.0)), testNights = testNights(0.80, 0.84))

    /** And with the correction factor measured and asked up. */
    val dayTested = Estimate(47.0, 40.0, 54.0, margin = 14.0).let { dayRounds.copy(correctionFactor = it, factorWithoutNights = it, sources = lockCorrections, suggestions = listOf(correction(0, 1440, 36, 39))) }
}
