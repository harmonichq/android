package com.harmonichq.glucose

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Glucose readings kept on the phone, one row per sensor reading, from the pump or Dexcom Share,
 * keyed by the reading's own time. A reading sent again is the same row and is kept once. A
 * reading timed after the phone's clock is neither stored nor served; once the clock is right, the
 * next fetch brings it in.
 */
internal class ReadingStore(
    context: Context,
    name: String? = DB_NAME,
    private val clock: () -> Long = System::currentTimeMillis,
) : GlucoseFeed {
    /** Where a reading came from. */
    enum class Source { PUMP, SHARE }

    private val db = Helper(context, name).writableDatabase

    private val newest = MutableStateFlow(latest())
    override val changes: StateFlow<GlucoseReading?> = newest.asStateFlow()

    /** Stores the readings from [source] not already held. Returns those that were new. */
    @Synchronized
    fun addAll(readings: List<GlucoseReading>, source: Source): List<GlucoseReading> {
        val latestAllowed = clock() + FUTURE_SLACK_MS
        val added = readings.filter { r ->
            r.timeMs <= latestAllowed && db.insertWithOnConflict(TABLE, null, ContentValues().apply {
                put("time_ms", r.timeMs)
                put("mgdl", r.mgdl)
                put("trend", r.trend?.name)
                put("bound", r.bound.name)
                put("arrived_ms", r.arrivedMs)
                put("source", source.name)
            }, SQLiteDatabase.CONFLICT_IGNORE) != -1L
        }
        if (added.isNotEmpty()) newest.value = latest()
        return added
    }

    override fun latest(): GlucoseReading? =
        db.query(TABLE, null, "time_ms <= ?", arrayOf(clock().toString()), null, null, "time_ms DESC", "1")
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
    }
}
