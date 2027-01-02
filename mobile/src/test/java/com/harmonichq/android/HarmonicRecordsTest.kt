package com.harmonichq.android

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.JsonParser
import com.harmonichq.sync.Query
import com.harmonichq.sync.RecordSync
import com.harmonichq.sync.Records
import com.harmonichq.sync.RecordsServer
import com.harmonichq.ui.meals.BarcodeScanner
import com.harmonichq.ui.meals.Scan
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPInputStream
import javax.crypto.KeyGenerator

/** The app's side of his records server (#438), over a made-up one, a made-up code and a history of one reading. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HarmonicRecordsTest {
    @get:Rule
    val dir = TemporaryFolder()

    private val key = "k".repeat(43)
    private val code = "harmonic-records-1 https://records.example.com $key"
    private val sealing = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val kept by lazy { RecordsPairing(dir.root) { sealing } }
    private val marks = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences(HarmonicRecords.MARKS, Context.MODE_PRIVATE)
    private val writes = MutableStateFlow(0L)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var now = Instant.parse("2026-03-14T12:00:00Z")
    private var scanned: Scan = Scan.Code(code)
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var status = 200

    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            val body = ByteArray(session.headers["content-length"]!!.toInt()).also { java.io.DataInputStream(session.inputStream).readFully(it) }
            val parts = JsonParser.parseString(GZIPInputStream(body.inputStream()).reader().readText()).asJsonObject["parts"].asJsonObject
            asked += "${session.headers["authorization"]} ${session.uri} ${parts.size() > 0}"
            val said = object : Response.IStatus { override fun getDescription() = "$status made-up"; override fun getRequestStatus() = status }
            return newFixedLengthResponse(said, "application/json", """{"lacking":[]}""")
        }
    }

    @Before fun start() { marks.edit().clear().commit(); server.start() }
    @After fun stop() { scope.cancel(); server.stop() }

    private val history = object : Records {
        override fun <T> read(work: (Query) -> T): T = work(Query { sql, _ -> if ("min(" in sql && "cgm_readings" in sql) listOf(listOf("2026-03-13 08:00:00")) else if ("min(" in sql) listOf(listOf(null)) else emptyList() })
    }

    private fun records(io: CoroutineScope = CoroutineScope(Dispatchers.Unconfined)) = HarmonicRecords(
        kept, marks, BarcodeScanner { it(scanned) },
        { RecordsServer("http://127.0.0.1:${server.listeningPort}", it.key) }, { RecordSync(history, dir.root, it) { now } }, writes, io, { it() }, { now },
    )

    @Test
    fun aScannedServerIsTriedThenKeptAndNotInTheClear() {
        val records = records()
        records.scan()
        assertEquals("records.example.com", records.state.server)
        assertEquals(listOf("Bearer $key /v1/offer false"), asked)
        assertEquals("records.example.com", records().state.server)
        val file = dir.root.listFiles()!!.single()
        assertEquals(RecordsPairing.FILE, file.name)
        file.readBytes().toString(Charsets.ISO_8859_1).let { assertFalse(key in it || "example" in it) }
        records.disconnect()
        assertNull(records.state.server)
        assertNull(kept.read())
    }

    @Test
    fun whatDoesNotConnectIsNotKeptAndSaysWhy() {
        val records = records()
        fun says(words: String?, scan: Scan) { scanned = scan; records.scan(); assertEquals(words, records.state.trouble); assertFalse(records.state.connecting); assertNull(kept.read()) }
        says(null, Scan.Closed)
        says("Scanner not ready", Scan.NotReady)
        says("Wrong code", Scan.Code("https://example.com"))
        says("Wrong code", Scan.Code(code.replace("https", "http")))
        status = 401
        says("Code expired", Scan.Code(code))
        status = 502
        says("Couldn't connect", Scan.Code(code))
        server.stop()
        says("Can't reach the server", Scan.Code(code))
    }

    @Test
    fun nothingIsSentUntilHeScansAndNothingAfterHeDisconnects() {
        val records = records(scope)
        scope.launch { records.follow() }
        writes.value++
        Thread.sleep(300)
        assertEquals(0, asked.size)
        records.scan()
        until { records.state.last != null }
        assertTrue(asked.any { it.endsWith("/v1/offer true") })
        records.disconnect()
        until { kept.read() == null }
        Thread.sleep(300)
        val before = asked.size
        writes.value++
        Thread.sleep(1_500)
        assertEquals(before, asked.size)
        assertNull(records.state.server)
    }

    @Test
    fun anEndedKeyAsksForANewCode() {
        val records = records(scope)
        records.scan()
        until { records.state.server != null }
        status = 401
        scope.launch { records.follow() }
        until { records.state.ended }
        assertEquals("Not connected. Scan a new code.", records.state.trouble)
        assertEquals("records.example.com", records.state.server)
        status = 200
        records.scan()
        until { records.state.last != null }
        assertFalse(records.state.ended)
    }

    @Test
    fun heCanSyncNow() {
        val records = records()
        records.scan()
        assertNull(records.state.last)
        records.sync()
        assertTrue(records.state.last != null && !records.state.syncing)
        server.stop()
        records.sync()
        assertEquals("Can't reach the server", records.state.trouble)
        assertFalse(records.state.syncing)
    }

    @Test
    fun aDayWithNothingSentIsLate() {
        records().scan()
        assertFalse(records().state.late)
        now += Duration.ofDays(1)
        assertTrue(records().state.late)
    }

    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) { check(System.nanoTime() < end) { "it did not happen" }; Thread.sleep(20) }
    }
}
