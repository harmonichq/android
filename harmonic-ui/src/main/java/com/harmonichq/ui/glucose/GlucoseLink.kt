package com.harmonichq.ui.glucose

import com.harmonichq.glucose.NewestReadings
import com.harmonichq.glucose.sensor.Pairing
import com.harmonichq.glucose.sensor.SensorState
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.settings.ServiceState

/**
 * Where glucose comes from, as Harmonic's screens see it: each source's newest reading, the phone's
 * own link to the sensor, and pairing or forgetting the sensor.
 *
 * The app's implementation reads `harmonic-glucose`, which keeps the readings and the paired sensor;
 * the screens never hold them. Every property is read during composition, so an implementation backs
 * them with Compose state for the screens to follow them.
 */
interface GlucoseLink {
    /** The newest pump and Dexcom Share readings, and the newest of any source. */
    val newest: NewestReadings

    /** The sensor link's state; null until the link has loaded, just after the app starts. */
    val sensor: SensorState?

    /** When the paired sensor's last reading was taken, by the phone's clock; null with none, and until the link has loaded. */
    val sensorLastReadingAtMs: Long?

    /** The running or last pairing; null when none has run. */
    val pairing: Pairing?

    /** The Dexcom G7 app is installed, so Pair sensor asks him to stop it first. */
    val dexcomAppInstalled: Boolean

    /** Reads the newest readings and the Dexcom app again, and notices a Bluetooth permission granted since. */
    fun refresh()

    /** Pairs the sensor whose applicator code is [code], four digits. */
    fun pair(code: String)

    /** Stops the running pairing, leaving any earlier sensor paired. */
    fun stopPairing()

    /** Drops the paired sensor: the phone stops reading it. */
    fun forgetSensor()

    /**
     * No glucose wired up, for a screen drawn without one: no readings, the sensor link not loaded,
     * no pairing and no Dexcom app; every call does nothing. Devices always draws its Sensor section.
     */
    object None : GlucoseLink {
        override val newest = NewestReadings(pump = null, share = null, current = null)
        override val sensor: SensorState? = null
        override val sensorLastReadingAtMs: Long? = null
        override val pairing: Pairing? = null
        override val dexcomAppInstalled = false
        override fun refresh() {}
        override fun pair(code: String) {}
        override fun stopPairing() {}
        override fun forgetSensor() {}
    }
}

/**
 * Current source, as Devices says it: the source of the newest reading
 * in grey, or amber "No reading" while Now shows No reading (none, or none for [NowModel.NONE_AFTER_MS]
 * at Now's clock, [nowMs]).
 */
internal fun NewestReadings.currentSource(nowMs: Long): ServiceState {
    val reading = current
    if (reading == null || nowMs - reading.timeMs > NowModel.NONE_AFTER_MS) return ServiceState.Stopped("No reading")
    return ServiceState.Working(
        when (reading.timeMs) {
            pump?.timeMs -> "Pump"
            share?.timeMs -> "Dexcom Share"
            else -> "Sensor"
        },
    )
}
