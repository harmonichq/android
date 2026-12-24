package com.harmonichq.data.store

import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonObject
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.StoreReads
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/**
 * Kotlin's writer on Android itself, with the phone's SQLite and the app's Python: what `StoreWriterTest` holds it to on a Mac. Everything here
 * is made up. No file is ever open in both copies of SQLite at once.
 */
@RunWith(AndroidJUnit4::class)
class StoreWriterDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private val folder = File(context.filesDir, "store-writer")

    @Before
    fun empty() {
        folder.deleteRecursively()
        folder.mkdirs()
        HarmonicData.storeFile(context).parentFile!!.listFiles()!!.forEach { it.delete() }
    }

    private fun asset(name: String, to: File): File = to.also { file -> assets.open(name).use { from -> file.outputStream().use { from.copyTo(it) } } }

    /** The build unpacks a .gz among the assets, and drops the ending. */
    private fun forEachStory(run: (Int, JsonObject) -> Unit) = forEachStory(assets.open("stories.jsonl"), run)

    @Test
    fun everyTableIsAsPythonLeavesItAfterEveryWrite() {
        var steps = 0
        forEachStory { n, story ->
            val file = File(folder, "$n.sqlite").also { makeStore(it, story) }
            val expected = Tables().apply { take(story["before"]) }
            story.steps.forEachIndexed { i, step ->
                expected.take(step["left"])
                StoreWriter.open(file).use { it.call(step) }
                assertSame("story $n, step $i, ${step.name}", expected, read(file))
                steps++
            }
            file.delete()
        }
        Log.i("StoreWriterDeviceTest", "$steps writes, SQLite ${StoreFile.open(File(folder, "version.sqlite")).use { it.rows("SELECT sqlite_version()") }}")
        assertTrue("$steps", steps > 500)
    }

    @Test
    fun pythonAnswersAndGoesOnFromWhatKotlinWrote() {
        val done = HashSet<String>()
        val (server, feed) = listOf("server", "feed").map { HarmonicData.python(context).getModule("harmonic_data.$it") }
        forEachStory { _, story ->
            val name = story["name"].asString
            if (name !in setOf("new", "long", "decided")) return@forEachStory
            val kotlins = File(folder, "kotlin-$name.sqlite").also { if (name != "new") asset("$name-before.sqlite", it) }
            for (step in story.steps) StoreWriter.open(kotlins).use { it.call(step) }
            val both = listOf(kotlins, asset("$name.sqlite", File(folder, "python-$name.sqlite")))
            for (file in both) feed.callAttr("record_glucose", file.path, "America/Denver", """[{"t": "2027-01-02 08:00:00", "mgdl": 120, "moment": 1798902000}]""", "[[1798902000, -25200]]")
            assertSame("$name, after Python's write", read(both[1]), read(both[0]))
            // The engine looks at the watched changes, and so works out what Insights is made of, and writes what it found.
            for (file in both) server.callAttr("follow", file.path)
            // The moments of each look are the emulator's own clock, and the two are seconds apart.
            val moment = Regex("\"(recorded_at|first_observed_at|captured_at)\": ?\"${LocalDate.now()} [^\"]*\"")
            fun looked(file: File) = read(file).also { tables ->
                tables["follow_up_records"]?.let { t -> tables["follow_up_records"] = Table(t.sql, t.rows.mapTo(HashSet()) { it.dropLast(1) + (it.last() as String).replace(moment, "\"$1\":\"\"") }) }
            }
            assertSame("$name, after Python's look", looked(both[1]), looked(both[0]))
            done += name
        }
        assertEquals(setOf("new", "long", "decided"), done)
    }

    /** Android keeps several connections, each with its own setting, and its own is weaker. A transaction holds the one that writes. */
    @Test
    fun whatIsWrittenOutlivesADeadBattery() {
        val file = File(folder, "synchronous.sqlite")
        StoreFile.open(file).use { store ->
            val setting = StoreFile::class.java.getDeclaredField("db").apply { isAccessible = true }.get(store).let { it as SQLiteDatabase }.run {
                beginTransactionNonExclusive()
                try { DatabaseUtils.longForQuery(this, "PRAGMA synchronous", null) } finally { endTransaction() }
            }
            assertEquals("FULL", 2, setting)
        }
    }

    @Test
    fun anOlderHistoryIsHandedOverAndKotlinGoesOn() = runBlocking {
        val file = asset("harmonic.sqlite", HarmonicData.storeFile(context))
        onAndroid(file) { db ->
            for (column in listOf("isf", "target_bg", "carb_ratio")) db.execSQL("ALTER TABLE bolus_events DROP COLUMN $column")
            db.execSQL("DROP TABLE recorded_data_revision")
            db.version = 392
        }
        assertThrows(IllegalStateException::class.java) { StoreWriter.open(file) }

        // Its first read is still through Python, and the first write has Python hand it over.
        HarmonicData.prefs(context).edit().clear().commit()
        val readings = StoreReads.read(context) { it.rows("select count(*) from cgm_readings", emptyList()) }.single().single() as Long
        val entry = HarmonicData.logCarbs(context, System.currentTimeMillis(), 10.0)
        assertEquals(readings, StoreReads.read(context) { it.rows("select count(*) from cgm_readings", emptyList()) }.single().single())
        val copy = read(LiveStore.savedCopy(context).copyTo(File(folder, "restored.sqlite")))
        assertEquals(readings.toInt(), copy.getValue("cgm_readings").rows.size)
        val now = read(file)
        assertEquals(listOf(entry), (now.getValue("carb_entries").rows - copy.getValue("carb_entries").rows).map { it[0] })

        // Python is not asked again: the copy stays as it is.
        val kept = LiveStore.savedCopy(context).lastModified()
        HarmonicData.takeOutCarbs(context, entry)
        assertEquals(kept, LiveStore.savedCopy(context).lastModified())
    }

    @Test
    fun aHistoryThatCannotBeHandedOverIsReadAndNotWritten() = runBlocking {
        HarmonicData.prefs(context).edit().clear().commit()
        val file = asset("harmonic.sqlite", HarmonicData.storeFile(context))
        val was = read(file)
        val blocked = File(LiveStore.savedCopy(context).path + ".part").apply { mkdirs() } // as a full disk: no copy can be made
        File(blocked, "in the way").writeText("made up")
        assertTrue(runCatching { HarmonicData.logCarbs(context, System.currentTimeMillis(), 10.0) }.isFailure)
        assertEquals(was.getValue("carb_entries").rows.size.toLong(), StoreReads.read(context) { it.rows("select count(*) from carb_entries", emptyList()) }.single().single())
        assertFalse(LiveStore.savedCopy(context).exists())
        blocked.deleteRecursively()
        assertTrue(HarmonicData.logCarbs(context, System.currentTimeMillis(), 10.0) > 0)
    }
}
