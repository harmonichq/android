package com.harmonichq.ui.glucose

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.harmonichq.glucose.sensor.PairResult
import com.harmonichq.glucose.sensor.Pairing
import com.harmonichq.glucose.sensor.PairingStage
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.pump.CodeField
import com.harmonichq.ui.pump.CodeLabel
import com.harmonichq.ui.pump.Group
import com.harmonichq.ui.pump.Progress
import com.harmonichq.ui.pump.Step
import com.harmonichq.ui.pump.open

/** The Dexcom G7 app, which holds the sensor's connection until it is stopped. Not yet confirmed on Connor's phone. */
const val DexcomAppPackage = "com.dexcom.g7"

private const val CodeLength = 4

/**
 * Pair sensor, opened from Devices, the Sensor section's Connection: with the Dexcom app installed,
 * the step to stop it; then four boxes for the applicator code. The fourth digit pairs, and the stage and the minutes since pairing began
 * take the boxes' place until it ends. An end other than Paired puts its words in amber over the boxes,
 * keeps the code, and offers one button: Try again, Turn on (Bluetooth) or Open settings (Harmonic's
 * App info). Pairing held for Bluetooth resumes by itself. The page asks for no permission: a
 * permission granted at the app's own prompt is noticed by [GlucoseLink.refresh] on each resume. The
 * minutes are told from [nowMs].
 *
 * The typed code survives a rotation; when the page comes back with no pairing (the process died
 * with it), it starts empty and pairs nothing.
 */
@Composable
fun PairSensorPage(glucose: GlucoseLink, nowMs: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    LifecycleResumeEffect(glucose) {
        glucose.refresh()
        onPauseOrDispose {}
    }
    var code by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) {
        if (glucose.pairing == null && code.length == CodeLength) code = ""
    }
    val pairing = glucose.pairing
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Pair sensor", onBack)
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            val dexcomStep = glucose.dexcomAppInstalled
            if (dexcomStep) {
                Group("On your phone", top = 2.dp)
                HarmonicCard {
                    Step(null, "Stop the Dexcom app", "Tap Force stop", onOpen = { open(context, appInfo(DexcomAppPackage)) })
                }
            }
            val top = if (dexcomStep) 20.dp else 2.dp
            val stage = pairing?.stage
            // How the last pairing ended; none while one runs, and none after Paired, which shows the entry.
            val end = pairing?.result?.takeIf { stage == null }
            val endWords = end?.let { words(it) }
            if (stage != null) {
                CodeLabel("Applicator code", top = top)
                Progress(words(stage), "${minutes(pairing, nowMs)} min")
            } else {
                if (endWords != null) CodeLabel(endWords, amber = true, top = top) else CodeLabel("Applicator code", top = top)
                CodeField(code, long = false, boxes = CodeLength, description = "Applicator code", onChange = {
                    code = it
                    if (it.length == CodeLength) glucose.pair(it)
                })
                val button = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 20.dp)
                when (end) {
                    PairResult.WRONG_CODE, PairResult.NOT_FOUND, PairResult.COULD_NOT_PAIR ->
                        // Backspace can leave fewer than four digits: there is no code to try again then.
                        HarmonicButton("Try again", onClick = { if (code.length == CodeLength) glucose.pair(code) }, modifier = button)
                    PairResult.BLUETOOTH_OFF ->
                        HarmonicButton("Turn on", onClick = { open(context, Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }, modifier = button)
                    PairResult.NO_PERMISSION ->
                        HarmonicButton("Open settings", onClick = { open(context, appInfo(context.packageName)) }, modifier = button)
                    PairResult.PAIRED, null -> {}
                }
            }
        }
    }
}

private fun appInfo(packageName: String) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

private fun minutes(pairing: Pairing, nowMs: Long) = ((nowMs - pairing.startedAtMs) / 60_000L).coerceAtLeast(0)

private fun words(stage: PairingStage) = when (stage) {
    PairingStage.LOOKING -> "Looking for sensor"
    PairingStage.WAITING_FOR_APPROVAL -> "Waiting for approval"
    PairingStage.CHECKING_CODE -> "Checking code"
}

/** An end's amber words in the label's place; none for Paired. */
private fun words(end: PairResult): String? = when (end) {
    PairResult.WRONG_CODE -> "Code didn't work"
    PairResult.NOT_FOUND -> "Sensor not found"
    PairResult.COULD_NOT_PAIR -> "Couldn't pair"
    PairResult.BLUETOOTH_OFF -> "Bluetooth off"
    PairResult.NO_PERMISSION -> "Bluetooth not allowed"
    PairResult.PAIRED -> null
}
