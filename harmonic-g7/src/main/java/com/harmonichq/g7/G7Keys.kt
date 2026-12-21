/*
 * Harmonic: the G7 sign-on keys a build carries. The decoding is derived from xDrip+
 * (NightscoutFoundation/xDrip) at commit 0c90cd2, app/src/main/java/com/eveningoutpost/dexdrip/
 * utils/QRcodeUtils.java (deserializeQr2) and utils/DisplayQRCode.java (generateKeksBinaryPrefs).
 * Copyright JamOrHam and xDrip contributors; modified by Harmonic.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7

import com.harmonichq.g7.keks.util.Log
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.GZIPInputStream

/**
 * The three values from xDrip's key QR: the two certificates the phone sends and the private key it
 * signs the sensor's challenge with. They come only from a class-path resource packaged into the
 * build, never from a caller. No message, log line or [toString] names a byte of them.
 */
class G7Keys private constructor(
    internal val certificate1: ByteArray,
    internal val certificate2: ByteArray,
    internal val signingKey: ByteArray,
) {
    override fun toString() = "G7Keys(three values)"

    companion object {
        private const val TAG = "G7Keys"
        private const val BUNDLED = "/com/harmonichq/g7/g7-keys.txt"
        private const val MARKER = "xdp2:"
        private val NAMES = listOf("b__keks_p1", "b__keks_p2", "b__keks_p3")

        private val bundled: G7Keys? by lazy { fromClassPath(BUNDLED) }

        /**
         * The keys this build carries, from the git-ignored harmonic-g7/g7-keys.txt. Null when the
         * build has none (every CI build), or when the file fails a check, so the direct link stays off.
         */
        fun bundled(): G7Keys? = bundled

        /** The same loader for another class-path resource [name]. */
        fun fromClassPath(name: String): G7Keys? {
            val stream = G7Keys::class.java.getResourceAsStream(name) ?: return null
            val text = stream.use { it.readBytes() }.toString(Charsets.UTF_8).trim()
            return try {
                decode(text)
            } catch (e: Exception) {
                Log.d(TAG, "The key file could not be read: ${e.javaClass.simpleName}")
                null
            }
        }

        // xdp2:, then Base64 of gzip; inside, a big-endian 16-bit count, then per entry a 16-bit key
        // length, the UTF-8 key, a 16-bit value length and the value (QRcodeUtils.deserializeQr2).
        private fun decode(text: String): G7Keys? {
            if (!text.startsWith(MARKER)) {
                Log.d(TAG, "The key file is not xDrip's xdp2 form")
                return null
            }
            val raw = GZIPInputStream(ByteArrayInputStream(Base64.getDecoder().decode(text.substring(MARKER.length))))
                .use { it.readBytes() }
            val buffer = ByteBuffer.wrap(raw)
            val values = HashMap<String, ByteArray>()
            repeat(buffer.short.toInt() and 0xffff) {
                val key = ByteArray(buffer.short.toInt() and 0xffff).also { buffer.get(it) }.toString(Charsets.UTF_8)
                val value = ByteArray(buffer.short.toInt() and 0xffff).also { buffer.get(it) }
                if (key in NAMES) values[key] = value
            }
            for (name in NAMES) {
                val value = values[name]
                if (value == null) {
                    Log.d(TAG, "The key file has no $name")
                    return null
                }
                // Context.validateParts: each value must be over 100 bytes.
                if (value.size <= 100) {
                    Log.d(TAG, "The key file's $name is ${value.size} bytes, not over 100")
                    return null
                }
            }
            return G7Keys(values.getValue(NAMES[0]), values.getValue(NAMES[1]), values.getValue(NAMES[2]))
        }
    }
}
