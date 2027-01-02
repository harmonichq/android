package com.harmonichq.android

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.StoreReads
import com.harmonichq.secrets.SealedFile
import com.harmonichq.sync.Pairing
import com.harmonichq.sync.Pass
import com.harmonichq.sync.Query
import com.harmonichq.sync.RecordSync
import com.harmonichq.sync.Records
import com.harmonichq.sync.RecordsServer
import com.harmonichq.sync.SyncException
import com.harmonichq.sync.SyncFailure
import com.harmonichq.ui.meals.BarcodeScanner
import com.harmonichq.ui.meals.Scan
import com.harmonichq.ui.settings.RecordsLink
import com.harmonichq.ui.settings.RecordsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.CancellationException
import javax.crypto.SecretKey

/**
 * Where his records server is and the key that may only write to it (#438), encrypted in a [SealedFile] in the app's no-backup folder, so
 * neither is copied into backups or to a new phone. Neither is logged, and a problem report removes both.
 */
class RecordsPairing internal constructor(dir: File, key: () -> SecretKey) {
    private val sealed = SealedFile(File(dir, FILE), key)

    fun read(): Pairing? = sealed.read()?.let { Pairing.of(it.toString(Charsets.UTF_8)) }

    fun save(pairing: Pairing) = sealed.write(pairing.code.toByteArray(Charsets.UTF_8))

    fun delete() = sealed.delete()

    companion object {
        const val FILE = "records-pairing.bin"
        private const val KEY_ALIAS = "harmonic-records-pairing"

        fun of(context: Context) = RecordsPairing(context.applicationContext.noBackupFilesDir) { SealedFile.keystoreKey(KEY_ALIAS) }
    }
}

/**
 * Sends his records to his own server while it is paired (#438), one per process ([of]). The server is found by the code it shows, and tried
 * before it is kept. [follow] sends what is new after the history was written, and everything once a day; [sync] does when he asks. It only reads the history, on threads of
 * its own, so no write waits for it. It is told nothing by the server but what the server lacks, and it knows neither the pump nor a dose.
 */
