package com.harmonichq.watch

import android.content.Context
import android.os.PowerManager
import com.harmonichq.clock.PumpClock
import com.harmonichq.android.HarmonicPreBolus
import com.harmonichq.android.ListeningService
import com.harmonichq.android.MealsOnWatch
import com.harmonichq.android.SuggestionsOnWatch
import com.harmonichq.android.pumpCommands
import com.harmonichq.android.runningExtended
import com.harmonichq.android.stillRuns
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.ControlX2PumpLink
import com.harmonichq.bolus.ControlX2Quotes
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Glucose
import com.harmonichq.ui.now.RunningExtended
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.controlx2.DataStore
import com.jwoglom.controlx2.shared.util.SendType
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.builders.LastBolusStatusRequestBuilder
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQIOBRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BolusCalcDataSnapshotResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQIOBResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBGResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogParser.LOG_MESSAGE_CLASS_TO_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import timber.log.Timber
import java.time.Instant

/**
 * The watch link for as long as CommService runs: CommService starts it, hands
 * it every pump message, and stops it. It lives with the service, not an
 * activity, so the watch is answered with the phone's screens closed.
 *
 * ControlX2's calculator ([ControlX2Quotes]) reads a [DataStore]. ControlX2's
 * own, which [com.harmonichq.android.ControlX2PumpLink] also reads, is filled
 * only by MainActivity while it is open, so the link keeps its own, fed from
 * the pump messages CommService hands it. That store and its quotes are made
 * once per process, as [ControlX2Quotes] observes forever.
 */
object HarmonicWatch {
    private val pump by lazy { Pump() }
    private var quotes: ControlX2Quotes? = null
    @Volatile private var watch: ConnectIqWatch? = null

    /** Starts the link. Call it on the main thread. Nothing it does can stop the pump service starting. */
    fun start(context: Context, history: HistoryLogRepo) = try {
        end()
        val app = context.applicationContext
        pump.history = history
        pump.clock = { HarmonicData.pumpClock(app) }
        pump.sendPumpCommands = pumpCommands(app)
        pump.requests = { HarmonicBolus.requests(app) }
        val quotes = quotes ?: ControlX2Quotes(pump.ds, pump.sendPumpCommands, { HarmonicBolus.requests(app)?.lastBolus() }).also { quotes = it }
        watch = ConnectIqWatch(SdkGarminConnect(app), { HarmonicBolus.requests(app) }, quotes, Glucose.feed(app), pump, HarmonicPreBolus.of(app), advice = SuggestionsOnWatch(app) { carbLog(app).copy() }, meals = MealsOnWatch(app), power = app.getSystemService(PowerManager::class.java), recognizers = { AndroidRecognizer.all(app) })
            .also { it.start() }
        carbLog(app).copy()
    } catch (e: Exception) {
        Timber.e(e, "HarmonicWatch: not started")
    }

    private var carbLog: WatchCarbLog? = null

    private fun carbLog(app: Context) = carbLog ?: WatchCarbLog(CoroutineScope(SupervisorJob() + Dispatchers.IO), { HarmonicBolus.requests(app)?.loggedCarbs().orEmpty() }) { all ->
        HarmonicData.logWatchCarbs(app, all.map { HarmonicData.WatchCarbs(it.id, it.time * 1000, it.grams) })
    }.also { carbLog = it }

    /** Every pump message, on the pump thread. */
    fun onPumpMessage(message: Message) {
        if (watch != null) pump.onPumpMessage(message)
    }

    /** Asks the watch to open Harmonic on [what] the phone asks of him: [WatchLink.SUGGESTION] or [WatchLink.CARBS_NEEDED]. */
    fun open(what: String) {
        watch?.open(what) ?: Timber.w("HarmonicWatch: not opened: the link is not running")
    }

    /** The pump service ends: stops the link, and what stands under that service's notification. Call it on the main thread. */
    fun stop() {
        end()
        ListeningService.stop()
    }

    private fun end() {
        watch?.stop()
        watch = null
    }

