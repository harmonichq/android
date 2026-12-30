package com.harmonichq.watch

import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.Quote
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import android.app.Application
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSystemClock

/** A meal spoken into the watch (#430): its sound, its words and its carbs, over a fake pump. The recordings are made up, and the test decoder gives back what it is given. */
@RunWith(RobolectricTestRunner::class)
class WatchMealsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val pump = FakePump()
    private val sent = java.util.Collections.synchronizedList(mutableListOf<Map<String, Any>>())
    private val feed = object : GlucoseFeed {
        override fun latest(): GlucoseReading? = null
        override fun since(sinceMs: Long) = emptyList<GlucoseReading>()
        override val changes = MutableStateFlow<GlucoseReading?>(null)
    }
    private val quotes = BolusQuotes { carbs, _ -> Quote.of(carbs, null, total = carbs / 10.0, fromCarbs = carbs / 10.0, fromBloodSugar = 0.0, carbRatio = 10_000, target = 110, correctionFactor = 50) }
    private val advice = FakeAdvice { requests }
    private val meals = FakeWatchMeals()
    private var recognizers = listOf<Recognizer>(FakeRecognizer("rice and beans"))
    private val power = ApplicationProvider.getApplicationContext<Application>().getSystemService(PowerManager::class.java)
    /** Whether the phone was kept awake as each answer to what he said went out. */
    private val awake = mutableListOf<Boolean>()
    private fun awake() = ShadowPowerManager.getLatestWakeLock()?.isHeld == true
    private lateinit var requests: BolusRequests
    private lateinit var link: WatchLink
    /** Messages of this type cannot be sent. */
    private var unsent: String? = null

    @Before fun setUp() {
        requests = BolusRequests.open(tmp.newFolder(), pump)
        pump.phone = requests
        link = link()
    }

    /** The link as the pump service makes it each time it starts. */
    private fun link() = WatchLink({ if (it["type"] == unsent) error("made up"); sent += it; if (it["type"] in listOf("words", "meal")) awake += awake() }, { requests }, quotes, feed, pump, advice = advice, meals = meals, sound = WatchSound(CoroutineScope(Dispatchers.Default), power) { recognizers })

    private fun message(type: String, id: String, vararg fields: Pair<String, Any>, sentAt: Long = System.currentTimeMillis() / 1000) =
        hashMapOf<Any, Any>("v" to 2, "type" to type, "id" to id, "sentAt" to sentAt.toInt()).apply { putAll(fields) }
    private fun handle(type: String, id: String, vararg fields: Pair<String, Any>, sentAt: Long = System.currentTimeMillis() / 1000) = runBlocking { link.handle(message(type, id, *fields, sentAt = sentAt)) }
    private fun last(type: String) = synchronized(sent) { sent.last { it["type"] == type } }
    private fun types() = synchronized(sent) { sent.map { it["type"] } } - "state"
    /** Garmin's SDK hands a byte array over as a list of bytes. */
    private fun piece(n: Int, bytes: ByteArray, meal: String = "m1") = handle("sound", "s$n", "meal" to meal, "n" to n, "sound" to bytes.toList())
    private fun end(pieces: Int, meal: String = "m1") = handle("soundEnd", "e$meal", "meal" to meal, "pieces" to pieces)

    /** [ogg] in three pieces, cut anywhere. */
    private fun three() = OGG.toList().chunked(OGG.size / 3 + 1).map { it.toByteArray() }

    /** The meal m1, spoken and worked out. */
    private fun spoken() {
        three().forEachIndexed { n, bytes -> piece(n, bytes) }
        end(3)
    }

    @Test fun `the pieces make one recording, one sent twice too, and the words go out before the meal`() {
        val (a, b, c) = three()
        piece(0, a); piece(1, b); piece(1, b); piece(2, c)
        end(3)
        assertEquals(listOf("words", "meal"), types())
        assertEquals(mapOf("v" to 2, "type" to "words", "meal" to "m1", "words" to "rice and beans"), last("words"))
        assertEquals(listOf("m1" to "rice and beans"), meals.worked)
        // 48 kHz down to 16.
        assertEquals(SOUND.size / 3, (recognizers.single() as FakeRecognizer).read)
    }

    @Test fun `the meal goes out as Meal has it, a food with no figures with no carbs and no total`() {
        meals.meal = WatchMeal(listOf(WatchFood("Soup", "Not found", false, null), WatchFood("Toast", "1 slice, unsure", true, 19)), listOf("Tomatoes"))
        spoken()
        assertEquals(
            mapOf(
                "v" to 2, "type" to "meal", "meal" to "m1", "leftOut" to listOf("Tomatoes"),
                "foods" to listOf(mapOf("name" to "Soup", "under" to "Not found"), mapOf("name" to "Toast", "under" to "1 slice, unsure", "unsure" to true, "carbs" to 19)),
            ),
            last("meal"),
        )
        meals.meal = MEAL
        three().forEachIndexed { n, bytes -> piece(n, bytes, "m2") }
        end(3, "m2")
        assertEquals(68, last("meal")["total"])
    }

    @Test fun `with a piece missing nothing was heard, and no file is written`() {
        val (a, _, c) = three()
        val before = files()
        piece(0, a); piece(2, c)
        end(3)
        assertEquals(mapOf("v" to 2, "type" to "words", "meal" to "m1", "words" to ""), last("words"))
        // The last ones are missing, or all.
        piece(0, a, "m2")
        end(3, "m2")
        end(3, "m3")
        assertEquals(listOf("words", "words", "words"), types())
        assertEquals("", last("words")["words"])
        assertTrue(meals.worked.isEmpty())
        assertEquals(before, files())
    }

    private fun files() = org.robolectric.RuntimeEnvironment.getApplication().dataDir.walk().filter { it.isFile }.map { it.path }.toSet()

    @Test fun `sound that is no recording gives no words`() {
        piece(0, ByteArray(600) { 7 })
        end(1)
        assertEquals("", last("words")["words"])
    }

    @Test fun `words that are not from the whole recording do not count, and the next recognizer reads it from the beginning`() {
        val live = FakeRecognizer("a voice in the room", reads = 1)
        val next = FakeRecognizer("rice and beans")
        recognizers = listOf(live, next)
        spoken()
        assertEquals("rice and beans", last("words")["words"])
        assertEquals(SOUND.size / 3, next.read)
        recognizers = listOf(live, FakeRecognizer(null))
        three().forEachIndexed { n, bytes -> piece(n, bytes, "m2") }
        end(3, "m2")
        assertEquals("", last("words")["words"])
    }

    @Test fun `the sound is let go once the words are there, before the meal is worked out`() {
        lateinit var kept: Sound.Reading
        val first = object : Recognizer {
            override suspend fun words(sound: Sound.Reading): String? { kept = sound; return null }
        }
        recognizers = listOf(first, FakeRecognizer("rice and beans"))
        var left = -1
        meals.working = { left = kept.next().size }
        spoken()
        assertEquals("rice and beans", last("words")["words"])
        assertEquals(0, left)
    }

    @Test fun `the phone is kept awake from the first piece until the meal is sent`() {
        assertFalse(awake())
        three().forEachIndexed { n, bytes -> piece(n, bytes); assertTrue(awake()) }
        meals.working = { assertTrue("while it is worked out", awake()) }
        end(3)
        assertEquals("words, then meal", listOf(true, true), awake)
        assertFalse(awake())
    }

    @Test fun `it may sleep again once a recording is dropped, or nothing was heard in it`() {
        piece(0, three()[0])
        assertTrue(awake())
        handle("soundDrop", "x1", "meal" to "m1")
        assertFalse(awake())
        recognizers = listOf(FakeRecognizer(null))
        three().forEachIndexed { n, bytes -> piece(n, bytes, "m2") }
        end(3, "m2")
        assertFalse(awake())
        // The last pieces are missing.
        piece(0, three()[0], "m3")
        end(3, "m3")
        assertFalse(awake())
    }

    /** It never answers. */
    private class StuckRecognizer : Recognizer {
        @Volatile var asked = false
        @Volatile var ended = false
        override suspend fun words(sound: Sound.Reading): String? {
            asked = true
            try { awaitCancellation() } finally { ended = true }
        }
    }

    /** m1 is spoken to its end, and still being read by the one returned. */
    private fun stillRead() = StuckRecognizer().also { stuck ->
        recognizers = listOf(stuck)
        three().forEachIndexed { n, bytes -> piece(n, bytes) }
        reading = thread { failed = runCatching { end(3) }.exceptionOrNull() }
        until { stuck.asked && reading.state in listOf(Thread.State.WAITING, Thread.State.TIMED_WAITING) }
    }
    private lateinit var reading: Thread
    private var failed: Throwable? = null
    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) { assertTrue(System.nanoTime() < end); Thread.sleep(5) }
    }

    @Test fun `another recording ends one that is still being read`() {
        val stuck = stillRead()
        recognizers = listOf(FakeRecognizer("toast"))
        three().forEachIndexed { n, bytes -> piece(n, bytes, "m2") }
        until { stuck.ended && !reading.isAlive }
        assertNull(failed)
        end(3, "m2")
        assertEquals(listOf("words", "meal"), types())
        assertEquals("toast" to "m2", last("words").run { get("words") to get("meal") })
        assertFalse(awake())
    }

    @Test fun `a recording he drops while it is being read is let go`() {
        val stuck = stillRead()
        assertTrue(awake())
        handle("soundDrop", "x1", "meal" to "m1")
        until { stuck.ended && !reading.isAlive }
        assertNull(failed)
        assertTrue(types().isEmpty())
        assertFalse(awake())
    }

    @Test fun `it may sleep again when the meal cannot be worked out`() {
        meals.working = { error("made up") }
        assertThrows(IllegalStateException::class.java) { spoken() }
        assertFalse(awake())
    }

    @Test fun `it may sleep after four minutes, whatever becomes of the meal`() {
        piece(0, three()[0])
        ShadowSystemClock.advanceBy(Duration.ofSeconds(239))
        assertTrue(awake())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
        assertFalse(awake())
    }

    @Test fun `a recording he dropped gives nothing`() {
        piece(0, three()[0])
        handle("soundDrop", "x1", "meal" to "m1")
        assertTrue(types().isEmpty())
        three().forEachIndexed { n, bytes -> piece(n, bytes, "m2") }
        end(3, "m2")
        assertEquals("m2", last("words")["meal"])
    }

    @Test fun `its end sent again brings the words and the meal again, and nothing is worked out twice`() {
        spoken()
        end(3)
        assertEquals(listOf("words", "meal", "words", "meal"), types())
        assertEquals(1, meals.worked.size)
    }

    @Test fun `the state says whether the phone can listen, and goes out when that changes`() {
        handle("refresh", "r1")
        assertEquals("open", last("state")["speak"])
        assertFalse(link.changed())
        meals.speak = WatchSpeak.READY
        assertTrue(link.changed())
        handle("refresh", "r2")
        assertEquals("ready", last("state")["speak"])
        meals.speak = null
        handle("refresh", "r3")
        assertFalse(last("state").containsKey("speak"))
    }

    @Test fun `a tap on a microphone that is off lets the phone ask for it once more`() {
        meals.speak = WatchSpeak.MIC
        handle("refresh", "r1")
        assertEquals(0, meals.askedForMicrophone)
        handle("askMic", "a1")
        assertEquals(1, meals.askedForMicrophone)
        assertTrue("it has no answer", types().isEmpty())
    }

    // Saving it

    private fun save(id: String = "v1", sentAt: Long = System.currentTimeMillis() / 1000) = handle("mealSave", id, "meal" to "m1", sentAt = sentAt)

    @Test fun `what came of a save is answered under its id`() {
        save()
        assertEquals(mapOf("v" to 2, "type" to "mealSaved", "id" to "v1", "meal" to "m1", "outcome" to "saved"), last("mealSaved"))
        meals.saves = WatchSaved(WatchSaved.Outcome.NOT_SAVED, "Can't reach SparkyFitness")
        save("v2")
        assertEquals(mapOf("v" to 2, "type" to "mealSaved", "id" to "v2", "meal" to "m1", "outcome" to "notSaved", "why" to "Can't reach SparkyFitness"), last("mealSaved"))
        meals.saves = WatchSaved(WatchSaved.Outcome.CHANGED)
        save("v3")
        assertEquals("changed", last("mealSaved")["outcome"])
    }

    @Test fun `a late save is not acted on`() {
        save(sentAt = System.currentTimeMillis() / 1000 - 61)
        assertEquals(0, meals.saved)
        assertTrue(types().isEmpty())
    }

    // Its carbs

    private fun bolus(id: String = "b1") = handle("bolus", id, "units" to 680, "carbs" to 68, "meal" to "m1")
    private fun carbs(id: String = "c1") = handle("carbs", id, "grams" to 68, "meal" to "m1")
    private fun result(id: String, outcome: String, vararg more: Pair<String, Any>) = mapOf("v" to 2, "type" to "result", "id" to id, "outcome" to outcome) + more

    @Test fun `a bolus for a meal goes once, and only while its carbs can be taken`() {
        meals.unused = true
        repeat(2) {
            bolus()
            assertEquals(result("b1", "sent", "carbs" to 68), last("result"))
        }
        assertEquals(listOf("m1 b1 bolus 68"), meals.fed)
        assertEquals(6800L, pump.boluses.single().totalVolume)
        pump.finish()
        bolus("b2")
        assertEquals(result("b2", "notSent", "gone" to true), last("result"))
        // The same request again, also if they could be taken by now.
        meals.unused = true
        bolus("b2")
        assertEquals(result("b2", "notSent", "gone" to true), last("result"))
        assertTrue(meals.unused)
        assertEquals(1, pump.boluses.size)
    }

    @Test fun `the carbs are given back when the pump did not get the bolus, and not when it gave no answer`() {
        meals.unused = true
        pump.connected = false
        bolus()
        assertEquals("notSent", last("result")["outcome"])
        assertFalse("he can try again", last("result").containsKey("gone"))
        assertTrue(meals.unused && meals.fed.isEmpty())
        pump.connected = true
        pump.answersBolus = false
        runTest { link.handle(message("bolus", "b2", "units" to 680, "carbs" to 68, "meal" to "m1")) }
        assertEquals("noAnswer", last("result")["outcome"])
        assertFalse(meals.unused)
        assertEquals("the pump may have it", listOf("m1 b2 bolus 68"), meals.fed)
    }

    @Test fun `a meal's carbs are logged once and have no entry of their own in his diary`() {
        meals.unused = true
        repeat(2) { carbs() }
        assertEquals(result("c1", "logged"), last("result"))
        // Its answer was lost, and Try again is a new request.
        carbs("c2")
        assertEquals(result("c2", "logged"), last("result"))
        assertEquals(listOf(68), advice.logged.map { it.grams })
        assertEquals(listOf(false), advice.diary)
        assertEquals(listOf("m1 c1 carbs 68"), meals.fed)
        // The watch has the meal saved before each tap, and by now its carbs are used: by this very log.
        meals.saves = WatchSaved(WatchSaved.Outcome.CHANGED)
        save("v2")
        assertEquals("saved", last("mealSaved")["outcome"])
        assertEquals(0, meals.saved)
        handle("carbs", "c3", "grams" to 20)
        assertEquals("his own have", listOf(false, true), advice.diary)
    }

    @Test fun `carbs of a saved meal typed on the watch are in his diary once`() {
        meals.typable = 68
        handle("carbs", "c1", "grams" to 68, "candy" to "k1", "count" to 4)
        handle("carbs", "c2", "grams" to 20)
        handle("carbs", "c3", "grams" to 68, sentAt = System.currentTimeMillis() / 1000 - 61)
        repeat(2) { handle("carbs", "c4", "grams" to 68) }
        handle("carbs", "c5", "grams" to 68)
        assertEquals("candy, others, the meal's and then his own", listOf(true, true, false, true), advice.diary)
        assertEquals(listOf("typed c4 carbs 68"), meals.fed)
    }

    @Test fun `a bolus for carbs typed on the watch uses the meal's`() {
        meals.typable = 68
        fun typed(id: String) = handle("bolus", id, "units" to 680, "carbs" to 68)
        pump.connected = false
        typed("b1")
        assertEquals("nothing was sent", 68, meals.typable)
        pump.connected = true
        typed("b2")
        assertEquals(null, meals.typable)
        meals.typable = 68
        typed("b2")
        assertEquals("the same request again", 68, meals.typable)
    }

    @Test fun `a meal it logged is logged still after the pump service started again`() {
        meals.unused = true
        carbs()
        link = link()
        meals.saves = WatchSaved(WatchSaved.Outcome.CHANGED)
        save()
        assertEquals("saved", last("mealSaved")["outcome"])
        carbs("c2")
        assertEquals(result("c2", "logged"), last("result"))
        assertEquals(1, advice.logged.size)
    }

    @Test fun `a meal it logged is logged also when the watch could not be told`() {
        meals.unused = true
        unsent = "result"
        assertThrows(IllegalStateException::class.java) { carbs() }
        unsent = null
        carbs("c2")
        assertEquals(result("c2", "logged"), last("result"))
        assertEquals(1, advice.logged.size)
    }

    @Test fun `carbs that were used already are not logged`() {
        carbs()
        assertEquals(result("c1", "notLogged", "gone" to true), last("result"))
        assertTrue(advice.logged.isEmpty())
    }

    @Test fun `carbs that were not logged can be used again`() {
        meals.unused = true
        handle("carbs", "c1", "grams" to 68, "meal" to "m1", sentAt = System.currentTimeMillis() / 1000 - 61)
        assertEquals(result("c1", "notLogged"), last("result"))
        assertTrue(meals.unused)
    }

    companion object {
        val MEAL = WatchMeal(listOf(WatchFood("Rice", "1 cup, estimated", false, 45), WatchFood("Beans", "1/2 cup, estimated", false, 23)), total = 68)

        /** What the packets of [OGG] hold. */
        private val SOUND = ByteArray(1800) { (it % 100).toByte() }

        /** A recording as the watch makes one: two packets of headings, then sound. */
        val OGG: ByteArray = ByteArrayOutputStream().apply {
            val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).put("OpusHead".toByteArray()).put(1).put(1).putShort(0).putInt(16_000).putShort(0).put(0).array()
            for (packets in listOf(listOf(head), listOf("OpusTags".toByteArray()), SOUND.toList().chunked(300).map { it.toByteArray() })) {
                val lengths = packets.flatMap { p -> List(p.size / 255) { 255 } + p.size % 255 }
                write("OggS".toByteArray() + ByteArray(22) + lengths.size.toByte() + lengths.map { it.toByte() })
                packets.forEach(::write)
            }
        }.toByteArray()
    }
}

