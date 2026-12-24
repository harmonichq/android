package com.harmonichq.analysis.changes

import com.harmonichq.analysis.rows.DayPart
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Glucose before and since a change of settings. [changesAnswers] is for holding it to Python's answers on whole histories. */
class ChangesTest {
    private val change = WallTime.parse("2026-12-01 00:00:00")

    /** A reading every five minutes for the days [from] until [to] of the change, and the settings read on each of [targets]' days. */
    private fun history(from: Int, to: Int, targets: Map<Int, Int>, answers: List<List<Any?>> = emptyList(), glucose: (WallTime) -> Double = { 120.0 }) = History { sql, _ ->
        when (sql.substringAfter(" FROM ").substringBefore(' ')) {
            "cgm_readings" -> generateSequence(change + from.days) { it + 5.minutes }.takeWhile { it < change + to.days }.map { listOf("$it", glucose(it)) }.toList()
            "profile_settings" -> targets.map { (day, target) -> listOf("${change + day.days}", 0L, "", 0L, "[[0, 0.8, 50, 10.0, $target]]", null, null, null, null) }
            "prompt_responses" -> answers
            else -> emptyList()
        }
    }

    private fun trial(basis: Basis? = Basis(change, null)) = Trial("one", Parameter.TARGET, null, null, null, change, 110.0, 100.0, basis, null)

    private val twoTargets = mapOf(-200 to 110, 0 to 100)

    @Test
    fun eachSideIsTheTimeAtOneSetting() {
        fun spans(history: History, until: Int) = compare(trial(), history, change + until.days)!!.let { listOf(it.before.span, it.after.span) }
        fun days(from: Int, to: Int) = Span(change + from.days, change + to.days)
        assertEquals("no more than ninety days back", listOf(days(-90, 0), days(0, 10)), spans(history(-150, 10, twoTargets), 10))
        assertEquals("from the first reading", listOf(days(-20, 0), days(0, 10)), spans(history(-20, 10, twoTargets), 10))
        assertEquals("from the change before to the one after", listOf(days(-5, 0), days(0, 3)), spans(history(-20, 10, mapOf(-200 to 100, -5 to 110, 0 to 100, 3 to 120)), 10))
        assertEquals("a change after that time is not known yet", listOf(days(-5, 0), days(0, 2)), spans(history(-20, 10, mapOf(-200 to 100, -5 to 110, 0 to 100, 3 to 120)), 2))
    }

    @Test
    fun withoutTheSettingsBeforeTheChangeNothingIsCompared() {
        assertNull(compare(trial(), history(-20, 10, mapOf(0 to 100)), change + 10.days))
        assertNull(compare(trial(), history(-20, 10, mapOf(-200 to 110, 1 to 100)), change + 10.days))
        assertNull(compare(trial(), history(0, 0, twoTargets), change + 10.days))
        assertNull(compare(trial(basis = null), history(-20, 10, twoTargets), change + 10.days))
        assertNull("the settings were read after it ended", compare(trial(Basis(change + 11.days, null)), history(-20, 10, twoTargets), change + 10.days))
    }

    @Test
    fun aSideWithNoReadingYetHasNoFigures() {
        val just = compare(trial(), history(-20, 0, twoTargets), change)!!
        assertTrue(just.readable)
        assertEquals(listOf(Outcome(Figure.IN_RANGE, 100.0, null, Verdict.UNCLEAR), Outcome(Figure.MEAN, 120.0, null, Verdict.NONE)), listOf(just.outcomes[0], just.outcomes[3]))
        val neither = compare(trial(), history(-90, -80, mapOf(-200 to 100, -5 to 110, 0 to 100)), change + 1.days)!!
        assertFalse(neither.readable)
        assertTrue(neither.outcomes.all { it.before == null && it.after == null })
    }

    private val moreHighs = { t: WallTime -> if (t >= change && t.minuteOfDay in 600 until 840 && t.day % 3 != 0L) 220.0 else if (t.minuteOfDay in 600 until 660 && t.day % 3 == 0L) 220.0 else 120.0 }

