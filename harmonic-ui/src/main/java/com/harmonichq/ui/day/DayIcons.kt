package com.harmonichq.ui.day

import androidx.compose.ui.graphics.Color
import com.harmonichq.ui.theme.HarmonicIcons

/** Day's icons, as `mockups/now.py` draws them, on Harmonic's 24-unit grid. */
internal object DayIcons {
    /** A correction: the drop, hollow. */
    val Correction = HarmonicIcons.line("M12 2.7l5.7 5.7a8 8 0 1 1-11.3 0z", width = 2f)
    /** A pre-bolus: a clock, as `mockups/prebolus.py` draws it. */
    val Clock = HarmonicIcons.line("M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0 -17 0M12 7.5V12l3 2", width = 2f)
    /** A site change: an infusion set, its round pad and the cannula below, as the website draws it. */
    val Site = HarmonicIcons.line("M5.5 9a6.5 6.5 0 1 0 13 0a6.5 6.5 0 1 0 -13 0M10 9a2 2 0 1 0 4 0a2 2 0 1 0 -4 0M12 15.5V22")
    /** Sleep. */
    val Moon = HarmonicIcons.line("M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z")
    /** The date picker, closed and open. */
    val Down = HarmonicIcons.line("M6 9l6 6 6-6", width = 2.2f)
    val Up = HarmonicIcons.line("M6 15l6-6 6 6", width = 2.2f)
    /** A Pattern: three rising dots over a line, the pictures' 16-unit glyph scaled to 24. */
    val Pattern = HarmonicIcons.line(
        "M1.5 19.5H22.5" +
            "M3 13.5a2.25 2.25 0 1 0 4.5 0a2.25 2.25 0 1 0 -4.5 0" +
            "M9.75 10.5a2.25 2.25 0 1 0 4.5 0a2.25 2.25 0 1 0 -4.5 0" +
            "M16.5 5.25a2.25 2.25 0 1 0 4.5 0a2.25 2.25 0 1 0 -4.5 0",
        width = 2.4f,
    )
}

/** Day's colours beyond the theme's, from `mockups/now.py`. */
internal object DayColors {
    /** Basal under the pump profile. */
    val BasalLow = Color(0xFF6B6259)
    /** A pre-bolus beside its name over the list: the meal's color, darker. */
    val PreBolus = Color(0xFF4F7C7B)
    /** Correction beside its name over the list, and the Control-IQ hatch's light stripe. */
    val Correction = Color(0xFFD9D2C6)
    /** The picked day in the date picker. */
    val Picked = Color(0xFF33465F)
    /** The dotted 70 and 180 lines. */
    val Target = Color(0xFF7EC476).copy(alpha = 0.6f)
    /** The fill under the glucose line. */
    val Fill = Color(0xFF7F9BBF)
}
