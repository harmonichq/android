package com.harmonichq.glucose

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.harmonichq.g7.G7Keys
import com.harmonichq.g7.keks.util.Log
import com.harmonichq.glucose.sensor.BlessedSensorRadio
import com.harmonichq.glucose.sensor.SensorDirect
import com.harmonichq.glucose.sensor.SensorStore
import com.harmonichq.glucose.share.LoginStore
import com.harmonichq.glucose.share.ShareClient
import com.harmonichq.glucose.share.ShareFeed
import com.harmonichq.glucose.share.ShareServer
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.BiConsumer

/**
 * The phone's one glucose feed. Call [start] from a running foreground
 * service: the service keeps the process and its network alive while the
 * screen is off, and a wake-up alarm asks just after each reading is due.
 *
 * With a pump registered ([usePump]) the pump is asked first, and Share only
 * once the pump's reading is [ShareFeed.FIRST_LATE_STEP_MS] late, or at once when
 * no pump is connected (ADR 124). With none, only Share is asked, as before.
 */
object Glucose {
    @Volatile private var store: ReadingStore? = null
    @Volatile private var share: ShareFeed? = null
    @Volatile private var sensor: SensorDirect? = null

    /** Asks the pump for its current reading; false when no pump is connected. Null when none is registered. */
    @Volatile private var pump: (() -> Boolean)? = null

    /** What the pump's last ask answered: false when no pump was connected. */
    @Volatile private var pumpConnected = true

    /** The pump is not asked again before [until], on the elapsed-time clock, while the newest reading is from [newestMs]. */
    private class PumpWait(val until: Long, val newestMs: Long?)

    @Volatile private var pumpWait: PumpWait? = null

    /** With a pump registered, Share is not asked again before this, on the elapsed-time clock; null when it may be. */
    @Volatile private var shareNotBefore: Long? = null

