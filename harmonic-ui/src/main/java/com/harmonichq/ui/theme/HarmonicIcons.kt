package com.harmonichq.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * Harmonic's icons: the website's `icons.tsx` and the phone pictures' line icons, on a
 * 24 grid with round 1.7 strokes. Tint them with `Icon(tint = ...)`.
 */
object HarmonicIcons {
    val Warning = line("M12 4L2.8 19.5h18.4zM12 10v4.5M12 17v.2")
    val Now = line("M3 13h4l3-8 4 14 3-6h4")
    val Day = line("M6 5h12a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2zM4 10h16M9 3v4M15 3v4")
    val Insights = line("M9 18h6M10 21h4M12 3a6 6 0 0 0-3.6 10.8c.7.6 1.1 1.3 1.1 2.2h5c0-.9.4-1.6 1.1-2.2A6 6 0 0 0 12 3z")
    val Overview = line("M5 20V11M12 20V5M19 20v-6")
    /** Devices: the pump's outline, smaller, with the sensor's disc beside it and its centre dot. */
    val Devices = line("M4 7h9a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2zM5.5 10.5h4v3h-4zM22 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0zM19.6 12a.6.6 0 1 1-1.2 0 .6.6 0 0 1 1.2 0z")
    val Settings = line(
        "M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0z" +
            "M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1 0 2.83 2 2 0 0 1-2.83 0l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-2 2 2 2 0 0 1-2-2v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83 0 2 2 0 0 1 0-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1-2-2 2 2 0 0 1 2-2h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 0-2.83 2 2 0 0 1 2.83 0l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 2-2 2 2 0 0 1 2 2v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 0 2 2 0 0 1 0 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 2 2 2 2 0 0 1-2 2h-.09a1.65 1.65 0 0 0-1.51 1z"
    )
    val Back = line("M20 12H5M11 6l-6 6 6 6")
    val Next = line("M9 5l7 7-7 7", width = 2f)
    val Down = line("M6 9l6 6 6-6", width = 2f)
    /** Beside a name he can change. */
    val Pencil = line("M17 3a2.8 2.8 0 1 1 4 4L7.5 20.5 2 22l1.5-5.500z", width = 2f)
    /** The barcode scanner. */
    val Scan = line("M3 7V5a2 2 0 0 1 2-2h2M17 3h2a2 2 0 0 1 2 2v2M21 17v2a2 2 0 0 1-2 2h-2M7 21H5a2 2 0 0 1-2-2v-2M8 7v10M12 7v10M16 7v10")
    val Close = line("M6 6l12 12M18 6L6 18")
    /** Bolus: a filled drop. */
    val Drop = line("M12 2.7l5.7 5.7a8 8 0 1 1-11.3 0z", filled = true)
    /** Meal: a fork and a knife. */
    val Meal = line("M3 2v7c0 1.1 0.9 2 2 2h4a2 2 0 0 0 2-2V2M7 2v20M21 15V2a5 5 0 0 0-5 5v6c0 1.1 0.9 2 2 2h3zm0 0v7", width = 2f)
    /** Log carbs. */
    val Carbs = line(
        "M10 7v10.9M14 6.1V17M16 7V3a1 1 0 0 1 1.707-.707 2.5 2.5 0 0 0 2.152.717 1 1 0 0 1 1.131 1.131 2.5 2.5 0 0 0 .717 2.152A1 1 0 0 1 21 8h-4M16.536 7.465a5 5 0 0 0-7.072 0l-2 2a5 5 0 0 0 0 7.07 5 5 0 0 0 7.072 0l2-2a5 5 0 0 0 0-7.07M8 17v4a1 1 0 0 1-1.707.707 2.5 2.5 0 0 0-2.152-.717 1 1 0 0 1-1.131-1.131 2.5 2.5 0 0 0-.717-2.152A1 1 0 0 1 3 16h4"
    )

    /** Insulin left. */
    val Vial = line("M8 3h8M9 3v4l-2 3v9a2 2 0 0 0 2 2h6a2 2 0 0 0 2-2v-9l-2-3V3M7 14h10")
    val Battery = line("M4.5 7h12A2.5 2.5 0 0 1 19 9.5v5a2.5 2.5 0 0 1-2.5 2.5h-12A2.5 2.5 0 0 1 2 14.5v-5A2.5 2.5 0 0 1 4.5 7zM22 11v2")
    /** A pump alert. */
    val Warn = line("M12 4L2.5 20h19zM12 10v4M12 17v.1")

    internal fun line(d: String, width: Float = 1.7f, filled: Boolean = false): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
}
