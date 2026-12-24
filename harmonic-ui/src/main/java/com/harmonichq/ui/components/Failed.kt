package com.harmonichq.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/** An answer that is not in the history: what he was asked, or decided on, is as it was. */
const val NOT_SAVED = "Couldn't save"

/** What could not be done, amber, under what he tapped. */
@Composable
internal fun Failed(words: String, modifier: Modifier = Modifier) =
    Text(words, style = HarmonicType.Secondary.copy(color = HarmonicColors.Amber), textAlign = TextAlign.Center, modifier = modifier.padding(top = 12.dp).fillMaxWidth())
