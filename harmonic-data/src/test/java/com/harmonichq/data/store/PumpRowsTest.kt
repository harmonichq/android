package com.harmonichq.data.store

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.PumpEvents
import com.harmonichq.data.PumpHistorySync
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** An extended bolus's one row (#324), from made-up pump records read back from their bytes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class PumpRowsTest {
    @get:Rule val folder = TemporaryFolder()

    private val clock = PumpClock.unmeasured(ZoneId.of("America/Phoenix"))
    private val start = 600_000_000L
    private val log = mutableListOf<HistoryLogItem>()

    /** Each test's own: ControlX2 keeps what it read of a pump's record in memory, by its number. */
    private val pump = ++pumps

    private fun keep(type: Int, minute: Long, cargo: (Long) -> ByteArray) {
        val at = start + minute * 60
        // ControlX2 stores each as it happens.
        val added = LocalDateTime.of(2026, 12, 17, 9, 0).plusMinutes(minute)
        log += HistoryLogItem(log.size + 1L, pump, type, cargo(at), at, added, added)
    }

    private fun first(id: Int, minute: Long, units: Double, requested: Double = units, status: Int = 3) =
        keep(20, minute) { BolusCompletedHistoryLog(it, log.size + 1L, status, id, 0f, units.toFloat(), requested.toFloat()).cargo }

    private fun started(id: Int, minute: Long, later: Double) = keep(59, minute) { BolexActivatedHistoryLog(it, log.size + 1L, id, 0, 0f, later.toFloat()).cargo }

    private fun ended(id: Int, minute: Long, units: Double, requested: Double, status: Int = 3) =
        keep(21, minute) { BolexCompletedHistoryLog(it, log.size + 1L, status, id, 0f, units.toFloat(), requested.toFloat()).cargo }

    /** The pump's word on how far bolus [id] is: thousandths, the last of them all it has given. */
    private fun progress(id: Int, minute: Long, now: Int, later: Int, given: Int, running: Boolean = true) = keep(280, minute) { at ->
        BolusDeliveryHistoryLog.buildCargo(at, log.size + 1L, id, if (running) 1 else 0, 2, 0, id, now, later, 0, 60, given)
    }

    private fun rows(items: List<HistoryLogItem> = log) = PumpRows.of(items.mapNotNull { PumpEvents.record(it.parse(), clock) }).bolus

    private fun Map<String, Any?>.whole() = listOf(this["insulin"], this["requested_insulin"], this["completion"], this["extended"]).map { if (it is Double) Math.round(it * 1000) / 1000.0 else it }

    private fun wall(minute: Long) = PumpRows.wallOfPump(start + minute * 60)

    /** Forty percent of 5 units at once and the rest over an hour, up to [minute] of it. */
    private fun fortySixty(id: Int = 77, from: Long = 0, minute: Long = 60) {
        first(id, from, 2.0)
        started(id, from, 3.0)
        for (m in 0L..minute step 5) if (m < 60) progress(id, from + m, 2000, 3000, 2000 + 50 * m.toInt())
    }

    private fun finish(id: Int = 77, at: Long = 60, units: Double = 3.0, status: Int = 3) {
        ended(id, at, units, 3.0, status)
        progress(id, at, 2000, 3000, 2000 + (units * 1000).toInt(), running = false)
    }

    @Test
    fun aFinishedOneIsWholeAtItsStart() {
        fortySixty()
        finish()
        val row = rows().single()
        assertEquals(listOf(5.0, 5.0, "Completed", 1L), row.whole())
        assertEquals(listOf(1L, wall(0), wall(60)), listOf(row["seq_num"], row["t"], row["completion_t"]))
    }

    @Test
    fun oneThatRunsHasWhatWasGivenSoFarAndNoEnd() {
        fortySixty(minute = 30)
        val row = rows().single()
        assertEquals(listOf(3.5, 5.0, null, 1L), row.whole())
        assertEquals(listOf(wall(0), wall(30)), listOf(row["t"], row["completion_t"]))
    }

    @Test
    fun oneStoppedHasWhatWasGiven() {
        fortySixty(minute = 30)
        finish(at = 32, units = 1.6, status = 0)
        assertEquals(listOf(3.6, 5.0, "User Aborted", 1L), rows().single().whole())
        assertEquals(wall(32), rows().single()["completion_t"])
    }

    @Test
    fun oneWithNothingAtOnceIsStoredUnderTheStartOfItsLaterPart() {
        started(78, 0, 2.0)
        for (m in 0L..10 step 5) progress(78, m, 0, 2000, 20 * m.toInt())
        assertEquals(listOf(0.2, 2.0, null, 1L), rows().single().whole())
        // It is the same one where the pump writes an end of the part at once too.
        first(78, 11, 0.0)
        assertEquals(listOf<Any?>(1L, wall(0)), rows().single().let { listOf(it["seq_num"], it["t"]) })
    }

    /** All that is left of an old one, or an ordinary bolus. */
    @Test
    fun aBolusWithNoLaterPartIsLeftAsItIs() {
        first(77, 0, 2.0)
        progress(77, 0, 2000, 0, 0)
        progress(77, 1, 2000, 0, 2000, running = false)
        assertEquals(listOf(2.0, 2.0, "Completed", 0L), rows().single().whole())
    }

    /** What the builds before #324 stored of boluses that are still on the phone is put right once, whole or cut off and done over. */
    @Test
    fun earlierOnesArePutRightInTheStore() {
        fortySixty()
        finish()
        started(78, 90, 2.0)
        progress(78, 90, 0, 2000, 0)
        first(78, 91, 0.0)
        progress(78, 210, 0, 2000, 2000, running = false)
        ended(78, 210, 2.0, 2.0)
        first(79, 300, 1.0)
        val events = log.mapNotNull { PumpEvents.record(it.parse(), clock) }
        val file = File(folder.root, "history.sqlite")
        fun rows() = StoreFile.open(file).use { it.rows("SELECT insulin, requested_insulin, extended, completion FROM bolus_events ORDER BY t") }
        StoreWriter.open(file).use { store ->
            // Those builds read only the end of the part at once.
            store.pumpHistory(events.filter { it["name"] == "LidBolusCompleted" }, emptyList(), emptyList())
            val old = listOf(1.0, 1.0, 0L, "Completed")
            assertEquals(listOf(listOf(2.0, 2.0, 0L, "Completed"), listOf(0.0, 0.0, 0L, "Completed"), old), rows())
            // The daily pass can come before the correction, and takes the replaced row out with it.
            val first = store.pumpHistory(events.filter { (it["bolusId"] as Number?)?.toInt() == 78 }, emptyList(), emptyList())
            assertEquals(listOf(listOf(2.0, 2.0, 0L, "Completed"), listOf(2.0, 2.0, 1L, "Completed"), old), rows())
            assertTrue("the answers kept are worked out again", first.rows > 0)
            repeat(2) {
                store.extendedBoluses(events, emptyList(), emptyList())
                assertEquals(listOf(listOf(5.0, 5.0, 1L, "Completed"), listOf(2.0, 2.0, 1L, "Completed"), old), rows())
            }
        }
    }

    /** One with nothing at once whose start of the later part never came: nothing takes the place of the row it has, so that row stays. */
    @Test
    fun aRowWithNothingToReplaceItStays() {
        first(78, 91, 0.0)
        progress(78, 210, 0, 2000, 2000, running = false)
        ended(78, 210, 2.0, 2.0)
        val events = log.mapNotNull { PumpEvents.record(it.parse(), clock) }
        val file = File(folder.root, "history.sqlite")
        StoreWriter.open(file).use { store ->
            // As the builds before #324 stored it, from the end of the part at once alone.
            store.pumpHistory(events.filter { it["name"] == "LidBolusCompleted" }, emptyList(), emptyList())
            store.pumpHistory(events, emptyList(), emptyList())
            store.extendedBoluses(events, emptyList(), emptyList())
        }
        assertEquals(listOf(listOf(1L, wall(91))), StoreFile.open(file).use { it.rows("SELECT seq_num, t FROM bolus_events") })
    }

    /** #170's edge: each pass writes the day before its first new record again, and cuts through what ran a day ago. */
    @Test
    fun thePassesADayLaterLeaveOneRowEach() = runBlocking {
        fortySixty()
        finish()
        started(78, 90, 2.0)
        for (m in 0L..115 step 5) progress(78, 90 + m, 0, 2000, m.toInt() * 2000 / 120)
        ended(78, 210, 2.0, 2.0)
        progress(78, 210, 0, 2000, 2000, running = false)
        val stored = sortedMapOf<Any?, Map<String, Any?>>(compareBy { it as Long })
        val seen = mutableListOf<HistoryLogItem>()
        fun ms(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val sync = PumpHistorySync(object : PumpHistorySync.Log {
            override suspend fun addedAfter(addedAfterMs: Long) = seen.filter { ms(it.addedTime) > addedAfterMs }
            override suspend fun since(pumpTimeSec: Long) = seen.filter { it.pumpTimeSec >= pumpTimeSec }
        }) { window -> rows(window).forEach { stored[it["seq_num"]] = it } }
        val boluses = log.toList()
        log.clear()
        seen += boluses
        var mark = sync.pass(0)
        val whole = stored.toMap()
        assertEquals(listOf(5.0 to 1L, 2.0 to 1L), whole.values.map { it["insulin"] to it["extended"] })
        for (minute in 0L..230 step 5) {
            val added = LocalDateTime.of(2026, 12, 18, 9, 0).plusMinutes(minute)
            seen += HistoryLogItem(1000 + minute, pump, 279, ByteArray(26), start + 86_400 + minute * 60, added, added)
            mark = sync.pass(mark)
            assertEquals("$minute minutes", whole, stored.toMap())
        }
    }

    private companion object {
        var pumps = 0
    }
}
