package com.jwoglom.controlx2.util

import android.content.Context
import android.util.Log
import com.jwoglom.controlx2.Prefs

fun ShouldLogToFile(context: Context): (Int, String) -> Boolean {
    // SharedPreferences keeps its values in memory, so a held Prefs still sees a change at once.
    val prefs = Prefs(context)
    return {level, tag ->
        if (prefs.verboseFileLoggingEnabled()) {
            true
        } else if (prefs.onlySnoopBluetoothEnabled()) {
            level >= Log.INFO && (
                tag.startsWith("L:BTResponseParser") ||
                tag.startsWith("L:Messages") ||
                tag.startsWith("TandemBluetooth") ||
                tag.startsWith("TandemPump")
            )
        } else {
            level >= Log.WARN ||
            level >= Log.INFO && (
                tag.startsWith("L:BTResponseParser") ||
                tag.startsWith("L:Messages") ||
                tag.startsWith("TandemBluetooth") ||
                tag.startsWith("TandemPump") ||
                tag.startsWith("CommService")
            )
        }
    }
}