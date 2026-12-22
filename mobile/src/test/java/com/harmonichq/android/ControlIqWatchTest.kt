package com.harmonichq.android

import com.harmonichq.android.ControlIqWatch.Change
import com.harmonichq.android.ControlIqWatch.State
import com.harmonichq.android.ControlIqWatch.Status
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQIOBResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV1Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Duration
import java.time.Instant

/** Control-IQ's state and record from a made-up pump's answers. */
@RunWith(RobolectricTestRunner::class)
class ControlIqWatchTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "harmonic-control-iq/changes.jsonl") }
    private var now = Instant.ofEpochMilli(1_800_000_000_000)
    private var connected = true

    /** As the app has it after each start. */
    private fun newProcess() = ControlIqWatch(file, { connected }, { now })
    private var watch = lazy { newProcess() }

    private fun later(minutes: Long) { now += Duration.ofMinutes(minutes) }
    private fun answers(on: Boolean) = watch.value.onPumpMessage(ControlIQInfoV2Response(on, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0))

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
        val answered = now
        later(11)
        assertEquals(Status(State.OFF, answered), watch.value.status())
        now += Duration.ofMillis(1)
        assertEquals(Status(State.UNKNOWN, answered), watch.value.status())
    }

    @Test
    fun `a lost connection is unknown at once`() {
        answers(true)
        connected = false
        assertEquals(Status(State.UNKNOWN, now), watch.value.status())
    }

    @Test
    fun `an answer dated ahead of a clock set back is unknown`() {
        answers(true)
        val answered = now
        later(-60)
        assertEquals(Status(State.UNKNOWN, answered), watch.value.status())
    }

    @Test
    fun `each change is recorded once, with when the pump last said otherwise`() {
        val first = now
        answers(true)
        later(5); answers(true)
        val lastOn = now
        later(180) // the phone was away
        answers(false)
        val off = now
        later(5); answers(false)
        assertEquals(listOf(Change(first, true, null), Change(off, false, lastOn)), watch.value.recorded())
    }

    @Test
    fun `changes are told as they come`() = runBlocking {
        answers(true)
        val told = mutableListOf<Change>()
        val listening = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { watch.value.changes.collect { told += it } }
        val lastOn = now
        later(5); answers(false)
        later(5); answers(false)
        assertEquals(listOf(Change(now - Duration.ofMinutes(5), false, lastOn)), told)
        listening.cancel()
    }

    @Test
    fun `the record outlives the process, the state does not`() {
        val first = now
        answers(true)
        later(5); answers(false)
        val before = watch.value.recorded()
        assertEquals(2, before.size)

        watch = lazy { newProcess() }
        assertEquals(before, watch.value.recorded())
        assertEquals(Status(State.UNKNOWN, null), watch.value.status())
        later(5); answers(false)
        assertEquals("no change, so no line", before, watch.value.recorded())

        watch = lazy { newProcess() }
        later(5); answers(true)
        assertEquals(before + Change(now, true, null), watch.value.recorded())
        assertEquals(first, newProcess().recorded().first().at)
    }

    @Test
    fun `a line cut off mid-write costs only itself`() {
        answers(true)
        val on = watch.value.recorded()
        file.appendText("{\"t\":18000")
        watch = lazy { newProcess() }
        later(5); answers(false)
        assertEquals(on + Change(now, false, null), newProcess().recorded())
    }

    @Test
    fun `a change that could not be written is recorded at the next answer`() {
        val folderIsAFile = file.parentFile!!.apply { writeText("") }
        answers(false)
        assertEquals("known all the same", State.OFF, watch.value.status().state)
        assertEquals(emptyList<Change>(), watch.value.recorded())
        folderIsAFile.delete()
        later(5); answers(false)
        assertEquals(listOf(Change(now, false, null)), newProcess().recorded())
    }
}
