package com.harmonichq.analysis.rows

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import kotlin.time.Duration.Companion.minutes
import kotlin.time.DurationUnit

/** Answers a query of the store: each row's columns in order, as Long, Double, String or null. */
fun interface Rows {
    fun rows(sql: String, args: List<String>): List<List<Any?>>
}

/**
 * The recorded history, typed, as the Python engine's `Store` reads it. Each kind of row is read once, when it is
 * first asked for, so one of these is for one calculation on one unchanging view of the store.
 */
class History(private val store: Rows) {
    private val everyBasal by lazy {
        store.rows("SELECT t, delivery_type, duration_mins, basal_rate, profile_basal_rate FROM basal_events ORDER BY t").map {
            BasalEvent(it.time(0), it.text(1), it.number(2), it.number(3), it.number(4))
        }
    }

    private val everyBolus by lazy {
        store.rows(
            "SELECT t, completion, insulin, requested_insulin, carbs, bg, user_override, extended, bolus_options, correction_insulin, food_insulin, " +
                "pump_iob, standard_percent, extended_duration, isf, carb_ratio, target_bg, seq_num FROM bolus_events ORDER BY t, seq_num"
        ).map {
            BolusEvent(
                it.time(0), it[1] as String?, it.number(2), it.number(3), it.number(4), it.number(5), it.whole(6), it.whole(7), it.whole(8),
                it.number(9), it.number(10), it.number(11), it.whole(12), it.whole(13), it.number(14), it.number(15), it.number(16), it[17] as Long?,
            )
        }
    }

    private val everyReading by lazy {
        onePerSlot(store.rows("SELECT t, bg FROM cgm_readings ORDER BY t").map { CgmReading(it.time(0), it.number(1)) })
    }

    private val everyPumpEvent by lazy {
        store.rows("SELECT t, event_type, duration_mins FROM pump_events ORDER BY t").map { PumpEvent(it.time(0), it.text(1), it.number(2)) }
    }

    private val everyCarbEntry by lazy {
        store.rows("SELECT id, t, grams, certainty, source, note, created_at FROM carb_entries ORDER BY t").map {
            CarbEntry(it[0] as Long, it.time(1), it.number(2), it.text(3), it.text(4), it[5] as String?, it.time(6))
        }
    }

    /** Every answer, by the moment it was asked about. */
    val promptResponses: List<PromptResponse> by lazy {
        store.rows("SELECT id, detector, anchor_t, answer, carb_entry_id, answered_at FROM prompt_responses ORDER BY anchor_t, id").map {
            PromptResponse(it[0] as Long, it.text(1), it.time(2), it.text(3), it[4] as Long?, it.time(5))
        }
    }

    /** Every reading of the pump's settings, oldest first. */
    val snapshots: List<Snapshot> by lazy {
        // Most captures repeat the one before, so each text is read once.
        val segments = HashMap<String, List<ProfileSegment>>()
        val sleep = HashMap<String, List<SleepSchedule>>()
        store.rows("SELECT captured_at, active_idp, control_iq_json, idp, segments_json, name, dia_min, carb_entry, max_bolus FROM profile_settings ORDER BY captured_at, idp")
            .groupBy { it.text(0) }.map { (at, profiles) ->
                Snapshot(
                    WallTime.parse(at),
                    profiles.last().whole(1)!!,
                    profiles.map { row ->
                        val held = segments.getOrPut(row.text(4)) { profileSegments(row.text(4)) }
                        Profile(row.whole(3)!!, held, row[5] as String?, row.whole(6), (row.whole(7) ?: 0) != 0, row.number(8))
                    },
                    (profiles.first()[2] as String?).orEmpty().let { sleep.getOrPut(it) { sleepSchedules(it) } },
                )
            }
    }

    /** What was given from [from] until just before [until], or to the end where there is none. */
    fun basal(from: WallTime? = null, until: WallTime? = null): List<BasalEvent> = everyBasal.within(from, until) { it.t }

    fun boluses(from: WallTime? = null, until: WallTime? = null): List<BolusEvent> = everyBolus.within(from, until) { it.t }

    /** Readings, one for each five-minute slot. */
    fun readings(from: WallTime? = null, until: WallTime? = null): List<CgmReading> = everyReading.within(from, until) { it.t }

    fun carbEntries(from: WallTime? = null, until: WallTime? = null): List<CarbEntry> = everyCarbEntry.within(from, until) { it.t }

    /** Pump events, with the fills of one site change as one event. They are joined within the range, so one over its edge starts there. */
    fun pumpEvents(from: WallTime? = null, until: WallTime? = null): List<PumpEvent> = siteChangesOnce(everyPumpEvent.within(from, until) { it.t })

