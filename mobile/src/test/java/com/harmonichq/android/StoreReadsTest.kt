package com.harmonichq.android

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.StoreReads
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.RandomAccessFile

/** Reads of the engine's live store (#230). Every row is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class StoreReadsTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val store = HarmonicData.storeFile(app)

    @Before
    fun setUp() {
        SQLiteDatabase.openOrCreateDatabase(store, null).use { db ->
            db.execSQL("create table watch_carbs (request text)")
            db.execSQL("create table profile_settings (captured_at text, idp integer, active_idp integer, segments_json text)")
            db.execSQL("with recursive n(i) as (select 1 union all select i + 1 from n where i < 5000) insert into watch_carbs select hex(randomblob(20)) from n")
        }
    }

    @Test
    fun `a store that reads as damaged fails the read and is left as it is`() {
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
        val before = store.readBytes()
        assertThrows(Exception::class.java) { HarmonicData.watchCarbsTaken(app) }
        assertThrows(Exception::class.java) { StoreReads.read(app) { it.rows("select * from watch_carbs", emptyList()) } }
        assertNull(AdvisorHistory.profile(app))
        assertNull(AdvisorHistory.scheduledRate(app, 596_966_400L))
        assertArrayEquals(before, store.readBytes())
    }
}
