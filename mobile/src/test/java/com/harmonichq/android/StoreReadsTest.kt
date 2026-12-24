package com.harmonichq.android

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.OpenStore
import com.harmonichq.data.StoreReads
import com.harmonichq.suggestions.PumpLog
import com.harmonichq.suggestions.PumpRecord
import com.harmonichq.suggestions.SuggestionHistory
import com.harmonichq.suggestions.SuggestionInputs
import com.harmonichq.suggestions.SuggestionLimits
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** The app's reads of the engine's live store (#230), by the Python the app reads it with. Every history is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class StoreReadsTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val store = HarmonicData.storeFile(app)
    private val madeUp = System.getProperty("harmonic.testStores")!!.split(File.pathSeparator).map(::File)

    @Before
    fun setUp() {
        mockk<Runnable>() // before the first database: the tests after this could not attach mockk to this JVM
    }

    @After
    fun tearDown() = StoreOnAndroid.use()

    private fun write(work: (SQLiteDatabase) -> Unit) = SQLiteDatabase.openOrCreateDatabase(store, null).use(work)

    private fun <T> SQLiteDatabase.each(sql: String, row: (android.database.Cursor) -> T): List<T> =
        rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) add(row(c)) } }

    /** Both reads of the store, before #230 and now: each query gives the same rows, or this fails. */
    private inner class Both : OpenStore {
        val before = StoreOnAndroid.open(app)
        val now = StoreInPython(app)
        var rows = 0
        override fun rows(sql: String, args: List<String>) = now.rows(sql, args).also {
            assertEquals(sql, before.rows(sql, args), it)
            rows += it.size
        }
        override fun close() {
            before.close()
            now.close()
        }
    }

    @Test
    fun `every value in the made-up histories reads as it did`() {
        for (history in madeUp) {
            history.copyTo(store, overwrite = true)
            Both().use { both ->
                val tables = both.rows("select name from sqlite_master where type = 'table' and name not like 'sqlite_%'", emptyList()).map { it[0] as String }
                assertTrue(tables.containsAll(listOf("bolus_events", "basal_events", "carb_entries", "profile_settings")))
                // Android puts a table of its own in a store it opens to write; nothing here opened it so.
                assertFalse("android_metadata" in tables)
                for (table in tables) both.rows("select * from $table", emptyList())
                assertTrue("${both.rows} rows", both.rows > 5_000)
            }
        }
    }

    @Test
    fun `the rules are given the inputs they were`() {
        madeUp.first().copyTo(store, overwrite = true)
        val log = HashMap<Long, PumpRecord>()
        write { db ->
            // The made-up history numbers its boluses apart from its basal; the pump numbers all its records in order.
            db.execSQL("create temp table numbered as select kind, seq, 100000000 + row_number() over (order by t, seq) as n from (select 'bolus' as kind, seq_num as seq, t from bolus_events union all select 'basal', seq_num, t from basal_events)")
            for (kind in listOf("bolus", "basal")) db.execSQL("update ${kind}_events set seq_num = (select n from numbered where kind = '$kind' and seq = seq_num)")
            fun sec(t: String) = LocalDateTime.parse(t, STORE_TIME).toEpochSecond(ZoneOffset.UTC) - 1199145600L
            db.each("select seq_num, t, insulin, requested_insulin, carbs from bolus_events") {
                log[it.getLong(0)] = PumpRecord(PumpRecord.Kind.BOLUS, sec(it.getString(1)), it.getDouble(2), requested = it.getDouble(3), carbs = it.getDouble(4))
            }
            // Without the profile's rate, so that each asks the store for the one scheduled then.
            db.each("select seq_num, t, basal_rate from basal_events") { log[it.getLong(0)] = PumpRecord(PumpRecord.Kind.BASAL, sec(it.getString(1)), it.getDouble(2)) }
        }
        fun inputs(open: OpenStore, now: Instant): Result<SuggestionInputs> = open.use { store ->
            val pumpNow = now.epochSecond - 1199145600L
            val from = { wall: LocalDateTime -> wall.toEpochSecond(ZoneOffset.UTC) - 1199145600L }
            val given = PumpLog { wall -> log.filterValues { it.pumpTimeSec in from(wall)..pumpNow } }
            val measured = now - Duration.ofDays(10)
            val clock = PumpClock.unmeasured(ZoneOffset.UTC).measured(measured.epochSecond - 1199145600L, measured).measured(pumpNow, now)
            SuggestionHistory.inputsNow(store::rows, given, clock, now, emptyList(), SuggestionLimits(10.0, 120))
        }
        val end = Instant.parse("2026-12-20T12:00:00Z")
        val worked = (0L..60L).mapNotNull { back ->
            val now = end - Duration.ofHours(4 * back)
            write { it.execSQL("delete from bolus_events where t > '${LocalDateTime.ofInstant(now, ZoneOffset.UTC).format(STORE_TIME)}'"); it.execSQL("delete from basal_events where t > '${LocalDateTime.ofInstant(now, ZoneOffset.UTC).format(STORE_TIME)}'") }
            val before = inputs(StoreOnAndroid.open(app), now)
            val both = Both()
            assertEquals("$now", before.toString(), inputs(both, now).toString())
            before.getOrNull()
        }
        assertTrue("${worked.size} worked out", worked.size > 40)
        assertTrue(worked.any { it.carbs.isNotEmpty() } && worked.all { it.basal.isNotEmpty() } && worked.any { it.boluses.isNotEmpty() })
    }

    @Test
    fun `the profile, a scheduled rate and the watch's carbs read as they did`() {
        for (history in madeUp) {
            history.copyTo(store, overwrite = true)
            write { it.execSQL("create table if not exists watch_carbs (request text primary key, entry integer)"); it.execSQL("insert into watch_carbs values ('w-é-1', 1), ('w\"2', 2)") }
            fun answers() = listOf(AdvisorHistory.profile(app), AdvisorHistory.scheduledRate(app, 598_000_000L), HarmonicData.watchCarbsTaken(app))
            StoreOnAndroid.use()
            val before = answers()
            StoreReads.open = { Both() }
            assertEquals(before, answers())
            assertNotNull(before.first())
            assertEquals(setOf("w-é-1", "w\"2"), before.last())
        }
    }

    @Test
    fun `a read sees the store at one moment, whatever is written meanwhile`() {
        write { it.execSQL("pragma user_version = 1") }
        SQLiteDatabase.openDatabase(store.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING).use { db ->
            db.execSQL("create table carbs (grams real)")
            StoreReads.open = ::StoreInPython
            StoreReads.read(app) { read ->
                assertEquals(listOf(listOf(0L)), read.rows("select count(*) from carbs", emptyList()))
                db.execSQL("insert into carbs values (15.0)")
                assertEquals(listOf(listOf(0L)), read.rows("select count(*) from carbs", emptyList()))
            }
            assertEquals(listOf(listOf(15.0)), StoreReads.read(app) { it.rows("select grams from carbs", emptyList()) })
        }
    }

    @Test
    fun `a store that reads as damaged fails the read and is left as it is`() {
        madeUp.first().copyTo(store, overwrite = true)
        RandomAccessFile(store, "rw").use { f ->
            f.seek(4096) // past the header, so that it opens
            f.write(ByteArray((f.length() - 4096).toInt()) { 0x5a })
        }
        assertLeftAsItIs()
    }

    @Test
    fun `a store that is no database fails the read and is left as it is`() {
        store.writeText("not a database ".repeat(1000))
        assertLeftAsItIs()
    }

    private fun assertLeftAsItIs() {
        StoreReads.open = ::StoreInPython
        val before = store.readBytes()
        assertThrows(Exception::class.java) { HarmonicData.watchCarbsTaken(app) }
        assertNull(AdvisorHistory.profile(app))
        assertNull(AdvisorHistory.scheduledRate(app, 596_966_400L))
        assertArrayEquals(before, store.readBytes())
    }

    @Test
    fun `a store that is not there is not made`() {
        store.delete()
        StoreReads.open = ::StoreInPython
        assertThrows(Exception::class.java) { StoreReads.read(app) { it.rows("select 1", emptyList()) } }
        assertFalse(store.exists())
    }

    @Test
    fun `an answer that comes too late is no answer`() {
        madeUp.first().copyTo(store, overwrite = true)
        var late = 9_000L
        StoreReads.open = { context ->
            val open = StoreOnAndroid.open(context)
            object : OpenStore by open {
                override fun rows(sql: String, args: List<String>) = open.rows(sql, args).also { SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + late) }
            }
        }
        assertNotNull(AdvisorHistory.profile(app))
        late = 11_000L
        assertNull(AdvisorHistory.profile(app))
    }

    private companion object {
        val STORE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
