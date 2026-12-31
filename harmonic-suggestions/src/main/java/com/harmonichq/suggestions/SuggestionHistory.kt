package com.harmonichq.suggestions

import com.google.gson.JsonParser
import com.harmonichq.clock.PumpClock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * The pump's own record of a bolus it finished or a basal rate it set: when, on its own clock, and how much.
 * [profileUnitsPerHour] is, for a basal rate, the profile's rate recorded with it, null when the pump gave none. For a bolus, [requested] is the units asked
 * for, [carbs] the grams entered with it and [bolusId] the number the pump gave it; null when not known.
 *
 * An extended bolus is one record for what it gave at once, 0 if nothing, with what came of the whole in [extended], and one of [Kind.LATER]
 * for each piece of its later part, some five minutes of it (#324).
 * Where the record of its start is not here yet, the first one that is stands for it, with all it had given by then.
 */
data class PumpRecord(
    val kind: Kind,
    /** Seconds since 2008 on the pump's wall clock. */
    val pumpTimeSec: Long,
    /** Units, or units an hour. */
    val amount: Double,
    val profileUnitsPerHour: Double? = null,
    val requested: Double? = null,
    val carbs: Double? = null,
    val bolusId: Int? = null,
    val extended: Extended? = null,
) {
    enum class Kind { BOLUS, LATER, BASAL }

    /** An extended bolus as the pump last had it: the units [given] so far, at once and later, and those still [toCome], 0 once it has ended. */
    data class Extended(val given: Double, val toCome: Double)
}

/** The connected pump's own history: its bolus and basal records from [wall] on its own clock on, by sequence number. It throws when it cannot be read. */
fun interface PumpLog {
    fun since(wall: LocalDateTime): Map<Long, PumpRecord>
}

/**
 * Harmonic's history as the rules read it: glucose, boluses, Control-IQ's basal, carbs and
 * the pump's profile. The app takes its inputs from [inputsNow], which dates what doses by the
 * pump's own records. [read] and [inputsAt] are for the replay of a store's past (ForecastReplayTest):
 * they take the store's times as one zone's. docs/suggestions.md names each mapping.
 */
class SuggestionHistory private constructor(
    private val glucose: List<Glucose>,
    private val boluses: List<Bolus>,
    private val basal: List<BasalDelivery>,
    private val carbs: List<Carbs>,
    private val profiles: List<Pair<Instant, PumpProfile>>,
) {
    /** Rows of one SQL query against the store, each a list of its columns' values. */
    fun interface Store {
        fun rows(sql: String, args: List<String>): List<List<Any?>>
    }

    /**
     * The rules' inputs at [now], from the [LOOKBACK] before it, with [dexcom] (Dexcom
     * Share's readings, which arrive before the pump's) merged into the store's glucose.
     * Null when no pump profile was captured at or before [now]: the rules need one.
     */
    fun inputsAt(now: Instant, settings: SuggestionLimits, dexcom: List<Glucose> = emptyList()): SuggestionInputs? {
        val profile = profiles.lastOrNull { it.first <= now }?.second ?: return null
        val from = now - LOOKBACK
        fun Instant.inWindow() = this > from && this <= now
        return SuggestionInputs(
            now = now,
            glucose = sameReadingOnce((glucose.window(from, now) { it.time } + dexcom.filter { it.time.inWindow() })),
            boluses = boluses.window(from, now) { it.time },
            basal = basal.window(from, now) { it.start },
            carbs = carbs.window(from, now) { it.time },
            profile = profile,
            settings = settings,
        )
    }

    companion object {
        /** How far back the rules are given history: the forecast warms up on some 7.5 h, and carbs count for 6 h, each judged with the bolus insulin before it. */
        val LOOKBACK: Duration = Duration.ofHours(12)

        /** How far a pump time may be ahead of the phone's, or behind the record before it, and still be the clock's wobble. */
        private val WOBBLE: Duration = Duration.ofSeconds(60)

        /** The most two wall clocks on Earth differ: a store time this far outside a window can still be inside it. */
        private val ANY_ZONE: Duration = Duration.ofHours(26)

        /** The pump records its basal every five minutes. A rate counts until the next record, and no longer than the engine sizes one. */
        private const val BASAL_EVERY = 5.0
        private const val BASAL_AT_MOST = 10.0

        private const val NOT_READ = "Could not read the pump's history"
        private const val NOT_DATED = "Could not date the pump's history"
        private const val CARBS_NOT_DATED = "Could not date the logged carbs"

        private fun cannot(why: String) = Result.failure<SuggestionInputs>(IllegalStateException(why))

        /** The pump's records that can bear on the [LOOKBACK] before [now], in the pump's own order. */
        private fun records(log: PumpLog, now: Instant) =
            log.since(LocalDateTime.ofInstant(now - LOOKBACK - ANY_ZONE.multipliedBy(3), ZoneOffset.UTC)).toSortedMap()

        /** Whether this can be in the window from [from] on and newer than it is dated. */
        private fun PumpClock.Dated.mayBeNewer(from: Instant) = latest > from && Duration.between(at, latest) > WOBBLE

        /**
         * The pump's last bolus, as it answered: dated as its record in [log], or as the newest when it has
         * none yet. One it cannot date, or still to come, is unknown, unless it is from before [LOOKBACK].
         */
        fun lastBolus(pumpTimeSec: Long, units: Double, log: PumpLog, clock: PumpClock, now: Instant, pumpId: Int? = null): LastBolus {
            val from = now - LOOKBACK
            val records = records(log, now).values.toList()
            // Another of the same amount can be as close: their numbers tell them apart (#326).
            fun another(it: PumpRecord) = pumpId != null && it.bolusId != null && it.bolusId != pumpId
            // An extended one is known by its number alone: the pump may give its start or its end, and any part of its units (#324).
            val whole = records.indexOfLast { it.extended != null && pumpId != null && it.bolusId == pumpId }
            val i = if (whole >= 0) whole else records.indexOfLast { it.kind == PumpRecord.Kind.BOLUS && abs(it.pumpTimeSec - pumpTimeSec) <= SAME_BOLUS_SEC && abs(it.amount - units) < SAME_AMOUNT && !another(it) }
            val times = records.map { it.pumpTimeSec } + if (i < 0) listOf(pumpTimeSec) else emptyList()
            val dated = clock.inSequence(times, now)[if (i < 0) times.lastIndex else i]
            return when {
                dated == null -> if (clock.keptSince(from)) LastBolus.None else LastBolus.Unknown
                dated.at > now + WOBBLE || dated.mayBeNewer(from) -> LastBolus.Unknown
                else -> LastBolus.Delivered(Bolus(minOf(dated.at, now), units, pumpId))
            }
        }

        /**
         * The rules' inputs [now], whatever the phone's zone or daylight saving did since they were
         * stored (issue #181), or a failure that says, in its message, why the history cannot be
         * placed. The store's own times carry no offset, so neither they nor the lengths worked out
         * from them are used for what the pump delivered: that comes from the pump's records in [log],
         * dated by its measured offset ([PumpClock.inSequence]). [glucose] comes with instants. A store row
         * whose record, by its sequence number, is missing or another pump's, a time still to come, one that can
         * be newer than it is dated, and basal that would count against another hour's rate all give no inputs.
         */
        fun inputsNow(store: Store, log: PumpLog, clock: PumpClock, now: Instant, glucose: List<Glucose>, settings: SuggestionLimits): Result<SuggestionInputs> {
            val from = now - LOOKBACK
            val ahead = clock.aheadOfPhone(now) ?: return cannot(NOT_DATED)
            fun Instant.inWindow() = this > from && this <= now
            fun wall(at: Instant) = LocalDateTime.ofInstant(at, ZoneOffset.UTC).format(STORE_TIME)
            val near = listOf(wall(from - ANY_ZONE), wall(now + ANY_ZONE))

            val records = records(log, now)
            val given = store.rows(BOLUSES, near).associateBy { (it[0] as Number).toLong() }
            val basalRows = store.rows(BASAL_RATES, near).associateBy { (it[0] as Number).toLong() }
            // The store has an extended bolus as it was at the last sync: from what it gave at once up to what the pump has it at now.
            fun recorded(seq: Long, kind: PumpRecord.Kind, amount: Double) =
                records[seq]?.let { it.kind == kind && amount > it.amount - SAME_AMOUNT && amount < (it.extended?.given ?: it.amount) + SAME_AMOUNT } == true
            if (!given.all { (seq, row) -> recorded(seq, PumpRecord.Kind.BOLUS, num(row[2])) }) return cannot(NOT_READ)
            if (!basalRows.all { (seq, row) -> recorded(seq, PumpRecord.Kind.BASAL, num(row[1])) }) return cannot(NOT_READ)

            class Placed(val seq: Long, val record: PumpRecord, val at: Instant)
            val placed = ArrayList<Placed>()
            for ((seq, dated) in records.keys.zip(clock.inSequence(records.values.map { it.pumpTimeSec }, now))) {
                val at = dated?.at ?: if (clock.keptSince(from)) continue else return cannot(NOT_DATED)
                if (at > now + WOBBLE || dated.mayBeNewer(from)) return cannot(NOT_DATED)
                placed += Placed(seq, records.getValue(seq), minOf(at, now)) // The clocks wobble: a bolus dated seconds ahead is delivered.
            }
            placed.sortBy { it.at }

            // A bolus counts as soon as the pump's log has it. So do its carbs: from the pump's record until the store has them. Its row can be there first without them.
            // An extended one that has given nothing yet is there too, at 0 U, with its carbs (#324).
            val boluses = placed.filter { it.record.kind != PumpRecord.Kind.BASAL && (it.record.extended?.let { e -> e.given + e.toCome } ?: it.record.amount) > 0 && it.at.inWindow() }
            val withCarbs = boluses.filter { it.record.kind == PumpRecord.Kind.BOLUS }
            val toCome = placed.filter { it.at.inWindow() }.sumOf { it.record.extended?.toCome ?: 0.0 }
            val inWindow = placed.filter { it.record.kind == PumpRecord.Kind.BASAL && it.at.inWindow() }
            val basal = inWindow.mapIndexed { i, b ->
                val untilNext = inWindow.getOrNull(i + 1)?.let { Duration.between(b.at, it.at).seconds / 60.0 } ?: BASAL_EVERY
                val programmed = b.record.profileUnitsPerHour ?: scheduledRate(store, b.record.pumpTimeSec, LocalDateTime.ofInstant(b.at, clock.zone)) ?: return cannot(NOT_READ)
                BasalDelivery(b.at, minOf(untilNext, BASAL_AT_MOST), b.record.amount, programmed)
            }.filter { it.minutes > 0 }

            // Carbs logged on the phone have only the phone's wall clock, which can have read one time twice.
            val logged = store.rows(LOGGED_CARBS, near).mapNotNull {
                val wall = LocalDateTime.parse(it[0] as String, STORE_TIME)
                val read = clock.phoneRead(wall, now)
                if (read.size != 1 && (read + wall.atZone(clock.zone).toInstant()).any { at -> at.inWindow() }) return cannot(CARBS_NOT_DATED)
                read.singleOrNull()?.takeIf { at -> at.inWindow() }?.let { at -> Carbs(at, num(it[1])) }
            }
            val carbs = withCarbs.mapNotNull { b ->
                val row = given[b.seq]?.takeIf { it[3] != null }
                // Those of an extended bolus that runs count whole: the rest of its insulin counts too, as still to come.
                b.record.extended?.let { carbsWithBolus(b.at, row?.get(3)?.let(::num) ?: b.record.carbs, it.given + it.toCome, b.record.requested) }
                    ?: row?.let { carbsWithBolus(b.at, it) } ?: carbsWithBolus(b.at, b.record.carbs, b.record.amount, b.record.requested)
            } + logged

            val pumps = latestProfile(store)?.profile ?: return cannot(NOT_READ)
            val profile = pumps.onPhoneClock(ahead)
            // Each basal row counts against the rate scheduled at its time of day, as the phone reads that
            // time. Daylight saving or a set pump clock can put a row from before it in another segment.
            val misread = inWindow.any { b ->
                val phone = LocalDateTime.ofInstant(b.at, clock.zone).let { it.hour * 60 + it.minute }
                val pump = (b.record.pumpTimeSec / 60).toInt()
                (-1..1).none { pumps.basalRateAt(pump + it) == profile.basalRateAt(phone) }
            }
            if (misread) return cannot(NOT_DATED)
            return Result.success(
                SuggestionInputs(
                    now = now,
                    glucose = sameReadingOnce(glucose.filter { it.time.inWindow() }),
                    boluses = boluses.map { Bolus(it.at, it.record.amount, it.record.bolusId, later = it.record.kind == PumpRecord.Kind.LATER) },
                    basal = basal,
                    carbs = carbs.sortedBy { it.time },
                    profile = profile,
                    settings = settings,
                    toCome = toCome,
                ),
            )
        }

        /** The active profile as the pump last gave it, by its own time of day; null when it never has. */
        fun latestProfile(store: Store): CapturedProfile? =
            // The engine stamps each capture after the one before it, so the last one is the newest whatever the zone did.
            store.rows(LATEST_PROFILE, emptyList()).firstOrNull()?.let { CapturedProfile(profile(it[0]), it[1] as String) }

        /**
         * The basal rate scheduled at [pumpTimeSec] on the pump's clock, for a basal record with none of its own (#327): by the
         * active profile as last captured by then, [phoneWall] on the phone's clock, which stamps the captures. Null when there is no such capture. A change shows once it is captured: within the hour, as a rule.
         */
        fun scheduledRate(store: Store, pumpTimeSec: Long, phoneWall: LocalDateTime): Double? =
            store.rows(PROFILE_BY, listOf(phoneWall.format(STORE_TIME))).firstOrNull()?.let { profile(it[0]).basalRateAt((pumpTimeSec / 60).toInt()) }

        // Every bolus that delivered insulin, Control-IQ's automatic ones included; `insulin` is
        // what was delivered, so a stopped bolus counts what it gave. A cancelled bolus's carbs
        // are entered again with the next one, so they go uncounted.
        private const val BOLUSES = "select seq_num, t, insulin, carbs, requested_insulin from bolus_events where t >= ? and t <= ? and insulin > 0 order by t"

        // Every basal row at the rate the pump ran: Control-IQ's, its suspensions, profile basal and
        // Connor's own temp rates. Each counts against the profile's rate at that time.
        private const val BASAL = "select seq_num, t, duration_mins, basal_rate, profile_basal_rate from basal_events " +
            "where t >= ? and t <= ? and duration_mins > 0 and basal_rate is not null order by t"

        /** Every basal row with a rate, whatever its length: each has the pump's record. */
        private const val BASAL_RATES = "select seq_num, basal_rate from basal_events where t >= ? and t <= ? and basal_rate is not null"

        // Carbs logged on the watch or phone.
        private const val LOGGED_CARBS = "select t, grams from carb_entries where t >= ? and t <= ? and grams > 0 order by t"

        private const val PROFILE_BY = "select segments_json from profile_settings where idp = active_idp and captured_at <= ? order by captured_at desc limit 1"

        private const val LATEST_PROFILE = "select segments_json, captured_at from profile_settings where idp = active_idp order by captured_at desc limit 1"

        /** The pump's answer about its last bolus and its record of it are this close on its clock. */
        private const val SAME_BOLUS_SEC = 120L

        /** The store and the pump's record hold one amount, read by two parsers. */
        private const val SAME_AMOUNT = 0.005

        private fun num(v: Any?) = (v as Number).toDouble()

        /** The carbs entered with the bolus in a [BOLUSES] row, or null with none. */
        private fun carbsWithBolus(at: Instant, row: List<Any?>) = carbsWithBolus(at, row[3]?.let(::num), num(row[2]), row[4]?.let(::num))

        /** The [grams] entered with a bolus, or null with none. A bolus with no amount [requested] delivered no share of one, as in PumpForecastRecord. */
        private fun carbsWithBolus(at: Instant, grams: Double?, delivered: Double, requested: Double?): Carbs? {
            if (grams == null || grams <= 0) return null
            return Carbs(at, grams, CarbSource.WITH_BOLUS, if (requested != null && requested > 0) delivered / requested else 0.0)
        }

        private fun profile(segmentsJson: Any?) = PumpProfile(
            JsonParser.parseString(segmentsJson as String).asJsonArray.map { s ->
                val a = s.asJsonArray
                ProfileSegment(a[0].asInt, a[1].asDouble, a[2].asDouble, a[3].asDouble, a[4].asDouble)
            },
        )

        /** Two readings this close are one reading seen by two sources (the pump's and Dexcom Share's). */
        internal val SAME_READING: Duration = Duration.ofSeconds(150)

        private val STORE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        /**
         * Reads [store] (the engine's `harmonic.sqlite`) from [LOOKBACK] before [from] to
         * [to]. Its times are wall-clock times in [zone], already on the phone's clock: the
         * app stores the pump's times through its clock (#86).
         */
        fun read(store: Store, zone: ZoneId, from: Instant, to: Instant): SuggestionHistory {
            val lo = LocalDateTime.ofInstant(from - LOOKBACK, zone).format(STORE_TIME)
            val hi = LocalDateTime.ofInstant(to, zone).format(STORE_TIME)
            fun time(v: Any?) = LocalDateTime.parse(v as String, STORE_TIME).atZone(zone).toInstant()
            val window = listOf(lo, hi)

            // A reading with no value is a gap: it is not read.
            val glucose = store.rows(
                "select t, bg from cgm_readings where t >= ? and t <= ? and bg is not null order by t", window,
            ).map { Glucose(time(it[0]), num(it[1])) }

            val given = store.rows(BOLUSES, window)
            val boluses = given.map { Bolus(time(it[1]), num(it[2])) }
            val basal = store.rows(BASAL, window).map { BasalDelivery(time(it[1]), num(it[2]), num(it[3]), it[4]?.let(::num)) }
            val carbs = (given.mapNotNull { carbsWithBolus(time(it[1]), it) } +
                store.rows(LOGGED_CARBS, window).map { Carbs(time(it[0]), num(it[1])) }).sortedBy { it.time }

            // The active profile as captured over time; a capture holds until the next.
            // The window's captures, and the last one before it.
            val profiles = store.rows(
                "select captured_at, segments_json from profile_settings where idp = active_idp " +
                    "and captured_at >= coalesce((select max(captured_at) from profile_settings " +
                    "where idp = active_idp and captured_at <= ?), '') and captured_at <= ? order by captured_at",
                window,
            ).map { row -> time(row[0]) to profile(row[1]) }
            return SuggestionHistory(glucose, boluses, basal, carbs, profiles)
        }

        private fun sameReadingOnce(readings: List<Glucose>): List<Glucose> {
            val kept = ArrayList<Glucose>()
            for (g in readings.sortedBy { it.time }) {
                if (kept.isEmpty() || Duration.between(kept.last().time, g.time) >= SAME_READING) kept += g
            }
            return kept
        }

        /** The rows of a time-sorted list after [from] up to [now], found by binary search. */
        private fun <T> List<T>.window(from: Instant, now: Instant, at: (T) -> Instant): List<T> {
            fun firstAfter(t: Instant): Int {
                var lo = 0
                var hi = size
                while (lo < hi) {
                    val mid = (lo + hi) ushr 1
                    if (at(this[mid]) <= t) lo = mid + 1 else hi = mid
                }
                return lo
            }
            return subList(firstAfter(from), firstAfter(now))
        }
    }
}
