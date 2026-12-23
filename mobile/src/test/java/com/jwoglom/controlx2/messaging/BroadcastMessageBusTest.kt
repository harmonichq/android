package com.jwoglom.controlx2.messaging

import android.app.Application
import android.content.Context
import android.content.pm.PermissionInfo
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
    // Android gives the app its own signature permission when it is installed; Robolectric does not.
    private val bus = MessageBusFactory.createMessageBus(app.also { shadowOf(it).grantPermissions("${it.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION") })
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

    // The bus carries pump commands (#309). Android refuses other apps by the receiver's flag from 13, and
    // before that by a permission only an app signed with the same key can hold.
    private val listening get() = shadowOf(app).registeredReceivers.filter { it.intentFilter.hasAction("com.jwoglom.controlx2.MESSAGE") }

    @Test fun `no other app can send to it`() {
        assertEquals(1, listening.size)
        assertTrue("not exported", listening.single().flags and Context.RECEIVER_NOT_EXPORTED != 0)
        assertEquals("exported", 0, listening.single().flags and Context.RECEIVER_EXPORTED)
    }

    @Test @Config(sdk = [30]) fun `before Android 13, a sender needs a permission only Harmonic has`() {
        val permission = listening.single().broadcastPermission
        assertEquals("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", permission)
        val declared = app.packageManager.getPermissionInfo(permission, 0)
        assertEquals(PermissionInfo.PROTECTION_SIGNATURE, declared.protection)
        assertEquals(app.packageName, declared.packageName)
    }

    /** Every kind of message pairing, a bolus and the pump's status take, in the order sent and with what they carry. */
    private fun allArrive() {
        val got = mutableListOf<Pair<String, List<Byte>>>()
        bus.addMessageListener(object : MessageListener {
            override fun onMessageReceived(path: String, data: ByteArray, sourceNodeId: String) { got += path to data.toList() }
        })
        val bytes = byteArrayOf(0, 1, -1, 127, -128)
        val sent = listOf(
            // Pairing. The code is made up.
            MessagePaths.TO_SERVER_SET_PAIRING_CODE to "000111".toByteArray(), MessagePaths.TO_PUMP_PAIR to byteArrayOf(), MessagePaths.FROM_PUMP_INVALID_PAIRING_CODE to byteArrayOf(),
            // A bolus, asked for, confirmed and canceled.
            MessagePaths.TO_SERVER_BOLUS_REQUEST_PHONE to bytes, MessagePaths.TO_SERVER_INITIATE_CONFIRMED_BOLUS to bytes, MessagePaths.TO_SERVER_BOLUS_CANCEL to bytes,
            // The service's and the pump's status.
            MessagePaths.TO_SERVER_REQUEST_SERVICE_STATUS to byteArrayOf(), MessagePaths.TO_SERVER_COMM_STARTED to byteArrayOf(),
            MessagePaths.TO_SERVER_IS_PUMP_CONNECTED to "onResume".toByteArray(), MessagePaths.FROM_PUMP_PUMP_CONNECTED to "made up".toByteArray(), MessagePaths.FROM_PUMP_RECEIVE_MESSAGE to bytes,
        )
        for ((path, data) in sent) bus.sendMessage(path, data, if (path.startsWith("/from-pump/") || path == MessagePaths.TO_SERVER_COMM_STARTED) MessageBusSender.COMM_SERVICE else MessageBusSender.MOBILE_UI)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(sent.map { (path, data) -> path to data.toList() }, got)
    }

    @Test fun `pairing, bolus and status messages arrive`() = allArrive()
    @Test @Config(sdk = [33]) fun `they arrive on Android 13`() = allArrive()
    @Test @Config(sdk = [30]) fun `they arrive on Android 11`() = allArrive()
    @Test @Config(sdk = [26]) fun `they arrive on Android 8`() = allArrive()
}
