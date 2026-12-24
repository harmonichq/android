package com.harmonichq.data.store

import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * When each reading and pump event happened, and the phone's clock then, so Day can draw a day on which the clock
 * changed as it was lived (`harmonic_data/lived.py`, #181, docs/adr/adr-181-days-as-lived.md). The engine's tables hold wall-clock times alone, and
 * when the clock goes back the later reading of a time writes over the earlier. Moments are seconds since 1970.
 *
 * One of these is one write's. [zones] are the phone's offsets from UTC, each from when it began, the last as of now; none
 * leaves those stored.
 */
internal class LivedMoments(private val store: StoreFile, zones: List<Pair<Instant, ZoneOffset>>) {
    /** One reading, [t] its time in the engine's table. [seq] and [pumpTime], the pump's own stamp of it, are null for the phone's own. */
    class Reading(val moment: Long?, val t: String, val bg: Double?, val seq: Long? = null, val pumpTime: Long? = null)

    /** The phone's [offset] from UTC in seconds, [since] a moment. */
    private data class Zone(val since: Long, val offset: Long)

    /** How many rows changed. */
    var changed = 0
        private set

    private var held: List<Zone>

    init {
        CREATE.forEach(store::create)
        held = stored(store)
        if (zones.isNotEmpty()) take(zones.map { (since, offset) -> Zone(since.epochSecond, offset.totalSeconds.toLong()) })
    }

    /**
     * Takes the app's changes from its first on, so one seen while the phone's clock was wrong goes once the clock is right. One from
     * when the app knew only its offset then can be from such a clock too, so it goes once the app knows more. A change held within an
     * hour of the app's stays as it was: the app dates daylight saving by its own moment only while the phone is in that zone.
     */
    private fun take(zones: List<Zone>) {
        val alone = zones.size == 1
        val unsure = if (alone) emptySet() else store.rows("SELECT since FROM lived_zones WHERE alone").mapTo(HashSet()) { it[0] }
        val after = held.filterTo(ArrayList()) { it.since < zones[0].since && it.since !in unsure }
        for (zone in zones) {
            val last = after.lastOrNull()
            if (last?.offset == zone.offset) continue
            after += held.firstOrNull { it.offset == zone.offset && abs(it.since - zone.since) < 3600 && (last == null || it.since > last.since) } ?: zone
        }
        for (zone in held - after.toSet()) change("DELETE FROM lived_zones WHERE since = ?", zone.since)
        for (zone in after - held.toSet()) change("INSERT INTO lived_zones (since, offset, alone) VALUES (?, ?, ?)", zone.since, zone.offset, if (alone) 1 else 0)
        held = after
    }

    /**
     * Keeps one reading by the rules the engine's table is filled by, in moments: the pump's copy stands over the phone's, and of the phone's own
     * copies, less than [same] seconds apart, the last handed over stands.
     */
    fun reading(r: Reading, same: Long) {
        val moment = r.moment
        if (moment == null || !knows(moment)) return
        change("INSERT OR IGNORE INTO lived_times (t) VALUES (?)", r.t)
        if (r.pumpTime == null) {
            if (store.rows("SELECT 1 FROM lived_readings WHERE pump_time IS NOT NULL AND moment > ? AND moment < ? LIMIT 1", moment - 240, moment + 120).isNotEmpty()) {
                drop("pump_time IS NULL AND moment > ? AND moment < ?", moment - same, moment + same)
                return
            }
            drop("pump_time IS NULL AND moment != ? AND moment > ? AND moment < ?", moment, moment - same, moment + same)
        } else {
            drop("pump_time IS NULL AND moment > ? AND moment < ?", moment - 120, moment + 240)
            val was = store.rows("SELECT moment, bg FROM lived_readings WHERE seq_num = ? AND pump_time = ?", r.seq!!, r.pumpTime).firstOrNull()
            if (was != null && was[1] == r.bg && abs(was[0] as Long - moment) < SAME_MOMENT) return
            // Dated before the phone had measured a pump clock set since.
            drop("seq_num = ? AND pump_time = ?", r.seq, r.pumpTime)
        }
        val row = store.rows("SELECT bg, seq_num, pump_time FROM lived_readings WHERE moment = ?", moment).singleOrNull()
        val seq = row?.get(1) as Long?
        if (seq != null && r.seq != null && seq > r.seq) return // Of two records of one moment the pump's later one stands, whichever comes again.
        if (row != listOf(r.bg, r.seq, r.pumpTime)) {
            change("INSERT OR REPLACE INTO lived_readings (moment, bg, seq_num, pump_time) VALUES (?, ?, ?, ?)", moment, r.bg, r.seq, r.pumpTime)
            touch(moment)
        }
    }

    /** Keeps the [moment] of the record [id] of this [kind]. One whose moment is not known has none. */
    fun record(kind: String, id: Long, moment: Long?) {
        val was = store.rows("SELECT moment FROM lived_records WHERE kind = ? AND id = ?", kind, id).singleOrNull()?.get(0) as Long?
        if (moment == null || !knows(moment)) {
            if (was != null) change("DELETE FROM lived_records WHERE kind = ? AND id = ?", kind, id)
        } else if (was == null || abs(was - moment) >= SAME_MOMENT) {
            change("INSERT OR REPLACE INTO lived_records (kind, id, moment) VALUES (?, ?, ?)", kind, id, moment)
            touch(moment)
        }
    }

    /** Whether the phone's offset at [moment] is known. Where it is not, none is guessed. */
    private fun knows(moment: Long) = held.isNotEmpty() && moment >= held[0].since

    private fun drop(where: String, vararg args: Any) {
        for ((moment) in store.rows("SELECT moment FROM lived_readings WHERE $where", *args)) {
            touch(moment as Long)
            change("DELETE FROM lived_readings WHERE moment = ?", moment)
        }
    }

    private fun touch(moment: Long) = store.touch(wall(moment + (held.lastOrNull { it.since <= moment } ?: held[0]).offset))

    private fun change(sql: String, vararg args: Any?) {
        changed += store.change(sql, *args)
    }

    companion object {
        /** The kind of record that a pump event is. */
        const val PUMP = "pump"

        /** That of an entry of the carb log. */
        const val CARB = "carb"

        /** One reading or record dated twice, by a clock measured again meanwhile, differs by less than this. */
        private const val SAME_MOMENT = 60

        private val CREATE = listOf(
            // alone: written when the app knew no other.
            "CREATE TABLE IF NOT EXISTS lived_zones (since INTEGER PRIMARY KEY, offset INTEGER NOT NULL, alone INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS lived_readings (moment INTEGER PRIMARY KEY, bg REAL, seq_num INTEGER, pump_time INTEGER)",
            "CREATE INDEX IF NOT EXISTS lived_readings_seq_num ON lived_readings (seq_num)",
            // Every time the engine's table was given a reading of known moment under. Its readings at other times are from before.
            "CREATE TABLE IF NOT EXISTS lived_times (t TEXT PRIMARY KEY) WITHOUT ROWID",
            // id is the pump's sequence number, or the entry's id in the carb log.
            "CREATE TABLE IF NOT EXISTS lived_records (kind TEXT, id INTEGER, moment INTEGER NOT NULL, PRIMARY KEY (kind, id))",
            "CREATE INDEX IF NOT EXISTS lived_records_moment ON lived_records (moment)",
        )

        private fun stored(store: StoreFile): List<Zone> =
            if (store.rows("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'lived_zones'").isEmpty()) emptyList()
            else store.rows("SELECT since, offset FROM lived_zones ORDER BY since").map { (since, offset) -> Zone(since as Long, offset as Long) }

        /** The wall-clock times that came round twice, from and until, one pair for each time the phone's clock went back. */
        fun repeated(store: StoreFile): List<Pair<String, String>> = stored(store).zipWithNext()
            .filter { (before, now) -> now.offset < before.offset }.map { (before, now) -> wall(now.since + now.offset) to wall(now.since + before.offset) }
    }
}
