package com.harmonichq.watch

import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.PreBoluses
import com.harmonichq.bolus.Quote
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.Trend
import timber.log.Timber

/**
 * The pump as the watch's state shows it. In the app it is ControlX2's pump
 * connection and history; in the tests a fake pump.
 */
interface WatchPump {
    /** True while the pump is connected and answering. */
    val connected: Boolean

    /** Insulin on board as the pump last reported it, in thousandths of a unit, or null. */
    val onBoardMilliunits: Long?

    /** The pump's last bolus as it last reported it, or null. */
    val lastBolus: PastBolus?

    /** The pump's boluses from [sinceSec] (Unix seconds), oldest first. */
    suspend fun boluses(sinceSec: Long): List<PastBolus>

    /** Asks the pump for its insulin on board and boluses again; the answers arrive later. */
    fun ask()
}

/** A bolus the pump delivered: when (Unix seconds), and how much, in thousandths of a unit. */
data class PastBolus(val time: Long, val milliunits: Long)

/**
 * The phone side of the system spec's phone and watch messages (garmin
 * `docs/system-spec.md`, "Phone and watch messages"). Each message is the map
 * Connect IQ carries; [send] hands one to the watch.
 *
 * Every bolus, check, cancel and carbs entry goes through [requests], which
 * keeps the spec's rules: an id is acted on once, a request over 60 seconds
 * late is not acted on, and a bolus needs no tap on the phone. Quotes are
 * [quotes]'s, the same calculator the phone's Bolus panel asks. Glucose is
 * Dexcom Share's ([glucose]) and the rest of the state the pump's ([pump]).
 * Units in `quote`, `bolus` and `state.bolus` are hundredths of a unit.
 *
 * Pre-bolus (#103) is [preBoluses]'s, the Bolus panel's own: its numbers, and what the pump took,
 * written down whichever side sent it. A carbs quote while one waits is its Finish.
 */
