package com.harmonichq.ui.glucose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.NewestReadings
import com.harmonichq.glucose.Trend
import com.harmonichq.glucose.sensor.Pairing
import com.harmonichq.glucose.sensor.SensorState
import com.harmonichq.ui.dexcom.DexcomAccount

/**
 * Glucose's sources for tests: it shows what it is told and records what the screens ask of it.
 * No sensor, phone or pump is reached, and every reading and code is made up.
 */
class FakeGlucose(
    newest: NewestReadings = NewestReadings(null, null, null),
    sensor: SensorState? = SensorState.OFF,
    sensorLastReadingAtMs: Long? = null,
    pairing: Pairing? = null,
    dexcomAppInstalled: Boolean = true,
) : GlucoseLink {
    override var newest by mutableStateOf(newest)
    override var sensor by mutableStateOf(sensor)
    override var sensorLastReadingAtMs by mutableStateOf(sensorLastReadingAtMs)
    override var pairing by mutableStateOf(pairing)
    override var dexcomAppInstalled by mutableStateOf(dexcomAppInstalled)
    val pairs = mutableListOf<String>()
    var stops = 0
    var forgets = 0
    var refreshes = 0

    override fun refresh() { refreshes++ }
    override fun pair(code: String) { pairs += code }
    override fun stopPairing() { stops++ }
    override fun forgetSensor() { forgets++ }

    companion object {
        /** A made-up applicator code: no real sensor's. */
        const val CODE = "4172"

        /** A made-up reading taken [minutesAgo] before [nowMs]. */
        fun reading(nowMs: Long, minutesAgo: Long, mgdl: Int = 142) = GlucoseReading(nowMs - minutesAgo * 60_000L, mgdl, Trend.FLAT)

        /**
         * The newest readings with Share's the Dexcom account's own last reading (none unless it is signed
         * in with one), so Settings' Dexcom Share row and Devices' Current source never disagree; [current] is the newest of
         * [pump], [sensor] and Share's.
         */
        fun newest(dexcom: DexcomAccount, pump: GlucoseReading? = null, sensor: GlucoseReading? = null): NewestReadings {
            val share = (dexcom as? DexcomAccount.SignedIn)?.lastReading?.let { GlucoseReading(it.toEpochMilli(), 142, Trend.FLAT) }
            return NewestReadings(pump, share, listOfNotNull(pump, share, sensor).maxByOrNull { it.timeMs })
        }
    }
}
