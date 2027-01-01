package com.harmonichq.watch

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.android.MealsOnWatch
import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.PumpLink
import com.harmonichq.bolus.Quote
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Library
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealLine
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Past
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Recipes
import com.harmonichq.meals.Said
import com.harmonichq.meals.Sorted
import com.harmonichq.ui.meals.ClaudeAccount
import com.harmonichq.ui.meals.ClaudeLink
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.SpokenMeals
import com.harmonichq.watch.simulator.SimulatedPump
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The watch's messages about a meal he spoke (#430), over the app's own Meal, a simulated pump and a made-up SparkyFitness and Claude. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SpokenOverTheLinkTest {
    @get:Rule val files = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sent = Collections.synchronizedList(mutableListOf<Map<String, Any>>())
    private val saved = Collections.synchronizedList(mutableListOf<Meal>())

    private val lines = Collections.synchronizedList(mutableListOf<MealLine>())

    private lateinit var requests: BolusRequests
    private val pump = SimulatedPump { requests.onPumpMessage(it) }
    @Volatile private var connected = true

    /** 20 g in anything. */
    private val server = object : MealLink by MealLink.None {
        override val account = MealAccount.Connected("made-up.invalid")
        override suspend fun estimate(words: String, brand: String?) = Meal(words, listOf(Ingredient(words, "1 serving", 1.0, Macros(100, 20, 2, 1))))
        override suspend fun past(nowMs: Long, kept: List<PastMeal>) = Past(emptyList())
        override suspend fun library() = Library()
        override suspend fun recipes() = Recipes()
        override suspend fun saved(meal: Meal, atMs: Long) = null
        override suspend fun save(meal: Meal, atMs: Long, mealtime: Mealtime) = "d1".also { saved += meal }
        override fun record(line: MealLine) { lines += line }
    }
    private val claude = object : ClaudeLink by ClaudeLink.None {
        override val account = ClaudeAccount.Connected
        override suspend fun sort(words: String, meals: List<PastMeal>, recipes: Recipes, saved: List<Ingredient>, brands: List<String>, nowMs: Long) = Sorted(words.split(" and ").map { Said.Food(it) }, null)
    }
    private val feed = object : GlucoseFeed {
        override fun latest(): GlucoseReading? = null
        override fun since(sinceMs: Long) = emptyList<GlucoseReading>()
        override val changes = MutableStateFlow<GlucoseReading?>(null)
    }
    private val quotes = BolusQuotes { carbs, _ -> Quote.of(carbs, null, total = carbs / 10.0, fromCarbs = carbs / 10.0, fromBloodSugar = 0.0, carbRatio = 10_000, target = 110, correctionFactor = 50) }
    private val hears = object : Recognizer {
        override suspend fun words(sound: Sound.Reading): String { while (sound.next().isNotEmpty()) Unit; return "toast and soup" }
    }
    private val spoken by lazy { SpokenMeals.of(NowLink.None, com.harmonichq.ui.pump.PumpLink.None, server, claude) }
    private lateinit var link: WatchLink

    /** As the pump service makes it each time it starts. */
    private fun link(): WatchLink {
        requests = BolusRequests.open(files.root, object : PumpLink by pump { override val connected get() = this@SpokenOverTheLinkTest.connected })
        return WatchLink({ if (it["type"] != "state") sent += it }, { requests }, quotes, feed, pump, meals = MealsOnWatch(app, server) { spoken }, sound = WatchSound(scope) { listOf(hears) })
    }

    @Before fun setUp() { link = link() }

    @After fun tearDown() {
        scope.cancel()
        pump.stop()
    }

    /** What the watch gets for a message; the link runs beside the main thread, as in the app. */
    private fun send(type: String, id: String, vararg fields: Pair<String, Any>): List<Map<String, Any>> {
        val before = sent.size
        val job = scope.launch { link.handle(mapOf("v" to WatchLink.VERSION, "type" to type, "id" to id, "sentAt" to System.currentTimeMillis() / 1000, "meal" to "m1") + fields) }
        val end = System.nanoTime() + 20_000_000_000
        while (!job.isCompleted) {
            assertTrue("$type was not answered", System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
        return sent.drop(before)
    }

    private fun speak(): List<Map<String, Any>> {
        send("sound", "s0", "n" to 0, "sound" to OGG.toList())
        return send("soundEnd", "e0", "pieces" to 1)
    }
    private fun save(id: String = "v1") = send("mealSave", id).single()["outcome"]
    private fun result(type: String, id: String, vararg fields: Pair<String, Any>) = send(type, id, *fields).last { it["type"] == "result" }.let { it["outcome"] to it["gone"] }
    private fun bolus(id: String) = result("bolus", id, "units" to 400, "carbs" to 40)
    private fun carbs(id: String) = result("carbs", id, "grams" to 40)

    @Test fun `what he says goes out as Meal has it, and is saved once however often it is asked`() {
        val (words, meal) = speak()
        assertEquals("toast and soup", words["words"])
        assertEquals(listOf("Toast" to 20, "Soup" to 20), (meal["foods"] as List<*>).map { (it as Map<*, *>)["name"] to it["carbs"] })
        assertEquals(40, meal["total"])
        assertEquals(listOf("saved", "saved"), listOf(save("v1"), save("v2")))
        assertEquals(listOf("toast", "soup"), saved.single().ingredients.map { it.name })
    }

    @Test fun `its carbs are given back when the pump did not get the bolus, and go once`() {
        speak()
        assertEquals("before it is saved", "notSent" to true, bolus("b0"))
        save()
        connected = false
        assertEquals("notSent" to null, bolus("b1"))
        connected = true
        assertEquals("sent" to null, bolus("b2"))
        assertEquals("notSent" to true, bolus("b3"))
        assertEquals("notLogged" to true, carbs("c1"))
        assertEquals(1, pump.events().count { "started" in it })
        val (approved, inDiary, fed) = lines
        assertEquals("d1", (inDiary as MealLine.InDiary).diary)
        assertEquals("the record has the one the pump took", MealLine.Fed(approved.meal, fed.t, "bolus", "b2", null, 40, 40, typed = false), fed)
        assertEquals(3, lines.size)
    }

    @Test fun `its carbs are logged once`() {
        speak()
        save()
        assertEquals("logged" to null, carbs("c1"))
        assertEquals("notSent" to true, bolus("b1"))
        assertEquals("told again", "logged" to null, carbs("c2"))
        assertEquals("saved", save("v2"))
        assertEquals(1, requests.loggedCarbs().size)
    }

    @Test fun `carbs it logged are logged still once the pump service started again`() {
        speak()
        save()
        assertEquals("logged" to null, carbs("c1"))
        link = link()
        assertEquals("saved", save("v2"))
        assertEquals("logged" to null, carbs("c2"))
        assertEquals(1, requests.loggedCarbs().size)
    }

    private companion object {
        /** A recording of one packet of sound; the test decoder gives back what it is given. */
        val OGG: ByteArray = run {
            val head = "OpusHead".toByteArray() + byteArrayOf(1, 1, 0, 0, 0x80.toByte(), 0x3e, 0, 0, 0, 0, 0)
            val packets = listOf(head, "OpusTags".toByteArray(), ByteArray(240) { it.toByte() })
            "OggS".toByteArray() + ByteArray(22) + packets.size.toByte() + packets.map { it.size.toByte() } + packets.reduce(ByteArray::plus)
        }
    }
}
