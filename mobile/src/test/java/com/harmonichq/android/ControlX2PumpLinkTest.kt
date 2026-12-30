package com.harmonichq.android

import android.os.Looper
import androidx.lifecycle.MutableLiveData
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.clock.PumpClock
import com.harmonichq.ui.pump.DeliveredBolus
import com.harmonichq.ui.pump.Pairing
import com.harmonichq.ui.pump.ProfileSegment
import com.harmonichq.ui.pump.PumpProfile
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.DataStore
import com.jwoglom.controlx2.PumpCriticalErrorState
import com.jwoglom.controlx2.PumpSetupStage
import com.jwoglom.controlx2.shared.MessagePaths
import com.jwoglom.controlx2.pump.ErrorPresentation
import com.jwoglom.controlx2.pump.Severity
import com.jwoglom.controlx2.shared.util.SendType
import com.jwoglom.controlx2.shared.util.pumpTimeToLocalTz
import com.jwoglom.pumpx2.pump.PumpState
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.builders.IDPManager
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.models.NotificationBundle
import com.jwoglom.pumpx2.pump.messages.models.PairingCodeType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlertStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CGMStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ProfileStatusResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * Harmonic's pump link over ControlX2's state, with a fake message bus: nothing here reaches a
 * pump or the comm service. Every value is made up.
 *
 * "The process dies" is a new link over a new [DataStore], with ControlX2's stored preferences
 * and pump state kept, as Android leaves them.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ControlX2PumpLinkTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val prefs = Prefs(context)
    private val ds = DataStore()
    private val sent = mutableListOf<Pair<String, String>>()
    private val asked = mutableListOf<Pair<SendType, List<Message>>>()
    private var clock = Instant.parse("2026-01-05T21:10:00Z")
    private var pumpClock: PumpClock? = null

    private fun link(store: DataStore = ds) = ControlX2PumpLink(
        context, store,
        sendMessage = { path, bytes -> sent += path to String(bytes) },
        sendPumpCommands = { type, msgs -> asked += type to msgs },
        cartridgeFills = MutableLiveData(emptyList<HistoryLogItem>()),
        now = { clock },
        pumpClock = { pumpClock ?: PumpClock.unmeasured(ZoneId.systemDefault()) },
    )

    /** Mid-pairing in ControlX2: the pump finder running, the pump not yet set up. */
    private fun finderRunning() {
        prefs.setPumpSetupComplete(false)
        prefs.setPumpFinderServiceEnabled(true)
    }

    /** ControlX2's pump finder has found one t:slim X2 and waits to be told which pump and what code. */
    private fun found(store: DataStore = ds, name: String = "tslim X2 ***000") {
        store.pumpFinderPumps.value = listOf(name to "00:00:00:00:00:01")
        store.pumpSetupStage.value = PumpSetupStage.PUMP_FINDER_SELECT_PUMP
    }

    /** A paired pump that dropped its connection; ControlX2 keeps trying to reach it. */
    private fun pairedButNotConnected() {
        prefs.setPumpSetupComplete(true)
        prefs.setPumpFinderServiceEnabled(false)
        ds.pumpConnected.value = false
        ds.pumpSetupStage.value = PumpSetupStage.PUMPX2_PUMP_DISCONNECTED
    }

    private fun waitOut() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ControlX2PumpLink.CONNECT_TIMEOUT_MS))

    private fun profile(name: String, basal: Int): IDPManager {
        val idp = IDPManager()
            .processMessage(ProfileStatusResponse(1, 0, -1, -1, -1, -1, -1, 0))
            .processMessage(IDPSettingsResponse(0, name, 2, 300, 10000, true))
        return IDPManager(
            IDPManager(idp)
                .processMessage(IDPSegmentResponse(0, 1, 240, 1800, 8000L, 110, 30, 0))
                .processMessage(IDPSegmentResponse(0, 0, 0, basal, 10000L, 110, 34, 0)),
        )
    }

    @Test
    fun readsWhatThePumpReported() {
        val link = link()
        ds.pumpConnected.value = true
        ds.cartridgeRemainingUnits.value = 18
        ds.batteryPercent.value = 78
        ds.controlIQEnabled.value = true
        ds.notificationBundle.value = NotificationBundle().add(AlertStatusResponse(AlertStatusResponse.AlertResponseType.LOW_INSULIN_ALERT.withBit()))

        val s = link.status
        assertTrue(s.connected)
        assertEquals(18, s.insulinLeft)
        assertEquals(78, s.battery)
        assertEquals(true, s.controlIQ)
        assertEquals(listOf("Low insulin"), s.alerts.map { it.name })
        assertTrue(s.insulinLow)
        assertFalse(s.batteryLow)
        assertEquals("Pump alert", s.needs)
    }

    @Test
    fun readsOnBoardTheBasalRateAndTheLastBolusForNow() {
        val link = link()
        ds.pumpConnected.value = true
        ds.iobUnits.value = 2.4
        // ControlX2 keeps the basal rate only as it shows it.
        ds.basalRate.value = "0.85u"
        ds.lastBolusStatusResponse.value = LastBolusStatusV2Response(0, 7, 500_000_000L, 3_200, 0, 0, 0, 0, 3_200)

        val s = link.status
        assertEquals(2.4, s.onBoard!!, 0.0)
        assertEquals(0.85, s.basal!!, 0.0)
        val at = pumpTimeToLocalTz(Dates.fromJan12008EpochSecondsToDate(500_000_000L)).toEpochMilli()
        assertEquals(DeliveredBolus(7, 3_200, at), s.lastBolus)
    }

    @Test
    fun readsTheActiveProfileInThePumpsOwnUnits() {
        val link = link()
        ds.idpManager.value = profile("Weekday", 800)

        assertEquals(
            PumpProfile("Weekday", listOf(ProfileSegment(0, 800, 10000L, 34), ProfileSegment(240, 1800, 8000L, 30))),
            link.status.profile,
        )
    }

    @Test
    fun theActiveProfileIsTheOneInSlotZeroWhateverItsId() {
        // As the pump reports it: slot 0 holds the active profile's id, here 2; the others follow.
        // Reading that id as a slot index picks the profile in slot 2, "Travel".
        var idp = IDPManager().processMessage(ProfileStatusResponse(3, 2, 0, 1, -1, -1, -1, 0))
        listOf(2 to "Weekend", 0 to "Weekday", 1 to "Travel").forEach { (id, name) ->
            idp = IDPManager(idp.processMessage(IDPSettingsResponse(id, name, 1, 300, 10000, true)))
            idp = IDPManager(idp.processMessage(IDPSegmentResponse(id, 0, 0, 800 + id, 10000L, 110, 34, 0)))
        }
        val link = link()
        ds.idpManager.value = idp

        assertEquals("Weekend", link.status.profile?.name)
        assertEquals(802, link.status.profile?.segments?.single()?.basalMilliunits)
    }

    @Test
    fun refreshAsksOnlyAConnectedPump() {
        val link = link()
        link.refresh(profile = true)
        assertTrue(asked.isEmpty())
        ds.pumpConnected.value = true
        link.refresh(profile = true)
        assertTrue(asked.isNotEmpty())
    }

    @Test
    fun eachRefreshReadsTheProfileAgainAndKeepsTheLastUntilItArrives() {
        val link = link()
        ds.pumpConnected.value = true
        ds.idpManager.value = profile("Weekday", 800)
        asked.clear()

        link.refresh(profile = true)

        // As ControlX2's Profiles pull-to-refresh: its profile reader starts over, past the cache.
        assertEquals(null, ds.idpManager.value)
        val firstRound = IDPManager().nextMessages().map { it.cargo.contentToString() }
        assertEquals(firstRound, asked.single { it.first == SendType.BUST_CACHE }.second.map { it.cargo.contentToString() })
        assertEquals("Weekday", link.status.profile?.name)

        ds.idpManager.value = profile("Weekend", 950)
        assertEquals("Weekend", link.status.profile?.name)
        assertEquals(950, link.status.profile?.segments?.first()?.basalMilliunits)
    }

    @Test
    fun theMinuteReadLeavesTheProfileAlone() {
        // Re-reading the profile would upload it to Nightscout again, so only opening and returning do it.
        val link = link()
        ds.pumpConnected.value = true
        val weekday = profile("Weekday", 800)
        ds.idpManager.value = weekday
        asked.clear()

        link.refresh(profile = false)

        assertSame(weekday, ds.idpManager.value)
        assertEquals(listOf(SendType.STANDARD), asked.map { it.first })
        assertEquals("Weekday", link.status.profile?.name)
    }

    @Test
    fun aCodeGoesToThePumpTheFinderFound() {
        finderRunning()
        val link = link()
        found()

        link.pair("417256", long = false)

        assertEquals(listOf(MessagePaths.TO_SERVER_SET_PAIRING_CODE to "417256"), sent)
        assertEquals("00:00:00:00:00:01", prefs.pumpFinderPumpMac())
        assertEquals(PairingCodeType.SHORT_6CHAR.label, prefs.pumpFinderPairingCodeType())
        assertEquals(PumpSetupStage.WAITING_PUMP_FINDER_CLEANUP, ds.pumpSetupStage.value)
        assertEquals(Pairing.Connecting, link.pairing)
    }

    @Test
    fun aCodeTypedBeforeThePumpIsFoundWaitsForIt() {
        finderRunning()
        val link = link()
        ds.pumpSetupStage.value = PumpSetupStage.PUMP_FINDER_SEARCHING_FOR_PUMPS

        link.pair("417256", long = false)
        assertTrue(sent.isEmpty())

        found()
        assertEquals(listOf(MessagePaths.TO_SERVER_SET_PAIRING_CODE to "417256"), sent)
    }

    @Test
    fun withNoTslimFoundNothingIsSentAndItCouldNotConnect() {
        finderRunning()
        val link = link()
        found(name = "Tandem Mobi ***000")

        link.pair("417256", long = false)

        assertTrue(sent.isEmpty())
        assertEquals("", prefs.pumpFinderPumpMac().orEmpty())
        assertEquals(Pairing.CouldNotConnect, link.pairing)
    }

    @Test
    fun aPumpAskingForACodeGetsItStraightAway() {
        pairedButNotConnected()
        val link = link()
        ds.pumpSetupStage.value = PumpSetupStage.PUMPX2_WAITING_FOR_PAIRING_CODE
        link.pair("417256", long = false)
        assertEquals(listOf(MessagePaths.TO_SERVER_SET_PAIRING_CODE to "417256"), sent)
    }

    @Test
    fun aConnectedPairedPumpIsNeverForgottenByTypingACode() {
        prefs.setPumpSetupComplete(true)
        prefs.setPumpFinderServiceEnabled(false)
        prefs.setPumpFinderPumpMac("00:00:00:00:00:01")
        ds.pumpConnected.value = true
        ds.pumpSetupStage.value = PumpSetupStage.PUMPX2_PUMP_CONNECTED
        val link = link()

        link.pair("a1b2c3d4e5f6g7h8", long = true)

        assertTrue(sent.isEmpty())
        assertTrue(prefs.pumpSetupComplete())
        assertEquals("00:00:00:00:00:01", prefs.pumpFinderPumpMac())
        assertEquals(Pairing.Paired, link.pairing)
    }

    @Test
    fun aCodeForAPumpThatDroppedWaitsAndNeverForgetsIt() {
        pairedButNotConnected()
        val link = link()

        link.pair("417256", long = false)

        assertTrue(sent.isEmpty())
        assertTrue(prefs.pumpSetupComplete())
        assertEquals(Pairing.Connecting, link.pairing)
        waitOut()
        assertEquals(Pairing.CouldNotConnect, link.pairing)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun afterCouldNotConnectANewCodeStartsOver() {
        pairedButNotConnected()
        val link = link()
        link.pair("417256", long = false)
        waitOut()

        link.pair("123456", long = false)

        assertEquals(listOf(MessagePaths.TO_SERVER_APP_RELOAD to ""), sent)
        assertFalse(prefs.pumpSetupComplete())
        assertTrue(prefs.pumpFinderServiceEnabled())
        assertEquals("123456", PumpState.getPairingCode(context))
    }

    @Test
    fun tryAgainStartsOverWithTheLastCode() {
        pairedButNotConnected()
        val link = link()
        link.pair("417256", long = false)
        waitOut()

        link.tryAgain()

        assertEquals(listOf(MessagePaths.TO_SERVER_APP_RELOAD to ""), sent)
        assertEquals("417256", PumpState.getPairingCode(context))
        assertEquals(Pairing.Connecting, link.pairing)
    }

    @Test
    fun backPutsCouldNotConnectBehindHim() {
        pairedButNotConnected()
        val link = link()
        link.pair("417256", long = false)
        waitOut()

        link.leave()
        assertEquals(Pairing.Ready, link.pairing)

        // A code typed after coming back waits for the pump again; nothing is forgotten.
        link.pair("417256", long = false)
        assertTrue(sent.isEmpty())
        assertTrue(prefs.pumpSetupComplete())
    }

    @Test
    fun anErrorControlX2WouldShowIsCouldNotConnect() {
        finderRunning()
        val link = link()
        ds.pumpSetupStage.value = PumpSetupStage.PUMP_FINDER_SEARCHING_FOR_PUMPS
        link.pair("417256", long = false)

        // A passing error, but seen often enough and for long enough that ControlX2's Pump Setup shows it.
        val presentation = ErrorPresentation(
            Severity.TRANSIENT, "made-up", "Made up", "", "", "", emptyList(),
            occurrenceThreshold = 3, timeThresholdMs = 30_000,
        )
        val longAgo = Instant.now().minusSeconds(60)
        ds.pumpCriticalError.value = PumpCriticalErrorState(presentation, longAgo, Instant.now(), 3, PumpSetupStage.PUMP_FINDER_SEARCHING_FOR_PUMPS)

        assertEquals(Pairing.CouldNotConnect, link.pairing)
    }

    @Test
    fun aRejectedCodeIsCodeDidNotWorkAndTheNextCodeStartsOver() {
        finderRunning()
        val link = link()
        found()
        link.pair("417256", long = false)
        ds.pumpSetupStage.value = PumpSetupStage.PUMPX2_INVALID_PAIRING_CODE
        assertEquals(Pairing.CodeDidNotWork, link.pairing)

        sent.clear()
        link.pair("123456", long = false)
        assertEquals(listOf(MessagePaths.TO_SERVER_APP_RELOAD to ""), sent)
        assertEquals("123456", PumpState.getPairingCode(context))
    }

    @Test
    fun anAcceptedCodeFinishesSetUp() {
        finderRunning()
        val link = link()
        found()
        link.pair("417256", long = false)
        ds.pumpSetupStage.value = PumpSetupStage.PUMPX2_PUMP_CONNECTED
        assertEquals(Pairing.Paired, link.pairing)
        assertTrue(prefs.pumpSetupComplete())
    }

    @Test
    fun aPumpPairedHereMayBolus() {
        finderRunning()
        prefs.setInsulinDeliveryActions(false)
        val link = link()
        found()
        link.pair("417256", long = false)
        ds.pumpSetupStage.value = PumpSetupStage.PUMPX2_PUMP_CONNECTED
        assertTrue(prefs.insulinDeliveryActions())
        assertTrue(PumpState.actionsAffectingInsulinDeliveryEnabled())
    }

    @Test
    fun theLinkOutlivesRotationWithItsAttemptAndAlertTimes() {
        finderRunning()
        val before = ControlX2PumpLink.of { link() }
        ds.notificationBundle.value = NotificationBundle().add(AlertStatusResponse(AlertStatusResponse.AlertResponseType.LOW_INSULIN_ALERT.withBit()))
        val seen = clock
        found()
        before.pair("417256", long = false)

        // The activity is created again; the pump accepts the code while it is.
        clock = clock.plusSeconds(600)
        val after = ControlX2PumpLink.of { error("a second link") }
        assertSame(before, after)
        ds.pumpSetupStage.value = PumpSetupStage.PUMPX2_PUMP_CONNECTED

        assertEquals(Pairing.Paired, after.pairing)
        assertTrue(prefs.pumpSetupComplete())
        assertEquals(seen, after.status.alerts.single().seen)
    }

    @Test
    fun theProcessDiesBeforeTheCodeIsSent() {
        finderRunning()
        ds.pumpSetupStage.value = PumpSetupStage.PUMP_FINDER_SEARCHING_FOR_PUMPS
        link().pair("417256", long = false)

        val fresh = DataStore()
        val after = link(fresh)
        assertEquals(Pairing.Ready, after.pairing)
        found(fresh)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun theProcessDiesAfterTheCodeIsSentAndThePumpAcceptsIt() {
        finderRunning()
        found()
        link().pair("417256", long = false)
        sent.clear()

        val fresh = DataStore()
        val after = link(fresh)
        assertEquals(Pairing.Ready, after.pairing)
        fresh.pumpSetupStage.value = PumpSetupStage.WAITING_PUMPX2_INIT
        fresh.pumpSetupStage.value = PumpSetupStage.PUMPX2_PUMP_CONNECTED

        assertTrue(prefs.pumpSetupComplete())
        assertEquals(Pairing.Paired, after.pairing)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun theProcessDiesAfterThePumpAcceptedTheCode() {
        finderRunning()
        found()
        link().pair("417256", long = false)
        ds.pumpSetupStage.value = PumpSetupStage.PUMPX2_PUMP_CONNECTED
        sent.clear()

        val fresh = DataStore()
        val after = link(fresh)
        fresh.pumpConnected.value = true
        fresh.pumpSetupStage.value = PumpSetupStage.PUMPX2_PUMP_CONNECTED
        after.pair("123456", long = false)

        assertTrue(prefs.pumpSetupComplete())
        assertTrue(sent.isEmpty())
    }

    @Test
    fun startingOverResumesAfterItsOwnRestartAndNeverOnALaterColdStart() {
        finderRunning()
        found()
        link().pair("417256", long = false)
        ds.pumpSetupStage.value = PumpSetupStage.PUMPX2_INVALID_PAIRING_CODE
        sent.clear()
        link().pair("a1b2c3d4e5f6g7h8", long = true)
        assertEquals(listOf(MessagePaths.TO_SERVER_APP_RELOAD to ""), sent)
        assertEquals(PairingCodeType.LONG_16CHAR.label, prefs.pumpFinderPairingCodeType())

        // The restart starting over asked for: the finder finds the pump and the code goes.
        sent.clear()
        val restarted = DataStore()
        assertEquals(Pairing.Connecting, link(restarted).pairing)
        found(restarted)
        assertEquals(listOf(MessagePaths.TO_SERVER_SET_PAIRING_CODE to "a1b2c3d4e5f6g7h8"), sent)

        // Killed before the pump answered, then opened again later: the code is not sent by itself.
        sent.clear()
        val later = DataStore()
        assertEquals(Pairing.Ready, link(later).pairing)
        found(later)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun afterStartingOversRestartCouldNotConnectAndTryAgainStillWork() {
        pairedButNotConnected()
        val before = link()
        before.pair("417256", long = false)
        waitOut()
        before.tryAgain()
        sent.clear()

        // The restart: the finder never finds the pump.
        val restarted = DataStore()
        val after = link(restarted)
        assertEquals(Pairing.Connecting, after.pairing)
        restarted.pumpSetupStage.value = PumpSetupStage.PUMP_FINDER_SEARCHING_FOR_PUMPS
        waitOut()
        assertEquals(Pairing.CouldNotConnect, after.pairing)

        after.tryAgain()
        assertEquals(listOf(MessagePaths.TO_SERVER_APP_RELOAD to ""), sent)
        assertEquals("417256", PumpState.getPairingCode(context))
        assertEquals(Pairing.Connecting, after.pairing)
    }

    @Test
    fun alertNamesReadAsWords() {
        assertEquals("Low insulin", ControlX2PumpLink.alertName("LOW_INSULIN_ALERT2"))
        assertEquals("Low power", ControlX2PumpLink.alertName("LOW_POWER_ALERT"))
        assertEquals("CGM error", ControlX2PumpLink.alertName("CGM_ERROR3"))
    }

    /** F23: the phone has just moved from Phoenix, and the pump's clock was last asked four minutes ago. */
    @Test
    fun theLastBolusAndTheSensorsEndKeepTheirMomentsAfterAMove() {
        val pump = { at: Instant -> at.epochSecond - 7 * 3600 - 1199145600L }
        val home = (-600L..-4 step 5).fold(PumpClock.unmeasured(ZoneId.of("America/Phoenix"))) { c, m -> clock.plusSeconds(60 * m).let { c.measured(pump(it), it) } }
        val bolus = clock.minusSeconds(1800)
        val sensor = clock.minus(Duration.ofHours(5))
        for (to in listOf("America/New_York", "Pacific/Honolulu")) {
            pumpClock = PumpClock.decode(ZoneId.of(to), home.encode())
            val store = DataStore()
            val link = link(store)
            store.lastBolusStatusResponse.value = LastBolusStatusV2Response(0, 7, pump(bolus), 3_200, 0, 0, 0, 0, 3_200)
            store.cgmStatusResponse.value = CGMStatusResponse(CGMStatusResponse.SessionState.SESSION_ACTIVE.ordinal, 0, pump(sensor), 0)
            assertEquals(to, DeliveredBolus(7, 3_200, bolus.toEpochMilli()), link.status.lastBolus)
            assertEquals(to, sensor.plus(Duration.ofDays(10)), link.status.sensorEnds)
        }
    }
}
