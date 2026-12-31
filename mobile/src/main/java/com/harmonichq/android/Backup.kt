package com.harmonichq.android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.PreBolusRecord
import com.jwoglom.controlx2.R
import com.jwoglom.controlx2.db.historylog.HistoryLogTable
import com.jwoglom.controlx2.db.historylog.HistoryLogVersion
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * One copy of Harmonic's history and settings in a zip file, and putting one back (#452,
 * docs/adr/adr-452-drive-backup.md).
 *
 * A restore is three steps: [stage] reads a copy beside the app's files and checks it, [commit] says that it is
 * to be put in place, and [finish] does that at the next start of the app. Until [commit] the app's files are as they were.
 */
internal object Backup {
    /** The copy was made by a later version of the app, whose files this one cannot read. */
    class Newer : IOException("made by a later version of the app")

    /** Raise it when a file in a copy changes so that an earlier app cannot read it. The databases have versions of their own. 2: an extended bolus in the request log (#324). */
    private const val FORMAT = 2

    /** The last entry of a copy, with its [FORMAT] and the names of the others: a copy without it was cut short. */
    private const val END = "harmonic-backup.json"

    /** The history and carb log, by its name in a copy. */
    private const val STORE = "files/harmonic/harmonic.sqlite"

    /** What a copy leaves out besides what stays on a phone when he moves to a new one ([Covered]). */
    private val LEFT_OUT = listOf(
        // The pump's pairing, ControlX2's settings of it with the debug service's password, and whether a pairing restarted the app.
        "shared_prefs/PumpState.xml", "shared_prefs/WearX2.xml", "shared_prefs/harmonic.xml",
        // Nightscout's password.
        "shared_prefs/controlx2.xml",
        // Python's own files, which each app unpacks itself.
        "shared_prefs/chaquopy.xml", "files/chaquopy/",
        "databases/$HistoryLogTable.whole",
        // The history as it was before #230, only for a damaged one.
        "files/harmonic/before-kotlin.sqlite",
    )

    /**
     * Marks that are true only of the phone's data now, taken away by a restore: that no pump record is missing, how far the
     * phone's readings were handed to the store, and when the pump last answered about Control-IQ. Without the first
     * no bolus is suggested until the pump has been asked for what the copy lacks.
     */
    private val MARKS = listOf(
        "databases/$HistoryLogTable.whole", "shared_prefs/harmonic-glucose-mark.xml", "shared_prefs/harmonic-glucose-mark.xml.bak",
        "files/harmonic-control-iq/confirmed",
    )

    /** Which of the app's files a copy holds, by their names in it: the folder's (files, databases or shared_prefs) and the path in it. */
    private class Covered(context: Context) {
        private val data: File = context.dataDir

