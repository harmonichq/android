package com.harmonichq.analysis.python

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * Kotlin's copy of Python's arithmetic against Python's own answers, bit for bit
 * (`src/test/python/python_arithmetic.py`, which wrote them with the Python version in the app).
 * `-Pharmonic.arithmetic=<file>` holds it to another file that script wrote, with many more.
 */
class PythonTest {
    private companion object {
        val cases: JsonObject = (System.getProperty("harmonic.arithmetic")?.let { File(it).inputStream() }
            ?: PythonTest::class.java.getResourceAsStream("/python-arithmetic.json.gz")!!)
            .let { GZIPInputStream(it).reader() }.use { JsonParser.parseReader(it).asJsonObject }
    }

    private fun each(name: String, check: (List<JsonElement>) -> Unit) = cases.getAsJsonArray(name).also { assertTrue(it.size() > 10) }.forEach { check(it.asJsonArray.toList()) }

    private val JsonElement.float get() = Double.fromBits(asString.toULong(16).toLong())
    private val JsonElement.floats get() = asJsonArray.map { it.float }

    /** The same bits, so that -0.0 is not 0.0. */
    private fun same(what: String, python: Double, kotlin: Double) = assertEquals("$what: $python, not $kotlin", python.toBits(), kotlin.toBits())

    @Test
    fun aNumberRoundsAsInPython() {
        each("round") { (x, digits, rounded) -> same("round(${x.float}, $digits)", rounded.float, round(x.float, digits.asInt)) }
        each("whole") { (x, rounded) -> assertEquals("round(${x.float})", rounded.asLong, round(x.float)) }
        each("fixed") { (x, digits, text) -> assertEquals(text.asString, fixed(x.float, digits.asInt)) }
    }

    @Test
    fun aListComesToWhatItDoesInPython() {
        for (case in cases.getAsJsonArray("lists").map { it.asJsonObject }) {
            val xs = case["xs"].floats
            same("sum($xs)", case["sum"].float, sum(xs))
            same("fsum($xs)", case["fsum"].float, fsum(xs))
            same("fmean($xs)", case["fmean"].float, fmean(xs))
            same("mean($xs)", case["mean"].float, mean(xs))
            same("median($xs)", case["median"].float, median(xs))
            if (xs.size > 1) same("stdev($xs)", case["stdev"].float, stdev(xs))
            case["quarters"].floats.zip(quantiles(xs, 4)).also { assertEquals(3, it.size) }.forEach { (python, kotlin) -> same("quarters of $xs", python, kotlin) }
            val hundredths = quantiles(xs, 100).also { assertEquals(99, it.size) }
            case["hundredths"].floats.forEachIndexed { i, python -> same("hundredths of $xs", python, hundredths[i * 12]) }
        }
        same("sum of none", 0.0, sum(emptyList()))
    }

    @Test
    fun aSeedDrawsWhatItDrawsInPython() {
        for (case in cases.getAsJsonArray("draws").map { it.asJsonObject }) {
            val random = PythonRandom(case["seed"].asInt)
            for ((n, drawn) in case.getAsJsonArray("draws").map { it.asJsonArray.toList() }) {
                if (n.asInt > 0) assertEquals(drawn.asInt, random.randrange(n.asInt))
                else assertEquals(drawn.asJsonArray.map { it.asInt }, random.choices(Numbers(-n.asInt), 3))
            }
        }
    }

    /** 0 up to [size], not one of them made ahead. */
    private class Numbers(override val size: Int) : AbstractList<Int>() {
        override fun get(index: Int) = index
    }

    @Test
    fun aFloatIsWrittenAsInPython() = each("repr") { (x, text) -> assertEquals(text.asString, repr(x.float)) }

    @Test
    fun aFingerprintsTextIsPythons() = each("json") { (value, spaced, compact) ->
        assertEquals(spaced.asString, json(plain(value), compact = false))
        assertEquals(compact.asString, json(plain(value), compact = true))
    }

    private fun plain(e: JsonElement): Any? = when {
        e.isJsonNull -> null
        e.isJsonArray -> e.asJsonArray.map(::plain)
        e.isJsonObject -> e.asJsonObject.let { o -> o["float"]?.float ?: o.entrySet().associate { it.key to plain(it.value) } }
        e.asJsonPrimitive.isBoolean -> e.asBoolean
        e.asJsonPrimitive.isString -> e.asString
        else -> e.asLong
    }
}
