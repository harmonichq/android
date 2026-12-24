package com.harmonichq.data

import android.content.Context
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import org.json.JSONArray
import org.json.JSONObject

/** Rows of one SQL query, each a list of its columns' values: Long, Double, String or null. [args] are bound as text. */
fun interface Rows {
    fun rows(sql: String, args: List<String>): List<List<Any?>>
}

/** The store, open to read. */
interface OpenStore : Rows, AutoCloseable

/**
 * The app's own reads of the engine's live store ([HarmonicData.storeFile]). Every one goes through [read], and
 * so through the SQLite that Python writes the store with. Never open it with Android's: the two do not see each
 * other's locks, so a read beside a write can find a sound store damaged, and Android then deletes it (#230).
 */
object StoreReads {
    /** A read that took this long answers what was asked for too long ago. It takes milliseconds, and well under a second beside an analysis. */
    private const val LATE_MS = 10_000L

    /** Opens the store. A JVM test cannot load Python and puts its own here. */
    @VisibleForTesting @Volatile var open: (Context) -> OpenStore = ::throughPython

    /**
     * Runs [read] on the store as it is at one moment. Throws when the store cannot be read, is not there, or
     * took too long to answer. Call it off the main thread.
     */
    fun <T> read(context: Context, read: (Rows) -> T): T {
        val asked = SystemClock.elapsedRealtime()
        val answer = open(context).use(read)
        val took = SystemClock.elapsedRealtime() - asked
        check(took < LATE_MS) { "the store took $took ms to read" }
        return answer
    }

    private fun throughPython(context: Context): OpenStore {
        val store = HarmonicData.python(context).getModule("harmonic_data.rows").callAttr("Rows", HarmonicData.storeFile(context).path)
        return object : OpenStore {
            override fun rows(sql: String, args: List<String>) = decode(store.callAttr("rows", sql, encode(args)).toString())
            override fun close() { store.callAttr("close") }
        }
    }

    /** [args] as `rows.py` takes them. */
    @VisibleForTesting fun encode(args: List<String>): String = JSONArray(args).toString()

    /** `rows.py`'s answer. */
    @VisibleForTesting fun decode(rows: String): List<List<Any?>> = JSONArray(rows).let { all ->
        List(all.length()) { i ->
            val row = all.getJSONArray(i)
            List(row.length()) { column ->
                when (val value = row.get(column)) {
                    JSONObject.NULL -> null
                    is Int, is Long -> (value as Number).toLong()
                    is Number -> value.toDouble()
                    else -> value as String
                }
            }
        }
    }
}
