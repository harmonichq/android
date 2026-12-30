package com.harmonichq.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.LiveData
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.ui.pump.DeliveredBolus
import com.harmonichq.ui.pump.Pairing
import com.harmonichq.ui.pump.ProfileSegment
import com.harmonichq.ui.pump.PumpAlert
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.pump.PumpProfile
import com.harmonichq.ui.pump.PumpStatus
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.messaging.MessageBusFactory
import com.jwoglom.controlx2.DataStore
import com.jwoglom.controlx2.PumpCriticalErrorState
import com.jwoglom.controlx2.PumpSetupStage
import com.jwoglom.controlx2.pump.Severity
import com.jwoglom.controlx2.shared.MessagePaths
import com.jwoglom.controlx2.shared.PumpMessageSerializer
import com.jwoglom.controlx2.shared.messaging.MessageBusSender
import com.jwoglom.controlx2.shared.util.SendType
import com.jwoglom.controlx2.shared.util.determinePumpModel
import com.jwoglom.pumpx2.pump.PumpState
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.builders.ControlIQInfoRequestBuilder
import com.jwoglom.pumpx2.pump.messages.builders.CurrentBatteryRequestBuilder
import com.jwoglom.pumpx2.pump.messages.builders.IDPManager
import com.jwoglom.pumpx2.pump.messages.builders.LastBolusStatusRequestBuilder
import com.jwoglom.pumpx2.pump.messages.builders.PumpChallengeRequestBuilder
import com.jwoglom.pumpx2.pump.messages.models.ApiVersion
import com.jwoglom.pumpx2.pump.messages.models.KnownApiVersion
import com.jwoglom.pumpx2.pump.messages.models.KnownDeviceModel
import com.jwoglom.pumpx2.pump.messages.models.NotificationBundle
import com.jwoglom.pumpx2.pump.messages.models.PairingCodeType
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CGMStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQIOBRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBasalStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentEGVGuiDataRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.GlobalMaxBolusSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.InsulinStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CGMStatusResponse
import timber.log.Timber
import java.time.Instant
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * Harmonic's Devices page and pairing, through ControlX2. One per process ([of]): rotation and a
 * recreated activity keep the attempt under way and when each alert was first seen.
 *
 * Reading: [status] follows ControlX2's [DataStore], which its pump connection fills, and the
 * newest cartridge fill in its history log. [refresh] asks the pump for the Dashboard's reads
 * and, when asked, reads the profile again as ControlX2's Profiles pull-to-refresh does; the last
 * profile stays on show until the new one has arrived.
 *
 * Pairing drives ControlX2's own pairing: its pump finder, its [PumpSetupStage] and the
 * `set-pairing-code` message that `MainActivity` hands to `PairingCodeEntry`. Where pairing
 * stands is read from ControlX2's stored state and stage, not from this object: whenever the
 * stage reaches PUMPX2_PUMP_CONNECTED with setup not complete, setup is completed, as Pump
 * Setup's Next does, whichever process sent the code.
 *
 * A code never forgets a pump that is paired and connected. Starting over (ControlX2's
 * "Forget pump", which restarts the app) happens only from Try again or a new code after
 * Couldn't connect, or a new code after Code didn't work. The code is kept in [PumpState]
 * across that restart and sent once the pump finder finds the pump; a later cold start does
 * not send it by itself.
 */
