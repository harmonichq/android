package com.harmonichq.data

import com.harmonichq.ui.components.Tab
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The engine's queue: the open tab's pieces go first at the next piece boundary. */
class TurnsTest {
    @Before
    fun onScreen() {
        Turns.shown = true
    }

    @After
    fun noTab() {
        Turns.open = null
        Turns.shown = false
    }

    @Test
    fun theOpenTabGoesFirstAtTheNextPieceBoundary() = runTest {
        val ran = mutableListOf<String>()
        val running = CompletableDeferred<Unit>()
        Turns.open = Tab.Overview
        // Overview's light pieces are running when Insights opens and asks.
        val first = launch { Turns.take(Turns.OVERVIEW) { ran += "overview"; running.await() } }
        runCurrent()
        launch { Turns.take(Turns.DAY_FRAME) { ran += "day" } }
        launch { Turns.take(Turns.basal(14)) { ran += "basal 14" } }
        launch { Turns.take(Turns.INSIGHTS) { ran += "insights" } }
        runCurrent()
        Turns.open = Tab.Insights
        running.complete(Unit)
        first.join()
        runCurrent()
        // Insights jumps ahead of Day's frame and the basal analysis; the rest keep their turns.
        assertEquals(listOf("overview", "insights", "day", "basal 14"), ran)
    }

    private suspend fun insightsInThreeParts(ran: MutableList<String>, part: CompletableDeferred<Unit>) =
        Turns.take(Turns.INSIGHTS) {
            ran += "insights part 1"; part.await()
            Turns.handOver(Turns.INSIGHTS)
            ran += "insights part 2"
            Turns.handOver(Turns.INSIGHTS)
            ran += "insights part 3"
        }

    @Test
    fun insightsHandsTheEngineToThePiecesThatGoFirstBetweenItsParts() = runTest {
        val ran = mutableListOf<String>()
        val part = CompletableDeferred<Unit>()
        Turns.open = Tab.Overview
        // At start Insights asks first and takes the idle engine; Overview's pieces ask next.
        val insights = launch { insightsInThreeParts(ran, part) }
        runCurrent()
        launch { Turns.take(Turns.OVERVIEW) { ran += "overview" } }
        launch { Turns.take(Turns.basal(90)) { ran += "basal 90" } }
        runCurrent()
        part.complete(Unit)
        insights.join()
        // The open tab's pieces run at Insights' first boundary, then Insights goes on.
        assertEquals(listOf("insights part 1", "overview", "basal 90", "insights part 2", "insights part 3"), ran)
    }

    @Test
    fun insightsKeepsTheEngineWhileItIsTheOpenTab() = runTest {
        val ran = mutableListOf<String>()
        val part = CompletableDeferred<Unit>()
        Turns.open = Tab.Insights
        val insights = launch { insightsInThreeParts(ran, part) }
        runCurrent()
        launch { Turns.take(Turns.OVERVIEW) { ran += "overview" } }
        runCurrent()
        part.complete(Unit)
        insights.join()
        runCurrent()
        assertEquals(listOf("insights part 1", "insights part 2", "insights part 3", "overview"), ran)
    }

    @Test
    fun theNinetyDayAnalysisRunsOnlyWhileOverviewIsOpen() = runTest {
        val ran = mutableListOf<String>()
        val running = CompletableDeferred<Unit>()
        Turns.open = Tab.Overview
        val first = launch { Turns.take(Turns.OVERVIEW) { ran += "overview"; running.await() } }
        runCurrent()
        val ninety = async { Turns.take(Turns.basal(90)) { ran += "basal 90" } }
        runCurrent()
        // Overview closes before the 90-day analysis's turn: it is skipped, and nothing is held up.
        Turns.open = Tab.Day
        running.complete(Unit)
        first.join()
        assertNull(ninety.await())
        Turns.take(Turns.DAY) { ran += "day" }
        assertEquals(listOf("overview", "day"), ran)
    }

    @Test
    fun nothingStartsWhileHarmonicIsOffScreen() = runTest {
        val ran = mutableListOf<String>()
        Turns.shown = false
        launch { Turns.take(Turns.basal(14)) { ran += "basal 14" } }
        launch { Turns.take(Turns.OVERVIEW) { ran += "overview" } }
        runCurrent()
        assertEquals(emptyList<String>(), ran)
        // Back on screen, they run in their turns.
        Turns.shown = true
        runCurrent()
        assertEquals(listOf("overview", "basal 14"), ran)
    }

    @Test
    fun aPieceStoppedWhenHarmonicLeavesRunsAgainWhenItIsBack() = runTest {
        val ran = mutableListOf<String>()
        val left = CompletableDeferred<Unit>()
        var runs = 0
        val basal = async {
            Turns.take(Turns.basal(30)) {
                ran += "basal 30"
                if (runs++ == 0) { left.await(); throw EngineStopped() }
                "answer"
            }
        }
        launch { Turns.take(Turns.INSIGHTS) { ran += "insights" } }
        runCurrent()
        Turns.shown = false
        left.complete(Unit)
        runCurrent()
        assertEquals(listOf("basal 30"), ran)
        Turns.shown = true
        // The caller sees only a later answer.
        assertEquals("answer", basal.await())
        runCurrent()
        assertEquals(listOf("basal 30", "basal 30", "insights"), ran)
    }

    @Test
    fun aLongPieceWaitsBetweenItsPartsWhileHarmonicIsOffScreen() = runTest {
        val ran = mutableListOf<String>()
        val part = CompletableDeferred<Unit>()
        val insights = launch { insightsInThreeParts(ran, part) }
        runCurrent()
        Turns.shown = false
        part.complete(Unit)
        runCurrent()
        assertEquals(listOf("insights part 1"), ran)
        Turns.shown = true
        insights.join()
        assertEquals(listOf("insights part 1", "insights part 2", "insights part 3"), ran)
    }
}
