package com.jwoglom.controlx2

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import com.harmonichq.bolus.ControlX2PumpLink
import com.harmonichq.bolus.HarmonicBolus
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.shared.enums.DeviceRole
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.controlx2.messaging.MessageBusFactory
import com.jwoglom.controlx2.util.ShouldLogToFile
import com.jwoglom.controlx2.pump.BleChangeReceiver
import com.jwoglom.controlx2.pump.BolusManager
import com.jwoglom.controlx2.pump.CommServiceCallbacks
import com.jwoglom.controlx2.pump.PumpCommHandler
import com.jwoglom.controlx2.pump.PumpCommState
import com.jwoglom.controlx2.pump.PumpFinderCommHandler
import com.jwoglom.controlx2.pump.PumpHistoryLogFetcher
import com.jwoglom.controlx2.pump.PumpHistoryLogSyncWorker
import com.jwoglom.controlx2.pump.PumpSession
import com.jwoglom.controlx2.shared.enums.GlucoseUnit
import com.jwoglom.controlx2.shared.util.SendType
import com.jwoglom.controlx2.sync.nightscout.NightscoutSyncWorker
import com.jwoglom.controlx2.sync.tandemsource.TandemSourceUploadRuntime
import com.jwoglom.controlx2.sync.tandemsource.TandemSourceUploadWorker
import com.jwoglom.controlx2.sync.xdrip.XdripMessageDispatcher
import com.jwoglom.controlx2.util.HistoryLogFetcher
import com.jwoglom.controlx2.util.HistoryLogSyncWorker
import com.jwoglom.pumpx2.pump.TandemError
import com.jwoglom.controlx2.shared.CommServiceCodes
import com.jwoglom.controlx2.shared.FeatureFlags
import com.jwoglom.controlx2.shared.InitiateConfirmedBolusSerializer
import com.jwoglom.controlx2.shared.MessagePaths
import com.jwoglom.controlx2.shared.PumpMessageSerializer
import com.jwoglom.controlx2.shared.messaging.MessageBus
import com.jwoglom.controlx2.shared.messaging.MessageBusSender
import com.jwoglom.controlx2.shared.messaging.MessageListener
import com.jwoglom.controlx2.shared.util.registerAppReloadShutdownHook
import com.jwoglom.controlx2.shared.util.setupTimber
import com.jwoglom.controlx2.shared.util.triggerAppReload
import com.jwoglom.controlx2.shared.util.unregisterAppReloadShutdownHook
import com.jwoglom.pumpx2.pump.PumpState
import com.jwoglom.pumpx2.pump.messages.bluetooth.Characteristic
import com.jwoglom.pumpx2.pump.messages.builders.CurrentBatteryRequestBuilder
import com.jwoglom.pumpx2.pump.messages.models.ApiVersion
import com.jwoglom.pumpx2.pump.messages.models.InsulinUnit
import com.jwoglom.pumpx2.pump.messages.models.KnownApiVersion
import com.jwoglom.pumpx2.pump.messages.models.PairingCodeType
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQIOBRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.InsulinStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQIOBResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBatteryAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.InsulinStatusResponse
import com.welie.blessed.BluetoothPeripheral
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.Instant


class CommService : Service(), CommServiceCallbacks {
    override val supervisorJob = SupervisorJob()
    private val scope = CoroutineScope(supervisorJob + Dispatchers.Main.immediate)

    private var serviceLooper: Looper? = null
    private var pumpCommHandler: PumpCommHandler? = null
    private var pumpFinderCommHandler: PumpFinderCommHandler? = null

    private lateinit var messageBus: MessageBus
    var httpDebugApiService: HttpDebugApiService? = null
    private var tandemSourceUpload: TandemSourceUploadRuntime? = null
        private set

    @androidx.annotation.VisibleForTesting
    internal fun setMessageBusForTesting(bus: MessageBus) {
        messageBus = bus
    }

    @androidx.annotation.VisibleForTesting
    internal fun simulateConnectedPump(peripheral: BluetoothPeripheral) {
        pumpCommHandler!!.simulateConnectedPump(peripheral)
    }

    private lateinit var bolusManager: BolusManager

    // Hook used by triggerAppReload to give pumpx2 a chance to drop the GATT
    // link cleanly before Runtime.exit(0). Held as a field so we can
    // unregister in onDestroy and avoid duplicate registrations on
    // service-restart cycles.
    private val appReloadShutdownHook: (Long) -> Unit = { timeoutMs ->
        try {
            val ok = pumpCommHandler?.shutdownAndAwaitDisconnect(timeoutMs) ?: false
            Timber.i("appReloadShutdownHook: graceful BLE shutdown ok=$ok timeoutMs=$timeoutMs")
        } catch (t: Throwable) {
            Timber.w(t, "appReloadShutdownHook: graceful BLE shutdown threw")
        }
    }

    private var serviceStatusAcknowledged = false
    // Harmonic: with no screen open (after a reboot or an update) nothing acknowledges, so the
    // sends stop after about 30 s; a screen opened later asks for the status from onResume.
    private var serviceStatusSendsLeft = 15
    private var serviceStatusHandler: Handler? = null
    private val serviceStatusTask = object : Runnable {
        override fun run() {
            if (!serviceStatusAcknowledged && serviceStatusSendsLeft-- > 0) {
                Timber.i("Periodically sending service status (not yet acknowledged)")
                if (Prefs(applicationContext).pumpFinderServiceEnabled()) {
                    sendWearCommMessage(MessagePaths.TO_SERVER_PUMP_FINDER_STARTED, "".toByteArray())
                } else {
                    sendWearCommMessage(MessagePaths.TO_SERVER_COMM_STARTED, "".toByteArray())
                }
                serviceStatusHandler?.postDelayed(this, 2000)
            }
        }
    }

