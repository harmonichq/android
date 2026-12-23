package com.harmonichq.android

import android.app.Activity
import android.content.pm.ActivityInfo

/**
 * On a phone the app stays upright however the phone is held (#293): sideways, the keyboard leaves no room for the
 * panels. The manifest says so, so that it opens upright; this lets go of it on a screen at least 600 dp across.
 */
object StaysUpright {
    fun apply(activity: Activity) {
        activity.requestedOrientation =
            if (activity.resources.configuration.smallestScreenWidthDp < 600) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
}
