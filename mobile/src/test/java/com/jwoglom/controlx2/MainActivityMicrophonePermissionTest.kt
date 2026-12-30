package com.jwoglom.controlx2

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE
import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.RECORD_AUDIO
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.pm.PackageManager.PERMISSION_DENIED
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Binder
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.android.ListeningService
import com.harmonichq.android.ListeningServiceTest
import com.harmonichq.android.MealsOnWatch
import com.harmonichq.android.SparkyFitnessLink
import com.jwoglom.controlx2.messaging.MessageBusFactory
import com.jwoglom.controlx2.testutil.RecordingMessageBus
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** Harmonic (#430): with SparkyFitness set up the app asks for the microphone once, after the other prompts, and is then allowed to listen for the watch. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MainActivityMicrophonePermissionTest {
    @get:Rule val files = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val bluetooth = BluetoothPermissions.required(34, app.applicationInfo.targetSdkVersion)
    private val opened = mutableListOf<ActivityController<MainActivity>>()

    @Before fun setUp() {
        SparkyFitnessLink.useForTesting(ListeningServiceTest.connected(files))
        dataStore = DataStore()
        MessageBusFactory.setInstanceForTesting(RecordingMessageBus())
        shadowOf(app).grantPermissions(BLUETOOTH_CONNECT, FOREGROUND_SERVICE_CONNECTED_DEVICE, *bluetooth)
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        shadowOf(app).denyPermissions(RECORD_AUDIO)
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, CommService::class.java), Binder())
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
    }

    @After fun tearDown() {
        opened.forEach { it.pause().stop().destroy() }
        MessageBusFactory.setInstanceForTesting(null)
        SparkyFitnessLink.useForTesting(null)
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
    /** The services started since it was last asked. */
    private fun started() = generateSequence { shadowOf(app).nextStartedService }.map { it.component?.className }.toList()
    private val listening = ListeningService::class.java.name

    @Test fun `it is asked for once, and allowed, the app may listen`() {
        val screen = open()
        assertEquals(listOf(RECORD_AUDIO), screen.asked.requestedPermissions.toList())
        assertFalse(listening in started())
        screen.answer(true)
        screen.pause().resume()
        idle()
        assertTrue(listening in started())
        assertNull("asked again at the next open", open().asked)
        assertTrue("and each time it is opened", listening in started())
    }

    @Test fun `refused, it is asked for once more after he tapped the microphone on the watch`() {
        open().answer(false)
        assertNull(open().asked)
        MealsOnWatch(app).askForMicrophone()
        val screen = open()
        assertEquals(listOf(RECORD_AUDIO), screen.asked.requestedPermissions.toList())
        screen.answer(false)
        assertNull(open().asked)
        assertFalse(listening in started())
    }

    @Test fun `the other prompts come first`() {
        shadowOf(app).denyPermissions(POST_NOTIFICATIONS)
        val screen = open()
        assertEquals(listOf(POST_NOTIFICATIONS), screen.asked.requestedPermissions.toList())
        screen.answer(false)
        screen.pause().resume()
        idle()
        assertEquals(listOf(RECORD_AUDIO), screen.asked.requestedPermissions.toList())
    }

    @Test fun `without SparkyFitness it is not asked for, and nothing listens`() {
        SparkyFitnessLink.of(app).disconnect()
        assertNull(open().asked)
        shadowOf(app).grantPermissions(RECORD_AUDIO)
        open()
        assertFalse(listening in started())
    }

    @Test @Config(sdk = [32]) fun `Android 12 has no use for it`() {
        assertNull(open().asked)
    }
}