    @androidx.annotation.VisibleForTesting
    override val pumpCommState = PumpCommState()

    val historyLogDb by lazy { HistoryLogDatabase.getDatabase(this) }
    val historyLogRepo by lazy { HistoryLogRepo(historyLogDb.historyLogDao()) }


    // PumpCommHandler extracted to pump/PumpCommHandler.kt
    // PumpFinderCommHandler extracted to pump/PumpFinderCommHandler.kt

    override fun sendWearCommMessage(path: String, message: ByteArray) {
        // Harmonic: pump messages are already logged under L:Messages; logging each payload again costs battery.
        if (!path.startsWith(MessagePaths.PREFIX_FROM_PUMP)) {
            Timber.i("service sendMessage: $path ${String(message)}")
        }
        messageBus.sendMessage(path, message, MessageBusSender.COMM_SERVICE)
        // Harmonic (#137): the standing notification follows the pump's connection as Now does, from these messages.
        val connected = when (path) {
            MessagePaths.FROM_PUMP_PUMP_CONNECTED -> true
            MessagePaths.FROM_PUMP_PUMP_DISCONNECTED, MessagePaths.FROM_PUMP_PUMP_NOT_CONNECTED -> false
            else -> null
        }
        if (connected != null && connected != pumpConnected) {
            pumpConnected = connected
            if (!connected) com.harmonichq.android.ControlIqWatch.of(applicationContext).onDisconnected() // Harmonic (#219)
            updateNotification()
        }
    }

    // Harmonic (#137): the pump's connection, as the standing notification shows it.
    @Volatile private var pumpConnected = false

    // BleChangeReceiver and BondState extracted to pump/BleChangeReceiver.kt
    private var bleChangeReceiver = BleChangeReceiver()

    private val periodicUpdateIntervalMs: Long = 1000 * 60 * 5 // 5 minutes
    private var periodicUpdateTask: Runnable = Runnable {}
    init {
        periodicUpdateTask = Runnable {
            pumpCommHandler?.postDelayed(periodicUpdateTask, periodicUpdateIntervalMs)

            fun apiVersion(): ApiVersion {
                var apiVersion = PumpState.getPumpAPIVersion()
                if (apiVersion == null) {
                    apiVersion = KnownApiVersion.API_V2_5.get()
                }
                return apiVersion
            }

            Timber.i("running periodicUpdateTask")
            sendPumpCommMessages(PumpMessageSerializer.toBulkBytes(listOf(
                CurrentBatteryRequestBuilder.create(apiVersion()),
                ControlIQIOBRequest(),
                InsulinStatusRequest(),
                HistoryLogStatusRequest(),
                // Harmonic (#86): the pump's clock, measured against the phone's at every refresh.
                com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest(),
                com.jwoglom.pumpx2.pump.messages.builders.ControlIQInfoRequestBuilder.create(apiVersion()), // Harmonic (#219): whether Control-IQ is on, also with no glucose readings
            )))
            // Harmonic (#137): a reading that turned old or missing shows by the next refresh.
            updateNotification()
        }
    }

    fun isPumpReadyForHistoryFetch(): Boolean {
        return pumpCommHandler?.isPumpReadyForHistoryFetch() == true
    }

    fun getPumpSession(): PumpSession? {
        return pumpCommHandler?.currentSession
    }

