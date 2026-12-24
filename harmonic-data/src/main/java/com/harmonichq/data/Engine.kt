package com.harmonichq.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chaquo.python.Kwarg
import com.chaquo.python.PyException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.day.DayAnswer
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.ConcurrentHashMap

/**
 * The engine's answers on the phone (`harmonic_data/answers.py`, and Kotlin's own in [Analysis]). A saved answer is read at once,
 * beside any computation. Computations take [Turns], one at a time, lightest and most needed
 * first, apart from the store's writer so a write never waits for an answer. Every answer is
 * kept beside the store, or Kotlin's in the app's cache, so the next start opens on it, and one about finished days alone
 * stays current through the day's new readings (`harmonic_data/kept.py`).
 *
 * A computation runs only while Harmonic is on screen. One that is running when Harmonic leaves
 * is stopped, its call here ends in [EngineStopped], and its piece goes back to its turn.
 */
internal class Engine(context: Context) : OverviewEngine {
    private val app = context.applicationContext
    private val answers by lazy { HarmonicData.python(app).getModule("harmonic_data.answers") }
    private val analysis = Analysis({ StoreReads.open(app) }, KeptAnswers(File(app.cacheDir, "harmonic-answers")))
    private val store: String get() = HarmonicData.storeFile(app).path

    /** One answer as a screen's own type, null when it holds none, and whether it is for the store as it is now. */
    class Answer<out T : Any>(val value: T?, val current: Boolean) {
        companion object {
            /**
             * `harmonic_data`'s `{"answer": ..., "current": ...}`, its answer (an [A]) read by [read].
             * It is unpacked once, in the background: the callers are on the screen's thread.
             * An older answer that cannot be read is none, so its caller goes on to work out a new one.
             */
            suspend fun <A : Any, T : Any> of(json: String, read: (A) -> T?): Answer<T> = withContext(Dispatchers.Default) {
                val reply = JSONObject(json)
                val current = reply.getBoolean("current")
                val value = try {
                    @Suppress("UNCHECKED_CAST")
                    if (reply.isNull("answer")) null else read(reply.get("answer") as A)
                } catch (e: Exception) {
                    if (current) throw e
                    Timber.w(e, "Harmonic engine: an older answer could not be read")
                    null
                }
                Answer(value, current)
            }
        }
    }

    override suspend fun overview(saved: Boolean) =
        read(Turns.OVERVIEW, saved, { o: JSONObject -> EngineJson.overview(o).ifEmpty { null } }) {
            Analysis.withMealSize(answers.callAttr("overview", store, saved(it)).toString(), analysis.mealSize(it))
        }!!
    override suspend fun basal(days: Int, saved: Boolean) =
        read(Turns.basal(days), saved, EngineJson::basal) { answers.callAttr("basal", store, days, saved(it)).toString() }
    suspend fun status(saved: Boolean) = read(Turns.DAY_FRAME, saved, EngineJson::frame) { answers.callAttr("status", store, saved(it)).toString() }!!
    /** [mark] adds the phone's own marks to the day, in the background too. */
    suspend fun day(date: LocalDate, saved: Boolean, mark: (DayAnswer) -> DayAnswer) =
        read(Turns.DAY, saved, { o: JSONObject -> mark(EngineJson.day(date, o)) }) {
            Analysis.withChart(answers.callAttr("findings", store, date.toString(), saved(it)).toString()) { analysis.dayChart(date) }
        }!!
    /** Read from the store as it is now, in milliseconds, so it takes no turn and nothing of it is kept. */
    suspend fun navigator(month: YearMonth) = withContext(Dispatchers.IO) { EngineJson.navigator(JSONObject(ProcessorTime.readingKept { analysis.dayPicker(month) })) }

    /**
     * Works out the findings of every finished day that are not kept yet, the newest first, so Day
     * opens any of them at once. It hands the engine to any other piece every few days.
     */
    suspend fun fill() {
        Turns.take(Turns.FILL) {
            val fill = withContext(Dispatchers.IO) { forgetOtherEngines(app); answers.callAttr("Fill", store) }
            try {
                while (withContext(Dispatchers.IO) { onScreen { fill.callAttr("step") }.toInt() } > 0) Turns.handOver(Turns.FILL)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { fill.callAttr("close") }
            }
        }
    }

    private fun saved(saved: Boolean) = Kwarg("saved", saved)

