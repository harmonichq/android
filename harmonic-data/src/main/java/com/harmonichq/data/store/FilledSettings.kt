package com.harmonichq.data.store

import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.ProfileSegment
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.profileSegments
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds as inSeconds

/**
 * What the pump leaves out of its record of a bolus sent from the app: the settings it was given under, from the
 * pump's profile, and the insulin on board, from its other records of the bolus (`harmonic_data/filled.py`, #323, #325,
 * docs/adr/adr-323-filled-settings.md). `filled_settings`, beside the engine's tables, has a row for each such bolus. A value
 * there was filled in, and one only in the engine's table was recorded.
 */
internal class FilledSettings(private val store: StoreFile) {
    init {
        store.create("CREATE TABLE IF NOT EXISTS filled_settings " +
            "(seq_num INTEGER PRIMARY KEY, asked_t TEXT, seconds INTEGER, isf REAL, target_bg REAL, carb_ratio REAL)")
    }

    /** When a bolus was asked for: [t] by the pump's own clock, [seconds] before its end, and the insulin on board then, null where no record says. */
    class Asked(val t: String, val seconds: Long, val iob: Double?)

    /** Puts what was filled in before into the [boluses] as the pump's events make them, so that writing them again changes nothing. [asked]: by sequence number. */
    fun restore(boluses: List<MutableMap<String, Any?>>, asked: Map<Long, Asked>) {
        for (row in boluses) {
            if (row["bolus_options"] == null || SETTINGS.any { row[it.key] != null }) continue
            store.rows("SELECT ${SETTINGS.joinToString { it.key }} FROM filled_settings WHERE seq_num = ?", row["seq_num"]!!).singleOrNull()?.let { held ->
                SETTINGS.zip(held) { setting, value -> row[setting.key] = value }
            }
            if ((row["pump_iob"] ?: 0.0) == 0.0) asked[row["seq_num"]]?.let { row["pump_iob"] = it.iob }
        }
    }

    /**
     * Fills in the stored boluses without settings whose profile is known, and the insulin on board of those stored without it;
     * returns how many changed. A bolus it was never told of is left alone, or with [others] is taken to be the website's, of which only the end
     * is known, on the pump's own clock.
     */
    fun fill(asked: Map<Long, Asked>, others: Boolean = false): Int {
        val changed = HashSet<Long>()
        fun put(seq: Long, t: String, values: Map<String, Double?>) {
            store.change("UPDATE bolus_events SET ${values.keys.joinToString { "$it = ?" }} WHERE seq_num = ?", *values.values.toTypedArray(), seq)
            changed += seq
            store.touch(t)
        }
        for ((seq, a) in asked) {
            store.change("INSERT OR IGNORE INTO filled_settings (seq_num, asked_t, seconds) SELECT seq_num, ?, ? FROM bolus_events WHERE seq_num = ? AND $NONE_RECORDED", a.t, a.seconds, seq)
            // One taken for the website's until its records came.
            store.change("UPDATE filled_settings SET asked_t = ?, seconds = ? WHERE seq_num = ? AND asked_t IS NULL", a.t, a.seconds, seq)
        }
        if (others) store.change("INSERT OR IGNORE INTO filled_settings (seq_num) SELECT seq_num FROM bolus_events WHERE $NONE_RECORDED")
        for ((seq, askedT, t, options, iob) in store.rows(
            "SELECT seq_num, asked_t, t, bolus_options, pump_iob FROM filled_settings JOIN bolus_events USING (seq_num) WHERE ifnull(pump_iob, 0) = 0")) {
            val known = asked[seq as Long]
            if (known != null) {
                if (!StoreFile.same(known.iob, iob)) put(seq, t as String, mapOf("pump_iob" to known.iob))
            } else if (iob != null && askedT == null && (options == SENT || options == SENT_EXTENDED)) {
                // With no other record to ask, a zero may only mean that it was not written.
                put(seq, t as String, mapOf("pump_iob" to null))
            }
        }
        // One with some of them too: a capture put right since can make the others certain.
        for (row in store.rows("SELECT seq_num, asked_t, seconds, t, carbs, ${SETTINGS.joinToString { "b.${it.key}" }} FROM filled_settings JOIN bolus_events b USING (seq_num) " +
            "WHERE b.isf IS NULL OR b.target_bg IS NULL OR b.carb_ratio IS NULL AND b.carbs > 0")) {
            val held = row.drop(5)
            val inForce = inForce(WallTime.parse(row[3] as String), (row[1] as String?)?.let(WallTime::parse), row[2] as Long?)
            val values = SETTINGS.zip(held).associate { (setting, had) ->
                // The engine has no carb ratio for the pump's own without carbs.
                setting.key to (had as Double? ?: inForce[setting].takeUnless { setting == Parameter.CARB_RATIO && ((row[4] ?: 0.0) == 0.0) })
            }
            if (values.values.toList() == held) continue
            val seq = row[0] as Long
            store.change("UPDATE filled_settings SET ${values.keys.joinToString { "$it = ?" }} WHERE seq_num = ?", *values.values.toTypedArray(), seq)
            put(seq, row[3] as String, values)
        }
        if (changed.isNotEmpty()) store.advanceRevision()
        return changed.size
    }