class ControlX2PumpLink(
    private val context: Context,
    private val ds: DataStore,
    private val sendMessage: (String, ByteArray) -> Unit,
    private val sendPumpCommands: (SendType, List<Message>) -> Unit,
    cartridgeFills: LiveData<List<HistoryLogItem>>,
    private val now: () -> Instant = Instant::now,
    private val pumpClock: () -> PumpClock = { HarmonicData.pumpClock(context) },
) : PumpLink {
    override var status by mutableStateOf(PumpStatus())
        private set
    override var pairing by mutableStateOf(Pairing.Ready)
        private set

    private class Attempt(val code: String, val type: PairingCodeType)

    /** The code typed and not yet sent; null once it has gone to the pump. */
    private var unsent: Attempt? = null
    private var last: Attempt? = null
    private val alertSeen = mutableMapOf<String, Instant>()
    private var cartridgeFilled: LocalDateTime? = null
    private var profile: PumpProfile? = null
    private val profileRequestsSent = mutableSetOf<String>()
    private val timeouts = Handler(Looper.getMainLooper())
    private val prefs get() = Prefs(context)
    private val restartMark get() = context.getSharedPreferences(HarmonicPrefs, Context.MODE_PRIVATE)

    init {
        fun watch(vararg data: LiveData<*>, then: () -> Unit) = data.forEach {
            @Suppress("UNCHECKED_CAST")
            (it as LiveData<Any?>).observeForever { then() }
        }
        watch(
            ds.pumpConnected, ds.pumpLastMessageTimestamp, ds.notificationBundle, ds.cartridgeRemainingUnits,
            ds.batteryPercent, ds.controlIQEnabled, ds.cgmStatusResponse, ds.idpManager,
            ds.iobUnits, ds.basalRate, ds.lastBolusStatusResponse,
        ) { read() }
        watch(ds.idpManager) { requestProfile(SendType.STANDARD) }
        cartridgeFills.observeForever { cartridgeFilled = it.firstOrNull()?.pumpTimeLocal(); read() }
        watch(ds.pumpSetupStage, ds.pumpFinderPumps, ds.pumpCriticalError) { advance() }

        // The restart that starting over asked for, once: its code is sent when the pump is found.
        if (restartMark.getBoolean(RestartKey, false)) {
            restartMark.edit().remove(RestartKey).commit()
            val saved = PumpState.getPairingCode(context).orEmpty()
            val type = prefs.pumpFinderPairingCodeType()?.takeIf { it.isNotEmpty() }?.let { PairingCodeType.fromLabel(it) }
            if (saved.isNotEmpty() && type != null) {
                begin(Attempt(saved, type))
                advance()
            }
        }
    }

    override fun refresh(profile: Boolean) {
        if (ds.pumpConnected.value != true) return
        sendPumpCommands(SendType.STANDARD, dashboardCommands)
        // Only on open and return: a complete profile is uploaded to Nightscout each time it is read.
        if (!profile) return
        // ControlX2's Profiles pull-to-refresh: its profile reader starts again, past the cache.
        profileRequestsSent.clear()
        val first = IDPManager().nextMessages()
        first.forEach { profileRequestsSent.add(it.cargo.contentToString()) }
        ds.idpManager.value = null
        sendPumpCommands(SendType.BUST_CACHE, first)
    }

    override fun pair(code: String, long: Boolean) {
        val type = if (long) PairingCodeType.LONG_16CHAR else PairingCodeType.SHORT_6CHAR
        val processed = try {
            PumpChallengeRequestBuilder.processPairingCode(code, type)
        } catch (e: PumpChallengeRequestBuilder.InvalidPairingCodeFormat) {
            // Its message is the format's fixed wording; the code is not in it.
            Timber.w("pair: %s", e.message)
            pairing = Pairing.CodeDidNotWork
            return
        }
        val a = Attempt(processed, type)
        last = a
        if (pairedAndConnected()) {
            pairing = Pairing.Paired
            return
        }
        val startOver = pairing == Pairing.CouldNotConnect || ds.pumpSetupStage.value == PumpSetupStage.PUMPX2_INVALID_PAIRING_CODE
        begin(a)
        if (startOver) startOver(a) else advance()
    }

    override fun tryAgain() {
        val a = last ?: return
        if (pairing != Pairing.CouldNotConnect) return
        if (pairedAndConnected()) {
            pairing = Pairing.Paired
            return
        }
        begin(a)
        startOver(a)
    }

    override fun leave() {
        if (pairing != Pairing.Connecting) {
            pairing = Pairing.Ready
            unsent = null
        }
    }

    private fun pairedAndConnected() = prefs.pumpSetupComplete() && ds.pumpConnected.value == true

    private fun begin(a: Attempt) {
        last = a
        unsent = a
        pairing = Pairing.Connecting
        timeouts.removeCallbacksAndMessages(null)
        timeouts.postDelayed({ if (last === a && pairing == Pairing.Connecting) pairing = Pairing.CouldNotConnect }, CONNECT_TIMEOUT_MS)
    }

    /** Follows ControlX2's pairing stage. */
    private fun advance() {
        val stage = ds.pumpSetupStage.value
        if (stage == PumpSetupStage.PUMPX2_PUMP_CONNECTED && !prefs.pumpSetupComplete()) {
            // The pump took a code: what ControlX2's Pump Setup does on its Next.
            prefs.setPumpSetupComplete(true)
            InsulinActionsOn.apply(context)
            unsent = null
            pairing = Pairing.Paired
            return
        }
        if (pairing != Pairing.Connecting) return
        val a = unsent
        when {
            stage == PumpSetupStage.PUMPX2_INVALID_PAIRING_CODE -> {
                unsent = null
                pairing = Pairing.CodeDidNotWork
            }
            stage == PumpSetupStage.PUMPX2_PUMP_CONNECTED && a == null -> pairing = Pairing.Paired
            stage == PumpSetupStage.PERMISSIONS_NOT_GRANTED || shouldShowError(ds.pumpCriticalError.value) -> pairing = Pairing.CouldNotConnect
            a == null -> {}
            stage == PumpSetupStage.PUMPX2_WAITING_FOR_PAIRING_CODE -> send(a)
            stage in FoundStages -> sendToFinder(a)
        }
    }

    /** What ControlX2's Pump Setup does when he picks the pump, its code type, and taps Pair. */
    private fun sendToFinder(a: Attempt) {
        val pumps = ds.pumpFinderPumps.value.orEmpty()
        if (pumps.isEmpty()) return
        val pump = pumps.firstOrNull { determinePumpModel(it.first) == KnownDeviceModel.TSLIM_X2 }
        if (pump == null) {
            // Only a t:slim X2 is paired here; a list without one is a pump not found.
            unsent = null
            pairing = Pairing.CouldNotConnect
            return
        }
        prefs.setPumpFinderPumpMac(pump.second)
        ds.setupDeviceName.value = pump.first
        prefs.setPumpFinderPairingCodeType(a.type.label)
        ds.setupPairingCodeType.value = a.type
        unsent = null
        ds.pumpSetupStage.value = ds.pumpSetupStage.value?.nextStage(PumpSetupStage.WAITING_PUMP_FINDER_CLEANUP)
        sendMessage(MessagePaths.TO_SERVER_SET_PAIRING_CODE, a.code.toByteArray())
    }

    private fun send(a: Attempt) {
        unsent = null
        sendMessage(MessagePaths.TO_SERVER_SET_PAIRING_CODE, a.code.toByteArray())
    }

    /** ControlX2's "Forget pump", keeping the code to send after the restart it causes. */
    private fun startOver(a: Attempt) {
        prefs.setPumpSetupComplete(false)
        prefs.setPumpFinderPumpMac("")
        prefs.setPumpFinderServiceEnabled(true)
        prefs.setCurrentPumpSid(-1)
        PumpState.resetState(context)
        PumpState.setPairingCode(context, a.code)
        prefs.setPumpFinderPairingCodeType(a.type.label)
        restartMark.edit().putBoolean(RestartKey, true).commit()
        sendMessage(MessagePaths.TO_SERVER_APP_RELOAD, ByteArray(0))
    }

    /** Sends the next round of ControlX2's profile reads, each request once per refresh. */
    private fun requestProfile(type: SendType) {
        if (ds.pumpConnected.value != true) return
        val manager = ds.idpManager.value ?: IDPManager()
        if (manager.isComplete) return
        val next = manager.nextMessages().filter { profileRequestsSent.add(it.cargo.contentToString()) }
        if (next.isNotEmpty()) sendPumpCommands(type, next)
    }

    private fun read() {
        val at = now()
        val alerts = ds.notificationBundle.value?.get().orEmpty().map { (it as? Enum<*>)?.name ?: it.toString() }
        alertSeen.keys.retainAll(alerts.toSet())
        alerts.forEach { alertSeen.getOrPut(it) { at } }
        val manager = ds.idpManager.value
        if (manager?.isComplete == true) {
            // The pump puts the active profile's id in slot 0. PumpX2's `activeProfile` reads that id
            // as a slot index, so it names another profile whenever the two differ.
            profile = manager.profiles.firstOrNull { it.profileIndex == 0 }?.let { p ->
                PumpProfile(
                    name = p.idpSettingsResponse.name,
                    segments = p.segments.orEmpty().sortedBy { it.profileStartTime }.map {
                        ProfileSegment(it.profileStartTime, it.profileBasalRate, it.profileCarbRatio, it.profileISF)
                    },
                )
            }
        }
        val cgm = ds.cgmStatusResponse.value
        status = PumpStatus(
            connected = ds.pumpConnected.value == true,
            asOf = ds.pumpLastMessageTimestamp.value,
            alerts = alerts.map { PumpAlert(alertName(it), alertSeen.getValue(it)) },
            insulinLeft = ds.cartridgeRemainingUnits.value,
            insulinLow = alerts.any { "INSULIN" in it || "CARTRIDGE" in it },
            battery = ds.batteryPercent.value,
            batteryLow = alerts.any { "POWER" in it || "BATTERY" in it },
            controlIQ = ds.controlIQEnabled.value,
            cartridgeFilled = cartridgeFilled,
            // ControlX2's sensor end: ten days from the session's start (MainActivity, CGMStatusResponse).
            sensorEnds = cgm?.takeIf { it.sessionState == CGMStatusResponse.SessionState.SESSION_ACTIVE }
                ?.let { moment(it.sensorStartedTimestamp).plus(10, ChronoUnit.DAYS) },
            profile = profile,
            onBoard = ds.iobUnits.value,
            // ControlX2 keeps the basal rate only as it shows it, "0.85u".
            basal = ds.basalRate.value?.removeSuffix("u")?.replace(',', '.')?.toDoubleOrNull(),
            lastBolus = ds.lastBolusStatusResponse.value?.takeIf { it.timestamp > 0 }
                ?.let { DeliveredBolus(it.bolusId, it.deliveredVolume, moment(it.timestamp).toEpochMilli()) },
        )
    }

    private fun moment(pumpTimeSec: Long): Instant = pumpClock().moments(listOf(pumpTimeSec), now()).single()

    companion object {
        private var instance: ControlX2PumpLink? = null

        /** The process's one link: an activity created again, on rotation, gets the same one. */
        fun of(make: () -> ControlX2PumpLink): ControlX2PumpLink = instance ?: make().also { instance = it }

        /**
         * The process's one link over ControlX2's message bus, which outlives any activity. Pump
         * reads go as `MainActivity.sendPumpCommands` sends them.
         */
        fun of(context: Context, ds: DataStore, cartridgeFills: LiveData<List<HistoryLogItem>>) = of {
            val app = context.applicationContext
            ControlX2PumpLink(app, ds, messageBus(app), pumpCommands(app), cartridgeFills)
        }

        /** How long Connecting waits for the pump before it says Couldn't connect. */
        const val CONNECT_TIMEOUT_MS = 90_000L

        /** Harmonic's own preferences, beside ControlX2's. */
        private const val HarmonicPrefs = "harmonic"

        /** Set by starting over and cleared by the restart it causes, so only that restart sends the saved code. */
        private const val RestartKey = "pairing-restart"

        /** ControlX2's stages once its pump finder has found a pump and waits to be told which and with what code. */
        private val FoundStages = setOf(
            PumpSetupStage.PUMP_FINDER_SELECT_PUMP,
            PumpSetupStage.PUMP_FINDER_TSLIM_CHOOSE_PAIRING_CODE_TYPE,
            PumpSetupStage.PUMP_FINDER_TSLIM_ENTER_PAIRING_CODE,
        )

        /** An alert's name as the pump's message names it, in words: LOW_INSULIN_ALERT2 is "Low insulin". */
        fun alertName(raw: String): String {
            val words = raw.trimEnd { it.isDigit() }.removeSuffix("_ALERT").removeSuffix("_ALARM").split('_').filter { it.isNotEmpty() }
            return words.mapIndexed { i, w ->
                when {
                    w == "CGM" || w == "IQ" || w == "USB" -> w
                    i == 0 -> w.lowercase().replaceFirstChar { it.uppercase() }
                    else -> w.lowercase()
                }
            }.joinToString(" ")
        }
    }
}

