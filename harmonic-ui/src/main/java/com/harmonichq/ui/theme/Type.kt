package com.harmonichq.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.R

// Nothing here may read Theme.kt, which is made from these styles: the status notification loads them before any screen does, and the
// theme would then be made with none (#377).

/** Inter, the website's only typeface. The latin subset, cut to four static weights. */
val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

private fun inter(size: Int, weight: FontWeight, color: Color = HarmonicColors.Ink) = TextStyle(
    fontFamily = Inter,
    fontWeight = weight,
    fontSize = size.sp,
    color = color,
    // Numbers line up in columns, as on the website.
    fontFeatureSettings = "tnum",
)

/** The type steps the pictures use. */
object HarmonicType {
    /** A screen's title in the top bar. */
    val Title = inter(22, FontWeight.SemiBold)
    /** A panel's title. */
    val PanelTitle = inter(20, FontWeight.SemiBold)
    /** A row, a button. */
    val Body = inter(17, FontWeight.Normal)
    /** A button's words, in the button's own content colour. */
    val Button = inter(17, FontWeight.SemiBold, Color.Unspecified)
    /** A row's value, its age. */
    val Secondary = inter(15, FontWeight.Normal, HarmonicColors.Meta)
    /** A cell's label. */
    val Label = inter(12, FontWeight.Normal, HarmonicColors.Meta)
    /** A tab's name. */
    val Tab = inter(12, FontWeight.Medium, HarmonicColors.Meta)
}
