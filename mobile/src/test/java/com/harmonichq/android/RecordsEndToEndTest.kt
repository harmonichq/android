package com.harmonichq.android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.data.HarmonicData
import com.harmonichq.server.RecordsHttp
import com.harmonichq.server.Store
import com.harmonichq.server.Who
import com.harmonichq.sync.Pass
import com.harmonichq.sync.RecordsServer
import com.harmonichq.sync.SyncFailure
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The app's own history, in Android's SQLite, sent to the server as it runs at his home (#438). Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35])
class RecordsEndToEndTest {
    @get:Rule
    val dir = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun onPhone(sql: String) = SQLiteDatabase.openDatabase(HarmonicData.storeFile(context).path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(sql) }

    @Test
    fun theHistoryArrivesAndWhatChangesAfterIt() = Store(File(dir.root, "records.sqlite")).use { store ->
        RecordsHttp(store, 0, log = {}).use { http ->
            fun here(sql: String) = store.query(sql, most = 100, text = 10_000, seconds = 5)!!.second
            val entry = runBlocking { HarmonicData.logCarbs(context, Instant.now().toEpochMilli(), 15.0, "made up") }
            val recent = LocalDateTime.now(ZoneId.systemDefault()).minusHours(1).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            for (t in listOf("2026-03-01 00:00:00", "2026-03-31 23:55:00", recent)) onPhone("INSERT INTO cgm_readings (t, bg) VALUES ('$t', 120.5)")
            val sync = HarmonicRecords.sync(context, RecordsServer("http://127.0.0.1:${http.port}", store.newKey(Who.PHONE)))

            assertEquals(true, (sync.pass(all = true) as Pass.Done).sent > 0)
            assertEquals(listOf(listOf<Any?>("2026-03-01 00:00:00", 120.5), listOf<Any?>("2026-03-31 23:55:00", 120.5), listOf<Any?>(recent, 120.5)), here("SELECT t, bg FROM cgm_readings ORDER BY t"))
            assertEquals(listOf(listOf<Any?>(15.0, "made up")), here("SELECT grams, note FROM carb_entries"))
            assertEquals(Pass.Done(0), sync.pass(all = true))

            runBlocking { HarmonicData.changeCarbs(context, entry, 20.0) }
            // The month's carbs, and the history's two counts of its changes.
            assertEquals(Pass.Done(3), sync.pass(all = false))
            assertEquals(Pass.Done(0), sync.pass(all = false))
            assertEquals(listOf(listOf<Any?>(20.0)), here("SELECT grams FROM carb_entries"))

            // A pass that waits for the server holds up no write.
            val reached = CountDownLatch(1)
            val goOn = CountDownLatch(1)
            val passing = thread { sync.pass(all = true) { reached.countDown(); goOn.await(20, TimeUnit.SECONDS) } }
            assertEquals(true, reached.await(20, TimeUnit.SECONDS))
            runBlocking { withTimeout(5_000) { HarmonicData.logCarbs(context, Instant.now().toEpochMilli(), 5.0, "made up too") } }
            goOn.countDown()
            passing.join()

            store.newKey(Who.PHONE)
            assertEquals(Pass.Stopped(SyncFailure.KeyRefused), sync.pass(all = false))
        }
    }
}
