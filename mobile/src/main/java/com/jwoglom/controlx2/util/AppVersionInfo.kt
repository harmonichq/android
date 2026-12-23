package com.jwoglom.controlx2.util

import android.content.Context
import com.jwoglom.controlx2.BuildConfig
import hu.supercluster.paperwork.Paperwork

class AppVersionInfo(val context: Context) {
    val version: String
        get() = BuildConfig.VERSION_NAME

    val pumpX2: String
        get() = com.jwoglom.pumpx2.BuildConfig.PUMPX2_VERSION

    val pumpX2BuildTime: String
        get() = com.jwoglom.pumpx2.BuildConfig.PUMPX2_BUILD_TIME

    val buildVersion: String
        get() = Paperwork(context).get("build_version")

    val buildTime: String
        get() = Paperwork(context).get("build_time")
}
