package com.jwoglom.controlx2

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.pumpx2.pump.TandemError
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.response.ErrorResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ApiVersionResponse
import com.sun.management.ThreadMXBean
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import timber.log.Timber
import java.io.BufferedReader
import java.lang.management.ManagementFactory
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.util.Base64

/** What the debug web service does with the messages it is handed, off and on (#406). Every message is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HttpDebugApiServiceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val port = ServerSocket(0).use { it.localPort }
    private val service = HttpDebugApiService(context, port)
    private val logged = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { logged += message }
    }

    @After
    fun stop() {
        service.stop()
        TandemError.ERROR_RESPONSE.withErrorResponse(null) // it keeps the last one for the process
    }

    @Test
    fun off_aPumpMessageIsNotTurnedIntoJsonOrLogged() {
        service.start()
        val message = spyk<Message>(ApiVersionResponse(3, 2))
        Timber.plant(tree)
        try { service.onPumpMessageReceived(message) } finally { Timber.uproot(tree) }
        verify(exactly = 0) { message.jsonToString() }
        assertEquals(emptyList<String>(), logged)
    }

    @Test
    fun off_aPumpErrorIsNotTurnedIntoJson() {
        service.start()
        val response = mockk<ErrorResponse> { every { jsonToString() } returns "{}" }
        service.onPumpCriticalError(TandemError.ERROR_RESPONSE.withErrorResponse(response))
        verify(exactly = 0) { response.jsonToString() }
    }

    /** Its text and hex would take several times its own size. */
    @Test
    fun off_anInternalMessageIsNotCopied() {
        service.start()
        val data = ByteArray(1_000_000) { 'a'.code.toByte() }
        val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
        val thread = Thread.currentThread().id
        val before = threads.getThreadAllocatedBytes(thread)
        service.onMessagingReceived("/to-phone/made-up", data, "node")
        val allocated = threads.getThreadAllocatedBytes(thread) - before
        assertTrue("allocated $allocated bytes", allocated in 0 until data.size)
    }

    private fun turnOn() {
        Prefs(context).setHttpDebugApiEnabled(true)
        Prefs(context).setHttpDebugApiPassword("made-up")
        service.start()
        assertTrue(service.isRunning())
    }

    /** The next JSON line of the stream at [path] after [message] is handed over. */
    private fun streamed(path: String, message: () -> Unit): JSONObject {
        val connection = URL("http://localhost:$port$path").openConnection() as HttpURLConnection
        connection.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("admin:made-up".toByteArray()))
        connection.readTimeout = 10_000
        return connection.inputStream.bufferedReader().use { stream: BufferedReader ->
            message() // the headers are in, so the client is listening
            JSONObject(generateSequence { stream.readLine() }.first { it.isNotBlank() })
        }
    }

    @Test
    fun on_aPumpMessageReachesItsStream() {
        turnOn()
        val message = ApiVersionResponse(3, 2)
        val got = streamed("/api/pump/messages") { service.onPumpMessageReceived(message) }
        assertEquals(JSONObject(message.jsonToString()).toString(), got.toString())
    }

    @Test
    fun on_anInternalMessageReachesItsStream() {
        turnOn()
        val got = streamed("/api/comm/messages") { service.onMessagingReceived("/to-phone/made-up", "hi".toByteArray(), "node") }
        assertEquals(listOf("/to-phone/made-up", "node", "hi", "6869"), listOf("path", "sourceNodeId", "dataString", "dataHex").map(got::getString))
    }
}
