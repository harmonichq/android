package com.harmonichq.data

import android.content.Context
import com.harmonichq.clock.PumpClock
import com.harmonichq.ui.components.Tab
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.harmonichq.glucose.Glucose
import com.harmonichq.history.HistoryFile
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Harmonic's data on the phone: pump history and settings, Dexcom readings and logged carbs, in
 * the engine's own SQLite store ([storeFile]), written by the engine's own code.
 *
 * The screens that compute with the engine read [storeFile] ([EngineDay], [EngineOverview], [EngineInsights]).
 * Every write goes through one queue, so the store has one writer at a time, and each
 * write counts in [writes], which the screens follow to compute again.
 */
object HarmonicData {
    /** What one check printed, and whether it found nothing wrong. */
    data class Report(val text: String, val ok: Boolean)

    /** Where Connor puts the website's export for [moveHistory] and [compareWithWebsite]. */
    fun exportFile(context: Context): File =
        File(context.getExternalFilesDir(null), "harmonic-export.sqlite")

    /** The engine's store: Harmonic's `harmonic.sqlite`, in the app's private files. */
    fun storeFile(context: Context): File =
        File(context.applicationContext.filesDir, "harmonic/harmonic.sqlite").also { it.parentFile?.mkdirs() }

    /**
     * The pump's time zone, the engine's `TIMEZONE_NAME`: every stored time is a wall-clock
     * time in it, on the phone's clock. The phone's zone stands in for it.
     */
    fun pumpZone(): String = ZoneId.systemDefault().id

    @Volatile private var pumpClock: PumpClock? = null

    /**
     * The pump's clock against the phone's, as last measured (#86): every pump time the app stores
     * or shows is read through it, so the pump's times agree with Dexcom's and the phone's own.
     */
    @Synchronized
    fun pumpClock(context: Context): PumpClock = pumpClock?.takeIf { it.zone.id == pumpZone() }
        ?: PumpClock.decode(ZoneId.of(pumpZone()), prefs(context).getString(PUMP_CLOCK, null)).also { pumpClock = it }

    /** The pump said its clock read [pumpTimeSec] (seconds since 2008, as pumpX2 gives it) when the phone's read [phoneNow]. */
    @Synchronized
    fun pumpClockRead(context: Context, pumpTimeSec: Long, phoneNow: Instant) {
        val clock = pumpClock(context).measured(pumpTimeSec, phoneNow)
        pumpClock = clock
        prefs(context).edit().putString(PUMP_CLOCK, clock.encode()).apply()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + writer)
    private var syncing: Job? = null

    private val written = MutableStateFlow(0L)
    private val shown = MutableStateFlow(false)

    /** Writes that changed the store since the app started: each one can change the engine's answers. */
    val writes: StateFlow<Long> = written.asStateFlow()

    private val carbsWritten = MutableStateFlow(0L)

    /** Those of [writes] that can have changed the carb log: carbs logged or taken out, and prompts answered. */
    val carbWrites: StateFlow<Long> = carbsWritten.asStateFlow()

    /** Whether Harmonic is on screen. The engine computes again after a write only while it is. */
    val onScreen: StateFlow<Boolean> = shown.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val gate = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Harmonic came on screen ([on] true) or left it, which stops the computation that is running. */
    fun onScreen(on: Boolean) {
        shown.value = on
        Turns.open = tab.takeIf { on }
        if (!on) admit()
        // Python may be busy, so it is told off the main thread, and the next piece starts after.
        gate.launch {
            if (Python.isStarted()) allow(Python.getInstance())
            admit()
        }
    }

    /** The engine's pieces run while Harmonic is on screen, as it is at this moment. */
    private fun admit() = synchronized(gate) { Turns.shown = shown.value }

    /** One at a time, each with the value of its moment, so the last one says what is true. */
    private fun allow(python: Python) = synchronized(allowing) {
        python.getModule("harmonic_data.stopping").callAttr("allow", shown.value)
    }

    private val allowing = Any()

    private var tab: Tab? = null

    /** The tab Harmonic shows, or null for a page of no tab: the engine computes its pieces first ([Turns]). */
    fun open(tab: Tab?) {
        this.tab = tab
        Turns.open = tab.takeIf { shown.value }
    }

