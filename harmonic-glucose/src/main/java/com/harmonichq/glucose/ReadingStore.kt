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
 *
 * Each row is numbered as it is stored, a replacing copy too. The numbers only rise and none is used
 * twice, so they say what is new since an earlier look, which neither of a reading's times can ([after]).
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

    override fun since(sinceMs: Long): List<GlucoseReading> = between(sinceMs, Long.MAX_VALUE)

    override fun between(sinceMs: Long, untilMs: Long): List<GlucoseReading> =
        db.query(
            TABLE, null, "time_ms >= ? AND time_ms <= ?",
            arrayOf(sinceMs.toString(), minOf(untilMs, clock()).toString()), null, null, "time_ms ASC",
        ).use { c -> buildList { while (c.moveToNext()) add(c.toReading()) } }

    /** The readings numbered after [mark], as [Glucose.after] gives them. */
    @Synchronized
    fun after(mark: Long): NumberedReadings {
        // Kept by SQLite for AUTOINCREMENT, and not lowered when rows are deleted. No row yet: none was given out.
        val highest = db.rawQuery("SELECT seq FROM sqlite_sequence WHERE name = '$TABLE'", null)
            .use { c -> if (c.moveToFirst()) c.getLong(0) else 0 }
        // A mark from before the database started again, as when Android deletes a damaged one: it says nothing about these numbers.
        val from = if (mark > highest) 0 else mark
        val now = clock()
        var next = highest
        val readings = db.query(TABLE, null, "number > ?", arrayOf(from.toString()), null, null, "number ASC").use { c ->
            buildList {
                while (c.moveToNext()) {
                    val reading = c.toReading()
                    if (reading.timeMs <= now) add(reading)
                    else next = minOf(next, c.getLong(c.getColumnIndexOrThrow("number")) - 1)
                }
            }
        }
        return NumberedReadings(readings, next)
    }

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

    private class Helper(context: Context, name: String?) : SQLiteOpenHelper(context, name, null, 3) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE $TABLE (number INTEGER PRIMARY KEY AUTOINCREMENT, time_ms INTEGER NOT NULL UNIQUE, mgdl INTEGER, trend TEXT, " +
                    "bound TEXT NOT NULL, arrived_ms INTEGER NOT NULL, source TEXT NOT NULL)"
            )
        }

        /** Version 1 held Share's readings only; version 2 did not number them. */
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) db.execSQL("ALTER TABLE $TABLE ADD COLUMN source TEXT NOT NULL DEFAULT '${Source.SHARE.name}'")
            val columns = "time_ms, mgdl, trend, bound, arrived_ms, source"
            db.execSQL("ALTER TABLE $TABLE RENAME TO unnumbered")
            onCreate(db)
            db.execSQL("INSERT INTO $TABLE ($columns) SELECT $columns FROM unnumbered ORDER BY time_ms")
            db.execSQL("DROP TABLE unnumbered")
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
