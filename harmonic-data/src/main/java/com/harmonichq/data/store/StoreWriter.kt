package com.harmonichq.data.store

import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.data.SentBoluses
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Writes the pump's events, its settings, the phone's glucose, logged carbs, his answers to Day's questions, his decisions and the watched changes into the history, row for row as the
 * app's Python does (`harmonic_data/feed.py` and `server.py` over the engine's `Store`; docs/design/native-engine.md, pieces 19 and 20).
 *
 * The app opens it on the live history only through [LiveStore].
 *
 * Each write is one transaction. It writes only rows that differ from the stored ones, so the same events again change nothing.
 */
internal class StoreWriter private constructor(private val store: StoreFile) : AutoCloseable {
    /** What one write did: how many rows it changed, and the [dates] (`YYYY-MM-DD`) they are on. */
    data class Written(val rows: Int, val dates: Set<String>)

    /** One of the phone's readings, by its wall-clock time and its moment in seconds since 1970. LOW and HIGH have no number. */
    data class PhoneReading(val t: String, val mgdl: Int?, val moment: Long?)

    /** Carbs logged on the watch as [request], eaten at the wall-clock time [t], which was [moment] in seconds since 1970. */
    data class WatchCarbs(val request: String, val t: String, val grams: Double, val moment: Long)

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
            put("iob_events", rows.iob) + put("pump_events", rows.pump) + deleteReplaced(events, rows.bolus)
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

