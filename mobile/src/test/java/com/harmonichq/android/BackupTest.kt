package com.harmonichq.android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.PreBolusRecord
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogTable
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

/** A copy of the app's files, and one put back (docs/adr/adr-452-drive-backup.md). Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BackupTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val zip = File(context.cacheDir, "made.zip")

    @Before
    fun setUp() = empty()

    @After
    fun tearDown() = empty()

    /** The app as a new phone has it. */
    private fun empty() {
        context.dataDir.walkBottomUp().filter(File::isFile).forEach { it.delete() }
    }

    private fun settings(name: String) = File(context.dataDir, "shared_prefs/$name.xml")
    private fun write(file: File, text: String) = file.apply { parentFile!!.mkdirs() }.writeText(text)
    private fun map(line: String) = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    $line\n</map>\n"
    private fun open(file: File) = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
    private fun rows(file: File, sql: String) = open(file).use { db -> db.rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) add((0 until c.columnCount).map { c.getString(it) }) } } }

    private val store get() = HarmonicData.storeFile(context)
    private val history = context.getDatabasePath(HistoryLogTable)
    private val log = File(context.filesDir, "harmonic-bolus/requests.log")
    private val preBoluses = PreBolusRecord.file(context)
    private val meals = File(context.filesDir, "harmonic-meals/runs.jsonl")

    private fun record(seq: Long) = HistoryLogItem(seq, 7, 279, ByteArray(26) { seq.toByte() }, 596_966_400L + seq, LocalDateTime.of(2026, 3, 10, 8, 0))

    /** Pump records, readings, settings, marks and boluses, as an app in use has them. */
    private fun fill() {
        val db = HistoryLogDatabase::class.java.let { androidx.room.Room.databaseBuilder(context, it, HistoryLogTable).allowMainThreadQueries().build() }
        runBlocking { (1L..50L).forEach { db.historyLogDao().insert(record(it)) } }
        db.close()
        // Python has handed over, by the mark that says so; it cannot run here.
        write(settings("harmonic-data"), map("<boolean name=\"storeIsAndroids\" value=\"true\" />\n    <long name=\"pumpAddedThroughMs\" value=\"50\" />"))
        open(store).use { db ->
            db.execSQL("create table carb_entries (t text, grams real)")
            db.execSQL("insert into carb_entries values ('2026-03-10 08:00:00', 40)")
            db.version = HarmonicData.STORE_VERSION
        }
        write(settings("harmonic-prebolus"), map("<int name=\"target\" value=\"90\" />"))
        write(log, "a\tsent\nb\tsent\n")
        write(preBoluses, "{\"id\":\"1\"}\n")
        write(meals, "{\"meal\":\"1\"}\n")
        write(File(context.filesDir, "harmonic-meals/one"), "a file nobody named")
        write(File(context.filesDir, "harmonic/before-kotlin.sqlite"), "an old history")
    }

    /** What stays on a phone, with a secret in each. */
    private val secrets = listOf(
        settings("PumpState"), settings("WearX2"), settings("controlx2"), settings("harmonic-glucose-mark"), settings("harmonic-backup"),
        File(context.noBackupFilesDir, "claude-key.bin"), context.getDatabasePath("harmonic-glucose.db"), context.getDatabasePath("harmonic-glucose.db-wal"),
        File(context.filesDir, "chaquopy/AssetFinder/app.zip"),
    )

    private fun make(look: (Int) -> Unit = {}) = ByteArrayOutputStream().also { Backup.make(context, zip, look); zip.inputStream().use { file -> file.copyTo(it) }; zip.delete() }.toByteArray()
    private fun names(copy: ByteArray) = ZipInputStream(ByteArrayInputStream(copy)).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
    private fun put(copy: ByteArray, done: (Int) -> Unit = {}) {
        Backup.stage(context, ByteArrayInputStream(copy))
        Backup.commit(context, "Harmonic 2026-03-10 020500.zip", emptyList())
        Backup.finish(context, done)
    }

    /** The app's files as they are, but for the cache. */
    private fun files() = context.dataDir.walkTopDown().filter { it.isFile && !it.startsWith(context.cacheDir) }.associate { it.relativeTo(context.dataDir).path to it.readBytes().toList() }

    private fun isAsCopied() {
        assertEquals((1..50).map { listOf("$it", "279") }, rows(history, "select seqId, typeId from $HistoryLogTable order by seqId"))
        assertEquals(listOf(listOf("2026-03-10 08:00:00", "40")), rows(store, "select * from carb_entries"))
        assertTrue("storeIsAndroids" in settings("harmonic-data").readText())
        assertTrue("90" in settings("harmonic-prebolus").readText())
        assertEquals("a file nobody named", File(context.filesDir, "harmonic-meals/one").readText())
    }

    /** Android 11 is the first with a Backup page. */
    @Test
    @Config(sdk = [30, 35])
    fun aCopyPutInAnEmptyAppGivesBackTheRecordsAndSettings() {
        fill()
        val copy = make()
        empty()
        put(copy)
        isAsCopied()
        assertEquals("a\tsent\nb\tsent\n", log.readText())
        assertFalse(File(context.noBackupFilesDir, "restore").exists())
    }

    /** What the store and the history hold after the copy is gone, and so are the marks and answers that were true of it. */
    @Test
    fun aRestoreReplacesWhatIsHereAndTakesItsMarksAway() {
        fill()
        val copy = make()
        open(store).use { it.execSQL("insert into carb_entries values ('2026-03-11 08:00:00', 15)") }
        write(File(context.filesDir, "harmonic-meals/two"), "later")
        val marks = listOf(File(history.path + ".whole"), settings("harmonic-glucose-mark"), File(context.filesDir, "harmonic-control-iq/confirmed"), File(context.cacheDir, "harmonic-answers/3"))
        marks.forEach { write(it, "mark") }
        put(copy)
        isAsCopied()
        assertFalse(File(context.filesDir, "harmonic-meals/two").exists())
        assertEquals(emptyList<File>(), marks.filter { it.exists() })
    }

    @Test
    fun aCopyHasNoSecretAndARestoreLeavesThePhonesOwn() {
        fill()
        secrets.forEach { write(it, map("<string name=\"x\">hunter2</string>")) }
        val copy = make()
        val has = names(copy)
        assertEquals(emptyList<String>(), has.filter { name -> secrets.any { it.path.endsWith("/$name") } })
        assertTrue("files/harmonic-meals/one" in has)
        assertFalse("files/harmonic/before-kotlin.sqlite" in has)
        put(copy)
        assertEquals(listOf(settings("harmonic-glucose-mark")), secrets.filter { !it.exists() })
        assertTrue("hunter2" in settings("PumpState").readText())
    }

    /** What a phone sent after the copy was made is still known: a bolus must never be sent twice. So is the meal it was for. */
    @Test
    fun thePhonesOwnBolusesAreKept() {
        fill()
        val copy = make()
        log.appendText("c\tsent\n")
        preBoluses.appendText("{\"id\":\"2\"}\n")
        meals.appendText("{\"meal\":\"2\"}\n")
        put(copy)
        assertEquals("a\tsent\nb\tsent\nc\tsent\n", log.readText())
        assertEquals("{\"id\":\"1\"}\n{\"id\":\"2\"}\n", preBoluses.readText())
        assertEquals("{\"meal\":\"1\"}\n{\"meal\":\"2\"}\n", meals.readText())
    }

    /** #324: an app from before extended boluses cannot read their line, and takes a copy of this format for a later app's. */
    @Test
    fun anExtendedBolusInTheRequestLogIsCopiedWholeAndMarksTheCopyAsNewer() {
        fill()
        val line = "4\tb1\tBOLUS\t1800000000\tSENT\t450\t45\t\t200\ttrue\t2250\tfalse\t1001\tfalse\t225\t120\n"
        write(log, line)
        val copy = make()
        write(log, "")
        put(copy)
        assertEquals(line, log.readText())
        val end = ZipInputStream(ByteArrayInputStream(copy)).use { z -> generateSequence { z.nextEntry }.first { it.name == "harmonic-backup.json" }; z.readBytes().decodeToString() }
        assertEquals(2, org.json.JSONObject(end).getInt("format"))
    }

    /** On another phone the copy's lines go before its own, and one cut short as it was copied joins none of them. */
    @Test
    fun aLineCutShortInTheCopyIsDropped() {
        fill()
        log.appendText("c\tse")
        val copy = make()
        write(log, "d\tsent\n")
        put(copy)
        assertEquals("a\tsent\nb\tsent\nd\tsent\n", log.readText())
    }

    /** The process can end anywhere in the swap, and the next start goes on. */
    @Test
    fun aStopAnywhereInTheSwapIsMadeGood() {
        fill()
        val copy = make()
        class Stop : RuntimeException()
        var steps = 0
        put(copy) { steps++ }
        assertTrue("$steps steps", steps > 6)
        for (stop in 1..steps) {
            log.writeText("a\tsent\nb\tsent\nc\tsent\n")
            write(File(context.filesDir, "harmonic-meals/two"), "later")
            var n = 0
            assertThrows(Stop::class.java) { put(copy) { if (++n == stop) throw Stop() } }
            Backup.finish(context)
            isAsCopied()
            assertEquals("a\tsent\nb\tsent\nc\tsent\n", log.readText())
            assertFalse(File(context.filesDir, "harmonic-meals/two").exists())
        }
    }

    /** The mark in the settings of how far the records were read is copied before them, so it is never ahead. */
    @Test
    fun recordsWrittenDuringACopyAreWholeInItAndNoMarkIsAhead() {
        fill()
        val mark = settings("harmonic-data")
        val marks = context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE) // Android writes it, as in the app
        val stop = java.util.concurrent.atomic.AtomicBoolean()
        val db = open(store).apply { execSQL("create table pairs (a integer, b integer)") }
        val writing = thread {
            var n = 0
            while (!stop.get()) {
                n++
                db.beginTransactionNonExclusive()
                db.execSQL("insert into pairs values ($n, null)")
                db.execSQL("update pairs set b = $n where a = $n")
                db.setTransactionSuccessful()
                db.endTransaction()
                marks.edit().putLong("pumpAddedThroughMs", n.toLong()).commit()
            }
        }
        while (rows(store, "select count(*) from pairs") == listOf(listOf("0"))) Thread.sleep(5)
        val copies = List(5) { make() }
        stop.set(true)
        writing.join()
        db.close()
        for (copy in copies) {
            put(copy)
            val through = Regex("ThroughMs\" value=\"(\\d+)").find(mark.readText())!!.groupValues[1].toInt()
            val pairs = rows(store, "select a, b from pairs order by rowid")
            assertEquals(pairs.indices.map { listOf("${it + 1}", "${it + 1}") }, pairs)
            assertTrue("read through $through of ${pairs.size}", through <= pairs.size)
        }
    }

    /** Android has the last whole settings beside a file it is writing. */
    @Test
    fun aSettingsFileBeingWrittenIsReadFromTheLastWholeOne() {
        fill()
        settings("harmonic-prebolus").renameTo(File(settings("harmonic-prebolus").path + ".bak"))
        write(settings("harmonic-prebolus"), "<?xml version='1.0'")
        val copy = make()
        empty()
        put(copy)
        isAsCopied()
    }

    /** Android has a settings file under neither of its names for a look that falls as it is replaced. */
    @Test
    fun aSettingsFileReplacedAsTheFolderIsReadIsInTheCopy() {
        fill()
        val aside = File(context.cacheDir, "aside")
        val copy = make { look -> if (look == 1) settings("harmonic-data").renameTo(aside) else aside.renameTo(settings("harmonic-data")) }
        assertTrue("shared_prefs/harmonic-data.xml" in names(copy))
        empty()
        put(copy)
        isAsCopied()
    }

    /** ADR 179 keeps a damaged history: it cannot be read, and must not stop every backup. */
    @Test
    fun aHistorySetAsideAsDamagedIsCopiedAsItIs() {
        fill()
        val aside = File(history.path + ".damaged-1766000000000")
        val journal = File(aside.path + "-wal")
        aside.writeBytes("SQLite format 3\u0000".toByteArray() + ByteArray(9000) { 7 })
        journal.writeText("journal")
        val copy = make()
        val was = aside.readBytes()
        empty()
        put(copy)
        assertTrue(was.contentEquals(aside.readBytes()))
        assertEquals("journal", journal.readText())
    }

    @Test
    fun aCopyThatIsNotWholeOrIsNewerChangesNothing() {
        fill()
        val copy = make()
        val before = files()
        fun with(change: (String, ByteArray) -> ByteArray?): ByteArray = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { to -> ZipInputStream(ByteArrayInputStream(copy)).use { from ->
                generateSequence { from.nextEntry }.forEach { e -> change(e.name, from.readBytes())?.let { to.putNextEntry(ZipEntry(e.name)); to.write(it); to.closeEntry() } }
            } }
        }.toByteArray()
        fun newer(name: String) = with { n, bytes -> if (n != name) bytes else bytes.apply { this[61] = 1 } } // user_version, in SQLite's header
        fun refused(copy: ByteArray): Throwable {
            val e = assertThrows(IOException::class.java) { put(copy) }
            Backup.forget(context)
            assertEquals(before, files())
            return e
        }
        assertFalse(refused(copy.copyOf(copy.size / 2)) is Backup.Newer)
        assertFalse(refused(with { n, bytes -> bytes.takeIf { n != "harmonic-backup.json" } }) is Backup.Newer)
        assertTrue(refused(with { n, bytes -> if (n == "harmonic-backup.json") "{\"format\":99}".toByteArray() else bytes }) is Backup.Newer)
        assertTrue(refused(newer("databases/$HistoryLogTable")) is Backup.Newer)
        assertTrue(refused(newer("files/harmonic/harmonic.sqlite")) is Backup.Newer)
    }

    /** One wrong byte anywhere is found, or is in what a copy does not need. */
    @Test
    fun aDamagedCopyIsNeverTakenForAWholeOne() {
        fill()
        val copy = make()
        fun staged(copy: ByteArray): Map<String, List<Byte>> {
            Backup.stage(context, ByteArrayInputStream(copy))
            val dir = File(context.noBackupFilesDir, "restore/data")
            return dir.walkTopDown().filter(File::isFile).associate { it.relativeTo(dir).path to it.readBytes().toList() }
        }
        val whole = staged(copy)
        var found = 0
        for (at in copy.indices step 41) {
            val got = runCatching { staged(copy.copyOf().also { it[at] = (it[at].toInt() xor 0x11).toByte() }) }.getOrNull()
            if (got == null) found++ else assertEquals("byte $at", whole, got)
        }
        assertTrue("$found found", found > 20)
    }

    /** A copy he puts back comes from outside: a name in it reaches only the files a copy holds. */
    @Test
    fun aNameInACopyReachesNoOtherFile() {
        fill()
        val given = ZipInputStream(ByteArrayInputStream(make())).use { z -> generateSequence { z.nextEntry }.first { it.name == "files/harmonic/harmonic.sqlite" }.let { z.readBytes() } }
        val odd = listOf("files/../no_backup/claude-key.bin", "no_backup/claude-key.bin", "shared_prefs/PumpState.xml", "shared_prefs/./PumpState.xml", "shared_prefs//PumpState.xml")
        val names = listOf("files/harmonic/harmonic.sqlite") + odd
        val copy = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                fun add(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
                add(names[0], given)
                odd.forEach { add(it, "x".toByteArray()) }
                add("harmonic-backup.json", org.json.JSONObject().put("format", 1).put("files", org.json.JSONArray(names)).toString().toByteArray())
            }
        }.toByteArray()
        put(copy)
        assertFalse(File(context.noBackupFilesDir, "claude-key.bin").exists())
        assertFalse(settings("PumpState").exists())
    }

    /** Until Python has handed the store over, Android's SQLite must not open it. */
    @Test
    fun aStorePythonStillHasIsNotCopied() {
        fill()
        settings("harmonic-data").delete()
        context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE).edit().clear().commit()
        assertThrows(IllegalStateException::class.java) { make() }
    }
}