    /** Runs every ask, sign-in and sign-out, one at a time. Tests run them in place. */
    internal var worker: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "harmonic-glucose") }

    /** Deletes a signed-out sign-in and its readings, apart from [worker] so it never waits behind an ask. */
    internal var forgetter: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "harmonic-glucose-sign-out") }

    /** The phone's clock, which readings are timed by. */
    private var clock: () -> Long = System::currentTimeMillis

    /** When the next ask is set for, on the elapsed-time clock, or null when none is. */
    @Volatile private var plannedAt: Long? = null

    /**
     * A test build may point the feed at a fake server. It is read once, when the
     * feed is first made, and is never set in the app Connor uses.
     */
    @Volatile var serverOverrideForTesting: String? = null

    /** The current reading and the ones before it, from the pump, the paired sensor and Share, each kept once. */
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

    /**
     * The phone's own link to a G7: pairing it, reading it when asked, forgetting it, and its state.
     * Off in a build made without the G7 keys.
     */
    fun sensor(context: Context): SensorDirect =
        sensor ?: synchronized(this) {
            sensor ?: context.applicationContext.let { app ->
                useTimberForG7Log()
                SensorDirect(
                    keys = G7Keys.bundled(),
                    store = SensorStore(File(app.noBackupFilesDir, SensorStore.FILE_NAME), SensorStore::keystoreKey),
                    radio = BlessedSensorRadio(app),
                    wakeLock = app.getSystemService(PowerManager::class.java)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "harmonic:g7"),
                    keep = { fromSensor(app, it) },
                    readingsSince = feed(app)::since,
                )
            }.also { sensor = it }
        }

    /** Sends harmonic-g7's log lines to Timber, under their own tag. They name steps and failure kinds, never a key or the code. */
    internal fun useTimberForG7Log() {
        Log.sink = BiConsumer { tag, message -> Timber.tag(tag).d("%s", message) }
    }

    private fun readings(context: Context): ReadingStore =
        store ?: synchronized(this) {
            store ?: ReadingStore(context.applicationContext).also { store = it }
        }

    /**
     * Tests put in a store and a Share feed that talks to a fake server, and forget any planned ask,
     * any pump and the sensor link, as after the app restarts.
     */
    internal fun useForTesting(share: ShareFeed?, store: ReadingStore?, clock: () -> Long = System::currentTimeMillis) {
        this.share = share
        this.store = store
        this.clock = clock
        sensor = null
        pump = null
        pumpWait = null
        shareNotBefore = null
        plannedAt = null
    }

    /**
     * Keeps readings the pump sent, its current one or ones from its history. A new newest reading
     * moves the next ask to just after the one after it is due. Never throws: it runs inside the
     * pump's message handling and its history fetch.
     */
    fun fromPump(context: Context, readings: List<GlucoseReading>) = keep(context, readings, ReadingStore.Source.PUMP)

    /** Keeps readings the paired sensor sent, as [fromPump] keeps the pump's. */
    internal fun fromSensor(context: Context, readings: List<GlucoseReading>) = keep(context, readings, ReadingStore.Source.SENSOR)

    private fun keep(context: Context, readings: List<GlucoseReading>, source: ReadingStore.Source) {
        if (readings.isEmpty()) return
        try {
            val app = context.applicationContext
            val store = readings(app)
            val before = store.latest()
            store.addAll(readings, source)
            if (pump != null && store.latest() != before) worker.execute { if (pump != null) reschedule(app, pumpFirstPlan(app)) }
        } catch (e: Exception) {
            // A failed write to the phone's store. Never the readings themselves: only how many.
            Timber.e("Glucose: the %s's readings were not kept (%d, %s)", source.name.lowercase(), readings.size, e.javaClass.simpleName)
        }
    }

    /**
     * Registers [ask], which asks the pump for its current reading and returns false when no pump
     * is connected; null unregisters it. With no reading kept, the pump is asked at once; otherwise
     * a planned ask keeps its time.
     */
    fun usePump(context: Context, ask: (() -> Boolean)?) {
        pump = ask
        pumpConnected = true
        pumpWait = null
        if (ask != null) {
            val app = context.applicationContext
            ask(app, keepPlan = readings(app).latest() != null)
        }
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
                if (pump == null) {
                    reschedule(app, feed.nextAskMs)
                } else {
                    shareNotBefore = feed.nextAskMs?.let { SystemClock.elapsedRealtime() + it }
                    reschedule(app, pumpFirstPlan(app))
                }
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
     * Signs out at once, even while an ask is waiting on Dexcom: Share reads signed out and, with no
     * pump registered, no more asks are planned before this returns; that ask's answer is dropped.
     * The sign-in and Share's readings are deleted on [forgetter], which waits for no ask. With a
     * pump registered, its asks keep their plan.
     */
    fun signOut(context: Context) {
        val app = context.applicationContext
        val feed = share(app)
        val signedOut = feed.markSignedOut()
        if (pump == null) reschedule(app, null)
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
                val pump = pump
                if (keepPlan && planned != null && planned > SystemClock.elapsedRealtime()) {
                    setAlarm(app, planned)
                } else if (pump != null) {
                    reschedule(app, askPumpFirst(app, pump))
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

    /**
     * One ask with a pump registered: the pump once its reading is due, then on Share's late schedule
     * ([ShareFeed.nextAsk]); Share once [shareWanted], then on its own schedule and backoff. Returns
     * how long until the next ask.
     */
    private fun askPumpFirst(app: Context, pump: () -> Boolean): Long {
        val store = readings(app)
        val share = share(app)
        val at = SystemClock.elapsedRealtime()
        val newest = store.latest()
        val wait = pumpWait
        if (isDue(newest) && (wait == null || wait.newestMs != newest?.timeMs || at >= wait.until)) {
            pumpConnected = pump()
            pumpWait = PumpWait(at + ShareFeed.nextAsk(newest?.timeMs, clock()), newest?.timeMs)
            if (pumpConnected) holdForPumpReply(app)
            Timber.i("Glucose: asked the pump, %s", if (pumpConnected) "connected" else "not connected")
        }
        val shareAt = shareNotBefore
        if (!share.state.value.stopped && shareWanted(store.latest()) && (shareAt == null || at >= shareAt)) {
            shareNotBefore = share.poll()?.let { at + it }
            // Never the reading itself: only the state and how old the newest one is.
            val age = share.newestAgeMs()?.let { "${it / 60_000} min old" } ?: "none"
            Timber.i("Glucose ask: %s, newest reading %s", share.state.value, age)
        }
        return pumpFirstPlan(app)
    }

    /** How long until the next ask with a pump registered: the pump's or Share's, whichever is first. */
    private fun pumpFirstPlan(app: Context): Long {
        val at = SystemClock.elapsedRealtime()
        val now = clock()
        val newest = readings(app).latest()
        var next = pumpWait?.takeIf { it.until > at && it.newestMs == newest?.timeMs }?.until
            ?: (at + ShareFeed.nextAsk(newest?.timeMs, now))
        if (!share(app).state.value.stopped) {
            val lateAt = newest?.takeIf { pumpConnected }?.let { at + ShareFeed.dueAt(it.timeMs) + ShareFeed.FIRST_LATE_STEP_MS - now }
            next = minOf(next, maxOf(shareNotBefore ?: at, lateAt ?: at))
        }
        return (next - at).coerceAtLeast(ShareFeed.MIN_WAIT_MS)
    }

    private fun isDue(newest: GlucoseReading?) = newest == null || clock() >= ShareFeed.dueAt(newest.timeMs)

    /**
     * Share is asked once the pump's reading is late by the first step of Share's late schedule, or at
     * once with no pump connected or no reading kept.
     */
    private fun shareWanted(newest: GlucoseReading?) =
        newest == null || !pumpConnected || clock() >= ShareFeed.dueAt(newest.timeMs) + ShareFeed.FIRST_LATE_STEP_MS

    /** Keeps the phone awake a little, so the pump's answer arrives and is kept. */
    private fun holdForPumpReply(app: Context) =
        app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "harmonic:glucose-pump")
            .acquire(PUMP_REPLY_WAKE_LOCK_MS)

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

    /** How long the phone stays awake after asking the pump, for its answer. */
    internal const val PUMP_REPLY_WAKE_LOCK_MS = 10_000L

    /** Outlasts the longest ask: every request in it timing out, plus a minute to spare. */
    internal const val WAKE_LOCK_TIMEOUT_MS =
        ShareFeed.MAX_REQUESTS_PER_POLL * (ShareClient.CONNECT_TIMEOUT_MS + ShareClient.READ_TIMEOUT_MS) + 60_000L
}

/** The wake-up alarm: asks now. */
class PollReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Timber.i("Glucose: wake-up alarm fired")
        Glucose.pollNow(context.applicationContext)
    }
}
