package com.harmonichq.android

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import com.harmonichq.data.PreBolusRecord
import com.harmonichq.data.SuggestionRecord
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.bolus.ControlX2PumpLink as BolusPump
import com.harmonichq.bolus.Outcome
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Glucose as Feed
import com.harmonichq.oref.Bolus
import com.harmonichq.oref.CarbsChange
import com.harmonichq.oref.CarbsLive
import com.harmonichq.oref.Change
import com.harmonichq.oref.Glucose
import com.harmonichq.oref.LastBolus
import com.harmonichq.oref.Live
import com.harmonichq.oref.Moment
import com.harmonichq.oref.Oref0
import com.harmonichq.oref.Oref0History
import com.harmonichq.oref.Oref0Settings
import com.harmonichq.oref.Oref0Suggestion
import com.harmonichq.clock.PumpClock
import com.harmonichq.oref.Suggestions
import com.harmonichq.ui.now.CarbsNeeded
import com.harmonichq.ui.now.Suggestion
import com.harmonichq.ui.settings.SuggestionSettings
import com.harmonichq.ui.settings.SuggestionsLink
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.R
import com.jwoglom.controlx2.shared.util.SendType
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.builders.ControlIQInfoRequestBuilder
import com.jwoglom.pumpx2.pump.messages.builders.LastBolusStatusRequestBuilder
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusAbstractResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Suggested boluses on the phone, for as long as CommService runs: CommService starts it, hands it
 * every pump message, and stops it. At each new Dexcom reading it asks the pump whether Control-IQ's
 * Sleep is on, for its last bolus, its clock and whether a bolus is running, then asks oref0
 * ([Suggestions] decides what that does). A bolus starting, from any source, withdraws the live
 * suggestion at once (issue #85). The
 * live suggestion shows on Now ([shown]) and in a notification that alerts once when it starts,
 * updates silently, and goes when it ends or is dismissed. While Control-IQ's Sleep is on it shows on
 * Now only, with no notification (so nothing reaches the watch); if Sleep ends during its run, the
 * notification comes then, alerting once. Every run is kept in [SuggestionRecord].
 *
 * It never doses by itself: Deliver, on Now or the notification, sends one bolus through
 * Harmonic's bolus layer, only while that amount is still the live one.
 *
 * Carbs needed rides on the same answers ([shownCarbs]): oref0's carbs while its forecast goes low
 * even with the basal cut, on Now and in its own notification on the same channel, which alerts once
 * when it starts. Dismiss hides it until oref0 stops asking; it doses nothing.
 */
object HarmonicSuggestions {
    /** The live suggestion as Now shows it: null with none, or a dismissed one. Read on the main thread. */
    var shown by mutableStateOf<Suggestion?>(null)
        private set

    /** Carbs needed as Now shows it: null with none, or a dismissed one. Read on the main thread. */
    var shownCarbs by mutableStateOf<CarbsNeeded?>(null)
        private set

    private val lock = Mutex()
    private var scope: CoroutineScope? = null
    private var oref0: Oref0? = null
    private var appContext: Context? = null
    private val suggestions = Suggestions(ask = { inputs -> oref0().suggest(inputs) })

    /** The last Sleep answer from the pump, and when it came. */
    @Volatile private var sleep: Pair<Boolean, Long>? = null
    /** The pump's last bolus as it dates it (null for none that delivered insulin), and when it answered. */
    @Volatile private var lastBolus: Pair<PumpBolus?, Long>? = null
    /** Whether the pump is delivering or setting up a bolus from any source, and when it answered. */
    @Volatile private var pumpBolusing: Pair<Boolean, Long>? = null
    /** Boluses seen starting, so a reading during which one started suggests nothing. */
    @Volatile private var bolusStarts = 0

    /** Starts it. Call it on the main thread. Nothing it does can stop the pump service starting. */
    fun start(context: Context) = try {
        stop()
        val app = context.applicationContext
        appContext = app
        channel(app)
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }
        val feed = Feed.feed(app)
        s.launch {
            var lastMs = 0L
            feed.changes.collect { reading ->
                if (reading == null || reading.timeMs <= lastMs) return@collect
                lastMs = reading.timeMs
                runCatching { onReading(app) }.onFailure { Timber.e(it, "HarmonicSuggestions: a reading was not worked out") }
            }
        }
    } catch (e: Exception) {
        Timber.e(e, "HarmonicSuggestions: not started")
    }

    /** Every pump message, on the pump thread. */
    fun onPumpMessage(message: Message) {
        when (message) {
            is ControlIQInfoAbstractResponse ->
                sleep = (message.currentUserModeType == ControlIQInfoAbstractResponse.UserModeType.SLEEP) to System.currentTimeMillis()
            is LastBolusStatusAbstractResponse -> lastBolus = message.takeIf { it.timestamp > 0 && it.deliveredVolume > 0 }
                ?.let { PumpBolus(it.timestamp, it.deliveredVolume / 1000.0) } to System.currentTimeMillis()
            is CurrentBolusStatusResponse -> {
                val running = message.status == CurrentBolusStatusResponse.CurrentBolusStatus.REQUESTING ||
                    message.status == CurrentBolusStatusResponse.CurrentBolusStatus.DELIVERING
                pumpBolusing = running to System.currentTimeMillis()
                if (running) onBolusStarted()
            }
            is BolusPermissionResponse -> if (message.isPermissionGranted) onBolusStarted()
            is InitiateBolusResponse -> if (message.wasBolusInitiated()) onBolusStarted()
        }
    }

    /** A bolus started, from the phone, the watch or the pump: the live suggestion goes at once. */
    private fun onBolusStarted() {
        bolusStarts++
        val change = suggestions.bolusStarted()
        if (change is Change.Ended) scope?.launch { record(appContext ?: return@launch, "withdrawn", change.live); show(appContext ?: return@launch, null) }
    }

    /** A bolus as the pump dates it: seconds since 2008 on its own wall clock. */
    private data class PumpBolus(val pumpTimeSec: Long, val units: Double)

    /** Stops it, ending any live suggestion without a record of it lapsing. Call it on the main thread. */
    fun stop() {
        scope?.let { (it.coroutineContext[Job])?.cancel() }
        scope = null
        shown = null
        shownCarbs = null
    }

    /** Settings' link: the switch and its two values, kept in the app's preferences. */
    fun settings(context: Context): SuggestionsLink = Settings.of(context.applicationContext)

    /**
     * Deliver, from Now or the notification ([from]): one bolus of [suggestion]'s units, only if it
     * is still the live amount and a bolus may be sent now. Null, with nothing sent, otherwise.
     */
    suspend fun deliver(context: Context, suggestion: Suggestion, from: String): Answer? {
        val app = context.applicationContext
        val requests = HarmonicBolus.requests(app) ?: return null
        if (!Prefs(app).insulinDeliveryActions() || !BolusPump.connected || busy(app)) return null
        val live = lock.withLock { suggestions.take(suggestion.id) } ?: return null
        withContext(Dispatchers.Main) { show(app, null) }
        val id = UUID.randomUUID().toString()
        val answer = withContext(Dispatchers.IO) { requests.bolus(id, System.currentTimeMillis() / 1000, live.hundredths, 0) }
        record(app, "delivered", live) { put("from", from); put("outcome", answer.outcome.wire); put("bolusId", answer.id) }
        return answer
    }

    /** Dismiss, from Now or the notification: hides the run until oref0 stops suggesting. */
    suspend fun dismiss(context: Context, id: String) {
        val app = context.applicationContext
        val live = lock.withLock { if (suggestions.dismiss(id)) suggestions.live else null } ?: return
        withContext(Dispatchers.Main) { show(app, null) }
        record(app, "dismissed", live)
    }

    /** Dismiss on Carbs needed, from Now or the notification: hides it until oref0 stops asking. */
    suspend fun dismissCarbs(context: Context, id: String) {
        val app = context.applicationContext
        val live = lock.withLock { if (suggestions.dismissCarbs(id)) suggestions.carbs else null } ?: return
        withContext(Dispatchers.Main) { showCarbs(app, null) }
        recordCarbs(app, "dismissed", live)
    }

    private suspend fun onReading(app: Context) {
        val settings = Settings.of(app).settings
        val startsBefore = bolusStarts
        val asked = System.currentTimeMillis()
        if (settings.on) askPump(app, asked)
        val now = Instant.now()
        val clock = clock(app, now)
        val moment = Moment(
            now = now,
            on = settings.on,
            sleep = sleep?.takeIf { now.toEpochMilli() - it.second <= SLEEP_GOOD_FOR_MS }?.first ?: true,
            pumpConnected = BolusPump.connected,
            // Requested through delivered, from any source; or one started while the pump was asked.
            bolusBusy = busy(app) || pumpBolusing?.takeIf { it.second >= asked }?.first != false || bolusStarts != startsBefore,
            lastBolus = lastBolusSince(asked, clock),
            inputs = null,
            preBolus = withContext(Dispatchers.IO) { runCatching { PreBolusRecord.pending(app, now.toEpochMilli()) }.getOrNull() } != null,
        ).let { m ->
            // The store is read only when its inputs would be used.
            if (m.clear && clock != null) m.copy(inputs = withContext(Dispatchers.IO) { inputs(app, now, settings, clock) }) else m
        }
        val reading = lock.withLock { withContext(Dispatchers.Default) { suggestions.read(moment) } }
        carbs(app, reading.carbs)
        when (val change = reading.bolus) {
            is Change.Started -> { record(app, "offered", change.live); show(app, change.live, alert = true) }
            is Change.Updated -> { record(app, "offered", change.live); show(app, change.live, alert = notifiedRun != change.live.runId) }
            is Change.Ended -> { record(app, "lapsed", change.live); show(app, null) }
            Change.Nothing -> {}
        }
    }

    /**
     * oref0's answer now, for the Bolus panel's compare step (#123): the pump asked first, as at a
     * reading, whatever the Suggestions switch says and also while a pre-bolus is pending, with the
     * pump's last bolus counted and the panel's [grams] eaten now. It shows nothing and records nothing. A failure says, in its
     * message, what could not be read; oref0's own error comes back in its answer.
     */
    suspend fun compare(context: Context, grams: Int): Result<Oref0Suggestion> {
        val app = context.applicationContext
        val settings = Settings.of(app).settings
        val asked = System.currentTimeMillis()
        askPump(app, asked)
        val now = Instant.now()
        val clock = clock(app, now) ?: return cannot("Could not read the pump's clock")
        val last = lastBolusSince(asked, clock)
        if (last == LastBolus.Unknown) return cannot("Could not read the pump's last bolus")
        val inputs = withContext(Dispatchers.IO) { inputs(app, now, settings, clock) } ?: return cannot("Could not read the pump's history")
        val moment = Moment(now, settings.on, sleep = false, pumpConnected = BolusPump.connected, bolusBusy = false, lastBolus = last, inputs = inputs)
        val answer = lock.withLock { withContext(Dispatchers.Default) { suggestions.compare(moment, grams) } }
        return answer?.let { Result.success(it) } ?: cannot("Could not read the pump's history")
    }

    private fun cannot(why: String) = Result.failure<Oref0Suggestion>(IllegalStateException(why))

    /** The pump's clock as CommService last measured it (#86); with none recent, oref0 is not asked. */
    private fun clock(app: Context, now: Instant) =
        HarmonicData.pumpClock(app).takeIf { at -> at.measuredAt?.let { Duration.between(it, now) <= CLOCK_GOOD_FOR } == true }

    /** The pump's last bolus, as it answered since [asked], on the phone's clock; Unknown without an answer or a clock. */
    private fun lastBolusSince(asked: Long, clock: PumpClock?): LastBolus {
        val last = lastBolus?.takeIf { it.second >= asked }
        return when {
            last == null || clock == null -> LastBolus.Unknown
            last.first == null -> LastBolus.None
            else -> last.first!!.let { LastBolus.Delivered(Bolus(clock.instant(it.pumpTimeSec), it.units)) }
        }
    }

    /**
     * Asks the pump for Control-IQ's mode, its last bolus, its clock and whether a bolus is running,
     * and gives it a few seconds to answer all four.
     */
    private suspend fun askPump(app: Context, asked: Long) {
        if (!BolusPump.connected) return
        val api = BolusPump.apiVersion
        pumpCommands(app)(
            SendType.BUST_CACHE,
            listOf(ControlIQInfoRequestBuilder.create(api), LastBolusStatusRequestBuilder.create(api), TimeSinceResetRequest(), CurrentBolusStatusRequest()),
        )
        repeat(10) {
            val answered = listOf(sleep?.second, lastBolus?.second, HarmonicData.pumpClock(app).measuredAt?.toEpochMilli(), pumpBolusing?.second)
            if (answered.all { (it ?: 0) >= asked }) return
            delay(500)
        }
    }

    /** oref0's inputs from the engine's store, read onto the phone's clock, and Dexcom's readings. */
    private fun inputs(app: Context, now: Instant, s: SuggestionSettings, clock: PumpClock) = runCatching {
        val file = HarmonicData.storeFile(app)
        if (!file.exists()) return@runCatching null
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val store = Oref0History.Store { sql, args ->
                db.rawQuery(sql, args.toTypedArray()).use { c ->
                    buildList {
                        while (c.moveToNext()) add((0 until c.columnCount).map { i ->
                            when (c.getType(i)) {
                                android.database.Cursor.FIELD_TYPE_NULL -> null
                                android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                                android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                                else -> c.getString(i)
                            }
                        })
                    }
                }
            }
            val dexcom = Feed.feed(app).since(now.toEpochMilli() - Oref0History.LOOKBACK.toMillis())
                .mapNotNull { r -> r.mgdl?.let { Glucose(Instant.ofEpochMilli(r.timeMs), it.toDouble()) } }
            val history = Oref0History.read(store, clock.zone, now, now)
            val inputs = history.inputsAt(now, Oref0Settings(0.0, 0.0), dexcom) ?: return@runCatching null
            val maxBasal = MAX_BASAL_TIMES * (inputs.profile.segments.maxOfOrNull { it.basalRate } ?: 0.0)
            val prefs = Oref0Settings.ADVISOR + mapOf("maxSMBBasalMinutes" to s.largestMinutes, "maxUAMSMBBasalMinutes" to s.largestMinutes)
            inputs.copy(
                settings = Oref0Settings(s.maxOnBoardHundredths / 100.0, maxBasal, prefs),
            )
        }
    }.onFailure { Timber.e(it, "HarmonicSuggestions: the store could not be read") }.getOrNull()

    /** A bolus is running, being sent or canceled, or has no answer. */
    private fun busy(app: Context): Boolean {
        val b = HarmonicBolus.requests(app)?.current() ?: return false
        return b.running || b.outcome in setOf(Outcome.SENDING, Outcome.NO_ANSWER, Outcome.CANCELING, Outcome.CANCEL_NO_ANSWER)
    }

    private suspend fun oref0(): Oref0 = oref0 ?: Oref0.start().also { oref0 = it }

    /** The run whose notification has been posted, so one that was quiet alerts when Sleep ends. */
    @Volatile private var notifiedRun: String? = null

    /**
     * Shows [live] on Now and in the notification, or takes both away; a dismissed one shows nowhere,
     * and a quiet one on Now only.
     */
    private fun show(app: Context, live: Live?, alert: Boolean = false) {
        val s = live?.takeIf { !it.dismissed }?.let { Suggestion(it.id, it.hundredths, it.headingTo, it.stillNeeded) }
        shown = s
        val nm = NotificationManagerCompat.from(app)
        if (s == null || live.quiet) return nm.cancel(NOTIFICATION_ID)
        notifiedRun = live.runId
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val amount = "${units(s.hundredths)} U"
        val detail = listOfNotNull(s.headingTo?.let { "Heading to $it" }, s.stillNeeded?.let { "Still needed ${units(it)} U" }).joinToString(" · ")
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.bolus_icon)
            .setContentTitle("Suggested $amount")
            .setContentText(detail)
            .setOnlyAlertOnce(!alert)
            .setSilent(!alert)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(false)
            .setContentIntent(PendingIntent.getActivity(app, 0, app.packageManager.getLaunchIntentForPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE))
            .addAction(0, "Deliver", action(app, Actions.DELIVER, s))
            .addAction(0, "Dismiss", action(app, Actions.DISMISS, s))
            .build()
        nm.notify(NOTIFICATION_ID, n)
    }

    private fun action(app: Context, what: String, s: Suggestion) = PendingIntent.getBroadcast(
        app, what.hashCode(),
        Intent(app, Actions::class.java).setAction(what).putExtra(Actions.ID, s.id).putExtra(Actions.HUNDREDTHS, s.hundredths),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun channel(app: Context) {
        val c = NotificationChannel(CHANNEL, "Suggested boluses", NotificationManager.IMPORTANCE_HIGH)
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(c)
    }

    /** One line of the run's record: what happened, the amount, and oref0's answer at that moment. */
    private fun record(app: Context, kind: String, live: Live, more: JSONObject.() -> Unit = {}) = runCatching {
        val a = live.answer
        SuggestionRecord.append(app, JSONObject().apply {
            put("t", System.currentTimeMillis())
            put("run", live.runId)
            put("id", live.id)
            put("kind", kind)
            put("hundredths", live.hundredths)
            put("bg", a.bg)
            put("iob", a.iob)
            put("cob", a.cob)
            put("eventualBg", a.eventualBg)
            put("insulinReq", a.insulinReq)
            put("reason", a.reason)
            more()
        })
    }.onFailure { Timber.e(it, "HarmonicSuggestions: not recorded") }

    /** What a reading did to Carbs needed, kept and shown as a suggestion is. */
    private fun carbs(app: Context, change: CarbsChange) {
        when (change) {
            is CarbsChange.Started -> { recordCarbs(app, "offered", change.live); showCarbs(app, change.live, alert = true) }
            is CarbsChange.Updated -> { recordCarbs(app, "offered", change.live); showCarbs(app, change.live, alert = false) }
            is CarbsChange.Ended -> { recordCarbs(app, "lapsed", change.live); showCarbs(app, null) }
            CarbsChange.Nothing -> {}
        }
    }

    /** Shows [live] on Now and in its notification, or takes both away; a dismissed one shows nowhere. */
    private fun showCarbs(app: Context, live: CarbsLive?, alert: Boolean = false) {
        val c = live?.takeIf { !it.dismissed }?.let { CarbsNeeded(it.id, it.grams, it.headingTo, it.lowInMinutes) }
        shownCarbs = c
        val nm = NotificationManagerCompat.from(app)
        if (c == null) return nm.cancel(CARBS_NOTIFICATION_ID)
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val detail = listOfNotNull(c.headingTo?.let { "Heading to $it" }, c.lowInMinutes?.let { "Low in $it min" }).joinToString(" · ")
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.bolus_icon)
            .setContentTitle("Carbs needed ${c.grams} g")
            .setContentText(detail)
            .setOnlyAlertOnce(!alert)
            .setSilent(!alert)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(false)
            .setContentIntent(PendingIntent.getActivity(app, 0, app.packageManager.getLaunchIntentForPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE))
            .addAction(0, "Dismiss", PendingIntent.getBroadcast(
                app, Actions.DISMISS_CARBS.hashCode(),
                Intent(app, Actions::class.java).setAction(Actions.DISMISS_CARBS).putExtra(Actions.ID, c.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))
            .build()
        nm.notify(CARBS_NOTIFICATION_ID, n)
    }

    /** One line of Carbs needed's record, beside the suggestions': what happened, the grams, and oref0's answer. */
    private fun recordCarbs(app: Context, kind: String, live: CarbsLive) = runCatching {
        val a = live.answer
        SuggestionRecord.append(app, JSONObject().apply {
            put("t", System.currentTimeMillis())
            put("what", "carbs")
            put("run", live.runId)
            put("id", live.id)
            put("kind", kind)
            put("grams", live.grams)
            put("lowInMinutes", live.lowInMinutes)
            put("bg", a.bg)
            put("iob", a.iob)
            put("cob", a.cob)
            put("eventualBg", a.eventualBg)
            put("reason", a.reason)
        })
    }.onFailure { Timber.e(it, "HarmonicSuggestions: carbs needed not recorded") }

    /** A pre-bolus was sent (#54): a live suggestion ends now, and none is offered while it is pending. */
    fun preBolusSent(context: Context) = end(context.applicationContext)

    /** Ends a live suggestion now, as a reading that suggests nothing would. */
    private fun end(app: Context) {
        scope?.launch {
            val r = lock.withLock { suggestions.read(Moment(Instant.now(), false, false, false, false, LastBolus.Unknown, null)) }
            (r.bolus as? Change.Ended)?.let { record(app, "lapsed", it.live); show(app, null) }
            carbs(app, r.carbs)
        }
    }

    /** The notification's Deliver and Dismiss. */
    class Actions : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getStringExtra(ID) ?: return
            val s = Suggestion(id, intent.getIntExtra(HUNDREDTHS, 0), null, null)
            val pending = goAsync()
            CoroutineScope(Dispatchers.Main).launch {
                try {
                    when (intent.action) {
                        DELIVER -> deliver(context, s, from = "notification")
                        DISMISS -> dismiss(context, id)
                        DISMISS_CARBS -> dismissCarbs(context, id)
                    }
                } finally {
                    pending.finish()
                }
            }
        }

        companion object {
            const val DELIVER = "com.harmonichq.android.suggestion.DELIVER"
            const val DISMISS = "com.harmonichq.android.suggestion.DISMISS"
            const val DISMISS_CARBS = "com.harmonichq.android.suggestion.DISMISS_CARBS"
            const val ID = "id"
            const val HUNDREDTHS = "hundredths"
        }
    }

    /** The switch and its values, in the app's preferences. Off until he turns it on. */
    private class Settings(private val app: Context) : SuggestionsLink {
        private val prefs = app.getSharedPreferences("harmonic-suggestions", Context.MODE_PRIVATE)
        override var settings by mutableStateOf(
            SuggestionSettings(
                on = prefs.getBoolean("on", false),
                maxOnBoardHundredths = prefs.getInt("maxOnBoardHundredths", 1_000),
                largestMinutes = prefs.getInt("largestMinutes", 30),
            ),
        )
            private set

        override fun turn(on: Boolean) {
            prefs.edit().putBoolean("on", on).apply()
            settings = settings.copy(on = on)
            if (!on) end(app)
        }

        companion object {
            private var instance: Settings? = null
            fun of(app: Context) = instance ?: Settings(app).also { instance = it }
        }
    }

    /** Hundredths of a unit: 30 is "0.30". */
    private fun units(h: Int) = java.math.BigDecimal(h).movePointLeft(2).setScale(2).toPlainString()

    private const val CHANNEL = "harmonic-suggestions"
    private const val NOTIFICATION_ID = 5301
    private const val CARBS_NOTIFICATION_ID = 5302
    /** A Sleep answer older than this counts as none: with no answer, nothing is suggested. */
    private const val SLEEP_GOOD_FOR_MS = 15 * 60_000L
    /** The pump's clock drifts minutes a month: a measurement this old still places its times. */
    private val CLOCK_GOOD_FOR: Duration = Duration.ofHours(1)
    /** oref0's max basal: four times the profile's highest rate, its own usual cap. Its temp basal is never sent. */
    private const val MAX_BASAL_TIMES = 4.0
}
