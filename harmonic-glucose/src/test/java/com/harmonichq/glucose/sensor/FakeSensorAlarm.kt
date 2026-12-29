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
    /** What the alarm calls; a test that keeps it can call it after the alarm is cancelled, as one already on its way does. */
    var due: (() -> Unit)? = null
        private set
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
