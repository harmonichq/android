package com.harmonichq.data

import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.day.CarbEntry
import com.harmonichq.ui.day.DayNavigator
import com.harmonichq.ui.day.Prompt
import com.harmonichq.ui.day.PromptAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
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
    private fun read(name: String) = JSONObject(File(dir, name).readText())
    private val latest = LocalDate.of(2024, 6, 30)
    private val scope = CoroutineScope(UnconfinedTestDispatcher())

    @After fun stop() {
        scope.cancel()
        HarmonicData.open(null)
        HarmonicData.onScreen(false)
    }

    /** The engine, busy until [computing] lets its computations finish; what it keeps is read at once. */
    private inner class Fake(val keptCurrent: Boolean, val nothingKept: Boolean = false) : DayEngine {
        val logged = listOf(CarbEntry(1, latest.atTime(9, 0), 50.0, "exact", "manual", null), CarbEntry(2, latest.atTime(15, 0), 20.0, "exact", "manual", null))
        val computing = CompletableDeferred<Unit>()
        val computed = mutableListOf<String>()
        override suspend fun status(saved: Boolean) = answer(saved, "status", EngineJson.frame(read("status.json")), keptCurrent)
        override suspend fun day(date: LocalDate, saved: Boolean) = answer(saved, "day $date", EngineJson.day(date, read("day.json")).copy(carbEntries = logged), keptCurrent)
        val months = mutableListOf<YearMonth>()
        /** The date picker cannot be read, this many times. */
        var failing = 0
        override suspend fun navigator(month: YearMonth): DayNavigator {
            months += month
            check(failing-- <= 0)
            return EngineJson.navigator(read("navigator.json"))
        }
        private suspend fun <T : Any> answer(saved: Boolean, name: String, value: T, current: Boolean): Engine.Answer<T> {
            if (saved) return Engine.Answer(value.takeUnless { nothingKept && name != "status" }, current)
            computing.await()
            computed += name
            return Engine.Answer(value, true)
        }
        override suspend fun fill() { filled++ }
        var filled = 0
        override suspend fun answer(prompt: Prompt, answer: PromptAnswer) {}
        val wrote = mutableListOf<String>()
        /** Lets a write to the carb log finish; completed exceptionally, it fails. */
        val writing = CompletableDeferred<Unit>()
        override suspend fun changeCarbs(entry: CarbEntry, grams: Int) { writing.await(); wrote += "change ${entry.id} $grams" }
        override suspend fun removeCarbs(entry: CarbEntry) { writing.await(); wrote += "remove ${entry.id}" }
    }

    @Test fun aDayOpenedWhileTheEngineIsBusyShowsWhatIsKeptAtOnce() {
        val engine = Fake(keptCurrent = false)
        val day = EngineDay(engine, { latest }, scope)
        day.open(latest.minusDays(1))
        assertTrue(latest.minusDays(1) in day.state.days)
        assertTrue(day.updating)
        assertEquals(emptyList<String>(), engine.computed)
    }

    @Test fun beforeDayOpensTheLatestDayIsWorkedOutAndItsMonthReadWhenNothingIsKept() {
        val engine = Fake(keptCurrent = false, nothingKept = true)
        val day = EngineDay(engine, { latest }, scope)
        engine.computing.complete(Unit)
        assertTrue(latest in day.state.days)
        assertTrue(YearMonth.of(2024, 6) in day.state.navigator)
        assertTrue("day 2024-06-30" in engine.computed)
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

    @Test fun aMonthIsReadAtOnceWhileTheEngineIsBusyAndOnceForEachWrite() {
        val engine = Fake(keptCurrent = false)
        val day = EngineDay(engine, { latest }, scope)
        val (may, june) = YearMonth.of(2024, 5) to YearMonth.of(2024, 6)
        day.month(may)
        day.month(may)
        assertEquals(setOf(may, june), day.state.navigator.keys)
        assertEquals(listOf(june, may), engine.months)
    }

    @Test fun aMonthThatCouldNotBeReadIsReadAgain() {
        val engine = Fake(keptCurrent = true)
        val day = EngineDay(engine, { latest }, scope)
        engine.failing = 1
        day.month(YearMonth.of(2024, 5))
        assertTrue(YearMonth.of(2024, 5) in day.state.navigator)
        assertFalse(day.updating)
    }

    @Test fun aDayIsWorkedOutThoughThePickerCannotBeRead() {
        val engine = Fake(keptCurrent = false, nothingKept = true).apply { failing = Int.MAX_VALUE }
        engine.computing.complete(Unit)
        val day = EngineDay(engine, { latest }, scope)
        assertTrue(latest in day.state.days)
        assertEquals(setOf("status", "day 2024-06-30"), engine.computed.toSet())
    }

    @Test fun whatReadsTodayIsWorkedOutAgainOnlyOnceDayIsOpen() {
        val engine = Fake(keptCurrent = false)
        engine.computing.complete(Unit)
        val day = EngineDay(engine, { latest }, scope)
        // Another tab is open: only the frame, whose questions every tab shows, follows the store.
        HarmonicData.onScreen(true)
        assertEquals(listOf("status"), engine.computed.distinct())
        HarmonicData.open(Tab.Day)
        assertEquals(setOf("status", "day 2024-06-30"), engine.computed.toSet())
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

    @Test fun whatDayShowsAfterTheTapIsLoggedOnceButNotTheDaysBesideIt() {
        val engine = Fake(keptCurrent = false)
        engine.computing.complete(Unit)
        HarmonicData.onScreen(true)
        val lines = logged {
            HarmonicData.open(Tab.Day)
            EngineDay(engine, { latest }, scope).open(latest)
        }.filter { "on screen" in it }.map { it.removePrefix("Harmonic engine: ").substringBeforeLast(", ") }
        val pieces = listOf("Day's frame", "Day's open day")
        assertEquals(pieces.flatMap { listOf("$it on screen, older", "$it on screen, current") }.sorted(), lines.sorted())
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

    @Test fun carbsChangedOrRemovedShowAtOnceWhileTheEngineIsStillBusy() = runTest(UnconfinedTestDispatcher()) {
        val engine = Fake(keptCurrent = false).apply { writing.complete(Unit) }
        val day = EngineDay(engine, { latest }, this@EngineDayTest.scope)
        day.open(latest)
        val (entry, other) = engine.logged
        assertTrue(day.changeCarbs(entry, 5))
        assertEquals(listOf(entry.copy(grams = 5.0), other), day.state.days.getValue(latest).carbEntries)
        assertTrue(day.removeCarbs(entry))
        assertEquals(listOf(other), day.state.days.getValue(latest).carbEntries)
        assertEquals(listOf("change ${entry.id} 5", "remove ${entry.id}"), engine.wrote)
        assertTrue(day.updating)
        // The ask after it reads what was kept before the change, which does not bring the entry back.
        engine.computing.complete(Unit)
        assertEquals(listOf(other), day.state.days.getValue(latest).carbEntries)
        assertTrue(day.updating)
    }

    @Test fun aDayBeingWorkedOutWhenItsCarbsChangeDoesNotBringTheOldOnesBack() = runTest(UnconfinedTestDispatcher()) {
        val engine = Fake(keptCurrent = false).apply { writing.complete(Unit) }
        HarmonicData.onScreen(true)
        HarmonicData.open(Tab.Day)
        val day = EngineDay(engine, { latest }, this@EngineDayTest.scope)
        day.open(latest)
        assertTrue(day.changeCarbs(engine.logged.first(), 5))
        engine.computing.complete(Unit)
        assertTrue("day $latest" in engine.computed)
        assertEquals(5.0, day.state.days.getValue(latest).carbEntries.first().grams!!, 0.0)
    }

    @Test fun carbsThatCouldNotBeWrittenStayAsTheyWere() = runTest(UnconfinedTestDispatcher()) {
        val engine = Fake(keptCurrent = true).apply { writing.completeExceptionally(IllegalStateException("no carb entry")) }
        val day = EngineDay(engine, { latest }, this@EngineDayTest.scope)
        day.open(latest)
        val before = day.state
        val entry = engine.logged.first()
        assertFalse(day.changeCarbs(entry, 5))
        assertFalse(day.removeCarbs(entry))
        assertEquals(before, day.state)
    }

    /** They tap Change and close the panel before the store is free. */
    @Test fun aChangeIsFinishedAfterItsPanelCloses() = runTest(UnconfinedTestDispatcher()) {
        val engine = Fake(keptCurrent = true)
        val day = EngineDay(engine, { latest }, this@EngineDayTest.scope)
        day.open(latest)
        val entry = engine.logged.first()
        val panel = launch { day.changeCarbs(entry, 5) }
        panel.cancel()
        engine.writing.complete(Unit)
        assertEquals(5.0, day.state.days.getValue(latest).carbEntries.first().grams!!, 0.0)
    }
}
