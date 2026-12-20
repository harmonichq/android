package com.jwoglom.controlx2.messaging

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.controlx2.shared.MessagePaths
import com.jwoglom.controlx2.shared.messaging.MessageBusSender
import com.jwoglom.controlx2.shared.messaging.MessageListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The bus between Harmonic's screen and its background service. No Wear OS app ships,
 * so it is the phone-only broadcast bus, and messages meant for a watch client go nowhere.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BroadcastMessageBusTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val bus = MessageBusFactory.createMessageBus(app)
    private val received = mutableListOf<String>()

    init {
        bus.addMessageListener(object : MessageListener {
            override fun onMessageReceived(path: String, data: ByteArray, sourceNodeId: String) { received.add(path) }
        })
    }

    @After fun closeBus() {
        bus.close()
        MessageBusFactory.clearInstance()
    }

    @Test fun `the screen and the service share the phone-only bus`() {
        assertTrue(bus is BroadcastMessageBus)
    }

    @Test fun `messages between the screen and the service are delivered`() {
        bus.sendMessage(MessagePaths.TO_SERVER_REQUEST_SERVICE_STATUS, byteArrayOf(), MessageBusSender.MOBILE_UI)
        bus.sendMessage(MessagePaths.FROM_PUMP_RECEIVE_MESSAGE, byteArrayOf(), MessageBusSender.COMM_SERVICE)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(MessagePaths.TO_SERVER_REQUEST_SERVICE_STATUS, MessagePaths.FROM_PUMP_RECEIVE_MESSAGE), received)
    }

    @Test fun `messages for a watch client are not broadcast`() {
        bus.sendMessage(MessagePaths.TO_CLIENT_SERVICE_RECEIVE_MESSAGE, byteArrayOf(), MessageBusSender.COMM_SERVICE)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<String>(), received)
    }
}
