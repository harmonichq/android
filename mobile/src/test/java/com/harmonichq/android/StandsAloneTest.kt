package com.harmonichq.android

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A round's notifications are not folded together (#309). The other notifications are tested where they
 * are posted: HarmonicSuggestionsTest, CarbRiseTestTest and CommServiceIntegrationTest.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StandsAloneTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val notices = RoundNotices(app, Nothing::class.java)

    class Nothing : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Unit
    }

    @Before fun allowed() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun post(id: Int) = notices.post(id, "Made up", listOf("a line"), alert = true, tap = notices.open("open"), swiped = "swiped", buttons = listOf("Start" to notices.action("start")))

    @Test fun `each is in a group of its own, and its summary goes with it`() {
        post(5307); post(5308)
        assertEquals(emptyList<Int>(), manager.countedForFolding())
        assertEquals(listOf(5307, 5308), manager.shown())
        assertEquals(listOf(5307, 5308), manager.summaries())
        assertTrue(manager.summariesStayOffTheWatch())
        notices.cancel(5307)
        assertEquals(listOf(5308), manager.shown())
        assertEquals(listOf(5308), manager.summaries())
    }

    @Test fun `it keeps its own button`() {
        post(5307)
        assertEquals(listOf("Start"), manager.activeNotifications.single { it.id == 5307 && it.tag == null }.notification.actions.map { it.title.toString() })
    }

    @Test @Config(sdk = [35]) fun `before Android 16, which folds none of them, there are no summaries`() {
        post(5307)
        assertEquals(listOf(5307), manager.shown())
        assertEquals(emptyList<Int>(), manager.summaries())
    }
}
