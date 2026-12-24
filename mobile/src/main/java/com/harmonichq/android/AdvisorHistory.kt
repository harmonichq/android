package com.harmonichq.android

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.Glucose as Feed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.suggestions.CapturedProfile
import com.harmonichq.suggestions.Glucose
import com.harmonichq.suggestions.SuggestionHistory
import com.harmonichq.suggestions.SuggestionInputs
import com.harmonichq.suggestions.SuggestionLimits
import com.harmonichq.suggestions.PumpLog
import com.harmonichq.suggestions.PumpProfile
import com.harmonichq.suggestions.PumpRecord
import com.harmonichq.ui.settings.SuggestionSettings
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BasalDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg1HistoryLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import timber.log.Timber
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.roundToInt

/**
 * The suggestions' inputs on the phone: the engine's store, each row dated by the connected pump's own record
 * in ControlX2's history log, and the glucose feed's readings ([SuggestionHistory.inputsNow], issue #181),
 * with the ones the pump rejected marked.
 */
object AdvisorHistory {
    /** The rules' inputs [now], or a failure that says why there are none. It reads databases: call it off the main thread. */
    fun inputs(app: Context, now: Instant, s: SuggestionSettings, clock: PumpClock): Result<SuggestionInputs> = try {
        val file = HarmonicData.storeFile(app)
        check(file.exists()) { "no store yet" }
        check(HarmonicData.pumpHistoryReady) { "the pump's history is not ready" }
        val readings = Feed.feed(app).since(now.toEpochMilli() - SuggestionHistory.LOOKBACK.toMillis())
        // Dexcom's LOW is under 40 and has no value: it is passed as 40, as Now's chart draws it, so that the low check stops a bolus.
        val glucose = readings.mapNotNull { r -> r.value()?.let { Glucose(Instant.ofEpochMilli(r.timeMs), it.toDouble()) } }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            SuggestionHistory.inputsNow({ sql, args -> rows(db, sql, args) }, log(app), clock, now, glucose, SuggestionLimits(s.maxOnBoardHundredths / 100.0, s.largestMinutes))
        }.map { inputs ->
            val rejected = rejected(app, now, clock, now)
            inputs.copy(glucose = inputs.glucose.map { g -> g.copy(accepted = rejected.none { it.isOf(g.time, g.mgdl.roundToInt()) }) }, newestHasNoValue = readings.maxByOrNull { it.timeMs }?.let { it.mgdl == null && it.bound != Bound.BELOW } ?: false)
        }.onFailure { Timber.w("AdvisorHistory: %s", it.message) }
    } catch (e: Exception) {
        Timber.e(e, "AdvisorHistory: the history could not be read")
        Result.failure(IllegalStateException("Could not read the pump's history"))
    }

    /** The pump's active profile as last captured, or null when there is none to read. It reads a database: call it off the main thread. */
    fun profile(app: Context): CapturedProfile? = HarmonicData.storeFile(app).takeIf { it.exists() }?.let { file ->
        runCatching {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db -> SuggestionHistory.latestProfile { sql, args -> rows(db, sql, args) } }
        }.onFailure { Timber.w(it, "AdvisorHistory: the profile could not be read") }.getOrNull()
    }

    /** The carb ratio this profile has at [at], by the time of day its pump, whose clock is [clock], had then; null when that is not known. */
    fun PumpProfile.carbRatioAt(at: Instant, clock: PumpClock, now: Instant): Double? =
        // The pump's lead over the phone is measured as of now. The time's own offset would count a clock change since as lead.
        clock.aheadOfPhone(now)?.let { ahead ->
            val time = at.atZone(clock.zone)
            onPhoneClock(ahead).segmentAt(time.hour * 60 + time.minute)?.carbRatio
        }

    /**
     * The profile's rate in the pump's basal record, U/h: [milliunits] as recorded; null for the pump's "no value", which it can give while
     * Control-IQ has stopped the basal (#327). The engine reads it the same way (`tandemsource_map._basal_rows`).
     */
    fun programmedRate(milliunits: Int): Double? = if (milliunits == NO_VALUE) null else milliunits / 1000.0

    /** The rate the pump's profile had at [pumpTimeSec] on the pump's own clock ([SuggestionHistory.scheduledRate]); null when that is not known. It reads a database: call it off the main thread. */
    fun scheduledRate(app: Context, pumpTimeSec: Long): Double? = HarmonicData.storeFile(app).takeIf { it.exists() }?.let { file ->
        runCatching {
            val phoneWall = LocalDateTime.of(2008, 1, 1, 0, 0).plusSeconds(HarmonicData.pumpClock(app).onPhoneClock(pumpTimeSec))
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db -> SuggestionHistory.scheduledRate({ sql, args -> rows(db, sql, args) }, pumpTimeSec, phoneWall) }
        }.onFailure { Timber.w(it, "AdvisorHistory: the scheduled rate could not be read") }.getOrNull()
    }

    /** Whether the pump rejected the reading taken at [reading], by its history as fetched so far (issue #177). It reads a database: call it off the main thread. */
    fun wasRejected(app: Context, reading: Instant, clock: PumpClock, now: Instant): Boolean =
        rejected(app, reading, clock, now).any { it.isOf(reading, Feed.feed(app).since(reading.toEpochMilli()).firstOrNull()?.takeIf { r -> r.timeMs == reading.toEpochMilli() }?.value()) }

    /**
     * A reading the pump rejected (#181). It marks every moment it can be from, whatever the phone's zone did
     * since. The feed may also have kept it where [instant][PumpClock.instant] puts it: from before the phone's own
     * clock was put right, or from an app that dated it so. Another reading can be there, so that one must have its value.
     */
    private class Rejected(val canBe: Set<Instant>, val kept: Instant, val mgdl: Int) {
        fun isOf(time: Instant, value: Int?) = canBe.any { it.near(time) } || (value == mgdl && kept.near(time))
    }

    /** The readings the pump rejected in the [SuggestionHistory.LOOKBACK] before [until], or since. */
    private fun rejected(app: Context, until: Instant, clock: PumpClock, now: Instant): List<Rejected> {
        val from = (until - SuggestionHistory.LOOKBACK - ANY_ZONE).epochSecond - Dates.JANUARY_1_2008_UNIX_EPOCH
        val items = HistoryLogDatabase.getDatabase(app).historyLogDao().getItemsForTypesSince(Prefs(app).currentPumpSid(), listOf(PumpForecastRecord.REJECTED), from)
        return runBlocking { items.first() }.mapNotNull(PumpForecastRecord::rejection).map { (t, mgdl) -> Rejected(clock.canBe(t, now), clock.instant(t), if (Bound.of(mgdl) == Bound.BELOW) LOW else mgdl) }
    }

    /** What the rules are given for it; null for Dexcom's HIGH, which has no number. */
    private fun GlucoseReading.value() = mgdl ?: LOW.takeIf { bound == Bound.BELOW }

    private fun Instant.near(other: Instant) = Duration.between(this, other).abs() <= SAME_READING

    /** The connected pump's bolus and basal records, a bolus with the carbs entered with it. It reads a database: call it off the main thread. */
    fun log(app: Context) = PumpLog { wall ->
        val from = wall.toEpochSecond(ZoneOffset.UTC) - Dates.JANUARY_1_2008_UNIX_EPOCH
        val items = HistoryLogDatabase.getDatabase(app).historyLogDao().getItemsForTypesSince(Prefs(app).currentPumpSid(), listOf(BOLUS, BASAL, REQUESTED), from)
        val grams = HashMap<Int, Double>() // By the bolus's id. A bolus is asked for before it is over.
        runBlocking { items.first() }.sortedBy { it.seqId }.mapNotNull { item ->
            when (val log = item.parse()) {
                is BolusRequestedMsg1HistoryLog -> null.also { grams[log.bolusId] = log.carbAmount.toDouble() }
                is BolusCompletedHistoryLog -> PumpRecord(PumpRecord.Kind.BOLUS, item.pumpTimeSec, log.insulinDelivered.toDouble(), requested = log.insulinRequested.toDouble(), carbs = grams[log.bolusId], bolusId = log.bolusId)
                is BasalDeliveryHistoryLog -> PumpRecord(PumpRecord.Kind.BASAL, item.pumpTimeSec, log.commandedRate / 1000.0, programmedRate(log.profileBasalRate))
                else -> null
            }?.let { item.seqId to it }
        }.toMap()
    }

    private fun rows(db: SQLiteDatabase, sql: String, args: List<String>): List<List<Any?>> =
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            buildList {
                while (c.moveToNext()) add((0 until c.columnCount).map { i ->
                    when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        else -> c.getString(i)
                    }
                })
            }
        }

    /** What the pump writes for a rate it does not give. */
    private const val NO_VALUE = 0xFFFF

    /** pumpX2's and the pump's type ids. */
    private const val BOLUS = 20
    private const val BASAL = 279
    private const val REQUESTED = 64

    /** The most the pump's wall clock is from UTC. */
    private val ANY_ZONE: Duration = Duration.ofHours(14)

    /** Two times this close are of one reading: they come five minutes apart. */
    private val SAME_READING: Duration = Duration.ofSeconds(150)

    /** What a reading Dexcom reports as LOW is passed as, in mg/dL. */
    private const val LOW = 40
}