    private const val SYNC_EVERY_MS = 5 * 60 * 1000L

    /**
     * Keep the store up to date with the pump's history (from ControlX2's history
     * log), its settings ([readSettings], read from the pump in Tandem Source's shape) and
     * Dexcom's readings, every five minutes while the service runs. The parts of a sync do
     * not depend on each other: with the pump away, Dexcom's readings are still stored.
     */
    fun start(context: Context, historyLogRepo: HistoryLogRepo, readSettings: suspend () -> String, pumpSid: () -> Int?) {
        val app = context.applicationContext
        syncing?.cancel()
        pumpHistoryStoredAt = null
        syncing = scope.launch {
            while (isActive) {
                step("pump history") {
                    pumpSid()?.let { sid ->
                        prefs(app).edit().putInt("pumpSid", sid).apply()
                        try {
                            val hasRecords = historyLogRepo.getLatest(sid).first() != null // first: it opens the file
                            val failedWrites = HistoryFile.failedWrites // before the state, which changes first
                            val whole = (HistoryFile.state.value as? HistoryFile.State.Open)?.whole == true
                            syncPumpHistory(app, historyLogRepo, sid)
                            pumpHistoryStoredAt = failedWrites.takeIf { hasRecords && whole }
                        } catch (e: Exception) {
                            pumpHistoryStoredAt = null
                            throw e
                        }
                    }
                }
                step("bolus repair") { pumpSid()?.let { repairBoluses(app, historyLogRepo, it) } }
                step("bolus settings") { pumpSid()?.let { fillBoluses(app, historyLogRepo, it) } }
                // After the pump's readings, which Dexcom's give way to.
                step("glucose") { syncGlucose(app) }
                // Last: with the pump away the read waits a minute for it, then fails.
                step("pump settings") { pumpSid()?.let { captureSettings(app, historyLogRepo, it, readSettings) } }
                Timber.i("HarmonicData: processor time since the app started: %s", ProcessorTime)
                delay(SYNC_EVERY_MS)
            }
        }
    }

    /** One part of a sync: when it fails, the parts after it still run, and it is tried again at the next sync. */
    private suspend fun step(what: String, run: suspend () -> Unit) {
        try {
            run()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Timber.e(e, "HarmonicData: %s not synced", what)
        }
    }

    /** [HistoryFile.failedWrites] as the last finished sync began, if it wrote a whole pump history to the store; null if it did not. */
    @Volatile private var pumpHistoryStoredAt: Int? = null

    /**
     * Whether the store holds the pump's history as the last finished sync found it (#179): the
     * history file is open, has records and is whole, that sync wrote them, and no
     * record has failed to be stored since. What suggests a dose works from history only while it is,
     * since the store looks the same when nothing new can reach it.
     */
    val pumpHistoryReady: Boolean
        get() = (HistoryFile.state.value as? HistoryFile.State.Open)?.whole == true && pumpHistoryStoredAt == HistoryFile.failedWrites

    fun stop() {
        syncing?.cancel()
        syncing = null
    }

    /** Log carbs eaten without a bolus at [timeMs]; returns the entry's id in the carb log. */
    suspend fun logCarbs(context: Context, timeMs: Long, grams: Double, note: String? = null): Long =
        withContext(writer) {
            feed(context) { it.callAttr("log_carbs", storeFile(context).path, pumpZone(), wallClock(timeMs), grams, note, timeMs / 1000, zones(context)) }
                .toLong().also { wroteCarbs() }
        }

    /** Carbs logged on the watch as the request [id]. */
    class WatchCarbs(val id: String, val timeMs: Long, val grams: Int)

    /** Logs those of [all] the watch's carbs that never were, each at its own time: all of them, or none if it throws. One corrected or taken out since is left as it is. */
    suspend fun logWatchCarbs(context: Context, all: List<WatchCarbs>) {
        withContext(writer) {
            val entries = JSONArray(all.map { JSONArray(listOf(it.id, wallClock(it.timeMs), it.grams, it.timeMs / 1000)) })
            val new = feed(context) { it.callAttr("log_watch_carbs", storeFile(context).path, pumpZone(), entries.toString(), zones(context)) }.toInt()
            if (new > 0) wroteCarbs()
        }
    }

