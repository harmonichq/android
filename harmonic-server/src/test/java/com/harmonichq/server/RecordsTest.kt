package com.harmonichq.server

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.harmonichq.analysis.day.dayShown
import com.harmonichq.analysis.insights.insightsShown
import com.harmonichq.analysis.overview.overviewCards
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.sync.FILES
import com.harmonichq.sync.Pairing
import com.harmonichq.sync.Pass
import com.harmonichq.sync.RecordSync
import com.harmonichq.sync.RecordsServer
import com.harmonichq.sync.SyncFailure
import com.harmonichq.sync.TABLES
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** The phone's sync against the real server, over HTTP, with made-up records, and what Claude is told of them. */
class RecordsTest {
    @get:Rule val dir = TemporaryFolder()
    private val log = StringBuffer()
    private var now = Phone.NOW
    private lateinit var store: Store
    private lateinit var http: RecordsHttp
    private lateinit var phone: Phone

    /** The phone's key and Claude's. */
    private lateinit var write: String
    private lateinit var read: String

    @Before fun start() {
        store = Store(File(dir.root, "records.sqlite"))
        http = serve()
        write = store.newKey(Who.PHONE)
        read = store.newKey(Who.CLAUDE)
        phone = Phone(File(dir.root, "phone"))
    }

    private fun serve() = RecordsHttp(store, 0, { now }) { log.append(it).append('\n') }

    @After fun stop() {
        phone.close()
        http.close()
        store.close()
    }

    private fun sync(of: Phone = phone, all: Boolean = true, port: Int = http.port, key: String = write) = RecordSync(of, of.folder, RecordsServer("http://127.0.0.1:$port", key)) { now }.pass(all)
    private fun sent(of: Phone = phone, all: Boolean = true) = (sync(of, all) as Pass.Done).sent
    private fun here(sql: String) = store.read { it.rows(sql, emptyList()) }
    private fun replaced(source: String) = here("SELECT row FROM replaced_rows WHERE source = '$source' ORDER BY rowid").map { it[0] as String }
    private fun assertSame(of: Phone) {
        for (table in TABLES) {
            val sql = "SELECT ${table.columns.keys.joinToString()} FROM ${table.name} ORDER BY ${table.key.joinToString()}"
            assertEquals(table.name, of.rows(sql), here(sql))
        }
    }

    @Test fun everythingArrivesAndTheAnswersAreTheApps() {
        phone.live(40)
        assertTrue(sent() > 300)
        assertSame(phone)
        for (table in TABLES) assertTrue("no made-up rows of ${table.name}", here("SELECT 1 FROM ${table.name} LIMIT 1").isNotEmpty())
        assertEquals(
            listOf("harmonic-control-iq/changes.jsonl" to 1L, "harmonic-decisions" to 4L, "harmonic-meals/runs.jsonl" to 1L, "harmonic-prebolus/runs.jsonl" to 1L, "harmonic-suggestions/runs.jsonl" to 2L),
            here("SELECT file, count(*) FROM record_lines GROUP BY file ORDER BY file").map { it[0] to it[1] },
        )
        val own = Rows { sql, args -> phone.rows(sql, args) }
        assertEquals(json(dayShown(own, LocalDate.of(2026, 5, 20).toEpochDay()), compact = true), call("day", "date" to "2026-05-20"))
        assertEquals(json(overviewCards(own), compact = true), call("overview"))
        assertEquals(json(insightsShown(own), compact = true), call("insights"))
        assertTrue(here("SELECT * FROM replaced_rows").isEmpty())
    }

    @Test fun aSecondPassSendsNothing() {
        phone.live(40)
        sent()
        assertEquals(0, sent())
        assertEquals(0, sent(all = false))
    }

    @Test fun whatChangedMovedOrWentIsRightAfterTheNextPass() {
        phone.live(40)
        sent()
        phone.run("UPDATE bolus_events SET insulin = 3.25 WHERE seq_num = (SELECT max(seq_num) FROM bolus_events)")
        phone.run("UPDATE basal_events SET t = datetime(t, '-1 day') WHERE seq_num = (SELECT max(seq_num) FROM basal_events)")
        phone.run("DELETE FROM guidance_preferences")
        phone.run("DELETE FROM carb_entries WHERE id = (SELECT max(id) FROM carb_entries)")
        phone.write("harmonic-decisions/2026-05-25.jsonl", Phone.decision("2026-05-25T18:00:01Z"), Phone.decision("2026-05-25T18:05:01Z"))
        assertEquals(6, sent(all = false))
        assertSame(phone)
        assertEquals(0, sent())
        phone.run("DELETE FROM carb_entries WHERE id = 1")
        phone.run("DELETE FROM cgm_readings WHERE t < '2026-05-01'")
        sent(all = false)
        assertNotEquals(phone.rows("SELECT count(*) FROM cgm_readings"), here("SELECT count(*) FROM cgm_readings"))
        sent()
        // Before the first record that the phone has, nothing was offered: that is how a new phone looks.
        assertEquals(0, sent())
    }

