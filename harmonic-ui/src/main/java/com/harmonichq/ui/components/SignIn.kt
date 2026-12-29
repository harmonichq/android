package com.harmonichq.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/**
 * An account's sign-in, as the Dexcom page locked it: [nameLabel] and Password, then Sign in. When
 * the service refused the last sign-in, its amber [refused] words sit over the boxes, the name is
 * kept, and the password is emptied and its box highlighted. [name] is what the name box starts
 * with. Sign in sends the trimmed name and the password, once both are filled and no sign-in is
 * under way. Without a [nameLabel] there is only the secret, and [onSignIn] gets no name. Another service's form has its own [secretLabel], [action] and [nameKeyboard], and with
 * [keepsSecret] a refusal leaves both boxes as they were.
 */
@Composable
fun SignInForm(
    nameLabel: String?,
    name: String,
    refused: String?,
    signingIn: Boolean,
    onSignIn: (name: String, password: String) -> Unit,
    secretLabel: String = "Password",
    action: String = "Sign in",
    nameKeyboard: KeyboardType = KeyboardType.Email,
    keepsSecret: Boolean = false,
) {
    val stopped = refused != null
    // Neither is saved into the activity's state: what he types lives only as long as this page.
    var typedName by remember(name) { mutableStateOf(name) }
    var password by remember { mutableStateOf("") }
    val passwordFocus = remember { FocusRequester() }
    // Set when he taps Sign in, so each refusal empties the password, even one the service gives
    // again before the page has redrawn.
    var sent by remember { mutableStateOf(false) }
    LaunchedEffect(stopped, signingIn, sent) {
        if (signingIn) return@LaunchedEffect
        if (stopped && !keepsSecret) {
            password = ""
            runCatching { passwordFocus.requestFocus() }
        }
        sent = false
    }
    val signIn = {
        if ((nameLabel == null || typedName.isNotBlank()) && password.isNotEmpty() && !signingIn) {
            onSignIn(typedName.trim(), password)
            sent = true
        }
    }
    if (refused != null) AmberWords(refused)
    if (nameLabel != null) Field(nameLabel, typedName, onChange = { typedName = it }, keyboard = KeyboardOptions(keyboardType = nameKeyboard, autoCorrectEnabled = false, imeAction = ImeAction.Next))
    Field(
        secretLabel,
        password,
        onChange = { password = it },
        keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        onDone = { signIn() },
        hidden = true,
        highlight = stopped && password.isEmpty(),
        modifier = Modifier.focusRequester(passwordFocus),
    )
    HarmonicButton(action, onClick = signIn, enabled = !signingIn, modifier = Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 20.dp))
}

/** Amber words at the top of a page, saying what stopped: a refused sign-in, or a failed upload. */
@Composable
fun AmberWords(words: String) {
    Text(
        words,
        style = HarmonicType.Secondary.copy(color = HarmonicColors.Amber, fontWeight = FontWeight.Medium),
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** A grey label over a box, 56 dp, outlined blue while he types in it or when it needs him. */
@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    keyboard: KeyboardOptions,
    modifier: Modifier = Modifier,
    onDone: () -> Unit = {},
    hidden: Boolean = false,
    highlight: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    Text(label, style = HarmonicType.Secondary, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = HarmonicType.Body,
        cursorBrush = SolidColor(HarmonicColors.Primary),
        keyboardOptions = keyboard,
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().height(56.dp)
                    .background(HarmonicColors.Rail, RoundedCornerShape(12.dp))
                    .border(2.dp, if (focused || highlight) HarmonicColors.Primary else HarmonicColors.Rule, RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) { inner() }
        },
    )
}
