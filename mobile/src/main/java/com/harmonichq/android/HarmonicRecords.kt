package com.harmonichq.android

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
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
) : RecordsLink {
    override var state by mutableStateOf(RecordsState())
        private set

    /** Counts up as he connects or disconnects: [follow] looks again at once. */
    private val changes = MutableStateFlow(0)

    init {
        // Decrypting asks the Keystore, which is not for the main thread.
        io.launch { kept.read()?.let { pairing -> shown(pairing) { main { if (!state.connecting && state.server == null) state = it } } } }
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

    private fun connect(pairing: Pairing) {
        state = state.copy(connecting = true, trouble = null)
        io.launch {
            val trouble = try {
                server(pairing).check()
                // What another server was given says nothing of this one.
                marks.edit().clear().putLong(PAIRED, now().toEpochMilli()).commit()
                kept.save(pairing)
                null
            } catch (e: SyncException) {
                if (e.failure == SyncFailure.KeyRefused) "Code expired" else words(e.failure, e.words)
            } catch (e: Exception) {
                // The Keystore or the disk would not take it: he scans again.
                "Couldn't connect"
            }
            if (trouble != null) main { state = state.copy(connecting = false, trouble = trouble) }
            else {
                shown(pairing) { main { state = it } }
                changes.value++
            }
        }
    }

    override fun sync() {
        if (state.syncing) return
        state = state.copy(syncing = true, trouble = null)
        val change = changes.value
        io.launch { kept.read()?.let { send(it, change) } }
    }

    override fun disconnect() {
        state = RecordsState()
        io.launch {
            kept.delete()
            marks.edit().clear().commit()
            changes.value++
        }
    }

    /** Keeps the server up to date for as long as it is called. */
    suspend fun follow() = withContext(io.coroutineContext) {
        var failed = 0
        while (true) {
            val (change, write) = changes.value to writes.value
            val pairing = kept.read()
            if (pairing == null) {
                changes.first { it != change }
                continue
            }
            failed = if (send(pairing, change)) 0 else failed + 1
            val wait = if (failed == 0) EVERY else minOf(EVERY.multipliedBy(1L shl minOf(failed, 5)), LONGEST)
            val again = withTimeoutOrNull(wait.toMillis()) { changes.first { it != change } } != null
            if (again) failed = 0
            else if (failed == 0) waitFor(change, write)
        }
    }

    /** Until something is written or he connects anew. */
    private suspend fun waitFor(change: Int, write: Long) {
        while (writes.value == write && changes.value == change) delay(1_000)
    }

    private var syncing: Pair<Pairing, RecordSync>? = null

    /** One pass; whether the server is up to date after it. */
    @Synchronized
    private fun send(pairing: Pairing, change: Int): Boolean {
        val sync = syncing?.takeIf { it.first == pairing }?.second ?: sync(server(pairing)).also { syncing = pairing to it }
        val start = now()
        val all = Duration.between(Instant.ofEpochMilli(marks.getLong(ALL, 0)), start) >= DAY
        val pass = try {
            sync.pass(all)
        } catch (e: Exception) {
            // The phone's own records: its words have neither the address nor the key.
            Timber.e(e, "HarmonicRecords: the records could not be read")
            null
        }
        if (changes.value != change) return true // He disconnected or scanned another meanwhile: this says nothing of what is there now.
        if (pass is Pass.Done) marks.edit().putLong(LAST, start.toEpochMilli()).apply { if (all) putLong(ALL, start.toEpochMilli()) }.commit()
        else Timber.w("HarmonicRecords: not sent: %s", (pass as? Pass.Stopped)?.failure ?: pass)
        val stopped = pass as? Pass.Stopped
        shown(pairing) { next ->
            main {
                if (changes.value == change && !state.connecting) state = next.copy(trouble = stopped?.let { words(it.failure, it.words) }, ended = stopped?.failure == SyncFailure.KeyRefused)
            }
        }
        return pass is Pass.Done || pass is Pass.NoHistory
    }

    private fun words(failure: SyncFailure, said: String?) = when (failure) {
        SyncFailure.CantReach -> "Can't reach the server"
        SyncFailure.KeyRefused -> "Not connected. Scan a new code."
        SyncFailure.Refused -> said ?: "Couldn't connect"
        SyncFailure.Failed -> "Couldn't connect"
    }

    private fun shown(pairing: Pairing, tell: (RecordsState) -> Unit) {
        val last = marks.getLong(LAST, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        val since = last ?: Instant.ofEpochMilli(marks.getLong(PAIRED, 0))
        tell(RecordsState(pairing.address.removePrefix("https://"), last?.let { LocalDateTime.ofInstant(it, ZoneId.systemDefault()) }, late = Duration.between(since, now()) >= DAY))
    }

    companion object {
        const val MARKS = "harmonic-records"
        private const val PAIRED = "paired"
        private const val LAST = "last"
        private const val ALL = "all"
        private val EVERY = Duration.ofMinutes(5)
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
