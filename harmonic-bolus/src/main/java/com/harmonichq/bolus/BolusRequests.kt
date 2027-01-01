package com.harmonichq.bolus

import com.harmonichq.bolus.Outcome.CANCELED
import com.harmonichq.bolus.Outcome.CANCELING
import com.harmonichq.bolus.Outcome.CANCEL_NO_ANSWER
import com.harmonichq.bolus.Outcome.LOGGED
import com.harmonichq.bolus.Outcome.NOT_LOGGED
import com.harmonichq.bolus.Outcome.NOT_SENT
import com.harmonichq.bolus.Outcome.NO_ANSWER
import com.harmonichq.bolus.Outcome.SENDING
import com.harmonichq.bolus.Outcome.SENT
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.builders.LastBolusStatusRequestBuilder
import com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CancelBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RemoteCarbEntryRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.CancelBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.RemoteCarbEntryResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse.CurrentBolusStatus
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusAbstractResponse.BolusStatus
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File

/**
 * Send, check and cancel a bolus, and log carbs, without ever sending a bolus
 * twice. Every Harmonic bolus path goes through here: the Bolus panel, the
 * watch's messages and the notification. The rules are the system spec's,
 * "Phone and watch messages"; docs/adr/adr-7-bolus-requests.md says what each one means
 * here.
 *
 * Every request carries the caller's `id` and the time it was sent, `sentAt`,
 * in Unix seconds by the sender's clock. The same id again returns what is
 * stored for it and does nothing else. Units are hundredths of a unit and
 * reach the pump exactly as asked, from [MIN_HUNDREDTHS] up. Carbs are grams.
 *
 * [dir] holds the request log; [now] is the phone's clock, in Unix seconds;
 * [monoMs] a clock that never moves back, in milliseconds; [scope] runs the
 * pump reads that watch a Harmonic bolus until it ends.
 */
