package com.harmonichq.glucose

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import kotlin.math.abs

/**
 * Glucose readings kept on the phone, one row per sensor reading, from the pump, the paired sensor
 * or Dexcom Share, keyed by the reading's own time. Two readings less than [SAME_READING_MS] apart
 * are one sensor reading, whichever sources sent them: a copy from a higher-ranked source replaces
 * the one held (the pump's replaces the sensor's and Share's, the sensor's replaces Share's), and
 * any other second copy is dropped (ADR 124). A reading timed after the phone's clock is neither
 * stored nor served; once the clock is right, the next fetch brings it in.
 */
internal class ReadingStore(
    context: Context,
    name: String? = DB_NAME,
    private val clock: () -> Long = System::currentTimeMillis,
) : GlucoseFeed {
    /** Where a reading came from. */
    enum class Source(val rank: Int) { SHARE(0), SENSOR(1), PUMP(2) }

    private val db = Helper(context, name).writableDatabase

    private val newest = MutableStateFlow(latest())
    override val changes: StateFlow<GlucoseReading?> = newest.asStateFlow()

    /** Stores the readings from [source] not already held. Returns those stored, new or replacing a lower-ranked copy. */
    @Synchronized
    fun addAll(readings: List<GlucoseReading>, source: Source): List<GlucoseReading> {
        val latestAllowed = clock() + FUTURE_SLACK_MS
        db.beginTransaction()
        val added = try {
            readings.filter { r -> r.timeMs <= latestAllowed && add(r, source) }.also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
        if (added.isNotEmpty()) newest.value = latest()
        return added
    }

    /** Stores [r] unless it is a reading already held; a copy from a higher-ranked source replaces the held one. */
    private fun add(r: GlucoseReading, source: Source): Boolean {
        val held = db.query(
            TABLE, arrayOf("time_ms", "arrived_ms", "source"), "time_ms > ? AND time_ms < ?",
            arrayOf((r.timeMs - SAME_READING_MS).toString(), (r.timeMs + SAME_READING_MS).toString()),
            null, null, "ABS(time_ms - ${r.timeMs})", "1",
        ).use { c -> if (c.moveToFirst()) Triple(c.getLong(0), c.getLong(1), Source.valueOf(c.getString(2))) else null }
        var arrivedMs = r.arrivedMs
        if (held != null) {
            val (heldMs, heldArrivedMs, heldSource) = held
            val replace = source.rank > heldSource.rank
            // Never the reading itself: only how far apart the copies are, and which was kept.
            Timber.i(
                "Glucose: the same reading from %s and %s, %d s apart; kept %s's",
                heldSource, source, abs(r.timeMs - heldMs) / 1000, if (replace) source else heldSource,
            )
            if (!replace) return false
            db.delete(TABLE, "time_ms = ?", arrayOf(heldMs.toString()))
            arrivedMs = minOf(arrivedMs, heldArrivedMs)
        }
        db.insertOrThrow(TABLE, null, ContentValues().apply {
            put("time_ms", r.timeMs)
            put("mgdl", r.mgdl)
            put("trend", r.trend?.name)
            put("bound", r.bound.name)
            put("arrived_ms", arrivedMs)
            put("source", source.name)
        })
        return true
    }

    override fun latest(): GlucoseReading? =
        db.query(TABLE, null, "time_ms <= ?", arrayOf(clock().toString()), null, null, "time_ms DESC", "1")
            .use { c -> if (c.moveToFirst()) c.toReading() else null }

    /** The newest reading from [source], as [latest]: none after the phone's clock. */
    fun latest(source: Source): GlucoseReading? =
        db.query(TABLE, null, "time_ms <= ? AND source = ?", arrayOf(clock().toString(), source.name), null, null, "time_ms DESC", "1")
            .use { c -> if (c.moveToFirst()) c.toReading() else null }

    override fun since(sinceMs: Long): List<GlucoseReading> =
        db.query(
            TABLE, null, "time_ms >= ? AND time_ms <= ?",
            arrayOf(sinceMs.toString(), clock().toString()), null, null, "time_ms ASC",
        ).use { c -> buildList { while (c.moveToNext()) add(c.toReading()) } }

    /** The time this phone received its first reading, or null. */
    fun firstArrivedMs(): Long? =
        db.rawQuery("SELECT MIN(arrived_ms) FROM $TABLE", null).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }

    /** Deletes every reading from [source]; the others stay. */
    @Synchronized
    fun clear(source: Source) {
        db.delete(TABLE, "source = ?", arrayOf(source.name))
        newest.value = latest()
    }

    private fun Cursor.toReading() = GlucoseReading(
        timeMs = getLong(getColumnIndexOrThrow("time_ms")),
        mgdl = getColumnIndexOrThrow("mgdl").let { if (isNull(it)) null else getInt(it) },
        trend = getString(getColumnIndexOrThrow("trend"))?.let { Trend.valueOf(it) },
        bound = Bound.valueOf(getString(getColumnIndexOrThrow("bound"))),
        arrivedMs = getLong(getColumnIndexOrThrow("arrived_ms")),
    )

    private class Helper(context: Context, name: String?) : SQLiteOpenHelper(context, name, null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE $TABLE (time_ms INTEGER PRIMARY KEY, mgdl INTEGER, trend TEXT, " +
                    "bound TEXT NOT NULL, arrived_ms INTEGER NOT NULL, source TEXT NOT NULL)"
            )
        }

        /** Version 1 held Share's readings only. */
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) db.execSQL("ALTER TABLE $TABLE ADD COLUMN source TEXT NOT NULL DEFAULT '${Source.SHARE.name}'")
        }
    }

    companion object {
        const val DB_NAME = "harmonic-glucose.db"
        const val TABLE = "readings"

        /** Dexcom's clock and the phone's may differ by a little. */
        const val FUTURE_SLACK_MS = 60_000L

        /**
         * Copies of one sensor reading closer than this, either side, are that one reading: half
         * the 5-minute interval, as the suggestions take them (SuggestionHistory.SAME_READING).
         */
        const val SAME_READING_MS = 150_000L
    }
}
