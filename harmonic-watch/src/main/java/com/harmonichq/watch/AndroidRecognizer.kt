package com.harmonichq.watch

import android.annotation.TargetApi
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.FileInputStream
import java.io.IOException

/**
 * One of Android's speech recognizers, which [make] makes, handed a recording in place of the microphone. It gets it at the speed of speech: handed ten
 * seconds all at once, the one on his phone answered with one word (#430). Android lets the app do this only where it could use the microphone itself.
 */
@TargetApi(Build.VERSION_CODES.TIRAMISU)
class AndroidRecognizer private constructor(private val make: () -> SpeechRecognizer) : Recognizer {
    override suspend fun words(sound: Sound.Reading): String? = withContext(Dispatchers.Main) {
        val (from, to) = ParcelFileDescriptor.createPipe()
        var recognizer: SpeechRecognizer? = null
        val heard = CompletableDeferred<String>()
        var working: Job? = null
        try {
            recognizer = make()
            recognizer.setRecognitionListener(Listener(heard))
            recognizer.startListening(intent(from))
            working = launch { feed(sound, from, to, heard) }
            heard.await().ifEmpty { null }
        } finally {
            recognizer?.destroy()
            // A write that nobody reads ends with this.
            from.close()
            working?.cancel()
            to.close()
        }
    }

    /**
     * Hands [sound] over a tenth of a second at a time. The next is asked for, which counts the last as read, only once the pipe is empty: the pipe alone takes
     * 2 seconds or more, also when the recognizer listens to the phone's microphone and never reads it.
     * It gives up on a recognizer that takes none in [FIRST_MS], as it may be listening to the microphone, and on one that takes no more or gives no answer for [SILENT_MS].
     */
    private suspend fun feed(sound: Sound.Reading, from: ParcelFileDescriptor, to: ParcelFileDescriptor, heard: CompletableDeferred<String>) = withContext(Dispatchers.IO) {
        var movedMs = SystemClock.elapsedRealtime()
        launch {
            while (sound.waits || SystemClock.elapsedRealtime() - movedMs < if (sound.read == 0) FIRST_MS else SILENT_MS) delay(1_000)
            Timber.w("AndroidRecognizer: no answer")
            heard.complete("")
        }
        // Never closed: the pipe's end is [words]' to close.
        val unread = FileInputStream(from.fileDescriptor)
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(to).use { out ->
                var due = 0L
                while (true) {
                    val piece = sound.next()
                    movedMs = SystemClock.elapsedRealtime()
                    if (piece.isEmpty()) break
                    out.write(piece)
                    due = maxOf(due, movedMs) + 100
                    delay(due - SystemClock.elapsedRealtime())
                    while (unread.available() > 0) delay(10)
                }
            }
        } catch (e: IOException) {
            Timber.i("AndroidRecognizer: it stopped reading: ${e.message}")
        }
    }

    /** Its words, a part of the recording at a time, are [heard] once it ends. */
    private class Listener(private val heard: CompletableDeferred<String>) : RecognitionListener {
        private val said = mutableListOf<String>()

        private fun take(results: Bundle) {
            results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { said += it }
        }

        private fun done() {
            heard.complete(said.joinToString(" "))
        }

        override fun onSegmentResults(segmentResults: Bundle) = take(segmentResults)
        override fun onEndOfSegmentedSession() = done()
        override fun onResults(results: Bundle) {
            take(results)
            done()
        }
        override fun onError(error: Int) {
            Timber.w("AndroidRecognizer: error $error")
            // After any other, the rest of what he said is missing.
            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) done() else heard.complete("")
        }
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun intent(from: ParcelFileDescriptor) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, from)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Sound.RATE)
        // Without this a pause ends the reading early.
        .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)

    companion object {
        /** The next recognizer then still has the time to read a minute's recording before the watch, which waits 90 seconds after Done, gives up. */
        private const val FIRST_MS = 10_000L
        private const val SILENT_MS = 40_000L

        /** Those on this phone: the one that works on the phone itself, then Android's default, which may send the sound to its maker. */
        fun all(context: Context): List<Recognizer> = listOfNotNull(
            AndroidRecognizer { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.takeIf { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) },
            AndroidRecognizer { SpeechRecognizer.createSpeechRecognizer(context) }.takeIf { SpeechRecognizer.isRecognitionAvailable(context) },
        )
    }
}
