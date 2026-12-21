package com.harmonichq.glucose

import android.app.AlarmManager
import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.harmonichq.glucose.share.LoginStore
import com.harmonichq.glucose.share.ShareClient
import com.harmonichq.glucose.share.ShareFeed
import com.harmonichq.glucose.share.ShareServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import timber.log.Timber
import java.io.File
import java.time.Duration
import javax.crypto.KeyGenerator

// Every account and reading here is made up, and every request goes to a fake server on this machine.
@RunWith(RobolectricTestRunner::class)
class GlucoseTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val min = 60_000L
    private var now = 1_800_000_000_000L
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val loginFile = File(context.noBackupFilesDir, "glucose-test-login.bin")
    private lateinit var server: FakeShareServer
    private lateinit var store: ReadingStore
    private lateinit var feed: ShareFeed

    @Before fun setUp() {
        context.deleteDatabase("glucose-test.db")
        loginFile.delete()
        server = FakeShareServer(clock = { now }).start()
        server.entries += (0 until 12).map { FakeShareServer.Entry(now - it * 5 * min, 110) }
        store = ReadingStore(context, "glucose-test.db") { now }
        feed = ShareFeed(store, LoginStore(loginFile) { key }, ShareClient(server.baseUrl), { now })
        Glucose.worker = java.util.concurrent.Executor { it.run() }
        Glucose.forgetter = java.util.concurrent.Executor { it.run() }
        Glucose.useForTesting(feed, store)
    }

    @After fun tearDown() {
        server.stop()
        File(loginFile.path + ".tmp").delete()
        Glucose.useForTesting(null, null)
    }

    private fun nextAlarmAt(): Long? = alarms.peekNextScheduledAlarm()?.triggerAtMs

    private fun signIn() = Glucose.signIn(context, ShareServer.US, server.username, server.password)

    @Test fun `sign-in sets the next ask just after the next reading is due`() {
        signIn()
        assertEquals(SystemClock.elapsedRealtime() + 5 * min + ShareFeed.SHARE_DELAY_MS, nextAlarmAt())
    }

    @Test fun `sign-out during a stuck ask is at once and plans no more asks`() {
        signIn()
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        Glucose.worker = worker
        val held = java.util.concurrent.CountDownLatch(1)
        server.holdReads = held
        now += 5 * min
        val reads = server.readCalls
        Glucose.pollNow(context)
        try {
            while (server.readCalls == reads) Thread.sleep(5) // the ask is waiting on Share
            Glucose.signOut(context)
            assertEquals(FeedState.SIGNED_OUT, feed.state.value)
            assertNull(nextAlarmAt())
        } finally {
            held.countDown()
            worker.shutdown()
            worker.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS)
        }
        assertEquals(FeedState.SIGNED_OUT, feed.state.value)
        assertNull(nextAlarmAt())
        assertTrue(!loginFile.exists())
        assertNull(Glucose.feed(context).latest())
    }

    @Test fun `each ask is logged with its state and the newest reading's age, never a glucose value`() {
        server.entries.clear()
        server.entries += (0 until 12).map { FakeShareServer.Entry(now - 2 * min - it * 5 * min, 187) }
        val lines = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { lines += message }
        }
        Timber.plant(tree)
        try {
            signIn()
            Glucose.pollNow(context)
        } finally {
            Timber.uproot(tree)
        }
        assertTrue(lines.toString(), lines.any { it.startsWith("Glucose ask: WORKING, newest reading 2 min old") })
        assertTrue(lines.toString(), lines.none { "187" in it })
    }

    @Test fun `start keeps the planned ask instead of asking again`() {
        signIn()
        val planned = nextAlarmAt()
        val reads = server.readCalls
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
        now += 2 * min
        Glucose.start(context)
        assertEquals(planned, nextAlarmAt())
        assertEquals(reads, server.readCalls)
    }

    @Test fun `start asks now when no ask is planned`() {
        signIn()
        Glucose.useForTesting(feed, store) // as after the app restarts
        val reads = server.readCalls
        Glucose.start(context)
        assertEquals(reads + 1, server.readCalls)
    }

    @Test fun `a refusal stops the asks`() {
        signIn()
        server.expireSessions()
        server.locked = true
        Glucose.pollNow(context)
        assertNull(nextAlarmAt())
        Glucose.start(context)
        Glucose.pollNow(context)
        assertEquals(1, server.authenticateCalls)
    }

    @Test fun `an unexpected failure asks again later, and never retries a refused password`() {
        signIn()
        File(loginFile.path + ".tmp").mkdirs() // saving the sign-in now fails
        server.expireSessions()
        Glucose.pollNow(context) // the renewed session cannot be saved
        assertEquals(SystemClock.elapsedRealtime() + ShareFeed.SLOWEST_MS, nextAlarmAt())
        server.locked = true
        server.expireSessions()
        Glucose.pollNow(context) // refused, and the refusal cannot be saved either
        assertNull(nextAlarmAt())
        val calls = server.authenticateCalls + server.loginByIdCalls
        Glucose.pollNow(context)
        assertEquals(calls, server.authenticateCalls + server.loginByIdCalls)
        assertTrue(!loginFile.exists())
    }

    @Test fun `a second sign-in queued behind one in progress is dropped`() {
        val queue = ArrayDeque<Runnable>()
        Glucose.worker = java.util.concurrent.Executor { queue.add(it) }
        signIn()
        signIn()
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertEquals(1, server.authenticateCalls)
        signIn() // once the first is done, a new sign-in goes through
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertEquals(2, server.authenticateCalls)
    }

    @Test fun `the wake lock outlasts every request of an ask timing out`() {
        val longest = ShareFeed.MAX_REQUESTS_PER_POLL * (ShareClient.CONNECT_TIMEOUT_MS + ShareClient.READ_TIMEOUT_MS)
        assertTrue(Glucose.WAKE_LOCK_TIMEOUT_MS > longest)
    }
}
