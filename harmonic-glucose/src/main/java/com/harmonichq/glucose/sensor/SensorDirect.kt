package com.harmonichq.glucose.sensor

import android.os.PowerManager
import android.os.SystemClock
import com.harmonichq.g7.G7Characteristic
import com.harmonichq.g7.G7Failure
import com.harmonichq.g7.G7Keys
import com.harmonichq.g7.G7Output
import com.harmonichq.g7.G7Session
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import timber.log.Timber

/** The phone's own link to a G7, as the Glucose page's Sensor row reads it. */
enum class SensorState {
    /** This build was made without the G7 keys: the phone never scans or connects. */
    NO_KEYS,

    /** No sensor is paired. */
    OFF,
    PAIRED,

    /** A sensor is paired and Bluetooth is off. */
    BLUETOOTH_OFF,

    /** A sensor is paired and Harmonic lacks Android's Bluetooth permission. */
    NO_PERMISSION,
}

/** How far a running pairing has got. */
enum class PairingStage { LOOKING, WAITING_FOR_APPROVAL, CHECKING_CODE }

/** How a pairing ended. */
enum class PairResult {
    PAIRED,

    /** The search ended, a sensor was found, and none accepted the code. */
    WRONG_CODE,
    NOT_FOUND,

    /** The pairing could not be completed for a reason other than the code or no sensor found. */
    COULD_NOT_PAIR,

    /** Pairing starts again by itself with the same code once Bluetooth is on. */
    BLUETOOTH_OFF,

    /** Pairing starts again with the same code at the [SensorDirect.recheckPermission] that finds permission granted. */
    NO_PERMISSION,
}

/** A pairing: running, with its [stage], or ended, with its [result]; exactly one of the two is set. */
data class Pairing(val startedAtMs: Long, val stage: PairingStage?, val result: PairResult?)

/**
 * Pairs a G7 from the phone: finds a new sensor by its applicator code, gets Android's pairing
 * approval, signs on with the build's keys, and keeps that sensor as the paired one. The earlier
 * sensor stays paired until the new one is; a failed or stopped pairing changes nothing. Every
 * call returns at once; the work runs on the radio's thread. See docs/g7-direct.md, "Pairing on
 * the phone".
 */
