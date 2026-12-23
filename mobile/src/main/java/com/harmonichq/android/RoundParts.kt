package com.harmonichq.android

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.harmonichq.android.AdvisorHistory.carbRatioAt
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.PreBolusRecord
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.Glucose
import com.harmonichq.suggestions.PumpProfile
import com.harmonichq.ui.tuning.ControlIq
import com.harmonichq.ui.tuning.InTheWay
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.R
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BasalDeliveryHistoryLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant

// What the overnight basal round, the carb ratio round and the overnight correction round have in common, beside TuningRounds. The carb-rise test has its own of each.

/** What else a round goes by, beside [app], which the carb-rise test goes by too. */
internal class RoundSources(
    val app: CarbRiseTest.Sources,
    val pumpClock: () -> PumpClock,
    /** Whether a pre-bolus waits for its second part; null when that cannot be read. */
    val preBolusPending: () -> Boolean?,
    /** A round of another kind runs, or its report is not answered. */
    val otherRound: () -> Boolean,
    /** What the pump's history says it gave as basal, from just before one time to another. Throws when it cannot be read. */
    val basal: (Instant, Instant) -> List<OvernightBasal.Basal>,
    /** The correction factor to turn a change of glucose into units, mg/dL per unit: the measured one, with the overnight corrections left out, or, with none, the pump's at that time. */
    val correctionFactor: (Instant) -> Double?,
) {
    companion object {
        /** The app's own. */
        fun of(app: Context, otherRound: () -> Boolean) = RoundSources(
            app = CarbRiseTest.sources(app),
            pumpClock = { HarmonicData.pumpClock(app) },
            preBolusPending = { runCatching { PreBolusRecord.pending(app, System.currentTimeMillis()) != null }.getOrNull() },
            otherRound = otherRound,
            basal = { from, until -> basal(app, from, until) },
            correctionFactor = { at -> correctionFactor(app, at) },
        )

        /** The connected pump's basal records over that time, and the one in force as it began. */
        private suspend fun records(app: Context, from: Instant) =
            HistoryLogDatabase.getDatabase(app).historyLogDao()
                .getItemsForTypesSince(Prefs(app).currentPumpSid(), listOf(BASAL), (from - Duration.ofHours(24)).epochSecond - Dates.JANUARY_1_2008_UNIX_EPOCH).first()

        private fun basal(app: Context, from: Instant, until: Instant): List<OvernightBasal.Basal> {
            val items = runBlocking { records(app, from) }
            val all = items.zip(HarmonicData.pumpClock(app).inSequence(items.map { it.pumpTimeSec }, Instant.now())).mapNotNull { (item, dated) ->
                val log = item.parse() as? BasalDeliveryHistoryLog ?: return@mapNotNull null
                OvernightBasal.Basal(
                    dated?.at ?: return@mapNotNull null, log.profileBasalRate / 1000.0,
                    temporary = log.commandedRateSource in TEMPORARY, stopped = log.commandedRateSource == SUSPENDED || log.commandedRate == 0 && log.profileBasalRate > 0,
                    suspended = log.commandedRateSource == SUSPENDED, given = if (log.commandedRateSource == SUSPENDED) 0.0 else log.commandedRate / 1000.0,
                )
            }
            return listOfNotNull(all.lastOrNull { it.at <= from }) + all.filter { it.at > from && it.at <= until }
        }

        private fun correctionFactor(app: Context, at: Instant): Double? = factors(app, at) { measured, pumps -> measured?.withoutNights?.value ?: pumps }

        /** The highest of the correction factor measured, with the overnight corrections and without, and the pump's at that time: what a reading that comes out low is held against. */
        fun highestFactor(app: Context, at: Instant): Double? = factors(app, at) { measured, pumps -> listOfNotNull(measured?.estimate?.value, measured?.withoutNights?.value, pumps).maxOrNull() }

        private fun factors(app: Context, at: Instant, of: (CorrectionFactorEstimate?, Double?) -> Double?): Double? {
            val profile = AdvisorHistory.profile(app)?.profile
            val clock = HarmonicData.pumpClock(app)
            val measured = CorrectionFactorEstimate.of(TuningRounds.of(app).record.value.readings(TuningSetting.CORRECTION_FACTOR)) { then ->
                with(AdvisorHistory) { profile?.carbRatioAt(then, clock, Instant.now()) }
            }
            return of(measured, null.orOn(profile, at, clock, Instant.now()))
        }

        private const val BASAL = 279

        /** What the pump says drives the basal: 0 suspended, 1 the profile, 2 a temporary rate, 3 Control-IQ, 4 Control-IQ over a temporary rate. */
        private const val SUSPENDED = 0
        private val TEMPORARY = setOf(2, 4)
    }
}

