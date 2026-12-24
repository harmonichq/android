package com.harmonichq.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** An answer that fails is asked again on its own, so a screen is not left empty for good. */
@OptIn(ExperimentalCoroutinesApi::class)
class AsksTest {
    @After fun offScreen() = HarmonicData.onScreen(false)

    @Test
    fun aFailedAnswerIsAskedAgainLaterEachTimeUntilItLands() = runTest {
        HarmonicData.onScreen(true)
        var runs = 0
        var landed = false
        Asks(backgroundScope) {
            runs++
            if (runs < 4) error("the engine is not ready")
            landed = true
        }
        // At the start, and as Harmonic is on screen.
        runCurrent()
        assertEquals(2, runs)
        // The wait after the second failure is 10 s, twice the first.
        advanceTimeBy(9_000)
        assertEquals(2, runs)
        advanceTimeBy(1_001)
        assertEquals(3, runs)
        // The next is twice that.
        advanceTimeBy(19_000)
        assertEquals(3, runs)
        advanceTimeBy(1_001)
        assertEquals(4, runs)
        assertEquals(true, landed)
        // Once it lands, nothing more is asked.
        advanceTimeBy(600_000)
        assertEquals(4, runs)
    }

    @Test
    fun aFailedAnswerIsNotAskedAgainWhileHarmonicIsAway() = runTest {
        HarmonicData.onScreen(true)
        var runs = 0
        Asks(backgroundScope) {
            runs++
            error("the engine is not ready")
        }
        runCurrent()
        HarmonicData.onScreen(false)
        val before = runs
        advanceTimeBy(600_000)
        assertEquals(before, runs)
        HarmonicData.onScreen(true)
        runCurrent()
        assertEquals(before + 1, runs)
    }
}
