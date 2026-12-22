package com.harmonichq.data

import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.day.DayAnswer
import com.harmonichq.ui.day.Prompt
import com.harmonichq.ui.day.PromptAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

/**
 * Day on the phone shows what the engine keeps at once, and computes only what is not kept for
 * the store as it is now. The answers are the engine's for the synthetic database (`engineAnswers`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineDayTest {
    private val dir = File(System.getProperty("harmonic.engineAnswers") ?: error("run through Gradle"))
    private fun read(name: String) = File(dir, name).readText()
    private val latest = LocalDate.of(2024, 6, 30)
    private val scope = CoroutineScope(UnconfinedTestDispatcher())

    @After fun stop() {
        scope.cancel()
        HarmonicData.open(null)
        HarmonicData.onScreen(false)
    }

    /** The engine, busy until [computing] lets its computations finish; what it keeps is read at once. */
    private inner class Fake(val keptCurrent: Boolean, val nothingKept: Boolean = false) : DayEngine {
        val computing = CompletableDeferred<Unit>()
        val computed = mutableListOf<String>()
        override suspend fun status(saved: Boolean) = answer(saved, "status", read("status.json"), current = keptCurrent)
        override suspend fun day(iso: String, saved: Boolean) = answer(saved, "day $iso", read("day.json"), keptCurrent)
        override suspend fun navigator(month: String, saved: Boolean) = answer(saved, "month $month", read("navigator.json"), keptCurrent)
        private suspend fun answer(saved: Boolean, name: String, json: String, current: Boolean): Engine.Answer {
            if (saved) return Engine.Answer(if (nothingKept && name != "status") "null" else json, current)
            computing.await()
            computed += name
            return Engine.Answer(json, true)
        }
        override suspend fun fill() { filled++ }
        var filled = 0
        override fun mark(day: DayAnswer) = day
        override suspend fun answer(prompt: Prompt, answer: PromptAnswer) {}
    }

    @Test fun aDayOpenedWhileTheEngineIsBusyShowsWhatIsKeptAtOnce() {
        val engine = Fake(keptCurrent = false)
        val day = EngineDay(engine, { latest }, scope)
        day.open(latest.minusDays(1))
        assertTrue(latest.minusDays(1) in day.state.days)
        assertTrue(day.updating)
        assertEquals(emptyList<String>(), engine.computed)
    }

    @Test fun beforeDayOpensTheLatestDayAndItsMonthAreWorkedOutWhenNothingIsKept() {
        val engine = Fake(keptCurrent = false, nothingKept = true)
        val day = EngineDay(engine, { latest }, scope)
        engine.computing.complete(Unit)
        assertTrue(latest in day.state.days)
        assertTrue(YearMonth.of(2024, 6) in day.state.navigator)
        assertTrue("day 2024-06-30" in engine.computed)
        assertTrue("month 2024-06" in engine.computed)
    }

    @Test fun whatIsKeptForTheStoreAsItIsIsNotComputedAgain() {
        val engine = Fake(keptCurrent = true)
        val day = EngineDay(engine, { latest }, scope)
        day.open(latest)
        day.month(YearMonth.of(2024, 6))
        engine.computing.complete(Unit)
        assertEquals(emptyList<String>(), engine.computed)
        assertFalse(day.updating)
    }

    @Test fun whatReadsTodayIsWorkedOutAgainOnlyOnceDayIsOpen() {
        val engine = Fake(keptCurrent = false)
        engine.computing.complete(Unit)
        val day = EngineDay(engine, { latest }, scope)
        // Another tab is open: only the frame, whose questions every tab shows, follows the store.
        HarmonicData.onScreen(true)
        assertEquals(listOf("status"), engine.computed.distinct())
        HarmonicData.open(Tab.Day)
        assertEquals(setOf("status", "day 2024-06-30", "month 2024-06"), engine.computed.toSet())
        assertFalse(day.updating)
    }

    @Test fun theDaysEitherSideOfTheOpenOneAreReadyBeforeASwipe() {
        // Kept ones are read; ones not kept are worked out once the open day has landed.
        for (nothingKept in listOf(false, true)) {
            val engine = Fake(keptCurrent = !nothingKept, nothingKept = nothingKept)
            engine.computing.complete(Unit)
            HarmonicData.onScreen(true)
            HarmonicData.open(Tab.Day)
            val day = EngineDay(engine, { latest }, scope)
            val open = latest.minusDays(4)
            day.open(open)
            assertTrue(day.state.days.keys.containsAll(listOf(open, open.minusDays(1), open.plusDays(1))))
            val days = engine.computed.filter { it.startsWith("day") }
            assertEquals(if (nothingKept) listOf("day 2024-06-26", "day 2024-06-25", "day 2024-06-27") else emptyList<String>(), days.takeLast(3))
        }
    }

    @Test fun aDayOpenedMeanwhileIsWorkedOutBeforeTheDaysBesideIt() {
        val engine = Fake(keptCurrent = false, nothingKept = true)
        HarmonicData.onScreen(true)
        HarmonicData.open(Tab.Day)
        val day = EngineDay(engine, { latest }, scope)
        day.open(latest.minusDays(4))
        day.open(latest.minusDays(10))
        engine.computing.complete(Unit)
        val days = engine.computed.filter { it.startsWith("day") }
        assertEquals(listOf("day 2024-06-20", "day 2024-06-19", "day 2024-06-21"), days.takeLast(3))
    }

    @Test fun theFinishedDaysAreWorkedOutAhead() {
        val engine = Fake(keptCurrent = true)
        EngineDay(engine, { latest }, scope)
        assertEquals(1, engine.filled)
    }
}
