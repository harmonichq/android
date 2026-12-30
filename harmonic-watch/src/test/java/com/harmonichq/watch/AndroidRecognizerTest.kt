package com.harmonichq.watch

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import java.io.FileInputStream
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowParcelFileDescriptor
import org.robolectric.shadows.ShadowSpeechRecognizer
import org.robolectric.shadows.ShadowSystemClock

/** What Android's recognizer took of a recording of one second, which its pipe could hold whole. The recognizer is Robolectric's, and the sound made up. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidRecognizerTest {
    private val sound = Sound().apply { add(ByteArray(2 * Sound.RATE)); end() }
    private var reading = sound.Reading()

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            assertTrue(what, System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    /** The app runs for so long. */
    private fun runs(ms: Long) = repeat((ms / 5).toInt()) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(5)
    }

    private fun listens(): Deferred<String?> {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val recognizer = AndroidRecognizer.all(ApplicationProvider.getApplicationContext<Application>()).first()
        return CoroutineScope(Dispatchers.Default).async { recognizer.words(reading) }.also {
            until("it was asked") { ShadowSpeechRecognizer.getLatestSpeechRecognizer()?.let { r -> shadowOf(r).lastRecognizerIntent } != null }
        }
    }

    private val asked get() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

    private fun hears(words: String, heard: Deferred<String?>): String? {
        asked.triggerOnResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(words)) })
        until("its words came") { heard.isCompleted }
        return heard.getCompleted()
    }

    @Test fun `a recognizer that never reads the recording did not read it, though its pipe took it`() {
        val heard = listens()
        // Longer than the recording.
        repeat(300) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertEquals("a voice in the room", hears("a voice in the room", heard))
        assertFalse(reading.whole)
        assertEquals(0, reading.read)
    }

    /** A part of the recording was heard as [words], and then it failed with [error]. */
    private fun fails(words: String, error: Int): String? {
        val heard = listens()
        asked.listener.onSegmentResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(words)) })
        asked.triggerOnError(error)
        until("it answered") { heard.isCompleted }
        ShadowSpeechRecognizer.reset()
        return heard.getCompleted()
    }

    /** Robolectric has no trigger for a part of a recording. */
    private val ShadowSpeechRecognizer.listener: RecognitionListener get() {
        val state = ShadowSpeechRecognizer::class.java.getDeclaredMethod("getState").apply { isAccessible = true }(this)
        return state.javaClass.getDeclaredField("recognitionListener").apply { isAccessible = true }.get(state) as RecognitionListener
    }

    @Test fun `what was heard counts when nothing more was said, and not when it failed partway`() {
        assertEquals("rice", fails("rice", SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals("rice", fails("rice", SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertNull(fails("rice", SpeechRecognizer.ERROR_NETWORK))
        assertNull(fails("rice", SpeechRecognizer.ERROR_SERVER_DISCONNECTED))
    }

    @Test fun `one that takes none of it is given up after ten seconds, and one that took it is not`() {
        val none = listens()
        runs(200)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(8))
        runs(1_500)
        assertFalse("it may be slow to start", none.isCompleted)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        until("it was given up") { none.isCompleted }
        assertNull(none.getCompleted())
        ShadowSpeechRecognizer.reset()
        reading = sound.Reading()
        val began = listens()
        @Suppress("DEPRECATION") val pipe = FileInputStream(asked.lastRecognizerIntent.getParcelableExtra<ParcelFileDescriptor>(RecognizerIntent.EXTRA_AUDIO_SOURCE)!!.fileDescriptor)
        until("it took it") { pipe.read(ByteArray(3200)); reading.whole }
        ShadowSystemClock.advanceBy(Duration.ofSeconds(11))
        runs(1_500)
        assertFalse(began.isCompleted)
        began.cancel()
    }

    @Test @Config(shadows = [Pipes::class, RefusingRecognizer::class]) fun `the pipe is closed when the recognizer does not start`() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        for (refuses in listOf("make", "start")) {
            RefusingRecognizer.refuses = refuses
            val recognizer = AndroidRecognizer.all(ApplicationProvider.getApplicationContext<Application>()).first()
            val heard = CoroutineScope(SupervisorJob() + Dispatchers.Default).async { recognizer.words(reading) }
            until(refuses) { heard.isCompleted }
            assertEquals("made up", heard.getCompletionExceptionOrNull()!!.message)
            assertEquals(refuses, listOf(false, false), Pipes.last.map { it.fileDescriptor.valid() })
        }
    }

    @Test fun `one that reads it to its end did`() {
        val heard = listens()
        @Suppress("DEPRECATION") val from = asked.lastRecognizerIntent.getParcelableExtra<ParcelFileDescriptor>(RecognizerIntent.EXTRA_AUDIO_SOURCE)!!
        val pipe = FileInputStream(from.fileDescriptor)
        var got = 0
        until("it read all") { got += maxOf(0, pipe.read(ByteArray(1000))); reading.whole }
        assertEquals(2 * Sound.RATE, got)
        assertEquals("rice and beans", hears("rice and beans", heard))
        assertTrue(reading.whole)
    }
}

/** Keeps the [last] pipe made. */
@Implements(ParcelFileDescriptor::class)
class Pipes : ShadowParcelFileDescriptor() {
    companion object {
        var last = emptyList<ParcelFileDescriptor>()

        @JvmStatic @Implementation(methodName = "createPipe")
        fun make(): Array<ParcelFileDescriptor> = ShadowParcelFileDescriptor.createPipe().also { last = it.toList() }
    }
}

/** Android's recognizer when it cannot be made, or does not start. */
@Implements(SpeechRecognizer::class)
class RefusingRecognizer : ShadowSpeechRecognizer() {
    @Implementation
    override fun startListening(intent: Intent) = if (refuses == "start") error("made up") else super.startListening(intent)

    companion object {
        var refuses = ""

        @JvmStatic @Implementation(methodName = "createOnDeviceSpeechRecognizer")
        fun make(context: Context): SpeechRecognizer = if (refuses == "make") error("made up") else ShadowSpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    }
}