    override fun onCreate() {
        super.onCreate()
        postedFontScale = resources.configuration.fontScale

        // Timber already set in up MUA, but for good measure:
        setupTimber("MWC",
            context = this,
            logToFile = true,
            shouldLog = ShouldLogToFile(this),
            writeCharacteristicFailedCallback = handleWriteCharacteristicFailedCallback)
        Timber.i("service onCreate")

        registerAppReloadShutdownHook(appReloadShutdownHook)

        // The Wear data layer auto-starts CommService whenever a /to-phone or
        // /from-pump message arrives (see AndroidManifest intent-filter). When
        // the phone is in CLIENT mode the watch is the pump-host and CommService
        // must NOT scan/bond — otherwise the OS pairing popup keeps appearing
        // and the pump's bond stays on the phone, blocking watch-side pairing.
        if (Prefs(applicationContext).deviceRole() != DeviceRole.PUMP_HOST) {
            Timber.w("commService is short-circuiting because deviceRole is CLIENT")
            stopSelf()
            return
        }

        // Listen to BLE state changes
        val intentFilter = IntentFilter()
        intentFilter.addAction("android.bluetooth.adapter.action.STATE_CHANGED")
        intentFilter.addAction("android.bluetooth.device.action.BOND_STATE_CHANGED")
        registerReceiver(bleChangeReceiver, intentFilter)


        if (!Prefs(applicationContext).tosAccepted()) {
            Timber.w("commService is short-circuiting because first TOS not accepted")
            return
        } else if (!Prefs(applicationContext).serviceEnabled()) {
            Timber.w("commService is short-circuiting because service not enabled")
            return
        }

        com.harmonichq.glucose.Glucose.usePump(this) { isPumpReadyForHistoryFetch().also { if (it) sendPumpCommMessages(PumpMessageSerializer.toBulkBytes(listOf(com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentEGVGuiDataRequest()))) } } // Harmonic (#124): glucose asked of the pump first
        com.harmonichq.glucose.Glucose.start(this) // Harmonic: Dexcom Share, kept alive by this service
        // Harmonic (#71): the standing notification shows each new reading, and comes back when notifications are allowed again.
        scope.launch { com.harmonichq.glucose.Glucose.feed(this@CommService).changes.collect { updateNotification() } }
        stopStatusReposts = statusNotification.onAllowed { repostNotification() }
        stopScreenOn = statusNotification.onScreenOn { updateNotification() } // Harmonic (#137): an old reading shows when the screen turns on
        stopDismissedReposts = statusNotification.onDismissed { repostNotification() } // Harmonic (#137): swiped away, it comes back at once
        com.harmonichq.android.InsulinActionsOn.apply(applicationContext) // Harmonic: bolus on before the pump session starts

        // Start up the thread running the service. Note that we create a
        // separate thread because the service normally runs in the process's
        // main thread, which we don't want to block. We also make it
        // background priority so CPU-intensive work will not disrupt our UI.
        val handlerThread = HandlerThread("PumpCommServiceThread", Process.THREAD_PRIORITY_FOREGROUND)
        handlerThread.start()
        Timber.d("service thread start")

        // Get the HandlerThread's Looper and use it for our Handler
        serviceLooper = handlerThread.looper

        messageBus = MessageBusFactory.createMessageBus(this)
        messageBus.addMessageListener(object : MessageListener {
            override fun onMessageReceived(path: String, data: ByteArray, sourceNodeId: String) {
                handleMessageReceived(path, data, sourceNodeId)
            }
        })

        bolusManager = BolusManager(applicationContext, ::sendWearCommMessage)
        // Harmonic (#7): every Harmonic bolus request goes through one layer per process,
        // which reaches the pump through this service while it runs.
        ControlX2PumpLink.attach(applicationContext, ::isPumpReadyForHistoryFetch, ::sendPumpCommMessages, ::sendPumpCommBolusMessage) { pumpCommHandler?.getPumpSid() }
        HarmonicBolus.requests(applicationContext)
        scope.launch { com.harmonichq.android.HistoryNotice(applicationContext).follow() } // Harmonic (#179): says when pump history is unavailable
        com.harmonichq.watch.HarmonicWatch.start(applicationContext, historyLogRepo) // Harmonic (#8): the watch's messages
        com.harmonichq.android.HarmonicSuggestions.start(applicationContext) // Harmonic (#53): suggested boluses
        scope.launch { com.harmonichq.android.TuningRounds.of(applicationContext).follow() } // Harmonic (#220): what ends a tuning round
        scope.launch { com.harmonichq.android.CarbRiseTest.of(applicationContext).follow() } // Harmonic (#221): the carb-rise test's steps
        scope.launch { com.harmonichq.android.OvernightBasalRound.of(applicationContext).follow() } // Harmonic (#223): the night's steps and its bedtime offer
        scope.launch { com.harmonichq.android.CarbRatioRound.of(applicationContext).follow() } // Harmonic (#224): the carb ratio round's steps
        scope.launch { com.harmonichq.android.OvernightCorrectionRound.of(applicationContext).follow() } // Harmonic (#225): the overnight correction's steps and its bedtime offer
        scope.launch { com.harmonichq.android.AfterTestCorrections.of(applicationContext).follow() } // Harmonic (#222): the bolus after a carb-rise test
        scope.launch { com.harmonichq.android.HarmonicRecords.of(applicationContext).follow() } // Harmonic (#438): the copy on his records server
        com.harmonichq.data.HarmonicData.start(applicationContext, historyLogRepo, readSettings = { tandemSourceUpload?.readSettings() ?: error("pump reads not ready") }) { pumpCommHandler?.getPumpSid() ?: Prefs(applicationContext).currentPumpSid().takeIf { it >= 0 } } // Harmonic (#11, #58): the engine's store, the pump's settings included

        // Initialize and start HTTP Debug API service
        httpDebugApiService = HttpDebugApiService(applicationContext)
        httpDebugApiService?.getCurrentPumpDataCallback = { getCurrentPumpDataJson() }
        httpDebugApiService?.getCurrentPumpSidCallback = { pumpCommHandler?.getPumpSid() ?: Prefs(applicationContext).currentPumpSid() }
        httpDebugApiService?.sendPumpMessagesCallback = { data -> sendPumpCommMessages(data) }
        httpDebugApiService?.sendMessagingCallback = { path, data -> sendWearCommMessage(path, data) }
        httpDebugApiService?.onHistoryLogInsertedCallback = { item -> httpDebugApiService?.onHistoryLogInserted(item) }
        httpDebugApiService?.start()

        tandemSourceUpload = TandemSourceUploadRuntime(
            historyLogRepo = historyLogRepo,
            pumpSession = ::getPumpSession,
            pumpSid = { pumpCommHandler?.getPumpSid() ?: Prefs(applicationContext).currentPumpSid().takeIf { it >= 0 } },
            pumpSnCode = { Prefs(applicationContext).tandemSourcePumpSnCode() },
        ).also { TandemSourceUploadRuntime.current = it }

        if (Prefs(applicationContext).pumpFinderServiceEnabled()) {
            pumpFinderCommHandler = PumpFinderCommHandler(serviceLooper!!, this)
        } else {
            pumpCommHandler = PumpCommHandler(serviceLooper!!, this)

            pumpCommHandler?.postDelayed(periodicUpdateTask, periodicUpdateIntervalMs)
        }


        // Start periodic status sender (will stop when acknowledged)
        serviceStatusHandler = Handler(serviceLooper!!).apply { postDelayed(serviceStatusTask, 500) }
    }

    override fun onBind(intent: Intent?) = null

