package com.harmonichq.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.noAutofill
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/** Settings' link to the pre-bolus target (#54): mg/dL, 80 until he changes it. [target] is read during composition: back it with Compose state. */
interface PreBolusTargetLink {
    val target: Int
    fun set(mgdl: Int)

    companion object {
        /** The targets he may set, in mg/dL: 180 is the chart's top line. */
        val RANGE = 70..180
    }
}

/**
 * Settings → Pre-bolus target: one row, the target typed in mg/dL. A value in
 * [PreBolusTargetLink.RANGE] is kept as he types. While any other stands there, the range says so in amber,
 * the target stays as it was, and Done brings it back.
 */
@Composable
fun PreBolusTargetPage(link: PreBolusTargetLink, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Pre-bolus target", onBack)
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HarmonicCard {
                Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 16.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    val start = link.target.toString()
                    var field by remember { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
                    Column(Modifier.weight(1f)) {
                        Text("Pre-bolus target", style = HarmonicType.Body)
                        if (field.text.toIntOrNull() !in PreBolusTargetLink.RANGE) Text(
                            "${PreBolusTargetLink.RANGE.first} to ${PreBolusTargetLink.RANGE.last}",
                            style = HarmonicType.Secondary.copy(fontWeight = FontWeight.Medium, color = HarmonicColors.Amber),
                        )
                    }
                    BasicTextField(
                        value = field,
                        onValueChange = { t ->
                            val v = t.text.filter(Char::isDigit).take(3)
                            field = if (v == t.text) t else TextFieldValue(v, TextRange(v.length))
                            v.toIntOrNull()?.takeIf { it in PreBolusTargetLink.RANGE }?.let(link::set)
                        },
                        modifier = Modifier.width(IntrinsicSize.Min).noAutofill().semantics { contentDescription = "Pre-bolus target" },
                        textStyle = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold),
                        cursorBrush = SolidColor(HarmonicColors.Primary),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            link.target.toString().let { field = TextFieldValue(it, TextRange(it.length)) }
                            defaultKeyboardAction(ImeAction.Done)
                        }),
                    )
                    Text(" mg/dL", style = HarmonicType.Body.copy(fontSize = 15.sp, color = HarmonicColors.Meta))
                }
            }
        }
    }
}
