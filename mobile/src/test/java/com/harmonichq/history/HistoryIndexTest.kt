package com.harmonichq.history

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.history.BadHistory.Companion.SID
import com.harmonichq.history.HistoryFile.State
import com.harmonichq.history.HistoryFile.Why
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogTable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime
import java.util.Collections

/** The pump history's index by record type (#405): an update keeps every record, and only the reads by type use it. Every record is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HistoryIndexTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val bad = BadHistory(context)
    private val db get() = HistoryLogDatabase.getDatabase(context)

    @Before fun setUp() = BadHistory.newProcess()
    @After fun tearDown() = BadHistory.newProcess()

    private fun <T> file(use: (SQLiteDatabase) -> T): T =
        SQLiteDatabase.openDatabase(bad.file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING).use(use)

    /** Every column of every record. */
    private fun SQLiteDatabase.records(): List<String> =
        rawQuery("SELECT seqId, pumpSid, typeId, hex(cargo), pumpTimeSec, pumpTime, addedTime FROM $HistoryLogTable ORDER BY pumpSid, seqId", null).use {
            buildList { while (it.moveToNext()) add((0 until it.columnCount).joinToString { i -> it.getString(i) }) }
        }

    /** The history the build before this one wrote, of two pumps, with no two records alike. */
    private fun before(): List<String> {
        bad.version4()
        return file { db ->
            for (pump in listOf(SID, 164)) for (seq in 1..300) {
                db.execSQL("INSERT INTO $HistoryLogTable VALUES (?, ?, ?, ?, ?, ?, ?)", arrayOf<Any>(seq, pump, 1 + seq % 7, ByteArray(26) { (seq + it + pump).toByte() }, 1000 + seq, 2000 + seq, 3000 + seq + pump))
            }
            db.records()
        }
    }

    @Suppress("DEPRECATION")
    private fun record(seqId: Long) = HistoryLogItem(seqId, SID, 20, ByteArray(26), 5000, LocalDateTime.now())

    @Test
    fun theUpdateKeepsEveryRecord() = runBlocking {
        val records = before()
        val mark = File(bad.file.path + ".whole").apply { createNewFile() }

        assertEquals(300L, db.historyLogDao().getCount(SID).first())
        assertEquals("open, and still whole", State.Open(), HistoryFile.state.value)
        assertTrue(mark.exists())
        db.historyLogDao().insert(record(301))
        assertEquals(301L, db.historyLogDao().getLatest(SID).first()!!.seqId)

        BadHistory.newProcess()
        file { db ->
            assertEquals(5, db.version)
            assertEquals(600, records.size)
            assertEquals(records, db.records().filterNot { it.startsWith("301, ") })
        }
    }

    @Test
    fun anUpdateThatFailsLeavesTheFileAsItWas() = runBlocking {
        val records = before()
        file { it.execSQL("CREATE INDEX $INDEX ON $HistoryLogTable (addedTime)") }

        assertEquals(0L, db.historyLogDao().getCount(SID).first())
        assertEquals(State.Unavailable(Why.CANNOT_OPEN), HistoryFile.state.value)

        BadHistory.newProcess()
        file { db ->
            assertEquals(4, db.version)
            assertEquals(records, db.records())
        }
    }

    /** With the pump first in the index, SQLite would use it for the reads by record number too, and go through the whole history for each. */
    @Test
    fun readsByTypeUseTheIndexAndReadsByNumberDoNot() = runBlocking {
        val ran = Collections.synchronizedList(mutableListOf<String>())
        val db = Room.inMemoryDatabaseBuilder(context, HistoryLogDatabase::class.java).allowMainThreadQueries()
            .setQueryCallback({ sql, _ -> ran += sql }, Runnable::run).build()
        val dao = db.historyLogDao()
        /** How SQLite does the read, without the placeholders' values: it plans without them. */
        fun plan(read: suspend () -> Unit): String {
            ran.clear()
            runBlocking { read() }
            val sql = ran.single { it.trimStart().startsWith("SELECT") && HistoryLogTable in it } // not Room's own
            return db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql").use {
                buildList { while (it.moveToNext()) add(it.getString(3)) }.joinToString("; ")
            }
        }
        try {
            mapOf<String, suspend () -> Unit>(
                "all of a type" to { dao.getAllForType(SID, 20).first() },
                "newest of a type" to { dao.getLatestForType(SID, 20).first() },
                "newest few of a type" to { dao.getLatestItemsForType(SID, 20, 5).first() },
                "newest few of types" to { dao.getLatestItemsForTypes(SID, listOf(20, 279), 5).first() },
                "newest of types before" to { dao.getLatestForTypesBefore(SID, listOf(33, 61), 9).first() },
                "a type in a range" to { dao.getRangeForType(SID, 20, 1, 9).first() },
                "types since" to { dao.getItemsForTypesSince(SID, listOf(20, 279), 9).first() },
                "types added after" to { dao.getItemsForTypesAddedAfter(SID, listOf(20, 279), LocalDateTime.now()).first() },
            ).forEach { (what, read) ->
                val plan = plan(read)
                assertTrue("$what: $plan", "INDEX $INDEX (typeId=? AND pumpSid=?" in plan)
            }
            mapOf<String, suspend () -> Unit>(
                "count" to { dao.getCount(SID).first() },
                "count in a range" to { dao.getCount(SID, 1, 9).first() },
                "count above" to { dao.getCountAboveSeqId(SID, 1).first() },
                "numbers in a range" to { dao.getAllIds(SID, 1, 9) },
                "all" to { dao.getAll(SID).first() },
                "range" to { dao.getRange(SID, 1, 9).first() },
                "newest" to { dao.getLatest(SID).first() },
                "oldest" to { dao.getOldest(SID).first() },
            ).forEach { (what, read) ->
                val plan = plan(read)
                assertTrue("$what: $plan", "INDEX sqlite_autoindex_${HistoryLogTable}_1" in plan && INDEX !in plan)
            }
        } finally {
            db.close()
        }
    }

    private companion object {
        /** Room's name for it. */
        const val INDEX = "index_${HistoryLogTable}_typeId_pumpSid_seqId"
    }
}
