package com.harmonichq.watch

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.ControlX2PumpLink
import com.harmonichq.clock.PumpClock
import com.jwoglom.controlx2.db.historylog.HistoryLogDummyDao
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

/** What the watch is told of the pump's boluses. Every value is made up; no watch or pump is reached. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HarmonicWatchTest {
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
}
