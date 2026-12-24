package com.harmonichq.data.store

import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.data.SentBoluses
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Writes the pump's events, its settings and the phone's glucose into the history, row for row as the app's Python
 * does (`harmonic_data/feed.py` over the engine's `Store`; docs/design/native-engine.md, piece 19).
 *
 * **Nothing in the app uses it yet.** Python writes the history until every writer moves in one switch. Until then, open
 * this only on a copy.
 *
 * Each write is one transaction. It writes only rows that differ from the stored ones, so the same events again change nothing.
 */
internal class StoreWriter private constructor(private val store: StoreFile) : AutoCloseable {
    /** What one write did: how many rows it changed, and the [dates] (`YYYY-MM-DD`) they are on. */
    data class Written(val rows: Int, val dates: Set<String>)

    /** One of the phone's readings, by its wall-clock time and its moment in seconds since 1970. LOW and HIGH have no number. */
    data class PhoneReading(val t: String, val mgdl: Int?, val moment: Long?)

    /**
     * Writes pump [events], each a record of `PumpEvents` with its moments. The pump's readings replace the phone's copies
     * of them and no other (#57); every phone reading is compared, whichever rows changed (#194). A bolus that the pump
     * recorded no settings on gets its profile's (#323), and one sent from the app its food and correction parts, from what
     * was written down when it was [sent] (#330). [zones] are the phone's offsets from UTC, up to now.
     */
    fun pumpHistory(events: List<Map<String, Any?>>, zones: List<Pair<Instant, ZoneOffset>>, sent: List<SentBoluses.Sent>): Written = store.write {
        val rows = PumpRows.of(events)
        val asked = FilledSettings.asked(events)
        val filled = FilledSettings(store)
        val parts = BolusParts(store)
        filled.restore(rows.bolus, asked)
        parts.restore(rows.bolus)
        var changed = put("basal_events", rows.basal) + put("bolus_events", rows.bolus) + put("cgm_readings", rows.cgm, "t") +
            put("iob_events", rows.iob) + put("pump_events", rows.pump)
        changed += deletePhoneReadings(store.rows("SELECT t FROM cgm_readings WHERE type = '$PHONE' AND ${pumpHas("cgm_readings.t")}").map { it[0] as String })
        val dated = (rows.basal + rows.bolus + rows.pump).mapTo(HashSet()) { it["seq_num"] }
        changed += moments(zones) { lived ->
            PumpRows.readings(events).forEach { lived.reading(it, SAME_READING) }
            for (event in events) if (event.whole("seqNum") in dated) lived.record(LivedMoments.PUMP, event.whole("seqNum")!!, event.whole("moment"))
        }
        changed + filled.fill(asked) + parts.fill(FilledSettings.askedAt(events, asked), sent)
    }

    /** Gives stored boluses that lost their requests (#170) their carbs and settings back, where [events] have a bolus's end and all three requests. */
    fun repairBoluses(events: List<Map<String, Any?>>): Written = store.write {
        val requests = (1..3).map { n -> events.filter { it["name"] == "LidBolusRequestedMsg$n" }.mapTo(HashSet()) { it.whole("bolusId") } }
        val whole = events.filter { e -> e["name"] == "LidBolusCompleted" && requests.all { e.whole("bolusId") in it } }.mapTo(HashSet()) { it.whole("seqNum") }
        // Each of these comes from one of the three requests, and is empty only without it.
        val lost = store.rows("SELECT seq_num FROM bolus_events WHERE pump_iob IS NULL OR bolus_options IS NULL OR food_insulin IS NULL").mapTo(HashSet()) { it[0] }
        put("bolus_events", PumpRows.of(events).bolus.filter { it["seq_num"] in whole && it["seq_num"] in lost })
    }

    /**
     * Fills in the settings and parts of boluses stored without them, from their [events]. [others]: also of those the phone has no
     * events of, which came from the website.
     */
    fun fillBoluses(events: List<Map<String, Any?>>, sent: List<SentBoluses.Sent>, others: Boolean): Written = store.write {
        val asked = FilledSettings.asked(events)
        FilledSettings(store).fill(asked, others) + BolusParts(store).fill(FilledSettings.askedAt(events, asked), sent, others)
    }

    /**
     * Writes the phone's [readings], in the order the phone numbered them, wherever the pump has none. Of copies of one
     * reading, in here or stored, the last one stays (#194).
     */
    fun glucose(readings: List<PhoneReading>, zones: List<Pair<Instant, ZoneOffset>>): Written = store.write {
        val inTime = readings.mapIndexed { number, r -> seconds(r.t) to number }.sortedWith(compareBy({ it.first }, { it.second }))
        val replaced = HashSet<Int>()
        for ((i, reading) in inTime.withIndex()) {
            for (j in i + 1 until inTime.size) {
                if (inTime[j].first - reading.first >= SAME_READING) break
                replaced += minOf(reading.second, inTime[j].second)
            }
        }
        val staying = readings.filterIndexed { number, r -> number !in replaced && store.rows("SELECT 1 WHERE ${pumpHas("?1")}", r.t).isEmpty() }
        var changed = put("cgm_readings", staying.map { mapOf("t" to it.t, "bg" to it.mgdl?.toDouble(), "type" to PHONE) }, "t")
        val copies = inTime.flatMapTo(LinkedHashSet()) { (t, _) ->
            store.rows("SELECT t FROM cgm_readings WHERE type = '$PHONE' AND t > ? AND t < ?", wall(t - SAME_READING), wall(t + SAME_READING)).map { it[0] as String }
        }
        changed += deletePhoneReadings(copies - staying.mapTo(HashSet()) { it.t })
        changed + moments(zones) { lived -> readings.forEach { lived.reading(LivedMoments.Reading(it.moment, it.t, it.mgdl?.toDouble()), SAME_READING) } }
    }

    /** Removes the phone's readings stored at these wall-clock [times]. The pump's own stay. */
    fun forgetGlucose(times: List<String>): Written = store.write { deletePhoneReadings(times) }

    /**
     * Writes the pump's settings as read from it, [details] in the shape of `PumpSettingsDetails`, at [now] on the phone's
     * wall clock, or just after the last one where that is not earlier. It can settle what the boluses since that one were given under, and puts right
     * earlier ones that name the wrong profile (#329).
     */
    fun settings(details: String, now: LocalDateTime): Written = store.write {
        val settings = CapturedSettings(store)
        settings.write(details, now) + settings.putRight() + FilledSettings(store).fill(emptyMap()) + BolusParts(store).fill(emptyMap(), emptyList())
    }

    override fun close() = store.close()

    private fun put(table: String, rows: List<Map<String, Any?>>, key: String = "seq_num"): Int =
        rows.count { store.put(table, listOf(key), it) }.also { if (it > 0) store.advanceRevision() }

    private fun deletePhoneReadings(times: Collection<String>): Int = times.sumOf { t ->
        store.change("DELETE FROM cgm_readings WHERE type = '$PHONE' AND t = ?", t).also { if (it > 0) store.touch(t) }
    }.also { if (it > 0) store.advanceRevision() }

    private fun moments(zones: List<Pair<Instant, ZoneOffset>>, keep: (LivedMoments) -> Unit): Int =
        LivedMoments(store, zones).also(keep).changed.also { if (it > 0) store.advanceRevision() }

    companion object {
        /** Opens the history in [file], or makes an empty one. It throws where it cannot write the file it finds, and leaves what is in it. */
        fun open(file: File): StoreWriter = StoreWriter(StoreFile.open(file))

        /** The kind the phone's readings are stored as, Dexcom's or the pump's own as they arrived. Those of the pump's history are "EGV". */
        private const val PHONE = "Dexcom"

        /** Two of the phone's readings less than this many seconds apart are one. The phone's rule is 150 s in milliseconds, and the store has whole seconds. */
        private const val SAME_READING = 151L

        /**
         * SQL for whether the pump has the phone's reading timed [t], with or without a number. Dexcom's time can be about three minutes after the pump's
         * for the same reading (#57), and the engine shows no value for differing readings under two minutes apart.
         */
        private fun pumpHas(t: String) = "EXISTS (SELECT 1 FROM cgm_readings pump WHERE pump.type IS NOT '$PHONE' " +
            "AND pump.t > datetime($t, '-4 minutes') AND pump.t < datetime($t, '+2 minutes'))"
    }
}

/** The stored text of a wall-clock time in seconds since 1970. */
internal fun wall(seconds: Long): String = WallTime(seconds * 1_000_000).toString()

/** The wall-clock time in seconds since 1970 of a stored text. */
internal fun seconds(wall: String): Long = WallTime.parse(wall).micros / 1_000_000

/** A number of a pump event, or null when the event has none. */
internal fun Map<String, Any?>.number(field: String): Double? = (this[field] as Number?)?.toDouble()

internal fun Map<String, Any?>.whole(field: String): Long? = (this[field] as Number?)?.toLong()
