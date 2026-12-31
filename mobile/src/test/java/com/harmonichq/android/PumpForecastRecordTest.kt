package com.harmonichq.android

import com.jwoglom.controlx2.db.historylog.HistoryLogDummyDao
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.controlx2.util.HistoryLogFetcher
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime

/**
 * The forecast record over made-up history rows: 120 cycles, five minutes apart.
 *
 * expected.json has a line per cycle: the inputs those rows should come to, worked out by hand from
 * the rules in docs/research/control-iq-forecast-model/README.md, and the forecasts that folder's
 * model.py gave for them. To make it again, give each line's tokens, insulin and carbs in order to
 * one model.Model().cycle(); the last two values it returns are in30 and in15.
 */
@RunWith(RobolectricTestRunner::class)
class PumpForecastRecordTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val sid = 164
    private val rows = mutableListOf<HistoryLogItem>()
    private val cycleSeqs = mutableListOf<Long>()
    private val expected = javaClass.getResourceAsStream("/pump-forecast-record/expected.json")!!
        .reader().use { JSONArray(it.readText()) }
    private val file by lazy { File(folder.root, "harmonic-forecast/pump-forecast.jsonl") }

    private val warnings = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            if (priority >= android.util.Log.WARN) warnings += message
        }
    }

    @Before
    fun plant() = Timber.plant(tree)

    @After
    fun uproot() = Timber.uproot(tree)

    // The made-up rows

    private fun timeOf(cycle: Int) = 500_000_000L + 300 * cycle
    private fun glucose(cycle: Int) = 100 + (cycle * 7) % 60

    private fun row(typeId: Int, time: Long, body: ByteBuffer.() -> Unit) {
        val seq = 1000L + rows.size
        val cargo = ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(typeId.toShort()).putInt(time.toInt()).putInt(seq.toInt())
        cargo.body()
        rows += HistoryLogItem(seq, sid, typeId, cargo.array(), time, LocalDateTime.now())
    }

    private fun ByteBuffer.shorts(vararg values: Int) = values.forEach { putShort(it.toShort()) }

    private fun reading(time: Long, mgdl: Int, sensorTime: Long, typeId: Int = 399) =
        row(typeId, time) { shorts(0, 0, 0, mgdl); putInt(sensorTime.toInt()) }

    /** The cycles whose basal record has no programmed rate: 65535. */
    private var noRateAt = emptySet<Long>()
    private fun basal(time: Long, milliunits: Int) = row(279, time) { shorts(0, 0, milliunits, if (time in noRateAt) 65535 else 800) }

    private fun bolus(time: Long, id: Int, carbs: Int, delivered: Float, requested: Float) {
        row(64, time - 60) { shorts(id, 0, carbs) }
        row(20, time) { shorts(3, id); putFloat(1f); putFloat(delivered); putFloat(requested) }
    }

    private fun pumpIn30(cycle: Int) = 120 + cycle / 100.0
    private fun pumpIn15(cycle: Int) = 110 + cycle / 100.0

    private fun cycle(i: Int, before: (Int) -> Unit) {
        before(i)
        cycleSeqs += 1000L + rows.size
        row(227, timeOf(i)) { shorts(0, 0, 12_000 + i) }
        row(327, timeOf(i) + 1) { shorts(0, 0, 11_000 + i) }
    }

    private fun aReading(i: Int) = reading(timeOf(i) - 140, glucose(i), timeOf(i) - 150)

    /** A reading every cycle but for what the names say. */
    private fun storeCycles() {
        basal(timeOf(0) - 200, 800)
        for (i in 0 until 120) cycle(i) {
            when (i) {
                97, 98 -> {} // a gap in the readings
                103 -> {}
                104 -> { // the reading missing from the last cycle arrives after this one's
                    aReading(104)
                    reading(timeOf(104) - 130, glucose(103), timeOf(103) - 150)
                }
                106 -> { // a reading under a minute newer than the last one used
                    reading(timeOf(106) - 290, 300, timeOf(105) - 120)
                    aReading(106)
                }
                108 -> reading(timeOf(108) - 140, 300, timeOf(108) - 150, typeId = 428) // rejected
                else -> aReading(i)
            }
            when (i) {
                95 -> basal(timeOf(94) + 60, 1100)
                100 -> basal(timeOf(99) + 120, 800)
                101 -> bolus(timeOf(101) - 30, id = 7, carbs = 40, delivered = 2f, requested = 5f)
                112 -> bolus(timeOf(112) - 30, id = 8, carbs = 30, delivered = 0f, requested = 0f)
            }
        }
        row(16, timeOf(119) + 60) {} // any later record: the last cycle's are all stored
    }

    // What the record makes of them

    private var scheduled: (Long) -> Double? = { null }

    private fun record(stored: List<HistoryLogItem>, pumpSid: Int = sid) =
        PumpForecastRecord(HistoryLogRepo(HistoryLogDummyDao(stored.toMutableList())), pumpSid, file) { scheduled(it) }

    private fun PumpForecastRecord.updateNow(askedFrom: Long = rows.first().seqId) = runBlocking { update(askedFrom) }

    private fun update(stored: List<HistoryLogItem> = rows, pumpSid: Int = sid) = record(stored, pumpSid).updateNow()

    private fun lines() = file.readLines().map { JSONObject(it) }

    private fun assertExpected(lines: List<JSONObject>) {
        assertEquals(cycleSeqs, lines.map { it.getLong("seq") })
        lines.forEachIndexed { i, line ->
            val want = expected.getJSONObject(i)
            assertEquals("30-minute forecast, cycle $i", want.getDouble("in30"), line.getDouble("in30"), 1e-9)
            assertEquals("15-minute forecast, cycle $i", want.getDouble("in15"), line.getDouble("in15"), 1e-9)
        }
    }

    @Test
    fun eachCyclesForecastsAreTheReferencesBesideThePumps() {
        storeCycles()
        update()

        val lines = lines()
        assertExpected(lines)
        lines.forEachIndexed { i, line ->
            assertEquals(timeOf(i), line.getLong("pumpTimeSec"))
            assertEquals(pumpIn30(i), line.getDouble("pumpIn30"), 1e-9)
            assertEquals(pumpIn15(i), line.getDouble("pumpIn15"), 1e-9)
            assertEquals(line.getDouble("in30") - pumpIn30(i), line.getDouble("diff30"), 1e-9)
            assertEquals(line.getDouble("in15") - pumpIn15(i), line.getDouble("diff15"), 1e-9)
            assertEquals("warmed up, cycle $i", i >= 90, line.getBoolean("warmedUp"))
            assertEquals("near a rejected reading, cycle $i", i in 108..111, line.getBoolean("nearRejected"))
        }
        assertEquals(emptyList<String>(), warnings)
    }

    /** #327: the rate scheduled at the record's own time stands for the one the pump did not give. */
    @Test
    fun aBasalRecordWithNoProgrammedRateTakesTheScheduledOne() {
        noRateAt = setOf(timeOf(0) - 200, timeOf(94) + 60, timeOf(99) + 120)
        scheduled = { 0.8.takeIf { _ -> it in noRateAt } }
        storeCycles()
        update()

        assertExpected(lines())
    }

    /** Nor is a scheduled rate known: the record counts as missing, so the model starts again rather than guess. */
    @Test
    fun theModelStartsAgainAtABasalRecordWithNoRateKnown() {
        noRateAt = setOf(timeOf(94) + 60)
        storeCycles()
        update()

        val lines = lines()
        assertEquals(cycleSeqs, lines.map { it.getLong("seq") })
        assertEquals((90 until 95).toList(), lines.indices.filter { lines[it].getBoolean("warmedUp") })
    }

    @Test
    fun aRestartCarriesOnFromTheLastCycleWritten() {
        storeCycles()
        // The rows end at cycle 104's own record: its 15-minute forecast is still to come.
        update(rows.filter { it.seqId <= cycleSeqs[104] })
        assertEquals(104, lines().size)
        // Cut off mid-write.
        file.writeText(file.readText().dropLast(20))

        update()
        update()

        val whole = file.readLines().filter { runCatching { JSONObject(it) }.isSuccess }.map { JSONObject(it) }
        assertExpected(whole)
        assertEquals(cycleSeqs.size + 1, file.readLines().size)
    }

    @Test
    fun aRecordThePumpNeverGivesHoldsTheCyclesAboveItForThreeFetches() {
        storeCycles()
        val record = record(rows.filter { it.seqId != cycleSeqs[20] - 1 })
        repeat(2) {
            record.updateNow()
            // Cycle 19 waits too: the missing record might have been its own.
            assertEquals(cycleSeqs.take(19), lines().map { it.getLong("seq") })
        }

        record.updateNow()

        val lines = lines()
        assertEquals(cycleSeqs, lines.map { it.getLong("seq") })
        assertEquals((110 until 120).toList(), lines.indices.filter { lines[it].getBoolean("warmedUp") })
    }

    @Test
    fun aMissingRecordOlderThanTheFetchAsksForHoldsNothing() {
        storeCycles()
        record(rows.filter { it.seqId != cycleSeqs[20] - 1 }).updateNow(askedFrom = cycleSeqs[20])

        assertEquals(cycleSeqs, lines().map { it.getLong("seq") })
    }

    /** The made-up rows with the pump's clock set by [seconds] just after cycle 20. */
    private fun clockSet(seconds: Int) = rows.map {
        val time = if (it.seqId > cycleSeqs[20] + 1) it.pumpTimeSec + seconds else it.pumpTimeSec
        HistoryLogItem(it.seqId, sid, it.typeId, it.cargo, time, LocalDateTime.now())
    }

    private fun assertStartsAgainAtCycle21() {
        val lines = lines()
        assertEquals(cycleSeqs, lines.map { it.getLong("seq") })
        assertEquals((111 until 120).toList(), lines.indices.filter { lines[it].getBoolean("warmedUp") })
    }

    /** #324: an extended bolus's later part moves the forecast as ordinary boluses of its pieces at the same times do. */
    @Test
    fun anExtendedBolusCountsAsItIsGiven() {
        fun forecasts(give: (Int) -> Unit): List<Double> {
            rows.clear(); cycleSeqs.clear(); file.delete()
            basal(timeOf(0) - 200, 800)
            for (i in 0 until 60) cycle(i) { aReading(i); give(i) }
            row(16, timeOf(59) + 60) {}
            update()
            return lines().map { it.getDouble("in30") }
        }
        fun progress(i: Int, given: Int, runs: Boolean = true, atOnce: Int = 1000) =
            row(280, timeOf(i) - 30) { putShort(7); put(if (runs) 1 else 0); put(2); put(0); put(7); shorts(atOnce, 2000, 0, 20, given) }
        val extended = forecasts { i ->
            if (i == 40) bolus(timeOf(i) - 30, id = 7, carbs = 30, delivered = 1f, requested = 1f)
            if (i in 40..43) progress(i, 1000 + 500 * (i - 40))
            if (i == 44) {
                row(21, timeOf(i) - 30) { shorts(3, 7); putFloat(1f); putFloat(2f); putFloat(2f) }
                progress(i, 3000, runs = false)
            }
        }
        val apart = forecasts { i -> if (i in 40..44) bolus(timeOf(i) - 30, id = i, carbs = if (i == 40) 30 else 0, delivered = if (i == 40) 1f else 0.5f, requested = 1f) }
        extended.zip(apart).forEachIndexed { i, (one, other) -> assertEquals("cycle $i", other, one, 1e-6) }
        // With nothing at once, and an end of that nothing: its carbs come with its first piece.
        val allLater = forecasts { i ->
            if (i == 40) bolus(timeOf(i) - 30, id = 7, carbs = 30, delivered = 0f, requested = 0f)
            if (i in 40..44) progress(i, 500 * (i - 39), runs = i < 44, atOnce = 0)
        }
        val pieces = forecasts { i -> if (i in 40..44) bolus(timeOf(i) - 30, id = i, carbs = if (i == 40) 30 else 0, delivered = 0.5f, requested = 0.5f) }
        allLater.zip(pieces).forEachIndexed { i, (one, other) -> assertEquals("cycle $i", other, one, 1e-6) }
        assertTrue("it is counted", extended.last() < forecasts { i -> if (i == 40) bolus(timeOf(i) - 30, id = 7, carbs = 30, delivered = 1f, requested = 1f) }.last())
    }

    @Test
    fun theModelStartsAgainWhenThePumpsClockIsSetBack() {
        storeCycles()
        update(clockSet(-3600))
        assertStartsAgainAtCycle21()
    }

    @Test
    fun theModelStartsAgainWhenThePumpsClockIsSetAhead() {
        storeCycles()
        update(clockSet(3600))
        assertStartsAgainAtCycle21()
    }

    @Test
    fun aCycleWithARecordThatCannotBeReadIsSkippedAndLoggedOnce() {
        basal(timeOf(0) - 200, 800)
        for (i in 0 until 10) cycle(i) {
            aReading(i)
            if (i == 4) bolus(timeOf(4) - 30, id = 9, carbs = 20, delivered = Float.NaN, requested = 3f)
        }
        row(16, timeOf(9) + 60) {}
        // Cut short: a reading in cycle 7.
        val short = cycleSeqs[7] - 1
        val stored = rows.map {
            if (it.seqId == short) HistoryLogItem(it.seqId, sid, it.typeId, it.cargo.copyOf(15), it.pumpTimeSec, LocalDateTime.now()) else it
        }
        update(stored)
        update(stored)

        assertEquals(cycleSeqs - setOf(cycleSeqs[4], cycleSeqs[7]), lines().map { it.getLong("seq") })
        assertEquals(2, warnings.size)
    }

    @Test
    fun anUnreadableNewestCycleIsLoggedOnce() {
        for (i in 0 until 3) cycle(i) { aReading(i) }
        val record = record(rows.map {
            if (it.seqId == cycleSeqs[2]) HistoryLogItem(it.seqId, sid, it.typeId, it.cargo.copyOf(15), it.pumpTimeSec, LocalDateTime.now()) else it
        })
        repeat(2) { record.updateNow() }

        assertEquals(cycleSeqs.take(2), lines().map { it.getLong("seq") })
        assertEquals(1, warnings.size)
    }

    @Test
    fun eachPumpCarriesOnFromItsOwnLastCycle() {
        storeCycles()
        update()
        val other = rows.take(rows.size / 2)
            .map { HistoryLogItem(it.seqId, 165, it.typeId, it.cargo, it.pumpTimeSec, LocalDateTime.now()) }
        update(rows + other, pumpSid = 165)
        val before = lines()
        assertTrue(before.any { it.getInt("pump") == 165 })

        update(rows + other)

        assertEquals(before.size, lines().size)
    }

    /**
     * Fetches [rows] from a made-up pump that answers each request at once, but for the records it
     * does not [give]. The connection drops after [requests] requests.
     */
    private fun fetch(
        repo: HistoryLogRepo,
        record: PumpForecastRecord = PumpForecastRecord(repo, sid, file, scheduled),
        requests: Int = Int.MAX_VALUE,
        give: (Long) -> Boolean = { true },
    ) = runBlocking {
        var asked = 0
        lateinit var fetcher: HistoryLogFetcher
        fetcher = HistoryLogFetcher(
            historyLogRepo = repo,
            pumpSid = sid,
            commandSender = { start, count ->
                asked++
                rows.filter { it.seqId in (start - count + 1)..start && give(it.seqId) }
                    .forEach { fetcher.onStreamResponse(HistoryLogParser.parse(it.cargo)) }
            },
            canRequest = { asked < requests },
            requestDelayMs = 0,
            pollIntervalMs = 1,
            fetchGroupTimeoutMs = 20,
            forecastRecord = record,
        )
        val scope = CoroutineScope(Dispatchers.Default + Job())
        fetcher.onStatusResponse(HistoryLogStatusResponse(rows.size.toLong(), rows.first().seqId, rows.last().seqId), scope)
        val job = scope.coroutineContext[Job]!!
        job.children.forEach { it.join() }
        job
    }

    @Test
    fun aFetchFromThePumpBringsTheRecordUpToDate() {
        storeCycles()
        fetch(HistoryLogRepo(HistoryLogDummyDao(mutableListOf())))

        assertExpected(lines())
    }

    @Test
    fun recordsThatComeWithALaterFetchLoseNoCycle() {
        storeCycles()
        val repo = HistoryLogRepo(HistoryLogDummyDao(mutableListOf()))

        fetch(repo) { it !in cycleSeqs[60]..cycleSeqs[70] } // no answer in time
        assertEquals(cycleSeqs.take(60), lines().map { it.getLong("seq") })
        fetch(repo)

        assertExpected(lines())
    }

    @Test
    fun fetchesCutOffDoNotCountAsAsking() {
        storeCycles()
        val repo = HistoryLogRepo(HistoryLogDummyDao(mutableListOf()))
        val record = PumpForecastRecord(repo, sid, file, scheduled)

        fetch(repo, record, requests = 2)
        repeat(3) { fetch(repo, record, requests = 1) { false } }
        assertTrue(!file.exists())
        fetch(repo, record)

        assertExpected(lines())
    }

    @Test
    fun aRecordThatCannotBeWrittenDoesNotStopTheFetch() {
        storeCycles()
        folder.newFile("harmonic-forecast") // where the file's folder should be
        val stored = mutableListOf<HistoryLogItem>()

        val job = fetch(HistoryLogRepo(HistoryLogDummyDao(stored)))

        assertTrue(job.isActive)
        assertEquals(rows.size, stored.size)
        assertEquals(listOf(true), warnings.map { "forecast record failed" in it })
    }
}