class WatchLink(
    private val send: (Map<String, Any>) -> Unit,
    private val requests: () -> BolusRequests?,
    private val quotes: BolusQuotes,
    private val glucose: GlucoseFeed,
    private val pump: WatchPump,
    private val preBoluses: PreBoluses? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    /** One message from the watch. A malformed one, or one of a `v` or `type` this phone does not know, is ignored. */
    suspend fun handle(message: Any?) {
        val m = message as? Map<*, *> ?: return
        if (number(m["v"]) != VERSION.toLong()) return
        val id = m["id"] as? String ?: return
        val sentAt = number(m["sentAt"]) ?: return
        when (m["type"]) {
            "refresh" -> {
                pump.ask()
                sendState()
            }
            "quote" -> quote(id, int(m["carbs"]) ?: return, m["kind"] == PRE_BOLUS)
            "bolus" -> {
                val units = int(m["units"]) ?: return
                val carbs = int(m["carbs"]) ?: return
                when (m["kind"]) {
                    PRE_BOLUS -> preBoluses?.sending(id, PreBoluses.Sending.Start(units, int(m["target"]) ?: return, int(m["belowTarget"]) ?: return))
                    FINISH -> preBoluses?.sending(id, PreBoluses.Sending.Finish(units, m["preBolusId"] as? String ?: return, carbs, int(m["preBolus"]) ?: return))
                }
                act(id, Outcome.NOT_SENT, answers = id) { it.bolus(id, sentAt, units, carbs) }
            }
            "endPreBolus" -> {
                preBoluses?.end(m["preBolusId"] as? String ?: return)
                sendState()
            }
            "undoEndPreBolus" -> {
                preBoluses?.undo(m["preBolusId"] as? String ?: return)
                sendState()
            }
            "check" -> {
                val bolusId = m["bolusId"] as? String ?: return
                act(id, Outcome.NO_ANSWER, answers = bolusId) { it.check(id, sentAt, bolusId) }
            }
            "cancel" -> {
                val bolusId = m["bolusId"] as? String ?: return
                act(id, Outcome.CANCEL_NO_ANSWER) { it.cancel(id, sentAt, bolusId) }
            }
            "carbs" -> {
                val grams = int(m["grams"]) ?: return
                act(id, Outcome.NOT_LOGGED) { it.logCarbs(id, sentAt, grams) }
            }
        }
    }

    /** True while a Harmonic bolus is in progress, so the state is worth sending often. */
    fun bolusInProgress() = requests()?.current() != null

    /**
     * True when anything the watch's state shows, that the phone can learn of
     * without a read of its history, differs from the state last sent: the pump
     * connected or not, insulin on board, the pump's last bolus, the current
     * bolus. Readings have their own signal.
     */
    fun changed() = known() != sentKnown

    /** True when the pump is connected, or not, unlike in the state last sent. */
    fun pumpChanged() = pump.connected != sentKnown?.first()

    private fun known(): List<Any?> = listOf(pump.connected, pump.onBoardMilliunits, pump.lastBolus, requests()?.current(), preBoluses?.waiting())
    @Volatile private var sentKnown: List<Any?>? = null

    /**
     * In place of [sendState] when the state could not go anyway: it is not built, and what it
     * would show counts as sent, as it did for a state built and dropped.
     */
    fun skipState() {
        sentKnown = known()
    }

    /** Sends the watch the phone's state. */
    suspend fun sendState() {
        sentKnown = known()
        val nowMs = clockMs()
        val readings = glucose.since(nowMs - DAY_MS)
        val connected = pump.connected
        val state = linkedMapOf<String, Any>(
            "v" to VERSION,
            "type" to "state",
            "now" to (nowMs / 1000).toInt(),
            "readings" to readings.map { listOf((it.timeMs / 1000).toInt(), it.mgdl ?: bounds.getValue(it.bound)) },
            "trend" to (readings.lastOrNull()?.trend?.let(trends::getValue) ?: "none"),
            "boluses" to pump.boluses(nowMs / 1000 - DAY_MS / 1000).map { listOf(it.time.toInt(), it.milliunits.toInt()) },
            "pump" to connected,
        )
        pump.onBoardMilliunits?.takeIf { connected }?.let { state["iob"] = it.toInt() }
        // The bolus layer stops naming a bolus once the pump shows it is not running.
        requests()?.current()?.let { b ->
            state["bolus"] = linkedMapOf<String, Any>(
                "id" to b.id, "units" to b.hundredths, "carbs" to b.carbs, "outcome" to b.outcome.wire, "running" to b.running,
            ).apply { b.deliveredMilliunits?.let { put("delivered", it.toInt()) } }
        }
        preBoluses?.waiting()?.let { p ->
            state["preBolus"] = linkedMapOf<String, Any>("id" to p.id, "sentAt" to (p.sentMs / 1000).toInt(), "units" to p.hundredths)
        }
        send(state)
    }

    /**
     * Answers a quote for [carbs] with the blood sugar the Bolus panel would fill in:
     * the newest reading, unless it counts as no reading (over 30 minutes old).
     * With no quote (the pump has not given its bolus settings) nothing is sent,
     * and the watch shows its keypad again when its wait ends.
     */
    private suspend fun quote(id: String, carbs: Int, preBolus: Boolean) {
        val reading = glucose.latest()?.takeIf { clockMs() - it.timeMs <= NO_READING_AFTER_MS }
        val answer = linkedMapOf<String, Any>("v" to VERSION, "type" to "quote", "id" to id)
        if (preBolus) {
            val p = preBoluses ?: return
            val q: Quote = quotes.quote(0, reading?.mgdl ?: return) ?: return
            val target = p.target()
            val below = PreBoluses.belowTarget(q, target) ?: return
            answer += listOf("units" to q.hundredths + below, "carbs" to 0, "kind" to PRE_BOLUS, "target" to target, "belowTarget" to below)
            return send(answer)
        }
        val q: Quote = quotes.quote(carbs, reading?.mgdl) ?: return
        val waiting = preBoluses?.waiting()
        if (waiting == null) {
            answer += listOf("units" to q.hundredths, "carbs" to carbs)
        } else {
            // The pump's insulin on board, to the hundredth, as the Bolus panel reads it.
            val onBoard = pump.onBoardMilliunits?.let { java.math.BigDecimal.valueOf(it).movePointLeft(1).setScale(0, java.math.RoundingMode.HALF_UP).toInt() } ?: 0
            val line = PreBoluses.line(q, waiting, onBoard)
            answer += listOf("units" to PreBoluses.finishDose(q, line), "carbs" to carbs, "kind" to FINISH, "preBolusId" to waiting.id, "preBolus" to line)
        }
        send(answer)
    }

    /** Runs one request through the bolus layer, [cannot] when its log cannot be read, answers it, then sends the state. */
    private suspend fun act(id: String, cannot: Outcome, answers: String? = null, request: suspend (BolusRequests) -> Answer) {
        val requests = requests()
        val answer = requests?.let { request(it) } ?: Answer(id, cannot)
        answers?.let { preBoluses?.answered(it, answer) }
        Timber.i("WatchLink: $id ${answer.outcome.wire}")
        send(
            linkedMapOf<String, Any>("v" to VERSION, "type" to "result", "id" to id, "outcome" to answer.outcome.wire).apply {
                answer.deliveredMilliunits?.let { put("delivered", it.toInt()) }
                answer.carbs?.let { put("carbs", it) }
            },
        )
        sendState()
    }

    /** A whole number as Connect IQ delivers one, an Integer or a Long. */
    private fun number(x: Any?): Long? = when (x) {
        is Int -> x.toLong()
        is Long -> x
        else -> null
    }

    private fun int(x: Any?): Int? = number(x)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

    companion object {
        /** The messages' version: 2 since their units became hundredths. A message of any other is ignored. */
        const val VERSION = 2
        private const val PRE_BOLUS = "preBolus"
        private const val FINISH = "finish"
        /** The watch's id, in its `manifest.xml` in harmonichq/garmin. */
        const val APP_ID = "0e4c31d8-1388-4543-941f-87c46f1ca7c0"
        /** The watch's activity data field's id, in `field/manifest.xml` in harmonichq/garmin. It reads the same state. */
        const val FIELD_APP_ID = "3f38b6e1-0874-40e0-8c6f-10d774f515a0"
        const val DAY_MS = 24 * 60 * 60_000L
        /** A reading counts as no reading after 30 minutes (system spec, rule 7). */
        const val NO_READING_AFTER_MS = 30 * 60_000L

        /** Dexcom's own names for its trend arrows, which the watch reads. */
        private val trends = mapOf(
            Trend.DOUBLE_UP to "doubleUp",
            Trend.SINGLE_UP to "singleUp",
            Trend.FORTY_FIVE_UP to "fortyFiveUp",
            Trend.FLAT to "flat",
            Trend.FORTY_FIVE_DOWN to "fortyFiveDown",
            Trend.SINGLE_DOWN to "singleDown",
            Trend.DOUBLE_DOWN to "doubleDown",
        )

        /** Dexcom's LOW and HIGH, which carry no number, as the edges of what it reads: 40 and 400 mg/dL. */
        private val bounds = mapOf(Bound.BELOW to 40, Bound.ABOVE to 400)
    }
}
