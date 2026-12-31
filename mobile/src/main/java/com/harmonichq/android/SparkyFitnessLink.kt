package com.harmonichq.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.Candies
import com.harmonichq.meals.Candy
import com.harmonichq.meals.Diary
import com.harmonichq.meals.DiaryFood
import com.harmonichq.meals.DiaryMeal
import com.harmonichq.meals.DiaryRow
import com.harmonichq.meals.Eaten
import com.harmonichq.meals.Had
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.MealLine
import com.harmonichq.meals.MealRecord
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.SparkyFitness
import com.harmonichq.secrets.SealedFile
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.meals.MealLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.LocalDateTime
import java.time.ZoneId
import javax.crypto.SecretKey

/**
 * His SparkyFitness server's address and API key (#410), encrypted together in a [SealedFile] in the app's no-backup
 * folder, so neither is copied into backups or to a new phone. Neither is logged, and a problem report removes both.
 */
class SparkyFitnessLogin internal constructor(dir: File, key: () -> SecretKey) {
    /** Not a data class: its printed form holds nothing. */
    class Login(val address: String, val key: String) {
        /** The address as shown and as a log might have it. */
        val server get() = address.removePrefix("https://")
    }

    private val sealed = SealedFile(File(dir, FILE), key)

    fun read(): Login? = sealed.read()?.let { bytes ->
        runCatching { JSONObject(bytes.toString(Charsets.UTF_8)).let { Login(it.getString("address"), it.getString("key")) } }.getOrNull()
    }

    fun save(login: Login) = sealed.write(JSONObject().put("address", login.address).put("key", login.key).toString().toByteArray(Charsets.UTF_8))

    fun delete() = sealed.delete()

    companion object {
        const val FILE = "sparky-fitness-login.bin"
        private const val KEY_ALIAS = "harmonic-sparky-fitness-login"

        fun of(context: Context) = SparkyFitnessLogin(context.applicationContext.noBackupFilesDir) { SealedFile.keystoreKey(KEY_ALIAS) }
    }
}

/**
 * SparkyFitness for Harmonic's screens (#410), one per process ([of]). An address and key are tried before they are kept.
 * It estimates and saves meals, keeps his candies and writes what he logs to his diary (#427), and reads a day of the diary and changes
 * what is in it (#431). It knows neither the pump nor a dose. Every call runs on [io]. His candies, what waits for the diary and the record of his meals ([MealRecord]) are files in [dir].
 */
