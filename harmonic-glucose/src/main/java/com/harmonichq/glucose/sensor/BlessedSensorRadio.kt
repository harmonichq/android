package com.harmonichq.glucose.sensor

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelUuid
import com.harmonichq.g7.G7Characteristic
import com.welie.blessed.BluetoothCentralManager
import com.welie.blessed.BluetoothCentralManagerCallback
import com.welie.blessed.BluetoothPeripheral
import com.welie.blessed.BluetoothPeripheralCallback
import com.welie.blessed.BondState
import com.welie.blessed.GattStatus
import com.welie.blessed.HciStatus
import com.welie.blessed.ScanFailure
import com.welie.blessed.ScanMode
import com.welie.blessed.WriteType
import timber.log.Timber
import java.util.UUID

/**
 * The phone's Bluetooth through blessed, the library the pump's link uses, with a central manager
 * of its own. It does no G7 logic. Its callbacks run on one thread, "harmonic-g7". No line it logs
 * names an address.
 */
internal class BlessedSensorRadio(private val context: Context) : SensorRadio {
    private val thread = HandlerThread("harmonic-g7").apply { start() }
    override val handler = Handler(thread.looper)

    private var adapterWatch: ((Boolean) -> Unit)? = null
    private var found: ((String, String?) -> Unit)? = null
    private var failed: (() -> Unit)? = null

    /** Set by [scanForG7] and [scanFor], cleared by [stopScan]: a scan blessed restarts by itself after a stop is stopped again. */
    @Volatile private var scanWanted = false

    /** Per address, the last link connected to it. */
    private val links = HashMap<String, Link>()

    private val callback: BluetoothCentralManagerCallback = object : BluetoothCentralManagerCallback() {
        override fun onDiscoveredPeripheral(peripheral: BluetoothPeripheral, scanResult: ScanResult) {
            if (!scanWanted) {
                central.stopScan()
                return
            }
            // blessed reports a device with no name as "".
            found?.invoke(peripheral.address, peripheral.name.ifEmpty { null })
        }

        override fun onScanFailed(scanFailure: ScanFailure) {
            Timber.w("G7 radio: scan failed, %s", scanFailure)
            failed?.invoke()
        }

        override fun onBluetoothAdapterStateChanged(state: Int) {
            when (state) {
                BluetoothAdapter.STATE_ON -> adapterWatch?.invoke(true)
                BluetoothAdapter.STATE_OFF -> adapterWatch?.invoke(false)
            }
        }

        // blessed connects 100 ms after connectPeripheral, and a cancel before then finds no connection
        // to cancel: a link closed that early is cancelled once it connects.
        override fun onConnectedPeripheral(peripheral: BluetoothPeripheral) {
            if (links[peripheral.address]?.closed == true) peripheral.cancelConnection()
        }

        override fun onConnectionFailed(peripheral: BluetoothPeripheral, status: HciStatus) {
            Timber.i("G7 radio: connection failed, %s", status)
            closed(peripheral)
        }

        override fun onDisconnectedPeripheral(peripheral: BluetoothPeripheral, status: HciStatus) = closed(peripheral)
    }

    private fun closed(peripheral: BluetoothPeripheral) {
        val link = links.remove(peripheral.address) ?: return
        if (link.closed) return
        // The report may be an earlier link's, reaching a newer one connected in between; that one is
        // forgotten as dropped, so its connection is cancelled too (a no-op on a closed connection).
        // The entry is already removed, so a report this cancel causes finds nothing here.
        link.disconnect()
        link.listener.disconnected()
    }

    private val central: BluetoothCentralManager = BluetoothCentralManager(context, callback, handler)

    override val enabled get() = central.isBluetoothEnabled

    override val allowed get() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            granted(Manifest.permission.BLUETOOTH_SCAN) && granted(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            granted(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    override fun watchAdapter(onChange: (Boolean) -> Unit) {
        adapterWatch = onChange
    }

    // xDrip's filter with no saved address: the G7's advertised service (Ob1G5CollectionService 591–595, 610–612).
    override fun scanForG7(found: (address: String, name: String?) -> Unit, failed: () -> Unit) {
        this.found = found
        this.failed = failed
        scanWanted = true
        central.setScanMode(ScanMode.LOW_LATENCY)
        central.scanForPeripheralsUsingFilters(
            listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(ADVERTISEMENT), ParcelUuid(MASK16)).build())
        )
    }

    // xDrip's scan with a known address: filtered by it, in low latency unless "minimize scanning" is
    // set, which defaults off (Ob1G5CollectionService 585–588, 610–612, 1235). A fetch's scans are short.
    override fun scanFor(address: String, found: () -> Unit, failed: () -> Unit) {
        this.found = { _, _ -> found() }
        this.failed = failed
        scanWanted = true
        central.setScanMode(ScanMode.LOW_LATENCY)
        central.scanForPeripheralsWithAddresses(arrayOf(address))
    }