    @androidx.annotation.VisibleForTesting
    internal fun handleMessageReceived(path: String, data: ByteArray, sourceNodeId: String) {
        // Ignore noisy loopback logs for pump-originated broadcasts.
        if (!path.startsWith(MessagePaths.PREFIX_FROM_PUMP)) {
            // Harmonic (#309): the pairing code is never logged.
            Timber.d("service messageReceived: $path ${if (path == MessagePaths.TO_SERVER_SET_PAIRING_CODE) "" else String(data)} from $sourceNodeId")
        }
        httpDebugApiService?.onMessagingReceived(path, data, sourceNodeId)
        if (!HarmonicBolus.controlX2MayRun(applicationContext, path, data)) return // Harmonic (#7)
        when (path) {
            MessagePaths.TO_SERVER_FORCE_RELOAD -> {
                Timber.i("force-reload")
                triggerAppReload(applicationContext)
            }
            MessagePaths.TO_SERVER_WIZARD_PEER_RESCUED -> {
                if (!com.jwoglom.controlx2.shared.FeatureFlag.enabled(
                        applicationContext,
                        com.jwoglom.controlx2.shared.FeatureFlag.BTHostSwitch,
                    )) {
                    Timber.w("peer-rescued ignored: BTHostSwitch feature flag disabled")
                } else {
                    Timber.i("peer-rescued: peer is taking pump-host, flipping to CLIENT")
                    com.jwoglom.controlx2.util.applyPeerRescueFromService(
                        applicationContext, becomeClient = true,
                    )
                }
            }
            MessagePaths.TO_SERVER_SET_PAIRING_CODE -> {
                Timber.i("set-pairing-code received in service")
            }
            MessagePaths.TO_SERVER_STOP_PUMP_FINDER -> {
                Timber.i("stop-pump-finder")
                sendStopPumpFinderComm()
                if (String(data) == "init_comm") {
                    pumpFinderCommHandler = null
                    pumpCommHandler = PumpCommHandler(serviceLooper!!, this)
                    val filterToMac = Prefs(applicationContext).pumpFinderPumpMac().orEmpty()
                    val pairingCodeType = Prefs(applicationContext).pumpFinderPairingCodeType().orEmpty()
                    val pairingCodeTypeEnum = if (pairingCodeType.isNotEmpty())
                        PairingCodeType.fromLabel(pairingCodeType)
                    else
                        PairingCodeType.SHORT_6CHAR
                    Prefs(applicationContext).setPumpFinderServiceEnabled(false)
                    Prefs(applicationContext).setUnbondOnNextCommInitMac(filterToMac)
                    Timber.i("stop-pump-finder-next: filterToMac=$filterToMac pairingCodeType=$pairingCodeType")

                    pumpCommHandler?.postDelayed(periodicUpdateTask, periodicUpdateIntervalMs)
                    sendInitPumpComm(pairingCodeTypeEnum, filterToMac)
                    sendWearCommMessage(MessagePaths.TO_SERVER_COMM_STARTED, "".toByteArray())
                }
            }
            MessagePaths.TO_SERVER_RESTART_PUMP_FINDER -> {
                Timber.i("restart-pump-finder")
                sendStopPumpFinderComm()
                pumpCommHandler = PumpCommHandler(serviceLooper!!, this)
                Prefs(applicationContext).setPumpFinderServiceEnabled(true)
                Timber.i("restart-pump-finder")
                triggerAppReload(applicationContext)
                //sendInitPumpComm()
            }
            MessagePaths.TO_SERVER_CHECK_PUMP_FINDER_FOUND_PUMPS -> {
                Timber.i("check-pump-finder-found-pumps")
                sendCheckPumpFinderFoundPumps()
            }
            MessagePaths.TO_SERVER_REQUEST_SERVICE_STATUS -> {
                Timber.i("request-service-status received, responding with current status")
                if (Prefs(applicationContext).pumpFinderServiceEnabled()) {
                    sendWearCommMessage(MessagePaths.TO_SERVER_PUMP_FINDER_STARTED, "".toByteArray())
                } else {
                    sendWearCommMessage(MessagePaths.TO_SERVER_COMM_STARTED, "".toByteArray())
                }
            }
            MessagePaths.TO_SERVER_REFRESH_HISTORY_LOG_SYNC -> {
                Timber.i("refresh-history-log-sync received")
                pumpCommHandler?.refreshHistoryLogSyncWorker(triggerImmediateSync = true)
            }
            MessagePaths.TO_SERVER_APPLY_RUNTIME_PREFS -> {
                // Soft-apply preference changes to the live pump session so the
                // caller does not have to trigger a process-killing app reload
                // (which leaves the BLE link in a "peer vanished" state and
                // breaks the next CONFIRM-mode JPAKE handshake — see post-pair
                // pairing-failure repro). pumpx2 only exposes one-way enables
                // for these statics, so we can move off→on at runtime; off is
                // still left to the legacy reload path.
                val prefs = Prefs(applicationContext)
                if (prefs.insulinDeliveryActions() && !PumpState.actionsAffectingInsulinDeliveryEnabled()) {
                    Timber.i("apply-runtime-prefs: enabling actionsAffectingInsulinDelivery")
                    PumpState.enableActionsAffectingInsulinDelivery()
                }
                if (FeatureFlags.ConnectionSharing && prefs.connectionSharingEnabled()) {
                    if (!PumpState.tconnectAppConnectionSharing) {
                        Timber.i("apply-runtime-prefs: enabling tconnectAppConnectionSharing")
                        PumpState.tconnectAppConnectionSharing = true
                    }
                    if (!PumpState.sendSharedConnectionResponseMessages) {
                        Timber.i("apply-runtime-prefs: enabling sendSharedConnectionResponseMessages")
                        PumpState.sendSharedConnectionResponseMessages = true
                    }
                }
                if (prefs.onlySnoopBluetoothEnabled() && !PumpState.onlySnoopBluetooth) {
                    Timber.i("apply-runtime-prefs: enabling onlySnoopBluetooth")
                    PumpState.onlySnoopBluetooth = true
                }
                // Rebuild the ongoing notification so toggled quick-action buttons
                // (bolus / temp-rate, issue #152) appear or disappear immediately.
                updateNotification()
            }
            MessagePaths.TO_SERVER_SERVICE_STATUS_ACKNOWLEDGED -> {
                Timber.i("service-status acknowledged, stopping periodic sender")
                serviceStatusAcknowledged = true
            }
            MessagePaths.TO_SERVER_STOP_COMM -> {
                Timber.w("stop-comm")
                sendStopPumpComm()
            }
            MessagePaths.TO_SERVER_IS_PUMP_CONNECTED -> {
                sendCheckPumpConnected()
            }
            MessagePaths.TO_PUMP_PAIR -> {
                sendPumpPairingMessage()
            }
            MessagePaths.TO_SERVER_BOLUS_REQUEST_WEAR -> {
                bolusManager.confirmBolusRequest(PumpMessageSerializer.fromBytes(data) as InitiateBolusRequest, BolusManager.BolusRequestSource.WEAR)
            }
            MessagePaths.TO_SERVER_BOLUS_REQUEST_PHONE -> {
                bolusManager.confirmBolusRequest(PumpMessageSerializer.fromBytes(data) as InitiateBolusRequest, BolusManager.BolusRequestSource.PHONE)
            }
            MessagePaths.TO_SERVER_BOLUS_CANCEL -> {
                Timber.i("bolus state cancelled")
                bolusManager.resetBolusPrefs()
            }
            MessagePaths.TO_SERVER_INITIATE_CONFIRMED_BOLUS -> {
                // removed: initialized check
                val secretKey = prefs(this)?.getString("initiateBolusSecret", "") ?: ""
                val confirmedBolus =
                    InitiateConfirmedBolusSerializer.fromBytes(secretKey, data)

                val messageOk = confirmedBolus.left
                val initiateMessage = confirmedBolus.right
                if (!messageOk) {
                    Timber.e("invalid message -- blocked signature $messageOk $initiateMessage")
                    sendWearCommMessage(MessagePaths.TO_CLIENT_BLOCKED_BOLUS_SIGNATURE,
                        "CommService".toByteArray()
                    )
                    NotificationCompat.Builder(this)
                        .setContentTitle("Bolus Blocked")
                        .setContentText("Bolus message was blocked due to an invalid signature.")
                        .build()
                    return
                }

                Timber.i("sending confirmed bolus request: $initiateMessage")
                sendPumpCommBolusMessage(data)
            }
            MessagePaths.TO_SERVER_WRITE_CHARACTERISTIC_FAILED_CALLBACK -> {
                Timber.i("writeCharacteristicFailedCallback from message")
                handleWriteCharacteristicFailedCallback(String(data))
            }
            MessagePaths.TO_PUMP_COMMAND -> {
                sendPumpCommMessage(data)
            }
            MessagePaths.TO_PUMP_COMMANDS -> {
                sendPumpCommMessages(data)
            }
            MessagePaths.TO_PUMP_DEBUG_COMMANDS -> {
                sendPumpCommDebugMessages(data)
            }
            MessagePaths.TO_PUMP_COMMANDS_BUST_CACHE -> {
                sendPumpCommMessagesBustCache(data)
            }
            MessagePaths.TO_PUMP_CACHED_COMMANDS -> {
                handleCachedCommandsRequest(data)
            }
            MessagePaths.TO_PUMP_DEBUG_MESSAGE_CACHE -> {
                handleDebugGetMessageCache()
            }
            MessagePaths.TO_PUMP_DEBUG_HISTORYLOG_CACHE -> {
                handleDebugGetHistoryLogCache()
            }
            MessagePaths.TO_PUMP_DEBUG_WRITE_BT_CHARACTERISTIC -> {
                sendDebugWriteBtCharacteristic(data)
            }
        }
    }

