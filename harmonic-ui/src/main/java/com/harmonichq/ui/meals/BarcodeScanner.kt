package com.harmonichq.ui.meals

import androidx.compose.runtime.staticCompositionLocalOf

/** The scanner behind the barcode mark on Meal (#419): the app's own is Google's, on a screen of its own over this one. */
fun interface BarcodeScanner {
    /** Opens it. [onScan] is told once how it ended, on the main thread. */
    fun scan(onScan: (Scan) -> Unit)
}

/** How a scan ended. */
sealed interface Scan {
    /** The number of the first barcode it read, or what the code says. */
    data class Code(val digits: String) : Scan
    /** He closed it. */
    data object Closed : Scan
    /** It could not open, or could not read: Google Play may still be fetching it. */
    data object NotReady : Scan
}

/** The scanner Meal opens; without one it is never ready. */
val LocalBarcodeScanner = staticCompositionLocalOf { BarcodeScanner { it(Scan.NotReady) } }
