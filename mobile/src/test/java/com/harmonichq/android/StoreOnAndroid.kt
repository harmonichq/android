package com.harmonichq.android

import android.content.Context
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.OpenStore
import com.harmonichq.data.StoreReads
import org.json.JSONArray

/** Tests that write the store themselves read it with Android's SQLite from the start: Python, which hands a store over to the app, cannot load here. */
object StoreOnAndroid {
    /** Call it before anything reads the store. */
    fun use() { StoreReads.open = StoreReads::onAndroid }
}

/** The store read as Python reads it, through `harmonic_data.rows`, in a Python of this machine's (`rows_served.py`). */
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
