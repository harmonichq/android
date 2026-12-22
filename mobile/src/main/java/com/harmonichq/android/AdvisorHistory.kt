package com.harmonichq.android

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.Glucose as Feed
import com.harmonichq.oref.Glucose
import com.harmonichq.oref.Oref0History
import com.harmonichq.oref.Oref0Inputs
import com.harmonichq.oref.Oref0Settings
import com.harmonichq.oref.PumpLog
import com.harmonichq.oref.PumpRecord
import com.harmonichq.ui.settings.SuggestionSettings
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BasalDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import timber.log.Timber
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/**
 * The advisor's inputs on the phone: the engine's store, each row dated by the connected pump's own record
 * in ControlX2's history log, and the glucose feed's readings ([Oref0History.inputsNow], issue #181),
 * with the ones the pump rejected marked.
 */
object AdvisorHistory {
    /** oref0's inputs [now], or a failure that says why there are none. It reads databases: call it off the main thread. */
    fun inputs(app: Context, now: Instant, s: SuggestionSettings, clock: PumpClock): Result<Oref0Inputs> = try {
        val file = HarmonicData.storeFile(app)
        check(file.exists()) { "no store yet" }
        check(HarmonicData.pumpHistoryReady) { "the pump's history is not ready" }
        val readings = Feed.feed(app).since(now.toEpochMilli() - Oref0History.LOOKBACK.toMillis())
        // Dexcom's LOW is under 40 and has no value: it is passed as 40, as Now's chart draws it, so that the low check stops a bolus.
        val glucose = readings.mapNotNull { r -> (r.mgdl ?: LOW.takeIf { r.bound == Bound.BELOW })?.let { Glucose(Instant.ofEpochMilli(r.timeMs), it.toDouble()) } }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            Oref0History.inputsNow({ sql, args -> rows(db, sql, args) }, log(app), clock, now, glucose, Oref0Settings(0.0, 0.0))
        }.map { inputs ->
            val maxBasal = MAX_BASAL_TIMES * (inputs.profile.segments.maxOfOrNull { it.basalRate } ?: 0.0)
            val prefs = Oref0Settings.ADVISOR + mapOf("maxSMBBasalMinutes" to s.largestMinutes, "maxUAMSMBBasalMinutes" to s.largestMinutes)
            val rejected = rejected(app, now, clock)
            inputs.copy(glucose = inputs.glucose.map { g -> g.copy(accepted = rejected.none { it.near(g.time) }) }, newestHasNoValue = readings.maxByOrNull { it.timeMs }?.let { it.mgdl == null && it.bound != Bound.BELOW } ?: false, settings = Oref0Settings(s.maxOnBoardHundredths / 100.0, maxBasal, prefs))
        }.onFailure { Timber.w("AdvisorHistory: %s", it.message) }
    } catch (e: Exception) {
        Timber.e(e, "AdvisorHistory: the history could not be read")
        Result.failure(IllegalStateException("Could not read the pump's history"))
    }

    /** Whether the pump rejected the reading taken at [reading], by its history as fetched so far (issue #177). It reads a database: call it off the main thread. */
    fun wasRejected(app: Context, reading: Instant, clock: PumpClock): Boolean = rejected(app, reading, clock).any { it.near(reading) }

    /** When each reading the pump rejected in the [Oref0History.LOOKBACK] before [until], or since, was taken, on the phone's clock as PumpEvents moves the ones it accepted. */
    private fun rejected(app: Context, until: Instant, clock: PumpClock): List<Instant> {
        val from = (until - Oref0History.LOOKBACK - ANY_ZONE).epochSecond - Dates.JANUARY_1_2008_UNIX_EPOCH
        val items = HistoryLogDatabase.getDatabase(app).historyLogDao().getItemsForTypesSince(Prefs(app).currentPumpSid(), listOf(PumpForecastRecord.REJECTED), from)
        return runBlocking { items.first() }.mapNotNull(PumpForecastRecord::sensorTime).map(clock::instant)
    }

    private fun Instant.near(other: Instant) = Duration.between(this, other).abs() <= SAME_READING

    /** The connected pump's bolus and basal records. It reads a database: call it off the main thread. */
    fun log(app: Context) = PumpLog { wall ->
        val from = wall.toEpochSecond(ZoneOffset.UTC) - Dates.JANUARY_1_2008_UNIX_EPOCH
        val items = HistoryLogDatabase.getDatabase(app).historyLogDao().getItemsForTypesSince(Prefs(app).currentPumpSid(), listOf(BOLUS, BASAL), from)
        runBlocking { items.first() }.mapNotNull(::record).toMap()
    }

    private fun record(item: HistoryLogItem): Pair<Long, PumpRecord>? = when (val log = item.parse()) {
        is BolusCompletedHistoryLog -> PumpRecord(PumpRecord.Kind.BOLUS, item.pumpTimeSec, log.insulinDelivered.toDouble())
        is BasalDeliveryHistoryLog -> PumpRecord(PumpRecord.Kind.BASAL, item.pumpTimeSec, log.commandedRate / 1000.0, log.profileBasalRate / 1000.0)
        else -> null
    }?.let { item.seqId to it }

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

    /** pumpX2's and the pump's type ids. */
    private const val BOLUS = 20
    private const val BASAL = 279

    /** The most the pump's wall clock is from UTC. */
    private val ANY_ZONE: Duration = Duration.ofHours(14)

    /** Two times this close are of one reading: they come five minutes apart. */
    private val SAME_READING: Duration = Duration.ofSeconds(150)

    /** oref0's max basal: four times the profile's highest rate, its own usual cap. Its temp basal is never sent. */
    private const val MAX_BASAL_TIMES = 4.0

    /** What a reading Dexcom reports as LOW is passed as, in mg/dL. */
    private const val LOW = 40
}