class BolusRequests internal constructor(
    dir: File,
    private val pump: PumpLink,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
    private val owner: BolusOwner = BolusOwner.process,
    syncDir: (File) -> Unit = {},
    private val monoMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val log = RequestLog(dir, syncDir)
    private val exchange = PumpExchange(pump)
    /** Held for every decision and every write, never while waiting on the pump. */
    private val state = Any()
    /** When the pump first read idle while each unresolved bolus waited ([monoMs]); in memory, so a restart starts over. */
    private val idleSince = HashMap<String, Long>()
    /** Boluses stored as running before a restart, until a pump read confirms it: they hold nothing yet. */
    private val unconfirmed = HashSet<String>()
    /** Reads the pump while a Harmonic bolus is in progress. */
    private var watcher: Job? = null

    /** False once the request log could not be written: Harmonic boluses are off until a restart. */
    val available get() = !log.broken

    init {
        // A restart mid-request: what was asked of the pump is unknown, what was not is not sent.
        for (r in log.all()) {
            val settled = when {
                r.kind == Kind.BOLUS && r.outcome == SENDING -> if (r.asked) NO_ANSWER else NOT_SENT
                r.kind != Kind.CHECK && r.outcome == CANCELING -> CANCEL_NO_ANSWER
                else -> null
            }
            if (settled != null) {
                Timber.w("BolusRequests: ${r.id} was ${r.outcome} at restart, now $settled")
                log.write(r.copy(outcome = settled))
            }
        }
        log.all().filter { it.outcome == SENT && it.running }.mapTo(unconfirmed) { it.id }
        syncOwner()
    }

    /**
     * Sends a bolus of [hundredths] hundredths of a unit, with [carbs] grams, once. [stands] is asked once the pump has said how its
     * last bolus went, and again just before the bolus message: false when that made the dose out of date, and it is not sent. Nor is it when [stands] fails.
     * [later] is the part of [hundredths] that the pump gives over a time after the rest (#324); null gives all of it at once.
     */
    suspend fun bolus(id: String, sentAt: Long, hundredths: Int, carbs: Int, later: Later? = null, stands: () -> Boolean = { true }): Answer {
        if (!REQUEST_ID.matches(id)) return Answer(id, NOT_SENT)
        return guarded(listOf(id), { stored(id) ?: Answer(id, NOT_SENT) }) {
            val record = synchronized(state) {
                log[id]?.let { return answer(it) }
                val refusal = when {
                    log.broken -> "the request log cannot be written"
                    hundredths <= 0 || carbs < 0 -> "nothing to send"
                    hundredths < MIN_HUNDREDTHS -> "under the pump's smallest bolus"
                    hundredths > MAX_HUNDREDTHS -> "over the pump's largest bolus"
                    later != null && !later.fits(hundredths) -> "not a split the pump takes"
                    late(sentAt) -> "late"
                    !pump.connected -> "pump not connected"
                    !pump.bolusAllowed -> "insulin delivery actions are off"
                    pump.controlX2Pending -> "ControlX2 has a bolus waiting for confirmation"
                    log.all().any { it.outcome == SENDING || it.outcome == CANCELING } -> "another bolus is being sent or cancelled"
                    !owner.harmonicTakes() -> "ControlX2 has a bolus in flight"
                    else -> null
                }
                refusal?.let { Timber.i("BolusRequests: $id not sent: $it") }
                log.write(Record(id, Kind.BOLUS, sentAt, if (refusal == null) SENDING else NOT_SENT, hundredths, carbs, later = later))
            }
            if (record.outcome == SENDING) deliver(record, stands)
            synchronized(state) {
                syncOwner()
                answer(log[id]!!)
            }
        }
    }

    /** What the request [id] was answered, or null for one never acted on. It reads and sends nothing. */
    fun answered(id: String): Answer? = synchronized(state) { log[id]?.let(::answer) }

    /** Reads the pump for the bolus [bolusId] names. It never sends a bolus. */
    suspend fun check(id: String, sentAt: Long, bolusId: String): Answer {
        if (!REQUEST_ID.matches(id)) return Answer(id, NO_ANSWER)
        // No bolus is ever sent under an id the log cannot hold.
        if (!REQUEST_ID.matches(bolusId)) return Answer(id, NOT_SENT)
        return guarded(emptyList(), { Answer(id, NO_ANSWER) }) {
            val target = synchronized(state) {
                log[id]?.let { return answer(it) }
                val bolus = bolusFor(bolusId, sentAt)
                if (bolus == null || bolus.outcome !in setOf(SENT, NO_ANSWER, CANCEL_NO_ANSWER)) {
                    return answer(log.write(report(id, Kind.CHECK, sentAt, bolusId, bolus)))
                }
                log.write(report(id, Kind.CHECK, sentAt, bolusId, bolus))
                bolus
            }
            // A check only reads, so it gives the pump up to a cancel at once.
            val seen = exchange.yieldingSession { read() }
            synchronized(state) {
                settle(seen)
                syncOwner()
                answer(log.write(report(id, Kind.CHECK, sentAt, bolusId, log[target.id]!!)))
            }
        }
    }

    /** Stops the bolus [bolusId] names and reports what the pump delivered. */
    suspend fun cancel(id: String, sentAt: Long, bolusId: String): Answer {
        if (!REQUEST_ID.matches(id) || !REQUEST_ID.matches(bolusId)) return Answer(id, CANCEL_NO_ANSWER)
        return guarded(listOf(bolusId, id), {
            if (log.broken) unloggedCancel(bolusId)
            Answer(id, CANCEL_NO_ANSWER)
        }) {
            val target = synchronized(state) {
                log[id]?.let { return answer(it) }
                if (late(sentAt)) {
                    Timber.i("BolusRequests: cancel $id late")
                    return answer(log.write(Record(id, Kind.CANCEL, sentAt, CANCEL_NO_ANSWER, target = bolusId)))
                }
                val bolus = bolusFor(bolusId, sentAt)
                when {
                    // Nothing was asked of the pump. Nothing was delivered, but only the pump reports a number.
                    bolus == null || bolus.outcome == NOT_SENT -> return answer(
                        log.write(Record(id, Kind.CANCEL, sentAt, CANCELED, grams = bolus?.grams ?: 0, target = bolusId)),
                    )
                    bolus.outcome == CANCELED ->
                        return answer(log.write(report(id, Kind.CANCEL, sentAt, bolusId, bolus)))
                    bolus.outcome == SENDING && !bolus.asked -> {
                        // Still before the bolus message: the sender sees this and never sends it.
                        val stopped = log.write(bolus.copy(outcome = NOT_SENT))
                        syncOwner()
                        return answer(log.write(report(id, Kind.CANCEL, sentAt, bolusId, stopped).copy(outcome = CANCELED)))
                    }
                }
                if (bolus!!.pumpSid != pump.pumpSid) {
                    // Its number means nothing to the pump now connected.
                    Timber.i("BolusRequests: cancel $id of $bolusId: that bolus was on another pump")
                    return answer(log.write(report(id, Kind.CANCEL, sentAt, bolusId, bolus).copy(outcome = CANCEL_NO_ANSWER)))
                }
                val canceling = log.write(bolus.copy(outcome = CANCELING))
                log.write(report(id, Kind.CANCEL, sentAt, bolusId, canceling))
                canceling
            }
            val (outcome, delivered, seen) = stopOnPump(target.pumpBolusId!!, target.atOnceMilliunits.takeIf { target.later != null })
            synchronized(state) {
                Timber.i("BolusRequests: cancel $id of ${target.id}: $outcome, delivered $delivered")
                var bolus = log[target.id]!!
                if (bolus.outcome == CANCELING) {
                    bolus = log.write(bolus.copy(outcome = outcome, delivered = delivered, running = outcome == CANCEL_NO_ANSWER))
                }
                settle(seen)
                syncOwner()
                answer(log.write(report(id, Kind.CANCEL, sentAt, bolusId, bolus).copy(outcome = outcome, delivered = delivered)))
            }
        }
    }

    /** What a stop came to: its outcome, what the pump says it [delivered] in all, null where it has not, and its last answers. */
    private data class Stopped(val outcome: Outcome, val delivered: Long?, val seen: Seen)

    /** Has the pump stop its bolus [x]. [atOnce]: what an extended one gives at once, in thousandths; null for an ordinary one. */
    private suspend fun stopOnPump(x: Int, atOnce: Long?): Stopped = exchange.session(urgent = true) {
        val reply = ask(CancelBolusRequest(x), CancelBolusResponse::class.java) { it.bolusId == x }
        var seen = read()
        // The pump's last-bolus report can lag a stopped bolus: wait for it rather than guess,
        // for LAST_CATCHES_UP_MS by the clock, so slow reads cannot stretch the wait.
        val until = monoMs() + LAST_CATCHES_UP_MS
        while (seen.current != null && !seen.runs(x) && seen.stopped(x, atOnce) == null && monoMs() < until) {
            delay(REREAD_MS)
            seen = read()
        }
        val delivered = seen.stopped(x, atOnce)
        Timber.i("BolusRequests: asked to stop $x, the pump said $reply")
        val outcome = when {
            delivered != null -> CANCELED
            seen.current == null || seen.runs(x) -> CANCEL_NO_ANSWER
            // The pump shows it stopped but has not said how much went in. It can read idle while a later part goes on, so for one of those it must have said so.
            atOnce == null || reply?.wasCancelled() == true -> CANCELED
            else -> CANCEL_NO_ANSWER
        }
        Stopped(outcome, delivered, seen)
    }

    /**
     * Stops what is still to come of the extended bolus the connected pump numbers [pumpBolus], whoever sent it, and reports what the pump
     * delivered of it in all. [atOnceMilliunits] is the part of it given at once, by the pump's history (#324).
     */
    suspend fun stopExtended(id: String, sentAt: Long, pumpBolus: Int, atOnceMilliunits: Long): Answer {
        val mine = synchronized(state) {
            log.all().lastOrNull { it.kind == Kind.BOLUS && it.outcome != NOT_SENT && it.pumpBolusId == pumpBolus && it.pumpSid == pump.pumpSid }
        }
        if (mine != null) return cancel(id, sentAt, mine.id)
        if (!REQUEST_ID.matches(id)) return Answer(id, CANCEL_NO_ANSWER)
        return guarded(listOf(id), {
            if (log.broken) unloggedCancel(pumpBolus)
            Answer(id, CANCEL_NO_ANSWER)
        }) {
            val asked = synchronized(state) {
                log[id]?.let { return answer(it) }
                val goes = !late(sentAt) && pump.connected
                log.write(Record(id, Kind.CANCEL, sentAt, if (goes) CANCELING else CANCEL_NO_ANSWER, pumpBolusId = pumpBolus, pumpSid = pump.pumpSid))
            }
            if (asked.outcome != CANCELING) return answer(asked)
            val (outcome, delivered, seen) = stopOnPump(pumpBolus, atOnceMilliunits)
            synchronized(state) {
                settle(seen)
                syncOwner()
                answer(log.write(asked.copy(outcome = outcome, delivered = delivered)))
            }
        }
    }

    /**
     * The extended boluses the pump now connected has or may have, while the time asked for is not over (#324). One known not to have been
     * sent, or canceled before all it gives at once was in, has nothing to come.
     */
    fun extended(): List<SentExtended> = synchronized(state) {
        log.all().filter { r ->
            r.kind == Kind.BOLUS && r.later != null && r.outcome != NOT_SENT && !r.onAnotherPump() && now() < r.sentAt + r.later.minutes * 60L &&
                !(r.outcome == CANCELED && r.delivered != null && r.delivered < r.atOnceMilliunits)
        }.map { SentExtended(it.id, it.sentAt, it.pumpBolusId, unanswered = it.unresolved() && it.released) }
    }

    /** Whether the bolus the pump now connected numbers [pumpBolus], whoever sent it, is known to have been stopped from Harmonic: the pump's history says so a little later. */
    fun stopped(pumpBolus: Int): Boolean = synchronized(state) {
        log.all().any { it.kind != Kind.CHECK && it.outcome == CANCELED && it.pumpBolusId == pumpBolus && !it.onAnotherPump() }
    }

    /** Logs [grams] of carbs eaten without a bolus, at [sentAt]. */
    suspend fun logCarbs(id: String, sentAt: Long, grams: Int): Answer {
        if (!REQUEST_ID.matches(id)) return Answer(id, NOT_LOGGED)
        return guarded(emptyList(), { Answer(id, NOT_LOGGED) }) {
            synchronized(state) {
                log[id]?.let { return answer(it) }
                val outcome = if (grams <= 0 || late(sentAt)) NOT_LOGGED else LOGGED
                answer(log.write(Record(id, Kind.CARBS, sentAt, outcome, grams = grams)))
            }
        }
    }

    /**
     * The newest Harmonic bolus while it is in progress, or null: what Now and
     * the watch show in place of Bolus. A bolus stops being current when it is
     * not sent, canceled, finished, or unanswered with the pump idle
     * (docs/adr/adr-7-bolus-requests.md, decision 12).
     */
    fun current(): CurrentBolus? = synchronized(state) {
        log.all().lastOrNull { it.kind == Kind.BOLUS && it.inProgress() }?.let {
            CurrentBolus(it.id, it.hundredths, it.grams, it.outcome, it.running, it.delivered)
        }
    }

    /** The last bolus asked for, as it stands, but for any known not to have been sent; null for none. It reads and sends nothing. */
    fun lastBolus(): Answer? = synchronized(state) { log.all().lastOrNull { it.kind == Kind.BOLUS && it.outcome != NOT_SENT }?.let(::answer) }

    /** The number the connected pump gave the bolus sent as [id]; null for one it never took up, or another pump's. */
    fun pumpBolusId(id: String): Int? = log[id]?.takeIf { it.pumpSid == pump.pumpSid }?.pumpBolusId

    /** The ids of the boluses asked for after the one sent as [id], in the order they came, but for those known not to have been sent. */
    fun bolusesAfter(id: String): List<String> =
        log.all().dropWhile { it.id != id }.drop(1).filter { it.kind == Kind.BOLUS && it.outcome != NOT_SENT }.map { it.id }

    /** Every carbs entry logged, oldest first. */
    fun loggedCarbs(): List<LoggedCarbs> = log.all()
        .filter { it.kind == Kind.CARBS && it.outcome == LOGGED }
        .map { LoggedCarbs(it.id, it.sentAt, it.grams) }

    /** Every message the pump sends, from any asker; the ones this layer waits for are taken. */
    fun onPumpMessage(message: Message): Boolean {
        val mine = exchange.receive(message)
        val seen = when (message) {
            is CurrentBolusStatusResponse -> Seen(message, null)
            is LastBolusStatusAbstractResponse -> Seen(null, message)
            else -> null
        }
        if (seen != null) {
            try {
                synchronized(state) {
                    settle(seen)
                    syncOwner()
                }
            } catch (e: Exception) {
                Timber.e(e, "BolusRequests: could not record $message")
            }
        }
        return mine
    }

    /**
     * Runs [block]. If anything throws, cancellation included, the requests
     * [touched] that were mid-step are settled as a restart would settle them
     * (decision 3), the bolus in flight is handed back if nothing is left in
     * progress, and [fail] answers. A cancellation is then thrown on.
     */
    private inline fun guarded(touched: List<String>, fail: () -> Answer, block: () -> Answer): Answer = try {
        block()
    } catch (e: Throwable) {
        if (e is RequestLogBroken) {
            Timber.e(e, "BolusRequests: the request log cannot be written; Harmonic boluses are off")
        } else if (e !is CancellationException) {
            Timber.e(e, "BolusRequests: request failed")
        }
        try {
            synchronized(state) {
                for (id in touched) interrupted(id)
            }
        } catch (w: Exception) {
            Timber.e(w, "BolusRequests: could not settle $touched")
        }
        synchronized(state) { syncOwner() }
        if (e is CancellationException) throw e
        fail()
    }

    /** A request stopped mid-step: what may have reached the pump is unknown, what cannot have is not sent. */
    private fun interrupted(id: String) {
        val r = log[id] ?: return
        val settled = when {
            r.kind == Kind.BOLUS && r.outcome == SENDING -> if (r.asked) NO_ANSWER else NOT_SENT
            r.kind != Kind.CHECK && r.outcome == CANCELING -> CANCEL_NO_ANSWER
            else -> return
        }
        Timber.w("BolusRequests: $id was ${r.outcome} when it stopped, now $settled")
        log.write(r.copy(outcome = settled, running = settled == CANCEL_NO_ANSWER))
    }

    /**
     * With the request log unwritable, a cancel still goes to the pump: it
     * cannot deliver insulin. Nothing is stored and nothing is read back.
     */
    private suspend fun unloggedCancel(bolusId: String) {
        val bolus = log[bolusId] ?: return
        val x = bolus.pumpBolusId ?: return
        if (bolus.pumpSid == pump.pumpSid) unloggedCancel(x)
    }

    private suspend fun unloggedCancel(x: Int) {
        Timber.w("BolusRequests: the request log cannot be written; cancelling $x on the pump unrecorded")
        try {
            exchange.session(urgent = true) {
                ask(CancelBolusRequest(x), CancelBolusResponse::class.java) { it.bolusId == x }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "BolusRequests: unrecorded cancel of $x failed")
        }
    }

    private fun stored(id: String) = log[id]?.takeIf { it.outcome != SENDING }?.let(::answer)

    private suspend fun deliver(record: Record, stands: () -> Boolean) = exchange.session {
        fun stillStands() = runCatching(stands).onFailure { Timber.e(it, "BolusRequests: could not say whether ${record.id} still stands") }.getOrDefault(false)
        // One bolus at a time on the pump, whoever started it.
        val seen = read()
        val busy = synchronized(state) {
            settle(seen)
            when {
                log[record.id]!!.outcome != SENDING -> "stopped"
                seen.current == null -> "the pump did not say whether a bolus is running"
                seen.running -> "the pump is running a bolus"
                log.all().any { it.id != record.id && it.inProgress() } -> "an earlier bolus is unresolved"
                else -> null
            }
        } ?: if (stillStands()) null else "worked out before the last bolus"
        if (busy != null) {
            Timber.i("BolusRequests: ${record.id} not sent: $busy")
            return@session finish(record.id, NOT_SENT)
        }
        val permission = ask(BolusPermissionRequest(), BolusPermissionResponse::class.java)
        if (permission == null || !permission.isPermissionGranted) {
            Timber.i("BolusRequests: ${record.id} not sent: no permission ($permission)")
            return@session finish(record.id, NOT_SENT)
        }
        val x = permission.bolusId
        if (record.grams > 0 && !carbsOnPump(x, record.grams)) {
            Timber.i("BolusRequests: ${record.id} not sent: the pump did not take the carbs")
            return@session giveBack(x, record.id)
        }
        val request = InitiateBolusRequest(
            record.atOnceMilliunits,
            x,
            // The bolus type, 8, plus 1 with carbs and 4 with a later part. In numbers: PumpX2 1.9.3 gave its labels for these other values.
            8 + (if (record.grams > 0) 1 else 0) + (if (record.later != null) 4 else 0),
            if (record.grams > 0) record.hundredths * 10L else 0L,
            0L,
            record.grams,
            0,
            0L,
            (record.later?.hundredths ?: 0) * 10L,
            (record.later?.minutes ?: 0) * 60L,
            0L,
        )
        // The last moment before insulin: record that the pump may get it, or stop here.
        val go = synchronized(state) {
            val r = log[record.id]!!
            val sid = pump.pumpSid
            val ok = r.outcome == SENDING && !late(r.sentAt) && pump.connected && pump.bolusAllowed && sid != null && stillStands()
            if (ok) log.write(r.copy(pumpBolusId = x, pumpSid = sid, asked = true))
            ok
        }
        if (!go) {
            Timber.i("BolusRequests: ${record.id} not sent: stopped, late, out of date or disconnected before the bolus message")
            return@session giveBack(x, record.id)
        }
        Timber.i("BolusRequests: ${record.id} sending $request")
        val reply = ask(request, InitiateBolusResponse::class.java, send = { pump.sendBolus(request) }) { it.bolusId == x }
        Timber.i("BolusRequests: ${record.id} pump answered $reply")
        finish(record.id, if (reply == null) NO_ANSWER else if (reply.wasBolusInitiated()) SENT else NOT_SENT)
    }

    /** The carbs entry ControlX2's Bolus window sends before a bolus with carbs. */
    private suspend fun PumpExchange.Session.carbsOnPump(x: Int, grams: Int): Boolean {
        val time = ask(TimeSinceResetRequest(), TimeSinceResetResponse::class.java) ?: return false
        if (time.pumpTimeSecondsSinceReset <= 0) return false
        val entry = RemoteCarbEntryRequest(grams, time.pumpTimeSecondsSinceReset, x)
        return ask(entry, RemoteCarbEntryResponse::class.java)?.status == 0
    }

    /** Cancels a permission the bolus will not use, so the pump does not hold it open. */
    private suspend fun PumpExchange.Session.giveBack(x: Int, id: String) {
        ask(CancelBolusRequest(x), CancelBolusResponse::class.java) { it.bolusId == x }
        finish(id, NOT_SENT)
    }

    private fun finish(id: String, outcome: Outcome) = synchronized(state) {
        val r = log[id]!!
        // A cancel may have moved the bolus on while the pump was asked.
        if (r.outcome == SENDING) log.write(r.copy(outcome = outcome, running = outcome == SENT && r.atOnceMilliunits > 0))
    }

    /** What the pump says about its current and last bolus; null where it did not answer. */
    private class Seen(val current: CurrentBolusStatusResponse?, val last: LastBolusStatusAbstractResponse?) {
        /** The pump is delivering some bolus, or about to. */
        val running get() = current != null && current.status != CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID
        fun runs(x: Int) = running && current!!.bolusId == x
        /** The pump's last finished bolus is this one; of an extended one, the part at once or the later part. */
        fun names(x: Int) = last != null && last.bolusId == x
        /** The report is of an extended bolus's later part alone: type 4, where the part at once has 8. One with both is no proof of either, so it counts as the part at once. */
        private val ofLaterPart get() = last!!.bolusTypeBitmask and (4 or 8) == 4
        /** All that [x] has given by that report, in thousandths, with [atOnce] what an extended one gives at once. */
        fun delivered(x: Int, atOnce: Long?): Long? = if (!names(x)) null else last!!.deliveredVolume + if (atOnce != null && ofLaterPart) atOnce else 0
        /** The same, once the pump shows that no more of [x] will come: the part at once of an extended one can be complete with the later part still to come. */
        fun stopped(x: Int, atOnce: Long?): Long? = delivered(x, atOnce)?.takeIf { atOnce == null || ofLaterPart || last!!.bolusStatus !in setOf(BolusStatus.COMPLETE, null) }
    }

    private suspend fun PumpExchange.Session.read() = Seen(
        ask(CurrentBolusStatusRequest(), CurrentBolusStatusResponse::class.java),
        ask(LastBolusStatusRequestBuilder.create(pump.apiVersion), LastBolusStatusAbstractResponse::class.java),
    ).also { Timber.i("BolusRequests: on the pump: current ${it.current}, last ${it.last}") }

    /**
     * Moves every Harmonic bolus the pump has news of on by what it said: a
     * current-bolus read, a last-bolus read, or both, whoever asked for it. A
     * bolus becomes sent or canceled only when the pump shows its number
     * running or as its last bolus; it is never inferred unsent, since the
     * last-bolus report can lag a finished bolus. An unresolved one stops
     * counting as in progress once the pump reads idle twice,
     * [IDLE_RELEASE_MS] apart by [monoMs]. An extended one is in progress only for what it gives at once (#324): the pump may say that a
     * bolus is running until its later part is over, hours on.
     */
    private fun settle(seen: Seen) {
        val sid = pump.pumpSid
        for (r in log.all()) {
            val x = r.pumpBolusId ?: continue
            if (r.kind != Kind.BOLUS) continue
            // A status from another pump says nothing about this bolus number; it still says whether that pump is busy.
            val samePump = sid != null && r.pumpSid == sid
            val runs = samePump && seen.runs(x)
            val atOnce = r.atOnceMilliunits.takeIf { r.later != null }
            val over = samePump && seen.names(x)
            val stopped = samePump && seen.stopped(x, atOnce) != null
            val delivered = if (over) seen.delivered(x, atOnce) else r.delivered
            val givesAtOnce = r.later == null || (r.atOnceMilliunits > 0 && r.delivered == null)
            var next = when (r.outcome) {
                SENT -> when {
                    runs && givesAtOnce && !(over && r.later != null) -> r.copy(running = true)
                    over -> r.copy(running = false, delivered = delivered)
                    samePump && seen.current != null -> r.copy(running = false)
                    else -> r
                }
                NO_ANSWER -> when {
                    runs && !(over && r.later != null) -> r.copy(outcome = SENT, running = givesAtOnce)
                    over -> r.copy(outcome = SENT, running = false, delivered = delivered)
                    else -> r
                }
                CANCEL_NO_ANSWER -> if (stopped) r.copy(outcome = CANCELED, running = false, delivered = delivered) else r
                // Canceled before its report came: how much went in, once the pump says it.
                CANCELED -> if (stopped && r.delivered == null) r.copy(delivered = delivered) else r
                else -> r
            }
            if (runs || !next.running) unconfirmed.remove(r.id)
            if (!next.unresolved() || next.released) {
                idleSince.remove(r.id)
            } else if (seen.current != null) {
                val since = idleSince[r.id]
                when {
                    seen.running -> idleSince.remove(r.id)
                    since == null -> idleSince[r.id] = monoMs()
                    monoMs() - since >= IDLE_RELEASE_MS -> {
                        Timber.i("BolusRequests: ${r.id} stays ${r.outcome} but no longer holds the pump")
                        idleSince.remove(r.id)
                        next = next.copy(released = true)
                    }
                }
            }
            if (next != r) log.write(next)
        }
    }

    /**
     * Harmonic owns the bolus in flight while one of its boluses is in
     * progress, and a watcher reads the pump every [WATCH_MS] until none is;
     * then the bolus in flight goes back. The watcher yields the pump to a cancel at once. A bolus stored as running before a
     * restart owns nothing until a read confirms it.
     */
    private fun syncOwner() {
        val inProgress = log.all().filter { it.inProgress() }
        if (inProgress.any { it.id !in unconfirmed }) owner.harmonicTakes() else owner.harmonicDone()
        if (inProgress.isEmpty() || watcher != null) return
        watcher = scope.launch {
            while (true) {
                delay(WATCH_MS)
                val seen = try {
                    exchange.yieldingSession { read() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "BolusRequests: watching read failed")
                    null
                }
                val done = synchronized(state) {
                    try {
                        seen?.let(::settle)
                    } catch (e: Exception) {
                        Timber.e(e, "BolusRequests: could not record a watching read")
                    }
                    val done = log.all().none { it.inProgress() }
                    if (done) watcher = null
                    syncOwner()
                    done
                }
                if (done) break
            }
        }
    }

    /**
     * The bolus [bolusId] names. One the phone never got is recorded as not
     * sent now, so that if it arrives later it is never sent.
     */
    private fun bolusFor(bolusId: String, sentAt: Long): Record? {
        val known = log[bolusId] ?: return log.write(Record(bolusId, Kind.BOLUS, sentAt, NOT_SENT))
        return known.takeIf { it.kind == Kind.BOLUS }
    }

    /** A check's or cancel's record, reporting the bolus it names. */
    private fun report(id: String, kind: Kind, sentAt: Long, bolusId: String, bolus: Record?) = Record(
        id, kind, sentAt, bolus?.outcome ?: NOT_SENT, grams = bolus?.grams ?: 0, target = bolusId,
        delivered = bolus?.delivered, running = bolus?.running ?: false,
    )

    private fun answer(r: Record) = Answer(
        r.id, r.outcome,
        carbs = if (r.kind == Kind.CARBS) null else r.grams,
        deliveredMilliunits = r.delivered,
        running = r.running,
    )

    /**
     * More than [LATE_AFTER_S] seconds after it was sent, or stamped more than
     * [AHEAD_UP_TO_S] seconds ahead of the phone's clock. See
     * docs/adr/adr-7-bolus-requests.md, decision 1.
     */
    private fun late(sentAt: Long): Boolean {
        val age = now() - sentAt
        return age > LATE_AFTER_S || age < -AHEAD_UP_TO_S
    }

    private fun Record.unresolved() = outcome == NO_ANSWER || outcome == CANCEL_NO_ANSWER

    /**
     * A Harmonic bolus that may still be on its way or running on the pump
     * now connected. Once another pump is connected, a bolus given its number
     * by the old one holds nothing; its stored outcome stays.
     */
    private fun Record.inProgress() = kind == Kind.BOLUS && (
        outcome == SENDING || outcome == CANCELING ||
            (!onAnotherPump() && ((unresolved() && !released) || (outcome == SENT && running)))
        )

    /** Whether the pump takes this part of a bolus of [whole] hundredths later. */
    private fun Later.fits(whole: Int): Boolean =
        whole >= MIN_EXTENDED_HUNDREDTHS && hundredths in 1..whole && (whole - hundredths).let { it == 0 || it >= MIN_HUNDREDTHS } && minutes in LATER_MINUTES

    private fun Record.onAnotherPump(): Boolean {
        val connected = pump.pumpSid
        return pumpSid != null && connected != null && connected != pumpSid
    }

    companion object {
        /** The pump's smallest bolus, 0.05 U, in hundredths. */
        val MIN_HUNDREDTHS = (InitiateBolusRequest.MIN_BOLUS_MILLIUNITS / 10).toInt()
        /** The pump's largest bolus, 25 U, in hundredths. His own limit on the pump may be lower, and the pump then refuses. */
        const val MAX_HUNDREDTHS = 2_500
        /** The pump's smallest extended bolus, 0.40 U in all, in hundredths. */
        val MIN_EXTENDED_HUNDREDTHS = (InitiateBolusRequest.MIN_EXTENDED_BOLUS_MILLIUNITS / 10).toInt()
        /** How long a later part can take. Tandem gives 8 hours as the longest. */
        val LATER_MINUTES = 30..480
        const val LATE_AFTER_S = 60L
        const val AHEAD_UP_TO_S = 10L
        /** How far apart two idle reads must be, by the monotonic clock, before an unresolved bolus stops holding the pump. */
        const val IDLE_RELEASE_MS = 10_000L
        /** How often the pump is read while a Harmonic bolus is in progress. */
        private const val WATCH_MS = 10_000L
        /** How long a cancel waits for the pump's last-bolus report to show the stopped bolus. */
        private const val LAST_CATCHES_UP_MS = 10_000L
        private const val REREAD_MS = 1_000L

        private val opened = HashMap<String, Result<BolusRequests>>()

        /**
         * The one instance for [dir] in this process, so a recreated service
         * reuses it. If its log cannot be read, it throws, now and on every
         * later call: Harmonic boluses stay off until the process restarts.
         */
        @Synchronized
        fun open(dir: File, pump: PumpLink): BolusRequests = opened.getOrPut(dir.canonicalPath) {
            runCatching { BolusRequests(dir, pump, syncDir = ::syncFolder) }
                .onFailure { Timber.e(it, "BolusRequests: off, the request log cannot be read") }
        }.getOrThrow()
    }
}