/** The correction factor to go by, mg/dL per unit: the measured one, with the overnight corrections left out, or, with none, that of the pump's [profile] at the time of day it had [at] then. Null when neither is known. */
internal fun CorrectionFactorEstimate?.orOn(profile: PumpProfile?, at: Instant, clock: PumpClock, now: Instant): Double? =
    (this?.withoutNights?.value ?: profile?.let { p ->
        clock.aheadOfPhone(now)?.let { ahead -> at.atZone(clock.zone).let { p.onPhoneClock(ahead).segmentAt(it.hour * 60 + it.minute)?.isf } }
    })?.takeIf { it.isFinite() && it > 0 }

/** What stands in the way of a Start, but for what is [own] to one kind: glucose outside [glucose] is one. Named in the order the panel gives them. */
internal suspend fun RoundSources.inTheWay(rounds: TuningRounds, notices: RoundNotices, now: Instant, glucose: IntRange, own: suspend () -> InTheWay? = { null }): InTheWay? {
    val newest = withContext(Dispatchers.IO) { app.feed.latest() }
    val age = newest?.let { Duration.between(Instant.ofEpochMilli(it.timeMs), now) }
    val asked = app.carbsAsked()
    val bolusing = app.bolusUnderWay()
    val onBoard = app.onBoard()
    return when {
        asked != null && asked > 0 -> InTheWay.carbsNeeded(asked)
        newest == null || age!! > NO_READING_AFTER -> InTheWay.NoReading
        newest.mgdl == null && newest.bound == Bound.ABOVE -> InTheWay("Blood sugar", ">400")
        newest.mgdl?.let { it in glucose } != true -> InTheWay.bloodSugar(newest.mgdl)
        age > CarbRise.GAP -> InTheWay.OldReading
        !app.connected() -> InTheWay.PumpNotConnected
        bolusing == true -> InTheWay.BolusRunning
        bolusing == null -> InTheWay.NoBolusStatus
        asked == null -> InTheWay.NoCarbsAsked
        onBoard != null && onBoard > CarbRise.MAX_ON_BOARD -> InTheWay.onBoard(onBoard)
        preBolusPending() != false -> InTheWay("Pre-bolus", "Pending")
        else -> own() ?: InTheWay.NotificationsOff.takeIf { !notices.on() } ?: lastCarbsInTheWay(rounds, now)
    }
}

private suspend fun RoundSources.lastCarbsInTheWay(rounds: TuningRounds, now: Instant): InTheWay? {
    val history = withContext(Dispatchers.IO) { app.history(now) } ?: return InTheWay.NoLastCarbs
    val logged = try {
        rounds.lastCarbs(now - CarbRise.CARBS_GONE_AFTER)
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Timber.e(e, "RoundParts: the carb logs could not be read")
        return InTheWay.NoLastCarbs
    }
    val last = (history.carbs.filter { it.grams > 0 && it.time <= now }.map { it.time } + listOfNotNull(logged)).maxOrNull() ?: return null
    return Duration.between(last, now).takeIf { it < CarbRise.CARBS_GONE_AFTER }?.let { InTheWay.lastCarbs(it.toMinutes().coerceAtLeast(0)) }
}

/** As on Now: no reading for this long is none. */
private val NO_READING_AFTER: Duration = Duration.ofMinutes(30)

/** A round of any kind pauses suggested boluses: from its Start until it has ended and the pump says Control-IQ is on. */
internal fun roundPausesBoluses(context: Context) =
    CarbRiseTest.of(context).pausesBoluses || OvernightBasalRound.of(context).pausesBoluses || CarbRatioRound.of(context).pausesBoluses ||
        OvernightCorrectionRound.of(context).pausesBoluses

/** Whether a round of another kind than [kind] is there: from its Start until its report is answered and the pump says Control-IQ is on. */
internal fun anotherRound(context: Context, kind: RoundKind) =
    kind != RoundKind.CARB_RISE_TEST && CarbRiseTest.of(context).let { !it.state.startable || it.pausesBoluses } ||
        kind != RoundKind.OVERNIGHT_BASAL && OvernightBasalRound.of(context).let { !it.state.startable || it.pausesBoluses } ||
        kind != RoundKind.CARB_RATIO && CarbRatioRound.of(context).let { !it.state.startable || it.pausesBoluses } ||
        kind != RoundKind.OVERNIGHT_CORRECTION && OvernightCorrectionRound.of(context).let { !it.state.startable || it.pausesBoluses }

