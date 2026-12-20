package com.harmonichq.g7

import com.harmonichq.g7.keks.util.Log
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.zip.GZIPInputStream

/** The loader, against made-up key files only; no test reads the build's own key resource. */
class G7KeysTest {
    private val logs = ArrayList<String>()

    @Before
    fun captureLog() {
        Log.sink = java.util.function.BiConsumer { tag, msg -> logs += "$tag :: $msg" }
    }

    @After
    fun releaseLog() {
        Log.sink = null
    }

    @Test
    fun theMadeUpResource_loadsThreeValues() {
        val keys = G7Keys.fromClassPath(FakeG7.MADE_UP_KEYS)

        assertNotNull(keys)
        assertEquals(listOf(160, 170, 150), listOf(keys!!.certificate1.size, keys.certificate2.size, keys.signingKey.size))
        assertEquals("G7Keys(three values)", keys.toString())
    }

    @Test
    fun aNameWithNoResource_givesNull() {
        assertNull(G7Keys.fromClassPath("/com/harmonichq/g7/no-such-keys.txt"))
    }

    @Test
    fun aMissingValue_givesNull_withAReasonNamingNoValue() {
        assertRefused("made-up-missing-value.txt", "b__keks_p3")
    }

    @Test
    fun aValueOf100Bytes_givesNull_withAReasonNamingNoValue() {
        assertRefused("made-up-short-value.txt", "100 bytes")
    }

    @Test
    fun textThatIsNotXdp2_givesNull_withAReason() {
        assertRefused("made-up-not-xdp2.txt", "xdp2")
    }

    private fun assertRefused(file: String, reason: String) {
        assertNull(G7Keys.fromClassPath("/com/harmonichq/g7/$file"))

        assertEquals(1, logs.size)
        assertTrue(logs[0], logs[0].contains(reason))
        for (value in values(file)) {
            val prefix = value.copyOfRange(0, 8).joinToString("") { "%02x".format(it) }
            assertFalse(logs[0].contains(prefix, ignoreCase = true))
        }
    }

    // The values in a made-up file, read here independently of the loader.
    private fun values(file: String): List<ByteArray> {
        val text = javaClass.getResourceAsStream("/com/harmonichq/g7/$file")!!.use { it.readBytes() }.toString(Charsets.UTF_8).trim()
        if (!text.startsWith("xdp2:")) return emptyList()
        val raw = GZIPInputStream(Base64.getDecoder().decode(text.substring(5)).inputStream()).use { it.readBytes() }
        val buffer = java.nio.ByteBuffer.wrap(raw)
        return (0 until buffer.short).map {
            val keyLength = buffer.short.toInt()
            buffer.position(buffer.position() + keyLength)
            ByteArray(buffer.short.toInt()).also { v -> buffer.get(v) }
        }
    }
}
