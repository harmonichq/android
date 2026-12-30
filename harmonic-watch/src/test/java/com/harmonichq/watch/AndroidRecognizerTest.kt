package com.harmonichq.watch

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import java.io.FileInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer

/** What Android's recognizer took of a recording of one second, which its pipe could hold whole. The recognizer is Robolectric's, and the sound made up. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidRecognizerTest {
    private val sound = Sound().apply { add(ByteArray(2 * Sound.RATE)); end() }
    private val reading = sound.Reading()

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            assertTrue(what, System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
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
