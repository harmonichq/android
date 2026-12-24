package com.harmonichq.data

import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.overview.OverviewAnswer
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

/** Overview is computed only when it is older than the store, and only while it is open. */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineOverviewTest {
    private val scope = CoroutineScope(UnconfinedTestDispatcher())

    @After fun stop() {
        scope.cancel()
        HarmonicData.open(null)
        HarmonicData.onScreen(false)
    }

    /** The engine; what it computes is kept, and then current. */
    private class Fake(var current: Boolean, val nothingKept: Boolean = false) : OverviewEngine {
        var computed = 0
        override suspend fun overview(saved: Boolean): Engine.Answer<Map<Window, OverviewAnswer>> {
            if (!saved) { computed++; current = true }
            return Engine.Answer(EngineJson.overview(wholeOverview()).takeUnless { saved && nothingKept }, current)
        }
    }

    @Test fun whatIsCurrentIsNotComputedAgain() {
        val engine = Fake(current = true)
        val overview = EngineOverview(engine, scope)
        overview.refresh()
        assertEquals(0, engine.computed)
        assertFalse(overview.updating)
        assertEquals(48, overview.answer(Window.Days90)!!.basal.size)
    }

    @Test fun itFollowsTheStoreOnlyWhileItIsOpen() {
        val engine = Fake(current = false)
        val overview = EngineOverview(engine, scope)
        HarmonicData.onScreen(true)
        overview.refresh()
        assertEquals(0, engine.computed)
        // The last answer is shown, as older than the store.
        assertNotNull(overview.answer(Window.Days14))
        assertTrue(overview.updating)
        HarmonicData.open(Tab.Overview)
        assertEquals(1, engine.computed)
        assertFalse(overview.updating)
    }

    @Test fun itIsComputedWhenNothingIsKept() {
        val engine = Fake(current = false, nothingKept = true)
        val overview = EngineOverview(engine, scope)
        assertEquals(1, engine.computed)
        assertNotNull(overview.answer(Window.Days30))
    }
}
