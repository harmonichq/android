package com.harmonichq.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The whole path on Android's own Python, where there is no zone database: made-up
 * pump history in ControlX2's history log, written by [HarmonicData.start], then
 * compared with a copy of itself, then carbs logged.
 */
@RunWith(AndroidJUnit4::class)
class HarmonicDataDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun basal(seq: Long, pumpTimeSec: Long, delivered: Int): HistoryLogItem {
        val b = ByteArray(26)
        fun put(at: Int, v: Long, n: Int) = repeat(n) { b[at + it] = (v shr (8 * it)).toByte() }
        put(0, 279, 2); put(2, pumpTimeSec, 4); put(6, seq, 4)
        put(10, 3, 2); put(14, delivered.toLong(), 2); put(16, 600, 2)
        return HistoryLogItem(seq, PUMP, 279, b, pumpTimeSec, LocalDateTime.now())
    }

    @Test
    fun pumpHistoryReachesTheStoreAndMatchesItselfAndCarbsAreLogged() = runBlocking {
        val store = HarmonicData.storeFile(context)
        store.parentFile!!.listFiles()!!.forEach { it.delete() }
        context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(context, HistoryLogDatabase::class.java).build()
        val repo = HistoryLogRepo(db.historyLogDao())
        // 2026-12-01 08:00 on the pump's clock, then every five minutes.
        val start = 596_966_400L
        (0 until 12).forEach { repo.insert(basal(5_000L + it, start + 300L * it, 800 + it)) }

        val carbWrites = HarmonicData.carbWrites.value
        HarmonicData.start(context, repo, readSettings = { error("no pump in this test") }) { PUMP }
        val deadline = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < deadline &&
            !context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE).contains("pumpSyncedThroughSec")) {
            Thread.sleep(200)
        }
        HarmonicData.stop()

        val export = File(context.cacheDir, "export.sqlite")
        store.copyTo(export, overwrite = true)
        val report = HarmonicData.compareWithWebsite(context, export, repo)
        assertTrue(report.text, report.ok)
        val basalLine = report.text.lines().first { it.startsWith("basal_events") }
        assertEquals(listOf("12", "12", "0", "0", "0"), basalLine.split(Regex("\\s+")).takeLast(5))

        // Each change to the carb log is told of, and the sync above was none.
        assertEquals(carbWrites, HarmonicData.carbWrites.value)
        HarmonicData.takeOutCarbs(context, HarmonicData.logCarbs(context, System.currentTimeMillis(), 10.0))
        assertEquals(carbWrites + 2, HarmonicData.carbWrites.value)
        val id = HarmonicData.logCarbs(context, System.currentTimeMillis(), 25.0)
        assertTrue(id > 0)
        assertEquals(carbWrites + 3, HarmonicData.carbWrites.value)
        // The watch's, from three days ago: each once, on the phone's wall clock then, and not again once taken out.
        val eaten = System.currentTimeMillis() / 1000 * 1000 - 3 * 86_400_000L
        val watch = listOf(HarmonicData.WatchCarbs("w1", eaten, 20), HarmonicData.WatchCarbs("w2", eaten + 60_000, 5))
        fun logged() = SQLiteDatabase.openDatabase(store.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("select t, grams, id from carb_entries where id > $id order by id", null).use { c ->
                buildList { while (c.moveToNext()) add(Triple(c.getString(0), c.getDouble(1), c.getLong(2))) }
            }
        }
        fun wall(ms: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        assertEquals(emptySet<String>(), HarmonicData.watchCarbsTaken(context))
        HarmonicData.logWatchCarbs(context, watch)
        assertEquals(listOf(wall(eaten) to 20.0, wall(eaten + 60_000) to 5.0), logged().map { it.first to it.second })
        assertEquals(setOf("w1", "w2"), HarmonicData.watchCarbsTaken(context))
        assertEquals(carbWrites + 4, HarmonicData.carbWrites.value)
        HarmonicData.takeOutCarbs(context, logged().first().third)
        HarmonicData.logWatchCarbs(context, watch)
        assertEquals(listOf(5.0), logged().map { it.second })
        assertEquals("nothing new was logged", carbWrites + 5, HarmonicData.carbWrites.value)
        // Carbs logged on the phone that the website lacks: the move refuses and writes nothing.
        val moved = HarmonicData.moveHistory(context, export)
        assertFalse(moved.text, moved.ok)
        assertTrue(moved.text, moved.text.contains("REFUSED: the phone's carb_entries"))
        db.close()
    }

    /** The settings are read right after the pump's history is stored, so that read says when to look. */
    private fun readyAfterASync(repo: HistoryLogRepo): Boolean = runBlocking {
        val ready = CompletableDeferred<Boolean>()
        HarmonicData.start(context, repo, readSettings = { ready.complete(HarmonicData.pumpHistoryReady); error("no pump in this test") }) { PUMP }
        withTimeout(60_000) { ready.await() }.also { HarmonicData.stop() }
    }

    @Test
    fun pumpHistoryIsReadyOnceItsRecordsAreInTheStore() = runBlocking {
        context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE).edit().clear().commit()
        val db = HistoryLogDatabase.getDatabase(context)
        db.clearAllTables()
        val repo = HistoryLogRepo(db.historyLogDao())
        assertFalse("an empty history", readyAfterASync(repo))
        repo.insert(basal(5_000, 596_966_400L, 800))
        com.harmonichq.history.HistoryFile.fetched(lacking = false, recent = false, com.harmonichq.history.HistoryFile.failedWrites)
        assertTrue("a stored history", readyAfterASync(repo))
        db.clearAllTables()
    }

    private companion object {
        const val PUMP = 7
    }
}
