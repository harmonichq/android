package com.harmonichq.server

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** [text] as a QR code for a terminal: two rows of it to a line, black on white whatever the terminal's own colors are. */
fun drawn(text: String): String {
    val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 4))
    return (0 until code.height step 2).joinToString("\n") { y ->
        (0 until code.width).joinToString("", "\u001b[38;5;16;48;5;231m", "\u001b[0m") { x ->
            val top = code[x, y]
            val bottom = y + 1 < code.height && code[x, y + 1]
            if (top && bottom) "█" else if (top) "▀" else if (bottom) "▄" else " "
        }
    }
}
