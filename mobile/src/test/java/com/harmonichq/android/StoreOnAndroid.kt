package com.harmonichq.android

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.OpenStore
import com.harmonichq.data.StoreReads
import org.json.JSONArray

/**
 * The store read with Android's SQLite, as the app read it before #230. Tests that write the store themselves
 * read it so, as Python cannot load here; [StoreReadsTest] shows that the app's own reads give the same rows.
 */
object StoreOnAndroid {
    /** Call it before anything reads the store. */
    fun use() { StoreReads.open = ::open }

    fun open(context: Context) = object : OpenStore {
        private val db = SQLiteDatabase.openDatabase(HarmonicData.storeFile(context).path, null, SQLiteDatabase.OPEN_READONLY)
        override fun close() = db.close()
        override fun rows(sql: String, args: List<String>): List<List<Any?>> = db.rawQuery(sql, args.toTypedArray()).use { c ->
            buildList {
                while (c.moveToNext()) add((0 until c.columnCount).map { i ->
                    when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        else -> c.getString(i)
                    }
                })
            }
        }
    }
}

/** The store read as the app reads it, through `harmonic_data.rows`, in a Python of this machine's (`rows_served.py`). */
class StoreInPython(context: Context) : OpenStore {
    private val python = ProcessBuilder(System.getProperty("harmonic.python"), "-B", "-m", "rows_served", HarmonicData.storeFile(context).path)
        .apply { environment()["PYTHONPATH"] = System.getProperty("harmonic.pythonPath") }
        .redirectError(ProcessBuilder.Redirect.INHERIT).start()
    private val asks = python.outputStream.bufferedWriter()
    private val answers = python.inputStream.bufferedReader()

    init { answer() }

    private fun answer(): String {
        val said = JSONArray(answers.readLine() ?: error("Python ended"))
        check(said.isNull(1)) { said.getString(1) }
        return said.optString(0)
    }

    override fun rows(sql: String, args: List<String>): List<List<Any?>> {
        asks.write(JSONArray(listOf(sql, StoreReads.encode(args))).toString())
        asks.newLine()
        asks.flush()
        return StoreReads.decode(answer())
    }

    override fun close() {
        asks.close()
        python.waitFor()
    }
}
