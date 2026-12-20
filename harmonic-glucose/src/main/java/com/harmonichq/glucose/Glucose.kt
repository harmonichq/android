package com.harmonichq.glucose

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.harmonichq.glucose.share.LoginStore
import com.harmonichq.glucose.share.ShareClient
import com.harmonichq.glucose.share.ShareFeed
import com.harmonichq.glucose.share.ShareServer
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The phone's one glucose feed. Call [start] from a running foreground
 * service: the service keeps the process and its network alive while the
 * screen is off, and a wake-up alarm asks Share just after each reading is due.
 */
object Glucose {
    @Volatile private var store: ReadingStore? = null
    @Volatile private var share: ShareFeed? = null

    /** Asks the pump for its current reading; false when no pump is connected. Null when none is registered. */
    @Volatile private var pump: (() -> Boolean)? = null

    /** Runs every ask, sign-in and sign-out, one at a time. Tests run them in place. */
    internal var worker: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "harmonic-glucose") }

    /** Deletes a signed-out sign-in and its readings, apart from [worker] so it never waits behind an ask. */
    internal var forgetter: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "harmonic-glucose-sign-out") }

    /** When the next ask is set for, on the elapsed-time clock, or null when none is. */
    @Volatile private var plannedAt: Long? = null

    /**
     * A test build may point the feed at a fake server. It is read once, when the
     * feed is first made, and is never set in the app Connor uses.
     */
    @Volatile var serverOverrideForTesting: String? = null

    /** The current reading and the ones before it, from the pump and from Share, each kept once. */
    fun feed(context: Context): GlucoseFeed = readings(context)

    /** Dexcom Share's account: its state, username, sign-in and sign-out. */
    fun share(context: Context): ShareFeed =
        share ?: synchronized(this) {
            share ?: context.applicationContext.let { app ->
                ShareFeed(
                    store = readings(app),
                    logins = LoginStore(File(app.noBackupFilesDir, LoginStore.FILE_NAME), LoginStore::keystoreKey),
                    client = ShareClient(serverOverrideForTesting),
                )
            }.also { share = it }
        }

    private fun readings(context: Context): ReadingStore =
        store ?: synchronized(this) {
            store ?: ReadingStore(context.applicationContext).also { store = it }
        }

    /**
     * Tests put in a store and a Share feed that talks to a fake server, and forget any planned ask
     * and any pump, as after the app restarts.
     */
    internal fun useForTesting(share: ShareFeed?, store: ReadingStore?) {
        this.share = share
        this.store = store
        pump = null
        plannedAt = null
    }

    /** Keeps readings the pump sent, its current one or ones from its history. */
    fun fromPump(context: Context, readings: List<GlucoseReading>) {
        if (readings.isEmpty()) return
        readings(context).addAll(readings, ReadingStore.Source.PUMP)
    }

    /**
     * Registers [ask], which asks the pump for its current reading and returns false when no pump
     * is connected; null unregisters it.
     */
    fun usePump(context: Context, ask: (() -> Boolean)?) {
        pump = ask
    }

    /**
     * Starts asking Share for readings, if signed in. Safe to call more than
     * once: when an ask is already planned, it keeps that time.
     */
    fun start(context: Context) = ask(context.applicationContext, keepPlan = true)

    /** Set while a sign-in is queued or running. */
    private val signingIn = AtomicBoolean(false)

    /**
     * Signs in off the main thread, then keeps asking. [done] runs on the worker
     * thread. A sign-in asked for while another is under way is dropped: its
     * password is never sent, and its [done] never runs.
     */
    fun signIn(context: Context, server: ShareServer, username: String, password: String, done: (FeedState) -> Unit = {}) {
        val app = context.applicationContext
        if (!signingIn.compareAndSet(false, true)) return
        worker.execute {
            val feed = share(app)
            try {
                feed.signIn(server, username, password)
                reschedule(app, feed.nextAskMs)
            } catch (e: Exception) {
                Timber.e(e, "Glucose sign-in failed")
                reschedule(app, ShareFeed.SLOWEST_MS)
            } finally {
                signingIn.set(false)
            }
            done(feed.state.value)
        }
    }

    /**
     * Signs out at once, even while an ask is waiting on Dexcom: the feed reads signed out and no
     * more asks are planned before this returns, and that ask's answer is dropped. The sign-in and
     * the readings are deleted on [forgetter], which waits for no ask.
     */
    fun signOut(context: Context) {
        val app = context.applicationContext
        val feed = share(app)
        val signedOut = feed.markSignedOut()
        reschedule(app, null)
        forgetter.execute { feed.forget(signedOut) }
    }

    internal fun pollNow(app: Context) = ask(app, keepPlan = false)

    private fun ask(app: Context, keepPlan: Boolean) {
        val wakeLock = app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "harmonic:glucose")
            .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
        worker.execute {
            try {
                val planned = plannedAt
                if (keepPlan && planned != null && planned > SystemClock.elapsedRealtime()) {
                    setAlarm(app, planned)
                } else {
                    val feed = share(app)
                    val next = feed.poll()
                    // Never the reading itself: only the state and how old the newest one is.
                    val age = feed.newestAgeMs()?.let { "${it / 60_000} min old" } ?: "none"
                    Timber.i("Glucose ask: %s, newest reading %s", feed.state.value, age)
                    reschedule(app, next)
                }
            } catch (e: Exception) {
                // Anything a poll did not expect, such as a failed write: try again later.
                // A refusal is already kept by the feed, so this never retries a password.
                Timber.e(e, "Glucose poll failed")
                reschedule(app, ShareFeed.SLOWEST_MS)
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
            }
        }
    }

    /** Whether exact wake-up alarms are allowed; without them Android may delay asks by many minutes. */
    fun exactAlarmsAllowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** Sets the next ask [delayMs] from now, or cancels it when null. */
    private fun reschedule(app: Context, delayMs: Long?) {
        if (delayMs == null) {
            plannedAt = null
            app.getSystemService(AlarmManager::class.java).cancel(pending(app))
            return
        }
        setAlarm(app, SystemClock.elapsedRealtime() + delayMs)
        val late = if (exactAlarmsAllowed(app)) "" else "; exact alarms not allowed, so Android may run it late"
        Timber.i("Next glucose ask in %d s, state %s%s", delayMs / 1000, share(app).state.value, late)
    }

    private fun setAlarm(app: Context, at: Long) {
        plannedAt = at
        val alarms = app.getSystemService(AlarmManager::class.java)
        if (exactAlarmsAllowed(app)) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(app))
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(app))
        }
    }

    private fun pending(app: Context): PendingIntent = PendingIntent.getBroadcast(
        app, 0, Intent(app, PollReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Outlasts the longest ask: every request in it timing out, plus a minute to spare. */
    internal const val WAKE_LOCK_TIMEOUT_MS =
        ShareFeed.MAX_REQUESTS_PER_POLL * (ShareClient.CONNECT_TIMEOUT_MS + ShareClient.READ_TIMEOUT_MS) + 60_000L
}

/** The wake-up alarm: asks Share now. */
class PollReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Timber.i("Glucose: wake-up alarm fired")
        Glucose.pollNow(context.applicationContext)
    }
}
