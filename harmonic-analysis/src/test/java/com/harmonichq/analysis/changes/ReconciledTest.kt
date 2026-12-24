package com.harmonichq.analysis.changes

import com.harmonichq.analysis.rows.DayPart
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** What there is to save after something was written to the history. [changesAnswers] is for holding it to Python's answers on whole histories. */
class ReconciledTest {
    private val start = WallTime.parse("2026-11-01 00:00:00")

    /**
     * Sixty days, or [now], from [start]. The pump's settings are read at each of [targets]' times. A bolus every noon has the carb
     * ratio and the correction factor of that day, and a basal record every half hour the rate.
     */
    private fun history(
        targets: Map<Duration, Int> = mapOf(0.days to 110), ratio: (Int) -> Double = { 10.0 }, factor: (Int) -> Double = { 50.0 },
        basal: (day: Int, minute: Int) -> Double = { _, _ -> 0.8 }, now: Duration = 60.days,
    ) = History { sql, _ ->
        val days = now.inWholeDays.toInt()
        when (sql.substringAfter(" FROM ").substringBefore(' ')) {
            "(SELECT" -> listOf(listOf("${start + now}"))
            "profile_settings" -> targets.map { (at, target) -> listOf("${start + at}", 0L, "", 0L, "[[0, 0.8, 50, 10.0, $target]]", null, null, null, null) }
            "bolus_events" -> List(days) { day ->
                val bolus = mapOf(0 to "${start + day.days + 12.hours}", 1 to "Completed", 2 to 4.0, 4 to 40.0, 14 to factor(day), 15 to ratio(day), 17 to day.toLong())
                List(18) { bolus[it] }
            }
            "basal_events" -> List(days * 48) { i -> listOf("${start + (i * 30 + 5).minutes}", "algorithmDelivery", 30.0, 0.8, basal(i / 48, i % 48 * 30)) }
            else -> emptyList()
        }
    }

    private fun look(history: History, saved: List<Trial> = emptyList(), watched: Watched? = null, done: List<DoneSuggestion> = emptyList()) = reconciled(saved, done, watched, history)

    @Test
    fun aChangeOnThePumpIsSavedAndWatched() {
        val at = 20.days + 9.hours
        val found = look(history(mapOf(0.days to 110, at to 100)), watched = Watched("before", start))
        val trial = found.new.single()
        assertEquals(Trial("target_bg-all-20261121090000", Parameter.TARGET, null, null, null, start + at, 110.0, 100.0, Basis(start + at, null), null), trial)
        assertEquals(Watched(trial.id, start + at), found.watched)
        assertEquals("it is not saved again", emptyList<Trial>(), look(history(mapOf(0.days to 110, at to 100)), listOf(trial)).new)
    }

    @Test
    fun aChangeThatWasPutBackSoonIsNotOne() {
        assertTrue(look(history(mapOf(0.days to 110, 20.days to 100, 34.days to 110))).new.isEmpty())
        assertEquals("two weeks later it is another change", 2, look(history(mapOf(0.days to 110, 20.days to 100, 34.days + 1.hours to 110))).new.size)
        val none = Watched("before", start)
        assertEquals("what was watched stays", none, look(history(), watched = none).watched)
        for (at in listOf(20.days, 21.days)) Watched("other", start + at).let { assertEquals("nothing newer", it, look(history(mapOf(0.days to 110, 20.days to 100)), watched = it).watched) }
    }

    @Test
    fun whatWasGivenShowsAChangeThatTheSettingsDoNot() {
        assertEquals(listOf(Triple(Parameter.CARB_RATIO, start + 20.days + 12.hours, 9.0)), look(history(ratio = { if (it < 20) 10.0 else 9.0 })).new.map { Triple(it.parameter, it.changedAt, it.after) })
        assertTrue("a day alone does not count", look(history(ratio = { if (it == 20) 9.0 else 10.0 })).new.isEmpty())
        val night = look(history(basal = { day, minute -> if (minute < 360 && day >= 20 || minute >= 1380 && day >= 19) 0.7 else 0.8 })).new.single()
        assertEquals("one change over midnight", listOf(1380, DayPart(1380, 360), start + 19.days + 1385.minutes), listOf(night.slot, night.block, night.changedAt))
        assertEquals("two settings at once", listOf<Any?>(null), look(history(ratio = { if (it < 20) 10.0 else 9.0 }, factor = { if (it < 21) 50.0 else 45.0 })).new.map { it.parameter })
    }

