package com.harmonichq.glucose.sensor

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.harmonichq.g7.FakeG7
import com.harmonichq.g7.G7Characteristic
import com.harmonichq.g7.G7SensorState

/**
 * The phone's Bluetooth with fake G7s nearby, on the main looper. Every address, name and code here
 * is made up. Like blessed, it throws SecurityException from a scan, a connect, a bond check or a bond
 * removal while Bluetooth is not allowed.
 */
internal class FakeSensorRadio : SensorRadio {
    enum class Bond { APPROVE, DECLINE, NEVER }

    /**
     * A sensor nearby. [answers] false: it takes the writes and never answers the challenge.
     * [servesReading] false: it signs on and never sends its reading. [dropsAfterMs]: it drops the
     * link that long after the connect, before it is ready.
     */
    class Sensor(
        val address: String,
        val name: String?,
        val g7: FakeG7,
        val bond: Bond = Bond.APPROVE,
        val answers: Boolean = true,
        val servesReading: Boolean = true,
        val dropsAfterMs: Long? = null,
    )

    override val handler = Handler(Looper.getMainLooper())
    override var enabled = true
    override var allowed = true

    val sensors = ArrayList<Sensor>()

    /** How many of the next scan starts fail. */
    var scansToFail = 0

    /** When each scan started and stopped, on the elapsed-time clock, which runs while the phone sleeps. */
    val scanStarts = ArrayList<Long>()
    val scanStops = ArrayList<Long>()
    val connects = ArrayList<String>()
    val turnedOn = ArrayList<Pair<String, G7Characteristic>>()
    val bondRequests = ArrayList<String>()
    val removedBonds = ArrayList<String>()
    val bondChecks = ArrayList<String>()
    val disconnects = ArrayList<String>()

    /** The addresses Android holds a bond with: an approved bond adds one, a removal takes it away. */
    val bonds = HashSet<String>()

    /** Every so often after a backfill request, the sensor sends one more Backfill notification, without end; null for never. */
    var backfillEveryMs: Long? = null

    /** When the sensor's reading reached the listener, on the looper's clock. */
    var readingDeliveredAt: Long? = null

    /** Runs right after the reading reaches the listener, before anything else on the looper. */
    var afterReading: (() -> Unit)? = null

    var scanning = false
        private set
    private var scan = 0
    private var found: ((String, String?) -> Unit)? = null
    private var adapterWatch: ((Boolean) -> Unit)? = null
    private val links = ArrayList<Link>()

    /** Every call that reaches the radio, counted. */
    val calls get() = scanStarts.size + scanStops.size + connects.size + turnedOn.size + bondRequests.size + removedBonds.size + bondChecks.size

    val openLinks get() = links.filter { it.open }.map { it.sensor.address }

    override fun watchAdapter(onChange: (Boolean) -> Unit) {
        adapterWatch = onChange
    }

    /** Turns Bluetooth on or off, and tells the watcher as Android's broadcast would. */
    fun setAdapter(on: Boolean) {
        enabled = on
        handler.post { adapterWatch?.invoke(on) }
    }

    override fun scanForG7(found: (address: String, name: String?) -> Unit, failed: () -> Unit) = startScan(found, failed)

    override fun scanFor(address: String, found: () -> Unit, failed: () -> Unit) =
        startScan({ at, _ -> if (at == address) found() }, failed)

    private fun startScan(found: (address: String, name: String?) -> Unit, failed: () -> Unit) {
        if (!allowed) throw SecurityException("no BLUETOOTH_SCAN")
        scanStarts += SystemClock.elapsedRealtime()
        val thisScan = ++scan
        if (scansToFail > 0) {
            scansToFail--
            handler.post(failed)
            return
        }
        scanning = true
        this.found = found
        for (sensor in sensors.toList()) handler.postDelayed({ if (scanning && scan == thisScan) found(sensor.address, sensor.name) }, ADVERTISES_AFTER_MS)
    }

    override fun bonded(address: String): Boolean {
        if (!allowed) throw SecurityException("no BLUETOOTH_CONNECT")
        bondChecks += address
        return address in bonds
    }

    /** Android's bond with [address] is removed, and its open link is told. */
    fun loseBond(address: String) {
        bonds -= address
        links.filter { it.open && it.sensor.address == address }.forEach { it.listener.bondLost() }
    }