/** What the pump says Control-IQ is, as a round's screens have it. */
internal val ControlIqWatch.shown get() = when (status().state) {
    ControlIqWatch.State.ON -> ControlIq.On
    ControlIqWatch.State.OFF -> ControlIq.Off
    ControlIqWatch.State.UNKNOWN -> ControlIq.Unknown
}

/**
 * The going rule (docs/design/tuning-rounds.md): a round went [at] before it had begun to measure, which leaves no report. The pump is asked then, at [askedAt].
 * [saidOn] once it answered On, which is watched for [WATCHED_FOR]; [stands] once Control-IQ is or may be off, and he is to turn it on.
 */
internal data class Going(val at: Instant, val askedAt: Instant, val saidOn: Boolean = false, val stands: Boolean = false) {
    /** Nothing is asked of him: the pump is watched only in case Control-IQ goes off after all. */
    val onlyWatched get() = saidOn && !stands

    /** The pump has a moment to say what Control-IQ is. */
    fun awaitsAnswer(now: Instant) = !saidOn && !stands && now < askedAt + ANSWER_WITHIN

    /** Where that stands with what the pump says now; null once nothing more can come of it, or [anotherRound] has taken over. */
    fun next(status: ControlIqWatch.Status, now: Instant, anotherRound: Boolean): Going? = when (status.state) {
        ControlIqWatch.State.ON -> when {
            stands -> null
            // An answer from before the watch was over says nothing of its end.
            status.confirmedAt!! >= at + WATCHED_FOR || anotherRound -> null
            else -> copy(saidOn = true)
        }
        ControlIqWatch.State.OFF -> if (onlyWatched && anotherRound) null else copy(stands = true)
        ControlIqWatch.State.UNKNOWN -> when {
            stands || awaitsAnswer(now) -> this
            saidOn -> takeIf { !anotherRound }
            else -> copy(stands = true)
        }
    }

    /** When to look at it again, with nothing asked of him; null while something is. */
    fun lookAt(now: Instant): Instant? = if (awaitsAnswer(now)) askedAt + ANSWER_WITHIN else if (onlyWatched) at + WATCHED_FOR else null

    companion object {
        /** How long the pump has to answer before a round that went says to turn Control-IQ on. */
        val ANSWER_WITHIN: Duration = Duration.ofSeconds(10)
        /** How long after a round went with Control-IQ on it is still looked at. */
        private val WATCHED_FOR: Duration = Duration.ofMinutes(30)
    }
}

/** A round's notifications on the Rounds channel, whose buttons and swipes go to [actions], and its alarm. */
internal class RoundNotices(private val context: Context, private val actions: Class<out BroadcastReceiver>) {
    /** The app's notifications, and the Rounds channel. */
    fun on(): Boolean {
        channel()
        return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** False, with nothing posted, without the permission. */
    fun post(id: Int, title: String, lines: List<String>, alert: Boolean, tap: PendingIntent, swiped: String, buttons: List<Pair<String, PendingIntent>>, stays: Boolean = true): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        channel()
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.harmonic_mark)
            .setContentTitle(title)
            .setContentText(lines.joinToString(" · "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
            .setOnlyAlertOnce(!alert)
            .setSilent(!alert)
            .setOngoing(stays)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(false)
            .setContentIntent(tap)
            .setDeleteIntent(action(swiped))
            .apply { buttons.forEach { (name, does) -> addAction(0, name, does) } }
            .build()
        NotificationManagerCompat.from(context).notify(id, n)
        return true
    }

    fun cancel(id: Int) = NotificationManagerCompat.from(context).cancel(id)

    /** Opens the app, with [extra] set on the intent when there is one. */
    fun open(what: String, extra: String? = null): PendingIntent = PendingIntent.getActivity(
        context, what.hashCode(),
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)?.apply { if (extra != null) putExtra(extra, true) } ?: Intent(),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun action(what: String): PendingIntent = PendingIntent.getBroadcast(
        context, what.hashCode(), Intent(context, actions).setAction(what), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun channel() = context.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(CHANNEL, "Rounds", NotificationManager.IMPORTANCE_HIGH))

    /** Wakes the phone with [what] at that time, which a sleeping phone would let pass; null for no more. */
    fun wake(at: Instant?, what: String) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val wake = action(what)
        if (at == null) alarms.cancel(wake)
        else if (Glucose.exactAlarmsAllowed(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), wake)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), wake)
    }

    companion object {
        private const val CHANNEL = "harmonic-rounds"

        /** Turn Control-IQ on alerts again after this. */
        private val ON_AGAIN_AFTER: Duration = Duration.ofMinutes(15)

        /** Whether Turn Control-IQ on is due to sound again, or for the first time, after it did [last]. */
        fun due(last: Instant?, now: Instant) = last == null || Duration.between(last, now).abs() >= ON_AGAIN_AFTER

        /** The next time it is. One that is due has just alerted, or waits for notifications to be on again: the next comes after it either way. */
        fun next(last: Instant?, now: Instant): Instant = ((last ?: now) + ON_AGAIN_AFTER).takeIf { it > now } ?: (now + ON_AGAIN_AFTER)
    }
}

