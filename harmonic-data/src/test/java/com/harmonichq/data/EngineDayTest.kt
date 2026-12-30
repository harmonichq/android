package com.harmonichq.data

import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.day.CarbEntry
import com.harmonichq.ui.day.Prompt
import com.harmonichq.ui.day.PromptAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
 * What Day on the phone reads, and when: each answer once for each write, and today's only while Day is open.
 * The answers are the engine's for the synthetic database (`engineAnswers`).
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

    /** Its reads end once [reading] does. */
    private inner class Fake(busy: Boolean = false) : DayEngine {
        val logged = listOf(CarbEntry(1, latest.atTime(9, 0), 50.0, "exact", "manual", null), CarbEntry(2, latest.atTime(15, 0), 20.0, "exact", "manual", null))
        var reading = CompletableDeferred<Unit>().apply { if (!busy) complete(Unit) }
        /** Ends the read that is running, and not the next. */
        fun finishOne() = reading.also { reading = CompletableDeferred() }.complete(Unit)
        val read = mutableListOf<String>()
        /** This day cannot be read. */
        var unreadable: LocalDate? = null
        /** The date picker cannot be read, this many times. */
        var failing = 0
        override suspend fun frame() = answer("frame") { EngineJson.frame(read("status.json")) }
        override suspend fun day(date: LocalDate) = answer("$date") { check(date != unreadable); EngineJson.day(date, read("day.json")).copy(carbEntries = logged) }
        override suspend fun navigator(month: YearMonth) = answer("$month") {
            check(failing-- <= 0)
            EngineJson.navigator(read("navigator.json"))
        }
        private suspend fun <T> answer(name: String, value: () -> T): T {
            read += name
            reading.await()
            return value()
        }
        override suspend fun answer(prompt: Prompt, answer: PromptAnswer) { writing.await(); wrote += answer.wire }
        val wrote = mutableListOf<String>()
        /** Lets a write to the carb log finish; completed exceptionally, it fails. */
        val writing = CompletableDeferred<Unit>()
        override suspend fun changeCarbs(entry: CarbEntry, grams: Int) { writing.await(); wrote += "change ${entry.id} $grams" }
        override suspend fun removeCarbs(entry: CarbEntry) { writing.await(); wrote += "remove ${entry.id}" }
    }

    private fun day(engine: Fake) = EngineDay(engine, { latest }, scope)

    @Test fun anAnswerThatCouldNotBeSavedSaysSo() = runBlocking {
        val prompt = Prompt(Prompt.LOW, latest.atTime(3, 0), 60.0, latest.atTime(3, 0), "", null, 0.0, emptyList(), null)
        for (saves in listOf(true, false)) {
            val engine = Fake()
            if (saves) engine.writing.complete(Unit) else engine.writing.completeExceptionally(IllegalStateException("disk full"))
            assertEquals(saves, day(engine).answer(prompt, PromptAnswer.No))
            assertEquals(if (saves) listOf("no") else emptyList(), engine.wrote)
        }
    }

    @Test fun beforeDayOpensTheLatestDayAndItsMonthAreRead() {
        val engine = Fake()
        val day = day(engine)
        assertEquals(listOf("frame", "2024-06-30", "2024-06"), engine.read)
        assertEquals(setOf(latest), day.state.days.keys)
        assertEquals(setOf(YearMonth.of(2024, 6)), day.state.navigator.keys)
        assertFalse(day.updating)
        // Nothing is read again before a write.
        day.open(latest.minusDays(40))
        day.open(latest)
        day.month(YearMonth.of(2024, 6))
        assertEquals(listOf("2024-05-21"), engine.read.drop(3))
    }

    @Test fun aMonthIsReadBesideWhatIsBeingRead() {
        val engine = Fake(busy = true)
        val day = day(engine)
        val may = YearMonth.of(2024, 5)
        day.month(may)
        assertTrue(day.updating)
        assertEquals(listOf("frame", "2024-05"), engine.read)
        engine.reading.complete(Unit)
        assertEquals(setOf(may), day.state.navigator.keys)
        assertFalse(day.updating)
    }

    @Test fun aMonthThatCouldNotBeReadIsReadAgain() {
        val engine = Fake()
        val day = day(engine)
        engine.failing = 1
        day.month(YearMonth.of(2024, 5))
        assertTrue(YearMonth.of(2024, 5) in day.state.navigator)
        assertFalse(day.updating)
    }

    @Test fun aPickerThatCannotBeReadHoldsUpNothing() {
        val day = day(Fake().apply { failing = Int.MAX_VALUE })
        assertTrue(latest in day.state.days)
        assertEquals(latest, day.state.latest)
    }

    @Test fun aDayThatCannotBeReadDoesNotHoldUpTheQuestions() {
        val engine = Fake().apply { unreadable = latest.minusDays(4) }
        HarmonicData.onScreen(true)
        val day = day(engine)
        day.open(latest.minusDays(4))
        engine.read.clear()
        HarmonicData.wrote()
        assertEquals("frame", engine.read.first())
        assertTrue(day.updating)
    }

    @Test fun afterAWriteTheDayIsReadAgainOnlyOnceDayIsOpen() {
        val engine = Fake()
        val day = day(engine)
        engine.read.clear()
        // Another tab is open: only the frame, whose questions every tab shows, and the picker follow the store.
        HarmonicData.onScreen(true)
        HarmonicData.wrote()
        assertEquals(listOf("frame", "2024-06"), engine.read)
        HarmonicData.open(Tab.Day)
        assertEquals(listOf("2024-06-30"), engine.read.drop(2))
        assertFalse(day.updating)
    }

    /** Food asks what he has logged, with the day held from before he did and Day not open. */
    @Test fun anotherTabGetsTheDayAsItIsNow() = runBlocking {
        val engine = Fake()
        val day = day(engine)
        HarmonicData.onScreen(true)
        HarmonicData.open(Tab.Food)
        HarmonicData.wrote()
        engine.read.clear()
        assertEquals(engine.logged, day.current(latest)!!.carbEntries)
        assertEquals(listOf("2024-06-30"), engine.read)
        engine.unreadable = latest
        assertEquals(null, day.current(latest))
    }

    @Test fun theDaysEitherSideOfTheOpenOneAreReadyBeforeASwipe() {
        val engine = Fake()
        HarmonicData.onScreen(true)
        HarmonicData.open(Tab.Day)
        val day = day(engine)
        day.open(latest.minusDays(4))
        assertEquals(listOf("2024-06-26", "2024-06-25", "2024-06-27"), engine.read.takeLast(3))
        assertEquals(setOf(latest, latest.minusDays(5), latest.minusDays(4), latest.minusDays(3)), day.state.days.keys)
    }

    @Test fun aDayOpenedMeanwhileIsReadBeforeTheDaysBesideIt() {
        val engine = Fake(busy = true)
        HarmonicData.onScreen(true)
        HarmonicData.open(Tab.Day)
        val day = day(engine)
        day.open(latest.minusDays(4))
        day.open(latest.minusDays(10))
        engine.reading.complete(Unit)
        assertEquals(listOf("2024-06-20", "2024-06-19", "2024-06-21"), engine.read.filter { it.length == 10 }.takeLast(3))
    }

    @Test fun carbsChangedOrRemovedShowAtOnce() = runTest(UnconfinedTestDispatcher()) {
        val engine = Fake().apply { writing.complete(Unit) }
        val day = day(engine)
        day.open(latest)
        val (entry, other) = engine.logged
        assertTrue(day.changeCarbs(entry, 5))
        assertEquals(listOf(entry.copy(grams = 5.0), other), day.state.days.getValue(latest).carbEntries)
        assertTrue(day.removeCarbs(entry))
        assertEquals(listOf(other), day.state.days.getValue(latest).carbEntries)
        assertEquals(listOf("change ${entry.id} 5", "remove ${entry.id}"), engine.wrote)
    }

    @Test fun aDayBeingReadWhenItsCarbsChangeDoesNotBringTheOldOnesBack() = runTest(UnconfinedTestDispatcher()) {
        val engine = Fake().apply { writing.complete(Unit) }
        HarmonicData.onScreen(true)
        HarmonicData.open(Tab.Day)
        val day = day(engine)
        day.open(latest)
        engine.reading = CompletableDeferred()
        HarmonicData.wrote()
        engine.finishOne() // the frame
        assertEquals("$latest", engine.read.last())
        assertTrue(day.changeCarbs(engine.logged.first(), 5))
        engine.finishOne()
        assertEquals(5.0, day.state.days.getValue(latest).carbEntries.first().grams!!, 0.0)
        // It is read again.
        assertTrue(day.updating)
        engine.reading.complete(Unit)
        assertFalse(day.updating)
    }

    @Test fun carbsThatCouldNotBeWrittenStayAsTheyWere() = runTest(UnconfinedTestDispatcher()) {
        val engine = Fake().apply { writing.completeExceptionally(IllegalStateException("no carb entry")) }
        val day = day(engine)
        day.open(latest)
        val before = day.state
        val entry = engine.logged.first()
        assertFalse(day.changeCarbs(entry, 5))
        assertFalse(day.removeCarbs(entry))
        assertEquals(before, day.state)
    }

    /** They tap Change and close the panel before the store is free. */
    @Test fun aChangeIsFinishedAfterItsPanelCloses() = runTest(UnconfinedTestDispatcher()) {
        val engine = Fake()
        val day = day(engine)
        day.open(latest)
        val entry = engine.logged.first()
        val panel = launch { day.changeCarbs(entry, 5) }
        panel.cancel()
        engine.writing.complete(Unit)
        assertEquals(5.0, day.state.days.getValue(latest).carbEntries.first().grams!!, 0.0)
    }
}