    /**
     * The settings a bolus was given under, without those that are not certain: the captures of the profile before and
     * after it must agree on it, at every minute it can have been asked for.
     */
    private fun inForce(ended: WallTime, asked: WallTime?, seconds: Long?): Map<Parameter, Double?> {
        // Any other length has the pump's clock set in the middle of it.
        val length = seconds?.inSeconds?.takeIf { it in 0.inSeconds..LONGEST } ?: LONGEST
        val captures = around(ended - length, ended)
        val minutes = if (asked != null) setOf(asked.minuteOfDay)
        else (0..LONGEST.inWholeMinutes).mapTo(HashSet()) { (ended - LONGEST + it.minutes).minuteOfDay }
        return SETTINGS.associateWith { setting -> captures.flatMap { segments -> minutes.map { at(segments, setting, it) } }.distinct().singleOrNull() }
    }

    /**
     * The settings captured last before a bolus and first after it, or none where one is missing, or where the phone's clock
     * went back near it: a later capture can then have an earlier time.
     */
    private fun around(asked: WallTime, ended: WallTime): List<List<ProfileSegment>> {
        val (before, first) = capture("captured_at <= ?", "DESC", asked) ?: return emptyList()
        val (after, second) = capture("captured_at > ?", "ASC", ended) ?: return emptyList()
        if (LivedMoments.repeated(store).any { (from, until) -> from <= after && until >= before }) return emptyList()
        return listOf(profileSegments(first), profileSegments(second))
    }

    /** The time and segments of the nearest capture on one side of [t] that names a profile the pump has. Those of the app's first day do not (#65) until they are put right. */
    private fun capture(side: String, order: String, t: WallTime): Pair<String, String>? =
        store.rows("SELECT captured_at, segments_json FROM profile_settings WHERE idp = active_idp AND $side ORDER BY captured_at $order LIMIT 1", t)
            .singleOrNull()?.let { (at, segments) -> at as String to segments as String }

    /** What a profile says at [minute] of the day; null for no value, as 0 is on the pump. */
    private fun at(segments: List<ProfileSegment>, setting: Parameter, minute: Int): Double? =
        segments.filter { it.start <= minute }.maxWithOrNull(compareBy({ it.start }, { it[setting] }))?.get(setting)?.takeIf { it != 0.0 }

    companion object {
        /** The pump's `bolus_options` for a bolus sent to it over Bluetooth. */
        const val SENT = 4L

        /** The same for an extended one (#324). */
        const val SENT_EXTENDED = 5L

        private val SETTINGS = listOf(Parameter.CORRECTION_FACTOR, Parameter.TARGET, Parameter.CARB_RATIO)

        /** A bolus with its request that carries none of the three. One without its request (#170) is not known to be such. */
        private const val NONE_RECORDED = "bolus_options IS NOT NULL AND isf IS NULL AND target_bg IS NULL AND carb_ratio IS NULL"

        /** A bolus is stored at its end. The longest took a little over 4 minutes from its request. */
        private val LONGEST = 10.minutes

        /** What [events] say of each bolus's request, by the sequence number the bolus is stored under. */
        fun asked(events: List<Map<String, Any?>>): Map<Long, Asked> {
            fun named(name: String) = events.filter { it["name"] == name }
            // One with nothing at once is stored under the start of its later part (PumpRows).
            val allLater = named("LidBolusDelivery").filter { it.whole("requestedLater")!! > 0 && it.whole("requestedNow") == 0L }.mapTo(HashSet()) { it.whole("bolusId") }
            val ends = named("LidBolusCompleted").filter { it.whole("bolusId") !in allLater }
            val starts = named("LidBolexActivated").filter { it.whole("bolusId") in allLater }
            // Its end has what is on board with this bolus in it, so a zero there after a delivery was not written.
            val onBoard = ends.filter { it.number("iob") != 0.0 || it.number("insulinDelivered") == 0.0 }
                .associate { it.whole("bolusId") to maxOf(0.0, it.number("iob")!! - it.number("insulinDelivered")!!) } +
                named("LidBolusActivated").associate { it.whole("bolusId") to it.number("iob")!! }
            val requests = named("LidBolusRequestedMsg1").associate { it.whole("bolusId") to it.whole("ownTimeSec")!! }
            return (ends + starts).filter { it.whole("bolusId") in requests }.associate { e ->
                val at = requests.getValue(e.whole("bolusId"))
                e.whole("seqNum")!! to Asked(PumpRows.wallOfPump(at), e.whole("ownTimeSec")!! - at, onBoard[e.whole("bolusId")])
            }
        }

        /** When each of [asked] was asked for, in seconds since 1970: by its moment, which holds after the phone changes zone. */
        fun askedAt(events: List<Map<String, Any?>>, asked: Map<Long, Asked>): Map<Long, Long> = events.mapNotNull { e ->
            asked[e.whole("seqNum")]?.let { e.whole("seqNum")!! to (e.whole("moment") ?: e.whole("epochSec")!!) - it.seconds }
        }.toMap()
    }
}
