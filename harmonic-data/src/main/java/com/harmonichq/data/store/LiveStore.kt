package com.harmonichq.data.store

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.OpenStore
import com.harmonichq.data.PythonStore
import timber.log.Timber
import java.io.File
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.write

/**
 * The live history ([HarmonicData.storeFile]), and which copy of SQLite opens it. Python carries its own, and two copies in one app do not
 * see each other's locks: a read by one beside a write by the other can find a sound file damaged, and lose rows (#230,
 * docs/design/native-engine.md, section 4). So Python has the file alone until it has handed it over ([handOver]), and Android has
 * it alone after that, for good.
 */
internal object LiveStore {
    /** Held to read by each read through Python while the file is open, and to write as the file changes hands. */
    private val inPython = ReentrantReadWriteLock()

    /** The history as it was before Kotlin's first write. Only for a damaged file: going back to it loses what was entered since. */
    fun savedCopy(context: Context) = File(HarmonicData.storeFile(context).parentFile, "before-kotlin.sqlite")

    /** Opens the history to read, as it is at the first query until it is closed. Close it on the thread that opened it. */
    fun read(context: Context): OpenStore {
        if (isAndroids(context)) return onAndroid(HarmonicData.storeFile(context))
        val reading = inPython.readLock()
        reading.lock()
        try {
            // Not handed over yet, or it could not be: what is there can still be read.
            if (!isAndroids(context)) return PythonStore(context, onClose = reading::unlock)
        } catch (e: Throwable) {
            reading.unlock()
            throw e
        }
        reading.unlock()
        return onAndroid(HarmonicData.storeFile(context))
    }

    /** Runs [work] on the history open to write. The first time, Python hands it over; where that fails this throws, and nothing is written. Only on the one writer. */
    fun <T> write(context: Context, written: (StoreFile.Change) -> Unit, work: (StoreWriter) -> T): T {
        if (!isAndroids(context)) handOver(context)
        return StoreWriter.open(HarmonicData.storeFile(context), written).use(work)
    }

    /**
     * Python's last write (`harmonic_data/handover.py`): the history is brought up to date, and [savedCopy] made and checked. A phone with no
     * history yet has nothing to hand over. The mark goes to a new phone with the history (docs/adr/adr-187-backup.md). Were it lost, Python would find the copy there and do nothing.
     */
    private fun handOver(context: Context) {
        val store = HarmonicData.storeFile(context)
        if (store.exists()) {
            val start = System.currentTimeMillis()
            try {
                HarmonicData.python(context).getModule("harmonic_data.handover").callAttr("hand_over", store.path, savedCopy(context).path)
            } catch (e: Throwable) {
                Timber.e(e, "HarmonicData: Python could not hand the history over. Nothing new is stored in it until it can; it is still read, through Python")
                throw e
            }
            Timber.i("HarmonicData: Python handed the history over in %d ms. The copy passed its check and has %d bytes", System.currentTimeMillis() - start, savedCopy(context).length())
        }
        inPython.write { HarmonicData.prefs(context).edit().putBoolean(ANDROIDS, true).commit() }
        // What Python worked out, beside the store.
        for (kept in listOf(".derived.sqlite", ".kept.sqlite")) for (end in listOf("", "-wal", "-shm")) File(store.path + kept + end).delete()
    }

    private fun isAndroids(context: Context) = HarmonicData.prefs(context).getBoolean(ANDROIDS, false)

    /** [file], open to read through Android's SQLite. A file that is not there is an error, and a damaged one stays where it is: by default Android deletes it. */
    fun onAndroid(file: File): OpenStore {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS) { Timber.e("The history file is damaged") }
        try {
            // One view for every query, whatever is written meanwhile. Android's own transactions would keep the writer out.
            db.execSQL("SAVEPOINT one_view")
        } catch (e: Throwable) {
            db.close()
            throw e
        }
        return object : OpenStore {
            override fun rows(sql: String, args: List<String>) = db.readRows(sql, args)
            override fun close() = db.close()
        }
    }

    /** In the "harmonic-data" preferences: Python has handed the history over. */
    private const val ANDROIDS = "storeIsAndroids"
}
