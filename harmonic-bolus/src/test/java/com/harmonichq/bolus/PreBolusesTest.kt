package com.harmonichq.bolus

import org.junit.Assert.assertEquals
import org.junit.Test

/** When a pre-bolus changes what the suggested boluses aim at (#399). Every number is made up. */
class PreBolusesTest {
    private var waiting: WaitingPreBolus? = null
    private var last: WaitingPreBolus? = null
    private val book = object : PreBolusBook {
        override fun waiting(nowMs: Long) = waiting
        override fun find(id: String) = last?.takeIf { it.id == id }
        override fun started(id: String, t: Long, hundredths: Int, target: Int, belowTarget: Int) { waiting = WaitingPreBolus(id, t, hundredths, target, belowTarget); last = waiting }
        override fun finished(preBolusId: String, t: Long, hundredths: Int, carbs: Int, preBolusLine: Int) { waiting = null }
        override fun ended(id: String, t: Long) { waiting = null }
        override fun undone(id: String, t: Long) { waiting = last }
    }
    /** What waited at each change, as whoever is told of it finds it. */
    private val changes = mutableListOf<String?>()
    private val preBoluses = PreBoluses(book, target = { 80 }, clockMs = { 1_000 }).apply { onChanged = { changes += waiting()?.id } }

    @Test
    fun aStartItsXAndUndoAreEachAChange() {
        preBoluses.sending("p1", PreBoluses.Sending.Start(308, 80, 88))
        assertEquals("not before the pump takes it", emptyList<String?>(), changes)
        preBoluses.answered("p1", Answer("p1", Outcome.SENT))
        assertEquals(listOf<String?>("p1"), changes)
        preBoluses.end("another")
        assertEquals("the X of one that no longer waits", 1, changes.size)
        preBoluses.end("p1")
        assertEquals(listOf("p1", null), changes)
        preBoluses.undo("p1")
        assertEquals(listOf("p1", null, "p1"), changes)
    }

    /** What Finish takes off, for the pre-bolus and the suggestions after it, with [onBoard] on the pump and [counted] of it already taken off by the calculator. */
    private fun takenOff(belowTarget: Int, suggestedBelow: Int, onBoard: Int, counted: Int = 0, forCarbs: Int = 450): List<Int> {
        val q = Quote(carbs = forCarbs / 10, bloodSugar = 120, hundredths = forCarbs, forCarbs = forCarbs, forBloodSugar = counted, onBoard = -counted, carbRatio = 10_000, target = 110, correctionFactor = 34)
        val p = WaitingPreBolus("p1", 0, 308, 80, belowTarget, mapOf("s1" to SuggestedBolus(suggestedBelow)))
        val lines = listOf(PreBoluses.line(q, p, onBoard), PreBoluses.suggestedLine(q, p, onBoard))
        return lines + PreBoluses.finishDose(q, lines.sum())
    }

    @Test
    fun aFinishTakesOffWhatTheSuggestionsPutBelowTargetToo() {
        assertEquals("given at or over the usual target", listOf(88, 30, 332), takenOff(88, 30, onBoard = 340))
        assertEquals("given at 80 or under", listOf(0, 30, 420), takenOff(0, 30, onBoard = 340))
        assertEquals("no suggestion", listOf(88, 0, 362), takenOff(88, 0, onBoard = 340))
    }

    @Test
    fun theSuggestionsTakeOffNoMoreThanTheDoseHasLeft() {
        assertEquals(listOf(88, 12, 0), takenOff(88, 30, onBoard = 340, forCarbs = 100))
        assertEquals(listOf(88, 0, 0), takenOff(88, 30, onBoard = 340, forCarbs = 80))
    }

    @Test
    fun aFinishTakesOffNoMoreThanIsStillActing() {
        assertEquals(listOf(88, 12, 350), takenOff(88, 30, onBoard = 100))
        assertEquals("less what the calculator took off", listOf(80, 0, 370), takenOff(88, 30, onBoard = 100, counted = 20))
        assertEquals(listOf(0, 0, 450), takenOff(88, 30, onBoard = 0))
    }
}
