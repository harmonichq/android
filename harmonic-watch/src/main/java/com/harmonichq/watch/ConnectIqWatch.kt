package com.harmonichq.watch

import android.os.PowerManager
import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.PreBoluses
import com.harmonichq.glucose.GlucoseFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The watch link over Garmin Connect ([garmin]). Start it from something that
 * lives as long as the pump connection; [stop] ends it.
 *
 * The phone sends its state when a new reading arrives, as soon as Garmin
 * Connect is ready, when the pump connects or disconnects, and when a suggested
 * bolus or Carbs needed comes, changes or goes, whether or not the watch app is
 * open, so the watch's background process can keep it and notify. Within
 * [AWAKE_MS] of the watch's last message it also sends it when the watch asks
 * (`refresh`), after every answer, as soon as anything else the state shows
 * changes ([WatchLink.changed], looked at every [CHANGES_EVERY_MS]), every
 * [BOLUS_EVERY_MS] while a Harmonic bolus is in progress (and once more after,
 * so the watch sees it end), and every [STATE_EVERY_MS] otherwise. Each time it
 * sends on its timers it asks the pump for its insulin on board again, and the
 * answer goes out as soon as it arrives. A message Garmin Connect could not
 * deliver is followed by the state once more, [RESEND_MS] later.
 *
 * Nothing that fails here takes the app down: a failure is logged, and the next
 * message and the next send go on. When Garmin Connect stops or cannot be
 * reached, or does not answer within [ANSWER_MS], it is tried again after
 * [RETRY_FIRST_MS], doubling up to [RETRY_MAX_MS]. While it knows no watch, it is
 * asked again every [STATE_EVERY_MS], so a watch paired later is heard.
 *
 * When Garmin Connect says nothing of a message for [STATUS_MS], the link is made
 * again in the same way, and the wait goes on doubling until it does say something.
 * Of what it said nothing of, only the state goes out again, as at every start.
 */
