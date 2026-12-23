package com.harmonichq.watch

import com.harmonichq.bolus.LoggedCarbs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

/** Carbs logged on the watch reach the carb log, which takes each once. Every value is made up. */
class WatchCarbLogTest {
    private var kept = emptyList<LoggedCarbs>()
    private val handed = mutableListOf<List<LoggedCarbs>>()
    private var fails = false
    private val log = WatchCarbLog(CoroutineScope(Dispatchers.Unconfined), { kept }) { if (fails) error("made up") else handed += it }

    @Test fun `every entry the bolus layer has kept is handed over, also after a failure`() {
        log.copy()
        assertEquals("nothing to log", emptyList<Any>(), handed)
        val old = LoggedCarbs("k1", 1_800_000_000, 20)
        val new = LoggedCarbs("k2", 1_800_600_000, 5)
        kept = listOf(old)
        fails = true
        log.copy()
        fails = false
        kept = listOf(old, new)
        log.copy()
        assertEquals(listOf(listOf(old, new)), handed)
    }
}
