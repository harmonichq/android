package com.harmonichq.data

import com.harmonichq.glucose.GlucoseReading
import org.json.JSONArray
import org.json.JSONObject

/**
 * Writes Dexcom's readings to the store: those from half an hour before the newest one already
 * written, so a reading Share fills in late is written too. A pass that would write exactly what
 * the last pass wrote writes nothing, since writing it again changes nothing in the store; the
 * first pass after the app starts, or after [forget], always writes.
 */
internal class GlucoseSync {
    private var written: String? = null

    /**
     * One pass: [since] reads the phone's readings from a time, [wallClock] turns a time into the
     * store's, [write] stores the readings' JSON. Returns the newest reading written, from [throughMs].
     */
    fun pass(
        throughMs: Long,
        since: (Long) -> List<GlucoseReading>,
        wallClock: (Long) -> String,
        write: (String) -> Unit,
    ): Long {
        val readings = since((throughMs - WINDOW_MS).coerceAtLeast(0))
        if (readings.isEmpty()) return throughMs
        val json = JSONArray(readings.map { JSONObject().put("t", wallClock(it.timeMs)).put("mgdl", it.mgdl ?: JSONObject.NULL) }).toString()
        if (json == written) return throughMs
        write(json)
        written = json
        return maxOf(throughMs, readings.maxOf { it.timeMs })
    }

    /** The store changed under the readings written (a move of the website's history): write them again. */
    fun forget() {
        written = null
    }

    private companion object {
        const val WINDOW_MS = 30 * 60 * 1000L
    }
}
