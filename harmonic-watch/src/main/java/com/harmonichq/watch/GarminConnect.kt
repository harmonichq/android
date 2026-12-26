package com.harmonichq.watch

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.garmin.android.connectiq.ConnectIQ
import com.garmin.android.connectiq.IQApp
import com.garmin.android.connectiq.IQDevice
import timber.log.Timber

/**
 * Garmin Connect on the phone, as the watch link reaches Harmonic on the watch
 * through it: the watch app, and the activity data field, which reads the same
 * state. In the app it is Garmin's Connect IQ companion SDK ([SdkGarminConnect]);
 * in the tests a fake.
 */
interface GarminConnect {
    /** Connects to Garmin Connect. Later, [ready] runs once it answers, or [gone] when it cannot or stops. */
    fun start(ready: () -> Unit, gone: (String) -> Unit)

    /** Disconnects; safe to call when not connected. */
    fun stop()

    /** Listens to the watch app and the data field on every watch Garmin Connect knows now; [heard] gets each batch of messages. How many watches. */
    fun listen(heard: (List<Any?>) -> Unit): Int

    /**
     * Sends [message] to the watch app and the data field on every connected watch. True when Garmin Connect took it;
     * [status] then runs for each watch, with whether it reached the watch app, or never: a later message to the same
     * watch takes the place of one still waiting, and a watch that disconnects drops it. False with no watch connected.
     * The field is sent it as it is: it is running only during an activity, and asks
     * again for the state every 5 minutes.
     */
    fun send(message: Map<String, Any>, status: (delivered: Boolean) -> Unit): Boolean

    /** Asks every connected watch to open the watch app: Garmin shows a prompt there. [running] runs instead if it is open already. */
    fun open(running: () -> Unit)
}

/**
 * Garmin's Connect IQ companion SDK. The app uses its wireless mode, through
 * Garmin Connect. Its tethered mode talks to the Connect IQ simulator over adb
 * instead (port 7381): [toSimulator]. Only the debug build's watch simulator link uses it.
 * The SDK is one per process: asking for the other mode shuts the first one
 * down. It must be started on the main thread, so [start] and [stop] run there.
 */
class SdkGarminConnect(private val context: Context, toSimulator: Boolean = false) : GarminConnect {
    private val app = IQApp(WatchLink.APP_ID)
    // The simulator link carries the watch app only.
    private val field = if (toSimulator) null else IQApp(WatchLink.FIELD_APP_ID)
    // The tethered SDK labels every message from the simulator with an empty app id
    // ("Simulator App"), and hands a message only to the listener for its app id.
    private val heardFrom = if (toSimulator) IQApp("") else app
    private val ciq: ConnectIQ = ConnectIQ.getInstance(
        context,
        if (toSimulator) ConnectIQ.IQConnectType.TETHERED else ConnectIQ.IQConnectType.WIRELESS,
    )
    private val main = Handler(Looper.getMainLooper())

    override fun start(ready: () -> Unit, gone: (String) -> Unit) {
        main.post {
            try {
                ciq.initialize(context, false, object : ConnectIQ.ConnectIQListener {
                    override fun onSdkReady() = ready()
                    override fun onInitializeError(status: ConnectIQ.IQSdkErrorStatus?) = gone("not available: $status")
                    override fun onSdkShutDown() = gone("shut down")
                })
            } catch (e: Exception) {
                gone("could not start: $e")
            }
        }
    }

    override fun stop() {
        main.post { runCatching { ciq.shutdown(context) } }
    }

    override fun listen(heard: (List<Any?>) -> Unit): Int {
        val devices = ciq.knownDevices.orEmpty()
        for (device in devices) {
            for (from in listOfNotNull(heardFrom, field)) {
                ciq.registerForAppEvents(device, from) { _, _, messages, status ->
                    if (status == ConnectIQ.IQMessageStatus.SUCCESS) heard(messages.orEmpty())
                }
            }
        }
        return devices.size
    }

    override fun send(message: Map<String, Any>, status: (delivered: Boolean) -> Unit): Boolean {
        val connected = connected()
        if (connected.isEmpty()) {
            Timber.w("GarminConnect: ${message["type"]} ${message["id"] ?: ""} not sent: no watch connected")
            return false
        }
        for (device in connected) {
            ciq.sendMessage(device, app, message) { _, _, answer ->
                if (answer == ConnectIQ.IQMessageStatus.SUCCESS) {
                    Timber.i("GarminConnect: ${message["type"]} ${message["id"] ?: ""} delivered")
                } else {
                    Timber.w("GarminConnect: ${message["type"]} ${message["id"] ?: ""} not delivered: $answer")
                }
                status(answer == ConnectIQ.IQMessageStatus.SUCCESS)
            }
            field?.let { ciq.sendMessage(device, it, message) { _, _, _ -> } }
        }
        return true
    }

    override fun open(running: () -> Unit) {
        val connected = connected()
        if (connected.isEmpty()) Timber.w("GarminConnect: watch app not opened: no watch connected")
        for (device in connected) {
            ciq.openApplication(device, app) { _, _, status ->
                Timber.i("GarminConnect: open the watch app: $status")
                if (status == ConnectIQ.IQOpenApplicationStatus.APP_IS_ALREADY_RUNNING) running()
            }
        }
    }

    private fun connected() = ciq.knownDevices.orEmpty().filter { ciq.getDeviceStatus(it) == IQDevice.IQDeviceStatus.CONNECTED }
}
