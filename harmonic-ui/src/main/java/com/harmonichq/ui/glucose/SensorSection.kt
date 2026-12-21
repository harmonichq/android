package com.harmonichq.ui.glucose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.harmonichq.glucose.sensor.SensorState
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.ConfirmDialog
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.pump.ago
import com.harmonichq.ui.pump.left
import com.harmonichq.ui.settings.Service
import com.harmonichq.ui.settings.ServiceState
import com.harmonichq.ui.theme.HarmonicColors
import java.time.Duration
import java.time.Instant

/**
 * Devices' Sensor section, one card: Connection, the phone's link to the sensor, opening
 * [onPairSensor] in every state but No keys and empty until the link has loaded; Session, the time
 * left in the pump's sensor session, shown once the pump has served it and grey while the pump is
 * not connected; and Forget sensor while a sensor is paired, which asks first. Ages are told from
 * [now]; the sources are read again each time the page comes back.
 */
@Composable
internal fun SensorSection(glucose: GlucoseLink, pump: PumpStatus, now: Instant, onPairSensor: () -> Unit) {
    LifecycleResumeEffect(glucose) {
        glucose.refresh()
        onPauseOrDispose {}
    }
    var forgetting by rememberSaveable { mutableStateOf(false) }
    val sensor = glucose.sensor
    val ends = pump.sensorEnds
    val forgettable = sensor != null && sensor != SensorState.NO_KEYS && sensor != SensorState.OFF
    HarmonicCard {
        Service(
            "Connection",
            sensorState(sensor, glucose.sensorLastReadingAtMs, now),
            onClick = onPairSensor.takeIf { sensor != null && sensor != SensorState.NO_KEYS },
            divider = false,
            spokenName = "Sensor connection",
        )
        if (ends != null) {
            CardRow(
                "Session",
                onClick = null,
                value = left(Duration.between(now, ends)),
                divider = true,
                nameColor = if (pump.connected) HarmonicColors.Ink else HarmonicColors.Meta,
            )
        }
        if (forgettable) CardRow("Forget sensor", onClick = { forgetting = true }, divider = true, act = true)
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

/**
 * The Connection row: the paired sensor's last reading's age, or what stops the link; null, an empty row,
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