/** It hears [words] in any recording, and stops after [reads] pieces of it. */
private class FakeRecognizer(private val words: String?, private val reads: Int = Int.MAX_VALUE) : Recognizer {
    /** How many bytes it was given. */
    var read = 0
    override suspend fun words(sound: Sound.Reading): String? {
        read = 0
        repeat(reads) {
            val piece = sound.next()
            if (piece.isEmpty()) return words
            read += piece.size
        }
        return words
    }
}

/** Meals as the phone would have them: any words are [meal], and its carbs can be taken while they are [unused]. */
internal class FakeWatchMeals : WatchMeals {
    override var logged: String? = null
    override var speak: WatchSpeak? = WatchSpeak.OPEN
    var askedForMicrophone = 0
    override fun askForMicrophone() { askedForMicrophone++ }
    var meal = WatchMealsTest.MEAL
    /** Runs while a meal is worked out. */
    var working: suspend () -> Unit = {}
    val worked = mutableListOf<Pair<String, String>>()
    override suspend fun workOut(meal: String, words: String): WatchMeal {
        worked += meal to words
        working()
        return this.meal
    }
    var saves = WatchSaved(WatchSaved.Outcome.SAVED)
    var saved = 0
    override suspend fun save(meal: String): WatchSaved { saved++; return saves }
    var unused = false
    override suspend fun take(meal: String) = unused.also { unused = false }
    override suspend fun giveBack(meal: String) { unused = true }
    /** Each request a meal's carbs went to, "typed" for one he typed them for. */
    val fed = mutableListOf<String>()
    override suspend fun fed(meal: String, request: String, bolus: Boolean, grams: Int) { fed += "$meal $request ${if (bolus) "bolus" else "carbs"} $grams" }
    /** The carbs of a saved meal he may type. */
    var typable: Int? = null
    override suspend fun typed(grams: Int, request: String, bolus: Boolean) = (grams == typable).also { if (it) { typable = null; fed += "typed $request ${if (bolus) "bolus" else "carbs"} $grams" } }
}
