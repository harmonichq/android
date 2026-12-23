package com.harmonichq.data

import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.overview.BasalSlot
import com.harmonichq.ui.overview.Window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Overview computes only what is older than the store, and what reads today only while it is open. */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineOverviewTest {
    private val dir = File(System.getProperty("harmonic.engineAnswers") ?: error("run through Gradle"))
    private fun read(name: String) = File(dir, name).readText()
    private val scope = CoroutineScope(UnconfinedTestDispatcher())

    @After fun stop() {
        scope.cancel()
        HarmonicData.open(null)
        HarmonicData.onScreen(false)
    }

    /** The engine, with [kept] pieces current; a computed piece is kept. */
    private inner class Fake(vararg kept: String, val nothingKept: Boolean = false, val ninetyDays: CompletableDeferred<List<BasalSlot>>? = null) : OverviewEngine {
        val current = kept.toMutableSet()
        val computed = mutableListOf<String>()
        override suspend fun overview(saved: Boolean) = answer("light", EngineJson.overview(JSONObject(read("overview.json"))), saved)
        override suspend fun basal(days: Int, saved: Boolean) = answer("basal $days", ninetyDays?.takeIf { days == 90 && !saved }?.await() ?: EngineJson.basal(JSONArray(read("basal-$days.json"))), saved)
        private fun <T : Any> answer(name: String, value: T, saved: Boolean): Engine.Answer<T> {
            if (!saved) { computed += name; current += name }
            return Engine.Answer(value.takeUnless { saved && nothingKept }, name in current)
        }
    }

    private val basals = arrayOf("basal 14", "basal 30", "basal 90")

    @Test fun whatIsCurrentIsNotComputedAgain() {
        val engine = Fake("light", *basals)
        val overview = EngineOverview(engine, scope)
        overview.refresh()
        assertEquals(emptyList<String>(), engine.computed)
        assertFalse(overview.updating)
        assertNotNull(overview.answer(Window.Days90))
    }

    @Test fun theLightPiecesFollowTheStoreOnlyWhileOverviewIsOpen() {
        val engine = Fake(*basals)
        val overview = EngineOverview(engine, scope)
        HarmonicData.onScreen(true)
        overview.refresh()
        assertEquals(emptyList<String>(), engine.computed)
        // The last answer is shown, as older than the store.
        assertNotNull(overview.answer(Window.Days14))
        assertTrue(overview.updating)
        HarmonicData.open(Tab.Overview)
        assertEquals(listOf("light"), engine.computed)
        assertFalse(overview.updating)
    }

    @Test fun aPieceTheEngineNowCallsOlderIsComputedAgainThoughTheStoreHadNoWrite() {
        val engine = Fake("light", *basals)
        val overview = EngineOverview(engine, scope)
        engine.current -= "basal 14"
        overview.refresh()
        assertEquals(listOf("basal 14"), engine.computed)
    }

    @Test fun aBasalEstimateNotWorkedOutYetIsNotAnEmptyOne() {
        val engine = Fake("light", *basals, nothingKept = true, ninetyDays = CompletableDeferred())
        val overview = EngineOverview(engine, scope)
        assertEquals(48, overview.answer(Window.Days30)?.basal?.size)
        assertNotNull(overview.answer(Window.Days90))
        assertNull(overview.answer(Window.Days90)?.basal)
        engine.ninetyDays!!.complete(emptyList())
        assertEquals(emptyList<BasalSlot>(), overview.answer(Window.Days90)?.basal)
    }

    @Test fun everyPieceIsComputedWhenNothingIsKept() {
        val engine = Fake(nothingKept = true)
        EngineOverview(engine, scope)
        assertEquals(listOf("light", *basals), engine.computed)
    }
}