    // --- Preference accessors ---
    override fun prefAutoFetchHistoryLogs() = Prefs(applicationContext).autoFetchHistoryLogs()
    override fun prefConnectionSharingEnabled() = Prefs(applicationContext).connectionSharingEnabled()
    override fun prefOnlySnoopBluetoothEnabled() = Prefs(applicationContext).onlySnoopBluetoothEnabled()
    override fun prefInsulinDeliveryActions() = Prefs(applicationContext).insulinDeliveryActions()
    override fun prefQualifyingEventToastsEnabled() = Prefs(applicationContext).qualifyingEventToastsEnabled()
    override fun prefGlucoseUnit(): GlucoseUnit? = Prefs(applicationContext).glucoseUnit()
    override fun prefSetPumpModelName(name: String) { Prefs(applicationContext).setPumpModelName(name) }
    override fun prefSetCurrentPumpSid(sid: Int) { Prefs(applicationContext).setCurrentPumpSid(sid) }
    override fun prefPumpFinderPumpMac(): String? = Prefs(applicationContext).pumpFinderPumpMac()
    override fun prefUnbondOnNextCommInitMac(): String? = Prefs(applicationContext).unbondOnNextCommInitMac()
    override fun prefSetUnbondOnNextCommInitMac(mac: String?) { Prefs(applicationContext).setUnbondOnNextCommInitMac(mac) }

    // --- Sync/dispatch callbacks ---
    override fun onPumpConnectedSync(pumpSid: Int) {
        val ctx = applicationContext
        NightscoutSyncWorker.startIfEnabled(ctx, ctx.getSharedPreferences("controlx2", Context.MODE_PRIVATE), pumpSid)
        tandemSourceUpload?.let { TandemSourceUploadWorker.startIfEnabled(it, ctx) }
        com.harmonichq.android.ControlIqWatch.of(ctx).onConnected() // Harmonic (#219)
    }

    private val xdripMessageDispatcher by lazy { XdripMessageDispatcher(applicationContext) }

    override fun dispatchExternalMessage(message: com.jwoglom.pumpx2.pump.messages.Message) {
        xdripMessageDispatcher.onReceiveMessage(message)
    }