    private suspend fun <A : Any, T : Any> read(piece: Turns.Piece, saved: Boolean, read: (A) -> T?, call: (Boolean) -> String): Answer<T>? {
        val json = if (saved) {
            withContext(Dispatchers.IO) { forgetOtherEngines(app); ProcessorTime.readingKept { call(true) } }
        } else {
            Turns.take(piece) { withContext(Dispatchers.IO) { forgetOtherEngines(app); onScreen { call(false) } } } ?: return null
        }
        return Answer.of(json, read)
    }

    companion object {
        /** One of the engine's computations. [EngineStopped] when Harmonic is off screen, or leaves it before this ends. */
        fun <T : Any> onScreen(compute: () -> T?): T = onScreenOrNull(compute)!!

        fun <T : Any> onScreenOrNull(compute: () -> T?): T? {
            if (!Turns.shown) throw EngineStopped()
            try {
                return ProcessorTime.calculating(Turns::spent, compute)
            } catch (e: PyException) {
                // harmonic_data/stopping.py's Stopped, which HarmonicData.onScreen raises in it.
                if (e.message.orEmpty().startsWith("Stopped")) throw EngineStopped()
                throw e
            }
        }

        private var checked = false

        /** The engine, and how many times the app's own changes to what it answers (`harmonic_data/lows.py`) have changed. */
        private const val ANSWERS = "${BuildConfig.HARMONIC_ENGINE_REF} 1"

        /**
         * Answers saved by another engine version are deleted once per process, and again if that failed. The engine
         * marks each saved answer with a hash of its own source files, but on the phone it
         * reads them from the app's package, where it cannot hash them, so its mark does not
         * change from one version to the next.
         */
        @Synchronized
        fun forgetOtherEngines(app: Context) {
            if (checked) return
            val prefs = app.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE)
            if (prefs.getString("engineRef", null) == ANSWERS) {
                checked = true
                return
            }
            val saved = File(HarmonicData.storeFile(app).path + ".derived.sqlite")
            listOf("", "-wal", "-shm").forEach { File(saved.path + it).delete() }
            HarmonicData.python(app).getModule("harmonic_data.answers").callAttr("new_engine", HarmonicData.storeFile(app).path)
            prefs.edit().putString("engineRef", ANSWERS).apply()
            checked = true // only now: had it failed, the other engine's answers would be served as this one's
        }
    }
}

/** A computation did not run, or stopped partway, because Harmonic is off screen. */
internal class EngineStopped : Exception("Harmonic is off screen")

/**
 * The engine computes one piece at a time, and only while Harmonic is on screen ([shown]): off
 * it nothing starts, a piece that was stopped waits for its turn again, and all of them go on
 * when Harmonic comes back. When one ends, the next is a waiting piece of the tab
 * on screen ([open]), if any, so the open tab goes first at the next piece boundary; among those
 * (or, with none, among all) the lowest turn goes first. The turns are by cost and need, measured
 * on Connor's S22 at 378 days: the Overview's light pieces (about 20 s together before sharing
 * their read), Day's frame, the day open on Day (8 s), the 14- and 30-day basal
 * analyses, Insights, then the 90-day basal analysis (up to 16 s, far longer on a memory-tight
 * phone). That last one runs only while Overview is open, so it never holds up another tab's
 * piece: its turn is skipped when Overview has closed by then. Working out the days that are not
 * kept yet ([FILL]) goes last. A long piece ([handOver]) also
 * gives the engine to a piece that goes first at each boundary inside it, so Insights' read never
 * holds up the open tab or the Overview's light pieces.
 *
 * Each piece logs when it starts, how long it waited, how long it took, its processor time and, for a piece of the
 * tab on screen, how long after the tap on that tab it ended; never its values. So does each answer that comes on
 * screen after the tap ([landed]); one that was there at the tap does not.
 */
internal object Turns {
    /** One kind of piece: its name in the log, the tab it is for, and its turn. */
    class Piece(val name: String, val tab: Tab, val turn: Int, val onlyWhileOpen: Boolean = false)

