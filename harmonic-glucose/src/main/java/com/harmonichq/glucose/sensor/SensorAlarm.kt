package com.harmonichq.glucose.sensor

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.harmonichq.glucose.Glucose

/** Wakes the phone for [SensorDirect] while it sleeps between scans. One alarm at a time; a fake in the tests. */
internal interface SensorAlarm {
    /**
     * Calls [due] at [atElapsedMs] on the elapsed-time clock, on the main thread, with the phone awake
     * only until it returns; replaces the alarm set before. False, with none set, when it could come late.
     */
    fun set(atElapsedMs: Long, due: () -> Unit): Boolean

    fun cancel()
}

/**
 * Android's exact wake-up alarm. Not set when exact alarms are not allowed, or when battery
 * optimization covers the app: Doze then lets one through only about every nine minutes.
 */
internal class ExactSensorAlarm(private val context: Context) : SensorAlarm {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    override fun set(atElapsedMs: Long, due: () -> Unit): Boolean {
        cancel()
        val exempt = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        if (!exempt || !Glucose.exactAlarmsAllowed(context)) return false
        ExactSensorAlarm.due = due
        alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, atElapsedMs, pending())
        return true
    }

    override fun cancel() {
        due = null
        alarms.cancel(pending())
    }

    private fun pending() = PendingIntent.getBroadcast(
        context, 0, Intent(context, SensorAlarmReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        /** What the alarm calls: in memory only, so one left from a process that ended calls nothing. */
        @Volatile internal var due: (() -> Unit)? = null
    }
}

/** The sensor's wake-up alarm. */
class SensorAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ExactSensorAlarm.due?.invoke()
    }
}
