package com.harmonichq.data

import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.overview.Window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Overview computes only what is older than the store, and what reads today only while it is open. */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineOverviewTest {
    private val dir = File(System.getProperty("harmonic.engineAnswers") ?: error("run through Gradle"))
    private val scope = CoroutineScope(UnconfinedTestDispatcher())

    @After fun stop() {
        scope.cancel()
        HarmonicData.open(null)
        HarmonicData.onScreen(false)
    }

    /** The engine, with [kept] pieces current; a computed piece is kept. */
    private inner class Fake(vararg kept: String, val nothingKept: Boolean = false) : OverviewEngine {
        val current = kept.toMutableSet()
        val computed = mutableListOf<String>()
        override suspend fun overview(saved: Boolean) = answer("light", "overview.json", saved)
        override suspend fun basal(days: Int, saved: Boolean) = answer("basal $days", "basal-$days.json", saved)
        private fun answer(name: String, file: String, saved: Boolean): Engine.Answer {
            if (!saved) { computed += name; current += name }
            val nothing = if (name == "light") """{"14":null,"30":null,"90":null}""" else "null"
            return Engine.Answer(if (saved && nothingKept) nothing else File(dir, file).readText(), name in current)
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

    @Test fun everyPieceIsComputedWhenNothingIsKept() {
        val engine = Fake(nothingKept = true)
        EngineOverview(engine, scope)
        assertEquals(listOf("light", *basals), engine.computed)
    }
}