    val OVERVIEW = Piece("Overview's light pieces", Tab.Overview, 0)
    val DAY_FRAME = Piece("Day's frame", Tab.Day, 1)
    val DAY = Piece("Day's open day", Tab.Day, 2)
    private val BASAL_14 = Piece("Overview's 14-day basal", Tab.Overview, 3)
    private val BASAL_30 = Piece("Overview's 30-day basal", Tab.Overview, 4)
    val INSIGHTS = Piece("Insights", Tab.Insights, 5)
    private val BASAL_90 = Piece("Overview's 90-day basal", Tab.Overview, 6, onlyWhileOpen = true)
    val FILL = Piece("Day's finished days", Tab.Day, 7)
    fun basal(days: Int) = when (days) { 14 -> BASAL_14; 30 -> BASAL_30; else -> BASAL_90 }

    private class Waiting(val piece: Piece, val order: Long, val since: Long, val go: CompletableDeferred<Boolean>)

    /** A tab as it was opened: when, and what of it has been on screen since, by whether it was current. */
    private class Opening(val tab: Tab, val at: Long = System.currentTimeMillis(), val landed: MutableSet<Pair<Piece, Boolean>> = mutableSetOf())

    @Volatile private var opening: Opening? = null

    private val waiting = mutableListOf<Waiting>()
    private var running: Waiting? = null
    private var asked = 0L

    private val tab = MutableStateFlow<Tab?>(null)

    /** The tab on screen: its pieces go first. Null while no tab of the engine's is open. */
    var open: Tab?
        get() = tab.value
        set(on) {
            if (on != opening?.tab) opening = on?.let { Opening(it) }
            tab.value = on
            Timber.i("Harmonic engine: %s is open", on?.name ?: "no engine tab")
        }
    val opened: StateFlow<Tab?> = tab.asStateFlow()

    /** Whether Harmonic is on screen; no piece starts while it is not. */
    @Volatile
    var shown = false
        set(on) = synchronized(this) {
            field = on
            if (on && running == null) next()
        }

    /**
     * Runs [compute] as one [piece] in its turn. Null, with nothing computed, when the piece runs
     * only while its tab is open and the tab has closed by its turn. A piece stopped because
     * Harmonic left the screen ([EngineStopped]) runs again in its turn once it is back.
     */
    suspend fun <T> take(piece: Piece, compute: suspend () -> T): T? {
        val since = System.currentTimeMillis()
        val order = synchronized(this) { asked++ }
        while (true) {
            val go = CompletableDeferred<Boolean>()
            synchronized(this) {
                waiting.add(Waiting(piece, order, since, go))
                if (running == null) next()
            }
            if (!go.await()) return null
            val start = System.currentTimeMillis()
            processor[piece] = 0
            Timber.i("Harmonic engine: %s started after waiting %d ms", piece.name, start - since)
            var how = "failed"
            try {
                return compute().also { how = "ended" }
            } catch (e: EngineStopped) {
                how = "stopped"
            } finally {
                val tapped = opening?.takeIf { it.tab == piece.tab }?.let { ", ${it.ago()}" }.orEmpty()
                Timber.i("Harmonic engine: %s %s after %d ms, %d ms of processor time%s", piece.name, how, System.currentTimeMillis() - start, processor[piece], tapped)
                synchronized(this) { next() }
            }
        }
    }

    /** The processor time of each piece since it last started. */
    private val processor = ConcurrentHashMap<Piece, Long>()

    /** The running piece took [ms] of processor time. */
    fun spent(ms: Long) {
        synchronized(this) { running }?.let { processor.merge(it.piece, ms, Long::plus) }
    }

    /** An answer of [piece] is on screen: for the store as it is now ([current]), or an older one where there was none. */
    fun landed(piece: Piece, current: Boolean) {
        val on = opening?.takeIf { it.tab == piece.tab } ?: return
        if (on.landed.add(piece to current)) Timber.i("Harmonic engine: %s on screen, %s, %s", piece.name, if (current) "current" else "older", on.ago())
    }

    private fun Opening.ago() = "${System.currentTimeMillis() - at} ms after the tap on ${tab.name}"

    /**
     * Called by the running [piece] at a boundary inside it: when a waiting piece goes before it,
     * the engine computes that one first and [piece] goes on in its turn. Off screen it waits here
     * until Harmonic is back. For a piece that runs whatever tab is open.
     */
    suspend fun handOver(piece: Piece) {
        val again = CompletableDeferred<Boolean>()
        val to = synchronized(this) {
            val self = running ?: return
            val order = order()
            val first = waiting.minWithOrNull(order)
            if (shown && (first == null || order.compare(first, self) > 0)) return
            waiting.add(Waiting(piece, self.order, self.since, again))
            next()
            running?.piece
        }
        Timber.i("Harmonic engine: %s %s", piece.name, to?.let { "handed the engine to ${it.name}" } ?: "waits until Harmonic is on screen")
        again.await()
    }