        /** The rules of a move to a new phone: one list says what stays on a phone, and a new file goes into a copy unless it is there. */
        private val stays = LEFT_OUT + buildList {
            val xml = context.resources.getXml(R.xml.data_extraction_rules)
            var moving = false
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.name == "device-transfer") moving = xml.eventType == XmlPullParser.START_TAG
                if (!moving || xml.eventType != XmlPullParser.START_TAG || xml.name != "exclude") continue
                val folder = when (xml.getAttributeValue(null, "domain")) { "file" -> "files/"; "database" -> "databases/"; "sharedpref" -> "shared_prefs/"; else -> continue }
                add(folder + xml.getAttributeValue(null, "path"))
            }
        }

        operator fun contains(name: String): Boolean {
            val parts = name.split('/')
            if (parts[0] !in FOLDERS || parts.size < 2 || parts.any { it in listOf("", ".", "..") }) return false
            // Android leaves out a database's journals with it.
            val whole = if (parts[0] == "databases") name.withoutJournal() else name.removeSuffix(".bak")
            return stays.none { if (it.endsWith('/')) name.startsWith(it) else it == name || it == whole }
        }

        fun file(name: String) = File(data, name)

        fun all(): List<String> = FOLDERS.flatMap { file(it).walkTopDown().filter(File::isFile).toList() }.map { it.relativeTo(data).path }.filter { it in this }

        /**
         * The settings files. Android replaces one by renaming it to .bak and writing it anew, and a look at the folder
         * meanwhile can show neither. So they are what any of [LOOKS] looks showed. [look] is called before each.
         */
        fun settings(look: (Int) -> Unit): List<String> = (1..LOOKS).flatMap { n ->
            if (n > 1) Thread.sleep(10)
            look(n)
            file(SETTINGS).list().orEmpty().map { "$SETTINGS/${it.removeSuffix(".bak")}" }
        }.distinct().filter { it in this }

        private companion object {
            const val SETTINGS = "shared_prefs"
            const val LOOKS = 10
            val FOLDERS = listOf("files", "databases", SETTINGS)
        }
    }

    private val JOURNALS = listOf("-wal", "-shm", "-journal")
    private fun String.withoutJournal() = JOURNALS.fold(this) { name, end -> name.removeSuffix(end) }

    /** A history file set aside as damaged (ADR 179) is kept as it is, with its journals: SQLite may not read it. */
    private fun setAside(name: String) = ".damaged-" in name

    private fun isDatabase(file: File) = file.isFile && file.inputStream().use { input -> ByteArray(16).let { input.read(it) == 16 && String(it) == "SQLite format 3\u0000" } }

    /**
     * Makes a copy in [to] while the app writes. The settings go first, and the marks in them of how far something was read,
     * so a mark can only be older than its data: some records are then read twice, and none is skipped.
     * [look] is called before each look for settings files.
     */
    fun make(context: Context, to: File, look: (Int) -> Unit = {}) {
        check(HarmonicData.storeCanBeCopied(context)) { "Python has not handed the history over yet" }
        val covered = Covered(context)
        val files = covered.all().filter { !it.startsWith("shared_prefs/") }
        val databases = files.filter { !setAside(it) && isDatabase(covered.file(it)) }
        ZipOutputStream(to.outputStream().buffered()).use { zip ->
            val names = JSONArray()
            fun add(name: String, write: () -> Unit) {
                names.put(name)
                zip.putNextEntry(ZipEntry(name))
                write()
                zip.closeEntry()
            }
            for (name in covered.settings(look)) settings(covered.file(name)).let { add(name) { zip.write(it) } }
            val whole = File(to.path + ".database")
            for (name in databases) {
                whole.delete()
                copy(covered.file(name), whole)
                add(name) { whole.inputStream().use { it.copyTo(zip) } }
            }
            whole.delete()
            for (name in files) {
                if (name in databases || !setAside(name) && name.withoutJournal() in databases) continue
                val input = try { covered.file(name).inputStream() } catch (e: FileNotFoundException) { continue } // deleted since, as a file written beside another is
                input.use { add(name) { it.copyTo(zip) } }
            }
            // Made before it names itself.
            val end = JSONObject().put("format", FORMAT).put("files", names).toString()
            add(END) { zip.write(end.toByteArray()) }
        }
    }

    /** A settings file, whole. While Android writes one, the last whole one is beside it as .bak. */
    private fun settings(file: File): ByteArray {
        repeat(20) {
            val last = File(file.path + ".bak")
            val bytes = try { (if (last.exists()) last else file).readBytes() } catch (e: FileNotFoundException) { null }
            if (bytes != null && String(bytes).trimEnd().let { it.endsWith("</map>") || it.endsWith("<map />") }) return bytes
            Thread.sleep(50)
        }
        throw IOException("${file.name} could not be read whole")
    }

    /** One view of [database] as it is now, its journal in it, whatever is written meanwhile. */
    private fun copy(database: File, to: File) = open(database) { it.execSQL("VACUUM INTO ?", arrayOf(to.path)) }

    /** [database] on a connection of its own, to read. A damaged one stays where it is: by default Android deletes it. */
    private fun <T> open(database: File, work: (SQLiteDatabase) -> T): T =
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS) {}.use(work)

    /** Where a copy waits to be put in place. Android never backs this folder up. */
    private fun waiting(context: Context) = File(context.noBackupFilesDir, "restore")
    private fun staged(context: Context) = File(waiting(context), "data")

    /** Reads the copy [from] and checks it. Throws [Newer] for one this version cannot read, and otherwise for one that is not whole. */
    fun stage(context: Context, from: InputStream) {
        forget(context)
        val covered = Covered(context)
        val data = staged(context).apply { mkdirs() }
        var end: JSONObject? = null
        val names = mutableListOf<String>()
        ZipInputStream(from.buffered()).use { zip ->
            // Reading an entry to its end checks its sum.
            generateSequence { zip.nextEntry }.forEach { entry ->
                if (entry.name == END) end = JSONObject(String(zip.readBytes()))
                else {
                    names += entry.name
                    if (entry.name in covered) File(data, entry.name).apply { parentFile!!.mkdirs() }.write { zip.copyTo(it) }
                }
            }
        }
        val said = end ?: throw IOException("the copy was cut short")
        if (said.getInt("format") > FORMAT) throw Newer()
        if (said.getJSONArray("files").toString() != JSONArray(names).toString()) throw IOException("the copy lacks a file")
        if (!File(data, STORE).exists()) throw IOException("the copy has no history")
        val versions = mapOf("databases/$HistoryLogTable" to HistoryLogVersion, STORE to HarmonicData.STORE_VERSION)
        data.walkTopDown().filter { !setAside(it.name) && isDatabase(it) }.forEach { file ->
            open(file) { db ->
                if (db.version > (versions[file.relativeTo(data).path] ?: Int.MAX_VALUE)) throw Newer()
                db.rawQuery("PRAGMA quick_check(1)", null).use { if (!it.moveToFirst() || it.getString(0) != "ok") throw IOException("${file.name} is damaged") }
            }
        }
    }

    /** Takes away what [stage] read. */
    fun forget(context: Context) {
        waiting(context).deleteRecursively()
    }

    /**
     * From here on the staged copy, called [name], replaces the app's data at its next start. Restart the app right after. The phone
     * keeps its requests, so the carbs of [watchCarbs], those it has logged for the watch, are not logged again in the copy's history.
     */
    fun commit(context: Context, name: String, watchCarbs: Collection<String>) {
        if (watchCarbs.isNotEmpty()) HarmonicData.passWatchCarbs(File(staged(context), STORE), watchCarbs)
        val mark = File(waiting(context), "new")
        mark.write { it.write(name.toByteArray()) }
        mark.moveTo(step(context, 1))
    }

    /** The step a restore is at: one file, renamed as each step is done, so that a stop anywhere goes on from there. */
    private fun step(context: Context, n: Int) = File(waiting(context), "step-$n")

    /**
     * Puts a [commit]ted copy in place; without one it does nothing. Call it before anything opens a file of the app's. A stop
     * anywhere in it is made good by the next call. [context] can be the application's base context, which has no applicationContext yet.
     */
    fun finish(context: Context, done: (Int) -> Unit = {}) {
        if (!waiting(context).exists()) return
        val covered = Covered(context)
        val data = staged(context)
        val merged = File(waiting(context), "merged")
        val (first, second, third) = List(3) { step(context, it + 1) }
        if (first.exists()) {
            // What this phone sent and has not finished is never forgotten, nor which meal it was for: its own lines stay, after the copy's.
            for (name in listOf("files/harmonic-bolus/requests.log", PreBolusRecord.file(context).relativeTo(context.dataDir).path, "files/${SparkyFitnessLink.RECORD}")) {
                val own = lines(covered.file(name))
                val lines = lines(File(data, name)).filter { it !in own } + own
                if (lines.isNotEmpty()) File(merged, name).apply { parentFile!!.mkdirs() }.write { out -> out.write(lines.joinToString("") { it + "\n" }.toByteArray()) }
            }
            first.moveTo(second)
            done(1)
        }
        if (second.exists()) {
            (covered.all() + MARKS).forEach { covered.file(it).delete() }
            // The answers kept there go by the store's revision, which goes back.
            context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            done(2)
            second.moveTo(third)
        }
        if (third.exists()) {
            for (from in listOf(data, merged)) {
                from.walkTopDown().filter(File::isFile).toList().forEach { it.moveTo(covered.file(it.relativeTo(from).path).apply { parentFile!!.mkdirs() }); done(3) }
            }
            HarmonicBackup.restored(context, third.readText())
            forget(context)
        }
    }

    /** The whole lines of [file]: one cut short at its end was never acted on. */
    private fun lines(file: File) = if (file.exists()) file.readText().substringBeforeLast('\n', "").lines().filter { it.isNotEmpty() } else emptyList()

    /** Writes the file so that it outlives a dead battery. */
    private fun File.write(write: (FileOutputStream) -> Unit) = FileOutputStream(this).use {
        write(it)
        it.fd.sync()
    }

    private fun File.moveTo(to: File) {
        if (!renameTo(to)) throw IOException("$name could not be moved")
    }
}