    /** Writes the extended boluses among [events] again, whole (#324). The others stay as they are. */
    fun extendedBoluses(events: List<Map<String, Any?>>, zones: List<Pair<Instant, ZoneOffset>>, sent: List<SentBoluses.Sent>): Written {
        val extended = events.filter { it["name"] == "LidBolexCompleted" || it["name"] == "LidBolusDelivery" && it.whole("requestedLater")!! > 0 }.mapTo(HashSet()) { it.whole("bolusId") }
        return pumpHistory(events.filter { it.whole("bolusId") in extended }, zones, sent)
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

    /** Logs [grams] eaten without a bolus at the wall-clock time [t], which was [moment] in seconds since 1970; returns the entry's id in the carb log. [now] is the wall clock as he logs it. */
    fun logCarbs(t: String, grams: Double, note: String?, moment: Long?, zones: List<Pair<Instant, ZoneOffset>>, now: LocalDateTime): Long {
        var entry = 0L
        store.write {
            entry = CarbLog(store).add(t, grams, text(now), note = note)
            counted(1)
            1 + moments(zones) { it.record(LivedMoments.CARB, entry, moment) }
        }
        return entry
    }

    /**
     * Logs those of the watch's carbs that never were, all of them or none; returns how many. The history keeps the requests it has
     * taken, so one he has since corrected or taken out is not logged again.
     */
    fun logWatchCarbs(all: List<WatchCarbs>, zones: List<Pair<Instant, ZoneOffset>>, now: LocalDateTime): Int = store.write {
        val moments = LinkedHashMap<Long, Long>()
        val new = CarbLog(store).addNew(all, text(now)) { entry, carbs -> moments[entry] = carbs.moment }
        if (new > 0) {
            val lived = LivedMoments(store, zones)
            for ((entry, moment) in moments) lived.record(LivedMoments.CARB, entry, moment)
            counted(new)
        }
        new
    }.rows

    /** Corrects the grams of an [entry] of the carb log; returns whether it was there. One that is gone is not made again. */
    fun changeCarbs(entry: Long, grams: Double): Boolean = store.write { CarbLog(store).change(entry, grams).also(::counted) }.rows > 0

    /** Takes an [entry] out of the carb log, and with it the answer that logged it, so Day asks again; returns whether it was there. */
    fun takeOutCarbs(entry: Long): Boolean = store.write {
        moments(emptyList()) { it.record(LivedMoments.CARB, entry, null) }
        CarbLog(store).takeOut(entry).also(::counted)
    }.rows > 0

    /**
     * Stores his [answer] (the engine's word) to the [detector]'s question at the wall-clock time [t], in place of any before it; [grams] with an answer of
     * carbs, which logs them at that time. The next [lookAtChanges] counts it, where Python looks before and after each answer.
     */
    fun answer(detector: String, t: String, answer: String, grams: Double?, now: LocalDateTime) {
        store.write {
            val log = CarbLog(store)
            val cleared = log.clear(detector, seconds(t)).also(::counted)
            log.answer(detector, t, answer, grams, text(now))
            counted(1)
            cleared + 1
        }
    }

    /**
     * Looks through the history for changes of the settings to watch, for what ended those that are watched, and for suggestions marked as done that the pump has taken, and saves
     * what it finds; returns how many rows it changed. It does nothing where nothing was written since the last look. The app looks each time it is about to show the changes.
     */
    fun lookAtChanges(now: LocalDateTime): Int = store.write { Decisions(store).run { if (current) 0 else look(now).also { count() } } }.rows

    /**
     * Marks the suggested change of a setting as done: the [subject] and [token] of the card that was on screen. It waits until the pump's settings show it. It
     * throws where the history now suggests something else, where the card is not up for an answer, and where the pump's settings are not known.
     */
    fun done(subject: String, token: String, now: LocalDateTime) = decide {
        look(now)
        done(subject, token, now)
        count()
    }

    /** Ends the change that is watched, by its [id], and saves what its figures had become. It throws where another is watched, or it is too soon. */
    fun endWatched(id: String, now: LocalDateTime) = decide {
        look(now)
        end(id, now)
        count()
    }

    /** Sets the card aside that was on screen, by its [subject] and [token]. It comes back when what it says has changed. It throws where that has changed already. */
    fun snooze(subject: String, token: String, now: LocalDateTime) = decide {
        val current = current
        snooze(subject, token, text(now))
        count(current)
    }

    /** Brings the card of a [subject] back; returns whether it was set aside. */
    fun restore(subject: String): Boolean = store.write {
        Decisions(store).run {
            val current = current
            restore(subject).also { if (it > 0) count(current) }
        }
    }.rows > 0

    override fun close() = store.close()

    private fun decide(work: Decisions.() -> Unit) {
        store.write { Decisions(store).work(); 1 }
    }

    private fun text(now: LocalDateTime) = wall(now.toEpochSecond(ZoneOffset.UTC))

    /** Counts a write of carbs or answers, which count from when they are entered. */
    private fun counted(changed: Int) {
        if (changed == 0) return
        store.advanceRevision()
        store.past = true
    }

    private fun put(table: String, rows: List<Map<String, Any?>>, key: String = "seq_num"): Int =
        rows.count { store.put(table, listOf(key), it) }.also { if (it > 0) store.advanceRevision() }

    /** An extended bolus with nothing at once has the row of its later part's start (#324). Takes out one that an earlier build, or a write without that part, made of its end. */
    private fun deleteReplaced(events: List<Map<String, Any?>>, boluses: List<Map<String, Any?>>): Int {
        val rows = boluses.mapTo(HashSet()) { it["seq_num"] }
        val started = events.filter { it["name"] == "LidBolexActivated" && it.whole("seqNum") in rows }.mapTo(HashSet()) { it.whole("bolusId") }
        return events.filter { it["name"] == "LidBolusCompleted" && it.whole("bolusId") in started }.sumOf { e ->
            store.change("DELETE FROM bolus_events WHERE seq_num = ?", e.whole("seqNum")).also { if (it > 0) store.touch(PumpRows.wallOfPump(e.whole("pumpTimeSec")!!)) }
        }.also { if (it > 0) store.advanceRevision() }
    }

    private fun deletePhoneReadings(times: Collection<String>): Int = times.sumOf { t ->
        store.change("DELETE FROM cgm_readings WHERE type = '$PHONE' AND t = ?", t).also { if (it > 0) store.touch(t) }
    }.also { if (it > 0) store.advanceRevision() }

    private fun moments(zones: List<Pair<Instant, ZoneOffset>>, keep: (LivedMoments) -> Unit): Int =
        LivedMoments(store, zones).also(keep).changed.also { if (it > 0) store.advanceRevision() }

    companion object {
        /**
         * Opens the history in [file], or makes an empty one. It throws where it cannot write the file it finds, and leaves what is in it.
         * [written] is told of each write that changed the recorded data, once it is in the file.
         */
        fun open(file: File, written: (StoreFile.Change) -> Unit = {}): StoreWriter = StoreWriter(StoreFile.open(file, written))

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