    /** ControlX2's pump connection and bolus history, as the watch's state shows them. */
    internal class Pump : WatchPump {
        val ds = DataStore()
        @Volatile var history: HistoryLogRepo? = null
        /** The pump's clock (#86): the watch gets every bolus time on the phone's clock. */
        @Volatile var clock: () -> PumpClock = { PumpClock.unmeasured(java.time.ZoneId.systemDefault()) }
        @Volatile var sendPumpCommands: (SendType, List<Message>) -> Unit = { _, _ -> }
        @Volatile var requests: () -> BolusRequests? = { null }
        @Volatile override var onBoardMilliunits: Long? = null
        @Volatile private var recordedExtended: RunningExtended? = null
        override val extended get() = recordedExtended?.takeIf { it.stillRuns(System.currentTimeMillis(), requests()) }
            ?.run { WatchExtended(pumpBolus, hundredths, atOnceMilliunits, toComeMilliunits, untilMs) }
        @Volatile private var pumpLastBolus: Pair<Int, PastBolus>? = null
        override val lastBolus get() = pumpLastBolus?.second
        @Volatile private var askedMs = 0L

        override val connected get() = ControlX2PumpLink.connected

        fun onPumpMessage(message: Message) {
            when (message) {
                is BolusCalcDataSnapshotResponse -> ds.bolusCalcDataSnapshot.postValue(message)
                is LastBGResponse -> ds.bolusCalcLastBG.postValue(message)
                is ControlIQIOBResponse -> onBoardMilliunits = message.pumpDisplayedIOB
                is LastBolusStatusAbstractResponse -> if (message.timestamp > 0) {
                    pumpLastBolus = message.bolusId to PastBolus(clock().moments(listOf(message.timestamp), Instant.now()).single().epochSecond, message.deliveredVolume)
                }
            }
        }

        /** The bolus history, with the pump's last bolus added when the history has not caught up with it. */
        override suspend fun boluses(sinceSec: Long): List<PastBolus> {
            val sid = ControlX2PumpLink.pumpSid
            val history = history
            val records = if (sid == null || history == null) emptyList() else history.getLatestItemsForTypes(sid, TYPES, BOLUSES).first()
                .mapNotNull { runCatching { it.parse() }.getOrNull() }
                .sortedBy { it.sequenceNum }
                .let { logs -> logs.zip(clock().moments(logs.map { it.pumpTimeSec }, Instant.now())) }
            recordedExtended = runningExtended(records.map { (log, at) -> log to at.toEpochMilli() })
            val logged = records.mapNotNull { (log, at) -> (log as? BolusDeliveryHistoryLog)?.let { it to at } }
                // An extended bolus has a record every five minutes: it is one, at the time it began (#324).
                .groupBy { (log, _) -> log.bolusID.takeIf { log.requestedLater > 0 } ?: log }.values
                .map { records -> records.last().first to records.first().second }
                .filter { (log, _) -> log.deliveredTotal > 0 }
                .map { (log, at) -> log.bolusID to PastBolus(at.epochSecond, log.deliveredTotal.toLong()) }
            val last = pumpLastBolus?.takeIf { (id, _) -> logged.none { it.first == id } }
            return (logged + listOfNotNull(last)).map { it.second }.filter { it.time >= sinceSec }.sortedBy { it.time }
        }

        /** Asks for insulin on board, the last bolus and new history, at most every [ASK_EVERY_MS]. */
        override fun ask() {
            val now = System.currentTimeMillis()
            if (!connected || now - askedMs < ASK_EVERY_MS) return
            askedMs = now
            sendPumpCommands(SendType.STANDARD, listOf(
                ControlIQIOBRequest(),
                LastBolusStatusRequestBuilder.create(ControlX2PumpLink.apiVersion),
                HistoryLogStatusRequest(),
            ))
        }
    }

    /** Enough of the pump's bolus history for the watch's day, automatic boluses included, and the records of an extended one, 96 over 8 hours. */
    private const val BOLUSES = 200
    /** A bolus, and the start and the end of an extended one's later part. */
    private val TYPES = listOf(BolusDeliveryHistoryLog::class.java, BolexActivatedHistoryLog::class.java, BolexCompletedHistoryLog::class.java).mapNotNull(LOG_MESSAGE_CLASS_TO_ID::get)
    /** Just under the watch link's 10 seconds during a bolus, so insulin on board keeps up with it. */
    private const val ASK_EVERY_MS = 9_000L
}
