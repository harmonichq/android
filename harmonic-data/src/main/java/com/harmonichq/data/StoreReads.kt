package com.harmonichq.data

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.harmonichq.data.store.LiveStore
import org.json.JSONArray
import org.json.JSONObject

/** Rows of one SQL query, each a list of its columns' values: Long, Double, String or null. [args] are bound as text. */
fun interface Rows {
    fun rows(sql: String, args: List<String>): List<List<Any?>>
}

/** The store, open to read. */
interface OpenStore : Rows, AutoCloseable

/** The app's own reads of the live history ([HarmonicData.storeFile]). Every one goes through [read], and so through [LiveStore], which knows which SQLite may open it. */
object StoreReads {
    /** Opens the store. A test that writes the store itself puts [onAndroid] here. */
    @VisibleForTesting @Volatile var open: (Context) -> OpenStore = LiveStore::read

    /** Opens the store with Android's SQLite, whether or not Python has handed it over. */
    @VisibleForTesting fun onAndroid(context: Context): OpenStore = LiveStore.onAndroid(HarmonicData.storeFile(context))

    /**
     * Runs [read] on the store as it is at one moment. Throws when the store cannot be read or is not
     * there. It takes milliseconds. Call it off the main thread.
     */
    fun <T> read(context: Context, read: (Rows) -> T): T = open(context).use(read)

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

/** The store read through Python's SQLite (`harmonic_data/rows.py`), while the file is still Python's. */
internal class PythonStore(context: Context, private val onClose: () -> Unit) : OpenStore {
    private val store = HarmonicData.python(context).getModule("harmonic_data.rows").callAttr("Rows", HarmonicData.storeFile(context).path)

    override fun rows(sql: String, args: List<String>) = StoreReads.decode(store.callAttr("rows", sql, StoreReads.encode(args)).toString())

    override fun close() = try { store.callAttr("close"); Unit } finally { onClose() }
}