/** Sends on ControlX2's message bus, which outlives any activity, as its UI does. */
internal fun messageBus(app: Context): (String, ByteArray) -> Unit =
    { path, bytes -> MessageBusFactory.createMessageBus(app).sendMessage(path, bytes, MessageBusSender.MOBILE_UI) }

/** Asks the pump over [messageBus], as `MainActivity.sendPumpCommands` does. */
internal fun pumpCommands(app: Context): (SendType, List<Message>) -> Unit {
    val send = messageBus(app)
    return { type, msgs -> send("${MessagePaths.PREFIX_TO_PUMP}${type.slug}", PumpMessageSerializer.toBulkBytes(msgs)) }
}

// The reads ControlX2's Dashboard asked for, kept when its screen went: the status Pump shows,
// HistoryLogStatusRequest to start the history-log fetcher, and the notification badge's reads.
private fun apiVersion(): ApiVersion = PumpState.getPumpAPIVersion() ?: KnownApiVersion.API_V2_5.get()

private val dashboardCommands = listOf(
    CurrentBatteryRequestBuilder.create(apiVersion()),
    ControlIQIOBRequest(),
    InsulinStatusRequest(),
    LastBolusStatusRequestBuilder.create(apiVersion()),
    HomeScreenMirrorRequest(),
    ControlIQInfoRequestBuilder.create(apiVersion()),
    CurrentBasalStatusRequest(),
    CGMStatusRequest(),
    CurrentEGVGuiDataRequest(),
    GlobalMaxBolusSettingsRequest(),
    HistoryLogStatusRequest(),
    *NotificationBundle.allRequests().toTypedArray()
).filter { msg ->
    !msg.props().minApi.get().greaterThan(apiVersion())
}

// When ControlX2's pump setup showed a connection error: a transient one only once it has
// repeated and lasted, the others once they reach their count.
private fun shouldShowError(errorState: PumpCriticalErrorState?): Boolean = errorState != null && when (errorState.presentation.severity) {
    Severity.TRANSIENT -> errorState.occurrences >= errorState.presentation.occurrenceThreshold &&
        java.time.Duration.between(errorState.firstSeenAt, Instant.now()).toMillis() >= errorState.presentation.timeThresholdMs
    Severity.ACTIONABLE, Severity.FATAL -> errorState.occurrences >= errorState.presentation.occurrenceThreshold
}
