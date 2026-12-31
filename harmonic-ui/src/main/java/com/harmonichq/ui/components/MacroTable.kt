package com.harmonichq.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.theme.HarmonicType
import java.util.Locale

/** A column of the table of a meal's foods: its [name], and how a figure in it is [said] to a screen reader. */
private class MacroColumn(val name: String, val said: String, val unit: String, val width: Dp)

private val COLUMNS = listOf(MacroColumn("Cal", "calories", "", 43.dp), MacroColumn("Carbs", "g carbs", "\u00a0g", 48.dp), MacroColumn("Protein", "g protein", "\u00a0g", 48.dp), MacroColumn("Fat", "g fat", "\u00a0g", 42.dp))

/** The top of the table of a meal's foods, on Meal and on Food: the columns' names over the meal's [total]. */
@Composable
internal fun MacroTotal(total: List<Int?>?) = Column {
    Row {
        Spacer(Modifier.weight(1f))
        for (column in COLUMNS) Text(column.name, style = HarmonicType.Label, textAlign = TextAlign.End, maxLines = 1, softWrap = false, modifier = Modifier.width(column.width))
    }
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Total", style = HarmonicType.Secondary, modifier = Modifier.weight(1f))
        MacroFigures(total, FontWeight.Bold)
    }
}

/** The end of a row of that table: calories, carbs, protein and fat, with a dash for each that is not known. */
@Composable
internal fun MacroFigures(of: List<Int?>?, weight: FontWeight = FontWeight.Normal) = Row {
    COLUMNS.forEachIndexed { i, column ->
        val figure = of?.get(i)?.let { String.format(Locale.US, "%,d", it) }
        Text(
            if (figure == null) "–" else figure + column.unit, style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = weight), textAlign = TextAlign.End, maxLines = 1, softWrap = false,
            modifier = Modifier.width(column.width).semantics { contentDescription = if (figure == null) "${column.said.removePrefix("g ").replaceFirstChar(Char::uppercase)} not known" else "$figure ${column.said}" },
        )
    }
}
