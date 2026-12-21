package com.harmonichq.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Harmonic's colours, from the website's `material.css` and `tokens.css` as the phone
 * pictures (`mockups/now.py`) use them. Dark only: the app has no light theme. The standing
 * notification, which follows the phone's theme, takes [CardPalette.Light] on a light card.
 */
object HarmonicColors {
    /** The screen behind everything. */
    val Canvas = Color(0xFF0F0D0B)
    /** Cards, the bottom bar and the slide-up panel. */
    val Surface = Color(0xFF221E1B)
    /** A secondary button, a field inside a card. */
    val Rail = Color(0xFF2B2622)
    /** Lines between rows, the selected segment, the count badge. */
    val Rule = Color(0xFF3F3833)

    val Ink = Color(0xFFF2EDE2)
    val InkBody = Color(0xFFCFC8BD)
    val Meta = Color(0xFFA49C90)

    /** The one accent: what you can press and what is selected. */
    val Primary = Color(0xFF7AA8E6)
    val OnPrimary = Color(0xFF0D1522)
    /** The pill behind the selected tab's icon. */
    val NavIndicator = Color(0xFF2F4058)
    /** The panel's drag handle. */
    val Handle = Color(0xFF6B6259)
    /** What dims the screen behind the panel. */
    val Scrim = Color(0xAA000000)

    /** Food: meal bolus, logged carbs. */
    val Meal = Color(0xFF86BDBD)
    /** Behind a tinted food action, as NavIndicator is behind Deliver. */
    val MealTint = Color(0xFF263A3A)
    /** Something stopped or is old: no reading, not synced, not connected. */
    val Amber = Color(0xFFD7A75C)

    // Glucose. These stay fixed and are never shifted toward the wallpaper.
    val GlucoseVeryLow = Color(0xFFCC3D44)
    val GlucoseLow = Color(0xFFEE6457)
    val GlucoseInRange = Color(0xFF7EC476)
    val GlucoseHigh = Color(0xFFEFCF4C)
    val GlucoseVeryHigh = Color(0xFFF08A3C)

    /** The trend arrow and line when in range, as Now draws them. */
    val InRangeLine = Color(0xFF9BD98F)
    /** Text on a red fill: the "!" badge, Cancel bolus. */
    val OnLow = Color(0xFF1F0A08)
}

/**
 * The colours words and glucose take on a card: Now's own, on its dark screens, and their partners
 * for a light card, where the standing notification follows the phone's light theme. Each light
 * colour keeps its dark partner's hue; words are at least 4.5:1 and chart marks at least 3:1
 * against white and Android 17's light notification cards (#E4E4ED to #DADBE5).
 */
class CardPalette(
    val ink: Color,
    val meta: Color,
    val amber: Color,
    val glucoseLow: Color,
    val glucoseHigh: Color,
    /** The trend arrow and the chart's in-range readings. */
    val inRangeLine: Color,
    /** The chart's 70 and 180 lines. */
    val targetLine: Color,
) {
    companion object {
        val Dark = CardPalette(
            ink = HarmonicColors.Ink,
            meta = HarmonicColors.Meta,
            amber = HarmonicColors.Amber,
            glucoseLow = HarmonicColors.GlucoseLow,
            glucoseHigh = HarmonicColors.GlucoseHigh,
            inRangeLine = HarmonicColors.InRangeLine,
            targetLine = HarmonicColors.GlucoseInRange.copy(alpha = 0.6f),
        )
        val Light = CardPalette(
            ink = Color(0xFF1F1B17),
            meta = Color(0xFF625B50),
            amber = Color(0xFF7A561D),
            glucoseLow = Color(0xFFB3261A),
            glucoseHigh = Color(0xFF6E5A09),
            inRangeLine = Color(0xFF2F6A24),
            targetLine = Color(0xFF3F7F38),
        )
    }
}
