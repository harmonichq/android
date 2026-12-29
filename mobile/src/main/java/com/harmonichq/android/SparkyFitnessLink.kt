package com.harmonichq.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.SparkyFitness
import com.harmonichq.secrets.SealedFile
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.meals.MealLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant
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
 * It estimates and saves meals and does nothing else: it knows neither the pump nor a dose. Every call runs on [io].
 */
class SparkyFitnessLink internal constructor(
    private val login: SparkyFitnessLogin,
    private val server: (SparkyFitnessLogin.Login) -> SparkyFitness,
    private val io: CoroutineScope,
    /** Runs a block on the main thread. */
    private val main: (() -> Unit) -> Unit,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : MealLink {
    override var account by mutableStateOf<MealAccount>(MealAccount.NotConnected())
        private set
    override var connecting by mutableStateOf(false)
        private set

    init {
        // Decrypting asks the Keystore, which is not for the main thread.
        io.launch { login.read()?.let { kept -> main { if (!connecting) account = MealAccount.Connected(kept.server) } } }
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
            }
        }
    }

    override fun disconnect() {
        account = MealAccount.NotConnected()
        io.launch { login.delete() }
    }

    override suspend fun estimate(words: String): Meal = asking { it.estimate(words) }

    override suspend fun past(nowMs: Long, kept: List<PastMeal>) = asking { it.past(eaten(nowMs).toLocalDate(), kept) }

    override suspend fun foods(words: String) = asking { it.foods(words) }

    override suspend fun recipes() = asking { it.recipes() }

    override suspend fun product(digits: String) = asking { it.product(digits) }

    override suspend fun save(meal: Meal, atMs: Long, mealtime: Mealtime) = asking { it.add(meal, eaten(atMs), mealtime) }

    override suspend fun saved(meal: Meal, atMs: Long): Boolean = asking { it.has(meal, eaten(atMs)) }

    private fun eaten(atMs: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(atMs), zone())

    private suspend fun <T> asking(ask: (SparkyFitness) -> T): T = withContext(io.coroutineContext) {
        ask(server(login.read() ?: throw MealException(MealFailure.KeyRefused)))
    }

    companion object {
        @Volatile private var one: SparkyFitnessLink? = null

        fun of(context: Context): SparkyFitnessLink = one ?: synchronized(this) {
            one ?: Handler(Looper.getMainLooper()).let { handler ->
                SparkyFitnessLink(SparkyFitnessLogin.of(context), { SparkyFitness(it.address, it.key) }, CoroutineScope(SupervisorJob() + Dispatchers.IO), { handler.post(it) })
            }.also { one = it }
        }
    }
}
