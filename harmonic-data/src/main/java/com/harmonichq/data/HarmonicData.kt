package com.harmonichq.data

import android.content.Context
import com.harmonichq.clock.PumpClock
import com.harmonichq.ui.components.Tab
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.harmonichq.glucose.Glucose
import com.harmonichq.data.store.CarbLog
import com.harmonichq.data.store.LiveStore
import com.harmonichq.data.store.StoreFile
import com.harmonichq.data.store.StoreWriter
import com.harmonichq.history.HistoryFile
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import timber.log.Timber
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Harmonic's data on the phone: pump history and settings, Dexcom readings and logged carbs, in
 * the SQLite store that the Python engine made ([storeFile]), which [StoreWriter] writes.
 *
 * The screens' answers are worked out from it ([EngineDay], [EngineOverview], [EngineInsights]).
 * Every write goes through one queue, so the store has one writer at a time, and each
 * write counts in [writes], which the screens follow to compute again.
 */
object HarmonicData {
    /** The engine's store: Harmonic's `harmonic.sqlite`, in the app's private files. */
    fun storeFile(context: Context): File =
        File(context.applicationContext.filesDir, "harmonic/harmonic.sqlite").also { it.parentFile?.mkdirs() }

    /** The version of the store's tables, SQLite's `user_version`. A backup of a later one is not restored (#452). */
    const val STORE_VERSION = StoreFile.VERSION

    /** Whether a backup may read the store with Android's SQLite (#452): there is none yet, or Python has handed it over. Once true it stays so. */
    fun storeCanBeCopied(context: Context) = !storeFile(context).exists() || LiveStore.isAndroids(context)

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