/** The straight line that fits readings best: its value at [start], and its slope. */
internal class StraightLine private constructor(private val from: Instant, private val start: Double, val perHour: Double) {
    fun at(time: Instant) = start + perHour * OvernightBasal.hours(Duration.between(from, time))

    companion object {
        /** Two or more readings, each when and mg/dL. */
        fun through(readings: List<Pair<Instant, Double>>): StraightLine {
            val from = readings.first().first
            val x = readings.map { OvernightBasal.hours(Duration.between(from, it.first)) }
            val y = readings.map { it.second }
            val (mx, my) = x.average() to y.average()
            val perHour = x.zip(y).sumOf { (a, b) -> (a - mx) * (b - my) } / x.sumOf { (it - mx) * (it - mx) }
            return StraightLine(from, my - perHour * mx, perHour)
        }
    }
}

/** What a round came to once it was settled: a [reading], or what spoiled it. */
internal data class Found(val reading: Reading? = null, val spoiled: Verdict.Spoiled? = null) {
    fun json(): JSONObject = JSONObject().putOpt("reading", reading?.let(TuningFile::reading))
        .putOpt("spoiledBy", spoiled?.by?.name)

    companion object {
        fun of(o: JSONObject) = Found(o.optJSONObject("reading")?.let(TuningFile::reading), TuningFile.spoiled(o))
    }
}

/** Why [round] was spoiled [by], in the report's words, and when. [carbs] is what it says of carbs that ended it, and [eaten] of those he says he ate. */
internal fun reason(round: Round, by: SpoiledBy, carbs: String, eaten: String): Pair<String, Instant?> = when (by) {
    SpoiledBy.CONTROL_IQ_UNCONFIRMED -> "Control-IQ unknown" to round.unconfirmed!!.firstOrNull()?.from
    SpoiledBy.HISTORY_MISSING -> "No history" to round.missing.firstOrNull()?.from
    SpoiledBy.NO_READING -> "No reading" to null
    SpoiledBy.NOT_LEVEL -> "Not level" to round.ending!!.at
    SpoiledBy.OTHER_CARBS -> eaten to null
    SpoiledBy.TEMPORARY_BASAL -> "Temporary basal" to null
    SpoiledBy.BASAL_STOPPED -> "Basal stopped" to null
    SpoiledBy.NOT_STEADY -> "Not steady" to null
    SpoiledBy.NO_CORRECTION_FACTOR -> "No correction factor" to null
    SpoiledBy.BOLUS_CANCELED -> "Bolus canceled" to null
    SpoiledBy.BOLUS_EXTENDED -> "Extended bolus" to null
    SpoiledBy.PRE_BOLUS -> "Pre-bolus" to null
    SpoiledBy.BASAL_CHANGED -> "Basal changed" to null
    SpoiledBy.SMALL_DROP -> "Small drop" to null
    SpoiledBy.ENDED_TOO_SOON, SpoiledBy.CARBS_NOT_LOGGED, SpoiledBy.NO_CARB_RATIO -> ended(round.ending!!.by, carbs) to round.ending.at
}

/** The same of a verdict that is known to be [Verdict.Spoiled], as [OvernightCorrectionRound] has it. */
internal fun reason(round: Round, spoiled: Verdict, carbs: String, eaten: String) = reason(round, (spoiled as Verdict.Spoiled).by, carbs, eaten)

internal fun ended(by: EndedBy, carbs: String) = when (by) {
    EndedBy.BOLUS, EndedBy.AUTOMATIC_BOLUS -> "Bolus"
    EndedBy.CARBS, EndedBy.RESCUE_CARBS -> carbs
    EndedBy.CONTROL_IQ_ON -> "Control-IQ on"
    EndedBy.WEARER, EndedBy.FINISHED -> "Ended"
}

/** Writes [json] whole or not at all: the new file takes the old one's place once it is on the disk. */
internal fun File.keepWhole(json: JSONObject) {
    parentFile?.mkdirs()
    val whole = File("$path.new")
    whole.outputStream().use { it.write(json.toString().toByteArray()); it.fd.sync() }
    check(whole.renameTo(this)) { "$name was not kept" }
}
