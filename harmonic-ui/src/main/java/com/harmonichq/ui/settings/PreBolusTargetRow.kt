package com.harmonichq.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.components.noAutofill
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
 * Settings' Pre-bolus target row, typed in place in mg/dL: it opens no page (#310). A tap anywhere on the
 * row picks out the number, so that typing replaces it. A value in [PreBolusTargetLink.RANGE] is kept as he
 * types. While any other stands there, the range says so in amber and the target stays as it was; Done, or
 * leaving the field, brings it back.
 */
@Composable
internal fun PreBolusTargetRow(link: PreBolusTargetLink, divider: Boolean) {
    var field by remember { mutableStateOf(TextFieldValue(link.target.toString())) }
    var focused by remember { mutableStateOf(false) }
    // The tap that opens the keyboard also asks for the caret where it fell: the number stays picked out.
    var opening by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.clickable(remember { MutableInteractionSource() }, indication = null) {
        // The field can still have the focus with its keyboard hidden: a tap picks the number out again.
        if (focused) field = field.copy(selection = TextRange(0, field.text.length)) else focus.requestFocus()
        opening = false // a tap beside the number asks for no caret
        keyboard?.show()
    }) {
        if (divider) HorizontalDivider(Modifier.padding(start = 16.dp, end = 14.dp), thickness = 1.dp, color = HarmonicColors.Rule)
        Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 16.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Pre-bolus target", style = HarmonicType.Body)
                if (field.text.toIntOrNull() !in PreBolusTargetLink.RANGE) Text(
                    "${PreBolusTargetLink.RANGE.first} to ${PreBolusTargetLink.RANGE.last}",
                    style = HarmonicType.Secondary.copy(fontWeight = FontWeight.Medium, color = HarmonicColors.Amber),
                )
            }
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier.height(40.dp).background(HarmonicColors.Rail, shape)
                    .border(if (focused) 2.dp else 1.dp, if (focused) HarmonicColors.Primary else HarmonicColors.Handle, shape)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = field,
                    onValueChange = { t ->
                        if (opening) { opening = false; if (t.text == field.text) return@BasicTextField }
                        val v = t.text.filter(Char::isDigit).take(3)
                        field = if (v == t.text) t else TextFieldValue(v, TextRange(v.length))
                        v.toIntOrNull()?.takeIf { it in PreBolusTargetLink.RANGE }?.let(link::set)
                    },
                    modifier = Modifier.width(IntrinsicSize.Min).noAutofill().focusRequester(focus).onFocusChanged {
                        if (it.isFocused != focused) {
                            focused = it.isFocused
                            opening = focused
                            val kept = link.target.toString()
                            field = TextFieldValue(kept, if (focused) TextRange(0, kept.length) else TextRange(kept.length))
                        }
                    }.semantics { contentDescription = "Pre-bolus target" },
                    textStyle = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold),
                    cursorBrush = SolidColor(HarmonicColors.Primary),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { manager.clearFocus() }),
                )
                Text(" mg/dL", style = HarmonicType.Secondary)
            }
        }
    }
}
