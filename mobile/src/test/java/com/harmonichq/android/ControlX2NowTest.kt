package com.harmonichq.android

import androidx.lifecycle.MutableLiveData
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.PumpLink
import com.harmonichq.data.PreBolusRecord
import com.harmonichq.glucose.FeedState
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.now.PreBolus
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.shared.util.pumpTimeToLocalTz
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.models.ApiVersion
import com.jwoglom.pumpx2.pump.messages.models.KnownApiVersion
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLooper
import org.robolectric.annotation.Config

/** Now as the app feeds it: Dexcom's readings, the pump's bolus history and the bolus layer. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ControlX2NowTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private var clockMs = 1_700_000_000_000L
    private val feed = FakeFeed()
    private val boluses = MutableLiveData<List<HistoryLogItem>>()
    private var requests: BolusRequests? = null
    private val carbLog = mutableListOf<Pair<Long, Int>>()
    private var carbLogFails = false

    private val now by lazy {
        ControlX2Now(context, boluses, quotes = { _, _ -> null }, feed = feed, requests = { requests }, clockMs = { clockMs },
            carbLog = { timeMs, grams -> if (carbLogFails) error("the store cannot be written") else carbLog += timeMs to grams })
    }

    @Test
    fun oneNowOutlivesRotation() {
        val before = ControlX2Now.of { now }

        // The activity is created again.
        val after = ControlX2Now.of { error("a second Now") }

        assertSame(before, after)
    }

    @Test
    fun theChartsDotsAreThePumpsBoluses() {
        now
        boluses.value = listOf(bolusLog(500_000_000L, delivered = 3_200), bolusLog(500_003_600L, delivered = 0))

        val at = pumpTimeToLocalTz(Dates.fromJan12008EpochSecondsToDate(500_000_000L)).toEpochMilli()
        assertEquals(listOf(at), now.state.bolusTimesMs)
    }

    @Test
    fun readsTheDaysReadingsWhenANewOneComesIn() {
        now
        feed.readings = listOf(GlucoseReading(clockMs - 3 * 60_000L, 142, Trend.FLAT))
        feed.changes.value = feed.readings.last()
        // The day is read off the main thread, then shown on it.
        val until = System.currentTimeMillis() + 5_000
        while (now.state.readings.isEmpty() && System.currentTimeMillis() < until) ShadowLooper.idleMainLooper()

        assertEquals(feed.readings, now.state.readings)
        assertEquals(clockMs - ControlX2Now.DAY_MS, feed.askedSince)
    }

    @Test
    fun bolusIsOfferedOnlyWithControlX2sInsulinDeliveryActionsOn() {
        requests = BolusRequests.open(folder.newFolder(), Pump)
        Prefs(context).setInsulinDeliveryActions(false)
        now.refresh()
        assertFalse(now.state.bolusAllowed)

        Prefs(context).setInsulinDeliveryActions(true)
        now.refresh()
        assertTrue(now.state.bolusAllowed)
    }

    @Test
    fun withoutTheBolusLayerNothingIsSentOrOffered() = runBlocking {
        Prefs(context).setInsulinDeliveryActions(true)
        now.refresh()
        assertFalse(now.state.bolusAllowed)
        assertEquals(Outcome.NOT_SENT, now.bolus(670, 45).outcome)
    }

    @Test
    fun logCarbsWritesHarmonicsCarbLogAtNow() = runBlocking {
        // No bolus layer is needed: the carbs go in the carb log, not to the pump.
        assertEquals(Outcome.LOGGED, now.logCarbs(20).outcome)
        assertEquals(listOf(clockMs to 20), carbLog)

        assertEquals(Outcome.NOT_LOGGED, now.logCarbs(0).outcome)
        carbLogFails = true
        assertEquals(Outcome.NOT_LOGGED, now.logCarbs(15).outcome)
        assertEquals(listOf(clockMs to 20), carbLog)
    }

    @Test
    fun aBolusGoesThroughTheBolusLayer() = runBlocking {
        requests = BolusRequests.open(folder.newFolder(), Pump)

        val answer = now.bolus(670, 45)

        assertEquals("a pump that is not connected is never sent a bolus", Outcome.NOT_SENT, answer.outcome)
        assertEquals(45, answer.carbs)
        assertNull(now.state.bolus)
    }

    @Test
    fun aPreBolusThePumpDidNotTakeIsNotPending() = runBlocking {
        requests = BolusRequests.open(folder.newFolder(), Pump)

        assertEquals(Outcome.NOT_SENT, now.preBolus(308, 80, 88).outcome)

        assertNull(now.state.preBolus)
        assertEquals(emptyList<PreBolusRecord.Line>(), PreBolusRecord.read(context))
    }

    @Test
    fun aPendingPreBolusEndsWithXComesBackWithUndoAndLapsesAtThirtyMinutes() {
        PreBolusRecord.start(context, "p1", clockMs - 5 * 60_000L, 308, 80, 88)
        now.refresh()
        assertEquals("p1", now.state.preBolus?.id)
        assertEquals(PreBolus.DEFAULT_TARGET, now.state.preBolusTarget)

        now.endPreBolus(now.state.preBolus!!)
        assertNull(now.state.preBolus)
        now.undoEndPreBolus(PreBolusRecord.pending(PreBolusRecord.read(context).take(1), clockMs)!!)
        assertEquals("p1", now.state.preBolus?.id)

        clockMs += 25 * 60_000L
        now.refresh()
        assertNull(now.state.preBolus)
        assertEquals(PreBolusRecord.LAPSED, PreBolusRecord.read(context).last().kind)
    }

    @Test
    fun theRecordIsReadOnceUntilItIsWritten() {
        PreBolusRecord.start(context, "p1", clockMs - 5 * 60_000L, 308, 80, 88)
        assertEquals("p1", PreBolusRecord.pending(context, clockMs)?.id)

        // The watch asks every second; the file is not read again until the record writes.
        PreBolusRecord.file(context).writeText("")
        assertEquals("p1", PreBolusRecord.pending(context, clockMs + 60_000L)?.id)
        assertNull("it still lapses at thirty minutes", PreBolusRecord.pending(context, clockMs + 25 * 60_000L))
        assertEquals(listOf(PreBolusRecord.LAPSED), PreBolusRecord.read(context).map { it.kind })
    }

    private fun bolusLog(pumpTimeSec: Long, delivered: Int) = HistoryLogItem(
        BolusDeliveryHistoryLog(
            pumpTimeSec, pumpTimeSec, 7, 0, setOf(BolusDeliveryHistoryLog.BolusType.FOOD2),
            BolusDeliveryHistoryLog.BolusSource.GUI, 0, delivered, 0, 0, 0, delivered,
        ),
    )

    /** A pump that is not connected. */
    private object Pump : PumpLink {
        override val connected = false
        override val bolusAllowed = true
        override val controlX2Pending = false
        override val pumpSid: Int? = null
        override val apiVersion: ApiVersion = KnownApiVersion.API_V2_5.get()
        override fun send(message: Message) = error("not connected")
        override fun sendBolus(request: InitiateBolusRequest) = error("not connected")
    }

    private class FakeFeed : GlucoseFeed {
        var readings = emptyList<GlucoseReading>()
        var askedSince: Long? = null
        override fun latest() = readings.lastOrNull()
        override fun since(sinceMs: Long) = readings.also { askedSince = sinceMs }
        override val changes = MutableStateFlow<GlucoseReading?>(null)
        override val state = MutableStateFlow(FeedState.WORKING)
    }
}
