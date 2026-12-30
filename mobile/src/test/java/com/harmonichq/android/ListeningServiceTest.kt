package com.harmonichq.android

import android.Manifest.permission.RECORD_AUDIO
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.pm.ServiceInfo
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.SparkyFitness
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.SpokenMeals
import com.harmonichq.ui.meals.ClaudeLink
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.watch.HarmonicWatch
import com.harmonichq.watch.WatchSpeak
import com.jwoglom.controlx2.db.historylog.HistoryLogDummyDao
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.controlx2.testutil.RefusingForegroundService
import java.time.Duration
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** What lets the app read what he says into the watch with its screens closed (#430). It stands beside the pump's service and never in its way. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ListeningServiceTest {
    @get:Rule val files = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val link by lazy { connected(files) }
    private val watch by lazy { MealsOnWatch(app, link) { SpokenMeals.of(NowLink.None, PumpLink.None, link, ClaudeLink.None) } }
    private lateinit var service: ServiceController<ListeningService>

    @Before fun setUp() {
        shadowOf(app).grantPermissions(RECORD_AUDIO)
        StatusNotification(app).build(StatusNotification(app).glance(null, false), null)
    }

    @After fun tearDown() = ListeningService.stop()

    /** The pump service's notification goes up. */
    private fun pumpIsUp() = StatusNotification(app).run { build(glance(null, false), null) }.also { manager.notify(StatusNotification.ID, it) }
    private fun start(): ListeningService {
        service = Robolectric.buildService(ListeningService::class.java).create()
        assertEquals(Service.START_NOT_STICKY, service.get().onStartCommand(null, 0, 1))
        return service.get()
    }
    private fun idle(ms: Long = 1_000) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private val ListeningService.shown: Notification? get() = shadowOf(this).lastForegroundNotification

    @Test fun `it comes up once the pump's notification has, under the same one`() {
        val service = start()
        idle()
        assertNull("the pump's service is first", service.shown)
        assertEquals(WatchSpeak.OPEN, watch.speak)
        val pumps = pumpIsUp()
        idle()
        assertEquals(StatusNotification.ID, shadowOf(service).lastForegroundNotificationId)
        assertEquals(pumps.contentView.layoutId to pumps.channelId, service.shown!!.run { contentView.layoutId to channelId })
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, service.foregroundServiceType)
        assertEquals(1, manager.activeNotifications.count { it.id == StatusNotification.ID && it.tag == null })
        assertEquals(WatchSpeak.READY, watch.speak)
    }

    @Test fun `with notifications not allowed it comes up all the same`() {
        shadowOf(manager).setNotificationsEnabled(false)
        val service = start()
        idle()
        assertEquals("Harmonic", service.shown!!.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(WatchSpeak.READY, watch.speak)
    }

    @Test fun `with only the pump service's own notification turned off it comes up all the same`() {
        manager.getNotificationChannel(StatusNotification.CHANNEL).importance = NotificationManager.IMPORTANCE_NONE
        val service = start()
        idle()
        assertEquals("Harmonic", service.shown!!.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(WatchSpeak.READY, watch.speak)
    }

    @Test @Config(shadows = [RefusingForegroundService::class]) fun `refused by Android it ends, and the watch says to open Harmonic`() {
        pumpIsUp()
        val service = start()
        idle()
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertEquals(WatchSpeak.OPEN, watch.speak)
        assertEquals("the pump's stands", 1, manager.activeNotifications.count { it.id == StatusNotification.ID && it.tag == null })
    }

    @Test fun `it ends with the pump's service, and when SparkyFitness is disconnected`() {
        for (end in listOf({ HarmonicWatch.stop() }, { link.disconnect() })) {
            pumpIsUp()
            val service = start()
            idle()
            assertFalse(shadowOf(service).isStoppedBySelf)
            end()
            assertTrue(shadowOf(service).isStoppedBySelf)
            assertFalse(ListeningService.up)
        }
    }

    @Test fun `the watch link starting again does not end it`() {
        pumpIsUp()
        val service = start()
        idle()
        HarmonicWatch.start(app, HistoryLogRepo(HistoryLogDummyDao(mutableListOf())))
        assertFalse(shadowOf(service).isStoppedBySelf)
        assertTrue(ListeningService.up)
        HarmonicWatch.stop()
    }

    @Test fun `the watch hears that the microphone is off`() {
        shadowOf(app).denyPermissions(RECORD_AUDIO)
        assertEquals(WatchSpeak.MIC, watch.speak)
    }

    @Test fun `without SparkyFitness, or before Android 13, the watch hears nothing of it`() {
        link.disconnect()
        assertNull(watch.speak)
    }

    @Test @Config(sdk = [32]) fun `Android 12 cannot be handed a recording`() = assertNull(watch.speak)

    companion object {
        /** SparkyFitness set up at a made-up address, which is not asked. */
        internal fun connected(files: TemporaryFolder): SparkyFitnessLink {
            val login = SparkyFitnessLogin(files.root) { SecretKeySpec(ByteArray(32) { 5 }, "AES") }
            login.save(SparkyFitnessLogin.Login("https://food.example.invalid", "made-up-key"))
            return SparkyFitnessLink(login, { SparkyFitness("http://127.0.0.1:9", it.key) }, CoroutineScope(Dispatchers.Unconfined), { it() }, files.root)
        }
    }
}
