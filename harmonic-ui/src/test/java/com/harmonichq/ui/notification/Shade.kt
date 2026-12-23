package com.harmonichq.ui.notification

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration

/**
 * This context as the notification shade draws an app's views in it: restricted, so a TextView does
 * not load the app's own fonts. Android restricts it only for another app, never in a test's own.
 */
fun Context.asShade(): Context = object : ContextWrapper(this) {
    override fun isRestricted() = true
    override fun createConfigurationContext(config: Configuration) = super.createConfigurationContext(config).asShade()
}