class HarmonicRecords internal constructor(
    private val kept: RecordsPairing,
    /** When the server was last up to date, and last given everything. */
    private val marks: SharedPreferences,
    private val scanner: BarcodeScanner,
    private val server: (Pairing) -> RecordsServer,
    private val sync: (RecordsServer) -> RecordSync,
    private val writes: StateFlow<Long>,
    private val io: CoroutineScope,
    /** Runs a block on the main thread. */
    private val main: (() -> Unit) -> Unit,
    private val now: () -> Instant = Instant::now,
    /** Milliseconds, which go on while the phone sleeps. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    /** The least time between two passes. A little under the five minutes between the history's own syncs, so that each is sent. */
    private val every: Duration = Duration.ofMinutes(4),
) : RecordsLink {
    override var state by mutableStateOf(RecordsState())
        private set

    /** Counts up as he connects or disconnects, and what began before is over: nothing more is sent, kept or shown of it. */
    private val changes = MutableStateFlow(0)

    /** Held while the pairing and its [marks] change together. */
    private val pairing = Any()

    init {
        // Decrypting asks the Keystore, which is not for the main thread.
        io.launch { kept.read()?.let { shown(it, 0) { next -> if (!state.connecting) state = next } } }
    }

    override fun scan() {
        if (state.connecting) return
        scanner.scan { scan ->
            when (scan) {
                is Scan.Code -> Pairing.of(scan.digits)?.let(::connect) ?: say("Wrong code")
                Scan.Closed -> Unit
                Scan.NotReady -> say("Scanner not ready")
            }
        }
    }

    private fun say(trouble: String) { state = state.copy(trouble = trouble) }

    private fun connect(new: Pairing) {
        state = state.copy(connecting = true, trouble = null)
        io.launch {
            val trouble = try {
                server(new).check()
                synchronized(pairing) {
                    kept.save(new)
                    // What another server was given says nothing of this one.
                    marks.edit().clear().putLong(PAIRED, now().toEpochMilli()).commit()
                    changes.value++
                }
                null
            } catch (e: SyncException) {
                if (e.failure == SyncFailure.KeyRefused) "Code expired" else words(e.failure, e.words)
            } catch (e: Exception) {
                // The Keystore or the disk would not take it: he scans again.
                "Couldn't connect"
            }
            if (trouble != null) main { state = state.copy(connecting = false, trouble = trouble) }
            else shown(new, changes.value) { state = it }
        }
    }

    override fun sync() {
        if (state.syncing) return
        state = state.copy(syncing = true, trouble = null)
        val change = changes.value
        io.launch {
            val to = kept.read()
            if (to != null) send(to, change, asked = true) { true }
            else main { if (changes.value == change) state = state.copy(syncing = false, trouble = "Couldn't connect") }
        }
    }

    override fun disconnect() {
        changes.value++
        state = RecordsState()
        io.launch {
            synchronized(pairing) {
                kept.delete()
                marks.edit().clear().commit()
                changes.value++
            }
            // A pass that began between the two counts can have shown the server again.
            val gone = changes.value
            main { if (changes.value == gone) state = RecordsState(connecting = state.connecting, trouble = state.trouble.takeIf { state.server == null }) }
        }
    }

    /** Keeps the server up to date for as long as it is called. */
    suspend fun follow() = withContext(Dispatchers.IO) {
        var failed = 0
        while (true) {
            val write = writes.value
            val (change, to) = synchronized(pairing) { changes.value to kept.read() }
            failed = if (to == null || send(to, change, asked = false) { isActive }) 0 else failed + 1
            // With none kept there is nothing to do until he connects; but the Keystore can fail to read what is there, so it is tried again.
            val wait = if (to == null) LONGEST else minOf(every.multipliedBy(1L shl minOf(failed, 5)), LONGEST)
            if (!waited(change, write.takeIf { to != null && failed == 0 }, wait)) failed = 0
        }
    }

    /**
     * Waits until [wait] has passed and something was written after [write], or for a day; with no [write] only until [wait] has passed. False when he
     * connects or disconnects before that. A timer stands still while the phone sleeps, so each write looks at the clock again.
     */
    private suspend fun waited(change: Int, write: Long?, wait: Duration): Boolean {
        val start = clock()
        while (changes.value == change) {
            val past = clock() - start
            val due = if (write == null || writes.value != write) wait.toMillis() else DAY.toMillis()
            if (past >= due) return true
            val seen = writes.value
            withTimeoutOrNull(due - past) { combine(writes, changes) { w, c -> w != seen || c != change }.first { it } }
        }
        return false
    }

    private var syncing: Pair<Pairing, RecordSync>? = null

    /** One pass, for as long as [goOn]; whether the server is up to date after it. */
    @Synchronized
    private fun send(to: Pairing, change: Int, asked: Boolean, goOn: () -> Boolean): Boolean {
        val sync = syncing?.takeIf { it.first == to }?.second ?: sync(server(to)).also { syncing = to to it }
        val start = now()
        val all = Duration.between(Instant.ofEpochMilli(marks.getLong(ALL, 0)), start) >= DAY
        val pass = try {
            sync.pass(all) { changes.value == change && goOn() }
        } catch (e: CancellationException) {
            return true
        } catch (e: Exception) {
            // The phone's own records: its words have neither the address nor the key.
            Timber.e(e, "HarmonicRecords: the records could not be read")
            null
        }
        if (pass !is Pass.Done) Timber.w("HarmonicRecords: not sent: %s", (pass as? Pass.Stopped)?.failure ?: pass)
        else synchronized(pairing) {
            if (changes.value == change) marks.edit().putLong(LAST, start.toEpochMilli()).apply { if (all) putLong(ALL, start.toEpochMilli()) }.commit()
        }
        val stopped = pass as? Pass.Stopped
        val trouble = if (pass == null) "Couldn't read the history" else stopped?.let { words(it.failure, it.words) }
        shown(to, change) { next ->
            // His own may still be waiting for this one to end.
            if (!state.connecting) state = next.copy(trouble = trouble, ended = stopped?.failure == SyncFailure.KeyRefused, syncing = state.syncing && !asked)
        }
        return pass is Pass.Done || pass is Pass.NoHistory
    }

    private fun words(failure: SyncFailure, said: String?) = when (failure) {
        SyncFailure.CantReach -> "Can't reach the server"
        SyncFailure.KeyRefused -> "Not connected. Scan a new code."
        SyncFailure.Refused -> said ?: "Couldn't connect"
        SyncFailure.Failed -> "Couldn't connect"
    }

    /** Gives [tell], on the main thread, the state of a phone paired [to] a server, unless there was a change after [change]. */
    private fun shown(to: Pairing, change: Int, tell: (RecordsState) -> Unit) {
        val last = marks.getLong(LAST, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        val since = last ?: Instant.ofEpochMilli(marks.getLong(PAIRED, 0))
        val next = RecordsState(to.address.removePrefix("https://"), last?.let { LocalDateTime.ofInstant(it, ZoneId.systemDefault()) }, late = Duration.between(since, now()) >= DAY)
        main { if (changes.value == change) tell(next) }
    }

    companion object {
        const val MARKS = "harmonic-records"
        private const val PAIRED = "paired"
        private const val LAST = "last"
        private const val ALL = "all"
        private val LONGEST = Duration.ofHours(1)
        private val DAY = Duration.ofDays(1)

        /** The phone's records, offered to [server]. */
        internal fun sync(app: Context, server: RecordsServer): RecordSync {
            val records = object : Records {
                override fun <T> read(work: (Query) -> T): T = StoreReads.read(app) { rows -> work(Query(rows::rows)) }
            }
            return RecordSync(records, app.filesDir, server)
        }

        @Volatile private var one: HarmonicRecords? = null

        fun of(context: Context): HarmonicRecords = one ?: synchronized(this) {
            one ?: context.applicationContext.let { app ->
                val handler = Handler(Looper.getMainLooper())
                HarmonicRecords(
                    RecordsPairing.of(app), app.getSharedPreferences(MARKS, Context.MODE_PRIVATE), GoogleBarcodeScanner.codes(app),
                    { RecordsServer(it.address, it.key) }, { sync(app, it) }, HarmonicData.writes,
                    CoroutineScope(SupervisorJob() + Dispatchers.IO), { handler.post(it) },
                )
            }.also { one = it }
        }
    }
}
