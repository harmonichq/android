package com.harmonichq.android

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import com.jwoglom.controlx2.R
import timber.log.Timber

/**
 * Keeps Android's leave to read a recording from the watch with the screens closed (#430). A speech recognizer reads one only for an app that may use the
 * microphone, and with the screens closed that is one with a service of this kind, begun while the app was on screen. It opens no microphone and does no work.
 *
 * It stands under the pump service's own notification, posted again as it is under the same number, so there is one. It is a service apart so that nothing
 * about the microphone can stop the pump's: when Android refuses this one it ends, and the watch says to open Harmonic on the phone.
 */
class ListeningService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private var looks = 0

    override fun onCreate() {
        super.onCreate()
        running = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!up && looks == 0) stand()
        return START_NOT_STICKY
    }

    /** Once the pump's notification is up. The pump service may be starting too, and must be the first under it. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun stand() {
        val notification = pumps()
        if (notification == null) {
            if (++looks < LOOKS) main.postDelayed(::stand, LOOK_MS) else end("the pump's notification is not up")
            return
        }
        try {
            startForeground(StatusNotification.ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            up = true
            Timber.i("ListeningService: up")
        } catch (e: RuntimeException) {
            // He left the screen meanwhile, or took the microphone back.
            end("Android refused: $e")
        }
    }

    private fun end(why: String) {
        Timber.w("ListeningService: not up: $why")
        stopSelf()
    }

    /** The notification that is up, or when he turned it off, or all of Harmonic's, a plain one that nobody sees. */
    private fun pumps(): Notification? {
        // The pump service makes the channel.
        val channel = manager.getNotificationChannel(StatusNotification.CHANNEL) ?: return null
        if (manager.areNotificationsEnabled() && channel.importance != NotificationManager.IMPORTANCE_NONE) {
            return manager.activeNotifications.find { it.id == StatusNotification.ID && it.tag == null }?.notification
        }
        return NotificationCompat.Builder(this, StatusNotification.CHANNEL).setSmallIcon(R.drawable.harmonic_mark).setContentTitle("Harmonic").build()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (running === this) {
            running = null
            up = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val LOOK_MS = 250L
        /** A minute of them. */
        private const val LOOKS = 240

        private var running: ListeningService? = null

        /** Whether Harmonic may listen with its screens closed. */
        @Volatile var up = false
            private set

        /** Call it with Harmonic on screen and the microphone allowed. */
        fun start(context: Context) {
            // Not startForegroundService: Android ends an app whose service then does not come up.
            runCatching { context.startService(Intent(context, ListeningService::class.java)) }.onFailure { Timber.w(it, "ListeningService: not started") }
        }

        /** Call it on the main thread. */
        fun stop() {
            running?.stopSelf()
            running = null
            up = false
        }
    }
}
