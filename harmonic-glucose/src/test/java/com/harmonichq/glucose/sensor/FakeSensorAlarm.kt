package com.harmonichq.glucose.sensor

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** The wake-up alarm, on the main looper: it fires at its time by itself, unless [byHand]. */
internal class FakeSensorAlarm : SensorAlarm {
    /** False: exact alarms are not allowed, so none is set. */
    var allowed = true

    /** Only [fire] fires it, as when the phone sleeps and the looper stands still. */
    var byHand = false

    /** When the alarm is set for, on the elapsed-time clock; null when none is. */
    var at: Long? = null
        private set
    private var due: (() -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())
    private val fires = Runnable { fire() }

    override fun set(atElapsedMs: Long, due: () -> Unit): Boolean {
        cancel()
        if (!allowed) return false
        at = atElapsedMs
        this.due = due
        if (!byHand) handler.postDelayed(fires, atElapsedMs - SystemClock.elapsedRealtime())
        return true
    }

    override fun cancel() {
        handler.removeCallbacks(fires)
        at = null
        due = null
    }

    fun fire() {
        val due = due!!
        cancel()
        due()
    }
}
