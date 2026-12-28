package com.jwoglom.controlx2

import android.os.Looper
import com.harmonichq.data.HarmonicData
import com.jwoglom.controlx2.messaging.MessageBusFactory
import com.jwoglom.controlx2.shared.MessagePaths
import com.jwoglom.controlx2.testutil.RecordingMessageBus
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The service sends pump-connected once, when the pump connects. When it connected before the
 * screen opened (the service restarted on its own after a reboot or an update), the screen has to
 * ask, or it shows the pump as disconnected while the service is talking to it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MainActivityPumpConnectionTest {
    private val bus = RecordingMessageBus()

    @Before
    fun setUp() {
        dataStore = DataStore()
        MessageBusFactory.setInstanceForTesting(bus)
    }

    @After
    fun tearDown() {
        MessageBusFactory.setInstanceForTesting(null)
    }

    @Test
    fun aScreenOpenedAfterThePumpConnectedLearnsItIsConnected() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            assertTrue("the screen asks whether the pump is connected", bus.hasMessage(MessagePaths.TO_SERVER_IS_PUMP_CONNECTED))

            // The service's answer while the pump is connected.
            bus.simulateIncomingMessage(MessagePaths.FROM_PUMP_PUMP_CONNECTED, "tslim X2 ***000".toByteArray())
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(true, dataStore.pumpConnected.value)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun theScreenAsksAgainEachTimeItReturns() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            bus.clear()
            activity.pause().resume()
            assertTrue(bus.hasMessage(MessagePaths.TO_SERVER_IS_PUMP_CONNECTED))
        } finally {
            activity.pause().stop().destroy()
        }
    }

    /** Harmonic (#403): a tap on the notification opens a second screen over the first, which stops after the second has started. */
    @Test
    fun aSecondScreenOverTheFirstIsStillOnScreen() {
        val first = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertTrue(HarmonicData.onScreen.value)
        first.pause()
        val second = Robolectric.buildActivity(MainActivity::class.java).setup()
        first.stop()
        assertTrue("the second is open", HarmonicData.onScreen.value)

        second.pause().stop()
        assertFalse("both are away", HarmonicData.onScreen.value)
        second.destroy()
        first.destroy()
    }
}
