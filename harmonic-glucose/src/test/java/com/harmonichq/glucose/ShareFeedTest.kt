package com.harmonichq.glucose

import android.content.Context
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
import java.io.File
import javax.crypto.KeyGenerator

// Every account and reading here is made up, and every request goes to a fake server on this machine.
@RunWith(RobolectricTestRunner::class)
class ShareFeedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L
    private var now = t0
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val loginFile = File(context.noBackupFilesDir, "test-login.bin")
    private lateinit var server: FakeShareServer
    private lateinit var store: ReadingStore
    private lateinit var feed: ShareFeed

    private fun newFeed(store: ReadingStore = ReadingStore(context, "test-readings.db") { now }) = ShareFeed(
        store = store,
        logins = LoginStore(loginFile) { key },
        client = ShareClient(server.baseUrl, readTimeoutMs = 1_000),
        clock = { now },
    )

    @Before fun setUp() {
        context.deleteDatabase("test-readings.db")
        loginFile.delete()
        server = FakeShareServer(clock = { now }).start()
        store = ReadingStore(context, "test-readings.db") { now }
        feed = newFeed(store)
    }

    @After fun tearDown() = server.stop()

    /** Readings every five minutes for [hours] hours ending at [end], rising one a reading. */
    private fun day(end: Long, hours: Int = 24) =
        (0 until hours * 12).map { i -> FakeShareServer.Entry(end - i * 5 * min, 100 + (i % 50)) }

    private fun signIn() = feed.signIn(ShareServer.US, server.username, server.password)

    @Test fun `sign-in reads the last day`() {
        server.entries += day(t0)
        assertEquals(FeedState.WORKING, signIn())
        assertEquals(288, store.since(t0 - FeedStats.DAY_MS).size)
        assertEquals(t0, store.latest()!!.timeMs)
        assertEquals(t0, store.changes.value!!.timeMs)
        assertEquals(listOf(1440), server.readMinutes)
        assertEquals(server.username, feed.username.value)
    }

    @Test fun `a wrong password is asked once and then never again`() {
        server.entries += day(t0)
        assertEquals(FeedState.WRONG_PASSWORD, feed.signIn(ShareServer.US, server.username, "not-the-password"))
        val calls = server.authenticateCalls + server.loginByIdCalls
        assertEquals(1, calls)
        assertNull(feed.poll())
        assertNull(newFeed().poll())
        assertEquals(calls, server.authenticateCalls + server.loginByIdCalls)
        assertEquals(FeedState.WRONG_PASSWORD, newFeed().state.value)
    }

    @Test fun `an unknown username is a wrong password`() =
        assertEquals(FeedState.WRONG_PASSWORD, feed.signIn(ShareServer.US, "someone-else", server.password))

    @Test fun `a locked account stops`() {
        server.locked = true
        assertEquals(FeedState.ACCOUNT_LOCKED, signIn())
        assertNull(feed.poll())
        assertEquals(1, server.authenticateCalls)
    }

    @Test fun `an expired session is renewed without asking`() {
        server.entries += day(t0)
        signIn()
        server.expireSessions()
        now += 5 * min
        server.entries += FakeShareServer.Entry(now, 130)
        assertNotNull(feed.poll())
        assertEquals(FeedState.WORKING, feed.state.value)
        assertEquals(130, store.latest()!!.mgdl)
        assertEquals(1, server.authenticateCalls)
        assertEquals(2, server.loginByIdCalls)
    }

    @Test fun `a gap is filled from what Share kept`() {
        server.entries += day(t0, hours = 1)
        signIn()
        now = t0 + 60 * min
        server.entries += (1..12).map { FakeShareServer.Entry(t0 + it * 5 * min, 150) }
        feed.poll()
        assertEquals(65, server.readMinutes.last())
        assertEquals(24, store.since(t0 - 2 * 60 * min).size)
        val stats = FeedStats.of(store.since(now - FeedStats.DAY_MS), now, feed.firstArrivedMs())
        assertEquals(9, stats.filledLate)
    }

    @Test fun `readings Share sends again are kept once`() {
        server.entries += day(t0, hours = 2)
        signIn()
        now += 2 * min
        feed.poll()
        feed.poll()
        assertEquals(24, store.since(0).size)
    }

    @Test fun `LOW and HIGH are stored without a number`() {
        server.entries += FakeShareServer.Entry(t0 - 5 * min, 39, "DoubleDown")
        server.entries += FakeShareServer.Entry(t0, 401, "DoubleUp")
        signIn()
        val (low, high) = store.since(0)
        assertNull(low.mgdl)
        assertEquals(Bound.BELOW, low.bound)
        assertNull(high.mgdl)
        assertEquals(Bound.ABOVE, high.bound)
    }

    @Test fun `every trend Share sends is read`() {
        val names = listOf("None", "DoubleUp", "SingleUp", "FortyFiveUp", "Flat", "FortyFiveDown", "SingleDown",
            "DoubleDown", "NotComputable", "RateOutOfRange")
        val expected = listOf(null, Trend.DOUBLE_UP, Trend.SINGLE_UP, Trend.FORTY_FIVE_UP, Trend.FLAT,
            Trend.FORTY_FIVE_DOWN, Trend.SINGLE_DOWN, Trend.DOUBLE_DOWN, null, null)
        names.forEachIndexed { i, n -> server.entries += FakeShareServer.Entry(t0 - (40 - i) * 5 * min, 120, n) }
        (0..9).forEach { n -> server.entries += FakeShareServer.Entry(t0 - (20 - n) * 5 * min, 120, n) }
        server.entries += FakeShareServer.Entry(t0, 120, null)
        signIn()
        val trends = store.since(0).map { it.trend }
        assertEquals(expected + expected + listOf(null), trends)
    }

    @Test fun `a reading after the phone's clock is not stored or served until the clock is right`() {
        server.entries += day(t0, hours = 1)
        now = t0 - 30 * min // the phone's clock was set back
        signIn()
        assertTrue(store.since(0).all { it.timeMs <= now })
        assertEquals(t0 - 30 * min, store.latest()!!.timeMs)
        now = t0 + 1 * min // and set right again
        feed.poll()
        assertEquals(t0, store.latest()!!.timeMs)
        assertEquals(12, store.since(0).size)
    }

    @Test fun `a phone clock running ahead still stores every reading`() {
        server.entries += day(t0, hours = 1)
        now = t0 + 3 * 60 * min
        signIn()
        assertEquals(12, store.since(0).size)
        assertEquals(FeedState.NO_READINGS, feed.state.value)
    }

    @Test fun `no internet backs off and recovers`() {
        server.entries += day(t0, hours = 1)
        signIn()
        val port = server.baseUrl.substringAfter("127.0.0.1:").substringBefore("/").toInt()
        server.stop()
        now += 6 * min
        assertEquals(30_000L, feed.poll())
        assertEquals(FeedState.NO_INTERNET, feed.state.value)
        assertEquals(60_000L, feed.poll())
        assertEquals(120_000L, feed.poll())
        assertEquals(300_000L, feed.poll())
        assertEquals(300_000L, feed.poll())
        server = FakeShareServer(port, clock = { now }).also { it.entries += day(t0 + 5 * min, hours = 1) }.start()
        server.sessions.clear()
        feed.poll()
        assertEquals(FeedState.WORKING, feed.state.value)
        assertEquals(t0 + 5 * min, store.latest()!!.timeMs)
    }

    @Test fun `server errors say Dexcom is not answering`() {
        server.entries += day(t0, hours = 1)
        signIn()
        server.failAll = true
        assertEquals(30_000L, feed.poll())
        assertEquals(FeedState.DEXCOM_NOT_ANSWERING, feed.state.value)
        server.failAll = false
        server.garbleReads = true
        feed.poll()
        assertEquals(FeedState.DEXCOM_NOT_ANSWERING, feed.state.value)
        server.garbleReads = false
        feed.poll()
        assertEquals(FeedState.WORKING, feed.state.value)
    }

    @Test fun `no readings in Share says so`() {
        assertEquals(FeedState.NO_READINGS, signIn())
        assertEquals(ShareFeed.SLOWEST_MS, feed.poll())
    }

    @Test fun `asks just after the next reading is due, then more slowly`() {
        server.entries += day(t0, hours = 1)
        signIn()
        now = t0 + 1 * min
        assertEquals(4 * min + ShareFeed.SHARE_DELAY_MS, feed.poll())
        now = t0 + 5 * min + ShareFeed.SHARE_DELAY_MS + 1
        assertEquals(30_000L, feed.poll())
        now += 5 * min
        assertEquals(60_000L, feed.poll())
        now += 20 * min
        assertEquals(120_000L, feed.poll())
        now += 60 * min
        assertEquals(ShareFeed.SLOWEST_MS, feed.poll())
    }

    @Test fun `the sign-in is stored encrypted and survives a restart`() {
        server.entries += day(t0, hours = 1)
        signIn()
        val bytes = String(loginFile.readBytes(), Charsets.ISO_8859_1)
        assertFalse(bytes.contains(server.password))
        assertFalse(bytes.contains(server.username))
        val again = newFeed()
        assertEquals(FeedState.WORKING, again.state.value)
        now += 5 * min
        assertNotNull(again.poll())
        assertEquals(1, server.loginByIdCalls)
    }

    @Test fun `a sign-in that cannot be decrypted is a sign-out`() {
        signIn()
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val feed2 = ShareFeed(ReadingStore(context, "test-readings.db") { now }, LoginStore(loginFile) { otherKey },
            ShareClient(server.baseUrl), { now })
        assertEquals(FeedState.SIGNED_OUT, feed2.state.value)
    }

    @Test fun `signing out forgets the sign-in and the readings`() {
        server.entries += day(t0, hours = 1)
        signIn()
        feed.signOut()
        assertFalse(loginFile.exists())
        assertNull(store.latest())
        assertEquals(FeedState.SIGNED_OUT, feed.state.value)
        assertNull(feed.poll())
    }

    @Test fun `signing out during a stuck ask takes effect at once and drops the ask's answer`() {
        server.entries += day(t0, hours = 1)
        signIn()
        val held = java.util.concurrent.CountDownLatch(1)
        server.holdReads = held
        now += 5 * min
        val reads = server.readCalls
        val asking = kotlin.concurrent.thread { feed.poll() }
        try {
            while (server.readCalls == reads) Thread.sleep(5) // the ask is waiting on Share
            val started = System.nanoTime()
            feed.signOut()
            assertTrue("sign-out waited behind the ask", System.nanoTime() - started < 500_000_000L)
            assertEquals(FeedState.SIGNED_OUT, feed.state.value)
            assertNull(store.changes.value)
            assertNull(feed.username.value)
            assertFalse(loginFile.exists())
            assertNull(store.latest())
        } finally {
            held.countDown()
            asking.join()
        }
        // The ask's answer came after the sign-out and changed nothing.
        assertEquals(FeedState.SIGNED_OUT, feed.state.value)
        assertNull(store.latest())
        assertNull(store.changes.value)
        assertFalse(loginFile.exists())
        assertNull(feed.nextAskMs)
    }

    @Test fun `the username is known without decrypting the stored sign-in`() {
        server.entries += day(t0, hours = 1)
        signIn()
        var decrypts = 0
        val again = ShareFeed(ReadingStore(context, "test-readings.db") { now }, LoginStore(loginFile) { decrypts++; key },
            ShareClient(server.baseUrl), { now })
        val opened = decrypts
        repeat(5) { assertEquals(server.username, again.username.value) }
        assertEquals(opened, decrypts)
        again.signOut()
        assertNull(again.username.value)
        again.signIn(ShareServer.US, server.username, server.password)
        assertEquals(server.username, again.username.value)
    }

    @Test fun `an unknown answer to a sign-in stops and is never asked again`() {
        server.entries += day(t0, hours = 1)
        server.signInAnswer = 500 to """{"Code":"SomethingNew","Message":"made-up","TypeName":"FaultException"}"""
        assertEquals(FeedState.SIGN_IN_REFUSED, signIn())
        assertNull(feed.poll())
        assertNull(newFeed().poll())
        assertEquals(1, server.authenticateCalls + server.loginByIdCalls)
    }

    @Test fun `a 4xx or a web page in answer to a sign-in stops too`() {
        for (answer in listOf(403 to "", 200 to "<html>Maintenance</html>")) {
            server.stop()
            setUp()
            server.signInAnswer = answer
            assertEquals(FeedState.SIGN_IN_REFUSED, signIn())
            assertNull(feed.poll())
            assertEquals(1, server.authenticateCalls + server.loginByIdCalls)
        }
    }

    @Test fun `a sign-in with no internet is tried again`() {
        server.stop()
        assertEquals(FeedState.NO_INTERNET, signIn())
        assertNotNull(feed.poll())
        assertEquals(FeedState.NO_INTERNET, feed.state.value)
    }

    @Test fun `a refusal that cannot be saved still stops, and the sign-in is deleted`() {
        server.entries += day(t0, hours = 1)
        signIn()
        File(loginFile.path + ".tmp").mkdirs() // saving now fails
        server.expireSessions()
        server.locked = true
        now += 5 * min
        assertNull(feed.poll())
        val calls = server.authenticateCalls + server.loginByIdCalls
        assertNull(feed.poll())
        assertFalse(loginFile.exists())
        assertEquals(FeedState.SIGNED_OUT, newFeed().state.value)
        assertNull(newFeed().poll())
        assertEquals(calls, server.authenticateCalls + server.loginByIdCalls)
        File(loginFile.path + ".tmp").delete()
    }

    @Test fun `switching accounts drops the old account's reading`() {
        server.entries += day(t0, hours = 1)
        signIn()
        assertNotNull(store.changes.value)
        feed.signIn(ShareServer.US, "someone-else", "made-up-other-password")
        assertNull(store.changes.value)
    }

    /** Polls as the app does, for [hours], while Share gets a reading every five minutes by its own clock. */
    private fun runFor(hours: Int, serverAhead: Long) {
        server.clock = { now + serverAhead }
        val end = now + hours * 60 * min
        var next = server.entries.maxOf { it.timeMs } + 5 * min
        while (true) {
            while (next <= now + serverAhead) { server.entries += FakeShareServer.Entry(next, 120); next += 5 * min }
            val wait = feed.poll()!!
            if (now >= end) return
            now += wait
        }
    }

    @Test fun `a phone clock ten minutes slow loses no readings`() {
        now = t0
        server.clock = { now + 10 * min }
        server.entries += day(t0 + 10 * min, hours = 1)
        signIn()
        runFor(hours = 3, serverAhead = 10 * min)
        val held = store.since(0).map { it.timeMs }
        // The store takes readings up to a minute past the phone's clock; later ones come once it catches up.
        val expected = server.entries.map { it.timeMs }.filter { it <= now + min }.sorted()
        assertEquals(expected, held)
    }

    @Test fun `a phone clock ten minutes fast loses no readings`() {
        now = t0
        server.clock = { now - 10 * min }
        server.entries += day(t0 - 10 * min, hours = 1)
        signIn()
        runFor(hours = 3, serverAhead = -10 * min)
        assertEquals(server.entries.map { it.timeMs }.sorted(), store.since(0).map { it.timeMs })
    }

    @Test fun `a malformed reading is skipped and the rest are kept`() {
        server.entries += day(t0, hours = 1)
        server.malformed += org.json.JSONObject().put("Value", 120) // no time
        server.malformed += org.json.JSONObject().put("WT", "Date(${t0 - 2 * min})").put("Value", "abc")
        server.malformed += "not a reading"
        assertEquals(FeedState.WORKING, signIn())
        assertEquals(12, store.since(0).size)
        assertEquals(3, feed.skippedReadings)
    }

    @Test fun `a session code in answer to a sign-in is a refusal`() {
        for (code in ShareClient.SESSION_CODES) {
            server.stop()
            setUp()
            server.signInAnswer = 500 to """{"Code":"$code","Message":"made-up","TypeName":"FaultException"}"""
            assertEquals(FeedState.SIGN_IN_REFUSED, signIn())
            assertNull(feed.poll())
            assertEquals(1, server.authenticateCalls + server.loginByIdCalls)
        }
    }

    @Test fun `a redirect in answer to a sign-in is a refusal and is not followed`() {
        server.redirectSignIns = true
        assertEquals(FeedState.SIGN_IN_REFUSED, signIn())
        assertNull(feed.poll())
        assertEquals(1, server.authenticateCalls)
    }

    @Test fun `after a timeout the password is sent once more, not twice`() {
        server.entries += day(t0, hours = 1)
        server.delayNextLoginByIdMs = 2_000
        assertEquals(FeedState.DEXCOM_NOT_ANSWERING, signIn())
        assertNotNull(feed.poll())
        assertEquals(FeedState.WORKING, feed.state.value)
        assertEquals(1, server.authenticateCalls)
        assertEquals(2, server.loginByIdCalls)
    }

    @Test fun `every state that ends the asks is a stopped state`() {
        assertEquals(
            setOf(FeedState.SIGNED_OUT, FeedState.WRONG_PASSWORD, FeedState.ACCOUNT_LOCKED, FeedState.SIGN_IN_REFUSED),
            FeedState.entries.filter { it.stopped }.toSet(),
        )
    }

    @Test fun `the password never shows in the sign-in's text form`() {
        val login = com.harmonichq.glucose.share.Login(ShareServer.US, "made-up-user", "made-up-password")
        assertFalse(login.toString().contains("made-up-password"))
        assertFalse(login.toString().contains("made-up-user"))
    }
}