    /** A day is compressed once it is over, and its lines are the same. */
    @Test fun aDayOfDecisionsThatIsCompressedIsNotSentAgain() {
        phone.live(3)
        sent()
        File(phone.folder, "harmonic-decisions/2026-05-25.jsonl").delete()
        phone.write("harmonic-decisions/2026-05-25.jsonl.gz", Phone.decision("2026-05-25T18:00:01Z"))
        assertEquals(0, sent())
    }

    /** A full disk can leave a day empty or cut short. */
    @Test fun aDamagedDayOfDecisionsStopsNothing() {
        phone.live(3)
        sent()
        val day = File(phone.folder, "harmonic-decisions/2026-05-24.jsonl.gz")
        val whole = day.readBytes()
        for (damaged in listOf(whole.copyOf(whole.size / 2), ByteArray(0))) for (all in listOf(true, false)) {
            day.writeBytes(damaged)
            phone.run("UPDATE focus SET lever = lever || '0'")
            assertEquals("the whole tables still go", 1, sent(all = all))
            assertEquals("none of what was there went", emptyList<String>(), replaced("harmonic-decisions"))
        }
        day.writeBytes(whole)
        assertEquals(0, sent())
    }

    @Test fun aPassCutOffAnywhereIsCompletedByTheNext() {
        phone.live(5)
        var cuts = 0
        while (CutOff(http.port, after = cuts * 1_500).use { sync(port = it.port) } == Pass.Stopped(SyncFailure.CantReach)) cuts++
        assertTrue("$cuts", cuts > 10)
        sent()
        assertSame(phone)
        assertTrue(here("SELECT * FROM replaced_rows").isEmpty())
    }

    @Test fun anEmptyPhoneLeavesTheRecordsAsTheyWere() {
        phone.live(5)
        sent()
        Phone(File(dir.root, "empty")).use { assertEquals(Pass.NoHistory, sync(it)) }
        assertSame(phone)
    }

    @Test fun aRestoredPhoneTakesNothingAway() {
        phone.live(20)
        sent()
        val gone = phone.rows("SELECT * FROM cgm_readings WHERE t >= '2026-05-15' AND t < '2026-05-17' ORDER BY t")
        phone.run("DELETE FROM cgm_readings WHERE t >= '2026-05-15' AND t < '2026-05-17'")
        phone.run("UPDATE cgm_readings SET bg = 300.0 WHERE t = '2026-05-18 12:00:00'")
        sent()
        assertSame(phone)
        assertEquals(gone.size + 1, replaced("cgm_readings").size)
        assertEquals(gone.map { it[0] }, replaced("cgm_readings").dropLast(1).map { JsonParser.parseString(it).asJsonArray[0].asString })
        assertEquals(0, sent())
    }

    /** A phone that starts again numbers its carb entries from 1, and 1 is the server's entry of the month before. */
    @Test fun aWipedPhoneTakesNothingAway() {
        phone.live(40)
        sent()
        val before = phone.rows("SELECT id, t FROM carb_entries ORDER BY id")
        Phone(File(dir.root, "wiped")).use { wiped ->
            wiped.run("INSERT INTO cgm_readings VALUES ('2026-05-25 12:00:00', 99.0, 'EGV')")
            wiped.run("INSERT INTO carb_entries VALUES (1, '2026-05-25 12:00:00', 20.0, 'exact', 'manual', NULL, '2026-05-25 12:00:00')")
            sent(wiped)
            assertEquals(0, sent(wiped))
            assertEquals(0, sent(wiped, all = false))
        }
        assertEquals(listOf(listOf<Any?>("2026-05-25 12:00:00", 20.0)), here("SELECT t, grams FROM carb_entries WHERE t >= '2026-05-01'"))
        assertTrue("April's are still there", here("SELECT 1 FROM carb_entries WHERE t < '2026-05-01'").isNotEmpty())
        val kept = replaced("carb_entries").map { JsonParser.parseString(it).asJsonArray }.map { listOf<Any?>(it[0].asLong, it[1].asString) }
        val all = kept + here("SELECT id, t FROM carb_entries WHERE t < '2026-05-01'")
        assertEquals(before.toSet(), all.toSet())
        assertEquals("the reused number's own row among them", before[0], kept.single { it[0] == 1L })
        assertEquals("the day's earlier readings are kept, too", phone.rows("SELECT count(*) FROM cgm_readings"), listOf(listOf<Any?>(here("SELECT count(*) FROM cgm_readings").single()[0] as Long - 1 + replaced("cgm_readings").size)))
    }