    // --- Debug API callbacks ---
    override fun onPumpMessageReceived(message: com.jwoglom.pumpx2.pump.messages.Message, source: SendType) {
        httpDebugApiService?.onPumpMessageReceived(message, source = source)
        // Harmonic (#86): every reply here is fresh from the pump, so its clock is measured on arrival.
        if (message is com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse && message.currentTime > 0) {
            com.harmonichq.data.HarmonicData.pumpClockRead(applicationContext, message.currentTime, java.time.Instant.now())
        }
        tandemSourceUpload?.onPumpMessage(message)
        HarmonicBolus.onPumpMessage(applicationContext, message) // Harmonic (#7)
        com.harmonichq.watch.HarmonicWatch.onPumpMessage(message) // Harmonic (#8)
        com.harmonichq.android.HarmonicSuggestions.onPumpMessage(message) // Harmonic (#53)
        com.harmonichq.android.ControlIqWatch.of(applicationContext).onPumpMessage(message) // Harmonic (#219)
        com.harmonichq.android.TuningRounds.of(applicationContext).onPumpMessage(message) // Harmonic (#220), after #219's
        com.harmonichq.android.CarbRiseTest.of(applicationContext).onPumpMessage(message) // Harmonic (#221), after both
        com.harmonichq.android.OvernightBasalRound.of(applicationContext).onPumpMessage(message) // Harmonic (#223), after the first two
        com.harmonichq.android.CarbRatioRound.of(applicationContext).onPumpMessage(message) // Harmonic (#224), after the first two
        com.harmonichq.android.OvernightCorrectionRound.of(applicationContext).onPumpMessage(message) // Harmonic (#225), after the first two and the night, which hears the pump's schedules and low alert for both
        com.harmonichq.glucose.Glucose.fromPump(applicationContext, com.harmonichq.android.PumpGlucose.readings(applicationContext, message), isReply = message is com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse) // Harmonic (#124, #408)
    }

    override fun isHarmonicReply(message: com.jwoglom.pumpx2.pump.messages.Message) = HarmonicBolus.isMarkedReply(message) // Harmonic (#7)

    override fun onPumpCriticalError(error: TandemError, source: SendType) {
        httpDebugApiService?.onPumpCriticalError(error, source = source)
        tandemSourceUpload?.onPumpError(error)
    }

    // --- Bolus response broadcasting ---
    override fun broadcastBolusInitiateResponse(responseBytes: ByteArray) {
        val intent = android.content.Intent(applicationContext, BolusNotificationBroadcastReceiver::class.java).apply {
            putExtra("action", "INITIATE_RESPONSE")
            putExtra("response", responseBytes)
        }
        applicationContext.sendBroadcast(intent)
    }

    override fun broadcastBolusStatusUpdate(statusBytes: ByteArray) {
        val intent = android.content.Intent(applicationContext, BolusNotificationBroadcastReceiver::class.java).apply {
            putExtra("action", "STATUS_UPDATE")
            putExtra("status", statusBytes)
        }
        applicationContext.sendBroadcast(intent)
    }

    // --- History log factories ---
    override fun createHistoryLogFetcher(
        pumpSid: Int,
        pumpSession: PumpSession,
        autoFetchEnabled: () -> Boolean,
    ): PumpHistoryLogFetcher {
        return HistoryLogFetcher(
            historyLogRepo = historyLogRepo,
            pumpSid = pumpSid,
            pumpSession = pumpSession,
            autoFetchEnabled = autoFetchEnabled,
            broadcastCallback = { item -> httpDebugApiService?.onHistoryLogInsertedCallback?.invoke(item); com.harmonichq.glucose.Glucose.fromPump(applicationContext, com.harmonichq.android.PumpGlucose.readings(applicationContext, item.parse())) }, // Harmonic (#124): the pump's history readings too
            forecastRecord = com.harmonichq.android.PumpForecastRecord(historyLogRepo, pumpSid, com.harmonichq.android.PumpForecastRecord.file(applicationContext)) { at -> com.harmonichq.android.AdvisorHistory.scheduledRate(applicationContext, at) }, // Harmonic (#175)
            controlIq = com.harmonichq.android.ControlIqWatch.of(applicationContext), // Harmonic (#219)
        )
    }

    override fun createHistoryLogSyncWorker(requestSync: () -> Unit): PumpHistoryLogSyncWorker {
        return HistoryLogSyncWorker(requestSync = requestSync)
    }

    override fun markConnectionTime() {
        currentPumpData.connectionTime = Instant.now()
    }

    override fun showToast(text: String, duration: Int) {
        Toast.makeText(this, text, duration).show()
    }

    override fun getWearPrefs(): SharedPreferences? {
        return getSharedPreferences("WearX2", MODE_PRIVATE)
    }

    private var started = false
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Timber.i("CommService onStartCommand $intent $flags $startId")

        if (started) {
            Timber.w("CommService onStartCommand when already running, ignoring")
            return START_STICKY
        }

        started = true

        updateNotification("Initializing...")

        Timber.i("CommService onStartCommand has pumpFinderCommHandler=${pumpFinderCommHandler} pumpCommHandler=${pumpCommHandler}")

        // For each start request, send a message to start a job and deliver the
        // start ID so we know which request we're stopping when we finish the job
        if (Prefs(applicationContext).pumpFinderServiceEnabled()) {
            Timber.i("Starting CommService in PumpFinder mode")
            sendInitPumpFinderComm()
        } else {
            val pairingCodeType = Prefs(applicationContext).pumpFinderPairingCodeType().orEmpty()
            val pairingCodeTypeEnum = if (!pairingCodeType.isEmpty())
                PairingCodeType.fromLabel(pairingCodeType)
            else
                PairingCodeType.SHORT_6CHAR
            val filterToMac = Prefs(applicationContext).pumpFinderPumpMac().orEmpty()
            Timber.i("Starting CommService in standard mode: filterToMac=$filterToMac pairingCodeType=$pairingCodeType")

            sendInitPumpComm(pairingCodeTypeEnum, filterToMac)
        }

