package com.harmonichq.ui.pump

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.noAutofill
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/** The Tandem t:slim mobile app, which holds the pump's one phone connection until it is stopped. */
internal const val TslimAppPackage = "com.tandemdiabetes.tconnect"

private const val ShortCode = 6
private const val LongCode = 16

/**
 * Before you pair: stop the t:slim app, unpair the pump on the phone and on the pump, then Next.
 * Each Open goes to the Android settings page where he does that step.
 */
@Composable
fun BeforeYouPairPage(onBack: () -> Unit, onNext: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Before you pair", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Group("On your phone", top = 2.dp)
            HarmonicCard {
                Step(1, "Stop the t:slim app", "Tap Force stop", onOpen = { openTslimApp(context) })
                Step(2, "Unpair the pump", "Bluetooth settings", onOpen = { open(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }, divider = true)
            }
            Group("On your pump", top = 20.dp)
            HarmonicCard {
                Step(3, "Tap Unpair Device", "Options, Device Settings, Bluetooth Settings")
            }
            HarmonicButton("Next", onClick = onNext, modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 20.dp))
        }
    }
}

/**
 * Pair pump: the steps on the pump, then the code. Six boxes take the 6-digit code; the link
 * under them swaps to one wide field for the 16-character code, split in fours as he types.
 * The last character sends the code: "Connecting" takes the boxes' place until [pairing] moves on.
 * "Code didn't work" clears the boxes for another try. "Couldn't connect" clears them too, for a
 * new code of either kind, and offers Try again with the last one.
 */
@Composable
fun PairPumpPage(
    pairing: Pairing,
    onBack: () -> Unit,
    onCode: (code: String, long: Boolean) -> Unit,
    onTryAgain: () -> Unit,
) {
    var long by rememberSaveable { mutableStateOf(false) }
    var code by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(pairing) {
        if (pairing == Pairing.CodeDidNotWork || pairing == Pairing.CouldNotConnect) code = ""
    }
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Pair pump", onBack)
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Group("On your pump", top = 2.dp)
            HarmonicCard {
                Step(1, "Options, Device Settings, Bluetooth Settings")
                Step(2, "Turn on Mobile Connection", divider = true)
                Step(3, "Tap Pair Device", divider = true)
            }
            when (pairing) {
                Pairing.CodeDidNotWork -> CodeLabel("Code didn't work", amber = true)
                Pairing.CouldNotConnect -> CodeLabel("Couldn't connect", amber = true)
                else -> CodeLabel("Code")
            }
            when (pairing) {
                Pairing.Connecting -> Progress("Connecting")
                else -> {
                    CodeField(code, long, boxes = ShortCode, onChange = {
                        code = it
                        if (it.length == if (long) LongCode else ShortCode) onCode(it, long)
                    })
                    TextButton(
                        onClick = { long = !long; code = "" },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(48.dp),
                    ) {
                        Text(
                            if (long) "6-digit code" else "16-character code",
                            style = HarmonicType.Secondary.copy(color = HarmonicColors.Primary, fontWeight = FontWeight.SemiBold),
                        )
                    }
                    if (pairing == Pairing.CouldNotConnect) {
                        HarmonicButton("Try again", onClick = onTryAgain, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp))
                    }
                }
            }
        }
    }
}

/**
 * [text], such as "Connecting", with a spinner, in the boxes' place, and the [minutes] it has taken
 * in grey when given. No button: success moves on by itself.
 */