    /** The request ids of the watch's carbs that [logWatchCarbs] has logged, whatever became of them since. Throws when the store cannot be read. */
    fun watchCarbsTaken(context: Context): Set<String> {
        if (!storeFile(context).exists()) return emptySet()
        return StoreReads.read(context) { store ->
            if (store.rows("select 1 from sqlite_master where name = 'watch_carbs'", emptyList()).isEmpty()) emptySet()
            else store.rows("select request from watch_carbs", emptyList()).mapTo(HashSet()) { it[0] as String }
        }
    }

    /** Corrects [entry] of the carb log to [grams]. Throws when it is not there. */
    suspend fun changeCarbs(context: Context, entry: Long, grams: Double) {
        withContext(writer) {
            check(feed(context) { it.callAttr("change_carbs", storeFile(context).path, entry, grams) }.toInt() == 1) { "no carb entry $entry" }
            wroteCarbs()
        }
    }

    /** Takes [entry] out of the carb log again. */
    suspend fun takeOutCarbs(context: Context, entry: Long) {
        withContext(writer) {
            feed(context) { it.callAttr("take_out_carbs", storeFile(context).path, entry) }
            wroteCarbs()
        }
    }

    /**
     * Records his [answer] (the engine's word: carbs, no, false-low, not-sure) to the
     * [detector]'s prompt at [anchorT], the pump's wall clock ("YYYY-MM-DD HH:MM:SS"),
     * through the server's own route; a carbs answer logs [grams] at that time.
     */
    suspend fun answerPrompt(context: Context, detector: String, anchorT: String, answer: String, grams: Int?) {
        withContext(writer) {
            ProcessorTime.feeding { server(context).callAttr("answer_prompt", storeFile(context).path, detector, anchorT, answer, grams) }
            wroteCarbs()
        }
    }

