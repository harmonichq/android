package com.harmonichq.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.Claude
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Listed
import com.harmonichq.meals.Looked
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Recipes
import com.harmonichq.meals.Sorted
import com.harmonichq.secrets.SealedFile
import com.harmonichq.ui.meals.ClaudeAccount
import com.harmonichq.ui.meals.ClaudeLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import javax.crypto.SecretKey

/**
 * His Claude API key (#419), encrypted in a [SealedFile] in the app's no-backup folder, so it is not copied into backups or to a new
 * phone. It is not logged, and a problem report removes it.
 */
class ClaudeKey internal constructor(dir: File, key: () -> SecretKey) {
    private val sealed = SealedFile(File(dir, FILE), key)

    fun read(): String? = sealed.read()?.toString(Charsets.UTF_8)

    fun save(key: String) = sealed.write(key.toByteArray(Charsets.UTF_8))

    fun delete() = sealed.delete()

    companion object {
        const val FILE = "claude-key.bin"
        private const val KEY_ALIAS = "harmonic-claude-key"

        fun of(context: Context) = ClaudeKey(context.applicationContext.noBackupFilesDir) { SealedFile.keystoreKey(KEY_ALIAS) }
    }
}

/**
 * Claude for Harmonic's screens (#419), one per process ([of]). A key is tried before it is kept. It says which part of his words is a past
 * meal, a recipe or a saved food, and looks up a dish of a restaurant he names (#456). It does nothing else: it knows neither the pump nor a dose. Every call runs on [io].
 */
class HarmonicClaude internal constructor(
    private val kept: ClaudeKey,
    private val claude: (String) -> Claude,
    private val io: CoroutineScope,
    /** Runs a block on the main thread. */
    private val main: (() -> Unit) -> Unit,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : ClaudeLink {
    override var account by mutableStateOf<ClaudeAccount>(ClaudeAccount.NotConnected())
        private set
    override var connecting by mutableStateOf(false)
        private set

    init {
        // Decrypting asks the Keystore, which is not for the main thread.
        io.launch { if (kept.read() != null) main { if (!connecting) account = ClaudeAccount.Connected } }
    }

    override fun connect(key: String) {
        if (connecting) return
        connecting = true
        io.launch {
            val refused = try {
                claude(key.trim()).check()
                kept.save(key.trim())
                null
            } catch (e: MealException) {
                e.failure.words
            } catch (e: Exception) {
                // The Keystore or the disk would not take it: nothing is kept, so he connects again.
                MealFailure.CantReachClaude.words
            }
            main {
                account = if (refused == null) ClaudeAccount.Connected else ClaudeAccount.NotConnected(refused)
                connecting = false
            }
        }
    }

    override fun disconnect() {
        account = ClaudeAccount.NotConnected()
        io.launch { kept.delete() }
    }

    override suspend fun sort(words: String, meals: List<PastMeal>, recipes: Recipes, saved: List<Ingredient>, brands: List<String>, nowMs: Long): Sorted = withContext(io.coroutineContext) {
        claude(kept.read() ?: throw MealException(MealFailure.ClaudeRefusedKey)).sort(words, meals, recipes, saved, Instant.ofEpochMilli(nowMs).atZone(zone()), brands)
    }

    override suspend fun look(words: String, name: String, brand: String, listed: List<Listed>): Looked = withContext(io.coroutineContext) {
        claude(kept.read() ?: throw MealException(MealFailure.ClaudeRefusedKey)).look(words, name, brand, listed)
    }

    companion object {
        @Volatile private var one: HarmonicClaude? = null

        fun of(context: Context): HarmonicClaude = one ?: synchronized(this) {
            one ?: Handler(Looper.getMainLooper()).let { handler ->
                HarmonicClaude(ClaudeKey.of(context), { Claude(it) }, CoroutineScope(SupervisorJob() + Dispatchers.IO), { handler.post(it) })
            }.also { one = it }
        }
    }
}
