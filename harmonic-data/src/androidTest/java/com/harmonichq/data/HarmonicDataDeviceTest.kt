package com.harmonichq.data

import android.content.Context
import android.os.StatFs
import android.system.Os
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harmonichq.data.store.LiveStore
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The whole path on Android: made-up
 * pump history in ControlX2's history log, written by [HarmonicData.start], then
 * read back, then carbs logged.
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
    fun pumpHistoryReachesTheStoreAndCarbsAreLogged() = runBlocking {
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
            !context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE).contains("pumpAddedThroughMs")) {
            Thread.sleep(200)
        }
        HarmonicData.stop()

        val written = StoreReads.read(context) { it.rows("select seq_num, t, basal_rate from basal_events order by seq_num", emptyList()) }
        assertEquals(12, written.size)
        assertEquals(listOf(5_000L, "2026-12-01 08:00:00", 0.8), written.first())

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
        fun logged() = StoreReads.read(context) { it.rows("select t, grams, id from carb_entries where id > $id order by id", emptyList()) }
            .map { (t, grams, entry) -> Triple(t as String, grams as Double, entry as Long) }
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

    /** The phone is full when Python is to hand the history over (#230), and has room again some syncs later. */
    @Test
    fun pumpHistoryKeptWhileThePhoneWasFullGoesInWithoutAGap() = runBlocking {
        val store = HarmonicData.storeFile(context)
        store.parentFile!!.listFiles()!!.forEach { it.delete() }
        // Insights of an earlier test can still have the file it was given. Its room comes back at the end of that, and must not while the phone is to be full.
        fun held() = File("/proc/self/fd").listFiles()!!.mapNotNull { runCatching { Os.readlink(it.path) }.getOrNull() }.any { store.name in it }
        withTimeout(60_000) { while (held()) delay(50) }
        context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE).edit().clear().commit()
        InstrumentationRegistry.getInstrumentation().context.assets.open("harmonic.sqlite").use { from -> store.outputStream().use(from::copyTo) }
        fun seqs() = StoreReads.read(context) { it.rows("select seq_num from basal_events order by seq_num", emptyList()) }.map { it.single() as Long }
        val before = seqs()
        val first = before.last() + 1
        val db = Room.inMemoryDatabaseBuilder(context, HistoryLogDatabase::class.java).build()
        val repo = HistoryLogRepo(db.historyLogDao())
        suspend fun pump(records: IntRange) = records.forEach { repo.insert(basal(first + it, 596_966_400L + 300L * it, 800 + it)) }

        val filler = File(context.filesDir, "filler")
        try {
            RandomAccessFile(filler, "rw").use {
                val left = store.length() / 2 // not enough for the copy
                Os.posix_fallocate(it.fd, 0, StatFs(context.filesDir.path).availableBytes - left)
            }
            for (sync in 0..2) {
                pump(sync * 4 until sync * 4 + 4)
                readyAfterASync(repo)
                assertEquals("nothing is written, and it can be read", before, seqs())
                assertFalse(LiveStore.savedCopy(context).exists())
            }
        } finally {
            filler.delete()
        }
        pump(12..15)
        readyAfterASync(repo)
        assertEquals(before + (0L..15L).map { first + it }, seqs())
        assertTrue(LiveStore.savedCopy(context).length() > 0)
        db.close()
    }

    private companion object {
        const val PUMP = 7
    }
}