    /**
     * Everything Insights draws, as the server's routes serve it (`harmonic_data/server.py`).
     * Opening the read reconciles follow-up state and starts the server, which write, so that
     * runs on the writer; its reads run off it, so a write waits for the reconcile alone.
     * [between] runs before the opening and between its reads. When Harmonic leaves the screen
     * the part being read is stopped; after [between], the read goes on from that part.
     */
    internal suspend fun insights(context: Context, between: suspend () -> Unit): String {
        val read = withContext(Dispatchers.IO) { server(context).callAttr("Read", storeFile(context).path) }
        var open = false
        try {
            while (true) {
                between()
                try {
                    if (!open) withContext(writer) { Engine.onScreenOrNull { read.callAttr("open") } }
                    open = true
                    withContext(Dispatchers.IO) { Engine.onScreenOrNull { read.callAttr("step") } }?.let { return it.toString() }
                } catch (e: EngineStopped) {
                    open = false
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { read.callAttr("close") }
        }
    }

    /** The last whole [insights] read, and whether it is for the finished days and follow-up state as they are now. */
    internal suspend fun savedInsights(context: Context): Engine.Answer<InsightsJson.Read> {
        val json = withContext(Dispatchers.IO) {
            Engine.forgetOtherEngines(context)
            ProcessorTime.readingKept { server(context).callAttr("saved", storeFile(context).path) }.toString()
        }
        // One that cannot be read is as none kept.
        return Engine.Answer.of(json) { o: JSONObject -> runCatching { InsightsJson.read(o) }.getOrNull() }
    }

    /** One of Insights' writes ([write]: snooze, restore, done, end_trial) through the server's own route. */
    internal suspend fun followUp(context: Context, write: String, vararg args: String) {
        withContext(writer) {
            ProcessorTime.feeding { server(context).callAttr(write, storeFile(context).path, *args) }
            wrote()
        }
    }

    /**
     * Copy the website's history from [export] into the store, then check per table
     * that every website row is on the phone and none is doubled.
     */
    suspend fun moveHistory(context: Context, export: File): Report = withContext(writer) {
        val move = engine(context, "move")
        // The website's boluses can need theirs ([fillBoluses]). First: were the app to stop in the move, they still get them.
        prefs(context).edit().remove(BOLUSES_FILLED).commit()
        report(move.callAttr("move_history", storeFile(context).path, export.path)).also { report ->
            wrote()
            // ControlX2's fetcher reaches back to the export's newest record ([historyWantedFrom]).
            move.callAttr("newest_seq", export.path)?.toLong()
                ?.takeIf { report.ok && it > prefs(context).getLong(MOVED_THROUGH_SEQ, -1) }
                ?.let { prefs(context).edit().putLong(MOVED_THROUGH_SEQ, it).apply() }
        }
    }

    /** The phone's own pump history against the website's, key by key. Writes nothing. */
    suspend fun compareWithWebsite(context: Context, export: File, historyLogRepo: HistoryLogRepo): Report =
        withContext(writer) {
            val sid = prefs(context).getInt("pumpSid", -1)
            val items = if (sid < 0) emptyList()
            else historyLogRepo.getItemsForTypesSince(sid, PumpEvents.TYPE_IDS, 0).first()
            report(engine(context, "move").callAttr(
                // The website's history is on the pump's own clock, so the phone's is compared as the pump gave it.
                "compare_with_website", export.path, pumpZone(), records(items, PumpClock.unmeasured(ZoneId.of(pumpZone()))),
                storeFile(context).parentFile!!.path))
        }

    private suspend fun syncPumpHistory(context: Context, repo: HistoryLogRepo, pumpSid: Int) {
        val prefs = prefs(context)
        val sync = PumpHistorySync(historyLog(repo, pumpSid, PumpEvents.TYPE_IDS)) { window ->
            val written = feed(context) { it.callAttr("record_pump_history", storeFile(context).path, pumpZone(), records(window, pumpClock(context), withMoments = true), zones(context), SentBoluses.json(context)) }
            Timber.i("HarmonicData: pump history %s", written)
            val rows = JSONObject(written.toString())
            if (rows.keys().asSequence().sumOf { rows.getInt(it) } > 0) wrote()
        }
        val through = prefs.getLong(PUMP_ADDED_THROUGH, 0)
        prefs.edit().putLong(PUMP_ADDED_THROUGH, sync.pass(through)).apply()
        // The gap since the website's export is filled once ControlX2 holds its first record.
        val wanted = prefs.getLong(MOVED_THROUGH_SEQ, -1)
        if (wanted >= 0 && (repo.getOldest(pumpSid).first()?.seqId ?: Long.MAX_VALUE) <= wanted + 1) {
            prefs.edit().remove(MOVED_THROUGH_SEQ).apply()
        }
    }

    /** Once: boluses that lost their carbs and settings (#170) get them back from ControlX2's history log. */
    private suspend fun repairBoluses(context: Context, repo: HistoryLogRepo, pumpSid: Int) =
        onceOverBoluses(context, repo, pumpSid, BOLUSES_REPAIRED) { records ->
            feed(context) { it.callAttr("repair_boluses", storeFile(context).path, pumpZone(), records) }.toInt()
        }

    /**
     * Once: boluses the pump recorded no settings on (#323), stored before the app filled them in, get the
     * profile's, and those sent from the app their food and correction parts (#330). A repair can bring such
     * boluses back, so it goes first.
     */
    private suspend fun fillBoluses(context: Context, repo: HistoryLogRepo, pumpSid: Int) {
        if (!prefs(context).getBoolean(BOLUSES_REPAIRED, false)) return
        fun fill(records: String, others: Boolean) = feed(context) { it.callAttr("fill_boluses", storeFile(context).path, records, others, SentBoluses.json(context)) }.toInt()
        onceOverBoluses(context, repo, pumpSid, BOLUSES_FILLED, last = { fill("[]", others = true) }) { fill(it, others = false) }
    }

    /**
     * Hands every bolus in ControlX2's history log to [change], then runs [last], and marks it [done]; both return
     * how many stored boluses they changed. It waits for [pumpHistoryReady], so a log that could not be opened does
     * not count as done. Stopped halfway, it starts over.
     */
    private suspend fun onceOverBoluses(context: Context, repo: HistoryLogRepo, pumpSid: Int, done: String, last: () -> Int = { 0 }, change: (String) -> Int) {
        val prefs = prefs(context)
        if (prefs.getBoolean(done, false) || !pumpHistoryReady) return
        fun count(changed: Int) {
            Timber.i("HarmonicData: %s, %s boluses", done, changed)
            if (changed > 0) wrote()
        }
        PumpHistorySync(historyLog(repo, pumpSid, PumpEvents.BOLUS_TYPE_IDS)) { window -> count(change(records(window, pumpClock(context), withMoments = true))) }.pass(0)
        // Still so: the log could have been lost while it was read.
        if (!pumpHistoryReady) return
        count(last())
        prefs.edit().putBoolean(done, true).apply()
    }

    private fun historyLog(repo: HistoryLogRepo, pumpSid: Int, types: List<Int>) = object : PumpHistorySync.Log {
        override suspend fun addedAfter(addedAfterMs: Long) = repo.getItemsForTypesAddedAfter(pumpSid, types,
            LocalDateTime.ofInstant(Instant.ofEpochMilli(addedAfterMs), ZoneId.systemDefault())).first()
        override suspend fun since(pumpTimeSec: Long) =
            repo.getItemsForTypesSince(pumpSid, types, pumpTimeSec.coerceAtLeast(0)).first()
    }

    /** Record the pump's settings hourly and on a change, as the website's fetch did. */
    private suspend fun captureSettings(context: Context, repo: HistoryLogRepo, pumpSid: Int, readSettings: suspend () -> String) {
        val prefs = prefs(context)
        val last = SettingsCapture.Mark(
            prefs.getLong("settingsCapturedAtMs", 0),
            prefs.getLong("settingsChangeSeq", -1).takeIf { it >= 0 },
        )
        val capture = SettingsCapture(
            newestChange = { repo.getLatestForTypesBefore(pumpSid, SettingsCapture.CHANGE_TYPE_IDS, Long.MAX_VALUE).first()?.seqId },
            read = readSettings,
            write = { details ->
                val rows = feed(context) { it.callAttr("record_settings", storeFile(context).path, pumpZone(), details) }
                Timber.i("HarmonicData: pump settings, %s profiles", rows)
                wrote()
            },
        )
        val next = capture.pass(System.currentTimeMillis(), last)
        if (next != last) {
            prefs.edit().putLong("settingsCapturedAtMs", next.atMs).putLong("settingsChangeSeq", next.changeSeq ?: -1).apply()
        }
    }

    /**
     * The oldest pump record Harmonic's store lacks that ControlX2's history fetcher should fetch, or
     * null when it needs none: the first after the website's export, until ControlX2 holds it.
     */
    fun historyWantedFrom(context: Context): Long? =
        prefs(context).getLong(MOVED_THROUGH_SEQ, -1).takeIf { it >= 0 }?.plus(1)

    private fun syncGlucose(context: Context) {
        val prefs = prefs(context)
        if (!prefs.getBoolean(DEXCOM_APART, false)) forgetDexcomReadings(context)
        val markPrefs = markPrefs(context)
        val (readings, nextMark) = Glucose.after(context, markPrefs.getLong(GLUCOSE_MARK, 0))
        if (readings.isNotEmpty()) {
            val json = JSONArray(readings.map { JSONObject().put("t", wallClock(it.timeMs)).put("mgdl", it.mgdl ?: JSONObject.NULL).put("moment", it.timeMs / 1000) })
            if (feed(context) { it.callAttr("record_glucose", storeFile(context).path, pumpZone(), json.toString(), zones(context)) }.toInt() > 0) wrote()
        }
        // Also with nothing to hand over: a mark past every reading starts over while the phone's store is still empty.
        markPrefs.edit().putLong(GLUCOSE_MARK, nextMark).apply()
        prefs.edit().remove(GLUCOSE_MARK).apply() // where it was before #187
    }

    /**
     * Once (#57): the phone's readings are taken out of the store and all handed over again, so each
     * one is left out where the pump has the same reading. The pump's own are never taken out (#194).
     */
    private fun forgetDexcomReadings(context: Context) {
        val times = JSONArray(Glucose.feed(context).since(0).map { wallClock(it.timeMs) })
        val forgotten = feed(context) { it.callAttr("forget_glucose", storeFile(context).path, times.toString()) }
        Timber.i("HarmonicData: forgot %s Dexcom readings stored beside the pump's", forgotten)
        if (forgotten.toInt() > 0) wrote()
        markPrefs(context).edit().remove(GLUCOSE_MARK).apply() // first: were the app to stop between the two, this runs again
        prefs(context).edit().putBoolean(DEXCOM_APART, true).apply()
    }

    /** [items] as the engine reads them. [withMoments], each also has when it was, for Day (`lived.py`, #181) and to know a bolus the phone sent (#330). */
    private fun records(items: List<HistoryLogItem>, clock: PumpClock, withMoments: Boolean = false): String {
        val logs = items.map { it.parse() }
        val moments = if (withMoments) PumpEvents.moments(logs, clock, Instant.now()) else emptyMap()
        return JSONArray(logs.mapNotNull { log -> PumpEvents.record(log, clock)?.let { JSONObject(it + moments[log].orEmpty()) } }).toString()
    }

    /** The phone's offsets from UTC (`[[since, seconds], ...]`, the last as of now), which Python cannot look up. */
    private fun zones(context: Context): String =
        JSONArray(pumpClock(context).phoneZones(Instant.now()).map { (since, offset) -> JSONArray(listOf(since.epochSecond, offset.totalSeconds)) }).toString()

    private fun wrote() = written.update { it + 1 }

    private fun wroteCarbs() {
        wrote()
        carbsWritten.update { it + 1 }
    }

    /**
     * A phone time as the store keeps times: the wall clock in [pumpZone]. Python on Android has
     * no zone data, so the engine is only ever handed wall-clock times.
     */
    private fun wallClock(epochMs: Long): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), ZoneId.of(pumpZone())).format(WALL_CLOCK)

