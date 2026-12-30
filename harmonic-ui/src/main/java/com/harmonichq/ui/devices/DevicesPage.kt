package com.harmonichq.ui.devices

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.glucose.GlucoseLink
import com.harmonichq.ui.glucose.SensorSection
import com.harmonichq.ui.glucose.currentSource
import com.harmonichq.ui.pump.Group
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.pump.PumpSection
import com.harmonichq.ui.settings.Service
import java.time.Instant

/**
 * Devices, opened from Settings and from Home's reading: the things he wears, each with its state and its way into pairing. From the top,
 * Current source (where Now's reading came from, not tappable); the Sensor section, whose Connection
 * opens [onPairSensor]; and the Pump section, whose Connection opens [onPairPump]. Back is
 * [onBack]. Every age on it is told from [now], Now's clock.
 */
@Composable
fun DevicesPage(
    pump: PumpLink,
    glucose: GlucoseLink,
    now: Instant,
    onBack: () -> Unit,
    onPairPump: () -> Unit,
    onPairSensor: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Devices", onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
        ) {
            HarmonicCard {
                Service("Current source", glucose.newest.currentSource(now.toEpochMilli()), onClick = null, divider = false)
            }
            Group("Sensor", top = 20.dp)
            SensorSection(glucose, pump.status, now, onPairSensor)
            Group("Pump", top = 20.dp)
            PumpSection(pump, now, onPairPump)
        }
    }
}
