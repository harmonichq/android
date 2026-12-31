package com.harmonichq.android

import android.content.Context
import android.os.SystemClock
import com.harmonichq.bolus.SentExtended
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.StoreReads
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
import com.harmonichq.suggestions.StopLog
import com.harmonichq.ui.settings.SuggestionSettings
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BasalDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg1HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.ControlIQUserModeChangeHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.PumpingSuspendedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import timber.log.Timber
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The suggestions' inputs on the phone: the engine's store, each row dated by the connected pump's own record
 * in ControlX2's history log, and the glucose feed's readings ([SuggestionHistory.inputsNow], issue #181),
 * with the ones the pump rejected marked.
 */
object AdvisorHistory {
    /** The rules' inputs [now], or a failure that says why there are none. It reads databases: call it off the main thread. */
    fun inputs(app: Context, now: Instant, s: SuggestionSettings, clock: PumpClock): Result<SuggestionInputs> = try {
        check(HarmonicData.storeFile(app).exists()) { "no store yet" }
        check(HarmonicData.pumpHistoryReady) { "the pump's history is not ready" }
        val readings = Feed.feed(app).since(now.toEpochMilli() - SuggestionHistory.LOOKBACK.toMillis())
        // Dexcom's LOW is under 40 and has no value: it is passed as 40, as Now's chart draws it, so that the low check stops a bolus.
        val glucose = readings.mapNotNull { r -> r.value()?.let { Glucose(Instant.ofEpochMilli(r.timeMs), it.toDouble()) } }
        val asked = SystemClock.elapsedRealtime()
        StoreReads.read(app) { store ->
            SuggestionHistory.inputsNow(store::rows, log(app), clock, now, glucose, SuggestionLimits(s.maxOnBoardHundredths / 100.0, s.largestMinutes))
        }.also { check(SystemClock.elapsedRealtime() - asked < LATE_MS) { "the store took too long to read" } }.map { inputs ->
            val rejected = rejected(app, now, clock, now)
            inputs.copy(glucose = inputs.glucose.map { g -> g.copy(accepted = rejected.none { it.isOf(g.time, g.mgdl.roundToInt()) }) }, newestHasNoValue = readings.maxByOrNull { it.timeMs }?.let { it.mgdl == null && it.bound != Bound.BELOW } ?: false)
        }.onFailure { Timber.w("AdvisorHistory: %s", it.message) }
    } catch (e: Exception) {
        Timber.e(e, "AdvisorHistory: the history could not be read")
        Result.failure(IllegalStateException("Could not read the pump's history"))
    }

    /** The pump's active profile as last captured, or null when there is none to read. It reads a database: call it off the main thread. */
    fun profile(app: Context): CapturedProfile? = HarmonicData.storeFile(app).takeIf { it.exists() }?.let {
        runCatching {
            StoreReads.read(app) { store -> SuggestionHistory.latestProfile(store::rows) }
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
    fun scheduledRate(app: Context, pumpTimeSec: Long): Double? = HarmonicData.storeFile(app).takeIf { it.exists() }?.let {
        runCatching {
            val phoneWall = LocalDateTime.of(2008, 1, 1, 0, 0).plusSeconds(HarmonicData.pumpClock(app).onPhoneClock(pumpTimeSec))
            StoreReads.read(app) { store -> SuggestionHistory.scheduledRate(store::rows, pumpTimeSec, phoneWall) }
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

    /** The connected pump's bolus and basal records, a bolus with the carbs entered with it and an extended one with its later part (#324). It reads a database: call it off the main thread. */
    fun log(app: Context) = PumpLog { wall ->
        val from = wall.toEpochSecond(ZoneOffset.UTC) - Dates.JANUARY_1_2008_UNIX_EPOCH
        val items = HistoryLogDatabase.getDatabase(app).historyLogDao().getItemsForTypesSince(Prefs(app).currentPumpSid(), listOf(BOLUS, BASAL, REQUESTED, LATER_STARTED, PROGRESS, LATER_ENDED), from)
        val records = runBlocking { items.first() }.sortedBy { it.seqId }.map { it to it.parse() }
        val progress = records.mapNotNull { it.second as? BolusDeliveryHistoryLog }.filter { it.requestedLater > 0 }.associateBy { it.bolusID }
        val ends = records.mapNotNull { it.second as? BolexCompletedHistoryLog }.associateBy { it.bolusId }
        val begun = records.mapNotNull { (_, log) -> (log as? BolusCompletedHistoryLog)?.bolusId?.takeIf { progress[it]?.requestedNow != 0 } ?: (log as? BolexActivatedHistoryLog)?.bolusId?.takeIf { progress[it]?.requestedNow == 0 } }.toHashSet()
        val grams = HashMap<Int, Double>() // By the bolus's id. A bolus is asked for before it is over.
        val parts = LaterParts()
        fun bolus(at: Long, id: Int, units: Double, requested: Double, atOnce: Double = units): PumpRecord {
            val last = progress[id]
            val end = ends[id]
            val whole = last?.let { (it.requestedNow + it.requestedLater) / 1000.0 } ?: (requested + (end?.insulinRequested ?: 0f))
            val given = end?.let { atOnce + it.insulinDelivered } ?: last?.let { max(units, it.deliveredTotal / 1000.0) }
            val toCome = if (end == null && last?.bolusDeliveryStatus == BolusDeliveryHistoryLog.BolusDeliveryStatus.STARTED) max(0.0, whole - given!!) else 0.0
            return PumpRecord(PumpRecord.Kind.BOLUS, at, units, requested = whole, carbs = grams[id], bolusId = id, extended = given?.let { PumpRecord.Extended(it, toCome) })
        }
        fun later(at: Long, id: Int, units: Double) = if (units > 0) PumpRecord(PumpRecord.Kind.LATER, at, units, bolusId = id) else null
        records.mapNotNull { (item, log) ->
            when (log) {
                is BolusRequestedMsg1HistoryLog -> null.also { grams[log.bolusId] = log.carbAmount.toDouble() }
                is BolusCompletedHistoryLog -> if (progress[log.bolusId]?.requestedNow == 0) null else bolus(item.pumpTimeSec, log.bolusId, log.insulinDelivered.toDouble(), log.insulinRequested.toDouble())
                // One with nothing at once is known by the start of its later part, as in Harmonic's store (PumpRows).
                is BolexActivatedHistoryLog -> if (progress[log.bolusId]?.requestedNow == 0) bolus(item.pumpTimeSec, log.bolusId, 0.0, 0.0) else null
                is BolusDeliveryHistoryLog -> if (log.requestedLater == 0) null else {
                    val atOnce = log.requestedNow / 1000.0
                    val more = parts.progress(log.bolusID, log.deliveredTotal / 1000.0, atOnce)
                    // The newest records come first after an outage: until its start is here, all it had given by the first of these counts there.
                    if (begun.add(log.bolusID)) bolus(item.pumpTimeSec, log.bolusID, atOnce + more, 0.0, atOnce) else later(item.pumpTimeSec, log.bolusID, more)
                }
                is BolexCompletedHistoryLog -> later(item.pumpTimeSec, log.bolusId, parts.end(log.bolusId, log.insulinDelivered.toDouble()))
                is BasalDeliveryHistoryLog -> PumpRecord(PumpRecord.Kind.BASAL, item.pumpTimeSec, log.commandedRate / 1000.0, programmedRate(log.profileBasalRate))
                else -> null
            }?.let { item.seqId to it }
        }.toMap()
    }

    /**
     * Whether the pump never took [sent], an extended bolus it gave no answer to (#324): the phone has every record from the last one before it was
     * sent up to [newest], and none is of its number. False while that is not known. It reads a database: call it off the main thread.
     */
    fun neverTook(app: Context, sent: SentExtended, newest: Long, now: Instant): Boolean {
        val sid = Prefs(app).currentPumpSid()
        val dao = HistoryLogDatabase.getDatabase(app).historyLogDao()
        val at = Instant.ofEpochSecond(sent.sentAt)
        val from = (at - LOOKBACK).epochSecond - Dates.JANUARY_1_2008_UNIX_EPOCH
        fun read() = runBlocking { dao.getItemsForTypesSince(sid, listOf(BOLUS, BASAL, REQUESTED, LATER_STARTED, PROGRESS, LATER_ENDED), from).first() }.sortedBy { it.seqId }
        val items = read()
        val dates = HarmonicData.pumpClock(app).inSequence(items.map { it.pumpTimeSec }, now)
        val before = items.zip(dates).lastOrNull { (_, date) -> date != null && date.latest <= at - CLOCKS_DIFFER }?.first?.seqId ?: return false
        // Its numbers are read before its records: one that is stored between the two is then missing, not passed over.
        val here = dao.getAllIds(sid, before, newest).toSet()
        if (newest < before || !(before..newest).all(here::contains)) return false
        return read().filter { it.seqId > before && it.typeId != BASAL }.none { item -> item.parse().let { it == null || bolusId(it) == sent.pumpBolusId } }
    }

    /** The number of the bolus a record is of; null for one of none. */
    internal fun bolusId(log: HistoryLog): Int? = when (log) {
        is BolusRequestedMsg1HistoryLog -> log.bolusId
        is BolusCompletedHistoryLog -> log.bolusId
        is BolexActivatedHistoryLog -> log.bolusId
        is BolusDeliveryHistoryLog -> log.bolusID
        is BolexCompletedHistoryLog -> log.bolusId
        else -> null
    }

    /** The connected pump's stops up to [now], with what bears on them (#378). [newest] is the number of its newest record, as it answered. It reads a database: call it off the main thread. */
    fun stops(app: Context, now: Instant, newest: Long?): StopLog {
        val sid = Prefs(app).currentPumpSid()
        val dao = HistoryLogDatabase.getDatabase(app).historyLogDao()
        val from = (now - SuggestionHistory.LOOKBACK - ANY_ZONE).epochSecond - Dates.JANUARY_1_2008_UNIX_EPOCH
        fun read() = runBlocking { dao.getItemsForTypesSince(sid, listOf(SUSPENDED, RESUMED, MODE, BASAL) + FILLS, from).first() }
        // Its numbers are read before its records: one that is stored between the two is then missing, not passed over.
        val here = read().firstOrNull()?.let { dao.getAllIds(sid, it.seqId, Long.MAX_VALUE) }.orEmpty().toSet()
        val items = read()
        return StopLog(items.associate { it.seqId to StopLog.Record(it.kind(), it.pumpTimeSec) }, newest) { range ->
            range.all(here::contains)
        }
    }

    /** One that cannot be read is taken for the kind that rules a stop out. */
    private fun HistoryLogItem.kind() = when (typeId) {
        SUSPENDED -> if ((parse() as? PumpingSuspendedHistoryLog)?.reason == PumpingSuspendedHistoryLog.SuspendReason.USER_ABORTED) StopLog.Kind.STOPPED_BY_WEARER else StopLog.Kind.STOPPED
        RESUMED -> StopLog.Kind.RESUMED
        MODE -> (parse() as? ControlIQUserModeChangeHistoryLog).let { if (it == null || EXERCISE in listOf(it.currentUserMode, it.previousUserMode)) StopLog.Kind.EXERCISE else StopLog.Kind.OTHER }
        in FILLS -> StopLog.Kind.SITE
        else -> StopLog.Kind.OTHER
    }

    /** Inputs that took this long to read are of a moment too long ago to suggest from. */
    private const val LATE_MS = 10_000L

    /** What the pump writes for a rate it does not give. */
    private const val NO_VALUE = 0xFFFF

    /** pumpX2's and the pump's type ids. */
    private const val BOLUS = 20
    private const val BASAL = 279
    private const val REQUESTED = 64

    /** Of an extended bolus's later part: its start, how far it is, and its end. */
    private const val LATER_STARTED = 59
    private const val PROGRESS = 280
    private const val LATER_ENDED = 21
    private const val SUSPENDED = 11
    private const val RESUMED = 12
    private const val MODE = 229

    /** A cartridge, a cannula and tubing filled. */
    private val FILLS = listOf(33, 61, 63)

    /** Control-IQ's Exercise, as [MODE] names it. */
    private const val EXERCISE = 2

    /** Far enough back to have a record from before a time, whatever zone the pump's clock is in: it writes one every five minutes. */
    private val LOOKBACK: Duration = Duration.ofDays(1)

    /** The phone's and the pump's clocks are not read closer than this. */
    private val CLOCKS_DIFFER: Duration = Duration.ofMinutes(1)

    /** The most the pump's wall clock is from UTC. */
    private val ANY_ZONE: Duration = Duration.ofHours(14)

    /** Two times this close are of one reading: they come five minutes apart. */
    private val SAME_READING: Duration = Duration.ofSeconds(150)

    /** What a reading Dexcom reports as LOW is passed as, in mg/dL. */
    private const val LOW = 40
}
