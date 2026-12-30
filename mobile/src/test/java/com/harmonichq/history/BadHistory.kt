package com.harmonichq.history

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogTable
import com.jwoglom.controlx2.db.historylog.itemLruCache
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.RandomAccessFile

/** Pump history files that cannot be used, for tests. Every record is made up. */
class BadHistory(context: Context) {
    val file: File = context.getDatabasePath(HistoryLogTable).also { it.parentFile!!.mkdirs() }

    /** The files a damaged history was set aside as. */
    val setAside: List<File> get() = file.parentFile!!.listFiles()!!.filter { it.name.matches(Regex("$HistoryLogTable\\.damaged-\\d+")) }

    fun good(rows: Int = 0) = write(version = 5, rows = rows, index = true)

    /** As the build before the index by record type (#405) wrote it. */
    fun version4(rows: Int = 0) = write(version = 4, rows = rows)

    /** Written by a later version of the app. */
    fun newer() = write(version = 99)

    /** A version 3 file whose upgrade to 4 throws. */
    fun failsToUpgrade() = write(version = 3, table = "other")

    /** Opens, then fails as Room looks up which app wrote it. */
    fun failsAsItOpens() {
        good(rows = 3)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING).use { it.execSQL("CREATE TABLE room_master_table (other TEXT)") }
    }

    /** A path the phone cannot open as a file. */
    fun cannotOpen() = check(file.mkdirs())

    fun notADatabase() = file.writeBytes(noise(8192))

    /** Opens, and has one page of its records overwritten. */
    fun damagedPage() {
        good(rows = 5000)
        damage(page = file.length() / 4096 / 2)
    }

    /** A version 4 file whose table is damaged at its first page, which the update to 5 reads as it makes the index. */
    fun damagedBeforeTheUpdate() {
        version4(rows = 5000)
        damage(page = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING).use { db ->
            db.rawQuery("SELECT rootpage FROM sqlite_master WHERE name = '$HistoryLogTable'", null).use { it.moveToFirst(); it.getLong(0) - 1 }
        })
    }

    private fun damage(page: Long) = RandomAccessFile(file, "rw").use { it.seek(page * 4096); it.write(noise(4096)) }

    /** Whether [db] has room to grow. */
    fun diskFull(db: HistoryLogDatabase, full: Boolean) {
        val sql = db.openHelper.writableDatabase
        sql.beginTransaction() // the pragma holds for the connection that writes
        try {
            sql.query("PRAGMA max_page_count = ${if (full) 1 else 1_000_000}").use { it.moveToFirst() }
        } finally {
            sql.endTransaction()
        }
    }

    private fun noise(size: Int) = ByteArray(size) { (it * 31 + 7).toByte() }

    private fun write(version: Int, table: String = HistoryLogTable, rows: Int = 0, index: Boolean = false) {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.enableWriteAheadLogging() // as Room keeps it, so opening the file does not change its header
            db.execSQL(
                "CREATE TABLE $table (seqId INTEGER NOT NULL, pumpSid INTEGER NOT NULL, " +
                    "typeId INTEGER NOT NULL, cargo BLOB NOT NULL, pumpTimeSec INTEGER NOT NULL, " +
                    "pumpTime INTEGER NOT NULL, addedTime INTEGER NOT NULL, PRIMARY KEY(seqId, pumpSid))"
            )
            if (index) db.execSQL("CREATE INDEX index_${table}_typeId_pumpSid_seqId ON $table (typeId, pumpSid, seqId)")
            db.beginTransaction()
            repeat(rows) { db.execSQL("INSERT INTO $table VALUES (${it + 1}, $SID, 20, x'${"14".repeat(26)}', 1000, 2000, 3000)") }
            db.setTransactionSuccessful()
            db.endTransaction()
            db.version = version
        }
    }

    companion object {
        /** A fetch asked the pump for every missing record, and has them all or is still [lacking] some, one maybe [recent]. */
        fun fetched(lacking: Boolean = false, recent: Boolean = false) = HistoryFile.fetched(lacking, recent, HistoryFile.failedWrites)

        /** The made-up pump's number: "tslim X2 ***12345". */
        const val SID = 12345

        /** What a new process starts without: Robolectric keeps statics from one test to the next. */
        fun newProcess() {
            HistoryLogDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }.let {
                (it.get(null) as HistoryLogDatabase?)?.close()
                it.set(null, null)
            }
            @Suppress("UNCHECKED_CAST")
            (HistoryFile::class.java.getDeclaredField("current").apply { isAccessible = true }.get(HistoryFile) as MutableStateFlow<HistoryFile.State>)
                .value = HistoryFile.State.NotOpened
            HistoryFile::class.java.getDeclaredField("inVain").apply { isAccessible = true }.setInt(HistoryFile, 0)
            itemLruCache.evictAll()
        }
    }
}
