package com.harmonichq.glucose.share

import com.harmonichq.glucose.FeedState
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.ReadingStore
import com.harmonichq.glucose.ReadingStore.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Glucose from Dexcom Share, written into the phone's one store of readings,
 * and the Share account's state. [signIn] and [poll] make network requests, so
 * call them off the main thread; the caller runs [poll] again after the delay
 * it returns. [signOut] never waits behind a request: an ask under way when it
 * comes writes nothing. Share deletes only its own readings, never the pump's.
 */
class ShareFeed internal constructor(
    private val store: ReadingStore,
    private val logins: LoginStore,
    private val client: ShareClient,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val stateFlow: MutableStateFlow<FeedState>

    /** Whether Share's readings are coming in, and if not, why. */
    val state: StateFlow<FeedState>

    private val usernameFlow: MutableStateFlow<String?>

    /** The username signed in, or null. Kept here, so showing it never decrypts the stored sign-in. */
    val username: StateFlow<String?>

    /** Failed polls in a row, for backing off. */
    private var failures = 0

    /**
     * Dexcom's refusal of the sign-in, kept here as well as in the stored
     * sign-in, so the feed stops even when saving the refusal fails.
     */
    @Volatile private var refusal: Refusal?

    /**
     * Held by every write, briefly and never across a request, so a sign-out
     * can't be undone by an ask still under way.
     */
    private val writes = Any()

    /** Moves on at each sign-in and sign-out; an ask begun before it moved writes nothing. Guarded by [writes]. */
    private var epoch = 0L

    /** The ask was overtaken by a sign-in or sign-out, and its answer is dropped. */
    private class Overtaken : Exception()

    init {
        val login = logins.load()
        refusal = login?.refused
        stateFlow = MutableStateFlow(if (login == null) FeedState.SIGNED_OUT else login.refused?.state ?: FeedState.WORKING)
        state = stateFlow
        usernameFlow = MutableStateFlow(login?.username)
        username = usernameFlow
    }

    /** Dexcom's clock minus the phone's, from the last read; null until one is measured. */
    @Volatile private var clockOffsetMs: Long? = null

    /** What the last [poll] returned: how long to wait, or null to stop. */
    @Volatile var nextAskMs: Long? = null
        private set

    /** Entries Share sent that were not a usable reading, skipped since the app started. */
    @Volatile var skippedReadings: Int = 0
        private set

    /** How old the newest reading held is, by this feed's clock, or null with none. */
    fun newestAgeMs(): Long? = store.latest()?.let { clock() - it.timeMs }

    /** When this phone received its first reading, or null. */
    fun firstArrivedMs(): Long? = store.firstArrivedMs()

    /**
     * Signs in and reads what Share holds since the newest reading kept, from
     * either source, up to a day; the whole day when none is kept. A different
     * account's readings are cleared first, and the pump's are kept, so Share
     * then fills only what is newer than the pump's newest. Returns the new state.
     */
    @Synchronized
    fun signIn(server: ShareServer, username: String, password: String): FeedState {
        synchronized(writes) {
            epoch++
            val previous = logins.load()
            if (previous == null || previous.username != username || previous.server != server) {
                store.clear(Source.SHARE)
            }
            logins.save(Login(server, username, password))
            usernameFlow.value = username
            refusal = null
            failures = 0
        }
        poll()
        return stateFlow.value
    }

    /** Forgets the sign-in and Share's readings, at once, even while an ask is under way. */
    fun signOut() = forget(markSignedOut())

    /**
     * The first half of [signOut], which touches no file: from now the feed is
     * signed out and an ask under way writes nothing. Returns the mark [forget] takes.
     */
    internal fun markSignedOut(): Long = synchronized(writes) {
        epoch++
        refusal = null
        failures = 0
        usernameFlow.value = null
        stateFlow.value = FeedState.SIGNED_OUT
        epoch
    }

    /** Deletes the sign-in and Share's readings, unless a sign-in has come since [markSignedOut]. */
    internal fun forget(signedOut: Long) = synchronized(writes) {
        if (epoch != signedOut) return@synchronized
        logins.clear()
        store.clear(Source.SHARE)
    }

    /**
     * Asks Share for readings since the newest one held, up to a day. Returns
     * how long to wait before asking again, or null when nothing more should
     * be asked until the next sign-in.
     */
    @Synchronized
    fun poll(): Long? {
        val asked = synchronized(writes) { epoch }
        return try {
            askShare(asked)
        } catch (e: Overtaken) {
            null
        }.also { nextAskMs = it }
    }

    /** Runs [block] under [writes], unless a sign-in or sign-out has come since the ask began. */
    private inline fun <T> write(asked: Long, block: () -> T): T = synchronized(writes) {
        if (epoch != asked) throw Overtaken()
        block()
    }

    private fun askShare(asked: Long): Long? {
        refusal?.let { return stop(asked, it.state) }
        var login = logins.load() ?: return stop(asked, FeedState.SIGNED_OUT)
        login.refused?.let { why -> write(asked) { refusal = why }; return stop(asked, why.state) }
        return try {
            if (login.sessionId == null) login = openSession(asked, login)
            val fetched = try {
                fetch(login)
            } catch (e: ShareError.SessionExpired) {
                login = openSession(asked, login.copy(sessionId = null))
                fetch(login)
            }
            write(asked) {
                store.addAll(fetched, Source.SHARE)
                failures = 0
                val latest = store.latest()
                stateFlow.value = if (latest == null || clock() - latest.timeMs > NO_READINGS_AFTER_MS) {
                    FeedState.NO_READINGS
                } else {
                    FeedState.WORKING
                }
                nextAsk(latest?.timeMs, clock())
            }
        } catch (e: ShareError.WrongPassword) {
            refuse(asked, login, Refusal.WRONG_PASSWORD)
        } catch (e: ShareError.AccountLocked) {
            refuse(asked, login, Refusal.ACCOUNT_LOCKED)
        } catch (e: ShareError.SignInRefused) {
            refuse(asked, login, Refusal.SIGN_IN_REFUSED)
        } catch (e: ShareError.NoInternet) {
            fail(asked, FeedState.NO_INTERNET)
        } catch (e: ShareError) {
            fail(asked, FeedState.DEXCOM_NOT_ANSWERING)
        }
    }

    /**
     * Stops asking until the next sign-in. If the refusal cannot be saved, the
     * sign-in is deleted instead, so no later start can try the password again.
     */
    private fun refuse(asked: Long, login: Login, why: Refusal): Long? = write(asked) {
        refusal = why
        try {
            logins.save(login.copy(sessionId = null, refused = why))
        } catch (e: Exception) {
            logins.clear()
            usernameFlow.value = null
        }
        stateFlow.value = why.state
        null
    }

    /** Opens a session, finding the account id first when it is not yet known. */
    private fun openSession(asked: Long, login: Login): Login {
        val found = if (login.accountId != null) login else {
            // Saved before the next request, so a retry sends the password once, not twice.
            login.copy(accountId = client.accountId(login.server, login.username, login.password))
                .also { write(asked) { logins.save(it) } }
        }
        val session = client.sessionId(found.server, found.accountId!!, found.password)
        return found.copy(sessionId = session).also { write(asked) { logins.save(it) } }
    }

    /**
     * Asks for everything since the newest reading held. Share counts back
     * from its own clock, so a phone clock running slow is made up for with
     * the difference measured at the last read, or a fixed margin before one.
     */
    private fun fetch(login: Login): List<GlucoseReading> {
        val now = clock()
        val newest = store.latest()
        val slowBy = clockOffsetMs?.coerceAtLeast(0) ?: UNKNOWN_CLOCK_MARGIN_MS
        val minutes = if (newest == null) MAX_MINUTES
        else (((now + slowBy - newest.timeMs) / 60_000) + MARGIN_MINUTES).toInt().coerceIn(MIN_MINUTES, MAX_MINUTES)
        val maxCount = (minutes / 5 + 2).coerceAtMost(MAX_COUNT)
        val read = client.readings(login.server, login.sessionId!!, minutes, maxCount, now)
        read.serverTimeMs?.let { clockOffsetMs = it - now }
        skippedReadings += read.skipped
        return read.readings
    }

    private fun fail(asked: Long, state: FeedState): Long = write(asked) {
        stateFlow.value = state
        failures++
        BACKOFF_MS[(failures - 1).coerceAtMost(BACKOFF_MS.lastIndex)]
    }

    private fun stop(asked: Long, state: FeedState): Long? = write(asked) {
        stateFlow.value = state
        null
    }

    companion object {
        /**
         * How long to wait at [now] when the newest reading is from [newestMs]: just after the next
         * reading is due; when it is late, more and more slowly, up to every [SLOWEST_MS]. The
         * pump is asked on this schedule too (ADR 124).
         */
        internal fun nextAsk(newestMs: Long?, now: Long): Long {
            if (newestMs == null) return SLOWEST_MS
            val due = dueAt(newestMs)
            if (now < due) return (due - now).coerceAtLeast(MIN_WAIT_MS)
            val late = now - due
            return when {
                late < FIRST_LATE_STEP_MS -> 30_000L
                late < 10 * 60_000 -> 60_000L
                late < 30 * 60_000 -> 2 * 60_000L
                else -> SLOWEST_MS
            }
        }

        /** When the reading after the newest, from [newestMs], is due: the sensor's interval and Share's delay after it. */
        internal fun dueAt(newestMs: Long) = newestMs + READING_INTERVAL_MS + SHARE_DELAY_MS

        /** How late a reading is when [nextAsk] first slows down; the pump's reading this late is when the sensor, or Share, is asked (ADR 124). */
        const val FIRST_LATE_STEP_MS = 2 * 60_000L

        const val READING_INTERVAL_MS = 5 * 60_000L
        /** How long after its time a reading usually shows up in Share. */
        const val SHARE_DELAY_MS = 20_000L
        const val MIN_WAIT_MS = 5_000L
        const val SLOWEST_MS = 5 * 60_000L
        val BACKOFF_MS = listOf(30_000L, 60_000L, 2 * 60_000L, 5 * 60_000L)
        /** With no reading for this long, Share is off or the sensor is not sending. */
        const val NO_READINGS_AFTER_MS = 15 * 60_000L

        /** Share keeps a day. */
        const val MAX_MINUTES = 1440
        const val MAX_COUNT = 288
        const val MIN_MINUTES = 10
        const val MARGIN_MINUTES = 5L
        /** How far the phone's clock might run slow, before Dexcom's clock has been read. */
        const val UNKNOWN_CLOCK_MARGIN_MS = 15 * 60_000L

        /**
         * The most requests one [poll] makes: find the account, open a session,
         * read, then on an expired session open another and read again.
         */
        const val MAX_REQUESTS_PER_POLL = 5
    }
}