    /** A server that lost its file is given everything again. */
    @Test fun aServerWithNothingIsGivenItAll() {
        phone.live(5)
        sent()
        http.close()
        store.close()
        dir.root.listFiles()!!.filter { it.name.startsWith("records.sqlite") }.forEach { it.delete() }
        store = Store(File(dir.root, "records.sqlite"))
        http = serve()
        assertEquals("its keys went with the file", Pass.Stopped(SyncFailure.KeyRefused), sync())
        write = store.newKey(Who.PHONE)
        sent()
        assertSame(phone)
    }

    @Test fun nothingIsSentThatIsNotOnTheList() {
        phone.live(5)
        sent()
        assertEquals(listOf("harmonic-suggestions/runs.jsonl", "harmonic-prebolus/runs.jsonl", "harmonic-control-iq/changes.jsonl", "harmonic-meals/runs.jsonl", "harmonic-decisions"), FILES.map { it.name })
        val never = setOf("credentials", "fetch_status", "plan_draft", "follow_up_requests")
        val sent = TABLES.map { it.name }.toSet()
        assertEquals("a table is neither on the list nor kept off it", phone.tables().toSet() - never, sent)
        for (table in TABLES) assertEquals(table.name, phone.rows("SELECT name FROM pragma_table_info('${table.name}')").map { it[0] }, table.columns.keys.toList())
        // Every cell the server has, in any table, and every file's name.
        val text = here("SELECT name FROM sqlite_master WHERE type = 'table'").joinToString { (name) -> "${here("SELECT * FROM $name")}" }
        for (secret in listOf("made-up-sign-in", "made-up-error", "made-up-request", "harmonic-tuning")) assertFalse(secret, secret in text)
        assertTrue("Made-up soup" in text)
    }

