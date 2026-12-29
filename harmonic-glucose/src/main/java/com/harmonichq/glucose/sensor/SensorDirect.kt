package com.harmonichq.glucose.sensor

import android.os.PowerManager
import android.os.SystemClock
import com.harmonichq.g7.G7BackfillReading
import com.harmonichq.g7.G7Characteristic
import com.harmonichq.g7.G7Failure
import com.harmonichq.g7.G7Keys
import com.harmonichq.g7.G7Messages
import com.harmonichq.g7.G7Output
import com.harmonichq.g7.G7Reading
import com.harmonichq.g7.G7SensorState
import com.harmonichq.g7.G7Session
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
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

    /** The paired sensor's last reading said it is warming up. */
    WARMING_UP,

    /** The paired sensor's last reading said its session has stopped, failed or expired. */
    ENDED,

    /** The last fetch's search ended without finding the paired sensor. */
    NOT_FOUND,

    /**
     * The last fetch reached the paired sensor and could not sign on to it or got no reading, or its
     * saved key is gone: pairing it again is the way back.
     */
    COULD_NOT_CONNECT,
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
 * sensor stays paired until the new one is; a failed or stopped pairing never changes its record, and
 * removes its bond only when the sensor reports a bond this app did not make. Reads the
 * paired sensor when asked ([fetch]), never on a timer of its own. Every call returns at once; the
 * work runs on the radio's thread. See docs/g7-direct.md, "Pairing on the phone" and "Reading the
 * paired sensor".
 */
