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
import com.harmonichq.glucose.sensor.ExactSensorAlarm
import com.harmonichq.glucose.sensor.SensorDirect
import com.harmonichq.glucose.sensor.SensorState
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
 * With a pump registered ([usePump]) the pump is asked first. Once the pump's reading is
 * [ShareFeed.FIRST_LATE_STEP_MS] late, or just before each of the sensor's readings when no pump
 * is connected, the paired sensor is asked; Share is asked then only while no sensor can be asked
 * or the sensor's last read missed (ADR 124). With none, only Share is asked, as before.
 */
object Glucose {
    @Volatile private var store: ReadingStore? = null
    @Volatile private var share: ShareFeed? = null
    @Volatile private var sensor: SensorDirect? = null

    /** Asks the pump for its current reading; false when no pump is connected. Null when none is registered. */
    @Volatile private var pump: (() -> Boolean)? = null

    /** The lock held while the pump's answer is awaited; null before the first ask and once a new reading came. */
    @Volatile private var pumpHold: PowerManager.WakeLock? = null

    /** What the pump's last ask answered, or true once a pump reading is kept: false when no pump was connected. */
    @Volatile private var pumpConnected = true

    /** The pump is not asked again before [until], on the elapsed-time clock, while the newest reading is from [newestMs]. */
    private class PumpWait(val until: Long, val newestMs: Long?)

    @Volatile private var pumpWait: PumpWait? = null

    /** With a pump registered, Share is not asked again before this, on the elapsed-time clock; null when it may be. */
    @Volatile private var shareNotBefore: Long? = null

    /** Where an ask gets the sensor link: [sensor] in the app, a test's own after [useForTesting]; null for none. */
    @Volatile private var sensorLink: ((Context) -> SensorDirect)? = { sensor(it) }

    /** Set once building the sensor link threw: it is not tried again until the process restarts. */
    @Volatile private var noSensorLink = false

    /** A call to the sensor: when, on the elapsed-time clock, and its state just before. */
    private class SensorCall(val at: Long, val stateBefore: SensorState) {
        /** A decision since the call saw a state that is not a miss, such as PAIRED while the fetch runs. */
        var nonMissSeen = false

        /** Its outcome is counted: a success, a miss, or no miss. */
        var settled = false

        /** It was stopped with the sensor no longer askable, as Bluetooth turning off ends a read: neither a miss nor a success. */
        var stopped = false
    }

    // When the sensor may be called again and whether Share covers for it (ADR 124): in memory only,
    // read and written only on [worker].
    private var sensorCall: SensorCall? = null
    private var sensorMisses = 0
    private var shareCovers = false

    /** When the first decision after a restart counted the stored miss, on the elapsed-time clock; null for none. */
    private var restartMissAt: Long? = null

    /** Whether a decision has looked at the sensor since the process started: the stored miss is counted once. */
    private var sensorSeen = false

    /** When the store last kept a sensor reading, on the elapsed-time clock. */
    private var sensorKeptAt: Long? = null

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

    /**
     * What the phone stored after [mark], however old the readings are: the next mark is the one to
     * pass the next time, and 0 gives every reading. A reading timed after the phone's clock is held
     * back, and the next mark stays before it. A mark higher than any number the store ever gave out
     * is from an earlier database, so every reading is given. A database read: call it off the main thread.
     */
    fun after(context: Context, mark: Long): NumberedReadings = readings(context).after(mark)

    /**
     * The newest pump and Share readings and the newest of any source. A database read: call it off
     * the main thread. Read under the store's lock, so no reading kept between the three reads splits them.
     */
    fun newest(context: Context): NewestReadings {
        val store = readings(context)
        return synchronized(store) {
            NewestReadings(
                pump = store.latest(ReadingStore.Source.PUMP),
                share = store.latest(ReadingStore.Source.SHARE),
                current = store.latest(),
            )
        }
    }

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
                    alarm = ExactSensorAlarm(app),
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
     * Tests put in a store, a Share feed that talks to a fake server and a sensor link ([sensor] null:
     * none), and forget any planned ask, any pump, the sensor link and its spacing, as after the app restarts.
     */
    internal fun useForTesting(
        share: ShareFeed?,
        store: ReadingStore?,
        sensor: (() -> SensorDirect)? = null,
        clock: () -> Long = System::currentTimeMillis,
    ) {
        this.share = share
        this.store = store
        this.clock = clock
        this.sensor = null
        sensorLink = sensor?.let { link -> { _: Context -> link() } }
        noSensorLink = false
        sensorCall = null
        sensorMisses = 0
        shareCovers = false
        restartMissAt = null
        sensorSeen = false
        sensorKeptAt = null
        pump = null
        pumpHold = null
        pumpWait = null
        shareNotBefore = null
        plannedAt = null
    }