    /** [sensor] advertises now, to a scan that is running. */
    fun advertise(sensor: Sensor) {
        if (scanning) found?.invoke(sensor.address, sensor.name)
    }

    override fun stopScan() {
        scanStops += SystemClock.elapsedRealtime()
        scanning = false
        scan++
    }

    override fun connect(address: String, listener: SensorRadio.Listener): SensorLink {
        if (!allowed) throw SecurityException("no BLUETOOTH_CONNECT")
        connects += address
        val link = Link(sensors.first { it.address == address }, listener)
        links += link
        val drops = link.sensor.dropsAfterMs
        if (drops != null) {
            handler.postDelayed({ link.drop() }, drops)
        } else {
            handler.postDelayed({ if (link.open) listener.ready() }, READY_AFTER_MS)
        }
        return link
    }

    /** Android refuses every bond removal. */
    var removeBondFails = false

    override fun removeBond(address: String): Boolean {
        if (!allowed) throw SecurityException("no BLUETOOTH_CONNECT")
        if (removeBondFails) return false
        removedBonds += address
        bonds -= address
        return true
    }

    /** The sensor at [address] drops its open link. */
    fun drop(address: String) = links.filter { it.open && it.sensor.address == address }.forEach { it.drop() }

    inner class Link(val sensor: Sensor, val listener: SensorRadio.Listener) : SensorLink {
        var open = true
            private set
        private val on = HashSet<G7Characteristic>()

        override fun write(characteristic: G7Characteristic, bytes: ByteArray, withResponse: Boolean) {
            check(open) { "a write to a closed link" }
            if (characteristic == G7Characteristic.Control && G7Characteristic.Control !in on) {
                throw AssertionError("Control was written before it was turned on")
            }
            val backfillRequest = characteristic == G7Characteristic.Control && bytes[0] == BACKFILL
            if (backfillRequest && G7Characteristic.Backfill !in on) {
                throw AssertionError("A backfill was asked for before Backfill was turned on")
            }
            if (backfillRequest) backfillEveryMs?.let { every -> stream(every) }
            val answers = sensor.g7.write(characteristic, bytes)
            if (!sensor.answers) return
            for ((answeredOn, answer) in answers) {
                if (answeredOn == G7Characteristic.Control && !sensor.servesReading) continue
                handler.post {
                    if (!open) return@post
                    val reading = answeredOn == G7Characteristic.Control && answer[0] == READING
                    if (reading) readingDeliveredAt = SystemClock.uptimeMillis()
                    listener.received(answeredOn, answer)
                    if (reading) afterReading?.invoke()
                }
            }
        }

        override fun turnOn(characteristic: G7Characteristic) {
            turnedOn += sensor.address to characteristic
            on += characteristic
        }

        private fun stream(every: Long) {
            handler.postDelayed({
                if (!open) return@postDelayed
                listener.received(G7Characteristic.Backfill, FakeG7.backfillRecord(STREAMED))
                stream(every)
            }, every)
        }

        override fun createBond() {
            bondRequests += sensor.address
            when (sensor.bond) {
                Bond.APPROVE -> handler.postDelayed({
                    if (!open) return@postDelayed
                    bonds += sensor.address
                    listener.bonded()
                }, APPROVED_AFTER_MS)
                Bond.DECLINE -> handler.postDelayed({ if (open) listener.bondFailed() }, APPROVED_AFTER_MS)
                Bond.NEVER -> Unit
            }
        }

        override fun disconnect() {
            if (!open) return
            open = false
            disconnects += sensor.address
            // As blessed does, the close is reported back.
            handler.post { listener.disconnected() }
        }

        fun drop() {
            if (!open) return
            open = false
            listener.disconnected()
        }
    }

    companion object {
        const val ADVERTISES_AFTER_MS = 1_000L
        const val READY_AFTER_MS = 200L
        const val APPROVED_AFTER_MS = 2_000L
        private const val READING = 0x4e.toByte()
        private const val BACKFILL = 0x59.toByte()
        private val STREAMED = FakeG7.Served(secondsSinceStart = 86_000, mgdl = 120, rate = 0, state = G7SensorState.Ok)
    }
}
