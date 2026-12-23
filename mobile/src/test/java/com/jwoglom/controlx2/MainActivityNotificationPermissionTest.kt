package com.jwoglom.controlx2

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.pm.PackageManager.PERMISSION_DENIED
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Binder
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.controlx2.messaging.MessageBusFactory
import com.jwoglom.controlx2.testutil.RecordingMessageBus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** Harmonic (#309): the app asks for notifications once, with Android's own prompt, after the Bluetooth ones. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MainActivityNotificationPermissionTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val bluetooth = BluetoothPermissions.required(34, app.applicationInfo.targetSdkVersion)
    private val opened = mutableListOf<ActivityController<MainActivity>>()

    @Before fun setUp() {
        dataStore = DataStore()
        MessageBusFactory.setInstanceForTesting(RecordingMessageBus())
        shadowOf(app).grantPermissions(BLUETOOTH_CONNECT, FOREGROUND_SERVICE_CONNECTED_DEVICE, *bluetooth)
        shadowOf(app).denyPermissions(POST_NOTIFICATIONS)
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, CommService::class.java), Binder())
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
    }

    @After fun tearDown() {
        opened.forEach { it.pause().stop().destroy() }
        MessageBusFactory.setInstanceForTesting(null)
    }

    private fun open() = Robolectric.buildActivity(MainActivity::class.java).setup().also { opened += it; idle() }
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private val ActivityController<MainActivity>.asked get() = shadowOf(get()).lastRequestedPermission
    private fun ActivityController<MainActivity>.answer(granted: Boolean) {
        val request = asked
        if (granted) shadowOf(app).grantPermissions(*request.requestedPermissions)
        get().onRequestPermissionsResult(request.requestCode, request.requestedPermissions, IntArray(request.requestedPermissions.size) { if (granted) PERMISSION_GRANTED else PERMISSION_DENIED })
        idle()
    }
    private fun serviceStarted() = shadowOf(app).nextStartedService?.component?.className

    @Test fun `allowed, the service starts`() {
        val screen = open()
        assertEquals(listOf(POST_NOTIFICATIONS), screen.asked.requestedPermissions.toList())
        assertNull("it starts once its notification can show", serviceStarted())
        var reposts = 0
        val stop = com.harmonichq.android.StatusNotification(app).onAllowed { reposts++ } // as a service already running does
        screen.answer(true)
        stop()
        assertEquals(1, reposts)
        assertEquals(CommService::class.java.name, serviceStarted())
    }

    @Test fun `refused, the service starts and it never asks again`() {
        val screen = open()
        screen.answer(false)
        assertEquals(CommService::class.java.name, serviceStarted())
        val first = screen.asked
        screen.pause().resume()
        idle()
        assertEquals("asked again on return", first, screen.asked)
        assertNull("asked again at the next open", open().asked)
    }

    @Test fun `the Bluetooth prompt comes first`() {
        shadowOf(app).denyPermissions(*bluetooth)
        val screen = open()
        assertEquals(bluetooth.toList(), screen.asked.requestedPermissions.toList())
        screen.answer(true)
        assertEquals(listOf(POST_NOTIFICATIONS), screen.asked.requestedPermissions.toList())
        screen.answer(true)
        assertNotNull(serviceStarted())
    }

    @Test fun `with notifications already on it asks nothing`() {
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        assertNull(open().asked)
        assertEquals(CommService::class.java.name, serviceStarted())
    }

    @Test @Config(sdk = [31]) fun `Android 12 has no such prompt`() {
        assertNull(open().asked)
        assertEquals(CommService::class.java.name, serviceStarted())
    }

    // The code was in a pop-up over every app for a few seconds.
    @Test fun `a pairing code is shown in no pop-up and not logged`() {
        val logged = java.util.concurrent.CopyOnWriteArrayList<String>()
        val tree = object : timber.log.Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { logged.add(message) }
        }
        val bus = RecordingMessageBus()
        MessageBusFactory.setInstanceForTesting(bus)
        open()
        timber.log.Timber.plant(tree)
        try {
            bus.simulateIncomingMessage(com.jwoglom.controlx2.shared.MessagePaths.TO_SERVER_SET_PAIRING_CODE, "000111".toByteArray())
            com.jwoglom.pumpx2.pump.PumpState.setPairingCode(app, "000111")
            bus.simulateIncomingMessage(com.jwoglom.controlx2.shared.MessagePaths.FROM_PUMP_INVALID_PAIRING_CODE, "".toByteArray())
            idle()
        } finally {
            timber.log.Timber.uproot(tree)
        }
        assertEquals(0, org.robolectric.shadows.ShadowToast.shownToastCount())
        assertEquals(emptyList<String>(), logged.filter { "000111" in it })
        assertNotNull(logged.toString(), logged.firstOrNull { "invalid-pairing-code" in it })
    }
}
