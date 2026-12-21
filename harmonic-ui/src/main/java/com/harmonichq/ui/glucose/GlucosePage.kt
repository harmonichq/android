package com.harmonichq.ui.glucose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.sensor.SensorState
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.ConfirmDialog
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.dexcom.DexcomAccount
import com.harmonichq.ui.dexcom.DexcomLink
import com.harmonichq.ui.dexcom.settingsState
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.pump.ago
import com.harmonichq.ui.settings.ServiceState
import com.harmonichq.ui.settings.Service
import java.time.Duration
import java.time.Instant

/**
 * Glucose, opened from Settings and from Now's reading: Current source, then Pump, Sensor and Dexcom
 * Share, then Pair sensor and Forget sensor. Pump opens [onPump] and Dexcom Share, shown when [dexcom]
 * is not null, opens [onDexcomShare]. Pair sensor, offered unless the build has no G7 keys, opens
 * [onPairSensor]; Forget sensor, offered while a sensor is paired, asks first. Until the sensor link
 * has loaded the Sensor row is empty and neither is offered. Ages are told from [now]; the sources are
 * read again each time the page comes back.
 */
@Composable
fun GlucosePage(
    glucose: GlucoseLink,
    dexcom: DexcomLink?,
    pump: PumpLink,
    now: Instant,
    onBack: () -> Unit,
    onPump: () -> Unit,
    onDexcomShare: () -> Unit,
    onPairSensor: () -> Unit,
) {
    LifecycleResumeEffect(glucose) {
        glucose.refresh()
        onPauseOrDispose {}
    }
    var forgetting by rememberSaveable { mutableStateOf(false) }
    val newest = glucose.newest
    val sensor = glucose.sensor
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Glucose", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp)) {
            HarmonicCard {
                Service("Current source", newest.currentSource(now.toEpochMilli()), onClick = null, divider = false)
                Service(
                    "Pump",
                    if (!pump.status.connected) ServiceState.Stopped("Not connected") else ServiceState.Working(newest.pump?.let { age(it, now) } ?: "None yet"),
                    onClick = onPump,
                    divider = true,
                )
                Service("Sensor", sensorState(sensor, glucose.sensorLastReadingAtMs, now), onClick = null, divider = true)
                if (dexcom != null) Service("Dexcom Share", dexcom.account.shareState(now), onClick = onDexcomShare, divider = true)
            }
            if (sensor != null && sensor != SensorState.NO_KEYS) {
                HarmonicButton("Pair sensor", onClick = onPairSensor, modifier = Modifier.fillMaxWidth().padding(top = 20.dp))
                if (sensor != SensorState.OFF) {
                    HarmonicButton(
                        "Forget sensor",
                        onClick = { forgetting = true },
                        kind = ButtonKind.Secondary,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                }
            }
        }
    }
    if (forgetting) {
        ConfirmDialog(
            title = "Forget sensor",
            confirm = "Forget",
            onConfirm = { glucose.forgetSensor(); forgetting = false },
            onDismiss = { forgetting = false },
        )
    }
}

private fun age(reading: GlucoseReading, now: Instant) = ago(Duration.between(Instant.ofEpochMilli(reading.timeMs), now).coerceAtLeast(Duration.ZERO))

/**
 * The Sensor row: the paired sensor's last reading's age, or what stops the link; null, an empty row,
 * until the link has loaded. A last reading after [now], which only a phone clock moved back gives,
 * reads "0 min ago".
 */
private fun sensorState(state: SensorState?, lastReadingAtMs: Long?, now: Instant): ServiceState? = when (state) {
    null -> null
    SensorState.NO_KEYS -> ServiceState.Working("No keys")
    SensorState.OFF -> ServiceState.Working("Off")
    SensorState.PAIRED -> ServiceState.Working(
        lastReadingAtMs?.let { ago(Duration.ofMillis(now.toEpochMilli() - it).coerceAtLeast(Duration.ZERO)) } ?: "None yet",
    )
    SensorState.WARMING_UP -> ServiceState.Working("Warming up")
    SensorState.NOT_FOUND -> ServiceState.Stopped("Sensor not found")
    SensorState.ENDED -> ServiceState.Stopped("Sensor ended")
    SensorState.COULD_NOT_CONNECT -> ServiceState.Stopped("Couldn't connect")
    SensorState.BLUETOOTH_OFF -> ServiceState.Stopped("Bluetooth off")
    SensorState.NO_PERMISSION -> ServiceState.Stopped("Bluetooth not allowed")
}

/** The Dexcom Share row: grey "None yet" while signed in with no reading yet and readings not stopped; otherwise the Dexcom account's own words. */
private fun DexcomAccount.shareState(now: Instant): ServiceState =
    if (this is DexcomAccount.SignedIn && lastReading == null && !readingsStopped) ServiceState.Working("None yet") else settingsState(now)
