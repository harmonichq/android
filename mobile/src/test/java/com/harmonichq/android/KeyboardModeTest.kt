package com.harmonichq.android

import android.content.ComponentName
import android.content.Context
import android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
import android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.controlx2.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** With no mode declared, Android shifts the whole window for the keyboard, which the panels already rise above (#172). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class KeyboardModeTest {
    @Test fun theMainScreenIsNotShiftedForTheKeyboard() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val declared = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0).softInputMode
        assertEquals(SOFT_INPUT_ADJUST_RESIZE, declared and SOFT_INPUT_MASK_ADJUST)
    }
}