    /** The last programmed basal rate recorded before [t]. */
    fun programmedBasalBefore(t: WallTime): Double? =
        store.rows("SELECT profile_basal_rate FROM basal_events WHERE t < ? AND profile_basal_rate IS NOT NULL ORDER BY t DESC LIMIT 1", "$t")
            .firstOrNull()?.number(0)

    /** The time of the last of [readings] or [basal], which is what suggestions take as now. Two sensors' readings side by side are one, so it can be a minute before [latestReadingOrBasal]. */
    fun lastReadingOrBasal(): WallTime? = listOfNotNull(everyReading.lastOrNull()?.t, everyBasal.lastOrNull()?.t).maxOrNull()

    /** The time of the last reading or basal record, which is what the analysis takes as now. */
    fun latestReadingOrBasal(): WallTime? = latest("SELECT max(t) AS t FROM cgm_readings UNION ALL SELECT max(t) FROM basal_events")

    /** The time of the last thing recorded: a reading, basal, a bolus or the pump's settings. */
    fun latestRecord(): WallTime? = latest(
        "SELECT max(t) AS t FROM basal_events UNION ALL SELECT max(t) FROM cgm_readings UNION ALL SELECT max(t) FROM bolus_events " +
            "UNION ALL SELECT max(captured_at) FROM profile_settings"
    )

    private fun latest(times: String): WallTime? = (store.rows("SELECT max(t) FROM ($times)").single()[0] as String?)?.let(WallTime::parse)

    /** The days of the first and last reading, in days since 1970. */
    fun readingDays(): LongRange? = store.rows("SELECT min(t), max(t) FROM cgm_readings").single().let {
        if (it[0] == null) null else it.time(0).day..it.time(1).day
    }

    /** Changes with every write to what is read here, so an answer worked out at one revision holds while it stays. */
    fun revision(): Long = store.rows("SELECT revision FROM recorded_data_revision WHERE id = 1").single()[0] as Long

    private companion object {
        val SLOT = 2.minutes
        val SITE_CHANGE_GAP = 30.minutes

        fun Rows.rows(sql: String, vararg args: String) = rows(sql, args.asList())

        fun List<Any?>.text(i: Int) = this[i] as String
        fun List<Any?>.time(i: Int) = WallTime.parse(text(i))
        fun List<Any?>.number(i: Int) = (this[i] as Number?)?.toDouble()
        fun List<Any?>.whole(i: Int) = (this[i] as Number?)?.toInt()

        fun <T> List<T>.within(from: WallTime?, until: WallTime?, time: (T) -> WallTime): List<T> {
            fun before(t: WallTime) = binarySearch { if (time(it) < t) -1 else 1 }.inv()
            val start = from?.let(::before) ?: 0
            return subList(start, maxOf(start, until?.let(::before) ?: size))
        }

        /**
         * One reading for each run of readings under two minutes apart: the same one twice, or two sensors side by side.
         * The first with a value stands, or where two values disagree neither does.
         */
        fun onePerSlot(readings: List<CgmReading>): List<CgmReading> = buildList {
            var start = 0
            for (i in 1..readings.size) {
                if (i < readings.size && readings[i].t - readings[i - 1].t < SLOT) continue
                val slot = readings.subList(start, i)
                val valued = slot.filter { it.bg != null }
                add(if (valued.any { it.bg != valued[0].bg }) slot[0].copy(bg = null) else valued.firstOrNull() ?: slot[0])
                start = i
            }
        }

        fun siteChangesOnce(events: List<PumpEvent>): List<PumpEvent> = buildList {
            var site = -1
            var lastFill: WallTime? = null
            for (event in events) {
                if (event.type != PumpEvent.SITE_CHANGE) {
                    add(event)
                    continue
                }
                if (lastFill != null && event.t - lastFill <= SITE_CHANGE_GAP) {
                    this[site] = this[site].let { it.copy(minutes = (event.t - it.t).toDouble(DurationUnit.SECONDS) / 60) }
                } else {
                    add(event)
                    site = lastIndex
                }
                lastFill = event.t
            }
        }

        fun sleepSchedules(json: String) = if (json.isEmpty()) emptyList() else arrays(json).map { schedule ->
            SleepSchedule(schedule[0].asDouble.toInt(), schedule[1].asDouble.toInt(), schedule[2].asJsonArray.map { it.asInt })
        }
    }
}

/** A profile's segments, from a row's `segments_json`. */
fun profileSegments(json: String): List<ProfileSegment> = arrays(json).map {
    ProfileSegment(it[0].asDouble.toInt(), it[1].asDouble, it[2].asDouble.toInt(), it[3].asDouble, it[4].asDouble.toInt())
}

private fun arrays(json: String): List<JsonArray> = JsonParser.parseString(json).asJsonArray.map { it.asJsonArray }
