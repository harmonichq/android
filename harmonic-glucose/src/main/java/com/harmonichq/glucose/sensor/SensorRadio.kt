package com.harmonichq.glucose.sensor

import android.os.Handler
import com.harmonichq.g7.G7Characteristic

/**
 * The phone's Bluetooth, as [SensorDirect] uses it to find, pair and read a G7. Blessed in the app
 * ([BlessedSensorRadio]); a fake in the tests.
 */
internal interface SensorRadio {
    /** The thread every callback arrives on, and that [SensorDirect] runs its work and timers on. */
    val handler: Handler

    /** Bluetooth is on. */
    val enabled: Boolean

    /** Bluetooth scan and connect are allowed: BLUETOOTH_SCAN and BLUETOOTH_CONNECT on Android 12 and later, fine location below. */
    val allowed: Boolean

    /** [onChange] is told each time Bluetooth turns on (true) or off (false). */
    fun watchAdapter(onChange: (Boolean) -> Unit)

    /**
     * Scans for G7s, by the service they advertise, until [stopScan]. [found] is told of each one;
     * [failed] when the scan could not start. Only while [allowed]: it throws otherwise, as blessed does.
     */
    fun scanForG7(found: (address: String, name: String?) -> Unit, failed: () -> Unit)

    /** Scans for the device at [address] only, until [stopScan], as [scanForG7] scans. Only while [allowed]. */
    fun scanFor(address: String, found: () -> Unit, failed: () -> Unit)

    fun stopScan()

    /** Whether Android holds a bond with the device at [address]. Only while [allowed]. */
    fun bonded(address: String): Boolean

    /** Connects to the sensor at [address]. Only while [allowed]. */
    fun connect(address: String, listener: Listener): SensorLink

    /** Removes Android's bond with the device at [address], if there is one; false when Android refused. Only while [allowed]. */
    fun removeBond(address: String): Boolean

    /** What one link reports. */
    interface Listener {
        /** The CGM service is found and ExtraData notifications, then Authentication indications, are on. */
        fun ready()

        fun received(characteristic: G7Characteristic, bytes: ByteArray)

        fun bonded()

        fun bondFailed()

        /** Android's bond with this device was removed. */
        fun bondLost()

        /** The link is closed, whoever closed it. */
        fun disconnected()
    }
}

/** One connection to a sensor. Its calls run in the order made. */
internal interface SensorLink {
    fun write(characteristic: G7Characteristic, bytes: ByteArray, withResponse: Boolean)

    /** Turns on [characteristic]'s notifications or indications; what arrives comes through [SensorRadio.Listener.received]. */
    fun turnOn(characteristic: G7Characteristic)

    fun createBond()

    fun disconnect()
}
