package com.harmonichq.android

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.controlx2.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The app stays upright on a phone (#293), and turns on a screen at least 600 dp across. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StaysUprightTest {
    @Test @Config(qualifiers = "w780dp-h360dp-land") fun aPhoneOnItsSide() = assertAsks(SCREEN_ORIENTATION_PORTRAIT)
    @Test @Config(qualifiers = "w360dp-h780dp") fun aPhoneUpright() = assertAsks(SCREEN_ORIENTATION_PORTRAIT)
    @Test @Config(qualifiers = "w1280dp-h800dp-land") fun aTablet() = assertAsks(SCREEN_ORIENTATION_UNSPECIFIED)

    /** Declared, so that it does not first open sideways. */
    @Test fun aPhoneOpensUpright() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(SCREEN_ORIENTATION_PORTRAIT, context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0).screenOrientation)
    }

    private fun assertAsks(orientation: Int) {
        ActivityScenario.launch(MainActivity::class.java).use { it.onActivity { a -> assertEquals(orientation, a.requestedOrientation) } }
    }
}