    @Test
    fun aChangeIsOverWhenItIsPutBackOrAnotherComesOrTheTimeIsUp() {
        val one = Trial("target_bg-all-20261121000000", Parameter.TARGET, null, null, null, start + 20.days, 110.0, 100.0, null, null)
        fun of(vararg after: Pair<Duration, Int>, now: Duration = 60.days) = look(history(mapOf(0.days to 110, 20.days to 100) + after, now = now), listOf(one)).ended[one.id]?.let { it.how to it.at - start }
        assertEquals(HowEnded.RAN_OUT to 48.days, of())
        assertNull("it still goes on", of(now = 47.days))
        assertEquals(HowEnded.REVERTED to 25.days, of(25.days to 110))
        assertEquals(HowEnded.SUPERSEDED to 30.days, of(30.days to 120))
        assertEquals("a change the next day is part of the same", HowEnded.RAN_OUT to 48.days, of(21.days to 120))
        assertEquals("one after the time was up", HowEnded.RAN_OUT to 48.days, of(50.days to 120))
        assertTrue("one that is over stays as it was", look(history(), listOf(one.copy(ending = Ending(HowEnded.BY_HAND, start + 40.days, emptyMap())))).ended.isEmpty())
    }

    private fun done(at: Duration, parameter: Parameter = Parameter.TARGET, state: DoneState = DoneState.WAITING) = DoneSuggestion(start + at, parameter, listOf(parameter to 0), state)

    @Test
    fun aSuggestionWaitsForThePump() {
        fun settled(done: DoneSuggestion, now: Duration = 60.days, vararg targets: Pair<Duration, Int>) = look(history(mapOf(0.days to 110) + targets, now = now), done = listOf(done)).settled.map { it.onPump }
        assertEquals("no settings read since", emptyList<Boolean>(), settled(done(20.days)))
        assertEquals(listOf(true), settled(done(20.days), targets = arrayOf(21.days to 105)))
        assertEquals(listOf(false), settled(done(20.days), targets = arrayOf(21.days to 110)))
        assertEquals("nothing given since", emptyList<Boolean>(), settled(done(20.days), now = 20.days, 21.days to 110))
        assertEquals("before any settings", emptyList<Boolean>(), settled(done((-1).days), targets = arrayOf(21.days to 105)))
        assertEquals("settled before", emptyList<Boolean>(), settled(done(20.days, state = DoneState.SETTLED), targets = arrayOf(21.days to 105)))
    }

    @Test
    fun theLastSuggestionOfASettingSaysWhetherItWaits() {
        assertEquals(setOf(Parameter.TARGET), listOf(done(20.days), done(10.days, state = DoneState.SETTLED)).waiting())
        assertEquals(emptySet<Parameter>(), listOf(done(20.days, state = DoneState.SETTLED), done(10.days)).waiting())
        assertEquals("one taken back does not count", setOf(Parameter.TARGET), listOf(done(20.days, state = DoneState.WITHDRAWN), done(10.days)).waiting())
    }

    @Test
    fun aSavedSuggestionIsRead() {
        val context = """"decision_context": {"state": "available", "subjects": ["setting:carb_ratio"]}"""
        val saved = doneSuggestions(Rows { _, _ ->
            listOf(
                listOf("2026-12-03 09:00:00", """[{"type": "ic", "start_min": 660, "value": 9.0}]""", """{$context, "reconciliation": {"state": "available"}, "withdrawal": {"state": "unavailable"}}"""),
                listOf("2026-12-02 09:00:00", """[{"type": "basal", "start_min": 0, "value": 0.7}, {"type": "basal", "start_min": 360, "value": 0.7}]""", null),
                listOf("2026-12-01 09:00:00", """[{"type": "isf", "start_min": 0, "value": 50}, {"type": "target", "start_min": 0, "value": 110}]""", """{"withdrawal": {"state": "available"}}"""),
            )
        })
        assertEquals(listOf(Parameter.CARB_RATIO, Parameter.BASAL_RATE, null), saved.map { it.parameter })
        assertEquals(listOf(DoneState.SETTLED, DoneState.WAITING, DoneState.WITHDRAWN), saved.map { it.state })
        assertEquals(listOf(Parameter.BASAL_RATE to 0, Parameter.BASAL_RATE to 360), saved[1].changes)
    }
}
