package com.harmonichq.android

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.common.Feature
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScanner
import com.harmonichq.ui.meals.Scan
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** How a scan ends on Meal, for each way Google's scanner can end. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BarcodeScannerTest {
    private fun ends(task: Task<Barcode>): List<Scan> {
        val google = object : GmsBarcodeScanner {
            override fun startScan() = task
            override fun getOptionalFeatures() = emptyArray<Feature>()
        }
        val told = mutableListOf<Scan>()
        GoogleBarcodeScanner { google }.scan { told += it }
        shadowOf(Looper.getMainLooper()).idle()
        return told
    }

    private fun fails(code: Int) = ends(Tasks.forException(MlKitException("made up", code)))

    @Test
    fun closingItIsNoFailure() {
        assertEquals(listOf(Scan.Closed), ends(Tasks.forCanceled()))
        assertEquals(listOf(Scan.Closed), fails(MlKitException.CODE_SCANNER_CANCELLED))
        assertEquals(listOf(Scan.Closed), fails(MlKitException.CODE_SCANNER_TASK_IN_PROGRESS))
    }

    @Test
    fun oneThatCannotOpenIsNotReady() {
        for (code in listOf(MlKitException.CODE_SCANNER_UNAVAILABLE, MlKitException.CODE_SCANNER_GOOGLE_PLAY_SERVICES_VERSION_TOO_OLD, MlKitException.CODE_SCANNER_CAMERA_PERMISSION_NOT_GRANTED))
            assertEquals("$code", listOf(Scan.NotReady), fails(code))
        assertEquals(listOf(Scan.NotReady), ends(Tasks.forException(IllegalStateException())))
    }
}