class SensorDirect internal constructor(
    private val keys: G7Keys?,
    private val store: SensorStore,
    private val radio: SensorRadio,
    private val wakeLock: PowerManager.WakeLock,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var paired: PairedSensor? = store.load()

    private val _state = MutableStateFlow(stateNow())
    val state: StateFlow<SensorState> = _state

    private val _pairing = MutableStateFlow<Pairing?>(null)

    /** The running or last pairing; null when none has run, and after [stopPairing]. */
    val pairing: StateFlow<Pairing?> = _pairing

    private val handler = radio.handler

    /** The code of the running pairing, or of one held for Bluetooth off or no permission. */
    private var code: String? = null
    private var held: PairResult? = null
    private var running = false
    private var startedAtMs = 0L
    private var pastDeadline = false
    private val refused = HashSet<String>()

    private var scanning = false
    private var scanPending = false
    private var lastScanStart: Long? = null
    private var lastScanFailed = false

    /** The one open link, or null. */
    private var connection: Connection? = null

    init {
        wakeLock.setReferenceCounted(false)
        radio.watchAdapter { on -> adapterChanged(on) }
    }

    /**
     * Pairs the sensor whose applicator code is [code], four digits. A running pairing is stopped
     * first. In a build without the G7 keys it does nothing.
     */
    fun pair(code: String) {
        require(code.length == 4 && code.all { it in '0'..'9' }) { "The pairing code must be four digits" }
        if (keys == null) return
        handler.post {
            closeLink()
            if (running) end(null)
            start(code)
        }
    }

    /** Stops a running pairing, or drops one held for Bluetooth off or permission; the paired sensor stays. */
    fun stopPairing() {
        handler.post {
            closeLink()
            end(null)
        }
    }

    /** Drops the paired sensor and its bond. A running pairing goes on. */
    fun forgetSensor() {
        handler.post {
            if (connection?.inWindow == true) closeLink()
            paired?.let { sensor ->
                // A build without the keys makes no radio call at all.
                if (keys != null && radio.allowed) radio.removeBond(sensor.address)
                store.clear()
                paired = null
                Timber.i("G7: sensor forgotten")
            }
            updateState()
        }
    }

    /** Works out [state] again, and starts a pairing held for permission once it is granted. Call it when the Pair sensor page resumes. */
    fun recheckPermission() {
        handler.post {
            updateState()
            val code = code
            if (held == PairResult.NO_PERMISSION && code != null && radio.allowed) start(code)
        }
    }

    private fun stateNow() = when {
        keys == null -> SensorState.NO_KEYS
        paired == null -> SensorState.OFF
        !radio.allowed -> SensorState.NO_PERMISSION
        !radio.enabled -> SensorState.BLUETOOTH_OFF
        else -> SensorState.PAIRED
    }

    private fun updateState() {
        _state.value = stateNow()
    }

    private fun stage(stage: PairingStage) {
        _pairing.value = Pairing(startedAtMs, stage, null)
        Timber.i("G7 pairing: %s", stage)
    }

    private fun start(code: String) {
        this.code = code
        held = null
        startedAtMs = clock()
        pastDeadline = false
        refused.clear()
        lastScanFailed = false
        when {
            !radio.allowed -> end(PairResult.NO_PERMISSION)
            !radio.enabled -> end(PairResult.BLUETOOTH_OFF)
            else -> {
                running = true
                stage(PairingStage.LOOKING)
                wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
                handler.postDelayed(deadline, PAIR_SEARCH_MS)
                scan()
                updateState()
            }
        }
    }

    /**
     * Ends the pairing with [result], or with none for [stopPairing]: the scan stopped, timers
     * cancelled, and the link closed and the wake lock released, except PAIRED's while its reading
     * window is open.
     */
    private fun end(result: PairResult?) {
        stopScanning()
        handler.removeCallbacks(deadline)
        handler.removeCallbacks(connectWait)
        handler.removeCallbacks(signOnWait)
        handler.removeCallbacks(bondWait)
        if (result != PairResult.PAIRED) closeLink()
        if (connection == null) releaseWakeLock()
        running = false
        held = result.takeIf { it == PairResult.BLUETOOTH_OFF || it == PairResult.NO_PERMISSION }
        if (held == null) code = null
        _pairing.value = result?.let { Pairing(startedAtMs, null, it) }
        if (result != null) Timber.i("G7 pairing ended: %s, %d sensor(s) refused the code", result, refused.size)
        updateState()
    }

    private fun releaseWakeLock() {
        if (wakeLock.isHeld) wakeLock.release()
    }

    // Starts a scan no sooner than SCAN_GAP_MS after the last, so the app's own starts leave room
    // under Android's five in 30 s for the pump's.
    private fun scan() {
        if (scanning || scanPending) return
        val wait = lastScanStart?.let { it + SCAN_GAP_MS - SystemClock.uptimeMillis() } ?: 0L
        if (wait > 0) {
            scanPending = true
            handler.postDelayed(startScan, wait)
        } else {
            startScanNow()
        }
    }

    private val startScan = Runnable {
        scanPending = false
        startScanNow()
    }

    private fun startScanNow() {
        lastScanStart = SystemClock.uptimeMillis()
        lastScanFailed = false
        scanning = true
        radio.scanForG7(::found, ::scanFailed)
    }

    private fun scanFailed() {
        if (!scanning) return
        scanning = false
        lastScanFailed = true
        Timber.w("G7 pairing: a scan could not start")
        scanPending = true
        handler.postDelayed(startScan, SCAN_RETRY_MS)
    }

    private fun stopScanning() {
        if (scanning) radio.stopScan()
        scanning = false
        scanPending = false
        handler.removeCallbacks(startScan)
    }

    // xDrip's match for a G7 with no saved address (Ob1G5CollectionService 1314–1320).
    private fun found(address: String, name: String?) {
        if (!running || connection != null || _pairing.value?.stage != PairingStage.LOOKING) return
        if (name != null && NAME_PREFIXES.none { name.startsWith(it) }) return
        if (address in refused) return
        stopScanning()
        Timber.i("G7 pairing: a sensor found, connecting")
        val connection = Connection(address)
        this.connection = connection
        connection.link = radio.connect(address, connection)
        handler.postDelayed(connectWait, CONNECT_WAIT_MS)
    }

    /** After a link closed before sign-on: scan again, or end the search once it is past the deadline. */
    private fun lookAgain() {
        if (pastDeadline) endSearch() else scan()
    }

    private fun endSearch() = end(
        when {
            refused.isNotEmpty() -> PairResult.WRONG_CODE
            lastScanFailed -> PairResult.COULD_NOT_PAIR
            else -> PairResult.NOT_FOUND
        }
    )

    private val deadline = Runnable {
        pastDeadline = true
        // A pairing waiting for Android's approval runs to its own end: the bond, or the bond timer.
        if (_pairing.value?.stage != PairingStage.WAITING_FOR_APPROVAL) endSearch()
    }

    private val connectWait = Runnable {
        Timber.i("G7 pairing: the sensor did not get ready in time")
        closeLink()
        lookAgain()
    }

    private val signOnWait = Runnable {
        Timber.i("G7 pairing: the sign-on stalled")
        end(PairResult.COULD_NOT_PAIR)
    }

    private val bondWait = Runnable {
        Timber.i("G7 pairing: Android's pairing was not approved in time")
        end(PairResult.COULD_NOT_PAIR)
    }

    private val readingWait = Runnable {
        Timber.i("G7 pairing: no reading after sign-on")
        closeLink()
    }

    /** Closes the open link, if any, as SensorDirect's own close: its later report of the close is ignored. */
    private fun closeLink() {
        val connection = connection ?: return
        this.connection = null
        connection.link?.disconnect()
        handler.removeCallbacks(connectWait)
        handler.removeCallbacks(signOnWait)
        handler.removeCallbacks(bondWait)
        if (connection.inWindow) endWindow()
    }

    private fun endWindow() {
        handler.removeCallbacks(readingWait)
        releaseWakeLock()
    }

    private fun adapterChanged(on: Boolean) {
        if (!on) {
            if (connection?.inWindow == true) closeLink()
            if (running) end(PairResult.BLUETOOTH_OFF)
        } else {
            val code = code
            if (held == PairResult.BLUETOOTH_OFF && code != null) start(code)
        }
        updateState()
    }

    /** One link to one sensor, and the sign-on on it. Reports from a link that is no longer the open one are ignored. */
    private inner class Connection(val address: String) : SensorRadio.Listener {
        var link: SensorLink? = null
        var session: G7Session? = null
        var sharedKey: ByteArray? = null

        /** Signed on and paired: the link stays open for the sensor's reading. */
        var inWindow = false

        private val current get() = connection === this

        override fun ready() {
            if (!current) return
            handler.removeCallbacks(connectWait)
            stage(PairingStage.CHECKING_CODE)
            // Always a first sign-on, so the code is checked even when re-pairing the paired sensor.
            val session = G7Session(code!!, keys, null)
            this.session = session
            handler.postDelayed(signOnWait, SIGN_ON_WAIT_MS)
            carry(session.connected())
        }

        override fun received(characteristic: G7Characteristic, bytes: ByteArray) {
            if (current) session?.let { carry(it.received(characteristic, bytes)) }
        }

        override fun bonded() {
            if (current) session?.let { carry(it.bonded()) }
        }

        override fun bondFailed() {
            if (!current) return
            Timber.i("G7 pairing: Android's pairing failed or was declined")
            end(PairResult.COULD_NOT_PAIR)
        }

        override fun disconnected() {
            if (!current) return
            connection = null
            handler.removeCallbacks(connectWait)
            handler.removeCallbacks(signOnWait)
            handler.removeCallbacks(bondWait)
            if (inWindow) {
                endWindow()
                return
            }
            Timber.i("G7 pairing: the sensor dropped the link")
            stage(PairingStage.LOOKING)
            lookAgain()
        }

        /** Carries out the session's [outputs] in order, all of them, then acts on what they held. */
        private fun carry(outputs: List<G7Output>) {
            var signedOn = false
            var failure: G7Failure? = null
            var reading: G7Output.Reading? = null
            for (output in outputs) when (output) {
                is G7Output.Write -> link?.write(output.characteristic, output.bytes, output.withResponse)
                G7Output.CreateBond -> {
                    handler.removeCallbacks(signOnWait)
                    stage(PairingStage.WAITING_FOR_APPROVAL)
                    link?.createBond()
                    handler.postDelayed(bondWait, BOND_WAIT_MS)
                }
                // A failed pairing never touches the earlier sensor's bond.
                G7Output.RemoveBond -> if (address != paired?.address) radio.removeBond(address)
                is G7Output.SaveSharedKey -> sharedKey = output.key
                G7Output.ForgetSharedKey -> sharedKey = null
                G7Output.SignedOn -> {
                    handler.removeCallbacks(signOnWait)
                    handler.removeCallbacks(bondWait)
                    // Before the reading request that follows in this list: the link runs calls in order.
                    link?.turnOn(G7Characteristic.Control)
                    signedOn = true
                }
                G7Output.Disconnect -> if (current) closeLink()
                is G7Output.Reading -> reading = output
                is G7Output.Backfill -> Unit
                is G7Output.Failed -> failure = output.reason
            }
            when {
                failure == G7Failure.CodeRefused -> {
                    Timber.i("G7 pairing: a sensor refused the code")
                    refused += address
                    if (current) closeLink()
                    stage(PairingStage.LOOKING)
                    lookAgain()
                }
                failure != null -> {
                    Timber.i("G7 pairing: sign-on failed, %s", failure)
                    end(PairResult.COULD_NOT_PAIR)
                }
                signedOn -> keep()
            }
            reading?.let { if (inWindow) took(it) }
        }

        /** Signed on by this pairing's own first sign-on: the one way a sensor becomes the paired one. */
        private fun keep() {
            val key = sharedKey
            if (key == null) {
                Timber.i("G7 pairing: signed on without a shared key")
                end(PairResult.COULD_NOT_PAIR)
                return
            }
            val sensor = PairedSensor(address, code!!, key, null)
            try {
                store.save(sensor)
            } catch (e: Exception) {
                Timber.e("G7 pairing: the sensor could not be saved (%s)", e.javaClass.simpleName)
                end(PairResult.COULD_NOT_PAIR)
                return
            }
            val earlier = paired
            paired = sensor
            if (earlier != null && earlier.address != address) radio.removeBond(earlier.address)
            inWindow = true
            handler.postDelayed(readingWait, READING_WAIT_MS)
            end(PairResult.PAIRED)
        }

        /** The reading the sign-on asked for: only its time is kept here; the link is then hung up. */
        private fun took(output: G7Output.Reading) {
            // In the window the paired sensor is this one: pair() and forgetSensor() close the window before changing it.
            val updated = paired!!.copy(lastReadingAtMs = clock() - output.reading.ageSeconds * 1000L)
            try {
                store.save(updated)
                paired = updated
            } catch (e: Exception) {
                Timber.e("G7: the reading's time could not be saved (%s)", e.javaClass.simpleName)
            }
            session?.let { carry(it.finish()) }
        }
    }

    internal companion object {
        /** About two of the sensor's five-minute wakes. */
        const val PAIR_SEARCH_MS = 11 * 60_000L
        const val SCAN_GAP_MS = 10_000L
        const val SCAN_RETRY_MS = 30_000L
        const val CONNECT_WAIT_MS = 30_000L

        /** xDrip's timeout on the same channels (Ob1G5StateMachine 293–298). */
        const val SIGN_ON_WAIT_MS = 15_000L
        const val BOND_WAIT_MS = 60_000L
        const val READING_WAIT_MS = 10_000L
        const val WAKE_LOCK_TIMEOUT_MS = PAIR_SEARCH_MS + BOND_WAIT_MS + READING_WAIT_MS + 60_000L

        private val NAME_PREFIXES = listOf("DXCM", "DX02", "DX01", "DX04")
    }
}
