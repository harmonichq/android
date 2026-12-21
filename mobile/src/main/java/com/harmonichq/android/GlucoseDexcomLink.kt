package com.harmonichq.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.glucose.FeedState
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.share.ShareServer
import com.harmonichq.ui.dexcom.DexcomAccount
import com.harmonichq.ui.dexcom.DexcomLink
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * Harmonic's Dexcom page over `harmonic-glucose`, one per process ([of]). Signing in and out goes
 * through [Glucose], which keeps the sign-in encrypted and out of backups; this object never holds
 * the password. [account] follows Share's state, Share's own newest reading, read on [io] at start
 * and on each new reading from any source, and the username Share keeps in memory, so it decrypts
 * nothing.
 */
class GlucoseDexcomLink internal constructor(
    private val feed: GlucoseFeed,
    /** Dexcom Share's state. */
    private val state: StateFlow<FeedState>,
    /** The username signed in, or null. */
    private val username: StateFlow<String?>,
    /** Signs in off the main thread and calls back on the main thread when Dexcom has answered. */
    private val signInWith: (username: String, password: String, answered: () -> Unit) -> Unit,
    private val signOutWith: () -> Unit,
    /** Share's own newest reading: a database read. */
    private val shareNewest: () -> GlucoseReading?,
    scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) : DexcomLink {
    private var lastReading: Instant? = null

    override var account by mutableStateOf(read())
        private set
    override var signingIn by mutableStateOf(false)
        private set

    init {
        scope.launch {
            feed.changes.collect {
                lastReading = withContext(io) { shareNewest() }?.let { Instant.ofEpochMilli(it.timeMs) }
                account = read()
            }
        }
        scope.launch { combine(state, username) { _, _ -> }.collect { account = read() } }
    }

    override fun signIn(username: String, password: String) {
        if (signingIn) return
        signingIn = true
        signInWith(username, password) {
            account = read()
            signingIn = false
        }
    }

    override fun signOut() = signOutWith()

    private fun read(): DexcomAccount {
        val username = username.value ?: ""
        return when (state.value) {
            FeedState.SIGNED_OUT -> DexcomAccount.SignedOut()
            FeedState.WRONG_PASSWORD -> DexcomAccount.WrongPassword(username)
            FeedState.ACCOUNT_LOCKED -> DexcomAccount.AccountLocked(username)
            FeedState.SIGN_IN_REFUSED -> DexcomAccount.SignInRefused(username)
            FeedState.WORKING -> DexcomAccount.SignedIn(username, lastReading)
            FeedState.NO_INTERNET, FeedState.DEXCOM_NOT_ANSWERING, FeedState.NO_READINGS ->
                DexcomAccount.SignedIn(username, lastReading, readingsStopped = true)
        }
    }

    companion object {
        @Volatile private var one: GlucoseDexcomLink? = null

        fun of(context: Context): GlucoseDexcomLink = one ?: synchronized(this) {
            one ?: make(context.applicationContext).also { one = it }
        }

        private fun make(app: Context): GlucoseDexcomLink {
            val share = Glucose.share(app)
            val main = Handler(Looper.getMainLooper())
            return GlucoseDexcomLink(
                feed = Glucose.feed(app),
                state = share.state,
                username = share.username,
                // The design offers no choice of server; Share's US server is the one in use.
                signInWith = { username, password, answered -> Glucose.signIn(app, ShareServer.US, username, password) { main.post(answered) } },
                signOutWith = { Glucose.signOut(app) },
                shareNewest = { Glucose.newest(app).share },
                scope = MainScope(),
                io = Dispatchers.IO,
            )
        }
    }
}
