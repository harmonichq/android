package com.harmonichq.android

import com.harmonichq.android.ControlIqWatch.Change
import com.harmonichq.android.ControlIqWatch.Gap
import com.harmonichq.android.ControlIqWatch.State
import com.harmonichq.android.ControlIqWatch.Status
import com.harmonichq.clock.PumpClock
import com.jwoglom.controlx2.db.historylog.HistoryLogDummyDao
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.controlx2.util.HistoryLogFetcher
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQIOBResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV1Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Control-IQ's state, changes and gaps from a made-up pump's answers and history. */
@RunWith(RobolectricTestRunner::class)
class ControlIqWatchTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "harmonic-control-iq/changes.jsonl") }
    private val start = Instant.ofEpochMilli(1_800_000_000_000)
    private var now = start
    private var sinceBoot = Duration.ofDays(3)
    private var connected = true
    private var asked = 0
    private var pumpClock = PumpClock.unmeasured(ZoneOffset.UTC)

    /** As the app has it after each start. */
    private fun newProcess() = ControlIqWatch(file, { connected }, { now }, { sinceBoot }, { pumpClock }, { asked++ })
    private var watch = lazy { newProcess() }
    private fun restart() { watch = lazy { newProcess() } }

    private fun later(minutes: Long) { now += Duration.ofMinutes(minutes); sinceBoot += Duration.ofMinutes(minutes) }
    private fun setClock(minutes: Long) { now += Duration.ofMinutes(minutes) }
    private fun at(minutes: Long): Instant = start + Duration.ofMinutes(minutes)
    private fun answers(on: Boolean) {
        pumpClock = pumpClock.measured(pumpTime(now), now)
        watch.value.onPumpMessage(ControlIQInfoV2Response(on, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0))
    }

    /** What [watch] tells while [run] goes on. */
    private fun told(run: () -> Unit): List<Change> = runBlocking {
        val told = mutableListOf<Change>()
        val listening = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { watch.value.changes.collect { told += it } }
        run()
        listening.cancel()
        told
    }

    @Test
    fun `it is unknown until the pump answers, then on or off`() {
        assertEquals(Status(State.UNKNOWN, null), watch.value.status())
        watch.value.onPumpMessage(ControlIQIOBResponse(1_500, 3600, 1_500, 0, 0))
        assertEquals(Status(State.UNKNOWN, null), watch.value.status())
        answers(true)
        assertEquals(Status(State.ON, now), watch.value.status())
        later(5)
        answers(false)
        assertEquals(Status(State.OFF, now), watch.value.status())
        watch.value.onPumpMessage(ControlIQInfoV1Response(true, 150, 1, 40, 0, 0, 0, 0, 0)) // an older pump's answer
        assertEquals(Status(State.ON, now), watch.value.status())
    }

    @Test
    fun `an answer stands for eleven minutes`() {
        answers(false)
        later(11)
        assertEquals(Status(State.OFF, start), watch.value.status())
        sinceBoot += Duration.ofMillis(1)
        assertEquals(Status(State.UNKNOWN, start), watch.value.status())
    }

    @Test
    fun `a clock set back or ahead makes an answer no younger and no older`() {
        answers(false)
        setClock(-60)
        assertEquals(State.OFF, watch.value.status().state)
        for (minute in 1..75) {
            later(1)
            assertEquals("$minute minutes on", if (minute <= 11) State.OFF else State.UNKNOWN, watch.value.status().state)
        }
        answers(false)
        assertEquals("by the clock as it is now", Gap(now - Duration.ofMinutes(75), now), watch.value.gaps(now - Duration.ofMinutes(1)).last())
        setClock(600)
        assertEquals(State.OFF, watch.value.status().state)
    }

    @Test
    fun `a lost connection is unknown at once, and back again until the pump answers`() {
        answers(false)
        later(1)
        connected = false
        assertEquals(Status(State.UNKNOWN, start), watch.value.status())
        later(4)
        connected = true
        watch.value.onConnected()
        assertEquals("asked at once", 1, asked)
        assertEquals(Status(State.UNKNOWN, start), watch.value.status())
        answers(true)
        assertEquals(Status(State.ON, now), watch.value.status())
    }

    @Test
    fun `each change is told and recorded once, with when the pump last said otherwise`() {
        val told = told {
            answers(true)
            later(5); answers(true)
            later(8); answers(false)
            later(5); answers(false)
        }
        assertEquals(listOf(Change(start, true, null), Change(at(13), false, at(5))), told)
        assertEquals(told, watch.value.recorded())
        assertEquals(emptyList<Gap>(), watch.value.gaps(start))
    }

    @Test
    fun `the record outlives the process, the state does not`() {
        answers(true)
        later(5); answers(false)
        val before = watch.value.recorded()
        restart()
        assertEquals(before, watch.value.recorded())
        assertEquals(Status(State.UNKNOWN, null), watch.value.status())
        later(5); answers(false)
        restart()
        later(5); answers(true)
        assertEquals(before + Change(at(15), true, at(10)), watch.value.recorded())
        assertEquals("a quick restart hides nothing", emptyList<Gap>(), watch.value.gaps(start))
    }

    // Gaps

    @Test
    fun `off before and after hours out of reach is a gap, not a change`() {
        answers(false)
        later(10); answers(false)
        assertEquals(emptyList<Gap>(), watch.value.gaps(start))
        later(12)
        assertEquals("while it lasts", listOf(Gap(at(10), null)), watch.value.gaps(start))
        later(198)
        assertEquals(emptyList<Change>(), told { answers(false) })
        assertEquals(listOf(Gap(at(10), at(220))), watch.value.gaps(start))
        assertEquals(listOf(Change(start, false, null)), watch.value.recorded())
        later(5); answers(false)
        assertEquals("one that reaches into the time asked for", 1, watch.value.gaps(at(200)).size)
        assertEquals("and none before it", emptyList<Gap>(), watch.value.gaps(at(220)))
    }

    @Test
    fun `off before and after hours with the app not running is a gap too`() {
        answers(false)
        later(10); answers(false)
        restart()
        later(200)
        assertEquals("before the pump answers", listOf(Gap(at(10), null)), watch.value.gaps(start))
        answers(false)
        assertEquals(State.OFF, watch.value.status().state)
        assertEquals(listOf(Gap(at(10), at(210))), watch.value.gaps(start))
        restart()
        assertEquals("kept", listOf(Gap(at(10), at(210))), watch.value.gaps(start))
    }

    @Test
    fun `a change after a gap has the gap as well`() {
        answers(false)
        later(180); answers(true)
        assertEquals(Change(at(180), true, start), watch.value.recorded().last())
        assertEquals(listOf(Gap(start, at(180))), watch.value.gaps(start))
    }

    @Test
    fun `before the first answer nothing is vouched for`() {
        assertEquals(listOf(Gap(at(-60), null)), watch.value.gaps(at(-60)))
        answers(false)
        assertEquals(listOf(Gap(at(-60), start)), watch.value.gaps(at(-60)))
    }

    @Test
    fun `a clock set back while the app is not running leaves a gap of no known length`() {
        answers(false)
        restart()
        setClock(-60)
        later(5); answers(false)
        assertEquals(listOf(Gap(now, now)), watch.value.gaps(now - Duration.ofMinutes(1)).filter { it.from == it.until })
    }

    // What a full disk or a crash leaves

    @Test
    fun `a line cut off mid-write costs only itself`() {
        answers(true)
        file.appendText("{\"t\":18000")
        restart()
        later(5); answers(false)
        restart()
        assertEquals(listOf(Change(start, true, null), Change(at(5), false, start)), watch.value.recorded())
    }

    @Test
    fun `a last answer's time cut off mid-write is taken as the record's last line`() {
        answers(false)
        later(5); answers(false)
        File(file.parentFile, "confirmed").writeText("")
        restart()
        later(8); answers(false)
        assertEquals("longer than it was, never shorter", listOf(Gap(start, at(13))), watch.value.gaps(start))
    }

    @Test
    fun `a change that cannot be written is told at once and written later with its own time`() {
        val folderIsAFile = file.parentFile!!.apply { writeText("") }
        val change = Change(start, false, null)
        assertEquals(listOf(change), told { answers(false) })
        assertEquals(listOf(change), watch.value.recorded())
        folderIsAFile.delete()
        later(5)
        assertEquals("told once", emptyList<Change>(), told { answers(false) })
        restart()
        assertEquals(listOf(change), watch.value.recorded())
    }

    // The pump's history

    private val rows = mutableListOf<HistoryLogItem>()
    private fun pumpTime(at: Instant) = at.epochSecond - 1_199_145_600L

    /** The pump's record of going from one control mode to another: 0 no control, 1 open loop, 2 no sensor, 3 closed loop. */
    private fun mode(at: Instant, from: Int, to: Int) {
        val seq = 1_000L + rows.size
        val cargo = ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).putShort(230).putInt(pumpTime(at).toInt()).putInt(seq.toInt()).put(to.toByte()).put(from.toByte())
        rows += HistoryLogItem(seq, 7_219, 230, cargo.array(), pumpTime(at), LocalDateTime.now())
    }

    /** A fetch that finds every record stored already. */
    private fun fetched() = runBlocking {
        com.jwoglom.controlx2.db.historylog.itemLruCache.evictAll()
        coroutineScope {
            HistoryLogFetcher(HistoryLogRepo(HistoryLogDummyDao(rows)), 7_219, commandSender = { _, _ -> }, controlIq = watch.value)
                .onStatusResponse(HistoryLogStatusResponse(rows.size.toLong(), rows.first().seqId, rows.last().seqId), this)
        }
    }

    @Test
    fun `a closed loop in a gap between two offs is a change to on at the pump's time, and back`() {
        answers(false)
        later(210); answers(false)
        mode(at(60), 1, 3)
        mode(at(100), 3, 2)
        mode(at(120), 2, 3)
        mode(at(180), 3, 1)
        val found = listOf(Change(at(60), true, start), Change(at(210), false, at(60)))
        assertEquals(found, told { fetched() })
        assertEquals("told once", emptyList<Change>(), told { fetched() })
        later(5); answers(true)
        val all = listOf(Change(start, false, null)) + found + Change(at(215), true, at(210))
        assertEquals(all, watch.value.recorded())
        assertEquals(listOf(Gap(start, at(210), closedLoopAt = at(60))), watch.value.gaps(start))
        restart()
        assertEquals("kept", all, watch.value.recorded())
    }

    @Test
    fun `leaving the closed loop, a suspend and a lost sensor are no changes`() {
        answers(false)
        later(210); answers(false)
        mode(at(60), 1, 0)
        mode(at(61), 0, 1)
        mode(at(90), 1, 2)
        mode(at(120), 2, 1)
        assertEquals(emptyList<Change>(), told { fetched() })
        assertEquals(listOf(Gap(start, at(210))), watch.value.gaps(start))
    }

    @Test
    fun `a sensor back in a gap with Control-IQ on before it is no change`() {
        answers(true)
        later(210); answers(true)
        mode(at(60), 3, 2)
        mode(at(90), 2, 3)
        assertEquals(emptyList<Change>(), told { fetched() })
        assertEquals(listOf(Change(start, true, null)), watch.value.recorded())
    }

    @Test
    fun `a closed loop outside the gap is not in it`() {
        mode(at(-30), 2, 3)
        mode(at(0) + Duration.ofSeconds(20), 2, 3) // the clocks agree no closer than this
        answers(false)
        later(210); answers(false)
        assertEquals(emptyList<Change>(), told { fetched() })
    }

    @Test
    fun `a gap that ended on keeps its one change, and says when the loop ran`() {
        answers(false)
        later(210); answers(true)
        mode(at(60), 1, 3)
        assertEquals(emptyList<Change>(), told { fetched() })
        assertEquals(listOf(Change(start, false, null), Change(at(210), true, start)), watch.value.recorded())
        assertEquals(listOf(Gap(start, at(210), closedLoopAt = at(60))), watch.value.gaps(start))
    }
}
