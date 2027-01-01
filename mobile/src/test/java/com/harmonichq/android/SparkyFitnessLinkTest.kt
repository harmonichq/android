package com.harmonichq.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider
import com.harmonichq.bolus.LoggedCarbs
import com.harmonichq.meals.Burn
import com.harmonichq.meals.DiaryFood
import com.harmonichq.meals.DiaryMeal
import com.harmonichq.meals.DiaryRow
import com.harmonichq.meals.Figures
import com.harmonichq.meals.Candy
import com.harmonichq.meals.Diary
import com.harmonichq.meals.Had
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.MealLine
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Past
import com.harmonichq.meals.SparkyFitness
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.watch.WatchCandy
import fi.iki.elonen.NanoHTTPD
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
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
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.crypto.KeyGenerator

/** The app's link to a SparkyFitness server, over a fake one and the encrypted file. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SparkyFitnessLinkTest {
    @get:Rule
    val dir = TemporaryFolder()

    @get:Rule
    val files = TemporaryFolder()

    private val sealing = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val login by lazy { SparkyFitnessLogin(dir.root) { sealing } }
    private var status = 400
    private var answer = """{"error":"Send an image, or a description of the meal.","code":"INVALID_REQUEST"}"""
    private val keys = mutableListOf<String?>()
    private var body = ""
    private var path = ""
    /** What the diary keeps, by the ids it was sent, with [status] 201. */
    private val entries = mutableMapOf<String, JSONObject>()

    private var slow: CountDownLatch? = null

    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            val files = HashMap<String, String>()
            session.parseBody(files)
            body = files["postData"].orEmpty()
            path = session.uri
            if (path == "/api/foods/estimate-food-photo") slow?.countDown()
            slow?.await(20, TimeUnit.SECONDS)
            if (status == 201) JSONObject(body.ifEmpty { "{}" }).let { sent ->
                val said = when (path) {
                    "/api/meal-types" -> """[{"id":"m9","name":"Blood sugar"}]"""
                    "/api/foods" -> """{"id":"f1","default_variant":{"id":"v1"}}"""
                    "/api/food-entries" -> "{}".also { entries[sent.getString("client_id")] = sent }
                    else -> null
                }
                if (said != null) return newFixedLengthResponse(said)
            }
            keys += session.headers["x-api-key"]
            val code = object : Response.IStatus { override fun getDescription() = "$status made-up"; override fun getRequestStatus() = status }
            return newFixedLengthResponse(code, "application/json", answer)
        }
    }

    @Before fun start() = server.start()
    @After fun stop() = server.stop()

    private fun link(io: CoroutineDispatcher = Dispatchers.Unconfined) = SparkyFitnessLink(login, { SparkyFitness("http://127.0.0.1:${server.listeningPort}", it.key) }, CoroutineScope(io), { it() }, files.root, { ZoneId.of("America/Phoenix") })

    @Test
    fun anAddressAndKeyTheServerTakesAreKept() {
        val link = link()
        assertEquals(MealAccount.NotConnected(), link.account)
        link.connect("food.example.invalid/", " made-up-key ")
        assertEquals(MealAccount.Connected("food.example.invalid"), link.account)
        assertEquals(listOf<String?>("made-up-key"), keys)
        assertEquals("https://food.example.invalid", login.read()?.address)
        // Another process finds them.
        assertEquals(MealAccount.Connected("food.example.invalid"), link().account)
    }

    @Test
    fun aRefusedKeyIsNotKept() {
        status = 401
        answer = """{"error":"Authentication required."}"""
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        assertEquals(MealAccount.NotConnected("food.example.invalid", "API key refused"), link.account)
        assertNull(login.read())
        assertFalse(link.connecting)
    }

    @Test
    fun theKeyIsNeverSentOverPlainHttp() {
        val link = link()
        link.connect("http://food.example.invalid", "made-up-key")
        assertEquals(MealAccount.NotConnected("http://food.example.invalid", "Address must be https"), link.account)
        assertTrue(keys.isEmpty())
    }

    @Test
    fun theFileHoldsNeitherInTheClearAndDisconnectDeletesIt() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        val file = dir.root.listFiles()!!.single()
        assertEquals(SparkyFitnessLogin.FILE, file.name)
        val text = file.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse("made-up-key" in text || "food.example" in text)
        link.disconnect()
        assertEquals(MealAccount.NotConnected(), link.account)
        assertNull(login.read())
    }

    @Test
    fun whatHeAteIsAskedForUpToThePhonesDay() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 200
        answer = "[]"
        assertEquals(Past(emptyList()), runBlocking { link.past(Instant.parse("2026-03-15T02:30:00Z").toEpochMilli(), emptyList()) })
        assertEquals("/api/food-entries/range/2026-02-13/2026-03-14", path)
        answer = """{"searchResults":[]}"""
        assertEquals(emptyList<Meal>(), runBlocking { link.foods("oats") })
        assertEquals("/api/foods", path)
    }

    @Test
    fun hisRecipesAreAskedForWithHisKey() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 200
        answer = """[{"name":"Potato soup","total_servings":1,"created_at":"2026-03-13T18:20:00.000Z","foods":[{"food_name":"Potatoes","quantity":800,"unit":"g","serving_size":100,"serving_unit":"g","calories":80,"carbs":18,"protein":2,"fat":0}]}]"""
        assertEquals(listOf("Potato soup" to 36), runBlocking { link.recipes() }.whole.map { it.name to it.of(0.25)!!.macros.carbs })
        assertEquals("/api/meals" to "made-up-key", path to keys.last())
    }

    @Test
    fun theFoodsHeHasSavedAreAskedForWithHisKey() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 200
        answer = """{"totalCount":1,"foods":[{"id":"f1","name":"Crackers","brand":"Acme","default_variant":{"id":"v1","serving_size":30,"serving_unit":"g","calories":120,"carbs":20,"protein":2,"fat":4}}]}"""
        assertEquals(listOf("Crackers" to "Acme"), runBlocking { link.library() }.branded.map { it.name to it.brand })
        assertEquals("/api/foods/foods-paginated" to "made-up-key", path to keys.last())
    }

    @Test
    fun theFoodDatabasesAreAskedWithHisKey() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 200
        answer = "[]"
        assertEquals(0, runBlocking { link.listed("Burger Barn fry") }.size)
        assertEquals("/api/external-providers" to "made-up-key", path to keys.last())
    }

    @Test
    fun aBarcodeIsLookedUp() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 200
        answer = """{"source":"not_found","food":null}"""
        val e = assertThrows(MealException::class.java) { runBlocking { link.product("012345678905") } }
        assertEquals("/api/foods/barcode/012345678905" to MealFailure.NotFound, path to e.failure)
    }

    @Test
    fun aMealIsSavedAtThePhonesTime() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 201
        answer = "{}"
        runBlocking { link.save(Meal("Oats", listOf(Ingredient("Oats", "1 bowl", 40.0, Macros(150, 27, 5, 3)))), Instant.parse("2026-03-15T02:30:00Z").toEpochMilli(), Mealtime.Snack) }
        assertEquals("2026-03-14 19:30:00 snacks", JSONObject(body).run { "${getString("entry_date")} ${getString("entry_time")} ${getString("meal_type")}" })
    }

    @Test
    fun theRecordOfHisMealsIsInItsFileAndFailsNothing() {
        val link = link()
        link.record(MealLine.InDiary("a", 1, "d1"))
        link.record(MealLine.InDiary("b", 2, null))
        val file = files.root.resolve(SparkyFitnessLink.RECORD)
        assertEquals(listOf("a" to "d1", "b" to ""), file.readLines().map { JSONObject(it) }.map { it.getString("meal") to it.optString("diary") })
        // It cannot be written.
        file.delete()
        file.mkdir()
        link.record(MealLine.InDiary("c", 3, null))
    }

    @Test
    fun aDayIsReadWithHisKeyAndIsOldOnceAMealOrCandyIsWritten() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 200
        answer = """{"calorieBalance":{"eaten":1276,"remaining":724,"maintenance":{"calories":2500,"remaining":1225}},"goals":{"protein":150},"adjustedGoals":null,"foodEntries":[]}"""
        val day = runBlocking { link.day(LocalDate.of(2026, 3, 14)) }
        assertEquals(listOf<Any?>(1276, 724, Burn(2500, 1225)), listOf(day.eaten, day.left, day.burn))
        assertEquals("/api/daily-summary" to "made-up-key", path to keys.last())
        assertEquals(0, link.written)
        status = 201
        answer = "{}"
        runBlocking { link.save(Meal("Oats", listOf(Ingredient("Oats", "1 bowl", 40.0, Macros(150, 27, 5, 3)))), 0, Mealtime.Snack) }
        assertEquals(1, link.written)
        runBlocking { link.ate("p1", 0, Had.grams(15)) }
        assertEquals(2, link.written)
        // One that waits is not in the diary yet.
        status = 502
        runBlocking { link.ate("p2", 0, Had.grams(4)) }
        assertEquals(2, link.written)
    }

    @Test
    fun aChangeInHisDiaryLeavesHarmonicsOwnCarbsAndTheCandiesAsTheyWere() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        val candy = Candy("Skittles", 0.9, 3.75)
        link.keep(candy)
        status = 502
        runBlocking { link.ate("p1", 0, Had.grams(4)) }
        val waits = link.waiting
        assertEquals(1, waits.count)
        val apple = DiaryRow("e4", "Apple", listOf(DiaryFood("e4", "Apple", 1.0, "medium", Figures(95.0, 0.0, 25.0, 0.0))), saved = false)
        val day = LocalDate.of(2026, 3, 14)
        for ((said, change) in listOf<Pair<String, suspend () -> Unit>>("{}" to { link.correct(apple.foods.single()) }, "" to { link.move(apple, DiaryMeal("lunch", listOf(apple)), day, Mealtime.BloodSugar, day.minusDays(1)) }, "{}" to { link.time(apple, LocalTime.of(12, 10)) }, "{}" to { link.delete(apple) })) {
            val before = link.written
            status = 502
            assertThrows(MealException::class.java) { runBlocking { change() } }
            assertEquals(before to waits, link.written to link.waiting)
            status = 201
            answer = said
            runBlocking { change() }
            assertEquals(Triple(before + 1, waits, listOf(candy)), Triple(link.written, link.waiting, link.candies))
        }
        assertTrue(entries.isEmpty())
    }

    private val carbsOf = { entry: JSONObject -> entry.getDouble("carbs") * entry.getDouble("quantity") / entry.getDouble("serving_size") }
    private val watch = { link: SparkyFitnessLink -> SuggestionsOnWatch(ApplicationProvider.getApplicationContext(), link) {} }

    @Test
    fun whatHeLogsIsInHisDiaryOnceTheServerIsBackThoughTheAppStartsAgain() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        val candy = Candy("Skittles", 0.9, 3.75)
        link.keep(candy)
        status = 502
        val at = Instant.parse("2026-03-15T02:30:00Z")
        runBlocking {
            link.ate("p1", at.toEpochMilli(), Had.grams(15))
            repeat(2) { watch(link).logged(LoggedCarbs("w1", at.epochSecond, 11), candy.id, 12, inDiary = false) }
            watch(link).logged(LoggedCarbs("w2", at.epochSecond, 8), "one he removed", 2, inDiary = false)
        }
        assertEquals(Diary.Waiting(3, MealFailure.Failed), link.waiting)
        // Renamed and corrected since: what waits keeps the name and carbs it was logged with, and the watch has the new ones.
        link.keep(candy.copy(name = "Skittles minis", carbs = 0.5))
        assertEquals(listOf(WatchCandy(candy.id, "Skittles minis", 500)), watch(link).candies)

        status = 201
        val again = link()
        assertEquals(Diary.Waiting(0), again.waiting)
        assertEquals(listOf("Carbs" to 15.0, "Skittles" to 10.8, "Carbs" to 8.0), entries.values.map { it.getString("food_name") to Math.round(carbsOf(it) * 10) / 10.0 })
        assertEquals(setOf("2026-03-14 19:30:00 m9"), entries.values.map { "${it.getString("entry_date")} ${it.getString("entry_time")} ${it.getString("meal_type_id")}" }.toSet())
        // The next has the new ones, in Harmonic and there.
        val harmonic = mutableListOf<Int>()
        val renamed = watch(again).candies.single()
        SuggestionsOnWatch(ApplicationProvider.getApplicationContext(), again) { harmonic += it.grams }
            .let { on -> runBlocking { on.logged(LoggedCarbs("w3", at.epochSecond, renamed.thousandths * 12 / 1000), renamed.id, 12, inDiary = false) } }
        assertEquals(6 to ("Skittles minis" to 6.0), harmonic.single() to entries.values.last().let { it.getString("food_name") to carbsOf(it) })
    }

    /** Its carbs are in the diary as the meal that was saved (#430). */
    @Test
    fun aSpokenMealLoggedOnTheWatchHasOneCarbEntryAndNoDiaryEntryBesideTheMeal() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 201
        val harmonic = mutableListOf<Int>()
        val on = SuggestionsOnWatch(ApplicationProvider.getApplicationContext(), link) { harmonic += it.grams }
        runBlocking { on.logged(LoggedCarbs("w1", Instant.parse("2026-03-15T02:30:00Z").epochSecond, 62), null, null, inDiary = true) }
        assertEquals(listOf(62), harmonic)
        assertEquals(Diary.Waiting(0), link.waiting)
        assertTrue(entries.isEmpty())
    }

    @Test
    fun twoEstimatesAreAskedForAtOnce() {
        link().connect("food.example.invalid", "made-up-key")
        val link = link(Dispatchers.IO)
        status = 200
        answer = """{"meal_summary":"Apple","items":[{"name":"Apple","portion_description":"1 medium","estimated_grams":182,"calories_kcal":95,"carbs_g":25,"protein_g":0,"fat_g":0}]}"""
        // It answers neither until it has both.
        val both = CountDownLatch(2)
        slow = both
        val began = System.nanoTime()
        val meals = runBlocking { listOf("an apple", "a pear").map { async { link.estimate(it, null) } }.awaitAll() }
        assertEquals(listOf(25, 25), meals.map { it.total.carbs })
        assertTrue("neither waited for the other", both.count == 0L && System.nanoTime() - began < 10_000_000_000)
    }

    @Test
    fun aLogNeverWaitsForAServerThatDoesNotAnswer() {
        link().connect("food.example.invalid", "made-up-key")
        val link = link(Dispatchers.IO)
        slow = CountDownLatch(1)
        try {
            runBlocking {
                link.ate("p1", 0, Had.grams(15))
                delay(300) // The first try is under way.
                val began = System.nanoTime()
                link.ate("p2", 0, Had.grams(4))
                assertTrue(System.nanoTime() - began < 1_000_000_000)
            }
        } finally {
            slow!!.countDown()
        }
    }

    @Test
    fun withNoCategoryForLowsWhatHeLoggedWaitsAndThePageCanSaySo() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 200
        answer = """[{"id":"m1","name":"lunch"}]"""
        runBlocking { link.ate("p1", 0, Had.grams(15)) }
        link.lookForLows()
        assertEquals(false to Diary.Waiting(1, MealFailure.NoLows), link.hasLows to link.waiting)
        status = 201
        link.lookForLows()
        assertEquals(true to Diary.Waiting(0), link.hasLows to link.waiting)
    }

    @Test
    fun aMealSavedWithNoCategoryForLowsSaysThereIsNone() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 200
        answer = """[{"id":"m1","name":"lunch"}]"""
        val oats = Meal("Oats", listOf(Ingredient("Oats", "1 bowl", 40.0, Macros(150, 27, 5, 3))))
        val e = assertThrows(MealException::class.java) { runBlocking { link.save(oats, 0, Mealtime.BloodSugar) } }
        assertEquals(MealFailure.NoLows to false, e.failure to link.hasLows)
    }

    @Test
    fun withoutSparkyFitnessThereAreNoCandiesAndNothingWaits() {
        val link = link()
        link.keep(Candy("Skittles", 0.9, 3.75))
        runBlocking { link.ate("p1", 0, Had.grams(15)) }
        assertEquals(emptyList<Candy>() to 0, link.candies to link.waiting.count)
        assertTrue(watch(link).candies.isEmpty())
    }
}
