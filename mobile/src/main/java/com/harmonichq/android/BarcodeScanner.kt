package com.harmonichq.android

import android.content.Context
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScanner
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.harmonichq.ui.meals.BarcodeScanner
import com.harmonichq.ui.meals.Scan

/**
 * Google Play services' own scanner (#419), for the barcodes food has ([of]) and the code his records server shows ([codes], #438). It is a screen of theirs, so the app needs no camera permission
 * and sees no picture, only what the code says. Google Play fetches it when the app is installed (the manifest asks), or at the first try.
 */
class GoogleBarcodeScanner internal constructor(private val google: () -> GmsBarcodeScanner) : BarcodeScanner {
    override fun scan(onScan: (Scan) -> Unit) {
        google().startScan()
            .addOnSuccessListener { code -> onScan(code.rawValue?.let(Scan::Code) ?: Scan.NotReady) }
            // Also when a second tap opened it again.
            .addOnCanceledListener { onScan(Scan.Closed) }
            .addOnFailureListener { e -> onScan(if (e is MlKitException && e.errorCode in CLOSED) Scan.Closed else Scan.NotReady) }
    }

    companion object {
        private val CLOSED = setOf(MlKitException.CODE_SCANNER_CANCELLED, MlKitException.CODE_SCANNER_TASK_IN_PROGRESS)
        private val FOOD = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E, Barcode.FORMAT_ITF)

        fun of(context: Context) = reading(context, FOOD)

        fun codes(context: Context) = reading(context, GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE))

        private fun reading(context: Context, formats: GmsBarcodeScannerOptions.Builder) = context.applicationContext.let { app -> GoogleBarcodeScanner { GmsBarcodeScanning.getClient(app, formats.build()) } }
    }
}