class ConnectIqWatch(
    private val garmin: GarminConnect,
    requests: () -> BolusRequests?,
    quotes: BolusQuotes,
    private val glucose: GlucoseFeed,
    private val pump: WatchPump,
    preBoluses: PreBoluses? = null,
    context: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = System::currentTimeMillis,
    advice: WatchAdvice? = null,
    meals: WatchMeals? = null,
    power: PowerManager? = null,
    recognizers: () -> List<Recognizer> = { emptyList() },
) {
    private val scope = CoroutineScope(
        context + SupervisorJob() + CoroutineExceptionHandler { _, e -> Timber.e(e, "ConnectIqWatch: failed") },
    )
    private val link = WatchLink(::send, requests, quotes, glucose, pump, preBoluses, clockMs, advice, meals, WatchSound(scope, power, recognizers))
    /** The pieces of a recording are taken in the order they came. */
    @OptIn(ExperimentalCoroutinesApi::class) private val inOrder = context.limitedParallelism(1)

    /** Held while the connection changes: Garmin Connect answers on the main thread, and the retry runs on another. */
    private val changing = Any()
    /** The connection in use, or null once ended here: the SDK reports its own shutdown as a loss too. */
    @Volatile private var connection: Any? = null
    @Volatile private var ready = false
    @Volatile private var watches = 0
    @Volatile private var retryMs = RETRY_FIRST_MS
    @Volatile private var heardMs = Long.MIN_VALUE / 2
    @Volatile private var stateMs = 0L
    @Volatile private var retrying: Job? = null
    /** Runs while Garmin Connect has yet to say what became of a message. */
    private var waiting: Job? = null
    /** Garmin Connect last said nothing of a message; cleared once it does. */
    private var silent = false
    @Volatile private var resend: Job? = null
    @Volatile private var resending = false
    /** What a state that did not reach the watch said to open on: the resend says it again. */
    @Volatile private var reopen: String? = null

    fun start() {
        connect()
        scope.launch {
            var inProgress = false
            var tick = 0L
            while (true) {
                delay(BOLUS_EVERY_MS)
                tick += BOLUS_EVERY_MS
                safely("tick") {
                    if (ready && watches == 0 && tick % STATE_EVERY_MS == 0L) listen()
                    if (!awake()) return@safely
                    val now = link.bolusInProgress()
                    if (now || inProgress || clockMs() - stateMs >= STATE_EVERY_MS) {
                        // Its answer goes out when it comes, as a change.
                        pump.ask()
                        sendState()
                    }
                    inProgress = now
                }
            }
        }
        scope.launch {
            while (true) {
                delay(CHANGES_EVERY_MS)
                safely("changes") {
                    if (awake()) link.look()
                    if (link.pumpChanged() || link.askedChanged() || (awake() && link.changed())) sendState()
                }
            }
        }
        scope.launch {
            glucose.changes.collect { safely("reading") { sendState() } }
        }
    }

    fun stop() {
        synchronized(changing) {
            scope.cancel()
            disconnect()
        }
    }

    /** Opens the watch app on [what] the phone asks of him, after his yes on the watch ([WatchLink.open]). */
    fun open(what: String) {
        scope.launch {
            safely("open") {
                if (!ready) return@safely Timber.w("ConnectIqWatch: watch app not opened: Garmin Connect not ready")
                link.open(what)
                garmin.open(running = { scope.launch { safely("opened") { link.opened() } } })
            }
        }
    }

    private fun disconnect() {
        connection = null
        ready = false
        watches = 0
        waiting?.cancel()
        garmin.stop()
    }

    private fun connect() {
        val mine = Any()
        connection = mine
        fun ifMine(then: () -> Unit) = synchronized(changing) { if (connection === mine) then() }
        garmin.start(ready = { ifMine { ready() } }, gone = { why -> ifMine { lost(why) } })
        // The SDK says nothing when Android refuses to bind it to Garmin Connect.
        scope.launch {
            delay(ANSWER_MS)
            ifMine { if (!ready) lost("did not answer") }
        }
    }

    private fun ready() {
        Timber.i("ConnectIqWatch: Garmin Connect ready")
        ready = true
        if (!silent) retryMs = RETRY_FIRST_MS
        scope.launch {
            safely("listen") { listen() }
            // A state sent while Garmin Connect was starting was dropped.
            safely("ready") { if (watches > 0) sendState() }
        }
    }

    private fun lost(why: String) {
        ready = false
        watches = 0
        // Its silence ends with it: once back, it starts afresh.
        said()
        retry(why)
    }

    /**
     * Garmin Connect has said nothing of a message. The link stays in use until it is made again, as Garmin Connect
     * may only be slow: a status that comes before then keeps it ([said]).
     */
    private fun unanswered() {
        silent = true
        retry("said nothing of a message for ${STATUS_MS / 1000} s")
    }

    /** Waits for word of a message, unless it does already: any status will do. The wait, if new. */
    private fun awaitStatus(): Job? = synchronized(changing) {
        if (waiting?.isActive == true) return null
        scope.launch {
            delay(STATUS_MS)
            synchronized(changing) { if (isActive) unanswered() }
        }.also { waiting = it }
    }

    /** Garmin Connect says what became of a message, or is lost: a reconnect for its silence is not needed. */
    private fun said() {
        waiting?.cancel()
        if (!silent) return
        silent = false
        retrying?.cancel()
        retrying = null
        retryMs = RETRY_FIRST_MS
    }

    private fun retry(why: String) {
        // An error and a shutdown can both report one loss: one retry is enough.
        if (retrying?.isActive == true) return
        Timber.w("ConnectIqWatch: Garmin Connect $why; trying again in ${retryMs / 1000} s")
        val wait = retryMs
        retryMs = (retryMs * 2).coerceAtMost(RETRY_MAX_MS)
        retrying = scope.launch {
            delay(wait)
            safely("reconnect") {
                synchronized(changing) {
                    // Not after stop(), nor once it is not needed.
                    if (!isActive) return@launch
                    retrying = null
                    disconnect()
                    connect()
                }
            }
        }
    }

    private fun listen() {
        val before = watches
        watches = garmin.listen { messages ->
            heardMs = clockMs()
            for (m in messages) {
                Timber.i("ConnectIqWatch: heard ${label(m)}")
                scope.launch(if ((m as? Map<*, *>)?.get("type") in WatchLink.SOUND) inOrder else EmptyCoroutineContext) { safely("message") { link.handle(m) } }
            }
        }
        if (watches != before || watches > 0) Timber.i("ConnectIqWatch: listening to $watches ${if (watches == 1) "watch" else "watches"}")
    }

    private fun awake() = clockMs() - heardMs < AWAKE_MS

    private suspend fun sendState(open: String? = null) {
        stateMs = clockMs()
        if (ready) return link.sendState(open)
        // Garmin Connect would drop it, so a day of readings and boluses is not read for it.
        // Once ready, the state goes out ([connect]).
        Timber.w("ConnectIqWatch: state not sent: Garmin Connect not ready")
        link.skipState()
    }

    /** One message; a refusal is logged, so what is sent after it still goes. */
    private fun send(message: Map<String, Any>) {
        if (!ready) {
            Timber.w("ConnectIqWatch: ${label(message)} not sent: Garmin Connect not ready")
            return
        }
        Timber.i("ConnectIqWatch: sending ${describe(message)}")
        val again = !resending
        safely("sending ${label(message)}") {
            val failed = {
                if (again) {
                    (message["open"] as? String)?.let { reopen = it }
                    sendAgain()
                }
            }
            val on = connection
            // From before the send: that call may hang as well.
            val wait = awaitStatus()
            val taken = try {
                garmin.send(message) { delivered ->
                    synchronized(changing) { if (connection === on) said() }
                    if (!delivered) failed()
                }
            } catch (e: Exception) {
                wait?.cancel()
                throw e
            }
            if (!taken) {
                // The watch has gone, and any status still to come with it.
                synchronized(changing) { waiting?.cancel() }
                failed()
            }
        }
    }

    /** The state once more, [RESEND_MS] from now, after a message that did not reach the watch. */
    private fun sendAgain() {
        if (resend?.isActive == true) return
        resend = scope.launch {
            delay(RESEND_MS)
            safely("resend") {
                resending = true
                val open = reopen
                reopen = null
                try { sendState(open) } finally { resending = false }
            }
        }
    }

    /** A message's type and id, as the log names it. */
    private fun label(message: Any?): String {
        val m = message as? Map<*, *> ?: return "a message that is not a map"
        return listOfNotNull(m["type"], m["id"]).joinToString(" ")
    }

    /**
     * A message as the log names it; a state with how many readings it carries
     * and how old the newest is. Never a glucose value.
     */
    private fun describe(message: Map<String, Any>): String {
        val readings = message["readings"] as? List<*> ?: return label(message)
        val newest = (readings.lastOrNull() as? List<*>)?.firstOrNull() as? Int
        val age = newest?.let { ", newest ${(clockMs() / 1000 - it) / 60} min old" } ?: ""
        return "${label(message)} (${readings.size} ${if (readings.size == 1) "reading" else "readings"}$age)"
    }

    /** Runs [block], logging anything it throws but a cancellation, so the link keeps going. */
    private inline fun safely(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "ConnectIqWatch: $what failed")
        }
    }

    companion object {
        /** How long after the watch's last message the phone keeps sending it the state on its own timers. */
        const val AWAKE_MS = 15 * 60_000L
        const val BOLUS_EVERY_MS = 10_000L
        const val STATE_EVERY_MS = 60_000L
        /** How often the phone looks for a change in what the state shows. */
        const val CHANGES_EVERY_MS = 1_000L
        const val RESEND_MS = 5_000L
        /** How long Garmin Connect has to answer before it is tried again. */
        const val ANSWER_MS = 30_000L
        /** How long Garmin Connect has to say what became of a message: 2 s is usual. */
        const val STATUS_MS = 30_000L
        const val RETRY_FIRST_MS = 5_000L
        const val RETRY_MAX_MS = 5 * 60_000L
    }
}