    /** The open tab's pieces first, then by turn, then by when they were asked. */
    private fun order(): Comparator<Waiting> {
        val tab = open
        return compareBy({ it.piece.tab != tab }, { it.piece.turn }, { it.order })
    }

    /** Starts the next piece, skipping those whose tab has closed; none waiting, or Harmonic off screen, leaves the engine idle. */
    private fun next() {
        running = null
        if (!shown) return
        while (waiting.isNotEmpty()) {
            val first = waiting.minWith(order())
            waiting.remove(first)
            if (first.piece.onlyWhileOpen && first.piece.tab != open) {
                Timber.i("Harmonic engine: %s skipped; %s is closed", first.piece.name, first.piece.tab.name)
                first.go.complete(false)
                continue
            }
            running = first
            first.go.complete(true)
            return
        }
    }
}

/**
 * Runs [compute] once per ask, never two at once: asks made while it runs become one more
 * run. A run that fails is asked again on its own, later each time, until one succeeds. It is
 * asked once at start, and again after each write to the store while Harmonic is on screen
 * ([HarmonicData.onScreen]); a write made while Harmonic is away is computed when it comes
 * back. It is asked too when [tab] opens, since what reads today's data is worked out only
 * while its tab is open.
 */
internal class Asks(private val scope: CoroutineScope, tab: Tab? = null, private val compute: suspend () -> Unit) {
    private val asks = Channel<Unit>(Channel.CONFLATED)
    private var retryMs = FIRST_RETRY_MS
    private var retry: Job? = null

    init {
        ask()
        scope.launch {
            for (ask in asks) {
                retry?.cancel()
                try {
                    compute()
                    retryMs = FIRST_RETRY_MS
                } catch (e: Exception) {
                    // A failed answer is asked again: after 5 s, then twice as long each time, up to 5 minutes.
                    Timber.e(e, "Harmonic engine: an answer failed; asking again in %d s", retryMs / 1000)
                    val wait = retryMs
                    retryMs = minOf(retryMs * 2, MAX_RETRY_MS)
                    retry = scope.launch {
                        delay(wait)
                        ask()
                    }
                }
            }
        }
        scope.launch {
            var asked = -1L
            combine(HarmonicData.writes, HarmonicData.onScreen, Turns.opened) { writes, shown, open -> (writes to (tab != null && open == tab)).takeIf { shown } }
                .filterNotNull().distinctUntilChanged().collect { (writes, open) ->
                    if (open || writes != asked) ask()
                    asked = writes
                }
        }
    }

    fun ask() {
        asks.trySend(Unit)
    }

    private companion object {
        const val FIRST_RETRY_MS = 5_000L
        const val MAX_RETRY_MS = 300_000L
    }
}

/**
 * One answer of [piece] a screen holds, as Compose state: its last value, and whether it is for the store as
 * it is now. A value that lands replaces the held one; a saved value with nothing in it does not.
 */
internal class Held<T : Any>(private val piece: Turns.Piece) {
    var value by mutableStateOf<T?>(null)
        private set
    private var currentAt by mutableStateOf<Long?>(null)
    private var latest by mutableStateOf(0L)

    /** Whether the held value was computed for the store after its last write. */
    val current: Boolean get() = value != null && currentAt == latest

    /** The store has had [writes] writes: a value from before them is older. */
    fun asked(writes: Long) {
        latest = maxOf(latest, writes)
    }

    /** Shows a write at once, as the engine will leave it; the read after it says whether it held. */
    fun change(write: (T) -> T) {
        value = value?.let(write)
    }

    /**
     * [answer], read once the store had [writes] writes, replaces the held value when it holds one.
     * An older answer lands only where nothing is held yet: it would undo a [change].
     */
    fun land(answer: Engine.Answer<T>, writes: Long) {
        asked(writes)
        if (!answer.current && value != null) {
            currentAt = null
            return
        }
        value = answer.value ?: return
        currentAt = if (answer.current) writes else null
        Turns.landed(piece, answer.current)
    }
}
