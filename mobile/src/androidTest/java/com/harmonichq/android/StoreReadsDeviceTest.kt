package com.harmonichq.android

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.Rows
import com.harmonichq.data.StoreReads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.concurrent.thread

/**
 * The app's reads of the engine's live store through Android's own Python (#230), on harmonic-data's test
 * store: the values Android's SQLite reads, and soon enough while an analysis runs. It replaces the store, so it runs on an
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
        putStore(store)
    }

    private fun putStore(to: File) = InstrumentationRegistry.getInstrumentation().context.assets.open("harmonic.sqlite").use { from -> to.outputStream().use(from::copyTo) }

    @Test
    fun everyValueIsTheOneAndroidReads() {
        val apart = File(context.cacheDir, "apart.sqlite").also(::putStore) // never the live one
        SQLiteDatabase.openDatabase(apart.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            fun android(sql: String) = db.rawQuery(sql, null).use { c ->
                buildList {
                    while (c.moveToNext()) add(List(c.columnCount) { i ->
                        when (c.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> null
                            Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                            Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                            else -> c.getString(i)
                        }
                    })
                }
            }
            StoreReads.read(context) { read ->
                val tables = android("select name from sqlite_master where type = 'table' and name not like 'sqlite_%'").map { it[0] as String }
                assertTrue(tables.containsAll(listOf("bolus_events", "basal_events", "carb_entries", "profile_settings")))
                for (table in tables) assertEquals(table, android("select * from $table"), read.rows("select * from $table", emptyList()))
            }
        }
    }

    @Test
    fun aReadAnswersWhileAnAnalysisRuns() {
        var started = SystemClock.elapsedRealtime()
        StoreReads.read(context) { it.rows("select 1", emptyList()) }
        Log.i(TAG, "first read, Python's start included: ${SystemClock.elapsedRealtime() - started} ms")
        val end = StoreReads.read(context) { it.rows("select max(t) from basal_events", emptyList()) }.single().single() as String
        fun timed(): Long {
            started = SystemClock.elapsedRealtime()
            StoreReads.read(context) { suggestionRows(it, end) }
            return SystemClock.elapsedRealtime() - started
        }
        val alone = List(20) { timed() }
        val python = Python.getInstance()
        python.getModule("harmonic_data.stopping").callAttr("allow", true)
        val beside = ArrayList<Long>()
        val analysis = thread {
            python.getModule("harmonic_data.server").callAttr("read", store.path)
            for (days in listOf(14, 30, 90)) python.getModule("harmonic_data.answers").callAttr("basal", store.path, days)
            python.getModule("harmonic_data.answers").callAttr("overview", store.path)
        }
        val from = SystemClock.elapsedRealtime()
        while (analysis.isAlive) {
            beside += timed()
            Thread.sleep(50)
        }
        Log.i(TAG, "alone ${said(alone)}; beside ${SystemClock.elapsedRealtime() - from} ms of analysis ${said(beside)}")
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
