package com.harmonichq.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Insights reads again only when its kept read is older, and never takes back a write he made. */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineInsightsTest {
    private val kept = InsightsJson.read(JSONObject(File(System.getProperty("harmonic.engineAnswers") ?: error("run through Gradle"), "insights.json").readText()))
    private val scope = CoroutineScope(UnconfinedTestDispatcher())
    private val basal = "setting:basal_rate"

    @After fun stop() = scope.cancel()

    /** The engine; a write waits for [writing], and [refuses] leaves the kept read older, as the phone's does. */
    private inner class Fake(var current: Boolean, val refuses: Boolean = false) : InsightsEngine {
        val writing = CompletableDeferred<Unit>()
        var reads = 0
        override suspend fun saved() = Engine.Answer(kept, current)
        override suspend fun read(): InsightsJson.Read { reads++; current = true; return kept }
        override suspend fun decide(decision: Decision) {
            writing.await()
            current = false
            if (refuses) error("412: superseded_suggestion")
        }
    }

    private fun EngineInsights.queued() = answers!!.guidance.candidates.first { it.subject == basal }.queued

    @Test fun aKeptReadThatIsCurrentIsNotReadAgain() {
        val engine = Fake(current = true)
        val insights = EngineInsights(engine, scope)
        insights.refresh()
        assertEquals(0, engine.reads)
        assertFalse(insights.updating)
        assertTrue(insights.queued())
    }

    @Test fun aSnoozeStaysWhileItIsBeingRecorded() {
        val engine = Fake(current = true)
        val insights = EngineInsights(engine, scope)
        insights.snooze(basal)
        // A reading lands before the snooze does, and Insights asks again: the kept read is from before it.
        insights.refresh()
        assertFalse(insights.queued())
        engine.writing.complete(Unit)
        assertEquals(1, engine.reads)
    }

    @Test fun aRefusedSnoozeReadsAgainAndShowsTheCardTheEngineServes() {
        val engine = Fake(current = true, refuses = true)
        val insights = EngineInsights(engine, scope)
        insights.snooze(basal)
        engine.writing.complete(Unit)
        assertEquals(1, engine.reads)
        assertTrue(insights.queued())
        assertEquals(basal, insights.unsaved?.subject)
        insights.refresh()
        assertNull(insights.unsaved)
    }

    @Test fun oneThatIsNotSavedLeavesTheOthersAsHeDecidedThem() {
        val kept = Fake(current = true)
        val saves = ArrayDeque<CompletableDeferred<Unit>>()
        val engine = object : InsightsEngine by kept {
            var refuses = true
            override suspend fun saved() = Engine.Answer(this@EngineInsightsTest.kept, !refuses)
            override suspend fun read() = awaitCancellation() // the engine's own answer never comes
            override suspend fun decide(decision: Decision) = CompletableDeferred<Unit>().also(saves::add).await()
        }
        val insights = EngineInsights(engine, scope)
        insights.snooze(basal)
        insights.restore(basal)
        assertTrue(insights.queued())
        assertTrue(insights.isSaving)
        saves[1].completeExceptionally(IllegalStateException("disk full"))
        assertFalse("the snooze is still being saved", insights.queued())
        assertEquals(basal, insights.unsaved?.subject)
        saves[0].complete(Unit)
        assertFalse("and is kept", insights.queued())
        assertFalse(insights.isSaving)
        insights.restore(basal)
        assertNull(insights.unsaved)
        saves[2].complete(Unit)
        assertTrue(insights.queued())
    }
}