    @Test
    fun aFigureIsWorseOnlyWithThirtyDaysOnEachSide() {
        fun verdicts(from: Int, to: Int) = compare(trial(), history(from, to, twoTargets, glucose = moreHighs), change + to.days)!!.outcomes.map { it.verdict }.take(4)
        assertEquals(listOf(Verdict.WORSE, Verdict.UNCLEAR, Verdict.WORSE, Verdict.NONE), verdicts(-30, 30))
        assertEquals(List(3) { Verdict.UNCLEAR } + Verdict.NONE, verdicts(-29, 30))
        assertEquals(List(3) { Verdict.UNCLEAR } + Verdict.NONE, verdicts(-30, 29))
    }

    @Test
    fun aLowThatWasNotRealIsLeftOut() {
        val low = change + 5.days + 3.hours
        val glucose = { t: WallTime -> if (t >= low && t < low + 20.minutes) 50.0 else 120.0 }
        fun below(answers: List<List<Any?>>) = compare(trial(), history(-10, 10, twoTargets, answers, glucose), change + 10.days)!!.outcomes[1].after
        assertEquals(0.1, below(emptyList())!!, 0.0)
        assertEquals(0.0, below(listOf(listOf(1L, "low", "$low", "false-low", null, "${low + 1.hours}")))!!, 0.0)
    }

    private fun saved(basis: String?, ending: String? = """{"state": "unavailable", "reason": "not_recorded"}""") = trials(Rows { _, _ ->
        val fields = listOfNotNull(
            """"id": "ratio", "parameter": "carb_ratio", "slot": "11:30", "block": [690, 0], "members": [690, 900], "changed_at": "2026-12-01 09:00:00", "before": 10.0, "after": 9.5""",
            basis?.let { """"comparison_context": $it""" }, ending?.let { """"ending": $it""" },
        )
        listOf(listOf(fields.joinToString(prefix = "{", postfix = "}")), listOf("""{"id": "all", "parameter": "profile", "slot": null, "changed_at": "2026-12-02 09:00:00"}"""))
    })

    private fun basis(state: String = "available", policy: String = "340:1/386:1/387:1", factor: String) =
        """{"version": "386:1", "state": "$state", "policy": "$policy", "source_snapshot": {"captured_at": "2026-12-01 08:55:00", "active_idp": 0}, $factor}"""

    @Test
    fun aSavedChangeIsRead() {
        val (all, ratio) = saved(basis(factor = """"isf_source": "dose_stamped""""), """{"kind": "superseded", "effective_at": "2026-12-05 10:00:00"}""")
        val read = Basis(WallTime.parse("2026-12-01 08:55:00"), null)
        assertEquals(
            Trial("ratio", Parameter.CARB_RATIO, 690, DayPart(690, 0), listOf(690, 900), WallTime.parse("2026-12-01 09:00:00"), 10.0, 9.5, read, Ending(HowEnded.SUPERSEDED, WallTime.parse("2026-12-05 10:00:00"), emptyMap())), ratio,
        )
        assertEquals(Trial("all", null, null, null, null, WallTime.parse("2026-12-02 09:00:00"), null, null, null, null), all)
        assertNull(saved(null).last().ending)
    }

    @Test
    fun aSavedChangeSaysHowItIsToBeCompared() {
        assertEquals(42.0, saved(basis(factor = """"programmed_isf": {"value": 42, "unit": "mg/dL/U"}""")).last().basis!!.correctionFactor!!, 0.0)
        val stamped = """"isf_source": "dose_stamped""""
        for (none in listOf(null, basis(state = "unavailable", factor = stamped), basis(policy = "340:1", factor = stamped), basis(factor = """"isf_source": null"""),
            basis(factor = """"programmed_isf": {"value": 2.3, "unit": "mmol/L/U"}"""))) assertNull(none, saved(none).last().basis)
    }
}
