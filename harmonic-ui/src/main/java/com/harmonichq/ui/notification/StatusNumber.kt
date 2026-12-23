package com.harmonichq.ui.notification

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import com.harmonichq.ui.R
import com.harmonichq.ui.now.NowIcons
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The notification's [number] and, turned [arrowDegrees] from pointing right, Now's arrow, or no
 * arrow with null. A picture, not words: Android draws a notification's words without the app's
 * fonts. White on a transparent ground, to be tinted.
 */
internal class StatusNumber(private val number: String, private val arrowDegrees: Float?) {
    /** The picture with the number [sizeDp] tall as type, at the context's density. */
    fun draw(context: Context, sizeDp: Float): Bitmap {
        val metrics = context.resources.displayMetrics
        val size = sizeDp * metrics.density
        val type = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = context.resources.getFont(R.font.inter_semibold)
            textSize = size
            letterSpacing = -0.02f
            color = Color.WHITE
        }
        val digit = Rect().also { type.getTextBounds("0", 0, 1, it) }
        val numberWidth = type.measureText(number)
        val icon = ARROW * size
        val width = numberWidth + if (arrowDegrees == null) 0f else GAP * size + icon
        val bitmap = Bitmap.createBitmap(ceil(width).toInt(), (LINE * size).roundToInt(), Bitmap.Config.ARGB_8888)
        bitmap.density = metrics.densityDpi
        val canvas = Canvas(bitmap)
        canvas.drawText(number, 0f, bitmap.height / 2f - digit.exactCenterY(), type)
        if (arrowDegrees != null) {
            canvas.translate(numberWidth + GAP * size + icon / 2, bitmap.height / 2f)
            canvas.rotate(arrowDegrees + 45f) // the icon points up and right
            canvas.scale(icon / 24, icon / 24)
            canvas.translate(-12f, -12f)
            canvas.drawPath(
                PathParser().parsePathString(NowIcons.ARROW_PATH).toPath().asAndroidPath(),
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = NowIcons.ARROW_WIDTH
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    color = Color.WHITE
                },
            )
        }
        return bitmap
    }

    private companion object {
        /** The picture's height, to the number's size; the digits and arrow centre in it. */
        const val LINE = 1.2f

        /** The arrow icon's size and its gap from the number, to the number's size: larger than Now's, whose number is three times as big. */
        const val ARROW = 0.8f
        const val GAP = 0.08f
    }
}