    // blessed restarts a scan 1000 ms after its own 180 s timeout, even one stopped in that second; the recheck stops it again.
    override fun stopScan() {
        scanWanted = false
        central.stopScan()
        handler.postDelayed({ if (!scanWanted && central.isScanning) central.stopScan() }, SCAN_RECHECK_MS)
    }

    override fun bonded(address: String) = central.getPeripheral(address).bondState == BondState.BONDED

    override fun connect(address: String, listener: SensorRadio.Listener): SensorLink {
        val peripheral = central.getPeripheral(address)
        val link = Link(peripheral, listener)
        // Replaces any earlier link to this address. An earlier link's late close report then reaches
        // this one, and SensorDirect takes it as a drop: the search goes on (accepted).
        links[address] = link
        central.connectPeripheral(peripheral, link)
        return link
    }

    override fun removeBond(address: String) {
        try {
            central.removeBond(address)
        } catch (e: SecurityException) {
            // blessed lists the bonded devices outside its own catch.
            Timber.w("G7 radio: removing a bond failed, %s", e.javaClass.simpleName)
        }
    }

    /** One connection. Once closed, its callbacks go nowhere. */
    private inner class Link(private val peripheral: BluetoothPeripheral, val listener: SensorRadio.Listener) :
        BluetoothPeripheralCallback(), SensorLink {
        var closed = false

        private val on = HashSet<UUID>()
        private var ready = false

        // ExtraData notifications, then Authentication indications, as xDrip turns them on before sign-on (Ob1G5StateMachine 285–298).
        override fun onServicesDiscovered(peripheral: BluetoothPeripheral) {
            if (closed) {
                peripheral.cancelConnection()
                return
            }
            if (peripheral.getService(G7Characteristic.CGM_SERVICE) == null) {
                Timber.i("G7 radio: no CGM service, closing")
                peripheral.cancelConnection()
                return
            }
            peripheral.setNotify(G7Characteristic.CGM_SERVICE, G7Characteristic.ExtraData.uuid, true)
            peripheral.setNotify(G7Characteristic.CGM_SERVICE, G7Characteristic.Authentication.uuid, true)
        }

        override fun onNotificationStateUpdate(peripheral: BluetoothPeripheral, characteristic: BluetoothGattCharacteristic, status: GattStatus) {
            if (closed) return
            if (status != GattStatus.SUCCESS) {
                Timber.i("G7 radio: turning on a characteristic failed, %s", status)
                return
            }
            on += characteristic.uuid
            if (!ready && G7Characteristic.ExtraData.uuid in on && G7Characteristic.Authentication.uuid in on) {
                ready = true
                listener.ready()
            }
        }

        override fun onCharacteristicUpdate(peripheral: BluetoothPeripheral, value: ByteArray, characteristic: BluetoothGattCharacteristic, status: GattStatus) {
            if (closed) return
            G7Characteristic.entries.firstOrNull { it.uuid == characteristic.uuid }?.let { listener.received(it, value) }
        }

        override fun onBondingSucceeded(peripheral: BluetoothPeripheral) {
            if (!closed) listener.bonded()
        }

        override fun onBondingFailed(peripheral: BluetoothPeripheral) {
            if (!closed) listener.bondFailed()
        }

        override fun onBondLost(peripheral: BluetoothPeripheral) {
            if (!closed) listener.bondLost()
        }

        override fun write(characteristic: G7Characteristic, bytes: ByteArray, withResponse: Boolean) {
            peripheral.writeCharacteristic(
                G7Characteristic.CGM_SERVICE, characteristic.uuid, bytes,
                if (withResponse) WriteType.WITH_RESPONSE else WriteType.WITHOUT_RESPONSE,
            )
        }

        override fun turnOn(characteristic: G7Characteristic) {
            peripheral.setNotify(G7Characteristic.CGM_SERVICE, characteristic.uuid, true)
        }

        override fun createBond() {
            peripheral.createBond()
        }

        // A cancel in blessed's first 100 ms does nothing; onConnectedPeripheral and onServicesDiscovered cancel it then.
        override fun disconnect() {
            closed = true
            peripheral.cancelConnection()
        }
    }

    private companion object {
        /** xDrip's BluetoothServices Advertisement and Mask16 (15, 36). */
        val ADVERTISEMENT: UUID = UUID.fromString("0000FEBC-0000-1000-8000-00805F9B34FB")
        val MASK16: UUID = UUID.fromString("0000FFFF-0000-0000-0000-000000000000")

        const val SCAN_RECHECK_MS = 1_500L
    }
}
