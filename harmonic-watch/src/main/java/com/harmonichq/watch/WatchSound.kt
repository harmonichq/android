package com.harmonichq.watch

import android.os.PowerManager
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/** Reads a recording into words. In the app it is one of Android's ([AndroidRecognizer]); in the tests a fake. */
interface Recognizer {
    /** The words in [sound], read from its beginning and as it comes, or null when it heard none. */
    suspend fun words(sound: Sound.Reading): String?
}

/**
 * What he says into the watch (#430), from its pieces to the words. The watch sends the pieces while he talks, and they are read as they come. One recording
 * at a time, in memory alone: it is let go once it is read or dropped, when another begins, or when its end does not come.
 *
 * The [recognizers] are asked in their order, each from the beginning. Words from one that did not read the whole recording do not count: Android's may have
 * listened to the phone's own microphone instead.
 */
class WatchSound(private val scope: CoroutineScope, private val power: PowerManager? = null, private val recognizers: () -> List<Recognizer>) {
    private class Recording(val meal: String) {
        val sound = Sound()
        val opus = OpusStream(sound)
        var pieces = 0
        /** A piece is missing, or could not be decoded: it gives no words. */
        var broken = false
        var words: Deferred<String?>? = null
        /** He is done, and it is being read, or its meal worked out with the [sound] gone. */
        var ended = false
        /** Lets it go when its end does not come. */
        var kept: Job? = null
        /** The phone would sleep between the pieces, and while it is read. */
        var awake: PowerManager.WakeLock? = null

        fun drop() {
            kept?.cancel()
            words?.cancel()
            opus.close()
            awake?.release()
        }
    }

    private var now: Recording? = null

    /** Piece [n], from 0, of the recording of [meal]. One that came before changes nothing. */
    @Synchronized
    fun piece(meal: String, n: Int, ogg: ByteArray) {
        val r = now?.takeIf { it.meal == meal } ?: begin(meal)
        if (n < r.pieces) return
        if (n > r.pieces) r.broken = true
        r.pieces++
        r.decode { add(ogg) }
        if (r.words == null && !r.broken) {
            r.awake = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "harmonic:meal")?.apply { setReferenceCounted(false); acquire(AWAKE_MS) }
            r.words = scope.async { read(r.sound) }
        }
    }

    private fun begin(meal: String): Recording {
        now?.let(::letGo)
        val r = Recording(meal)
        now = r
        // Its end may never come, when the watch is out of reach, or the link may stop before it.
        r.kept = scope.launch(start = CoroutineStart.UNDISPATCHED) { try { delay(LONGEST_MS) } finally { if (!r.ended) letGo(r) } }
        return r
    }

    /** He is done, after so many [pieces]: [then] gets the words, empty when none were heard. The phone is kept awake until it is through. */
    suspend fun end(meal: String, pieces: Int, then: suspend (String) -> Unit) {
        val r = synchronized(this) { now?.takeIf { it.meal == meal && !it.ended }?.also { it.ended = true } } ?: return then("")
        try {
            r.kept?.cancel()
            if (r.pieces != pieces) r.broken = true
            r.decode { end() }
            r.sound.end()
            val words = if (r.broken) "" else try {
                r.words?.await().orEmpty()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                // He dropped it, or speaks another.
                return
            }
            r.sound.forget()
            then(words)
        } finally {
            letGo(r)
        }
    }

    @Synchronized
    fun drop(meal: String) {
        now?.takeIf { it.meal == meal }?.let(::letGo)
    }

    @Synchronized
    private fun letGo(r: Recording) {
        if (now !== r) return
        now = null
        r.drop()
    }

    private fun Recording.decode(step: OpusStream.() -> Unit) {
        if (broken) return
        try {
            opus.step()
        } catch (e: Exception) {
            Timber.w(e, "WatchSound: the sound could not be decoded")
            broken = true
        }
    }

    private suspend fun read(sound: Sound): String? = withTimeoutOrNull(LONGEST_MS) {
        for (recognizer in recognizers()) {
            val reading = sound.Reading()
            val words = try {
                recognizer.words(reading)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "WatchSound: a recognizer failed")
                null
            }
            Timber.i("WatchSound: ${if (words == null) "no words" else "words"}, read ${reading.read} of ${sound.length} bytes")
            if (words != null && reading.whole) return@withTimeoutOrNull words
            // The next one gets a moment for this one to let go.
            delay(NEXT_MS)
        }
        null
    }

    private companion object {
        /** He talks for a minute at most, and the watch waits a minute and a half for the words. */
        const val LONGEST_MS = 150_000L
        const val NEXT_MS = 500L
        /** A recording at its longest, and a minute and a half to work the meal out. */
        const val AWAKE_MS = LONGEST_MS + 90_000
    }
}

/** 16 kHz mono 16-bit sound that may still be arriving. */
class Sound {
    private class Bytes : ByteArrayOutputStream() {
        fun piece(from: Int, to: Int): ByteArray = buf.copyOfRange(from, to)
    }
    private var all = Bytes()
    /** How many bytes there are, and whether that is all. */
    private val state = MutableStateFlow(0 to false)
    val length get() = state.value.first
    val ended get() = state.value.second

    @Synchronized
    fun add(pcm: ByteArray) {
        all.write(pcm, 0, pcm.size)
        state.value = all.size() to false
    }

    @Synchronized
    fun end() {
        state.value = all.size() to true
    }

    /** It was read: nothing of it is kept. */
    @Synchronized
    fun forget() {
        all = Bytes()
        end()
    }

    @Synchronized
    private fun piece(from: Int, to: Int) = all.piece(from, to)

    /** One recognizer's way through it, from the beginning. */
    inner class Reading {
        /** How much was read, which a piece is once the one after it is asked for. */
        var read = 0
            private set
        private var given = 0
        /** It waits for more to arrive. */
        @Volatile var waits = false
            private set
        val whole get() = ended && read == length

        /** The next tenth of a second, once it is there. Shorter only at the end, after which it is empty. */
        suspend fun next(): ByteArray {
            read += given
            waits = true
            val there = state.first { (length, ended) -> ended || length >= read + TENTH }.first
            waits = false
            return piece(read, minOf(there, read + TENTH)).also { given = it.size }
        }
    }

    companion object {
        const val RATE = 16_000
        /** The bytes of a tenth of a second. */
        private const val TENTH = RATE / 10 * 2
    }
}
