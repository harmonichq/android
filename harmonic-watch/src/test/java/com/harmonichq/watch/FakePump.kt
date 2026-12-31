package com.harmonichq.watch

import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.PumpLink
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.ApiVersion
import com.jwoglom.pumpx2.pump.messages.models.KnownApiVersion
import com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CancelBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RemoteCarbEntryRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBolusStatusV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.CancelBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.RemoteCarbEntryResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse

/**
 * A pump with made-up numbers, answering at once, as the bolus layer and the
 * watch link both reach it. A cancelled bolus stops at [deliveredBeforeCancel]
 * thousandths of a unit. An extended bolus's later part runs once [finish] has its
 * part at once in, and a stop has given [laterBeforeStop] of it (#324).
 */
class FakePump : PumpLink, WatchPump {
    class Bolus(val id: Int, val requested: Long, var delivered: Long, val later: Long = 0, val type: Int = 0, val status: Int = 3)

    lateinit var phone: BolusRequests

    override var connected = true
    override val bolusAllowed = true
    override val controlX2Pending = false
    override val pumpSid: Int? = 1001
    override val apiVersion: ApiVersion = KnownApiVersion.API_V2_5.get()

    override var onBoardMilliunits: Long? = 2415
    override var lastBolus: PastBolus? = null
    var history = listOf(PastBolus(1_800_000_000L, 3215))
    var asked = 0
    /** What the pump's history has running of an extended bolus. */
    override var extended: WatchExtended? = null

    /** The history cannot be read, as a broken database might fail. */
    var historyFails = false
    var historyReads = 0

    override suspend fun boluses(sinceSec: Long): List<PastBolus> {
        historyReads++
        if (historyFails) throw IllegalStateException("history cannot be read")
        return history.filter { it.time >= sinceSec }
    }
    override fun ask() { asked++ }

    val boluses = mutableListOf<InitiateBolusRequest>()
    val carbs = mutableListOf<RemoteCarbEntryRequest>()
    var running: Bolus? = null
    var laterPart: Bolus? = null
    var laterBeforeStop = 500L
    val stops = mutableListOf<Int>()
    var last = Bolus(id = 199, requested = 1000, delivered = 1000)
    var deliveredBeforeCancel = 1215L
    /** True: a cancel stops the bolus but its reply waits until [replyToCancel]. */
    var holdCancelReply = false
    @Volatile private var heldReply: Message? = null
    val cancelReplyHeld get() = heldReply != null
    /** False: it takes a bolus and its answer is lost. */
    var answersBolus = true
    private var nextBolusId = 200

    /** Runs as the phone asks what bolus is running, before the answer. */
    var onRead: () -> Unit = {}

    /** Sends the cancel reply [holdCancelReply] held back. */
    fun replyToCancel() {
        heldReply?.let { heldReply = null; phone.onPumpMessage(it) }
    }

    /** The running bolus finishes, all of it delivered. */
    fun finish() {
        last = running!!.also { it.delivered = it.requested }
        if (last.later > 0) laterPart = Bolus(last.id, last.later, 0, type = 4, status = 0)
        running = null
    }

    override fun send(message: Message) = receive(message)
    override fun sendBolus(request: InitiateBolusRequest) = receive(request)

    private fun receive(message: Message) {
        if (!connected) return
        val answer: Message? = when (message) {
            is BolusPermissionRequest -> BolusPermissionResponse(0, nextBolusId++, 0)
            is TimeSinceResetRequest -> TimeSinceResetResponse(500_000_000L, 1_000_000L)
            is RemoteCarbEntryRequest -> RemoteCarbEntryResponse(0).also { carbs += message }
            is InitiateBolusRequest -> {
                boluses += message
                running = Bolus(message.bolusID, message.totalVolume, 0, message.extendedVolume, type = if (message.extendedVolume > 0) 8 else 0)
                InitiateBolusResponse(0, message.bolusID, 0).takeIf { answersBolus }
            }
            is CancelBolusRequest -> {
                stops += message.bolusId
                val r = running
                val later = laterPart
                if (r != null && r.id == message.bolusId) {
                    last = r.also { it.delivered = deliveredBeforeCancel }
                    running = null
                    CancelBolusResponse(0, message.bolusId, 0)
                } else if (later != null && later.id == message.bolusId) {
                    last = later.also { it.delivered = laterBeforeStop }
                    laterPart = null
                    CancelBolusResponse(0, message.bolusId, 0)
                } else {
                    CancelBolusResponse(1, message.bolusId, 2)
                }
            }
            is CurrentBolusStatusRequest -> running.also { onRead() }
                ?.let { CurrentBolusStatusResponse(1, it.id, 0, it.requested, 0, 0) }
                ?: CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0)
            is LastBolusStatusV2Request ->
                LastBolusStatusV2Response(0, last.id, 0, last.delivered, last.status, 0, last.type, 0, last.requested)
            else -> null
        }
        if (holdCancelReply && answer is CancelBolusResponse) heldReply = answer
        else if (answer != null) phone.onPumpMessage(answer)
    }
}