    /** Harmonic came on screen ([on] true) or left it: no computation starts while it is away. */
    fun onScreen(on: Boolean) {
        shown.value = on
        Turns.open = tab.takeIf { on }
        Turns.shown = on
    }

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
                step("extended boluses") { pumpSid()?.let { wholeExtendedBoluses(app, historyLogRepo, it) } }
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
            write(context) { it.logCarbs(wallClock(timeMs), grams, note, timeMs / 1000, zones(context), now()) }.also { wroteCarbs() }
        }

    /** Carbs logged on the watch as the request [id]. */
    class WatchCarbs(val id: String, val timeMs: Long, val grams: Int)

    /** Logs those of [all] the watch's carbs that never were, each at its own time: all of them, or none if it throws. One corrected or taken out since is left as it is. */
    suspend fun logWatchCarbs(context: Context, all: List<WatchCarbs>) {
        withContext(writer) {
            val entries = all.map { StoreWriter.WatchCarbs(it.id, wallClock(it.timeMs), it.grams.toDouble(), it.timeMs / 1000) }
            val new = write(context) { it.logWatchCarbs(entries, zones(context), now()) }
            if (new > 0) wroteCarbs()
        }
    }

    /**
     * Counts the watch's carbs [requests] as logged in [store], a backup's about to be restored (#452), without logging them: the phone still
     * has every request, and would log again what he has entered, corrected or taken out since that backup. Throws for a store this version cannot write.
     */
    fun passWatchCarbs(store: File, requests: Collection<String>) = StoreFile.open(store).use { CarbLog(it).pass(requests) }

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
            check(write(context) { it.changeCarbs(entry, grams) }) { "no carb entry $entry" }
            wroteCarbs()
        }
    }

    /** Takes [entry] out of the carb log again. */
    suspend fun takeOutCarbs(context: Context, entry: Long) {
        withContext(writer) {
            write(context) { it.takeOutCarbs(entry) }
            wroteCarbs()
        }
    }

    /**
     * Records his [answer] (the engine's word: carbs, no, false-low, not-sure) to the
     * [detector]'s prompt at [anchorT], the pump's wall clock ("YYYY-MM-DD HH:MM:SS"); a carbs answer logs [grams] at that time.
     */
    suspend fun answerPrompt(context: Context, detector: String, anchorT: String, answer: String, grams: Int?) {
        withContext(writer) {
            write(context) { it.answer(detector, anchorT, answer, grams?.toDouble(), now()) }
            wroteCarbs()
        }
    }

    /** Brings the watched changes of settings up to date, before Insights is worked out. It writes, so it runs on the writer. */
    internal suspend fun followChanges(context: Context) {
        withContext(writer) { Engine.onScreen { write(context, timed = false) { it.lookAtChanges(now()) } } }
    }

    /** One of his decisions on Insights, written by [decision] at the time it is given. It throws where the history refuses it. */
    internal suspend fun decide(context: Context, decision: (StoreWriter, LocalDateTime) -> Unit) {
        withContext(writer) {
            write(context) { decision(it, now()) }
            wrote()
        }
    }

    private suspend fun syncPumpHistory(context: Context, repo: HistoryLogRepo, pumpSid: Int) {
        val prefs = prefs(context)
        val sync = PumpHistorySync(historyLog(repo, pumpSid, PumpEvents.TYPE_IDS)) { window ->
            val rows = write(context) { it.pumpHistory(records(window, pumpClock(context)), zones(context), SentBoluses.read(context)) }.rows
            Timber.i("HarmonicData: pump history, %d rows", rows)
            if (rows > 0) wrote()
        }
        val through = prefs.getLong(PUMP_ADDED_THROUGH, 0)
        prefs.edit().putLong(PUMP_ADDED_THROUGH, sync.pass(through)).apply()
    }

    /** Once: boluses that lost their carbs and settings (#170) get them back from ControlX2's history log. */
    private suspend fun repairBoluses(context: Context, repo: HistoryLogRepo, pumpSid: Int) =
        onceOverBoluses(context, repo, pumpSid, BOLUSES_REPAIRED) { records ->
            write(context) { it.repairBoluses(records) }.rows
        }

    /**
     * Once: boluses the pump recorded no settings on (#323), stored before the app filled them in, get the
     * profile's, and those sent from the app their food and correction parts (#330). A repair can bring such
     * boluses back, so it goes first.
     */
    private suspend fun fillBoluses(context: Context, repo: HistoryLogRepo, pumpSid: Int) {
        if (!prefs(context).getBoolean(BOLUSES_REPAIRED, false)) return
        fun fill(records: List<Map<String, Any?>>, others: Boolean) = write(context) { it.fillBoluses(records, SentBoluses.read(context), others) }.rows
        onceOverBoluses(context, repo, pumpSid, BOLUSES_FILLED, last = { fill(emptyList(), others = true) }) { fill(it, others = false) }
    }

    /** Once: extended boluses stored before their later part was read (#324) get it from ControlX2's history log, where it still is. */
    private suspend fun wholeExtendedBoluses(context: Context, repo: HistoryLogRepo, pumpSid: Int) =
        onceOverBoluses(context, repo, pumpSid, EXTENDED_WHOLE) { records ->
            write(context) { it.extendedBoluses(records, zones(context), SentBoluses.read(context)) }.rows
        }

    /**
     * Hands every bolus in ControlX2's history log to [change], then runs [last], and marks it [done]; both return
     * how many stored boluses they changed. It waits for [pumpHistoryReady], so a log that could not be opened does
     * not count as done. Stopped halfway, it starts over.
     */
    private suspend fun onceOverBoluses(context: Context, repo: HistoryLogRepo, pumpSid: Int, done: String, last: () -> Int = { 0 }, change: (List<Map<String, Any?>>) -> Int) {
        val prefs = prefs(context)
        if (prefs.getBoolean(done, false) || !pumpHistoryReady) return
        fun count(changed: Int) {
            Timber.i("HarmonicData: %s, %s boluses", done, changed)
            if (changed > 0) wrote()
        }
        PumpHistorySync(historyLog(repo, pumpSid, PumpEvents.BOLUS_TYPE_IDS)) { window -> count(change(records(window, pumpClock(context)))) }.pass(0)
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
                val rows = write(context) { it.settings(details, now()) }.rows
                Timber.i("HarmonicData: pump settings, %d rows", rows)
                wrote()
            },
        )
        val next = capture.pass(System.currentTimeMillis(), last)
        if (next != last) {
            prefs.edit().putLong("settingsCapturedAtMs", next.atMs).putLong("settingsChangeSeq", next.changeSeq ?: -1).apply()
        }
    }

    private fun syncGlucose(context: Context) {
        val prefs = prefs(context)
        if (!prefs.getBoolean(DEXCOM_APART, false)) forgetDexcomReadings(context)
        val markPrefs = markPrefs(context)
        val (readings, nextMark) = Glucose.after(context, markPrefs.getLong(GLUCOSE_MARK, 0))
        if (readings.isNotEmpty()) {
            val given = readings.map { StoreWriter.PhoneReading(wallClock(it.timeMs), it.mgdl, it.timeMs / 1000) }
            if (write(context) { it.glucose(given, zones(context)) }.rows > 0) wrote()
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
        val times = Glucose.feed(context).since(0).map { wallClock(it.timeMs) }
        val forgotten = write(context) { it.forgetGlucose(times) }.rows
        Timber.i("HarmonicData: forgot %d Dexcom readings stored beside the pump's", forgotten)
        if (forgotten > 0) wrote()
        markPrefs(context).edit().remove(GLUCOSE_MARK).apply() // first: were the app to stop between the two, this runs again
        prefs(context).edit().putBoolean(DEXCOM_APART, true).apply()
    }

    /** [items] as the writer reads them, each with when it was, for Day (#181) and to know a bolus the phone sent (#330). */
    private fun records(items: List<HistoryLogItem>, clock: PumpClock): List<Map<String, Any?>> {
        val logs = items.map { it.parse() }
        val moments = PumpEvents.moments(logs, clock, Instant.now())
        return logs.mapNotNull { log -> PumpEvents.record(log, clock)?.let { it + moments[log].orEmpty() } }
    }

    /** The phone's offsets from UTC, each with since when, the last as of now. */
    private fun zones(context: Context) = pumpClock(context).phoneZones(Instant.now())

    internal fun wrote() = written.update { it + 1 }

    private fun wroteCarbs() {
        wrote()
        carbsWritten.update { it + 1 }
    }

    /** A phone time as the store keeps times: the wall clock in [pumpZone]. */
    private fun wallClock(epochMs: Long): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), ZoneId.of(pumpZone())).format(WALL_CLOCK)

    private val WALL_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /** The wall clock in [pumpZone] now. */
    private fun now(): LocalDateTime = LocalDateTime.now(ZoneId.of(pumpZone()))

    /** One write to the store, on the writer. [timed]: its processor time counts as the feed's. */
    private fun <T> write(context: Context, timed: Boolean = true, work: (StoreWriter) -> T): T {
        fun write() = LiveStore.write(context, finishedDays(context)::wrote, work)
        return if (timed) ProcessorTime.feeding(::write) else write()
    }

    @Volatile private var finishedDays: FinishedDays? = null

    /** One for the process: the writer tells it what it changed, and Insights asks it. */
    @Synchronized
    internal fun finishedDays(context: Context): FinishedDays = finishedDays ?: FinishedDays(keptAnswers(context)).also { finishedDays = it }

    /** The last answers, in the app's cache. */
    internal fun keptAnswers(context: Context) = KeptAnswers(File(context.applicationContext.cacheDir, "harmonic-answers"))

    /**
     * The engine's Python, which only hands the store over ([LiveStore]). When it cannot load (its native libraries are missing, as in a JVM
     * test), this throws an ordinary [IllegalStateException], which every caller already logs
     * and survives, so Harmonic runs on without the store instead of crashing.
     */
    @Synchronized
    internal fun python(context: Context): Python {
        // Synchronized: the screens' reads and the writer each reach here on their own threads, and two that both found Python not started both started it (S22).
        if (!Python.isStarted()) {
            try {
                Python.start(AndroidPlatform(context.applicationContext))
            } catch (e: LinkageError) {
                throw IllegalStateException("Harmonic's engine could not load", e)
            }
        }
        return Python.getInstance()
    }

    /** ControlX2's history log is written to the store through the time this record was stored (epoch ms). */
    private const val PUMP_ADDED_THROUGH = "pumpAddedThroughMs"
    private const val DEXCOM_APART = "dexcomApart"
    private const val BOLUSES_REPAIRED = "bolusesRepaired"
    private const val EXTENDED_WHOLE = "extendedBolusesWhole"
    private const val BOLUSES_FILLED = "bolusesFilledWithParts" // "bolusesFilled" was without them (#330)

    /** The engine has been handed what [Glucose.after] gave up to this mark. */
    private const val GLUCOSE_MARK = "glucoseMark"
    private const val PUMP_CLOCK = "pumpClock"

    internal fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE)

    /**
     * [GLUCOSE_MARK] in a file of its own, which stays on the phone as the readings it counts do
     * (docs/adr/adr-187-backup.md): a new phone finds no mark and hands over every reading it holds.
     */
    private fun markPrefs(context: Context) =
        context.applicationContext.getSharedPreferences("harmonic-glucose-mark", Context.MODE_PRIVATE)
}
