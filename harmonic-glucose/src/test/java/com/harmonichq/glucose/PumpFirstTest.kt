package com.harmonichq.glucose

import android.app.AlarmManager
import android.content.Context
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.harmonichq.glucose.share.LoginStore
import com.harmonichq.glucose.share.ShareClient
import com.harmonichq.glucose.share.ShareFeed
import com.harmonichq.glucose.share.ShareServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowPowerManager
import java.io.File
import java.time.Duration
import javax.crypto.KeyGenerator

/**
 * Glucose from the pump first and from Share when the pump's reading is late and no sensor is registered (ADR 124), through
 * [Glucose] and its feed. The pump is a fake that counts its asks; every account and reading is
 * made up, and every Share request goes to a fake server on this machine.
 */
@RunWith(RobolectricTestRunner::class)
class PumpFirstTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val sec = 1_000L
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L
    private var now = t0
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val loginFile = File(context.noBackupFilesDir, "pump-first-login.bin")
    private lateinit var server: FakeShareServer
    private lateinit var store: ReadingStore
    private lateinit var share: ShareFeed

    /** When the fake pump was asked, by the phone's clock. */
    private val pumpAsks = mutableListOf<Long>()
    /** What the fake pump answers when asked: whether it is connected. */
    private var connected = true

    private val feed get() = Glucose.feed(context)

    @Before fun setUp() {
        context.deleteDatabase(DB)
        loginFile.delete()
        server = FakeShareServer(clock = { now }).start()
        useStore()
        Glucose.worker = java.util.concurrent.Executor { it.run() }
        Glucose.forgetter = java.util.concurrent.Executor { it.run() }
    }

    private fun useStore() {
        store = ReadingStore(context, DB) { now }
        share = ShareFeed(store, LoginStore(loginFile) { key }, ShareClient(server.baseUrl), { now })
        Glucose.useForTesting(share, store) { now }
    }

    @After fun tearDown() {
        server.stop()
        Glucose.useForTesting(null, null)
    }

    private fun usePump() = Glucose.usePump(context) { pumpAsks += now; connected }

    private fun signIn() = Glucose.signIn(context, ShareServer.US, server.username, server.password)

    private fun reading(at: Long, mgdl: Int = 120) = GlucoseReading(at, mgdl, Trend.FLAT, arrivedMs = now)

    private fun nextAlarmAt(): Long? = alarms.peekNextScheduledAlarm()?.triggerAtMs

    /** Moves both of the phone's clocks on by [ms]. */
    private fun pass(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        now += ms
    }

    /** Waits for the planned alarm and lets it fire. */
    private fun fire() {
        pass(nextAlarmAt()!! - SystemClock.elapsedRealtime())
        Glucose.pollNow(context)
    }

    // The same reading from two sources

    @Test fun `a pump copy and a Share copy 149 s apart are one reading, and the pump's wins`() {
        server.entries += FakeShareServer.Entry(t0 - 5 * min, 150)
        signIn()
        Glucose.fromPump(context, listOf(reading(t0 - 5 * min + 149 * sec, 152)))
        val held = feed.since(0)
        assertEquals(1, held.size)
        assertEquals(t0 - 5 * min + 149 * sec, held.single().timeMs)
        assertEquals(152, held.single().mgdl)
    }

    @Test fun `a pump copy and a Share copy 150 s apart are two readings`() {
        server.entries += FakeShareServer.Entry(t0 - 5 * min, 150)
        signIn()
        Glucose.fromPump(context, listOf(reading(t0 - 5 * min + 150 * sec, 152)))
        assertEquals(listOf(150, 152), feed.since(0).map { it.mgdl })
    }

    @Test fun `a Share copy after a pump copy is dropped`() {
        Glucose.fromPump(context, listOf(reading(t0 - 5 * min, 152)))
        server.entries += FakeShareServer.Entry(t0 - 5 * min - 100 * sec, 150)
        signIn()
        assertEquals(listOf(t0 - 5 * min to 152), feed.since(0).map { it.timeMs to it.mgdl })
    }

    @Test fun `two copies from the pump, or two from Share, are kept once`() {
        Glucose.fromPump(context, listOf(reading(t0 - 10 * min, 152)))
        Glucose.fromPump(context, listOf(reading(t0 - 10 * min + 30 * sec, 153)))
        server.entries += FakeShareServer.Entry(t0 - 5 * min, 150)
        server.entries += FakeShareServer.Entry(t0 - 5 * min + 60 * sec, 151)
        signIn()
        // Share sends its newest first, so its later copy is the one kept.
        assertEquals(listOf(152, 151), feed.since(0).map { it.mgdl })
    }

    @Test fun `a sensor copy after a pump copy is dropped`() {
        Glucose.fromPump(context, listOf(reading(t0 - 5 * min, 152)))
        Glucose.fromSensor(context, listOf(reading(t0 - 5 * min + 100 * sec, 150)))
        assertEquals(listOf(t0 - 5 * min to 152), feed.since(0).map { it.timeMs to it.mgdl })
    }

    @Test fun `a pump copy after a sensor copy replaces it`() {
        Glucose.fromSensor(context, listOf(reading(t0 - 5 * min, 150)))
        Glucose.fromPump(context, listOf(reading(t0 - 5 * min + 100 * sec, 152)))
        assertEquals(listOf(t0 - 5 * min + 100 * sec to 152), feed.since(0).map { it.timeMs to it.mgdl })
    }

    @Test fun `a sensor copy after a Share copy replaces it`() {
        server.entries += FakeShareServer.Entry(t0 - 5 * min, 150)
        signIn()
        Glucose.fromSensor(context, listOf(reading(t0 - 5 * min + 100 * sec, 152)))
        assertEquals(listOf(t0 - 5 * min + 100 * sec to 152), feed.since(0).map { it.timeMs to it.mgdl })
    }

    @Test fun `a Share copy after a sensor copy is dropped`() {
        Glucose.fromSensor(context, listOf(reading(t0 - 5 * min, 152)))
        server.entries += FakeShareServer.Entry(t0 - 5 * min - 100 * sec, 150)
        signIn()
        assertEquals(listOf(t0 - 5 * min to 152), feed.since(0).map { it.timeMs to it.mgdl })
    }

    @Test fun `two copies from the sensor are kept once`() {
        Glucose.fromSensor(context, listOf(reading(t0 - 5 * min, 152)))
        Glucose.fromSensor(context, listOf(reading(t0 - 5 * min + 30 * sec, 153)))
        assertEquals(listOf(t0 - 5 * min to 152), feed.since(0).map { it.timeMs to it.mgdl })
    }

    // The newest reading per source, which Glucose's screen shows

    @Test fun `newest gives the pump's and Share's newest readings after readings from each`() {
        server.entries += FakeShareServer.Entry(t0 - 20 * min, 140)
        server.entries += FakeShareServer.Entry(t0 - 15 * min, 141)
        signIn()
        Glucose.fromPump(context, listOf(reading(t0 - 10 * min, 150), reading(t0 - 5 * min, 151)))
        val newest = Glucose.newest(context)
        assertEquals(t0 - 5 * min to 151, newest.pump!!.timeMs to newest.pump!!.mgdl)
        assertEquals(t0 - 15 * min to 141, newest.share!!.timeMs to newest.share!!.mgdl)
        assertEquals(t0 - 5 * min, newest.current!!.timeMs)
    }

    @Test fun `newest's current is the newest of any source, a sensor reading included`() {
        Glucose.fromPump(context, listOf(reading(t0 - 12 * min, 150)))
        Glucose.fromSensor(context, listOf(reading(t0 - 2 * min, 155)))
        val newest = Glucose.newest(context)
        assertEquals(t0 - 12 * min, newest.pump!!.timeMs)
        assertNull(newest.share)
        assertEquals(t0 - 2 * min to 155, newest.current!!.timeMs to newest.current!!.mgdl)
    }

    @Test fun `a pump copy that replaced a Share copy leaves Share's newest at its earlier reading`() {
        server.entries += FakeShareServer.Entry(t0 - 10 * min, 140)
        server.entries += FakeShareServer.Entry(t0 - 5 * min, 141)
        signIn()
        Glucose.fromPump(context, listOf(reading(t0 - 5 * min + 30 * sec, 142)))
        val newest = Glucose.newest(context)
        assertEquals(t0 - 10 * min, newest.share!!.timeMs)
        assertEquals(t0 - 5 * min + 30 * sec, newest.pump!!.timeMs)
        assertEquals(newest.pump, newest.current)
    }

    @Test fun `a reading after the phone's clock is not newest`() {
        Glucose.fromPump(context, listOf(reading(t0 - 5 * min, 150), reading(t0 + 30 * sec, 151)))
        val newest = Glucose.newest(context)
        assertEquals(t0 - 5 * min, newest.pump!!.timeMs)
        assertEquals(t0 - 5 * min, newest.current!!.timeMs)
        assertNull(Glucose.newest(context).share)
    }

    @Test fun `readings kept before the pump came are Share's`() {
        Glucose.useForTesting(null, null)
        context.deleteDatabase(DB)
        context.openOrCreateDatabase(DB, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL(
                "CREATE TABLE readings (time_ms INTEGER PRIMARY KEY, mgdl INTEGER, trend TEXT, " +
                    "bound TEXT NOT NULL, arrived_ms INTEGER NOT NULL)"
            )
            for (i in 1..3) db.execSQL("INSERT INTO readings VALUES (${t0 - i * 5 * min}, ${100 + i}, 'FLAT', 'NONE', ${t0 - i * 5 * min})")
            db.version = 1
        }
        useStore()
        assertEquals(listOf(103, 102, 101), after(0).values())
        // A pump copy replaces the first, as it replaces only Share's...
        Glucose.fromPump(context, listOf(reading(t0 - 5 * min + 10 * sec, 152)))
        // ...and a sign-out deletes the other two, as it deletes only Share's.
        Glucose.signOut(context)
        assertEquals(listOf(152), feed.since(0).map { it.mgdl })
    }

    // What the phone stored since a mark, which Harmonic's engine is handed

    private fun after(mark: Long) = Glucose.after(context, mark)

    private fun NumberedReadings.values() = readings.map { it.mgdl }

    @Test fun `readings come in the order they were stored, however old, and once per mark`() {
        Glucose.fromSensor(context, listOf(reading(t0 - 5 * min, 150)))
        val first = after(0)
        assertEquals(listOf(150), first.values())
        Glucose.fromSensor(context, listOf(reading(t0 - 60 * min, 97), reading(t0 - 120 * min, 98)))
        val second = after(first.nextMark)
        assertEquals(listOf(97, 98), second.values())
        assertEquals(NumberedReadings(emptyList(), second.nextMark), after(second.nextMark))
    }

    @Test fun `a better copy is new, and a dropped one is not`() {
        Glucose.fromSensor(context, listOf(reading(t0 - 5 * min, 150)))
        val mark = after(0).nextMark
        Glucose.fromPump(context, listOf(reading(t0 - 5 * min - 100 * sec, 152)))
        val better = after(mark)
        assertEquals(listOf(152), better.values())
        Glucose.fromSensor(context, listOf(reading(t0 - 5 * min, 150)))
        assertEquals(better.copy(readings = emptyList()), after(better.nextMark))
    }

    @Test fun `no number is used again after the newest readings are deleted`() {
        server.entries += FakeShareServer.Entry(t0 - 5 * min, 150)
        signIn()
        val mark = after(0).nextMark
        Glucose.signOut(context)
        assertEquals(emptyList<Int>(), after(0).values())
        assertEquals(mark, after(mark).nextMark)
        Glucose.fromPump(context, listOf(reading(t0 - 5 * min, 152)))
        assertEquals(listOf(152), after(mark).values())
    }

    @Test fun `a reading timed after the phone's clock is held back, and the mark waits for it`() {
        Glucose.fromSensor(context, listOf(reading(t0 - 10 * min, 150), reading(t0 + 30 * sec, 151), reading(t0 - 5 * min, 152)))
        val held = after(0)
        assertEquals(listOf(150, 152), held.values())
        // Until its time comes, the ones numbered after it are given again.
        assertEquals(NumberedReadings(held.readings.drop(1), held.nextMark), after(held.nextMark))
        pass(1 * min)
        val given = after(held.nextMark)
        assertEquals(listOf(151, 152), given.values())
        assertEquals(emptyList<Int>(), after(given.nextMark).values())
    }

    @Test fun `a mark higher than any number given out starts over`() {
        Glucose.fromPump(context, (1..9).map { reading(t0 - it * 5 * min, 100 + it) })
        val old = after(0).nextMark
        // The database starts again, as when Android deletes a damaged one.
        Glucose.useForTesting(null, null)
        context.deleteDatabase(DB)
        useStore()
        assertEquals(NumberedReadings(emptyList(), 0), after(old))
        Glucose.fromPump(context, listOf(reading(t0 - 10 * min, 150), reading(t0 - 5 * min, 152)))
        val all = after(old)
        assertEquals(listOf(150, 152), all.values())
        assertEquals(emptyList<Int>(), after(all.nextMark).values())
    }

    @Test fun `the upgrade from version 2 keeps every reading and numbers them in time order`() {
        Glucose.useForTesting(null, null)
        context.deleteDatabase(DB)
        context.openOrCreateDatabase(DB, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL(
                "CREATE TABLE readings (time_ms INTEGER PRIMARY KEY, mgdl INTEGER, trend TEXT, " +
                    "bound TEXT NOT NULL, arrived_ms INTEGER NOT NULL, source TEXT NOT NULL)"
            )
            db.execSQL("INSERT INTO readings VALUES (${t0 - 5 * min}, 152, 'FLAT', 'NONE', ${t0 - 4 * min}, 'PUMP')")
            db.execSQL("INSERT INTO readings VALUES (${t0 - 15 * min}, NULL, NULL, 'BELOW', ${t0 - 3 * min}, 'SHARE')")
            db.execSQL("INSERT INTO readings VALUES (${t0 - 10 * min}, 151, 'SINGLE_UP', 'NONE', ${t0 - 2 * min}, 'SENSOR')")
            db.version = 2
        }
        useStore()
        val all = listOf(
            GlucoseReading(t0 - 15 * min, null, null, Bound.BELOW, t0 - 3 * min),
            GlucoseReading(t0 - 10 * min, 151, Trend.SINGLE_UP, arrivedMs = t0 - 2 * min),
            GlucoseReading(t0 - 5 * min, 152, Trend.FLAT, arrivedMs = t0 - 4 * min),
        )
        assertEquals(all, feed.since(0))
        assertEquals(NumberedReadings(all, 3), after(0))
        // Each keeps its source: a sign-out deletes only Share's.
        Glucose.signOut(context)
        assertEquals(all.drop(1), feed.since(0))
    }

    @Test fun `a pump reading that cannot be stored is logged without its value and never thrown to the pump's handling`() {
        usePump()
        android.database.sqlite.SQLiteDatabase.openDatabase(context.getDatabasePath(DB).path, null, 0).use {
            it.execSQL("DROP TABLE readings") // storing now fails
        }
        val lines = mutableListOf<String>()
        val tree = object : timber.log.Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { lines += message }
        }
        timber.log.Timber.plant(tree)
        try {
            Glucose.fromPump(context, listOf(reading(t0 - 1 * min, 187)))
        } finally {
            timber.log.Timber.uproot(tree)
        }
        assertTrue(lines.toString(), lines.any { it.startsWith("Glucose: the pump's readings were not kept") })
        assertTrue(lines.toString(), lines.none { "187" in it })
    }

    // The phone kept awake for the pump's answer

    /** Asks the pump with [held] kept: the lock that waits for its answer. */
    private fun askedPump(vararg held: GlucoseReading): PowerManager.WakeLock {
        usePump()
        if (held.isNotEmpty()) {
            Glucose.fromPump(context, held.toList())
            fire()
        }
        val lock = ShadowPowerManager.getLatestWakeLock()
        assertEquals("harmonic:glucose-pump", shadowOf(lock).tag)
        assertTrue(lock.isHeld == connected)
        return lock
    }

    private fun answer(vararg readings: GlucoseReading) = Glucose.fromPump(context, readings.toList(), isReply = true)

    @Test fun `an answer with the reading already kept lets the phone sleep at once`() {
        val old = reading(t0)
        val lock = askedPump(old)
        answer(old)
        assertFalse(lock.isHeld)
    }

    @Test fun `an answer with no reading lets the phone sleep at once`() {
        val lock = askedPump()
        answer()
        assertFalse(lock.isHeld)
    }

    @Test fun `an answer with a new reading keeps the phone awake for its 10 s`() {
        val lock = askedPump(reading(t0))
        val new = reading(now)
        answer(new)
        answer(new) // the pump's handling asks more than once, and the reply repeats the reading
        assertTrue(lock.isHeld)
        pass(10 * sec)
        assertTrue(lock.isHeld) // Robolectric's lock is held through its last millisecond
        pass(1)
        assertFalse(lock.isHeld)
    }

    @Test fun `a new reading from the pump's history during the wait keeps the phone awake for its 10 s`() {
        val lock = askedPump(reading(t0))
        val new = reading(now)
        Glucose.fromPump(context, listOf(new))
        answer(new)
        assertTrue(lock.isHeld)
        pass(10 * sec + 1)
        assertFalse(lock.isHeld)
    }

    @Test fun `readings from the pump's history and other messages do not end the wait for the answer`() {
        val old = reading(t0)
        val lock = askedPump(old)
        Glucose.fromPump(context, listOf(old))
        Glucose.fromPump(context, emptyList())
        assertTrue(lock.isHeld)
        pass(10 * sec + 1)
        assertFalse(lock.isHeld)
    }

    @Test fun `an answer that could not be stored keeps the phone awake for its 10 s`() {
        val lock = askedPump()
        android.database.sqlite.SQLiteDatabase.openDatabase(context.getDatabasePath(DB).path, null, 0).use {
            it.execSQL("DROP TABLE readings") // storing now fails
        }
        answer(reading(now))
        assertTrue(lock.isHeld)
    }

    @Test fun `with no pump connected the phone is not kept awake for an answer`() {
        connected = false
        assertFalse(askedPump().isHeld)
    }

    // Share's sign-out and account switch

    /** Two pump readings, then three newer from Share. */
    private fun pumpThenShare() {
        Glucose.fromPump(context, listOf(reading(t0 - 30 * min, 101), reading(t0 - 25 * min, 102)))
        server.entries += (0..2).map { FakeShareServer.Entry(t0 - it * 5 * min, 140) }
        usePump()
        signIn()
        assertEquals(t0, feed.latest()!!.timeMs)
    }

    @Test fun `signing out of Share deletes only Share's readings, and the pump's newest is the feed's`() {
        pumpThenShare()
        Glucose.signOut(context)
        assertEquals(listOf(101, 102), feed.since(0).map { it.mgdl })
        assertEquals(t0 - 25 * min, feed.latest()!!.timeMs)
        assertEquals(t0 - 25 * min, feed.changes.value!!.timeMs)
        assertNotNull(nextAlarmAt())
    }

    @Test fun `signing in to another account deletes only Share's readings too`() {
        pumpThenShare()
        Glucose.signIn(context, ShareServer.US, "someone-else@example.com", "made-up-other-password")
        assertEquals(listOf(101, 102), feed.since(0).map { it.mgdl })
        assertEquals(t0 - 25 * min, feed.latest()!!.timeMs)
        assertEquals(t0 - 25 * min, feed.changes.value!!.timeMs)
        assertNotNull(nextAlarmAt())
    }

    @Test fun `a pump reading changes the feed's newest reading`() {
        Glucose.fromPump(context, listOf(reading(t0 - 2 * min, 131)))
        assertEquals(131, feed.changes.value!!.mgdl)
        Glucose.fromPump(context, listOf(reading(t0 - 60 * min, 99)))
        assertEquals(131, feed.changes.value!!.mgdl)
    }

    // When the pump and Share are asked

    @Test fun `while the pump answers on time, Share is never asked`() {
        server.entries += FakeShareServer.Entry(t0, 120)
        signIn()
        val reads = server.readCalls
        Glucose.usePump(context) {
            pumpAsks += now
            // The pump answers with the reading that is due, as its reply comes in.
            val due = t0 + (now - t0) / (5 * min) * 5 * min
            Glucose.fromPump(context, listOf(reading(due)))
            true
        }
        while (now < t0 + 2 * 60 * min) fire()
        assertEquals(reads, server.readCalls)
        assertEquals(24, pumpAsks.size)
        assertEquals(t0 + 2 * 60 * min, feed.latest()!!.timeMs)
    }

    @Test fun `a pump that stays silent leaves Share unasked until 2 min after the reading was due`() {
        server.entries += FakeShareServer.Entry(t0, 120)
        signIn()
        usePump()
        val reads = server.readCalls
        val due = t0 + 5 * min + ShareFeed.SHARE_DELAY_MS
        while (server.readCalls == reads) fire()
        assertEquals(due + 2 * min, now)
        assertEquals(listOf(0L, 30 * sec, 60 * sec, 90 * sec, 120 * sec), pumpAsks.map { it - due })
    }

    @Test fun `with no pump connected, Share is asked as soon as the reading is due`() {
        server.entries += FakeShareServer.Entry(t0, 120)
        signIn()
        connected = false
        usePump()
        val reads = server.readCalls
        fire()
        assertEquals(t0 + 5 * min + ShareFeed.SHARE_DELAY_MS, now)
        assertEquals(1, pumpAsks.size)
        assertEquals(reads + 1, server.readCalls)
    }

    @Test fun `a silent pump is asked more slowly as its reading falls 2, 10 and 30 min late`() {
        Glucose.fromPump(context, listOf(reading(t0)))
        usePump()
        val due = t0 + 5 * min + ShareFeed.SHARE_DELAY_MS
        while (now < due + 40 * min) fire()
        val gapAfter = pumpAsks.zipWithNext().associate { (a, b) -> (a - due) to (b - a) }
        assertEquals(0L, pumpAsks.first() - due)
        assertEquals(30 * sec, gapAfter[90 * sec])
        assertEquals(1 * min, gapAfter[2 * min])
        assertEquals(1 * min, gapAfter[9 * min])
        assertEquals(2 * min, gapAfter[10 * min])
        assertEquals(2 * min, gapAfter[28 * min])
        assertEquals(5 * min, gapAfter[30 * min])
        // A reading at last moves the next ask to just after the one after it is due.
        Glucose.fromPump(context, listOf(reading(now - 1 * min)))
        assertEquals(SystemClock.elapsedRealtime() + 4 * min + ShareFeed.SHARE_DELAY_MS, nextAlarmAt())
    }

    @Test fun `a pump found not connected and then sending its history on time stops Share being asked`() {
        server.entries += FakeShareServer.Entry(t0, 120)
        signIn()
        Glucose.fromPump(context, listOf(reading(t0)))
        connected = false
        usePump()
        fire()
        assertEquals(listOf(t0 + 5 * min + ShareFeed.SHARE_DELAY_MS), pumpAsks)
        // The pump's history then brings each reading 10 s after its time, between asks.
        var reads = server.readCalls
        for (k in 2..14) {
            val arrives = t0 + k * 5 * min + 10 * sec
            while (nextAlarmAt()!! - SystemClock.elapsedRealtime() <= arrives - now) fire()
            pass(arrives - now)
            Glucose.fromPump(context, listOf(reading(t0 + k * 5 * min)))
            if (k == 2) reads = server.readCalls
        }
        assertEquals(t0 + 70 * min + 10 * sec, now)
        assertEquals(reads, server.readCalls)
    }

    @Test fun `with no reading kept, the pump is asked at once and then every 5 min`() {
        usePump()
        assertEquals(listOf(t0), pumpAsks)
        fire()
        fire()
        assertEquals(listOf(t0, t0 + 5 * min, t0 + 10 * min), pumpAsks)
    }

    @Test fun `the pump is asked with Share signed out`() {
        Glucose.fromPump(context, listOf(reading(t0)))
        usePump()
        Glucose.signOut(context)
        repeat(6) { fire() }
        assertEquals(6, pumpAsks.size)
        assertNotNull(nextAlarmAt())
        assertEquals(0, server.readCalls)
    }

    @Test fun `without a pump, Share's sign-out stops the asks as before`() {
        server.entries += FakeShareServer.Entry(t0, 120)
        signIn()
        usePump()
        Glucose.usePump(context, null)
        Glucose.signOut(context)
        assertNull(nextAlarmAt())
    }

    // The trend arrow from the sensor's rate

    @Test fun `the rate in tenths of mg per dL a minute gives xDrip's arrows`() {
        val expected = mapOf(
            127 to null,
            36 to Trend.DOUBLE_UP, 35 to Trend.SINGLE_UP, 21 to Trend.SINGLE_UP,
            20 to Trend.FORTY_FIVE_UP, 11 to Trend.FORTY_FIVE_UP,
            10 to Trend.FLAT, -1 to Trend.FLAT, -9 to Trend.FLAT,
            -10 to Trend.FORTY_FIVE_DOWN, -19 to Trend.FORTY_FIVE_DOWN,
            -20 to Trend.SINGLE_DOWN, -34 to Trend.SINGLE_DOWN,
            -35 to Trend.DOUBLE_DOWN, -128 to Trend.DOUBLE_DOWN,
        )
        assertEquals(expected, expected.keys.associateWith { Trend.fromRate(it) })
    }

    private companion object {
        const val DB = "pump-first-test.db"
    }
}