    private val WALL_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private fun report(result: PyObject) =
        Report(result.callAttr("text").toString(), result["ok"]!!.toBoolean())

    /** One of the engine's writes to the store (`harmonic_data/feed.py`). */
    private fun <T> feed(context: Context, write: (PyObject) -> T): T = ProcessorTime.feeding { write(engine(context, "feed")) }

    private fun server(context: Context) = engine(context, "server")

    /**
     * A module of `harmonic_data` that loads the engine's with it. One loads at a time: the engine's import each other,
     * and when two threads loaded them from two ends, each held what the other waited for and one failed.
     */
    internal fun engine(context: Context, module: String): PyObject = synchronized(loading) { python(context).getModule("harmonic_data.$module") }

    private val loading = Any()

    /**
     * The engine's Python. When it cannot load (its native libraries are missing, as in a JVM
     * test), this throws an ordinary [IllegalStateException], which every caller already logs
     * and survives, so Harmonic runs on without the engine's answers instead of crashing.
     */
    @Synchronized
    internal fun python(context: Context): Python {
        // Synchronized: the screens' answers, the writer and the sync each reach here on their
        // own threads, and two that both found Python not started both started it (S22).
        if (!Python.isStarted()) {
            try {
                Python.start(AndroidPlatform(context.applicationContext))
            } catch (e: LinkageError) {
                throw IllegalStateException("Harmonic's engine could not load", e)
            }
            allow(Python.getInstance())
        }
        return Python.getInstance()
    }

    /** ControlX2's history log is written to the store through the time this record was stored (epoch ms). */
    private const val PUMP_ADDED_THROUGH = "pumpAddedThroughMs"
    private const val MOVED_THROUGH_SEQ = "movedThroughSeq"
    private const val DEXCOM_APART = "dexcomApart"
    private const val BOLUSES_REPAIRED = "bolusesRepaired"
    private const val BOLUSES_FILLED = "bolusesFilledWithParts" // "bolusesFilled" was without them (#330)

    /** The engine has been handed what [Glucose.after] gave up to this mark. */
    private const val GLUCOSE_MARK = "glucoseMark"
    private const val PUMP_CLOCK = "pumpClock"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE)

    /**
     * [GLUCOSE_MARK] in a file of its own, which stays on the phone as the readings it counts do
     * (docs/adr/adr-187-backup.md): a new phone finds no mark and hands over every reading it holds.
     */
    private fun markPrefs(context: Context) =
        context.applicationContext.getSharedPreferences("harmonic-glucose-mark", Context.MODE_PRIVATE)
}
