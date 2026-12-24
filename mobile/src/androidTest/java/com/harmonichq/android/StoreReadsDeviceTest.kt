package com.harmonichq.android

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.Rows
import com.harmonichq.data.StoreReads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * How long the app's reads of the live store take on Android while it is written (#230), on harmonic-data's test
 * store. That they give the rows Python reads is `StoreReadsTest`'s. It replaces the store, so it runs on an
 * emulator only (docs/smoke-test.md).
 */
@RunWith(AndroidJUnit4::class)
class StoreReadsDeviceTest {
    @get:Rule val onlyOnAnEmulator = OnlyOnAnEmulator()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = HarmonicData.storeFile(context)

    @Before
    fun setUp() {
        store.parentFile!!.listFiles()!!.forEach { it.delete() }
        context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE).edit().clear().commit()
        InstrumentationRegistry.getInstrumentation().context.assets.open("harmonic.sqlite").use { from -> store.outputStream().use(from::copyTo) }
    }

    @Test
    fun aReadAnswersWhileTheStoreIsWritten() = runBlocking {
        HarmonicData.takeOutCarbs(context, HarmonicData.logCarbs(context, System.currentTimeMillis(), 1.0)) // Python has handed it over
        val end = StoreReads.read(context) { it.rows("select max(t) from basal_events", emptyList()) }.single().single() as String
        fun timed(): Long {
            val started = SystemClock.elapsedRealtime()
            StoreReads.read(context) { suggestionRows(it, end) }
            return SystemClock.elapsedRealtime() - started
        }
        val alone = List(20) { timed() }
        val beside = ArrayList<Long>()
        val writes = launch(Dispatchers.Default) {
            repeat(100) { HarmonicData.takeOutCarbs(context, HarmonicData.logCarbs(context, System.currentTimeMillis(), 1.0)) }
        }
        val from = SystemClock.elapsedRealtime()
        while (writes.isActive) {
            beside += timed()
            delay(5)
        }
        Log.i(TAG, "alone ${said(alone)}; beside ${SystemClock.elapsedRealtime() - from} ms of writes ${said(beside)}")
        assertTrue("${beside.size} reads", beside.size > 5)
        assertTrue("the longest read took ${beside.max()} ms", beside.max() < 5_000)
    }

    /** What a suggestion reads at each reading: the 38 hours of boluses, basal and carbs, and the profile. */
    private fun suggestionRows(store: Rows, end: String) {
        val near = listOf("datetime('$end', '-38 hours')", "datetime('$end')").joinToString(" and ", "t between ")
        store.rows("select seq_num, t, insulin, carbs, requested_insulin from bolus_events where $near and insulin > 0 order by t", emptyList())
        assertTrue(store.rows("select seq_num, basal_rate from basal_events where $near and basal_rate is not null", emptyList()).size > 100)
        store.rows("select t, grams from carb_entries where $near and grams > 0 order by t", emptyList())
        store.rows("select segments_json, captured_at from profile_settings where idp = active_idp order by captured_at desc limit 1", emptyList())
    }

    private fun said(ms: List<Long>) = ms.sorted().let { "${it.size} reads, middle ${it[it.size / 2]} ms, longest ${it.last()} ms" }

    private companion object {
        const val TAG = "StoreReadsDeviceTest"
    }
}