class SparkyFitnessLink internal constructor(
    private val login: SparkyFitnessLogin,
    private val server: (SparkyFitnessLogin.Login) -> SparkyFitness,
    private val io: CoroutineScope,
    /** Runs a block on the main thread. */
    private val main: (() -> Unit) -> Unit,
    dir: File,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : MealLink {
    override var account by mutableStateOf<MealAccount>(MealAccount.NotConnected())
        private set
    override var connecting by mutableStateOf(false)
        private set

    private val list = Candies(File(dir, "candies.json"))
    private val diary = Diary(File(dir, "diary.json")) { login.read()?.let(server) }
    private val record = MealRecord(File(dir, RECORD))
    private var kept by mutableStateOf<List<Candy>>(emptyList())
    override val candies get() = if (account is MealAccount.Connected) kept else emptyList()
    override var waiting by mutableStateOf(Diary.Waiting(0))
        private set
    override var hasLows by mutableStateOf<Boolean?>(null)
        private set
    override var written by mutableStateOf(0)
        private set
    private var sending: Job? = null
    private val oneTry = Any()

    init {
        // Decrypting asks the Keystore, which is not for the main thread.
        io.launch { login.read()?.let { kept -> main { if (!connecting) account = MealAccount.Connected(kept.server) } } }
        change { list.all() }
        send()
    }

    override fun connect(address: String, key: String) {
        if (connecting) return
        val https = SparkyFitness.address(address)
        if (https == null) {
            account = MealAccount.NotConnected(address, "Address must be https")
            return
        }
        connecting = true
        io.launch {
            val tried = SparkyFitnessLogin.Login(https, key.trim())
            val refused = try {
                server(tried).check()
                login.save(tried)
                null
            } catch (e: MealException) {
                e.failure.words
            } catch (e: Exception) {
                // The Keystore or the disk would not take it: nothing is kept, so he connects again.
                MealFailure.Failed.words
            }
            main {
                account = if (refused == null) MealAccount.Connected(tried.server) else MealAccount.NotConnected(address, refused)
                connecting = false
                hasLows = null
                if (refused == null) send()
            }
        }
    }

    override fun disconnect() {
        account = MealAccount.NotConnected()
        ListeningService.stop()
        io.launch { login.delete() }
    }

    override suspend fun estimate(words: String, brand: String?): Meal = asking { it.estimate(words, brand) }

    override suspend fun listed(words: String) = asking { it.listed(words) }

    override suspend fun past(nowMs: Long, kept: List<PastMeal>) = asking { it.past(eaten(nowMs).toLocalDate(), kept) }

    override suspend fun foods(words: String) = asking { it.foods(words) }

    override suspend fun library() = asking { it.library() }

    override suspend fun recipes() = asking { it.recipes() }

    override suspend fun product(digits: String) = asking { it.product(digits) }

    override suspend fun save(meal: Meal, atMs: Long, mealtime: Mealtime) = writing { it.add(meal, eaten(atMs), mealtime) }

    override suspend fun correct(food: DiaryFood) = writing { it.correct(food) }

    override suspend fun move(row: DiaryRow, meal: DiaryMeal, day: LocalDate, mealtime: Mealtime?, to: LocalDate) = writing { it.move(row, meal, day, mealtime, to) }

    override suspend fun time(row: DiaryRow, time: LocalTime) = writing { it.time(row, time) }

    override suspend fun delete(row: DiaryRow) = writing { it.delete(row) }

    override suspend fun delete(food: DiaryFood, of: DiaryRow) = writing { it.delete(food, of) }

    private suspend fun <T> writing(ask: (SparkyFitness) -> T): T = try {
        asking(ask).also { main { written++ } }
    } catch (e: MealException) {
        if (e.failure == MealFailure.NoLows) main { hasLows = false }
        throw e
    }

    override suspend fun saved(meal: Meal, atMs: Long) = asking { it.find(meal, eaten(atMs)) }.also { if (it != null) main { written++ } }

    override fun record(line: MealLine) {
        io.launch { runCatching { record.add(line) }.onFailure { Timber.e(it, "Harmonic: a line about a meal was not kept") } }
    }

    override suspend fun day(day: LocalDate) = asking { it.day(day) }

    override suspend fun days(from: LocalDate, to: LocalDate) = asking { it.days(from, to) }

    override suspend fun search(words: String) = asking { it.search(words) }

    override fun keep(candy: Candy) = change { list.keep(candy) }
    override fun remove(candy: Candy) = change { list.remove(candy.id) }
    override fun makeDefault(candy: Candy) = change { list.makeDefault(candy.id) }

    private fun change(to: () -> List<Candy>) {
        io.launch { runCatching(to).onSuccess { all -> main { kept = all } }.onFailure { Timber.e(it, "Harmonic: the candies were not kept") } }
    }

    override fun lookForLows() {
        io.launch { runCatching { asking { it.lows() } }.onSuccess { lows -> main { hasLows = lows != null } } }
        send()
    }

    /** [had] was logged at [atMs] by the request [id]: his diary gets it now, or once it can be reached. It fails no log. */
    suspend fun ate(id: String, atMs: Long, had: Had) {
        withContext(io.coroutineContext) {
            runCatching { diary.add(Eaten(id, eaten(atMs), had)) }.onFailure { Timber.e(it, "Harmonic: what was logged is not on its way to the diary") }
        }
        send()
    }

    /** Tries what waits now, and again after longer and longer until nothing does. It never waits for a try under way. */
    private fun send() = synchronized(oneTry) {
        sending?.cancel()
        sending = io.launch {
            var wait = FIRST_WAIT_MS
            while (true) {
                val before = diary.waiting().size
                val left = diary.send()
                main { waiting = left; if (left.count < before) written++ }
                if (left.count == 0 || login.read() == null) break
                delay(wait)
                wait = minOf(wait * 2, LONGEST_WAIT_MS)
            }
        }
    }

    private fun eaten(atMs: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(atMs), zone())

    private suspend fun <T> asking(ask: (SparkyFitness) -> T): T = withContext(io.coroutineContext) {
        ask(server(login.read() ?: throw MealException(MealFailure.KeyRefused)))
    }

    companion object {
        internal const val RECORD = "harmonic-meals/runs.jsonl"
        private const val FIRST_WAIT_MS = 60_000L
        private const val LONGEST_WAIT_MS = 3_600_000L

        @Volatile private var one: SparkyFitnessLink? = null

        internal fun useForTesting(link: SparkyFitnessLink?) { one = link }

        fun of(context: Context): SparkyFitnessLink = one ?: synchronized(this) {
            one ?: Handler(Looper.getMainLooper()).let { handler ->
                SparkyFitnessLink(SparkyFitnessLogin.of(context), { SparkyFitness(it.address, it.key) }, CoroutineScope(SupervisorJob() + Dispatchers.IO), { handler.post(it) }, context.applicationContext.filesDir)
            }.also { one = it }
        }
    }
}
