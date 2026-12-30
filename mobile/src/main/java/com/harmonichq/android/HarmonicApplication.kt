package com.harmonichq.android

import android.app.Application
import android.content.Context

/** Its one work is to finish a restore (#452) before anything of the app's opens a file. */
class HarmonicApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Backup.finish(base)
    }
}