        // If we get killed, after returning from here, restart
        return START_STICKY
    }

    private fun startForegroundWrapped(id: Int, notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(id, notification, FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(id, notification)
            }
            true
        } catch (e: SecurityException) {
            Timber.e(e, "Unable to start foreground service: missing connectedDevice permissions")
            Toast.makeText(
                this,
                "ControlX2 needs Bluetooth permissions before starting the background service",
                Toast.LENGTH_LONG
            ).show()
            stopSelf()
            false
        } catch (e: IllegalStateException) {
            // Harmonic: Android 12+ refuses a foreground start from the background
            // (ForegroundServiceStartNotAllowedException), as on a restart after a kill.
            Timber.e(e, "Unable to start foreground service from the background")
            stopSelf()
            false
        }
    }


    // Harmonic: what the standing notification last showed, so an update that changes nothing is not posted again.
    private var postedNotification: com.harmonichq.ui.notification.StatusKey? = null

    @Synchronized
    override fun updateNotification(statusText: String?) {
        if (statusText != null) {
            currentPumpData.statusText = statusText
        }
        if (notificationEnded) return // Harmonic (#309)
        // Harmonic (#137): the reading as Now shows it, On board and the chart.
        val glance = statusNotification.glance(currentPumpData.iobUnits, pumpConnected)
        if (glance.key == postedNotification) return
        val notification = statusNotification.build(glance, createNotification())
        if (startForegroundWrapped(1, notification)) {
            statusNotification.posted(notification) // Harmonic (#309)
            postedNotification = glance.key
            Timber.i("Standing notification posted")
        }
    }

    // Harmonic (#309): the pump's thread can still report after the service has ended, when a post would leave a summary alone.
    private var notificationEnded = false

    @Synchronized
    private fun endNotification() {
        notificationEnded = true
        statusNotification.ended()
    }

    // Harmonic (#137): from Android 12 the notification carries both themes' colours and Android
    // picks; before that they are picked when it is posted, so a theme change posts it again. The
    // collapsed card is sized for the phone's font size when it is posted, so a new size does too.
    private var postedFontScale = 1f

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val fontScaleChanged = postedFontScale != newConfig.fontScale
        postedFontScale = newConfig.fontScale
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || fontScaleChanged) repostNotification()
    }

    /** Posts the notification even if it shows what it last showed, as when notifications are allowed again or it was swiped away. */
    @Synchronized
    private fun repostNotification() {
        postedNotification = null
        updateNotification()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Timber.w("CommService onTaskRemoved")
        // Harmonic: keep running when the app is swiped away, as Tandem's app does.
    }

    private data class DisplayablePumpData(
        var statusText: String = "Initializing...",
        var connectionTime: Instant? = null,
        var lastMessageTime: Instant? = null,
        var batteryPercent: Int? = null,
        var iobUnits: Double? = null,
        var cartridgeRemainingUnits: Int? = null,
    )

    private val currentPumpData: DisplayablePumpData = DisplayablePumpData()

    private fun getCurrentPumpDataJson(): String {
        return """{"statusText":"${currentPumpData.statusText}","connectionTime":"${currentPumpData.connectionTime}","lastMessageTime":"${currentPumpData.lastMessageTime}","batteryPercent":${currentPumpData.batteryPercent},"iobUnits":${currentPumpData.iobUnits},"cartridgeRemainingUnits":${currentPumpData.cartridgeRemainingUnits}}"""
    }

    override fun updateNotificationWithPumpData(message: com.jwoglom.pumpx2.pump.messages.Message) {
        var changed = false
        when (message) {
            is CurrentBatteryAbstractResponse -> {
                changed = currentPumpData.batteryPercent != message.batteryPercent
                currentPumpData.batteryPercent = message.batteryPercent
            }
            is ControlIQIOBResponse -> {
                changed = currentPumpData.iobUnits != InsulinUnit.from1000To1(message.pumpDisplayedIOB)
                currentPumpData.iobUnits = InsulinUnit.from1000To1(message.pumpDisplayedIOB)
            }
            is InsulinStatusResponse -> {
                changed = currentPumpData.cartridgeRemainingUnits != message.currentInsulinAmount
                currentPumpData.cartridgeRemainingUnits = message.currentInsulinAmount
            }
        }

        if (changed) {
            currentPumpData.lastMessageTime = Instant.now()
            updateNotification()
        }
    }

    private fun sendInitPumpFinderComm() {
        pumpFinderCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.INIT_PUMP_FINDER_COMM.ordinal
            pumpFinderCommHandler?.sendMessage(msg)
        }
    }

    private fun sendStopPumpFinderComm() {
        pumpFinderCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.STOP_PUMP_FINDER_COMM.ordinal
            pumpFinderCommHandler?.sendMessage(msg)
        }
    }

    private fun sendCheckPumpFinderFoundPumps() {
        pumpFinderCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.CHECK_PUMP_FINDER_FOUND_PUMPS.ordinal
            pumpFinderCommHandler?.sendMessage(msg)
        }
    }

    private fun sendInitPumpComm(pairingCodeType: PairingCodeType, filterToBluetoothMac: String) {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.INIT_PUMP_COMM.ordinal
            if (filterToBluetoothMac.length > 0) {
                msg.obj = "${pairingCodeType.label} $filterToBluetoothMac"
            } else {
                msg.obj = "${pairingCodeType.label}"
            }
            pumpCommHandler?.sendMessage(msg)
        }
    }
    
    private fun sendCheckPumpConnected() {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.CHECK_PUMP_CONNECTED.ordinal
            pumpCommHandler?.sendMessage(msg)
        }
    }

    private fun sendPumpPairingMessage() {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.SEND_PUMP_PAIRING_MESSAGE.ordinal
            pumpCommHandler?.sendMessage(msg)
        }
    }
    private fun sendPumpCommMessage(pumpMsgBytes: ByteArray) {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.SEND_PUMP_COMMAND.ordinal
            msg.obj = pumpMsgBytes
            pumpCommHandler?.sendMessage(msg)
        }
    }
    override fun sendPumpCommMessages(pumpMsgBytes: ByteArray) {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.SEND_PUMP_COMMANDS_BULK.ordinal
            msg.obj = pumpMsgBytes
            pumpCommHandler?.sendMessage(msg)
        }
    }
    private fun sendPumpCommDebugMessages(pumpMsgBytes: ByteArray) {
        try {
            val messages = PumpMessageSerializer.fromBulkBytes(pumpMsgBytes)
            synchronized(pumpCommState.debugPromptResponseCounts) {
                messages.forEach {
                    val key = Pair(it.characteristic, it.responseOpCode)
                    pumpCommState.debugPromptResponseCounts[key] = (pumpCommState.debugPromptResponseCounts[key] ?: 0) + 1
                }
            }
            Timber.i("Registered ${messages.size} debug-prompt request(s) for stream tagging")
        } catch (e: Exception) {
            Timber.w(e, "Failed to register debug-prompt requests")
        }
        sendPumpCommMessages(pumpMsgBytes)
    }
    private fun sendPumpCommMessagesBustCache(pumpMsgBytes: ByteArray) {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.SEND_PUMP_COMMANDS_BUST_CACHE_BULK.ordinal
            msg.obj = pumpMsgBytes
            pumpCommHandler?.sendMessage(msg)
        }
    }
    private fun handleCachedCommandsRequest(rawBytes: ByteArray) {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.CACHED_PUMP_COMMANDS_BULK.ordinal
            msg.obj = rawBytes
            pumpCommHandler?.sendMessage(msg)
        }
    }

    private fun consumeDebugPromptResponse(characteristic: Characteristic, opCode: Byte): Boolean {
        return pumpCommState.consumeDebugPromptResponse(characteristic, opCode)
    }
    private fun sendPumpCommBolusMessage(initiateConfirmedBolusBytes: ByteArray) {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.SEND_PUMP_COMMAND_BOLUS.ordinal
            msg.obj = initiateConfirmedBolusBytes
            pumpCommHandler?.sendMessage(msg)
        }
    }

    private val handleWriteCharacteristicFailedCallback: (String) -> Unit = { uuid ->
        Timber.i("handleWriteCharacteristicFailedCallback($uuid)")
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.WRITE_CHARACTERISTIC_FAILED_CALLBACK.ordinal
            msg.obj = uuid
            pumpCommHandler?.sendMessage(msg)
        }
    }

    private fun handleDebugGetMessageCache() {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.DEBUG_GET_MESSAGE_CACHE.ordinal
            pumpCommHandler?.sendMessage(msg)
        }
    }

    private fun handleDebugGetHistoryLogCache() {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.DEBUG_GET_HISTORYLOG_CACHE.ordinal
            pumpCommHandler?.sendMessage(msg)
        }
    }

    private fun sendDebugWriteBtCharacteristic(jsonBlobBytes: ByteArray) {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.DEBUG_WRITE_BT_CHARACTERISTIC.ordinal
            msg.obj = jsonBlobBytes
            pumpCommHandler?.sendMessage(msg)
        }
    }

    private fun sendStopPumpComm() {
        pumpCommHandler?.obtainMessage()?.also { msg ->
            msg.what = CommServiceCodes.STOP_PUMP_COMM.ordinal
            pumpCommHandler?.sendMessage(msg)
        }
    }


    companion object {
        fun cancelAutoApproveStatic(context: Context?) {
            BolusManager.cancelAutoApproveStatic(context)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterAppReloadShutdownHook(appReloadShutdownHook)
        serviceStatusHandler?.removeCallbacks(serviceStatusTask)
        stopStatusReposts()
        stopScreenOn()
        stopDismissedReposts()
        endNotification() // Harmonic (#309)
        pumpCommHandler?.stopHistoryLogSyncWorker()
        pumpCommHandler?.apply { post { stopReconnecting() } }
        scope.cancel()
        messageBus.close()
        httpDebugApiService?.stop()
        TandemSourceUploadWorker.stopIfRunning()
        TandemSourceUploadRuntime.current = null
        tandemSourceUpload?.close()
        com.harmonichq.watch.HarmonicWatch.stop() // Harmonic (#8)
        com.harmonichq.android.HarmonicSuggestions.stop() // Harmonic (#53)
        com.harmonichq.data.HarmonicData.stop() // Harmonic (#11)
        ControlX2PumpLink.detach() // Harmonic (#7)
        com.harmonichq.glucose.Glucose.usePump(this, null) // Harmonic (#124)
        Toast.makeText(this, "ControlX2 service destroyed", Toast.LENGTH_SHORT).show()
    }

    // Harmonic (#71, #137): the standing notification, on Harmonic's silent channel.
    private val statusNotification by lazy { com.harmonichq.android.StatusNotification(this) }
    private var stopStatusReposts: () -> Unit = {}
    private var stopScreenOn: () -> Unit = {}
    private var stopDismissedReposts: () -> Unit = {}

    /** Opens the app from the standing notification. */
    private fun createNotification(): PendingIntent {
        val pendingIntent: PendingIntent =
            Intent(this, MainActivity::class.java).let { notificationIntent ->
                PendingIntent.getActivity(this, 0, notificationIntent,
                    PendingIntent.FLAG_IMMUTABLE)
            }
        return pendingIntent
    }

    private fun prefs(context: Context): SharedPreferences? {
        return context.getSharedPreferences("WearX2", MODE_PRIVATE)
    }

}
