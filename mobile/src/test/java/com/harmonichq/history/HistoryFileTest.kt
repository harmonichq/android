package com.harmonichq.history

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper.Callback
import androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.history.BadHistory.Companion.SID
import com.harmonichq.history.HistoryFile.State
import com.harmonichq.history.HistoryFile.Why
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/** Pump history as the app reads it, over files that cannot be used (#179). Every record is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HistoryFileTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val bad = BadHistory(context)
    private val db get() = HistoryLogDatabase.getDatabase(context)
    private val repo get() = HistoryLogRepo(db.historyLogDao())

    @Before fun setUp() = BadHistory.newProcess()
    @After fun tearDown() = BadHistory.newProcess()

    @Suppress("DEPRECATION")
    private fun record(seqId: Long, cargo: ByteArray = ByteArray(26)) =
        HistoryLogItem(seqId, SID, 20, cargo, 1000, LocalDateTime.now())

    /** History is empty, and a record stored now reaches a query already watching for it. */
    private fun assertStartsEmptyAndWorks() = runBlocking {
        assertEquals(0L, repo.getCount(SID).first())
        val watching = async { withTimeout(10_000) { repo.getLatest(SID).first { it != null } } }
        repo.insert(record(7))
        assertEquals(7L, watching.await()!!.seqId)
    }

    @Test
    fun aGoodFileIsReadAsBefore() = runBlocking {
        bad.good(rows = 3)
        assertEquals(3L, repo.getCount(SID).first())
        assertEquals("not known to be whole before a fetch", State.Open(whole = false), HistoryFile.state.value)
        BadHistory.fetched()
        assertEquals(State.Open(), HistoryFile.state.value)
    }

    private fun assertLeftAloneAndKeptInMemory(why: Why) {
        val before = bad.file.takeIf { it.isFile }?.readBytes()
        assertStartsEmptyAndWorks()
        assertEquals(State.Unavailable(why), HistoryFile.state.value)
        if (before != null) assertArrayEquals(before, bad.file.readBytes())
        assertTrue(bad.setAside.isEmpty())
    }

    @Test fun aNewerVersionsFileIsLeftAlone() { bad.newer(); assertLeftAloneAndKeptInMemory(Why.NEWER_VERSION) }
    @Test fun aFileThatFailsToUpgradeIsLeftAlone() { bad.failsToUpgrade(); assertLeftAloneAndKeptInMemory(Why.CANNOT_OPEN) }
    @Test fun aFileThatFailsAsItOpensIsLeftAlone() { bad.failsAsItOpens(); assertLeftAloneAndKeptInMemory(Why.CANNOT_OPEN) }
    @Test fun aFileThatCannotOpenIsLeftAlone() { bad.cannotOpen(); assertLeftAloneAndKeptInMemory(Why.CANNOT_OPEN) }

    @Test
    fun theFileIsTriedOncePerStartAndOpensAtTheFirstStartThatCan() = runBlocking {
        bad.newer()
        assertEquals(0L, repo.getCount(SID).first())
        bad.file.delete()
        bad.good(rows = 3)

        repeat(3) { assertEquals(0L, repo.getCount(SID).first()) }

        BadHistory.newProcess()
        assertEquals(3L, repo.getCount(SID).first())
        assertEquals("what was kept in memory is not in the file", State.Open(whole = false), HistoryFile.state.value)
    }

    private fun assertSetAsideAndStartedAgain() {
        val size = bad.file.length()
        assertStartsEmptyAndWorks()
        val kept = bad.setAside.single()
        assertTrue("kept whole", kept.length() >= size)
        assertEquals(State.Open(damaged = kept, whole = false), HistoryFile.state.value)

        BadHistory.newProcess()
        runBlocking { assertEquals(7L, repo.getLatest(SID).first()!!.seqId) }
        assertEquals("the kept file is still named", State.Open(damaged = kept, whole = false), HistoryFile.state.value)
        BadHistory.fetched()
        assertEquals(State.Open(damaged = kept), HistoryFile.state.value)
    }

    @Test
    fun aFileThatIsNotADatabaseIsSetAside() {
        bad.notADatabase()
        val before = bad.file.readBytes()
        assertSetAsideAndStartedAgain()
        assertArrayEquals(before, bad.setAside.single().readBytes())
    }

    @Test fun aFileWithADamagedPageIsSetAside() { bad.damagedPage(); assertSetAsideAndStartedAgain() }
    @Test fun aFileFoundDamagedByTheUpdateIsSetAside() { bad.damagedBeforeTheUpdate(); assertSetAsideAndStartedAgain() }

    private fun failToStore(seqId: Long) {
        bad.diskFull(db, true)
        assertThrows(SQLiteException::class.java) { runBlocking { repo.insert(record(seqId, ByteArray(200_000))) } }
        bad.diskFull(db, false)
    }

    @Test
    fun historyIsUnavailableUntilAFetchHasEveryRecord(): Unit = runBlocking {
        repo.insert(record(1))
        BadHistory.fetched()
        val failed = HistoryFile.failedWrites
        failToStore(2)
        assertEquals(State.Unavailable(Why.CANNOT_WRITE), HistoryFile.state.value)
        assertEquals(failed + 1, HistoryFile.failedWrites)

        repo.insert(record(3))
        BadHistory.fetched(lacking = true)
        assertEquals("record 2 is still missing", State.Unavailable(Why.CANNOT_WRITE), HistoryFile.state.value)
        repo.insert(record(2))
        HistoryFile.fetched(lacking = false, recent = false, failedBefore = failed)
        assertEquals("a fetch in which a record failed", State.Unavailable(Why.CANNOT_WRITE), HistoryFile.state.value)
        BadHistory.fetched()
        assertEquals(State.Open(), HistoryFile.state.value)
    }

    @Test
    fun missingRecordsAreRememberedAcrossRestarts(): Unit = runBlocking {
        repo.insert(record(1))
        BadHistory.fetched()
        failToStore(2)
        repeat(2) {
            BadHistory.newProcess()
            assertEquals(1L, repo.getCount(SID).first())
            assertEquals(State.Open(whole = false), HistoryFile.state.value)
        }
        BadHistory.fetched()
        assertEquals(State.Open(), HistoryFile.state.value)
        BadHistory.newProcess()
        repo.getCount(SID).first()
        assertEquals(State.Open(), HistoryFile.state.value)
    }

    /** A record the pump no longer has must not keep history from being used for good, nor a recent one be given up. */
    @Test
    fun oldRecordsAskedForThreeTimesInVainAreGoneAndRecentOnesAreNot(): Unit = runBlocking {
        repo.insert(record(1))
        failToStore(2)
        repeat(10) { BadHistory.fetched(lacking = true, recent = true) }
        assertEquals(State.Unavailable(Why.CANNOT_WRITE), HistoryFile.state.value)
        repeat(2) {
            BadHistory.fetched(lacking = true)
            assertEquals(State.Unavailable(Why.CANNOT_WRITE), HistoryFile.state.value)
        }
        BadHistory.fetched(lacking = true)
        assertEquals(State.Open(), HistoryFile.state.value)
    }

    /** As when a query meets damage while the app runs, and the next one starts the file again. */
    @Test
    fun openingTheFileAgainDoesNotBringBackARecordThatFailed(): Unit = runBlocking {
        val helper = HistoryFile.create(Configuration.builder(context).name("other").callback(object : Callback(1) {
            override fun onCreate(db: SupportSQLiteDatabase) {}
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }).build())
        helper.writableDatabase
        assertThrows(SQLiteException::class.java) { runBlocking { HistoryFile.writing { throw SQLiteException("made up") } } }

        helper.close()
        helper.writableDatabase
        assertEquals(State.Unavailable(Why.CANNOT_WRITE), HistoryFile.state.value)

        BadHistory.fetched()
        assertEquals(State.Open(), HistoryFile.state.value)
        helper.close()
    }
}
