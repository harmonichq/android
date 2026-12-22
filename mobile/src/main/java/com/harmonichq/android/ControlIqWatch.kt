package com.harmonichq.android

import android.content.Context
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV1Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant
import com.harmonichq.bolus.ControlX2PumpLink as BolusPump

/**
 * Whether the pump's Control-IQ is on, for as long as CommService runs, with no screen open (#219,
 * docs/adr/adr-219-control-iq-state.md). CommService hands it every pump message; it only listens.
 * The answers it listens for are asked for when the pump says something changed, at each new glucose
 * reading ([HarmonicSuggestions]) and at CommService's five-minute refresh.
 *
 * Each change is kept in [file], one JSON line, and told to [changes].
 */
class ControlIqWatch internal constructor(
    private val file: File,
    private val connected: () -> Boolean,
    private val clock: () -> Instant,
) {
    enum class State { ON, OFF, UNKNOWN }

    /** [confirmedAt] is when the pump last answered, also when that is too long ago to go by; null when it has not since the app started. */
    data class Status(val state: State, val confirmedAt: Instant?)

    /**
     * Control-IQ found [on] or off [at] this time, by the phone's clock. It changed after [otherwiseAt],
     * when the pump last answered the opposite: minutes before, or hours when the phone was away. That is
     * null when the app had started since, and for the first answer ever, which is kept as a change too.
     */
    data class Change(val at: Instant, val on: Boolean, val otherwiseAt: Instant?)

    private val told = MutableSharedFlow<Change>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each change as it is recorded, on or off only: that the state has become unknown is for [status] to say. */
    val changes: SharedFlow<Change> = told.asSharedFlow()

    @Volatile private var answer: Pair<Boolean, Instant>? = null
    /** When the pump last answered what the last recorded change says. */
    private var agreedAt: Instant? = null
    private var kept: List<Change>? = null

    /** The state now: unknown while the pump is not connected, or when its last answer is over [GOOD_FOR] old or dated ahead of the clock. */
    fun status(): Status {
        val (on, at) = answer ?: return Status(State.UNKNOWN, null)
        val good = connected() && Duration.between(at, clock()) in Duration.ZERO..GOOD_FOR
        return Status(if (!good) State.UNKNOWN else if (on) State.ON else State.OFF, at)
    }

    /** Every change recorded, oldest first. */
    @Synchronized
    fun recorded(): List<Change> = kept ?: read().also { kept = it }

    /** Every pump message, on the pump thread. */
    fun onPumpMessage(message: Message) {
        val on = when (message) {
            is ControlIQInfoV1Response -> message.closedLoopEnabled
            is ControlIQInfoV2Response -> message.closedLoopEnabled
            else -> return
        }
        val now = clock()
        answer = on to now
        // One that could not be written is tried again at the next answer.
        runCatching { record(on, now) }.onFailure { Timber.e(it, "ControlIqWatch: Control-IQ %s not recorded", if (on) "on" else "off") }
    }

    @Synchronized
    private fun record(on: Boolean, now: Instant) {
        if (recorded().lastOrNull()?.on != on) {
            val change = Change(now, on, agreedAt)
            append(change)
            kept = recorded() + change
            told.tryEmit(change)
        }
        agreedAt = now
    }

    private fun append(change: Change) {
        file.parentFile?.mkdirs()
        // A last line cut off mid-write is closed, so this one stands alone.
        val cutOff = file.exists() && !file.readText().endsWith("\n")
        val line = JSONObject().put("t", change.at.toEpochMilli()).put("on", change.on).putOpt("otherwiseAt", change.otherwiseAt?.toEpochMilli())
        file.appendText((if (cutOff) "\n" else "") + line + "\n")
    }

    private fun read(): List<Change> = if (!file.exists()) emptyList() else file.readLines().mapNotNull { line ->
        runCatching {
            val o = JSONObject(line)
            Change(Instant.ofEpochMilli(o.getLong("t")), o.getBoolean("on"), if (o.has("otherwiseAt")) Instant.ofEpochMilli(o.getLong("otherwiseAt")) else null)
        }.getOrNull()
    }

    companion object {
        /**
         * How long an answer stands. The pump is asked at least every five minutes, so this is two of
         * those missed, and a minute for the answer to come: one lost reply is not an unknown.
         */
        internal val GOOD_FOR: Duration = Duration.ofMinutes(11)

        fun file(context: Context) = File(context.filesDir, "harmonic-control-iq/changes.jsonl")

        private var instance: ControlIqWatch? = null

        /** The process's one. */
        @Synchronized
        fun of(context: Context): ControlIqWatch =
            instance ?: ControlIqWatch(file(context.applicationContext), { BolusPump.connected }, Instant::now).also { instance = it }
    }
}
