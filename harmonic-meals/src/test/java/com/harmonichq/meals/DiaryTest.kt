package com.harmonichq.meals

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

/** His candies, and what he logs on its way to his diary (#427). The server keeps foods and entries as SparkyFitness v1.14.1 does. Every food and figure is made up. */
class DiaryTest {
    @get:Rule val folder = TemporaryFolder()
    private val foods = mutableMapOf<String, JsonObject>()
    private val entries = mutableMapOf<String, JsonObject>()
    private var categories = """[{"id":"m1","name":"lunch"},{"id":"m2","name":"My Blood Sugar lows"},{"id":"m3","name":"blood sugar"}]"""
    private var up = true
    private var search = "[]"
    /** It keeps the next entry, and its answer is lost. */
    private var losesAnswer = false
    /** The quantity it will not take. */
    private var refuses: Double? = null

    private val http = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            val body = HashMap<String, String>()
            if (session.method == Method.POST) session.parseBody(body)
            val sent = body["postData"]?.let { JsonParser.parseString(it).asJsonObject }
            val (status, text) = when {
                !up -> 502 to "<html>"
                session.uri == "/api/meal-types" -> 200 to categories
                session.uri == "/api/foods" && sent == null -> 200 to """{"searchResults":$search}"""
                session.uri == "/api/foods" -> sent!!["client_id"].asString.let { id -> foods.getOrPut(id) { sent }; 201 to """{"id":"$id","default_variant":{"id":"v-$id"}}""" }
                session.uri == "/api/food-entries" && sent!!["food_id"].asString !in foods -> 404 to """{"error":"Food or variant not found for snapshotting."}"""
                session.uri == "/api/food-entries" && sent!!["quantity"].asDouble == refuses -> 500 to ""
                session.uri == "/api/food-entries" -> { entries.getOrPut(sent!!["client_id"].asString) { sent }; if (losesAnswer) { losesAnswer = false; 504 to "" } else 201 to "{}" }
                else -> error(session.uri)
            }
            val code = object : Response.IStatus { override fun getDescription() = "$status made-up"; override fun getRequestStatus() = status }
            return newFixedLengthResponse(code, "application/json", text)
        }
    }

    @Before fun start() = http.start()
    @After fun stop() = http.stop()

    private val sparky get() = SparkyFitness("http://127.0.0.1:${http.listeningPort}", "made-up-key", 5_000, 5_000)
    private val file get() = File(folder.root, "diary.json")
    private fun diary() = Diary(file) { sparky }
    private val noon = LocalDateTime.of(2026, 3, 14, 12, 5, 9)
    private val skittles = Candy("Skittles", 0.9, 3.75, known = KnownFood("f1", "v1"), size = 30.0, unit = "g", pieces = 30.0)
    private fun JsonObject.of(name: String) = get(name).asDouble * get("quantity").asDouble / get("serving_size").asDouble

    @Test fun `candies are logged as their food, that many, with their own figures, under his category for lows`() {
        foods["f1"] = JsonObject()
        val had = Had(skittles, 12.0)
        assertEquals(11 to "12 Skittles", had.grams to had.words)
        diary().apply { add(Eaten("r1", noon, had)) }.send()
        val entry = entries.values.single()
        assertEquals(listOf("f1", "v1", "m2", "2026-03-14", "12:05:09", "Skittles", "g"), listOf("food_id", "variant_id", "meal_type_id", "entry_date", "entry_time", "food_name", "unit").map { entry[it].asString })
        assertEquals(10.8, entry.of("carbs"), 1e-9)
        assertEquals(45.0, entry.of("calories"), 1e-9)
    }

    @Test fun `plain grams are a food named Carbs, made once, with 4 calories a gram and nothing else`() {
        diary().apply { add(Eaten("r1", noon, Had.grams(15))); add(Eaten("r2", noon, Had.grams(20))) }.send()
        val food = foods.values.single()
        assertEquals(listOf("Carbs", "100.0", "g", "100.0", "400.0", "0.0", "0.0"), listOf("name", "serving_size", "serving_unit", "carbs", "calories", "protein", "fat").map { food[it].asString })
        assertEquals(listOf(15.0 to 60.0, 20.0 to 80.0), entries.values.map { it.of("carbs") to it.of("calories") })
        assertNull(Had.grams(15).words)
    }

    @Test fun `what cannot be sent waits through a restart, and is there once`() {
        up = false
        assertEquals(Diary.Waiting(2, MealFailure.CantReach), diary().apply { add(Eaten("r1", noon, Had.grams(15))); add(Eaten("r2", noon, Had.grams(4))); add(Eaten("r1", noon, Had.grams(15))) }.send())
        up = true
        losesAnswer = true
        assertEquals(1, diary().send().count)
        assertEquals(0, diary().send().count)
        assertEquals(listOf(15.0, 4.0), entries.values.map { it.of("carbs") })
        assertEquals(noon, Eaten("r", noon, Had.grams(1)).at)
    }

    @Test fun `one that fails does not hold the others`() {
        foods["f1"] = JsonObject()
        val diary = diary().apply { add(Eaten("r1", noon, Had.grams(15))); add(Eaten("r2", noon, Had(skittles, 5.0))) }
        refuses = 15.0
        assertEquals(Diary.Waiting(1, MealFailure.Failed), diary.send())
        assertEquals(listOf(4.5), entries.values.map { it.of("carbs") })
        refuses = null
        assertEquals(Diary.Waiting(0), diary.send())
        assertEquals(2, entries.size)
    }

    @Test fun `with no such category there, entries wait for it`() {
        val diary = diary().apply { add(Eaten("r1", noon, Had.grams(15))) }
        categories = """[{"id":"m1","name":"lunch"}]"""
        assertEquals(Diary.Waiting(1, MealFailure.NoLows), diary.send())
        assertTrue(entries.isEmpty())
        categories = """[{"id":"m3","name":"blood sugar"}]"""
        assertEquals(Diary.Waiting(0), diary.send())
    }

    @Test fun `a food gone from there is made again, with his figures`() {
        diary().apply { add(Eaten("r1", noon, Had(skittles, 10.0))) }.send()
        assertEquals("Skittles" to 27.0, foods.getValue(skittles.id).let { it["name"].asString to it["carbs"].asDouble })
        assertEquals(9.0, entries.values.single().of("carbs"), 1e-9)
    }

    @Test fun `an entry the full disk keeps on the list is tried again, and is there once`() {
        val diary = diary().apply { add(Eaten("r1", noon, Had.grams(15))) }
        val full = File(folder.root, "diary.json.next").apply { mkdir() } // Nothing can be written there.
        assertEquals(Diary.Waiting(1, MealFailure.Failed), diary.send())
        full.delete()
        assertEquals(Diary.Waiting(0), diary.send())
        assertEquals(1, entries.size)
    }

    @Test fun `nothing is taken while no SparkyFitness is set up, and what waits stays`() {
        up = false
        diary().apply { add(Eaten("r1", noon, Had.grams(15))) }.send()
        val none = Diary(file) { null }
        none.add(Eaten("r2", noon, Had.grams(20)))
        assertEquals(Diary.Waiting(1), none.send())
    }

    @Test fun `his candies are kept, the first the default, and one changed keeps what waits as it was`() {
        fun list() = Candies(File(folder.root, "candies.json"))
        val mint = Candy("Mint", 2.0, 8.0)
        list().keep(skittles); list().keep(mint)
        list().makeDefault(mint.id)
        assertEquals(listOf(mint, skittles), list().all())
        up = false
        diary().add(Eaten("r1", noon, Had(mint, 2.0)))
        list().keep(mint.copy(name = "Mint drop", carbs = 3.0))
        assertEquals(listOf("Mint drop" to 3000, "Skittles" to 900), list().all().map { it.name to it.thousandths })
        assertEquals("2 Mint" to 4, diary().waiting().single().had.let { it.words to it.grams })
        list().remove(mint.id)
        assertEquals(listOf(skittles), list().all())
    }

    @Test fun `a food's missing figure is not 0, and its pieces are known only when it is counted in them`() {
        fun food(name: String, size: Int, unit: String, carbs: String) =
            """{"id":"f","name":"$name","default_variant":{"id":"v","serving_size":$size,"serving_unit":"$unit","calories":60,"carbs":$carbs,"protein":0,"fat":1}}"""
        search = "[${food("Mints", 30, "g", "null")},${food("Tablets", 4, "tablets", "16")}]"
        val (mints, tablets) = sparky.search("t")
        assertEquals(null to null, mints.carbs to mints.pieces)
        assertEquals(4.0, tablets.pieces!!, 0.0)
        assertEquals(listOf(4.0, 15.0, 0.25), tablets.candy("Tabs", 4.0, 16.0).let { listOf(it.carbs, it.calories, it.fat) })
    }
}
