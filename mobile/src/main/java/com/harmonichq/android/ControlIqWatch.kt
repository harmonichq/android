package com.harmonichq.android

import android.content.Context
import android.os.SystemClock
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.builders.ControlIQInfoRequestBuilder
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV1Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.historyLog.ControlIQPcmChangeHistoryLog
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant
import com.harmonichq.bolus.ControlX2PumpLink as BolusPump

/**
 * Whether the pump's Control-IQ is on, for as long as CommService runs, with no screen open (#219,
 * docs/adr/adr-219-control-iq-state.md). CommService hands it every pump message. The pump is asked
 * when it connects, when it says something changed, at each new glucose reading ([HarmonicSuggestions])
 * and at CommService's five-minute refresh.
 *
 * [status] is the state now, [recorded] the changes and [gaps] the times nobody can vouch for. Off all
 * through a stretch means all three: off now, no change to on in it, and no gap in it.
 */
class ControlIqWatch internal constructor(
    private val file: File,
    private val connected: () -> Boolean,
    private val clock: () -> Instant,
    /** The time since the phone started, asleep or not: no one can set it. */
    private val elapsed: () -> Duration,
    private val pumpClock: () -> PumpClock,
    /** Asks the pump whether Control-IQ is on. */
    private val ask: () -> Unit,
) {
    enum class State { ON, OFF, UNKNOWN }

    /** [confirmedAt] is when the pump last answered, also when that no longer counts; null when it has not since the app started. */
    data class Status(val state: State, val confirmedAt: Instant?)

    /**
     * Control-IQ found [on] or off [at] this time, by the phone's clock. It changed after [otherwiseAt],
     * when it was last known to be the opposite: minutes before, or hours when the phone was away. That
     * is null only for the first answer ever, which is kept as a change too.
     */
    data class Change(val at: Instant, val on: Boolean, val otherwiseAt: Instant?) : Entry

    /**
     * The pump did not answer after [from] until [until], over [GOOD_FOR] later; null while it still has
     * not. Control-IQ can have been switched and switched back in it. [closedLoopAt] is when in it the
     * pump's history first shows the closed loop starting, so Control-IQ was on then; null shows nothing.
     * [from] equals [until] when the phone's clock was set back while the app was not running, which
     * hides how long it was.
     */
    data class Gap(val from: Instant, val until: Instant?, val closedLoopAt: Instant? = null) : Entry

    /** What the record keeps, a line each. */
    sealed interface Entry

    private class Answer(val on: Boolean, val at: Instant, val elapsed: Duration)

    private val told = MutableSharedFlow<Change>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * Each change as it is found, on or off only: that the state has become unknown is for [status] to
     * say, and a gap for [gaps]. One found in the pump's history comes late, with its own time.
     */
    val changes: SharedFlow<Change> = told.asSharedFlow()

    @Volatile private var answer: Answer? = null
    /** Whether [answer] came on the connection there is now. */
    @Volatile private var fresh = false

    private var kept: MutableList<Entry>? = null
    /** Lines the phone could not write yet. */
    private val unwritten = mutableListOf<String>()

    /** When the pump last answered, for the next process: the record says what. */
    private val confirmed = File(file.parentFile, "confirmed")

    /** The state now: unknown until the pump answers on the connection there is, and once that answer is over [GOOD_FOR] old. */
    fun status(): Status {
        val a = answer ?: return Status(State.UNKNOWN, null)
        val good = connected() && fresh && elapsed() - a.elapsed <= GOOD_FOR
        return Status(if (!good) State.UNKNOWN else if (a.on) State.ON else State.OFF, a.at)
    }

    /**
     * Every change, oldest first. Where Control-IQ was off before and after a gap and the pump's history
     * shows the closed loop in it, that is a change to on and one back to off.
     */
    @Synchronized
    fun recorded(): List<Change> {
        val all = entries()
        return all.flatMapIndexed { i, e -> if (e is Gap) ran(all, i) else listOf(e as Change) }
    }

    /** Every gap that reaches past [since], oldest first, the one there is now included. Before the first answer ever is one too. */
    @Synchronized
    fun gaps(since: Instant): List<Gap> {
        val all = entries()
        val first = all.firstOrNull()?.let { if (it is Gap) it.from else (it as Change).at } ?: return listOf(Gap(since, null))
        return listOfNotNull(Gap(since, first).takeIf { since < first }) +
            all.filterIsInstance<Gap>().filter { it.until!! > since } +
            listOfNotNull(silentSince(clock())?.let { Gap(it, null) })
    }

    /** The pump connected. What it answered before no longer counts: Control-IQ can have been switched since. */
    fun onConnected() {
        fresh = false
        ask()
    }

    /** Every pump message, on the pump thread. */
    fun onPumpMessage(message: Message) {
        val on = when (message) {
            is ControlIQInfoV1Response -> message.closedLoopEnabled
            is ControlIQInfoV2Response -> message.closedLoopEnabled
            else -> return
        }
        runCatching { answered(on) }.onFailure { Timber.e(it, "ControlIqWatch: Control-IQ %s not recorded", if (on) "on" else "off") }
    }

    @Synchronized
    private fun answered(on: Boolean) {
        val now = clock()
        val all = entries()
        val before = lastAnswer(now)
        silentSince(now)?.let { add(Gap(it, now)) }
        answer = Answer(on, now, elapsed())
        fresh = true
        if (all.filterIsInstance<Change>().lastOrNull()?.on != on) Change(now, on, before).let { add(it); told.tryEmit(it) }
        write()
        confirmed.writeText("${now.toEpochMilli()}")
    }

    /**
     * A fetch of the pump's history has stored what it brought: looks in it for the closed loop starting
     * in a gap. It cannot run with Control-IQ off. The other way round says nothing: the pump also leaves
     * the closed loop for a lost sensor or a suspend.
     */
    suspend fun historyStored(repo: HistoryLogRepo, pumpSid: Int) {
        val now = clock()
        val open = synchronized(this) { entries().filterIsInstance<Gap>().filter { it.closedLoopAt == null && it.until!! > now - LOOKED_FOR } }
        val from = open.minOfOrNull { it.from } ?: return
        val modes = repo.getItemsForTypesSince(pumpSid, listOf(MODE), (from - ANY_ZONE).epochSecond - Dates.JANUARY_1_2008_UNIX_EPOCH).first()
        val starts = modes.zip(pumpClock().inSequence(modes.map { it.pumpTimeSec }, now)).mapNotNull { (item, dated) ->
            dated?.at?.takeIf { (item.parse() as? ControlIQPcmChangeHistoryLog)?.currentPcm == ControlIQPcmChangeHistoryLog.PCM.CLOSED_LOOP }
        }
        for (gap in open) starts.filter { it > gap.from + CLOCKS_AGREE && it < gap.until }.minOrNull()?.let { closedLoopIn(gap, it) }
    }

    @Synchronized
    private fun closedLoopIn(gap: Gap, at: Instant) {
        val all = entries()
        val i = all.indexOf(gap)
        if (all.take(i).filterIsInstance<Change>().lastOrNull()?.on != false) return // on before it: nothing new
        all[i] = gap.copy(closedLoopAt = at)
        unwritten += line(all[i])
        ran(all, i).forEach(told::tryEmit)
        write()
    }

    /** The two changes the gap at [i] holds: none unless the closed loop ran in it with Control-IQ off before and after. */
    private fun ran(all: List<Entry>, i: Int): List<Change> {
        val gap = all[i] as Gap
        val on = gap.closedLoopAt ?: return emptyList()
        if ((all.getOrNull(i + 1) as? Change)?.at == gap.until) return emptyList() // found on at its end, which is recorded
        return listOf(Change(on, true, gap.from), Change(gap.until!!, false, on))
    }

    /** When the pump last answered, when that is over [GOOD_FOR] ago; null when it is not, or it never has. */
    private fun silentSince(now: Instant): Instant? {
        val last = lastAnswer(now) ?: return null
        return if (last > now) now else last.takeIf { Duration.between(it, now) > GOOD_FOR }
    }

    /** When the pump last answered, in this process or one before, by the phone's clock as it is [now] set; null when it never has. */
    private fun lastAnswer(now: Instant): Instant? = answer?.let { now - (elapsed() - it.elapsed) }
        ?: runCatching { Instant.ofEpochMilli(confirmed.readText().toLong()) }.getOrNull()
        // Not there, or cut off as it was written: it did answer when the record's last line was added.
        ?: entries().lastOrNull()?.let { if (it is Gap) it.until else (it as Change).at }

    private fun add(entry: Entry) {
        entries() += entry
        unwritten += line(entry)
    }

    /** Writes what is waiting. What could not be written waits for the next answer, and [confirmed] with it. */
    private fun write() {
        if (unwritten.isEmpty()) return
        file.parentFile?.mkdirs()
        // A last line cut off mid-write is closed, so these stand alone.
        val cutOff = file.exists() && !file.readText().endsWith("\n")
        file.appendText((if (cutOff) "\n" else "") + unwritten.joinToString("") { "$it\n" })
        unwritten.clear()
    }

    private fun line(e: Entry): String = when (e) {
        is Change -> JSONObject().put("t", e.at.toEpochMilli()).put("on", e.on).putOpt("otherwiseAt", e.otherwiseAt?.toEpochMilli())
        is Gap -> JSONObject().put("gap", e.from.toEpochMilli()).put("t", e.until!!.toEpochMilli()).putOpt("closedLoopAt", e.closedLoopAt?.toEpochMilli())
    }.toString()

    private fun entries(): MutableList<Entry> = kept ?: mutableListOf<Entry>().also { all ->
        if (file.exists()) for (entry in file.readLines().mapNotNull { runCatching { entry(JSONObject(it)) }.getOrNull() }) {
            // A gap is written again when the history shows the closed loop in it, and any line after a write that failed partway.
            val again = all.indexOfFirst { it == entry || it is Gap && entry is Gap && it.from == entry.from && it.until == entry.until }
            if (again < 0) all += entry else all[again] = entry
        }
        kept = all
    }

    private fun entry(o: JSONObject): Entry {
        fun time(name: String) = if (o.has(name)) Instant.ofEpochMilli(o.getLong(name)) else null
        val at = Instant.ofEpochMilli(o.getLong("t"))
        return time("gap")?.let { Gap(it, at, time("closedLoopAt")) } ?: Change(at, o.getBoolean("on"), time("otherwiseAt"))
    }

    companion object {
        /**
         * How long an answer stands. The pump is asked at least every five minutes, so this is two of
         * those missed, and a minute for the answer to come: one lost reply is not an unknown.
         */
        internal val GOOD_FOR: Duration = Duration.ofMinutes(11)

        /** The pump's record of a new control mode: closed loop, open loop, no sensor or no control. */
        private const val MODE = 230

        /** How long after a gap its history is still looked for: a fetch can take several goes. */
        private val LOOKED_FOR: Duration = Duration.ofDays(1)

        /** The most the pump's clock and the phone's are off once one is moved onto the other. */
        private val CLOCKS_AGREE: Duration = Duration.ofMinutes(1)

        /** The most the pump's wall clock is from UTC. */
        private val ANY_ZONE: Duration = Duration.ofHours(14)

        fun file(context: Context) = File(context.filesDir, "harmonic-control-iq/changes.jsonl")

        private var instance: ControlIqWatch? = null

        /** The process's one. */
        @Synchronized
        fun of(context: Context): ControlIqWatch = instance ?: context.applicationContext.let { app ->
            ControlIqWatch(
                file(app), { BolusPump.connected }, Instant::now, { Duration.ofMillis(SystemClock.elapsedRealtime()) },
                pumpClock = { HarmonicData.pumpClock(app) },
                ask = { BolusPump.send(ControlIQInfoRequestBuilder.create(BolusPump.apiVersion)) },
            )
        }.also { instance = it }
    }
}
