package com.harmonichq.watch.simulator

import com.harmonichq.bolus.PumpLink
import com.harmonichq.watch.PastBolus
import com.harmonichq.watch.WatchPump
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.ApiVersion
import com.jwoglom.pumpx2.pump.messages.models.KnownApiVersion
import com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CancelBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RemoteCarbEntryRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.BolusCalcDataSnapshotRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQIOBRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQInfoV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQSleepScheduleRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBGRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBolusStatusV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.CancelBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.RemoteCarbEntryResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BolusCalcDataSnapshotResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQIOBResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse.SleepSchedule
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBGResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import timber.log.Timber

/**
 * Debug builds only. A pump that exists only in this process, for the watch
 * simulator link: it answers the PumpX2 messages the bolus layer, the
 * calculator and the watch's state ask for, [ANSWER_MS] later, on its own
 * thread, through [answer]. A bolus delivers [UNITS_PER_SECOND_THOUSANDTHS]
 * thousandths of a unit a second, so there is time to cancel it. Nothing here
 * touches Bluetooth or a real pump.
 */
class SimulatedPump(private val answer: (Message) -> Unit) : PumpLink, WatchPump {
    private class Bolus(val id: Int, val requested: Long, val startMs: Long, var delivered: Long = 0)

    private val thread = Executors.newSingleThreadScheduledExecutor { Thread(it, "SimulatedPump") }
    private var nextBolusId = 200
    private var running: Bolus? = null
    private var last: Bolus? = null
    private val given = mutableListOf(PastBolus(System.currentTimeMillis() / 1000 - 2 * 3600, 3215))

    private val events = mutableListOf<String>()

    override val connected = true
    override val bolusAllowed = true
    override val controlX2Pending = false
    override val pumpSid: Int = 90_001
    override val apiVersion: ApiVersion = KnownApiVersion.API_V2_5.get()

    override val onBoardMilliunits: Long
        @Synchronized get() {
            settle()
            val now = System.currentTimeMillis() / 1000
            // Made up: each bolus wears off in a straight line over 4 hours.
            val fromGiven = given.sumOf { (it.milliunits * (1.0 - (now - it.time) / (4.0 * 3600)).coerceIn(0.0, 1.0)).toLong() }
            return fromGiven + (running?.delivered ?: 0)
        }

    override val lastBolus: PastBolus? @Synchronized get() { settle(); return given.lastOrNull() }

    override suspend fun boluses(sinceSec: Long): List<PastBolus> = synchronized(this) {
        settle()
        given.filter { it.time >= sinceSec }
    }

    /** Its history has no later part: it gives an extended bolus's part at once alone. */
    override val extended = null

    override fun ask() {}

    override fun send(message: Message) = receive(message)
    override fun sendBolus(request: InitiateBolusRequest) = receive(request)

    /** A running bolus, as "number: delivered of requested" in thousandths, or null. */
    @Synchronized fun runningText(): String? { settle(); return running?.let { "#${it.id}: ${it.delivered} of ${it.requested}" } }

    /** What happened, newest last, for the simulator's screen. */
    @Synchronized fun events(): List<String> = events.toList()

    fun stop() { thread.shutdownNow() }

    private fun receive(message: Message) {
        thread.schedule({
            val reply = synchronized(this) { replyTo(message) }
            if (reply != null) runCatching { answer(reply) }.onFailure { Timber.tag(TAG).e(it, "answer failed") }
        }, ANSWER_MS, TimeUnit.MILLISECONDS)
    }

    private fun replyTo(message: Message): Message? {
        settle()
        return when (message) {
            is BolusPermissionRequest -> BolusPermissionResponse(0, nextBolusId++, 0)
            is TimeSinceResetRequest -> TimeSinceResetResponse(pumpTime(), 1_000_000L)
            is RemoteCarbEntryRequest -> RemoteCarbEntryResponse(0).also { note("carbs ${message.carbs} g for #${message.bolusId}") }
            is InitiateBolusRequest -> if (running != null) {
                InitiateBolusResponse(1, message.bolusID, 1)
            } else {
                running = Bolus(message.bolusID, message.totalVolume, System.currentTimeMillis())
                note("bolus #${message.bolusID} started: ${message.totalVolume} thousandths")
                InitiateBolusResponse(0, message.bolusID, 0)
            }
            is CancelBolusRequest -> {
                val r = running
                if (r != null && r.id == message.bolusId) {
                    finish(r)
                    note("bolus #${r.id} canceled at ${r.delivered} of ${r.requested} thousandths")
                    CancelBolusResponse(0, message.bolusId, 0)
                } else {
                    note("cancel #${message.bolusId}: no such bolus running")
                    CancelBolusResponse(1, message.bolusId, 2)
                }
            }
            is CurrentBolusStatusRequest -> running
                ?.let { CurrentBolusStatusResponse(1, it.id, 0, it.requested, 0, 0) }
                ?: CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0)
            is LastBolusStatusV2Request -> last
                ?.let { LastBolusStatusV2Response(0, it.id, 0, it.delivered, 3, 0, 0, 0, it.requested) }
                ?: LastBolusStatusV2Response(0, 0, 0, 0, 0, 0, 0, 0, 0)
            // Made-up bolus settings: 1 unit per 10 g, target 110 mg/dL, 1 unit per 40 mg/dL.
            is BolusCalcDataSnapshotRequest ->
                BolusCalcDataSnapshotResponse(false, 0, onBoardMilliunits, 120, 110, 40, true, 10_000, 25_000, 0, false, false, false)
            is LastBGRequest -> LastBGResponse(0, 0, 0)
            // Control-IQ on.
            is ControlIQInfoV2Request -> ControlIQInfoV2Response(true, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0)
            is ControlIQSleepScheduleRequest -> SleepSchedule(0, 0, 0, 0).let { none -> ControlIQSleepScheduleResponse(none, none, none, none) }
            // Basal running, as set.
            is HomeScreenMirrorRequest -> HomeScreenMirrorResponse(4, 255, 200, 200, 200, HomeScreenMirrorResponse.BasalStatusIcon.BASAL.id(), 0, false, true)
            is ControlIQIOBRequest -> ControlIQIOBResponse(0, 0, 0, onBoardMilliunits, 1)
            else -> null
        }
    }

    /** Moves the running bolus on to now; a bolus that has delivered everything finishes. */
    private fun settle() {
        val r = running ?: return
        r.delivered = ((System.currentTimeMillis() - r.startMs) * UNITS_PER_SECOND_THOUSANDTHS / 1000).coerceAtMost(r.requested)
        if (r.delivered >= r.requested) {
            finish(r)
            note("bolus #${r.id} delivered: ${r.delivered} thousandths")
        }
    }

    private fun finish(r: Bolus) {
        running = null
        last = r
        if (r.delivered > 0) given += PastBolus(System.currentTimeMillis() / 1000, r.delivered)
    }

    private fun note(what: String) {
        Timber.tag(TAG).i(what)
        events += what
        if (events.size > 12) events.removeAt(0)
    }

    companion object {
        const val TAG = "WatchSimulator"
        /** Its clock: seconds since 2008, on UTC. */
        fun pumpTime() = System.currentTimeMillis() / 1000 - 1_199_145_600L
        private const val ANSWER_MS = 300L
        /** 0.05 units a second: a 1.50-unit bolus takes 30 seconds. */
        private const val UNITS_PER_SECOND_THOUSANDTHS = 50L
    }
}
