package com.harmonichq.watch

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.LoggedCarbs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Carbs logged on the watch reach the carb log once each. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class WatchCarbLogTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val taken = mutableListOf<LoggedCarbs>()
    private var fails = false
    private fun log() = WatchCarbLog(app, CoroutineScope(Dispatchers.Unconfined)) { if (fails) error("made up") else taken += it }

    @Test fun `an entry the carb log does not take is kept, across a restart, until it does`() {
        val first = LoggedCarbs("k1", 1_800_000_000, 20)
        val second = LoggedCarbs("k2", 1_800_000_060, 5)
        fails = true
        log().add(first)
        assertEquals(emptyList<LoggedCarbs>(), taken)
        fails = false
        val restarted = log()
        restarted.copy()
        restarted.add(second)
        restarted.copy()
        assertEquals(listOf(first, second), taken)
    }
}
