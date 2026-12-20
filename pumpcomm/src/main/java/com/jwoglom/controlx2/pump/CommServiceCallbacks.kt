package com.jwoglom.controlx2.pump

import android.content.Context
import android.content.SharedPreferences
import com.jwoglom.controlx2.shared.enums.GlucoseUnit
import com.jwoglom.controlx2.shared.util.SendType
import com.jwoglom.pumpx2.pump.TandemError
import kotlinx.coroutines.Job

/**
 * Interface defining callbacks that extracted pump components use to communicate
 * with CommService. Replaces the `this@CommService` inner-class back-reference pattern.
 *
 * All mobile-app-specific types (Prefs, HttpDebugApiService, HistoryLogRepo,
 * NightscoutSyncWorker, XdripMessageDispatcher) are abstracted behind these methods so that
 * PumpCommHandler has no imports from the mobile app outside of pump/ and shared/.
 */
interface CommServiceCallbacks {
    fun getApplicationContext(): Context
    val supervisorJob: Job
    val pumpCommState: PumpCommState
    fun sendWearCommMessage(path: String, message: ByteArray)
    fun updateNotification(statusText: String? = null)
    fun updateNotificationWithPumpData(message: com.jwoglom.pumpx2.pump.messages.Message)
    fun markConnectionTime()
    fun showToast(text: String, duration: Int)
    fun getWearPrefs(): SharedPreferences?
    fun sendPumpCommMessages(pumpMsgBytes: ByteArray)
    /** Harmonic (#7): this pump message answers a Harmonic bolus request, so ControlX2 leaves it alone. */
    fun isHarmonicReply(message: com.jwoglom.pumpx2.pump.messages.Message): Boolean = false

    // --- Preference accessors (replaces Prefs(context).xxx()) ---
    fun prefAutoFetchHistoryLogs(): Boolean
    fun prefConnectionSharingEnabled(): Boolean
    fun prefOnlySnoopBluetoothEnabled(): Boolean
    fun prefInsulinDeliveryActions(): Boolean
    fun prefQualifyingEventToastsEnabled(): Boolean
    fun prefGlucoseUnit(): GlucoseUnit?
    fun prefSetPumpModelName(name: String)
    fun prefSetCurrentPumpSid(sid: Int)
    fun prefPumpFinderPumpMac(): String?
    fun prefUnbondOnNextCommInitMac(): String?
    fun prefSetUnbondOnNextCommInitMac(mac: String?)

    // --- Sync/dispatch callbacks (replaces NightscoutSyncWorker, XdripMessageDispatcher) ---
    fun onPumpConnectedSync(pumpSid: Int)
    fun dispatchExternalMessage(message: com.jwoglom.pumpx2.pump.messages.Message)

    // --- Debug API callbacks (replaces HttpDebugApiService direct access) ---
    fun onPumpMessageReceived(message: com.jwoglom.pumpx2.pump.messages.Message, source: SendType)
    fun onPumpCriticalError(error: TandemError, source: SendType)

    // --- Bolus response broadcasting (replaces direct BolusNotificationBroadcastReceiver reference) ---
    fun broadcastBolusInitiateResponse(responseBytes: ByteArray)
    fun broadcastBolusStatusUpdate(statusBytes: ByteArray)

    // --- History log factories (replaces direct HistoryLogFetcher/HistoryLogSyncWorker/HistoryLogRepo) ---
    fun createHistoryLogFetcher(
        pumpSid: Int,
        pumpSession: PumpSession,
        autoFetchEnabled: () -> Boolean,
    ): PumpHistoryLogFetcher

    fun createHistoryLogSyncWorker(requestSync: () -> Unit): PumpHistoryLogSyncWorker
}
