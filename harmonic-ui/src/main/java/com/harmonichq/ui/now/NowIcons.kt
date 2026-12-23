package com.harmonichq.ui.now

import com.harmonichq.ui.theme.HarmonicIcons

/** Now's own icons, from the phone pictures (`mockups/now.py`). */
internal object NowIcons {
    /** The trend arrow's path and stroke on the icons' 24 grid, which the notification draws too. */
    const val ARROW_PATH = "M6 18L18 6M8 6h10v10"
    const val ARROW_WIDTH = 2.6f

    /** The trend arrow, pointing up and right; turned for the other trends. */
    val Arrow = HarmonicIcons.line(ARROW_PATH, width = ARROW_WIDTH)
    val Check = HarmonicIcons.line("M5 12.5l4.5 4.5L19 7.5", width = 2.8f)
    val Cross = HarmonicIcons.line("M6 6l12 12M18 6L6 18", width = 2.8f)
    val Ask = HarmonicIcons.line("M8.5 8.5a3.5 3.5 0 1 1 5 3.2c-1 .5-1.5 1.2-1.5 2.3M12 18v.1", width = 2.8f)
    val Bang = HarmonicIcons.line("M12 5v9M12 18.5v.1", width = 2.8f)
}