class SensorDirect internal constructor(
    private val keys: G7Keys?,
    private val store: SensorStore,
    private val radio: SensorRadio,
    private val wakeLock: PowerManager.WakeLock,
    /** Wakes the phone at the end of a fetch's wait, so that it sleeps meanwhile. */
    private val alarm: SensorAlarm,
    /** Keeps readings from the sensor in the phone's store. */
    private val keep: (List<GlucoseReading>) -> Unit,
    /** The stored readings of every source from a time on, oldest first. */
    private val readingsSince: (Long) -> List<GlucoseReading>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var paired: PairedSensor? = store.load()
        set(value) {
            field = value
            _lastReadingAtMs.value = value?.lastReadingAtMs
        }

    private val _lastReadingAtMs = MutableStateFlow(paired?.lastReadingAtMs)

    /**
     * When the paired sensor's last reading was taken, by the phone's clock (its arrival less its age):
     * a fetch's or the pairing's, kept in the store or not, never a backfill record's. Null with no
     * sensor paired and while the paired sensor has given no reading.
     */
    val lastReadingAtMs: StateFlow<Long?> = _lastReadingAtMs

    /** The running fetch, or null. */
    private var fetch: Fetch? = null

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

    /** Sensors whose bond this pairing removed because it was not this app's: at most once each. */
    private val unbonded = HashSet<String>()

    /** Sensors this pairing asked Android to bond: a later sign-on resting on that bond is this app's. */
    private val bondsAsked = HashSet<String>()

    private var scanning = false
    private var scanPending = false

    /** On the elapsed-time clock, which runs while the phone sleeps between a fetch's windows. */
    private var lastScanStart: Long? = null
    private var lastScanFailed = false

    /** The one open link, or null: a pairing's, or a fetch's ([reader]); never both, as a fetch waits for no pairing and a pairing ends a fetch. */
    private var connection: Connection? = null
    private var reader: Reader? = null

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

    /** Drops the paired sensor and its bond, ending a running fetch. A running pairing goes on. */
    fun forgetSensor() {
        handler.post {
            endFetch(record = false)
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

    /**
     * Reads the paired sensor once: finds it, takes its current reading and any missing from the last
     * 24 hours, keeps them as the sensor's, and hangs up. A running fetch is joined; while a pairing
     * runs, or its reading window is open, it does nothing. [state] reads PAIRED while it runs and its
     * outcome after. [taken] runs on the radio's thread once the read holds its own wake lock, or needs
     * none: the caller keeps the phone awake until then.
     */
    fun fetch(taken: () -> Unit = {}) {
        handler.post {
            startFetch()
            taken()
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
        fetch != null -> SensorState.PAIRED
        else -> paired?.condition ?: SensorState.PAIRED
    }

    private fun updateState() {
        _state.value = stateNow()
    }

    private fun stage(stage: PairingStage) {
        _pairing.value = Pairing(startedAtMs, stage, null)
        Timber.i("G7 pairing: %s", stage)
    }

    private fun start(code: String) {
        // At most one scan and one link: a pairing ends a running fetch.
        endFetch(record = false)
        this.code = code
        held = null
        startedAtMs = clock()
        pastDeadline = false
        refused.clear()
        unbonded.clear()
        bondsAsked.clear()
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
        // While a fetch runs no pairing does, and the scan and the wake lock are the fetch's.
        if (fetch == null) stopScanning()
        handler.removeCallbacks(deadline)
        handler.removeCallbacks(connectWait)
        handler.removeCallbacks(signOnWait)
        handler.removeCallbacks(bondWait)
        if (result != PairResult.PAIRED) closeLink()
        if (connection == null && fetch == null) releaseWakeLock()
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
        val wait = lastScanStart?.let { it + SCAN_GAP_MS - SystemClock.elapsedRealtime() } ?: 0L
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
        lastScanStart = SystemClock.elapsedRealtime()
        lastScanFailed = false
        scanning = true
        if (fetch != null) radio.scanFor(paired!!.address, ::foundPaired, ::scanFailed) else radio.scanForG7(::found, ::scanFailed)
    }

    private fun scanFailed() {
        if (!scanning) return
        scanning = false
        lastScanFailed = true
        Timber.w("G7: a scan could not start")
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
        readOnceAfterPairing()
    }

    /**
     * The pairing's reading window closed with no reading, by its wait or the sensor's drop (a reading
     * hangs up and closes the window first; pair(), stopPairing(), forgetSensor() and Bluetooth off close
     * it without coming here): the sensor is read once, as a [fetch] call now would.
     */
    private fun readOnceAfterPairing() {
        Timber.i("G7 pairing: no reading in the window, reading the sensor once")
        fetch()
    }

    /** The session's [outputs] up to its sign-on, and the writes after it, which wait for [requestAfterSignOn]. */
    private fun splitAtSignOn(outputs: List<G7Output>): Pair<List<G7Output>, List<G7Output.Write>> {
        val at = outputs.indexOf(G7Output.SignedOn)
        if (at < 0) return outputs to emptyList()
        return outputs.filterIndexed { i, o -> i <= at || o !is G7Output.Write } to
            outputs.drop(at + 1).filterIsInstance<G7Output.Write>()
    }

    /**
     * xDrip's data step comes DATA_STEP_DELAY_MS after the auth status: Control on, then the reading
     * request. Skipped if the link is no longer the open one by then.
     */
    private fun requestAfterSignOn(stillOpen: () -> Boolean, link: SensorLink?, writes: List<G7Output.Write>, readyAtMs: Long) {
        handler.postDelayed({
            if (!stillOpen()) return@postDelayed
            link?.turnOn(G7Characteristic.Control)
            for (w in writes) {
                link?.write(w.characteristic, w.bytes, w.withResponse)
                if (w.characteristic == G7Characteristic.Control && w.bytes.contentEquals(G7Messages.glucoseRequest())) {
                    Timber.i("G7 sign-on: reading request written %d ms after the link was ready", SystemClock.uptimeMillis() - readyAtMs)
                }
            }
        }, DATA_STEP_DELAY_MS)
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
            endFetch(record = false)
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

        private var readyAtMs = 0L

        private val current get() = connection === this

        override fun ready() {
            if (!current) return
            handler.removeCallbacks(connectWait)
            stage(PairingStage.CHECKING_CODE)
            readyAtMs = SystemClock.uptimeMillis()
            // Always a first sign-on, so the code is checked even when re-pairing the paired sensor.
            Timber.i("G7 sign-on: with no saved key")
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

        override fun bondLost() = Unit

        override fun disconnected() {
            if (!current) return
            connection = null
            handler.removeCallbacks(connectWait)
            handler.removeCallbacks(signOnWait)
            handler.removeCallbacks(bondWait)
            if (inWindow) {
                endWindow()
                readOnceAfterPairing()
                return
            }
            Timber.i("G7 pairing: the sensor dropped the link")
            stage(PairingStage.LOOKING)
            lookAgain()
        }

        /** Carries out the session's [outputs] in order, all of them, then acts on what they held. */
        private fun carry(all: List<G7Output>) {
            val (outputs, request) = splitAtSignOn(all)
            var signedOn = false
            var failure: G7Failure? = null
            var reading: G7Output.Reading? = null
            for (output in outputs) when (output) {
                is G7Output.Write -> link?.write(output.characteristic, output.bytes, output.withResponse)
                G7Output.CreateBond -> {
                    bondsAsked += address
                    handler.removeCallbacks(signOnWait)
                    stage(PairingStage.WAITING_FOR_APPROVAL)
                    link?.createBond()
                    handler.postDelayed(bondWait, BOND_WAIT_MS)
                }
                // This output never removes the paired sensor's bond.
                G7Output.RemoveBond -> if (address != paired?.address) radio.removeBond(address)
                is G7Output.SaveSharedKey -> sharedKey = output.key
                G7Output.ForgetSharedKey -> sharedKey = null
                G7Output.SignedOn -> {
                    handler.removeCallbacks(signOnWait)
                    handler.removeCallbacks(bondWait)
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
                // A first sign-on that skipped the bond, on a sensor this pairing never asked to bond: the
                // sensor reported authenticated and bonded, a bond made by another app, and on the first real
                // runs it then sent this phone no data.
                signedOn && address !in bondsAsked -> notOurBond()
                signedOn -> {
                    keep()
                    requestAfterSignOn({ current }, link, request, readyAtMs)
                }
            }
            reading?.let { if (inWindow) took(it) }
        }

        /**
         * Removes the bond of this sensor, the one this pairing just authenticated with the typed code, and
         * looks again: at its next appearance it answers not bonded, and the certificates and Android's bond
         * follow. Once per sensor per pairing; a second time, or a removal that fails, ends Couldn't pair.
         */
        private fun notOurBond() {
            if (address in unbonded) {
                Timber.i("G7 pairing: the sensor reports a bond again after its removal")
                return end(PairResult.COULD_NOT_PAIR)
            }
            Timber.i("G7 pairing: the sensor reports a bond this app did not make; removing it and pairing fresh")
            closeLink()
            if (!radio.allowed || !radio.enabled || !radio.removeBond(address)) {
                Timber.i("G7 pairing: the bond could not be removed")
                return end(PairResult.COULD_NOT_PAIR)
            }
            unbonded += address
            stage(PairingStage.LOOKING)
            lookAgain()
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

        /** The reading the sign-on asked for: kept as a fetch keeps one, with its condition, and never a backfill; the link is then hung up. */
        private fun took(output: G7Output.Reading) {
            // In the window the paired sensor is this one: pair() and forgetSensor() close the window before changing it.
            taken(output.reading, clock(), setCondition = true)
            updateState()
            session?.let { carry(it.finish()) }
        }
    }

    private fun startFetch() {
        // Its alarm never came: that search is over, and this call starts its own.
        fetch?.let { if (it.asleep && SystemClock.elapsedRealtime() >= it.deadlineAt) search() }
        updateState()
        val sensor = paired
        // No keys, nothing paired, no permission or Bluetooth off: the state says which, and the radio is left alone.
        if (keys == null || sensor == null || !radio.allowed || !radio.enabled) return
        // One scan and one link: a running fetch is joined, and a pairing or its reading window comes first.
        if (fetch != null || running || connection != null) return
        if (sensor.sharedKey == null) {
            Timber.i("G7 fetch: no saved key")
            update { it.copy(condition = SensorState.COULD_NOT_CONNECT) }
            return updateState()
        }
        // As xDrip clears a G7's saved key once Android drops its bond (Ob1G5CollectionService 1860–1862).
        if (!radio.bonded(sensor.address)) {
            Timber.i("G7 fetch: the sensor's bond is gone")
            update { it.copy(sharedKey = null, condition = SensorState.COULD_NOT_CONNECT) }
            return updateState()
        }
        val now = clock()
        val wake = sensor.lastReadingAtMs?.takeIf { it <= now && now - it < DAY_MS && sensor.condition != SensorState.NOT_FOUND }
        fetch = Fetch(wake, SystemClock.elapsedRealtime() + FETCH_SEARCH_MS)
        Timber.i("G7 fetch: %s", if (wake != null) "scanning around the sensor's next wake" else "scanning until found")
        wakeLock.acquire(FETCH_WAKE_LOCK_MS)
        handler.postDelayed(fetchDeadline, FETCH_SEARCH_MS)
        updateState()
        search()
    }

    /**
     * With the sensor's wake known, scans from [SCAN_LEAD_MS] before each of its five-minute steps to
     * [SCAN_TAIL_MS] after, with the radio off and the phone let sleep between; otherwise scans without a
     * break. Past the deadline, ends the fetch. A key cleared during the fetch ends it too: a fetch never signs on without one.
     */
    private fun search() {
        val fetch = fetch ?: return
        handler.removeCallbacks(windowOpens)
        handler.removeCallbacks(windowCloses)
        if (fetch.asleep) {
            fetch.asleep = false
            alarm.cancel()
            // The handler's clock stood still while the phone slept.
            val left = fetch.deadlineAt - SystemClock.elapsedRealtime()
            handler.removeCallbacks(fetchDeadline)
            if (left > 0) handler.postDelayed(fetchDeadline, left) else fetch.pastDeadline = true
        }
        if (fetch.pastDeadline) {
            return endFetch(record = true, if (fetch.reachedReady) SensorState.COULD_NOT_CONNECT else SensorState.NOT_FOUND)
        }
        if (paired!!.sharedKey == null) return endFetch(record = true, SensorState.COULD_NOT_CONNECT)
        val wake = fetch.wakeMs ?: return scan()
        val now = clock()
        // The first step k ≥ 1 whose window has not closed.
        val step = wake + maxOf(1L, Math.floorDiv(now - wake - SCAN_TAIL_MS, PERIOD_MS) + 1) * PERIOD_MS
        if (now < step - SCAN_LEAD_MS) {
            waitFor(fetch, step - SCAN_LEAD_MS - now)
        } else {
            scan()
            handler.postDelayed(windowCloses, step + SCAN_TAIL_MS - now)
        }
    }

    /**
     * Waits [ms] for the next window with the wake lock released, until the alarm for it or for the
     * deadline, whichever is first. With no alarm to rely on, or for a short wait, the lock stays held.
     */
    private fun waitFor(fetch: Fetch, ms: Long) {
        val now = SystemClock.elapsedRealtime()
        val sleep = minOf(ms, fetch.deadlineAt - now)
        if (sleep < MIN_SLEEP_MS || !alarm.set(now + sleep, ::alarmFired)) {
            handler.postDelayed(windowOpens, ms)
            return
        }
        fetch.asleep = true
        Timber.i("G7 fetch: the phone may sleep for %d s", sleep / 1000)
        releaseWakeLock()
    }

    /**
     * The alarm for the end of a wait, on the main thread: takes the lock before Android may sleep
     * again, then goes on searching. One that comes after its fetch has ended gives the lock back,
     * unless a pairing or its reading window is using it.
     */
    private fun alarmFired() {
        wakeLock.acquire(FETCH_WAKE_LOCK_MS)
        handler.post {
            if (fetch?.asleep == true) search() else if (fetch == null && !running && connection == null) releaseWakeLock()
        }
    }

    private val windowOpens = Runnable { search() }

    private val windowCloses = Runnable {
        stopScanning()
        search()
    }

    // The deadline ends only the search: an open link runs to its own end under its timers.
    private val fetchDeadline = Runnable {
        val fetch = fetch ?: return@Runnable
        fetch.pastDeadline = true
        stopScanning()
        if (reader == null) search()
    }

    private fun foundPaired() {
        if (fetch == null || reader != null) return
        stopScanning()
        handler.removeCallbacks(windowCloses)
        Timber.i("G7 fetch: the sensor found, connecting")
        val reader = Reader(paired!!)
        this.reader = reader
        reader.link = radio.connect(reader.sensor.address, reader)
        reader.stall(CONNECT_WAIT_MS)
    }

    /**
     * Ends the running fetch, if any, at once: scan stopped, link closed, timers cancelled, wake lock
     * released. With [record], [condition] becomes the paired sensor's (null clears it); without, for
     * pair(), forgetSensor() and Bluetooth turning off, nothing is stored.
     */
    private fun endFetch(record: Boolean, condition: SensorState? = null) {
        val ended = fetch ?: return
        fetch = null
        if (ended.asleep) alarm.cancel()
        stopScanning()
        handler.removeCallbacks(fetchDeadline)
        handler.removeCallbacks(windowOpens)
        handler.removeCallbacks(windowCloses)
        closeReader()
        releaseWakeLock()
        if (record) update { it.copy(condition = condition) }
        Timber.i("G7 fetch ended: %s", if (record) condition ?: "read" else "stopped")
        updateState()
    }

    /** Closes the fetch's open link, if any, as SensorDirect's own close: its later report of the close is ignored. */
    private fun closeReader() {
        val reader = reader ?: return
        this.reader = null
        reader.cancelTimers()
        reader.link?.disconnect()
    }

    /**
     * A reading, from a fetch or a pairing: its time, arrival less its age, becomes the sensor's last
     * reading time, and its value is kept when usable and 1 or more. Returns the condition it gives,
     * stored now with [setCondition].
     */
    private fun taken(r: G7Reading, now: Long, setCondition: Boolean): SensorState? {
        val readingTime = now - r.ageSeconds * 1000L
        val condition = when {
            r.state == G7SensorState.WarmingUp -> SensorState.WARMING_UP
            !r.state.started || r.state in FAILED_STARTED -> SensorState.ENDED
            else -> null
        }
        update { it.copy(lastReadingAtMs = readingTime, condition = if (setCondition) condition else it.condition) }
        val mgdl = r.mgdl?.takeIf { it >= 1 }
        // Never the value: only the state and whether it is kept.
        Timber.i("G7: a reading, state %s, %s", r.state, if (mgdl != null) "kept" else "not kept")
        if (mgdl != null) keep(listOf(glucose(readingTime, mgdl, r.rate, now)))
        return condition
    }

    /** A sensor value as the store keeps it: LOW or HIGH with no number outside Dexcom's range, as the pump's are. */
    private fun glucose(timeMs: Long, mgdl: Int, rate: Int, now: Long): GlucoseReading {
        val bound = Bound.of(mgdl)
        return GlucoseReading(timeMs, mgdl.takeIf { bound == Bound.NONE }, Trend.fromRate(rate), bound, now)
    }

    /**
     * Where a backfill starts, or null when none is asked for. The points are the 24-hour lower bound
     * (no earlier than 5 min into the session), every stored reading of any source after it and before
     * [readingTime], and [readingTime]. The earliest step between them of more than 7 min is the gap;
     * the backfill starts 5 min before it, never before 5 min into the session. One request fills every
     * gap: 24 h of 9-byte records fits the session's 2800-byte cap. A store that cannot be read gives null.
     */
    private fun backfillFrom(now: Long, sessionStart: Long, readingTime: Long): Long? {
        val lower = maxOf(now - DAY_MS, sessionStart + PERIOD_MS)
        if (lower >= readingTime) return null
        val held = try {
            readingsSince(lower)
        } catch (e: Exception) {
            // A store that cannot be read: no gap can be worked out, so none is asked for. Never a value: only the kind.
            Timber.e("G7 fetch: the stored readings could not be read (%s), so no backfill", e.javaClass.simpleName)
            return null
        }
        val points = listOf(lower) + held.map { it.timeMs }.filter { it > lower && it < readingTime } + readingTime
        val gapFrom = points.zipWithNext().firstOrNull { (a, b) -> b - a > GAP_MS }?.first ?: return null
        return maxOf(gapFrom - PERIOD_MS, sessionStart + PERIOD_MS)
    }

    /**
     * Saves [change] to the paired sensor's record; one that cannot be written keeps the earlier record.
     * Only while a sensor is paired: forgetSensor() ends a fetch and closes a pairing's reading window first.
     */
    private fun update(change: (PairedSensor) -> PairedSensor) {
        val updated = change(paired!!)
        try {
            store.save(updated)
            paired = updated
        } catch (e: Exception) {
            Timber.e("G7: the sensor's record could not be saved (%s)", e.javaClass.simpleName)
        }
    }

    /**
     * A running fetch: the wake it scans around (null: without a break), when its search ends, on the
     * elapsed-time clock, and how far it has got.
     */
    private class Fetch(val wakeMs: Long?, val deadlineAt: Long) {
        var pastDeadline = false

        /** Waiting for the alarm, with the wake lock released. */
        var asleep = false

        /** A link reached ready(): past the deadline the fetch ends COULD_NOT_CONNECT, not NOT_FOUND. */
        var reachedReady = false
    }

    /** The fetch's link to the paired sensor, and the reconnect sign-on on it. Reports from a link that is no longer the open one are ignored. */
    private inner class Reader(val sensor: PairedSensor) : SensorRadio.Listener {
        var link: SensorLink? = null
        private var session: G7Session? = null

        /** Set by the Reading: the session's start on the phone's clock, and the condition the reading gives. */
        private var sessionStart: Long? = null
        private var condition: SensorState? = null
        private var readyAtMs = 0L

        private val current get() = reader === this

        // 30 s to ready, then xDrip's 15 s to sign-on and 10 s to the reading (Ob1G5StateMachine 293–298,
        // 722): a stalled link is closed and the search goes on, as xDrip tries again at its next wake.
        private val stalled = Runnable {
            Timber.i("G7 fetch: the link stalled")
            closeReader()
            search()
        }

        // xDrip hangs up 500 ms after the latest Backfill notification, and its Backfill subscription
        // times out after 15 s (Ob1G5StateMachine 1041–1047, 1977): whichever comes first.
        private val quiet = Runnable { finishBackfill() }
        private val cap = Runnable { finishBackfill() }

        fun stall(ms: Long) {
            handler.removeCallbacks(stalled)
            handler.postDelayed(stalled, ms)
        }

        fun cancelTimers() {
            handler.removeCallbacks(stalled)
            handler.removeCallbacks(quiet)
            handler.removeCallbacks(cap)
        }

        override fun ready() {
            if (!current) return
            fetch!!.reachedReady = true
            stall(SIGN_ON_WAIT_MS)
            readyAtMs = SystemClock.uptimeMillis()
            // A reconnect: the saved key, so no code rounds.
            Timber.i("G7 sign-on: with the saved key")
            val session = G7Session(sensor.code, keys, sensor.sharedKey)
            this.session = session
            carry(session.connected())
        }

        override fun received(characteristic: G7Characteristic, bytes: ByteArray) {
            if (!current) return
            if (characteristic == G7Characteristic.Backfill) {
                handler.removeCallbacks(quiet)
                handler.postDelayed(quiet, BACKFILL_QUIET_MS)
            }
            session?.let { carry(it.received(characteristic, bytes)) }
        }

        // A fetch never asks Android for a bond.
        override fun bonded() = Unit

        override fun bondFailed() = Unit

        override fun bondLost() {
            if (!current) return
            Timber.i("G7 fetch: Android's bond with the sensor was removed")
            update { it.copy(sharedKey = null) }
            endFetch(record = true, SensorState.COULD_NOT_CONNECT)
        }

        override fun disconnected() {
            if (!current) return
            reader = null
            cancelTimers()
            // Dropped after its reading: that reading is kept, and the fetch is done.
            if (sessionStart != null) return endFetch(record = true, condition)
            Timber.i("G7 fetch: the sensor dropped the link")
            search()
        }

        /** Carries out the session's [outputs] in order, all of them, then acts on what they held. */
        private fun carry(all: List<G7Output>) {
            val (outputs, request) = splitAtSignOn(all)
            var failure: G7Failure? = null
            var bondAsked = false
            var reading: G7Reading? = null
            var backfill: List<G7BackfillReading>? = null
            var hungUp = false
            for (output in outputs) when (output) {
                is G7Output.Write -> link?.write(output.characteristic, output.bytes, output.withResponse)
                // Never carried out: a fetch never raises Android's pairing prompt.
                G7Output.CreateBond -> bondAsked = true
                G7Output.RemoveBond -> radio.removeBond(sensor.address)
                // The key changes only in pairing.
                is G7Output.SaveSharedKey -> Unit
                G7Output.ForgetSharedKey -> update { it.copy(sharedKey = null) }
                G7Output.SignedOn -> {
                    stall(READING_WAIT_MS)
                    requestAfterSignOn({ current }, link, request, readyAtMs)
                }
                G7Output.Disconnect -> hungUp = true
                is G7Output.Reading -> reading = output.reading
                is G7Output.Backfill -> backfill = output.readings
                is G7Output.Failed -> failure = output.reason
            }
            when {
                failure != null -> {
                    Timber.i("G7 fetch: sign-on failed, %s", failure)
                    endFetch(record = true, SensorState.COULD_NOT_CONNECT)
                }
                bondAsked -> {
                    Timber.i("G7 fetch: the sensor asked for a new bond")
                    endFetch(record = true, SensorState.COULD_NOT_CONNECT)
                }
                hungUp -> {
                    backfill?.let { keepBackfill(it) }
                    endFetch(record = true, condition)
                }
                reading != null -> took(reading)
            }
        }

        /** The reading: kept, then the link hung up, or the readings missing before it asked for. */
        private fun took(r: G7Reading) {
            handler.removeCallbacks(stalled)
            val now = clock()
            val start = now - r.secondsSinceStart * 1000L
            sessionStart = start
            condition = taken(r, now, setCondition = false)
            val session = session!!
            // xDrip's readyForBackfill (CalibrationState 152–154).
            val from = if (r.state in NOT_READY_FOR_BACKFILL) null else backfillFrom(now, start, now - r.ageSeconds * 1000L)
            if (from == null) return carry(session.finish())
            fun toSensor(t: Long) = (t - start) / 1000L
            link?.turnOn(G7Characteristic.Backfill)
            carry(session.requestBackfill(toSensor(from), toSensor(now - r.ageSeconds * 1000L)))
            handler.postDelayed(cap, BACKFILL_CAP_MS)
        }

        private fun finishBackfill() {
            handler.removeCallbacks(quiet)
            handler.removeCallbacks(cap)
            session?.let { carry(it.finish()) }
        }

        /** Each record timed from this connection's session start; kept when usable, 1 or more, and no more than 24 h old. */
        private fun keepBackfill(records: List<G7BackfillReading>) {
            val now = clock()
            val start = sessionStart!!
            val kept = records.mapNotNull { record ->
                val time = start + record.secondsSinceStart * 1000L
                record.mgdl?.takeIf { it >= 1 && now - time <= DAY_MS }?.let { glucose(time, it, record.rate, now) }
            }
            Timber.i("G7 fetch: %d of %d backfilled readings kept", kept.size, records.size)
            if (kept.isNotEmpty()) keep(kept)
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

        /** xDrip's pause between the auth status and its data step (Ob1G5CollectionService 177 DEFAULT_AUTOMATA_DELAY, 516–534; Ob1G5StateMachine 693–703). */
        const val DATA_STEP_DELAY_MS = 100L
        const val WAKE_LOCK_TIMEOUT_MS = PAIR_SEARCH_MS + BOND_WAIT_MS + READING_WAIT_MS + 60_000L

        /** A fetch's search, as a pairing's: about two of the sensor's wakes. */
        const val FETCH_SEARCH_MS = 11 * 60_000L
        const val FETCH_WAKE_LOCK_MS = FETCH_SEARCH_MS + 2 * 60_000L

        /** xDrip wakes 15 s before the expected reading (Ob1G5CollectionService 1037); 45 s after it is a guess. */
        const val SCAN_LEAD_MS = 15_000L
        const val SCAN_TAIL_MS = 45_000L

        /** A shorter wait keeps the phone awake: Android may put off an alarm set only seconds ahead. */
        const val MIN_SLEEP_MS = 10_000L
        const val BACKFILL_QUIET_MS = 500L
        const val BACKFILL_CAP_MS = 15_000L

        /** The sensor's reading interval. */
        private const val PERIOD_MS = 5 * 60_000L

        /** xDrip's gap: a reading more than 7 min after the one before (Ob1G5StateMachine 1096). */
        private const val GAP_MS = 7 * 60_000L
        private const val DAY_MS = 24 * 60 * 60_000L

        private val NOT_READY_FOR_BACKFILL = setOf(
            G7SensorState.WarmingUp, G7SensorState.Stopped, G7SensorState.Unknown,
            G7SensorState.NeedsFirstCalibration, G7SensorState.NeedsSecondCalibration, G7SensorState.Errors,
        )

        /** Failure states G7SensorState counts as started, as xDrip's do; on the Sensor row they read Sensor ended. */
        private val FAILED_STARTED = setOf(G7SensorState.SensorFailed11, G7SensorState.SensorFailedStart2)

        private val NAME_PREFIXES = listOf("DXCM", "DX02", "DX01", "DX04")
    }
}