    @Test fun eachKeyDoesItsOwnPartAndNoOther() {
        phone.live(3)
        assertEquals(Pass.Stopped(SyncFailure.KeyRefused), sync(key = read))
        assertEquals(Pass.Stopped(SyncFailure.KeyRefused), sync(key = "wrong"))
        assertEquals(Pass.Stopped(SyncFailure.KeyRefused), sync(key = "no\nheader"))
        assertTrue(here("SELECT * FROM cgm_readings").isEmpty())
        val list = """{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""
        val refused = listOf(write, "wrong", "", null).map { key -> post("/mcp", list, key).let { Triple(it.statusCode(), it.body(), it.headers().map().keys) } }
        assertEquals(1, refused.toSet().size)
        assertEquals(401, refused[0].first)
        assertEquals(refused[0].second, post("/v1/offer", "{}", read).body())
        assertEquals(200, post("/mcp", list, read).statusCode())
        assertEquals(403, post("/mcp", list, read, "Origin" to "https://example.com").statusCode())
    }

    @Test fun beforeAnyKeyIsMadeNoneIsTaken() {
        Store(File(dir.root, "new.sqlite")).use { new ->
            for (who in Who.values()) for (key in listOf("", "x", write)) assertFalse(new.isKey(key, who))
        }
    }

    /** As it goes at his home: the server draws the code, the phone reads it off the screen and syncs, and a phone paired before is shut out. */
    @Test fun aPhoneIsPairedByTheCodeOnTheScreen() {
        phone.live(3)
        sent()
        val new = Pairing("https://records.example.com", store.newKey(Who.PHONE))
        val scanned = Pairing.of(read(drawn(new.code)))!!
        assertEquals(new.address to new.key, scanned.address to scanned.key)
        assertEquals(Pass.Stopped(SyncFailure.KeyRefused), sync())
        assertEquals(Pass.Done(0), sync(key = scanned.key))
        assertFalse(new.key in "$new")
        assertTrue("Claude's is another", "minutes_ago" in call("status"))
        for (other in listOf("", "4006381333931", "https://example.com", "harmonic-records-1 http://records.example.com ${new.key}", "harmonic-records-1 https://records.example.com short", "harmonic-records-2 https://records.example.com ${new.key}")) assertNull(other, Pairing.of(other))
        assertTrue("the server has no key", here("SELECT * FROM access").none { new.key in "$it" })
    }

    /** What a camera reads off the [drawn] code. */
    private fun read(drawn: String): String {
        val lines = drawn.lines().map { Regex("\u001b\\[[0-9;]*m").replace(it, "") }
        val wide = lines[0].length * 4
        val dark = { x: Int, y: Int -> lines[y / 8][x / 4].let { it == '█' || it == if (y / 4 % 2 == 0) '▀' else '▄' } }
        val picture = RGBLuminanceSource(wide, lines.size * 8, IntArray(wide * lines.size * 8) { if (dark(it % wide, it / wide)) 0 else 0xFFFFFF })
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(picture))).text
    }

    @Test fun nothingElseIsAnswered() {
        assertEquals(listOf(200, 404, 404, 405, 405), listOf("/healthz", "/", "/healthz/x", "/v1/offer", "/v1/parts").map { send("GET", it, null, read).statusCode() })
        assertEquals(listOf(405, 405), listOf("GET", "DELETE").map { send(it, "/mcp", null, read).statusCode() })
        fun offer(body: String) = post("/v1/offer", body, write).statusCode()
        assertEquals(listOf(400, 400, 409, 400), listOf("", "[]", """{"format":99,"parts":{}}""", """{"format":1}""").map(::offer))
        for (part in listOf("credentials", "credentials/2026-05-25", "cgm_readings", "cgm_readings/x", "cgm_readings/2026-05", "focus/2026-05-25", "harmonic-bolus/requests.log/2026-05-25", "harmonic-decisions/2026-05-25")) {
            assertEquals(part, 400, offer("""{"format":1,"parts":{"$part":"x"}}"""))
        }
        fun take(part: String, vararg lines: String) = post("/v1/parts", JsonObject().apply {
            addProperty("format", 1)
            add("parts", JsonObject().apply { add(part, com.google.gson.JsonArray().apply { lines.forEach(::add) }) })
        }.toString(), write).statusCode()
        assertEquals("a row of another day", 400, take("cgm_readings/2026-05-25", """["2026-05-24 08:00:00",100.0,"EGV"]"""))
        assertEquals("one key twice", 400, take("cgm_readings/2026-05-25", """["2026-05-25 08:00:00",100.0,"EGV"]""", """["2026-05-25 08:00:00",101.0,"EGV"]"""))
        assertEquals("no key", 400, take("focus", """[null,"a","b","c"]"""))
        assertEquals("a line of another hour", 400, take("harmonic-decisions/2026-05-25T18", Phone.decision("2026-05-25T19:00:00Z")))
        assertTrue("none of it was kept", here("SELECT 1 FROM cgm_readings UNION SELECT 1 FROM focus UNION SELECT 1 FROM sync_parts").isEmpty())
    }

    /** What makes a request too big is counted after it is unpacked, too. */
    @Test fun aRequestThatUnpacksToTooMuchIsRefused() {
        val packed = java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { zip -> repeat(70) { zip.write(ByteArray(1_000_000)) } } }.toByteArray()
        assertTrue(packed.size < 100_000)
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${http.port}/v1/parts")).header("Authorization", "Bearer $write").header("Content-Encoding", "gzip")
        assertEquals(413, CLIENT.send(request.POST(HttpRequest.BodyPublishers.ofByteArray(packed)).build(), HttpResponse.BodyHandlers.ofString()).statusCode())
    }

    @Test fun aQueryOnlyReads() {
        phone.live(3)
        sent()
        val answer = JsonParser.parseString(call("query", "sql" to "WITH x AS (SELECT max(t) AS t FROM cgm_readings) SELECT t AS newest FROM x")).asJsonObject
        assertEquals("""["newest"]""", "${answer["columns"]}")
        assertEquals("""[["2026-05-25 11:55:00"]]""", "${answer["rows"]}")
        val out = File(dir.root, "out.sqlite")
        for (sql in listOf(
            "DELETE FROM cgm_readings", "WITH x AS (SELECT 1) DELETE FROM cgm_readings", "WITH x AS (SELECT 1) INSERT INTO focus SELECT 9, 'a', 'b', 'c'", "PRAGMA query_only = 0", "ATTACH '$out' AS o",
            "VACUUM INTO '$out'", "DROP TABLE focus", "", "nonsense", "SELECT load_extension('x')", "SELECT writefile('$out', 'x')", "SELECT * FROM pragma_wal_checkpoint",
        )) assertTrue(sql, refused("query", "sql" to sql).isNotEmpty())
        call("query", "sql" to "SELECT 1; DELETE FROM cgm_readings")
        assertFalse(out.exists())
        assertSame(phone)
        val cut = JsonParser.parseString(call("query", "sql" to "SELECT t FROM cgm_readings UNION ALL SELECT t FROM iob_events")).asJsonObject
        assertEquals(1000, cut["rows"].asJsonArray.size())
        assertTrue(cut["more_rows_left_out"].asBoolean)
    }

    @Test fun aQueryThatNeverEndsIsStopped() {
        val from = System.nanoTime()
        val words = refused("query", "sql" to "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n) SELECT count(*) FROM n")
        assertEquals("The query ran for more than 5 seconds", words)
        assertTrue(Duration.ofNanos(System.nanoTime() - from) < Duration.ofSeconds(20))
    }

    /** One call of a function in SQLite cannot be stopped, and the text of many rows could fill the server's memory. */
    @Test fun aHeavyQueryLeavesTheServerWorking() {
        val endless = "SELECT instr(replace(hex(zeroblob(20000000)),'0','a'), replace(hex(zeroblob(10000000)),'0','a')||'b')"
        List(8) { thread { refused("query", "sql" to endless) } }.forEach { it.join(20_000); assertFalse("a query is still running", it.isAlive) }
        val many = JsonParser.parseString(call("query", "sql" to "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n) SELECT hex(zeroblob(100000)) FROM n")).asJsonObject
        assertTrue(many["rows"].asJsonArray.size() in 1..2)
        assertTrue(many["more_rows_left_out"].asBoolean)
        phone.live(1)
        sent()
    }

    @Test fun statusSaysHowOldEverythingIs() {
        assertEquals("null", "${JsonParser.parseString(call("status")).asJsonObject["glucose"]}")
        phone.live(3)
        sent()
        now = Phone.NOW.plusSeconds(600)
        val status = JsonParser.parseString(call("status")).asJsonObject
        assertEquals(15, status["glucose"].asJsonObject["minutes_ago"].asInt)
        assertEquals("2026-05-25 11:55:00", status["insulin_on_board"].asJsonObject["time"].asString)
        assertEquals(4.5, status["last_bolus"].asJsonObject["units"].asDouble, 0.0)
        assertEquals(15.0, status["last_carbs_logged"].asJsonObject["grams"].asDouble, 0.0)
        assertEquals("${Phone.NOW}", status["last_sync_utc"].asString)
    }

    @Test fun decisionsAreFoundByThePhonesClockOrByAnOffset() {
        phone.live(3)
        sent()
        val here = JsonParser.parseString(call("decisions", "from" to "2026-05-24T03:00", "to" to "2026-05-24T05:00")).asJsonArray
        assertEquals(listOf("2026-05-24T10:00:01Z", "2026-05-24T10:05:01Z"), here.map { it.asJsonObject["at"].asString })
        assertEquals("THREW", here[0].asJsonObject["silence"].asString)
        assertEquals(here, JsonParser.parseString(call("decisions", "from" to "2026-05-24T10:00:00Z", "to" to "2026-05-24T07:00:00-05:00")))
        val whole = JsonParser.parseString(call("decisions", "from" to "2026-05-24T10:00:00Z", "to" to "2026-05-24T10:01:00Z", "whole" to true)).asJsonArray
        assertEquals(JsonParser.parseString(Phone.decision("2026-05-24T10:00:01Z")), whole.single())
        assertEquals("Ask for up to a day at a time", refused("decisions", "from" to "2026-05-20", "to" to "2026-05-24T05:00").let { if ("ISO" in it) "Ask for up to a day at a time" else it })
        assertEquals("Ask for up to a day at a time", refused("decisions", "from" to "2026-05-20T00:00", "to" to "2026-05-24T05:00"))
        assertEquals("date is a day, as 2026-05-25", refused("day", "date" to "yesterday"))
        assertEquals("date is missing", refused("day"))
    }

    /** As Claude Code 2.1 does it: it asks for the next version first, then opens as of 2025-11-25. */
    @Test fun aClientConnects() {
        val probe = post("/mcp", """{"jsonrpc":"2.0","id":0,"method":"server/discover","params":{}}""", read)
        assertEquals(400, probe.statusCode())
        val opened = ask("initialize", """{"protocolVersion":"2025-11-25","capabilities":{}}""")
        assertEquals("2025-11-25", opened["protocolVersion"].asString)
        assertEquals("2025-11-25", ask("initialize", """{"protocolVersion":"2099-01-01"}""")["protocolVersion"].asString)
        val told = post("/mcp", """{"jsonrpc":"2.0","method":"notifications/initialized"}""", read)
        assertEquals(202 to "", told.statusCode() to told.body())
        val tools = ask("tools/list")["tools"].asJsonArray.map { it.asJsonObject }
        assertEquals(listOf("status", "day", "overview", "insights", "decisions", "query"), tools.map { it["name"].asString })
        assertTrue(tools.all { it["annotations"].asJsonObject["readOnlyHint"].asBoolean })
        assertEquals("""["from","to"]""", "${tools[4]["inputSchema"].asJsonObject["required"]}")
    }

    @Test fun theLogHasNothingOfHisRecords() {
        phone.live(3)
        sent()
        call("day", "date" to "2026-05-24")
        call("query", "sql" to "SELECT note FROM carb_entries")
        post("/made-up-path?key=$read", "made-up-body", read)
        assertTrue("POST /v1/parts 200" in log && "POST /mcp 200" in log && "POST other 404" in log)
        for (word in listOf(read, write, "made-up", "SELECT", "cgm", "2026-05-24", "made up")) assertFalse(word, word in log)
    }

    private fun send(method: String, path: String, body: String?, key: String?, vararg headers: Pair<String, String>): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${http.port}$path")).method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
        key?.let { request.header("Authorization", "Bearer $it") }
        headers.forEach { (name, value) -> request.header(name, value) }
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun post(path: String, body: String, key: String?, vararg headers: Pair<String, String>) = send("POST", path, body, key, *headers)

    private fun ask(method: String, params: String = "{}"): JsonObject =
        JsonParser.parseString(post("/mcp", """{"jsonrpc":"2.0","id":7,"method":"$method","params":$params}""", read).body()).asJsonObject.also { assertEquals(7, it["id"].asInt) }["result"].asJsonObject

    private fun answer(tool: String, arguments: Array<out Pair<String, Any>>): Pair<Boolean, String> {
        val asked = JsonObject().apply {
            addProperty("name", tool)
            add("arguments", JsonObject().apply { arguments.forEach { (name, value) -> if (value is Boolean) addProperty(name, value) else addProperty(name, value as String) } })
        }
        return ask("tools/call", "$asked").let { it["isError"].asBoolean to it["content"].asJsonArray.single().asJsonObject["text"].asString }
    }

    private fun call(tool: String, vararg arguments: Pair<String, Any>) = answer(tool, arguments).also { assertFalse(it.second, it.first) }.second
    private fun refused(tool: String, vararg arguments: Pair<String, Any>) = answer(tool, arguments).also { assertTrue(it.second, it.first) }.second

    /** Stands before the server on [port] and hangs up for good once the phone has sent [after] bytes through it. */
    private class CutOff(to: Int, after: Int) : AutoCloseable {
        private val door = ServerSocket().apply { bind(InetSocketAddress("127.0.0.1", 0)) }
        private val left = AtomicInteger(after)
        val port get() = door.localPort

        init {
            thread(isDaemon = true) {
                while (true) {
                    val caller = try { door.accept() } catch (e: IOException) { break }
                    val server = Socket("127.0.0.1", to)
                    pass(caller, server) { left.addAndGet(-it) >= 0 }
                    pass(server, caller) { true }
                }
            }
        }

        private fun pass(from: Socket, into: Socket, goesOn: (Int) -> Boolean) = thread(isDaemon = true) {
            try {
                val some = ByteArray(500)
                while (true) {
                    val n = from.getInputStream().read(some)
                    if (n < 0 || !goesOn(n)) break
                    into.getOutputStream().write(some, 0, n)
                }
            } catch (e: IOException) {
                // The other side hung up.
            }
            from.close()
            into.close()
        }

        override fun close() = door.close()
    }

    private companion object {
        val CLIENT: HttpClient = HttpClient.newHttpClient()
    }
}
