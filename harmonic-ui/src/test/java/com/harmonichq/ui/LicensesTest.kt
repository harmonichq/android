package com.harmonichq.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The licenses the app must carry with it. */
@RunWith(AndroidJUnit4::class)
class LicensesTest {
    @Test
    fun oref0sLicenseShipsAsTheRepositoryHasIt() {
        val shipped = ApplicationProvider.getApplicationContext<Application>().assets.open("licenses/oref0-LICENSE.txt").use { it.readBytes() }
        assertEquals(File("../licenses/oref0-LICENSE.txt").readText(), shipped.decodeToString())
    }
}
