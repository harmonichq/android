package com.harmonichq.watch

import android.content.Context
import androidx.lifecycle.MutableLiveData
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.android.ControlX2Now
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.ControlX2PumpLink
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.PumpLink
import com.harmonichq.clock.PumpClock
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.ui.now.RunningExtended
import com.jwoglom.controlx2.db.historylog.HistoryLogDummyDao
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.ApiVersion
import com.jwoglom.pumpx2.pump.messages.models.KnownApiVersion
import com.jwoglom.pumpx2.pump.messages.request.control.CancelBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBolusStatusV2Request
import com.jwoglom.pumpx2.pump.messages.response.control.CancelBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.Instant
import java.time.ZoneId

/** What the watch is told of the pump's boluses. Every value is made up; no watch or pump is reached. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HarmonicWatchTest {
    @get:Rule
    val folder = TemporaryFolder()

    @After
    fun noPump() = ControlX2PumpLink.detach()

    /** The phone has just moved from Phoenix, and the pump's clock was last asked four minutes ago (#181). */
    @Test
    fun theWatchsBolusesKeepTheirMomentsAfterAMove() = runBlocking {
        val now = Instant.ofEpochSecond(Instant.now().epochSecond)
        val pump = { at: Instant -> at.epochSecond - 7 * 3600 - 1199145600L }
        val home = (-600L..-4 step 5).fold(PumpClock.unmeasured(ZoneId.of("America/Phoenix"))) { c, m -> now.plusSeconds(60 * m).let { c.measured(pump(it), it) } }
        val earlier = now.minusSeconds(3600)
        val last = now.minusSeconds(120)
        val dao = HistoryLogDummyDao(mutableListOf(HistoryLogItem(BolusDeliveryHistoryLog(
            pump(earlier), 100L, 6, 0, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), BolusDeliveryHistoryLog.BolusSource.GUI, 0, 1_500, 0, 0, 0, 1_500,
        ))))
        ControlX2PumpLink.attach(ApplicationProvider.getApplicationContext<Context>(), { true }, {}, {}, { 0 })
        for (to in listOf("America/New_York", "Pacific/Honolulu")) {
            val watched = HarmonicWatch.Pump()
            watched.history = HistoryLogRepo(dao)
            watched.clock = { PumpClock.decode(ZoneId.of(to), home.encode()) }
            watched.onPumpMessage(LastBolusStatusV2Response(0, 7, pump(last), 3_200, 0, 0, 0, 0, 3_200))
            assertEquals(to, listOf(PastBolus(earlier.epochSecond, 1_500), PastBolus(last.epochSecond, 3_200)), watched.boluses(0))
        }
    }

    /** #324: the pump tells of an extended bolus every five minutes. */
    @Test
    fun anExtendedBolusIsOneToTheWatch() = runBlocking {
        val now = Instant.ofEpochSecond(Instant.now().epochSecond)
        val pump = { at: Instant -> at.epochSecond - 7 * 3600 - 1199145600L }
        val clock = PumpClock.unmeasured(ZoneId.of("America/Phoenix")).measured(pump(now), now)
        val began = now.minusSeconds(1200)
        val dao = HistoryLogDummyDao((0L..3).map { i ->
            HistoryLogItem(BolusDeliveryHistoryLog(
                pump(began.plusSeconds(300 * i)), 200L + i, 6, 1, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), BolusDeliveryHistoryLog.BolusSource.GUI, 0, 1_000, 2_000, 0, 60, 1_000 + 100 * i.toInt(),
            ))
        }.toMutableList())
        ControlX2PumpLink.attach(ApplicationProvider.getApplicationContext<Context>(), { true }, {}, {}, { 0 })
        val watched = HarmonicWatch.Pump()
        watched.history = HistoryLogRepo(dao)
        watched.clock = { clock }
        assertEquals(listOf(PastBolus(began.epochSecond, 1_300)), watched.boluses(0))
    }

    /** #324: with the app's screens closed the history is all there is of it; a stop from either ends it on both, before the history tells of it. */
    @Test
    fun theExtendedBolusThatRunsIsTheSameOnNowAndTheWatchUntilItIsStopped() = runBlocking {
        val now = Instant.ofEpochSecond(Instant.now().epochSecond)
        val pump = { at: Instant -> at.epochSecond - 7 * 3600 - 1199145600L }
        val clock = PumpClock.unmeasured(ZoneId.of("America/Phoenix")).measured(pump(now), now)
        val began = now.minusSeconds(1200)
        val until = began.plusSeconds(3600).toEpochMilli()
        val records = (0L..3).map { i ->
            HistoryLogItem(BolusDeliveryHistoryLog(
                pump(began.plusSeconds(300 * i)), 200L + i, 6, 1, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), BolusDeliveryHistoryLog.BolusSource.GUI, 0, 1_000, 2_000, 0, 60, 1_000 + 100 * i.toInt(),
            ))
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        ControlX2PumpLink.attach(context, { true }, {}, {}, { 0 })
        val requests = BolusRequests.open(folder.newFolder(), stopping)
        stopping.phone = requests
        fun watched() = HarmonicWatch.Pump().also {
            it.history = HistoryLogRepo(HistoryLogDummyDao(records.toMutableList()))
            it.clock = { clock }
            it.requests = { requests }
        }
        val watch = watched()
        assertNull("before the history is read", watch.extended)
        watch.boluses(0)
        assertEquals(WatchExtended(6, 300, 1_000, 1_700, until), watch.extended)
        val history = MutableLiveData(records.reversed())
        val phone = ControlX2Now(context, history, quotes = { _, _ -> null }, feed = NoFeed, requests = { requests }, pumpClock = { clock })
        val by = System.currentTimeMillis() + 5_000
        while (phone.state.extended == null && System.currentTimeMillis() < by) ShadowLooper.idleMainLooper()
        assertEquals(RunningExtended(6, 300, 1_000, 1_700, until), phone.state.extended)

        assertEquals(Outcome.CANCELED, requests.stopExtended("x1", Instant.now().epochSecond, 6, 1_000).outcome)
        assertNull(watch.extended)
        phone.refresh()
        assertNull(phone.state.extended)
        assertNull("nor after a restart", watched().apply { boluses(0) }.extended)

        val over = watched().apply { this.requests = { null } }
        over.history = HistoryLogRepo(HistoryLogDummyDao((records + pump(now).let { HistoryLogItem(BolexCompletedHistoryLog(it, 300L, 0, 6, 0f, 0.4f, 2f)) }).toMutableList()))
        over.boluses(0)
        assertNull("the pump's own word of its end", over.extended)
    }

    /** A pump that stops what it is asked to, and does nothing else. */
    private val stopping = object : PumpLink {
        lateinit var phone: BolusRequests
        override val connected = true
        override val bolusAllowed = true
        override val controlX2Pending = false
        override val pumpSid = 90_001
        override val apiVersion: ApiVersion = KnownApiVersion.API_V2_5.get()
        override fun send(message: Message) {
            when (message) {
                is CancelBolusRequest -> phone.onPumpMessage(CancelBolusResponse(0, message.bolusId, 0))
                is CurrentBolusStatusRequest -> phone.onPumpMessage(CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0))
                is LastBolusStatusV2Request -> phone.onPumpMessage(LastBolusStatusV2Response(0, 6, 0, 300, 0, 0, 4, 0, 2_000))
            }
        }
        override fun sendBolus(request: InitiateBolusRequest) = error("no bolus here")
    }

    private object NoFeed : GlucoseFeed {
        override fun latest(): GlucoseReading? = null
        override fun since(sinceMs: Long) = emptyList<GlucoseReading>()
        override val changes = MutableStateFlow<GlucoseReading?>(null)
    }
}