    /**
     * Keeps readings the pump sent, its current one or ones from its history. A new newest reading
     * moves the next ask to just after the one after it is due. Never throws: it runs inside the
     * pump's message handling and its history fetch. [isReply] marks the pump's reply to an ask for
     * its current reading: with nothing new in it the phone may sleep at once. A new reading during the
     * wait, from the reply or the history, keeps it awake for the rest of [PUMP_REPLY_WAKE_LOCK_MS],
     * for what follows from that reading.
     */
    fun fromPump(context: Context, readings: List<GlucoseReading>, isReply: Boolean = false) {
        val nothingNew = keep(context, readings, ReadingStore.Source.PUMP)
        // With a new reading the hold is let go of, to run out by itself: a reply that repeats the reading cannot end it.
        if (!nothingNew) pumpHold = null else if (isReply) pumpHold?.release()
    }

    /** Keeps readings the paired sensor sent, as [fromPump] keeps the pump's. */
    internal fun fromSensor(context: Context, readings: List<GlucoseReading>) {
        keep(context, readings, ReadingStore.Source.SENSOR)
    }

    /** Whether [readings] held nothing new; false when they could not be kept. */
    private fun keep(context: Context, readings: List<GlucoseReading>, source: ReadingStore.Source): Boolean {
        if (readings.isEmpty()) return true
        try {
            val app = context.applicationContext
            val store = readings(app)
            val before = store.latest()
            val added = store.addAll(readings, source).isNotEmpty()
            if (added) {
                // A pump that sends readings is connected, whatever its last ask answered. A sensor reading
                // kept is a success for any call made before it: noted on the worker, which alone reads it.
                if (source == ReadingStore.Source.PUMP) {
                    pumpConnected = true
                } else {
                    val keptAt = SystemClock.elapsedRealtime()
                    worker.execute { sensorKeptAt = keptAt }
                }
            }
            if (pump != null && store.latest() != before) worker.execute { if (pump != null) reschedule(app, pumpFirstPlan(app)) }
            return !added
        } catch (e: Exception) {
            // A failed write to the phone's store. Never the readings themselves: only how many.
            Timber.e("Glucose: the %s's readings were not kept (%d, %s)", source.name.lowercase(), readings.size, e.javaClass.simpleName)
            return false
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
     * ([ShareFeed.nextAsk]); the paired sensor at [sensorCallAt] once the spacing allows, with the pump
     * asked first while it is not connected; Share once [lateWanted] while no sensor can be asked or
     * Share covers for it, then on its own schedule and backoff. Returns how long until the next ask.
     */
    private fun askPumpFirst(app: Context, pump: () -> Boolean): Long {
        val store = readings(app)
        val share = share(app)
        val at = SystemClock.elapsedRealtime()
        val newest = store.latest()
        val wait = pumpWait
        val pumpAsked = isDue(newest) && (wait == null || wait.newestMs != newest?.timeMs || at >= wait.until)
        if (pumpAsked) askPump(app, pump, at, newest)
        val sensor = askableSensor(app)
        val call = sensorCall
        if (sensor == null && call != null && sensorOutstanding(at)) {
            // A read the sensor can no longer finish, such as one Bluetooth turning off ended, is neither a miss nor a success.
            call.settled = true
            call.stopped = true
        }
        if (sensor != null) {
            settleSensor(at, sensor.state.value)
            if (!sensorOutstanding(at) && at >= maxOf(sensorCallAt(store, at), sensorAllowedAt())) {
                // While not connected the pump is asked at each call; one that answers connected is late only by its reading.
                if (!pumpConnected && !pumpAsked) askPump(app, pump, at, store.latest())
                if (at >= sensorCallAt(store, at)) {
                    val before = sensor.state.value
                    // This ask's own lock can end before the sensor's thread has run: another covers the hand-over.
                    val hold = app.getSystemService(PowerManager::class.java)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "harmonic:glucose-sensor")
                        .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
                    sensor.fetch { if (hold.isHeld) hold.release() }
                    sensorCall = SensorCall(at, before)
                    Timber.i("Glucose: asked the sensor (misses %d)", sensorMisses)
                }
            }
        }
        val shareAt = shareNotBefore
        if (!share.state.value.stopped && lateWanted(store.latest()) && (sensor == null || shareCovers) && (shareAt == null || at >= shareAt)) {
            shareNotBefore = share.poll()?.let { at + it }
            // Never the reading itself: only the state and how old the newest one is.
            val age = share.newestAgeMs()?.let { "${it / 60_000} min old" } ?: "none"
            Timber.i("Glucose ask: %s, newest reading %s", share.state.value, age)
        }
        return pumpFirstPlan(app)
    }

    /** Asks the pump for its current reading, and keeps the phone awake for it when connected. */
    private fun askPump(app: Context, pump: () -> Boolean, at: Long, newest: GlucoseReading?) {
        // Held before the ask, so that no answer comes before it.
        val hold = holdForPumpReply(app)
        pumpConnected = pump()
        if (!pumpConnected) hold.release()
        pumpWait = PumpWait(at + ShareFeed.nextAsk(newest?.timeMs, clock()), newest?.timeMs)
        Timber.i("Glucose: asked the pump, %s", if (pumpConnected) "connected" else "not connected")
    }

    /** How long until the next ask with a pump registered: the pump's, the sensor's or Share's, whichever is first. */
    private fun pumpFirstPlan(app: Context): Long {
        val at = SystemClock.elapsedRealtime()
        val now = clock()
        val store = readings(app)
        val newest = store.latest()
        var next = pumpWait?.takeIf { it.until > at && it.newestMs == newest?.timeMs }?.until
            ?: (at + ShareFeed.nextAsk(newest?.timeMs, now))
        val sensor = askableSensor(app)
        if (sensor != null) {
            val call = sensorCall
            next = minOf(
                next,
                if (call != null && sensorOutstanding(at)) call.at + SENSOR_FETCH_MAX_MS else maxOf(sensorCallAt(store, at), sensorAllowedAt()),
            )
        }
        if (!share(app).state.value.stopped && (sensor == null || shareCovers)) {
            val lateAt = newest?.takeIf { pumpConnected }?.let { at + ShareFeed.dueAt(it.timeMs) + ShareFeed.FIRST_LATE_STEP_MS - now }
            next = minOf(next, maxOf(shareNotBefore ?: at, lateAt ?: at))
        }
        return (next - at).coerceAtLeast(ShareFeed.MIN_WAIT_MS)
    }

    private fun isDue(newest: GlucoseReading?) = newest == null || clock() >= ShareFeed.dueAt(newest.timeMs)

    /**
     * The pump's reading is late by the first step of Share's late schedule, or no pump is connected or
     * no reading kept: the sensor is asked then, and Share while no sensor can be asked or it covers (ADR 124).
     */
    private fun lateWanted(newest: GlucoseReading?) =
        newest == null || !pumpConnected || clock() >= ShareFeed.dueAt(newest.timeMs) + ShareFeed.FIRST_LATE_STEP_MS

    /**
     * The sensor link, or null when it cannot be asked: no keys, nothing paired, no permission,
     * Bluetooth off, or a pairing running. A link that cannot be built is logged once and is never
     * tried again in this process.
     */
    private fun askableSensor(app: Context): SensorDirect? {
        if (noSensorLink) return null
        val sensor = try {
            sensorLink?.invoke(app) ?: return null
        } catch (e: Exception) {
            noSensorLink = true
            Timber.e("Glucose: no sensor link (%s)", e.javaClass.simpleName)
            return null
        }
        return sensor.takeIf { it.state.value in ASKABLE && it.pairing.value?.stage == null }
    }

    /**
     * When the sensor is wanted, on the elapsed-time clock. With the pump connected, once its reading is
     * late ([lateWanted]). With none, [SENSOR_LEAD_MS] before the sensor's next expected reading, or at once
     * inside an expected reading's window: the readings are 5 min apart from the newest sensor reading, or
     * with none the newest of any source, under a day old; with neither, at once.
     */
    private fun sensorCallAt(store: ReadingStore, at: Long): Long {
        val now = clock()
        if (pumpConnected) {
            return store.latest()?.let { at + ShareFeed.dueAt(it.timeMs) + ShareFeed.FIRST_LATE_STEP_MS - now } ?: at
        }
        val w = listOf(store.latest(ReadingStore.Source.SENSOR), store.latest())
            .firstOrNull { it != null && now - it.timeMs < FeedStats.DAY_MS }?.timeMs ?: return at
        val interval = ShareFeed.READING_INTERVAL_MS
        // The first expected reading, k ≥ 1, whose window has not closed.
        val expected = w + maxOf(1L, Math.floorDiv(now - w - SENSOR_WINDOW_TAIL_MS, interval) + 1) * interval
        return if (now >= expected - SENSOR_LEAD_MS) at else at + expected - SENSOR_LEAD_MS - now
    }

    /**
     * Counts the last call's outcome once it shows: a sensor reading kept since it, a miss condition that
     * came after it, or else whatever the state is [SENSOR_FETCH_MAX_MS] after it. The first decision after
     * a restart counts a stored miss condition as one miss. PAIRED or WARMING_UP with no call outstanding
     * clears the count, as after a new pairing.
     */
    private fun settleSensor(at: Long, state: SensorState) {
        val call = sensorCall
        if (call == null && !sensorSeen && state in MISSES) {
            sensorMisses = 1
            shareCovers = true
            restartMissAt = at
        }
        sensorSeen = true
        val kept = sensorKeptAt
        val since = call?.at ?: restartMissAt
        if (kept != null && since != null && kept >= since) {
            call?.settled = true
            sensorMisses = 0
            shareCovers = false
            restartMissAt = null
        } else if (call != null && !call.settled) {
            val miss = state in MISSES
            if ((miss && (state != call.stateBefore || call.nonMissSeen)) || at >= call.at + SENSOR_FETCH_MAX_MS) {
                call.settled = true
                sensorMisses = if (miss) sensorMisses + 1 else 0
                shareCovers = miss
            } else if (!miss) {
                call.nonMissSeen = true
            }
        }
        if (!sensorOutstanding(at) && (state == SensorState.PAIRED || state == SensorState.WARMING_UP)) sensorMisses = 0
    }

    /** Whether the last call has neither succeeded nor had its outcome counted, and is under [SENSOR_FETCH_MAX_MS] old. */
    private fun sensorOutstanding(at: Long): Boolean {
        val call = sensorCall ?: return false
        return !call.settled && !succeeded(call) && at < call.at + SENSOR_FETCH_MAX_MS
    }

    private fun succeeded(call: SensorCall) = sensorKeptAt?.let { it >= call.at } == true

    /**
     * When the spacing allows the next call, on the elapsed-time clock: at once after a success, or a stopped call with no miss counted; otherwise
     * [SENSOR_FETCH_MAX_MS] and the rest for the misses after the last call, or the rest after a restart's miss.
     */
    private fun sensorAllowedAt(): Long {
        val call = sensorCall
        val rest = SENSOR_REST_MS[minOf(sensorMisses, SENSOR_REST_MS.size - 1)]
        return when {
            call == null -> restartMissAt?.let { it + rest } ?: Long.MIN_VALUE
            succeeded(call) || (call.stopped && sensorMisses == 0) -> Long.MIN_VALUE
            else -> call.at + SENSOR_FETCH_MAX_MS + rest
        }
    }

    /** Keeps the phone awake a little, so the pump's answer arrives and is kept: until [fromPump] has it, or the time is up. */
    private fun holdForPumpReply(app: Context): PowerManager.WakeLock {
        val hold = pumpHold ?: app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "harmonic:glucose-pump")
            .apply { setReferenceCounted(false) }
            .also { pumpHold = it }
        hold.acquire(PUMP_REPLY_WAKE_LOCK_MS)
        return hold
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

    /** The states in which the paired sensor can be asked. */
    private val ASKABLE = setOf(
        SensorState.PAIRED, SensorState.WARMING_UP, SensorState.ENDED, SensorState.NOT_FOUND, SensorState.COULD_NOT_CONNECT,
    )

    /** The states a fetch ends in when it missed. */
    private val MISSES = setOf(SensorState.NOT_FOUND, SensorState.COULD_NOT_CONNECT, SensorState.ENDED)

    /** The coordinator's ruling of 2026-12-20: a read starts this long before the sensor's expected reading. */
    private const val SENSOR_LEAD_MS = 30_000L

    /** A window stays open this long after an expected reading: the read's own scan tail (piece 4c). */
    private const val SENSOR_WINDOW_TAIL_MS = SensorDirect.SCAN_TAIL_MS

    /**
     * A fetch has ended by then, the 11-min search and 2 min for an open link (SensorDirect), unless its
     * alarm never came: the next call then starts a new one.
     */
    private const val SENSOR_FETCH_MAX_MS = SensorDirect.FETCH_WAKE_LOCK_MS

    /** Rest after 0, 1, 2, and 3 or more misses: every fetch after a miss scans 11 min without a break. */
    private val SENSOR_REST_MS = listOf(0L, 15 * 60_000L, 30 * 60_000L, 60 * 60_000L)

    /** The longest the phone stays awake after asking the pump, for its answer. */
    internal const val PUMP_REPLY_WAKE_LOCK_MS = 10_000L

    /** Outlasts the longest ask: every request in it timing out, plus a minute to spare. */
    internal const val WAKE_LOCK_TIMEOUT_MS =
        ShareFeed.MAX_REQUESTS_PER_POLL * (ShareClient.CONNECT_TIMEOUT_MS + ShareClient.READ_TIMEOUT_MS) + 60_000L
}

/** Readings in the order the phone stored them, and the mark to ask [Glucose.after] with next. */
data class NumberedReadings(val readings: List<GlucoseReading>, val nextMark: Long)

/** The wake-up alarm: asks now. */
class PollReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Timber.i("Glucose: wake-up alarm fired")
        Glucose.pollNow(context.applicationContext)
    }
}