@Composable
internal fun Progress(text: String, minutes: String? = null) {
    Row(
        Modifier.fillMaxWidth().height(60.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(color = HarmonicColors.Primary, trackColor = HarmonicColors.Rule, strokeWidth = 3.dp, modifier = Modifier.size(24.dp))
        Text(text, style = HarmonicType.Body)
        if (minutes != null) Text(minutes, style = HarmonicType.Secondary)
    }
}

/**
 * The code: [boxes] boxes for digits, or one wide field for the 16-character code. The box the next
 * digit goes in is outlined in Primary; with every box filled, the last one is. [description] names
 * the field to a screen reader.
 */
@Composable
internal fun CodeField(code: String, long: Boolean, boxes: Int, description: String = "Code", onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(long) { runCatching { focus.requestFocus() } }
    val max = if (long) LongCode else boxes
    BasicTextField(
        value = code,
        onValueChange = { typed ->
            val kept = typed.filter { if (long) it.isLetterOrDigit() && it.code < 128 else it.isDigit() }.take(max)
            if (kept != code) onChange(kept)
        },
        singleLine = true,
        cursorBrush = SolidColor(HarmonicColors.Primary),
        keyboardOptions = if (long) {
            KeyboardOptions(keyboardType = KeyboardType.Ascii, capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false)
        } else {
            KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
        },
        modifier = Modifier.fillMaxWidth().focusRequester(focus).noAutofill().semantics { contentDescription = description },
        decorationBox = {
            if (long) {
                Box(
                    Modifier.fillMaxWidth().height(60.dp)
                        .background(HarmonicColors.Rail, RoundedCornerShape(12.dp))
                        .border(2.dp, HarmonicColors.Primary, RoundedCornerShape(12.dp))
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(code.chunked(4).joinToString(" "), style = HarmonicType.Title.copy(fontSize = 22.sp, letterSpacing = 1.sp))
                        if (code.length < max) Caret()
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(boxes) { i ->
                        val active = i == code.length || (code.length == boxes && i == boxes - 1)
                        Box(
                            Modifier.weight(1f).height(60.dp)
                                .background(HarmonicColors.Rail, RoundedCornerShape(12.dp))
                                .border(2.dp, if (active) HarmonicColors.Primary else HarmonicColors.Rule, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                i < code.length -> Text(code[i].toString(), style = HarmonicType.Title.copy(fontSize = 28.sp))
                                i == code.length -> Caret()
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun Caret() = Box(Modifier.padding(start = 2.dp).width(2.dp).height(28.dp).background(HarmonicColors.Primary))

/** The code's grey label, or in its place why the last try ended, in amber. */
@Composable
internal fun CodeLabel(text: String, amber: Boolean = false, top: Dp = 20.dp) {
    Text(
        text,
        style = if (amber) HarmonicType.Secondary.copy(color = HarmonicColors.Amber, fontWeight = FontWeight.Medium) else HarmonicType.Secondary,
        modifier = Modifier.padding(top = top, bottom = 8.dp),
    )
}

/** A grey heading over a card of steps. */
@Composable
internal fun Group(text: String, top: Dp) {
    Text(text, style = HarmonicType.Secondary, modifier = Modifier.padding(top = top, bottom = 8.dp))
}

/**
 * One step: its number, what to do, where, and an Open button when the phone can take him there. A
 * step with no [n] is the only one and draws no number.
 */
@Composable
internal fun Step(n: Int?, title: String, where: String? = null, onOpen: (() -> Unit)? = null, divider: Boolean = false) {
    if (divider) HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 1.dp, color = HarmonicColors.Rule)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (where != null) 14.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (n != null) {
            Text(
                n.toString(),
                style = HarmonicType.Body.copy(fontSize = 16.sp, lineHeight = 22.sp, color = HarmonicColors.Primary, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.width(10.dp).align(Alignment.Top),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = HarmonicType.Body.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = if (where != null) FontWeight.Medium else FontWeight.Normal))
            if (where != null) {
                Spacer(Modifier.height(2.dp))
                Text(where, style = HarmonicType.Secondary.copy(fontSize = 14.sp, lineHeight = 20.sp))
            }
        }
        if (onOpen != null) {
            // Smaller than a screen's button: 48 dp, 14 dp corners, Inter 15 semibold, as the picture draws it.
            Button(
                onClick = onOpen,
                modifier = Modifier.height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = HarmonicColors.Rule, contentColor = HarmonicColors.Ink),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Text("Open", style = HarmonicType.Button.copy(fontSize = 15.sp))
            }
        }
    }
}

/** The t:slim app's App info page, where Force stop is; the app list when it is not installed. */
private fun openTslimApp(context: Context) {
    val installed = try {
        context.packageManager.getPackageInfo(TslimAppPackage, 0); true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
    open(
        context,
        if (installed) Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", TslimAppPackage, null))
        else Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS),
    )
}

internal fun open(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
