package com.harmonichq.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Harmonic's colours, from the website's `material.css` and `tokens.css` as the phone
 * pictures (`mockups/now.py`) use them. Dark only: the app has no light theme. The standing
 * notification, which follows the phone's theme, takes [CardPalette.Dark] or [CardPalette.Light].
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
    /** What a food's calories are from (#431). Protein is a duller blue than [Primary], which means a tap. */
    val Protein = Color(0xFF6F93C8)
    val Carbs = Meal
    val Fat = Meta
    /** Behind the buttons on Now's card: Deliver on a suggestion, and Log on Carbs needed. */
    val DeliverTint = Color(0xFF1E3257)
    val LogTint = Color(0xFF17393A)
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

/** Dexcom's G7 yellow and red, which the notification uses for high and low (Connor, 2026-12-21). */
private val DexcomYellow = Color(0xFFFFCC3D)
private val DexcomRed = Color(0xFFD5272F)

/**
 * The colours words and glucose take: [Now]'s, on its dark screens, and the standing notification's
 * on a dark card ([Dark]) and a light one ([Light]), as it follows the phone's theme. The
 * notification takes Dexcom's G7 colours (Connor, 2026-12-21): yellow for high, red for low and
 * green for in range in the chart; a high or low number sits on a filled chip ([HighChip],
 * [LowChip]) as Dexcom draws it, and an in-range number is plain [ink]; warning words are [ink]
 * after a yellow [Warning] dot. Yellow is never text on a light card.
 */
class CardPalette(
    val ink: Color,
    val meta: Color,
    val glucoseLow: Color,
    val glucoseHigh: Color,
    /** The chart's in-range readings, and on Now its trend arrow. */
    val inRangeLine: Color,
    /** The chart's 70 and 180 lines. */
    val targetLine: Color,
    /** A thin ring round each high dot, where yellow alone is faint on the card; none on a dark card. */
    val highOutline: Color? = null,
) {
    companion object {
        /** Now's own colours. */
        val Now = CardPalette(
            ink = HarmonicColors.Ink,
            meta = HarmonicColors.Meta,
            glucoseLow = HarmonicColors.GlucoseLow,
            glucoseHigh = HarmonicColors.GlucoseHigh,
            inRangeLine = HarmonicColors.InRangeLine,
            targetLine = HarmonicColors.GlucoseInRange.copy(alpha = 0.6f),
        )

        /** The notification on a dark card: Dexcom's yellow, bright red and bright green. */
        val Dark = CardPalette(
            ink = HarmonicColors.Ink,
            meta = HarmonicColors.Meta,
            glucoseLow = Color(0xFFF73D45),
            glucoseHigh = DexcomYellow,
            inRangeLine = Color(0xFF65DD46),
            targetLine = HarmonicColors.GlucoseInRange.copy(alpha = 0.6f),
        )

        /** The notification on a light card: Dexcom's yellow, red and green. */
        val Light = CardPalette(
            ink = Color(0xFF1F1B17),
            meta = Color(0xFF625B50),
            glucoseLow = DexcomRed,
            glucoseHigh = DexcomYellow,
            inRangeLine = Color(0xFF32AD10),
            targetLine = Color(0xFF3F7F38),
            highOutline = Color(0xFFC79A00),
        )

        /** A high number's chip, with [OnHighChip] text, in both themes. */
        val HighChip = DexcomYellow
        val OnHighChip = Color(0xFF000000)

        /** A low number's chip, with [OnLowChip] text, in both themes. */
        val LowChip = DexcomRed
        val OnLowChip = Color(0xFFFFFFFF)

        /** The dot before warning words, in both themes. */
        val Warning = DexcomYellow
    }
}
