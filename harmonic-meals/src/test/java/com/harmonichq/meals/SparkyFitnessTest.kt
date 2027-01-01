package com.harmonichq.meals

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/** SparkyFitness as v1.14.1's source has it, faked. Every food and figure is made up. */
class SparkyFitnessTest {
    private val asked = Collections.synchronizedList(mutableListOf<Triple<String, String?, String>>())
    private var answer: (String) -> Pair<Int, String> = { 200 to "[]" }
    private var query: String? = null
    private var slowMs = 0L
    private var location: String? = null

    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            val body = HashMap<String, String>()
            if (session.method == Method.POST || session.method == Method.PUT) session.parseBody(body)
            asked += Triple("${session.method} ${session.uri}", session.headers["x-api-key"], (body["postData"] ?: body["content"]?.let { java.io.File(it).readText() }).orEmpty())
            query = session.queryParameterString
            Thread.sleep(slowMs)
            val (status, text) = answer("${session.method} ${session.uri}")
            val code = object : Response.IStatus { override fun getDescription() = "$status made-up"; override fun getRequestStatus() = status }
            return newFixedLengthResponse(code, "application/json", text).also { r -> location?.let { r.addHeader("Location", it) } }
        }
    }

    private val noon = LocalDateTime.of(2026, 3, 14, 12, 5, 9, 123_000_000)

    @Before fun start() = server.start()
    @After fun stop() = server.stop()

    private fun sparky(estimateMs: Int = 5_000) = SparkyFitness("http://127.0.0.1:${server.listeningPort}", KEY, estimateMs, 5_000)
    private fun failure(call: () -> Unit) = assertThrows(MealException::class.java) { call() }.failure
    private fun sent(): JsonObject = JsonParser.parseString(asked.last().third).asJsonObject

    @Test fun `the words go with the key, and every ingredient comes back with its macros`() {
        answer = { 200 to ESTIMATE }
        val meal = sparky().estimate("  a bowl of rice with chicken ")
        assertEquals("POST /api/foods/estimate-food-photo", asked.single().first)
        assertEquals(KEY, asked.single().second)
        assertEquals("""{"description":"a bowl of rice with chicken"}""", asked.single().third)
        assertEquals("Chicken Rice Bowl", meal.name)
        assertEquals(listOf("White Rice" to Macros(206, 45, 4, 0), "Chicken Thigh" to Macros(210, 1, 26, 11)), meal.ingredients.map { it.name to it.macros })
        assertEquals(listOf(false, true), meal.ingredients.map { it.unsure })
        assertEquals("1 cup cooked", meal.ingredients[0].portion)
    }

    @Test fun `the total is the sum of what is shown, not the model's own`() {
        answer = { 200 to ESTIMATE } // its totals say 999
        assertEquals(Macros(416, 46, 30, 11), sparky().estimate("rice").total)
    }

    @Test fun `a food of his by the same name gives its own figures, and is logged as that food`() {
        answer = { 200 to estimateOf(item("Oats", 30.0, """,${match("g")},"preselect_match":true""")) }
        val meal = sparky().estimate("oats")
        assertEquals("His Oats" to Macros(150, 27, 5, 3), meal.ingredients.single().let { it.name to it.macros })
        answer = { 201 to "{}" }
        sparky().add(meal, noon, Mealtime.Lunch)
        val logged = sent().getAsJsonArray("items")[0].asJsonObject
        assertEquals("existing", logged["source"].asString)
        assertEquals("f1", logged["food_id"].asString)
        assertEquals("v1", logged["variant_id"].asString)
        assertEquals(40.0, logged["quantity"].asDouble, 0.0)
        assertFalse(logged.has("food"))
    }

    @Test fun `a food of his that an estimate matched is saved as an estimate under another name`() {
        answer = { 200 to estimateOf(item("Oats", 30.0, """,${match("g")},"preselect_match":true""")) }
        val meal = sparky().estimate("oats")
        answer = { 201 to "{}" }
        sparky().add(Meal("Lunch", listOf(meal.asOne("oatmeal"))), noon, Mealtime.Lunch)
        assertEquals("medium", items().single().getAsJsonObject("food")["ai_confidence"].asString)
    }

    @Test fun `a portion the model is unsure of stays unsure on a food of his`() {
        answer = { 200 to estimateOf(item("Oats", 30.0, """,${match("g")},"preselect_match":true""").replace(""""item_confidence":"high"""", """"item_confidence":"low"""")) }
        assertTrue(sparky().estimate("oats").ingredients.single().unsure)
    }

    @Test fun `a match not chosen, or not kept in grams, changes nothing`() {
        for (extra in listOf("""${match("g")},"preselect_match":false""", """${match("cup")},"preselect_match":true""")) {
            answer = { 200 to estimateOf(item("Oats", 30.0, ",$extra")) }
            val i = sparky().estimate("oats").ingredients.single()
            assertEquals("Oats", i.name)
            assertEquals(30, i.macros.carbs)
            assertNull(i.known)
        }
    }

    // The food databases (#456)

    private fun provider(id: String, type: String, active: Boolean = true) = """{"id":"$id","provider_type":"$type","is_active":$active,"client_secret":"made-up-secret"}"""
    private fun listing(name: String, vararg servings: String) = """{"id":null,"name":"$name","brand":"Burger Barn","default_variant":${servings.first()},"variants":[${servings.joinToString(",")}]}"""
    private fun size(size: Any, unit: String, carbs: Any?, calories: Any? = 330) = """{"serving_size":$size,"serving_unit":"$unit","calories":$calories,"carbs":$carbs,"protein":4,"fat":16,"sodium":260}"""

    /** What each database finds, by its type; one with none fails. */
    private fun databases(vararg found: Pair<String, String>) {
        val finds = found.toMap()
        answer = { what ->
            if (what == "GET /api/external-providers") 200 to "[${provider("w1", "wger")},${provider("o1", "openfoodfacts")},${provider("u1", "usda")},${provider("f0", "fatsecret", active = false)},${provider("f1", "fatsecret")}]"
            else finds[what.substringAfterLast('/')]?.let { 200 to """{"foods":[$it],"pagination":{}}""" } ?: (500 to """{"error":"made up"}""")
        }
    }

    @Test fun `the food databases he has on are asked, and every serving they have is one`() {
        databases("fatsecret" to listing("Medium Fries", size(1, "medium", 43), size(117, "g", 43)), "usda" to listing("Fries", size(100, "g", 37.5)), "openfoodfacts" to "")
        val listed = sparky().listed(" Burger Barn medium fry ")
        assertEquals("GET /api/external-providers", asked.first().first)
        assertEquals(setOf("GET /api/v2/foods/search/fatsecret", "GET /api/v2/foods/search/usda", "GET /api/v2/foods/search/openfoodfacts"), asked.drop(1).map { it.first }.toSet())
        assertEquals(listOf("FatSecret" to "1 medium", "FatSecret" to "117 g", "USDA" to "100 g"), listed.map { it.database to it.food.portion })
        listed.first().food.run {
            assertEquals(listOf("Medium Fries", "Burger Barn", null), listOf(name, brand, known))
            assertEquals(Macros(330, 43, 4, 16) to false, macros to estimated)
        }
    }

    @Test fun `a database is asked by its id for the words`() {
        answer = { 200 to if ("external" in it) "[${provider("f 1", "fatsecret")}]" else """{"foods":[]}""" }
        sparky().listed("Burger Barn fry & dip")
        assertEquals("query=Burger+Barn+fry+%26+dip&providerId=f+1&pageSize=10", query)
    }

    @Test fun `a database that fails is passed over`() {
        databases("usda" to listing("Fries", size(100, "g", 37.5)))
        assertEquals(listOf("USDA"), sparky().listed("fry").map { it.database })
    }

    @Test fun `a serving with a figure missing, or 0 where it may be, is left out`() {
        databases("fatsecret" to listOf(listing("A", size(1, "medium", 0)), listing("B", size(1, "medium", null)), listing("C", size(1, "medium", 43, 0)), listing("D", size(0, "medium", 43)), listing("E", size(1, "medium", 43))).joinToString(","))
        assertEquals(listOf("E"), sparky().listed("fry").map { it.food.name })
    }

    @Test fun `ten foods of a database are enough`() {
        databases("fatsecret" to (1..12).joinToString(",") { listing("Fries $it", size(1, "medium", 43)) })
        assertEquals(10, sparky().listed("fry").size)
    }

    private val fry = Ingredient("Medium fry", "1 medium", 1.0, Macros(330, 43, 4, 16), unit = "medium", brand = "Burger Barn", whole = 1.0)
    private val tacos = Ingredient("Fish tacos", "1 order of 3 tacos", 3.0, Macros(640, 58, 31, 30), unit = "tacos", brand = "Casa Luna", estimated = true, whole = 3.0)

    @Test fun `a listed food is saved as none, and an estimate as one, each by its whole serving`() {
        answer = { 201 to "{}" }
        sparky().add(Meal("Dinner", listOf(fry.scaled(0.5), tacos.scaled(1.5), tacos.with(Macros(640, 50, 31, 30)))), noon, Mealtime.Dinner)
        val (listed, web, his) = items()
        listed.getAsJsonObject("food").run {
            assertEquals(listOf("Burger Barn", "medium", "1.0"), listOf("brand", "serving_unit", "serving_size").map { get(it).asString })
            assertFalse("SparkyFitness would call it an estimate", has("ai_confidence"))
        }
        assertEquals(0.5, listed["quantity"].asDouble, 0.0)
        web.getAsJsonObject("food").run {
            assertEquals(listOf("Casa Luna", "tacos", "3.0", "medium"), listOf("brand", "serving_unit", "serving_size", "ai_confidence").map { get(it).asString })
            assertEquals("29 g in half of it", 58.0, get("carbs").asDouble, 1e-9)
        }
        assertEquals(1.5, web["quantity"].asDouble, 0.0)
        assertFalse("his own figure", his.getAsJsonObject("food").has("ai_confidence"))
    }

    @Test fun `a saved estimate is one until SparkyFitness has it as none`() {
        fun saved(name: String, confidence: String) = """{"id":"$name","name":"$name","brand":"Casa Luna","provider_type":"food_photo_estimate","default_variant":{"id":"v","serving_size":3,"serving_unit":"tacos","calories":640,"carbs":58,"protein":31,"fat":30,"ai_confidence":$confidence}}"""
        val both = "${saved("A", "\"medium\"")},${saved("B", "null")}"
        answer = { 200 to """{"foods":[$both],"searchResults":[$both]}""" }
        assertEquals(listOf(true, false), sparky().library().own.map { it.estimated })
        assertEquals(listOf(true, false), sparky().foods("tacos").map { it.ingredients.single().estimated })
    }

    // Corrections

    /** What the server does with the food "v1" of [served], and with everything else as a save that goes through. */
    private fun foodIs(served: Pair<Int, String>, put: Pair<Int, String> = 200 to "{}") {
        asked.clear()
        answer = { if ("/food-variants/" !in it) 201 to "{}" else if (it.startsWith("PUT")) put else served }
    }

    private val oats = Ingredient("His Oats", "50 g", 50.0, Macros(150, 27, 5, 3), known = KnownFood("f1", "v1", earlier = true))
    private val corrected = oats.with(Macros(150, 32, 5, 3))
    private fun items() = sent().getAsJsonArray("items").map { it.asJsonObject }
    private fun JsonObject.carbs() = getAsJsonObject("food")["carbs"].asDouble
    private fun puts() = asked.filter { it.first.startsWith("PUT") }.map { JsonParser.parseString(it.third).asJsonObject }

    @Test fun `a figure he changed corrects the food before the meal is saved, for the food's own serving`() {
        foodIs(200 to serving(54.0))
        sparky().add(Meal("Oats", listOf(corrected)), noon, Mealtime.Lunch)
        assertEquals(listOf("GET /api/foods/food-variants/v1", "PUT /api/foods/food-variants/v1", "POST /api/food-entry-meals/from-photo-estimate"), asked.map { it.first })
        // 32 g in 50 g is 64 g in 100 g. The other nutrients are not sent, so they stay.
        assertEquals(JsonParser.parseString("""{"food_id":"f1","calories":300.0,"carbs":64.0,"protein":10.0,"fat":6.0,"source":"manual","ai_confidence":null}"""), puts().single())
        items().single().run {
            assertEquals(listOf("existing", "f1", "v1"), listOf("source", "food_id", "variant_id").map { get(it).asString })
            assertEquals(50.0, get("quantity").asDouble, 0.0)
        }
    }

    @Test fun `a corrected food in another amount has the same figures in the end`() {
        foodIs(200 to serving(54.0))
        sparky().add(Meal("Oats", listOf(corrected.scaled(200.0))), noon, Mealtime.Lunch)
        assertEquals(64.0, puts().single()["carbs"].asDouble, 1e-9)
    }

    @Test fun `only a changed figure corrects a food`() {
        foodIs(200 to """{"id":"v1","serving_size":50,"serving_unit":"g","calories":150,"carbs":27,"protein":5,"fat":3}""")
        for (food in listOf(oats.scaled(80.0), oats * 0.5, oats.with(oats.macros), corrected.named("Overnight oats"))) sparky().add(Meal("Oats", listOf(food)), noon, Mealtime.Lunch)
        assertTrue(puts().isEmpty())
        assertEquals("a renamed one is a new food", "new" to "Overnight oats", items().single().let { it["source"].asString to it.getAsJsonObject("food")["name"].asString })
    }

    @Test fun `a food that cannot be corrected is saved as a new one`() {
        val gone = 404 to """{"error":"Food variant not found."}"""
        val his = 200 to serving(54.0)
        val refused = 403 to """{"error":"Forbidden: You do not have permission to update this food variant."}"""
        for ((served, put) in listOf(gone to his, (200 to serving(54.0).replace(""""g"""", """"cup"""")) to his, his to refused, his to gone)) {
            foodIs(served, put)
            sparky().add(Meal("Oats", listOf(corrected)), noon, Mealtime.Lunch)
            assertEquals("new", items().single()["source"].asString)
            assertEquals(64.0, items().single().carbs(), 1e-9)
        }
    }

    @Test fun `when the correction fails the meal is not saved, and a second try sends it again`() {
        for ((put, why) in listOf((500 to "") to MealFailure.Failed, (403 to """{"error":"This API key is read-only."}""") to MealFailure.ReadOnlyKey)) {
            foodIs(200 to serving(54.0), put)
            assertEquals(why, failure { sparky().add(Meal("Oats", listOf(corrected)), noon, Mealtime.Lunch) })
            assertTrue(asked.none { it.first.startsWith("POST") })
        }
        foodIs(200 to serving(64.0))
        sparky().add(Meal("Oats", listOf(corrected)), noon, Mealtime.Lunch)
        assertEquals(64.0 to "existing", puts().single()["carbs"].asDouble to items().single()["source"].asString)
    }

    @Test fun `the same food twice in a meal is logged each time with the figures he approved`() {
        // As the food is once it has the first correction.
        val now = 200 to """{"id":"v1","serving_size":50,"serving_unit":"g","calories":150,"carbs":32,"protein":5,"fat":3}"""
        for (other in listOf(oats, oats.copy(known = KnownFood("f1", "v1")), oats.with(Macros(150, 40, 5, 3)))) {
            foodIs(now)
            sparky().add(Meal("Oats", listOf(corrected, other)), noon, Mealtime.Lunch)
            assertEquals(1, puts().size)
            assertEquals(listOf("existing", "new"), items().map { it["source"].asString })
            assertEquals(other.macros.carbs * 2.0, items().last().carbs(), 1e-9)
        }
        foodIs(now)
        sparky().add(Meal("Oats", listOf(corrected, corrected.scaled(100.0))), noon, Mealtime.Lunch)
        assertEquals(listOf("existing", "existing"), items().map { it["source"].asString })
    }

    @Test fun `an estimate of several ingredients is kept as the one food he named`() {
        answer = { 200 to ESTIMATE }
        val bowl = sparky().estimate("a rice bowl").asOne("rice bowl")
        // 45 and 1 g as shown, and unsure as its chicken is.
        assertEquals(Triple("Rice bowl", Macros(416, 46, 30, 11), true), Triple(bowl.name, bowl.macros, bowl.unsure))
        answer = { 201 to "{}" }
        sparky().add(Meal("Rice bowl", listOf(bowl)), noon, Mealtime.Lunch)
        val logged = sent().getAsJsonArray("items").single().asJsonObject
        val food = logged.getAsJsonObject("food")
        assertEquals("Rice bowl" to 266.0, food["name"].asString to logged["quantity"].asDouble)
        assertEquals(46.0, food["carbs"].asDouble * 2.66, 1e-9)
        assertEquals(0.6, food["dietary_fiber"].asDouble * 2.66, 1e-9)
        assertFalse("the chicken's sodium is not listed", food.has("sodium"))
    }

    @Test fun `an estimate of one ingredient is a food of his only under its own name`() {
        answer = { 200 to estimateOf(item("Oats", 30.0, """,${match("g")},"preselect_match":true""")) }
        val meal = sparky().estimate("oats")
        assertEquals(meal.ingredients.single(), meal.asOne("his oats"))
        assertEquals("Oatmeal" to null, meal.asOne("oatmeal").let { it.name to it.known })
        assertEquals(Macros(150, 27, 5, 3), meal.asOne("oatmeal").macros)
    }

    @Test fun `the meal is kept in one call, its foods per 100 g and at the time he ate`() {
        answer = { 200 to ESTIMATE }
        val meal = sparky().estimate("rice")
        answer = { 201 to "{}" }
        sparky().add(meal, noon, Mealtime.Lunch)
        assertEquals("POST /api/food-entry-meals/from-photo-estimate", asked.last().first)
        val body = sent()
        assertEquals("grouped", body["mode"].asString)
        assertEquals("2026-03-14", body["entry_date"].asString)
        assertEquals("12:05:09", body["entry_time"].asString)
        assertEquals("lunch", body["meal_type"].asString)
        assertEquals("Chicken Rice Bowl", body["name"].asString)
        val rice = body.getAsJsonArray("items")[0].asJsonObject
        assertEquals(150.0, rice["quantity"].asDouble, 0.0)
        val food = rice.getAsJsonObject("food")
        assertEquals(30.0, food["carbs"].asDouble, 1e-9)
        assertEquals(100, food["serving_size"].asInt)
        assertEquals(0.4, food["dietary_fiber"].asDouble, 1e-9)
        // The server refuses any name it does not know.
        assertTrue(food.keySet().all { it in FOOD_FIELDS })
        assertEquals(setOf("mode", "entry_date", "entry_time", "meal_type", "name", "description", "items"), body.keySet())
        // What he typed stays with the meal, whatever the model named it.
        assertEquals("rice", body["description"].asString)
    }

    @Test fun `a saved meal has the diary's id, and is saved without one too`() {
        val meal = Meal("Oats", listOf(Ingredient("Oats", "", 40.0, Macros(1, 2, 3, 4))))
        answer = { 201 to """{"food_entry_meal_id":"d1","food_entry_ids":["e1"],"meal_template_id":null}""" }
        assertEquals("d1", sparky().add(meal, noon, Mealtime.Lunch))
        answer = { 201 to "{}" }
        assertNull(sparky().add(meal, noon, Mealtime.Lunch))
    }

    @Test fun `a meal the diary has is known by its name and time`() {
        val meal = Meal("Oats", listOf(Ingredient("Oats", "", 0.0, Macros(1, 2, 3, 4))))
        answer = { 200 to """[{"id":"d1","name":"Oats","entry_time":"12:05:09"}]""" }
        assertEquals(SparkyFitness.Kept("d1"), sparky().find(meal, noon))
        // One without an id is there all the same.
        answer = { 200 to """[{"name":"Oats","entry_time":"12:05:09"}]""" }
        assertEquals(SparkyFitness.Kept(null), sparky().find(meal, noon))
        assertEquals(List(2) { "GET /api/food-entry-meals/by-date/2026-03-14" }, asked.map { it.first })
        // The same dish at another time is another meal.
        answer = { 200 to """[{"name":"Oats","entry_time":"08:00:00"},{"name":"Oats","entry_time":null}]""" }
        assertNull(sparky().find(meal, noon))
        // A long name is cut, here after a space, which the server may not keep.
        val long = meal.copy(name = "a".repeat(199) + " bowl")
        answer = { 200 to """[{"id":"d2","name":"${"a".repeat(199)}","entry_time":"12:05:09"}]""" }
        assertEquals(SparkyFitness.Kept("d2"), sparky().find(long, noon))
    }

    /** The diary's [entries], the names of the meals on each day, and the foods as they are now, by variant. */
    private fun diary(entries: List<String>, meals: Map<String, String> = emptyMap(), foods: Map<String, String> = emptyMap()) {
        answer = { asked ->
            val last = asked.substringAfterLast('/')
            when {
                "/food-entries/range/" in asked -> 200 to entries.toString()
                "/food-entry-meals/by-date/" in asked -> 200 to "[${meals[last].orEmpty()}]"
                "/food-variants/" in asked -> foods[last]?.let { 200 to it } ?: (404 to """{"error":"Food variant not found."}""")
                else -> 201 to "{}"
            }
        }
    }

    private val today = LocalDate.of(2026, 3, 14)
    private val latte = listOf(
        entry("e1", "2026-03-13", "08:05:00", "Whole Milk", 240.0, 4.8, meal = "m1", variant = "v1"),
        entry("e2", "2026-03-13", "08:05:00", "Espresso", 60.0, 1.7, meal = "m1", variant = "v2"),
    )
    private val latteName = mapOf("2026-03-13" to """{"id":"m1","name":"Milk Coffee","description":"iced latte","entry_time":"08:05:00"}""")

    /** A made-up day: [balance] is SparkyFitness's, [entries] what the diary has. */
    private fun day(balance: String, vararg entries: String, goals: String = """{"calories":1500,"protein":150,"carbs":200,"fat":66.7}""", adjusted: String = "null", meals: String = "[]"): DayFood {
        answer = { call ->
            200 to when (call) {
                "GET /api/daily-summary" -> """{"calorieBalance":$balance,"goals":$goals,"adjustedGoals":$adjusted,"foodEntries":[${entries.joinToString(",")}]}"""
                "GET /api/food-entry-meals/by-date/2026-03-14" -> meals
                else -> error(call)
            }
        }
        return sparky().day(LocalDate.of(2026, 3, 14))
    }

    /** What is left of the burn is rounded by itself there, so here it is 1 more than the other two make it. */
    private fun balance(eaten: Int, remaining: Int, burn: Int?) =
        """{"eaten":$eaten,"burned":321,"remaining":$remaining,"goal":1234,"net":0,"bmr":1600${burn?.let { ""","maintenance":{"calories":$it,"remaining":${it - eaten + 1}}""" }.orEmpty()}}"""

    @Test fun `a day's calories are the server's own, and its goal is the two together`() {
        val under = day(balance(1276, 724, 2500))
        assertEquals("date=2026-03-14", query)
        assertEquals(listOf<Int?>(1276, 724, 2000, 2500, 1225), under.run { listOf(eaten, left, goal, burn?.calories, burn?.deficit) })
        val overGoal = day(balance(2013, -253, 2200))
        assertEquals(listOf<Int?>(2013, -253, 1760, 2200, 188), overGoal.run { listOf(eaten, left, goal, burn?.calories, burn?.deficit) })
        val overBurn = day(balance(2600, -600, 2500))
        assertEquals(listOf<Int?>(2600, -600, 2000, 2500, -99), overBurn.run { listOf(eaten, left, goal, burn?.calories, burn?.deficit) })
        val noBurn = day(balance(1276, 724, null))
        assertEquals(listOf<Int?>(1276, 724, 2000, null, null), noBurn.run { listOf(eaten, left, goal, burn?.calories, burn?.deficit) })
    }

    @Test fun `the goals for the macros are the adjusted ones when there are any`() {
        assertEquals(Figures(null, 150.0, 200.0, 66.7), day(balance(0, 2000, null)).goals)
        assertEquals(Figures(null, 160.0, 210.0, 70.0), day(balance(0, 2000, null), adjusted = """{"calories":2000,"protein":160,"carbs":210,"fat":70}""").goals)
    }

    private fun logged(id: String, name: String, type: String, figures: String, quantity: Double = 1.0, size: String = "1", unit: String = "cup", meal: String? = null, time: String? = null) =
        """{"id":"$id","food_name":"$name","meal_type":"$type","entry_date":"$DAY","entry_time":${time?.let { "\"$it\"" }},"quantity":$quantity,"unit":"$unit","serving_size":$size,"serving_unit":"$unit",$figures,"food_entry_meal_id":${meal?.let { "\"$it\"" }}}"""

    @Test fun `a day's meals are in his order, a saved one under its name, and the one for lows last`() {
        val food = day(
            balance(900, 1100, 2500),
            logged("e1", "Oats", "breakfast", """"calories":380,"protein":13,"carbs":60,"fat":7""", quantity = 50.0, size = "100", unit = "g"),
            logged("e2", "Skittles", "Blood sugar", """"calories":4,"protein":0,"carbs":0.9,"fat":0""", quantity = 12.0, unit = "piece"),
            logged("e3", "Bread", "lunch", """"calories":110,"protein":4,"carbs":21,"fat":1""", quantity = 2.0, unit = "slice", meal = "m1"),
            logged("e4", "Apple", "lunch", """"calories":95,"protein":0,"carbs":25,"fat":0""", unit = "medium"),
            logged("e5", "Turkey", "lunch", """"calories":118,"protein":24,"carbs":2,"fat":1""", meal = "m1"),
            meals = """[{"id":"m1","name":"Turkey sandwich"}]""",
        )
        assertEquals(listOf("Breakfast" to false, "Lunch" to false, "Blood sugar" to true), food.meals.map { it.name to it.lows })
        assertEquals(Triple("Oats", "50 g", Figures(190.0, 6.5, 30.0, 3.5)), food.meals[0].rows.single().foods.single().run { Triple(name, amount, figures) })
        val lunch = food.meals[1]
        assertEquals(listOf("Turkey sandwich" to true, "Apple" to false), lunch.rows.map { it.name to it.saved })
        assertEquals(listOf("Bread", "Turkey"), lunch.rows[0].foods.map { it.name })
        assertEquals(Figures(338.0, 32.0, 44.0, 3.0), lunch.rows[0].figures)
        assertEquals(Figures(433.0, 32.0, 69.0, 3.0), lunch.figures)
    }

    @Test fun `a day with no saved meal takes one call`() {
        day(balance(95, 1905, null), logged("e4", "Apple", "lunch", """"calories":95,"protein":0,"carbs":25,"fat":0"""))
        assertEquals(1, asked.size)
    }

    @Test fun `a figure missing is none, and adds nothing to a sum`() {
        val food = day(
            balance(95, 1905, null), logged("e1", "Stew", "dinner", """"calories":null,"protein":12,"carbs":null,"fat":null"""),
            logged("e2", "Bread", "dinner", """"calories":110,"protein":4,"carbs":21,"fat":null"""),
        ).meals.single()
        assertEquals(Figures(null, 12.0, null, null), food.rows[0].figures)
        assertEquals(Figures(110.0, 16.0, 21.0, null), food.figures)
    }

    @Test fun `a serving of no size is 100, as SparkyFitness counts it`() {
        val food = day(balance(190, 1810, null), logged("e1", "Oats", "breakfast", """"calories":380,"protein":13,"carbs":60,"fat":7""", quantity = 50.0, size = "null"))
        assertEquals(190.0, food.figures.calories!!, 1e-9)
    }

    @Test fun `calories split by 4, 4 and 9 a gram`() {
        assertEquals(Triple(0.25, 0.25, 0.5), Figures(999.0, 9.0, 9.0, 8.0).split())
        assertEquals(Triple(0.0, 1.0, 0.0), Figures(48.0, null, 11.0, 0.0).split())
        assertNull(Figures(150.0, null, 0.0, null).split())
    }

    @Test fun `a day whose calories are missing is no day of 0`() {
        assertEquals(MealFailure.Failed, failure { day("""{"eaten":100}""") })
    }

    @Test fun `a food has its fiber and what Meal needs to add it again, where the diary says`() {
        val foods = day(
            balance(300, 1700, null),
            logged("e1", "Apple", "lunch", """"calories":95,"protein":0,"carbs":25,"fat":0,"dietary_fiber":4.4,"food_id":"f1","variant_id":"v1"""", quantity = 2.0, unit = "medium"),
            logged("e2", "Stew", "lunch", """"calories":110,"protein":4,"carbs":null,"fat":1"""),
        ).meals.single().rows.map { it.foods.single() }
        assertEquals(listOf(8.8, null), foods.map { it.fiber })
        assertEquals(null, foods[1].again)
        foods[0].again!!.run { assertEquals(listOf("Apple", "2 medium", Macros(190, 50, 0, 0), KnownFood("f1", "v1", earlier = true), 8.8), listOf(name, portion, macros, known, others["dietary_fiber"])) }
    }

    @Test fun `the calendar's days are one call, each with the server's own calories`() {
        answer = { call ->
            assertEquals("GET /api/daily-summary/range", call)
            200 to """{"days":[${balance(1276, 724, 2500).dropLast(1)},"date":"2026-03-13","stepCalories":0},${balance(0, 2000, null).dropLast(1)},"date":"2026-03-14","stepCalories":0}]}"""
        }
        val days = sparky().days(LocalDate.of(2026, 3, 13), LocalDate.of(2026, 3, 14))
        assertEquals("startDate=2026-03-13&endDate=2026-03-14", query)
        assertEquals(1, asked.size)
        assertEquals(listOf<Any?>(LocalDate.of(2026, 3, 13), 1276, 724, Burn(2500, 1225)), days.entries.first().run { listOf(key, value.eaten, value.left, value.burn) })
        assertEquals(listOf<Any?>(LocalDate.of(2026, 3, 14), 0, 2000, null), days.entries.last().run { listOf(key, value.eaten, value.left, value.burn) })
        answer = { 500 to "" }
        assertEquals(MealFailure.Failed, failure { sparky().days(DAY, DAY) })
    }

    /** One day of a made-up diary that changes as v1.14.1 changes it: entries, and the names of the saved meals, by id. */
    private inner class FakeDiary(vararg logged: String) {
        val entries = logged.map { JsonParser.parseString(it).asJsonObject }.associateBy { it["id"].asString }.toMutableMap()
        val meals = mutableMapOf("m1" to "Turkey sandwich")
        /** The saved meals' own times. */
        val times = mutableMapOf("m1" to "12:10:33")
        val calls get() = asked.map { it.first }.filterNot { it.startsWith("GET") }
        /** Does what it is asked, and then this many answers are lost on the way back. */
        var loses = 0
        private val types = mapOf("t1" to "breakfast", "t2" to "lunch", "t3" to "dinner", "t4" to "snacks", "t9" to "Blood sugar")

        init {
            answer = { call -> serve(call).let { if (!call.startsWith("GET") && loses > 0) { loses--; 502 to "" } else it } }
        }

        private fun serve(call: String): Pair<Int, String> {
            val id = call.substringAfterLast('/')
            return when {
                call == "GET /api/daily-summary" -> 200 to """{"calorieBalance":${balance(900, 1100, 2500)},"goals":{},"adjustedGoals":null,"foodEntries":${entries.values}}"""
                call.startsWith("GET /api/food-entry-meals/by-date/") -> 200 to meals.map { (id, name) -> """{"id":"$id","name":"$name","entry_time":${times[id]?.let { "\"$it\"" }}}""" }.toString()
                call.startsWith("GET /api/food-entry-meals/") -> if (id in meals) 200 to """{"id":"$id","foods":${entries.values.filter { !it["food_entry_meal_id"].isJsonNull && it["food_entry_meal_id"].asString == id }}}""" else 404 to """{"message":"FoodEntryMeal not found"}"""
                call == "GET /api/meal-types" -> 200 to types.map { (id, name) -> """{"id":"$id","name":"$name"}""" }.toString()
                call.startsWith("PUT /api/food-entries/") -> entries[id]?.let { entry ->
                    if (sent().keySet() == setOf("entry_time")) return entry.add("entry_time", sent()["entry_time"]).let { 200 to "$entry" }
                    // The food as it is now, renamed and with other figures, and over it what is sent.
                    val food = JsonParser.parseString("""{"food_name":"Renamed","brand_name":"New","serving_size":7,"serving_unit":"spoon","calories":999,"protein":99,"carbs":99,"fat":99,"dietary_fiber":99}""").asJsonObject
                    (food.entrySet() + sent().entrySet()).forEach { (name, value) -> entry.add(name, value) }
                    200 to "$entry"
                } ?: NOT_FOUND
                call.startsWith("PUT /api/food-entry-meals/") -> {
                    // Foods sent would be made again, with other ids.
                    assertEquals(setOf("entry_time"), sent().keySet())
                    if (id !in meals) return 404 to """{"message":"FoodEntryMeal not found or permission denied."}"""
                    times[id] = sent()["entry_time"].asString
                    200 to "{}"
                }
                call == "POST /api/food-entries/move" -> {
                    val (foods, saved) = listOf("foodEntryIds", "loggedMealIds").map { name -> sent().getAsJsonArray(name).map { it.asString } }
                    val (from, to) = sent().run { get("sourceDate").asString to get("targetDate").asString }
                    val type = types.getValue(sent()["targetMealTypeId"].asString)
                    val moved = entries.values.filter { it["id"].asString in foods && it["food_entry_meal_id"].isJsonNull || !it["food_entry_meal_id"].isJsonNull && it["food_entry_meal_id"].asString in saved }
                    if (moved.isEmpty() || moved.any { it["entry_date"].asString != from && (it["entry_date"].asString != to || it["meal_type"].asString != type) }) return 409 to """{"error":"One or more selected entries changed. Refresh the diary."}"""
                    moved.forEach { it.addProperty("meal_type", type); it.addProperty("entry_date", to) }
                    204 to ""
                }
                call.startsWith("DELETE /api/food-entries/") -> if (entries.remove(id) != null) 200 to """{"message":"Food entry deleted successfully."}""" else NOT_FOUND
                call.startsWith("DELETE /api/food-entry-meals/") -> if (meals.remove(id) != null) {
                    entries.values.removeAll { !it["food_entry_meal_id"].isJsonNull && it["food_entry_meal_id"].asString == id }
                    204 to ""
                } else 500 to """{"error":"Food entry meal not found or not authorized to delete."}"""
                else -> error(call)
            }
        }

        fun lunch() = sparky().day(DAY).meals.first { it.type == "lunch" }.rows
        fun days() = entries.mapValues { it.value["entry_date"].asString }
        fun mealtimes() = entries.mapValues { it.value["meal_type"].asString }
    }

    private val lunch get() = FakeDiary(
        logged("e3", "Bread", "lunch", """"calories":110,"protein":4,"carbs":21,"fat":1""", quantity = 2.0, unit = "slice", meal = "m1"),
        logged("e5", "Turkey", "lunch", """"calories":118,"protein":24,"carbs":2,"fat":1""", meal = "m1"),
        logged("e4", "Apple", "lunch", """"calories":95.5,"protein":0,"carbs":25,"fat":0,"dietary_fiber":4.4,"brand_name":"Orchard"""", unit = "medium"),
        logged("e1", "Oats", "lunch", """"calories":380,"protein":13,"carbs":60,"fat":7""", quantity = 50.0, size = "null", unit = "g"),
    )

    @Test fun `another amount keeps the entry's own name and figures, though the food there has others now`() {
        val diary = lunch
        sparky().correct(diary.lunch().first { it.id == "e4" }.foods.single().copy(quantity = 2.0))
        assertEquals(listOf("PUT /api/food-entries/e4"), diary.calls)
        val now = diary.lunch().first { it.id == "e4" }.foods.single()
        assertEquals(DiaryFood("e4", "Apple", 2.0, "medium", Figures(95.5, 0.0, 25.0, 0.0), brand = "Orchard", fiberEach = 4.4), now.copy(again = null))
        assertEquals(191.0, now.figures.calories!!, 0.0)
    }

    @Test fun `a figure he types is what the entry comes to`() {
        val diary = lunch
        val oats = diary.lunch().first { it.id == "e1" }.foods.single()
        sparky().correct(oats.with(Figures(200.0, null, null, null)))
        val now = diary.lunch().first { it.id == "e1" }.foods.single()
        assertEquals(listOf(200.0, 6.5, 30.0, 3.5), now.figures.run { listOf(calories!!, protein!!, carbs!!, fat!!) })
        assertEquals("50 g", now.amount)
    }

    @Test fun `a food moves by itself, and a saved meal whole`() {
        val diary = lunch
        val rows = diary.lunch()
        sparky().move(rows.first { it.id == "e4" }, LUNCH, DAY, Mealtime.Snack, DAY)
        assertEquals(mapOf("e3" to "lunch", "e5" to "lunch", "e4" to "snacks", "e1" to "lunch"), diary.mealtimes())
        sparky().move(rows.first { it.saved }, LUNCH, DAY, Mealtime.Dinner, DAY)
        sparky().move(rows.first { it.id == "e1" }, LUNCH, DAY, Mealtime.BloodSugar, DAY)
        assertEquals(mapOf("e3" to "dinner", "e5" to "dinner", "e4" to "snacks", "e1" to "Blood sugar"), diary.mealtimes())
        assertEquals(rows.first { it.saved }.figures, sparky().day(DAY).meals.first { it.type == "dinner" }.figures)
    }

    @Test fun `on another day a food and a saved meal have every figure as it was, and the meal they were`() {
        val diary = lunch
        val rows = diary.lunch()
        sparky().move(rows.first { it.id == "e4" }, LUNCH, DAY, null, BEFORE)
        assertEquals(mapOf("e3" to "$DAY", "e5" to "$DAY", "e4" to "$BEFORE", "e1" to "$DAY"), diary.days())
        sparky().move(rows.first { it.saved }, LUNCH, DAY, Mealtime.Dinner, BEFORE)
        assertEquals(mapOf("e3" to "$BEFORE", "e5" to "$BEFORE", "e4" to "$BEFORE", "e1" to "$DAY"), diary.days())
        assertEquals(mapOf("e3" to "dinner", "e5" to "dinner", "e4" to "lunch", "e1" to "lunch"), diary.mealtimes())
        val after = sparky().day(BEFORE).meals.flatMap { it.rows }
        rows.filter { it.id != "e1" }.forEach { row -> assertEquals(row, after.first { it.id == row.id }) }
    }

    @Test fun `a time arrives, and every food and figure is as it was`() {
        val diary = lunch
        val rows = diary.lunch()
        assertEquals(LocalTime.of(12, 10, 33), rows.first { it.saved }.time)
        assertNull(rows.first { it.id == "e4" }.time)
        for (row in listOf(rows.first { it.saved }, rows.first { it.id == "e4" })) {
            sparky().time(row, LocalTime.of(9, 5))
            assertEquals(row.copy(time = LocalTime.of(9, 5)), diary.lunch().first { it.id == row.id })
        }
        assertEquals(listOf("PUT /api/food-entry-meals/m1", "PUT /api/food-entries/e4"), diary.calls)
    }

    @Test fun `delete sends only what he opened, and the last food of a saved meal takes the meal`() {
        val diary = lunch
        val rows = diary.lunch()
        sparky().delete(rows.first { it.id == "e4" })
        assertEquals(listOf("DELETE /api/food-entries/e4"), diary.calls)
        val sandwich = rows.first { it.saved }
        sparky().delete(sandwich.foods[0], sandwich)
        assertEquals(setOf("e5", "e1") to setOf("m1"), diary.entries.keys to diary.meals.keys)
        sparky().delete(sandwich.foods[1], sandwich)
        assertEquals(setOf("e1") to emptySet<String>(), diary.entries.keys to diary.meals.keys)
        assertEquals(listOf("DELETE /api/food-entries/e4", "DELETE /api/food-entries/e3", "DELETE /api/food-entries/e5", "DELETE /api/food-entry-meals/m1"), diary.calls)
    }

    @Test fun `a food added to a saved meal since he opened it keeps the meal`() {
        val diary = lunch
        val sandwich = diary.lunch().first { it.saved }
        diary.entries["e8"] = JsonParser.parseString(logged("e8", "Cheddar", "lunch", """"calories":115,"protein":7,"carbs":1,"fat":9""", meal = "m1")).asJsonObject
        sandwich.foods.forEach { sparky().delete(it, sandwich) }
        assertTrue("e8" in diary.entries && "m1" in diary.meals)
    }

    @Test fun `a saved meal is deleted with its foods`() {
        val diary = lunch
        sparky().delete(diary.lunch().first { it.saved })
        assertEquals(listOf("DELETE /api/food-entry-meals/m1") to setOf("e4", "e1"), diary.calls to diary.entries.keys)
    }

    @Test fun `a change whose answer was lost ends the same when it is sent again`() {
        val opened = lunch.lunch()
        val apple = opened.first { it.id == "e4" }
        val sandwich = opened.first { it.saved }
        for (change in listOf<SparkyFitness.() -> Unit>(
            { correct(apple.foods.single().copy(quantity = 2.0)) }, { move(apple, LUNCH, DAY, Mealtime.Snack, BEFORE) }, { move(sandwich, LUNCH, DAY, null, BEFORE) }, { time(apple, LocalTime.of(9, 5)) }, { time(sandwich, LocalTime.of(9, 5)) },
            { delete(apple) }, { delete(sandwich) }, { sandwich.foods.forEach { delete(it, sandwich) } },
        )) {
            val once = lunch
            sparky().change()
            val diary = lunch
            diary.loses = 1
            assertEquals(MealFailure.CantReach, failure { sparky().change() })
            sparky().change()
            assertEquals(Triple(once.entries, once.meals, once.times), Triple(diary.entries, diary.meals, diary.times))
        }
    }

    @Test fun `only the server's own words count as gone`() {
        val apple = lunch.lunch().first { it.id == "e4" }
        val sandwich = lunch.lunch().first { it.saved }
        answer = { 500 to """{"error":"Internal Server Error"}""" }
        assertEquals(MealFailure.Failed, failure { sparky().delete(sandwich) })
        assertEquals(MealFailure.Failed, failure { sparky().delete(apple) })
        answer = { 404 to "" }
        assertEquals(MealFailure.CantReach, failure { sparky().delete(apple) })
        // Nor does a page of something in front of it count as done.
        answer = { 200 to "<html>Sign in</html>" }
        for (change in listOf<() -> Unit>({ sparky().delete(apple) }, { sparky().delete(sandwich) }, { sparky().correct(apple.foods.single()) })) assertEquals(MealFailure.Failed, failure(change))
    }

    @Test fun `a food that is gone cannot be corrected`() {
        val diary = lunch
        val apple = diary.lunch().first { it.id == "e4" }
        diary.entries.clear()
        assertEquals(MealFailure.Failed, failure { sparky().correct(apple.foods.single()) })
    }

    @Test fun `what he ate before comes with its own figures, and no model is asked`() {
        diary(latte + entry("e3", "2026-03-14", "07:30:00", "Banana", 1.0, 27.0, size = 1.0, unit = "medium", type = "snacks"), latteName)
        val past = sparky().past(today).meals
        assertEquals(listOf("Banana", "Milk Coffee"), past.map { it.meal.name })
        assertEquals("iced latte", past[1].meal.words)
        assertEquals("breakfast" to LocalDate.of(2026, 3, 13), past[1].type to past[1].day)
        assertEquals(listOf(LocalTime.of(7, 30), LocalTime.of(8, 5)), past.map { it.time })
        assertEquals(listOf(12, 1), past[1].meal.ingredients.map { it.macros.carbs })
        assertEquals(listOf("240 g", "60 g"), past[1].meal.ingredients.map { it.portion })
        assertEquals("1 medium", past[0].meal.ingredients.single().portion)
        assertEquals(listOf("GET /api/food-entries/range/2026-02-13/2026-03-14", "GET /api/food-entry-meals/by-date/2026-03-13"), asked.map { it.first })
        assertTrue(asked.all { it.second == KEY })
    }

    @Test fun `a meal the diary has no time of day for says so`() {
        diary(latte.map { it.replace(""""08:05:00"""", "null") }, latteName)
        assertNull(sparky().past(today).meals.single().time)
    }

    @Test fun `a meal under Blood sugar goes with his own category's id, and with none is not saved`() {
        val oats = Meal("Oats", listOf(Ingredient("Oats", "1 bowl", 40.0, Macros(150, 27, 5, 3))))
        answer = { if ("meal-types" in it) 200 to """[{"id":"m1","name":"snacks"},{"id":"m2","name":"My Blood Sugar lows"}]""" else 201 to "{}" }
        sparky().add(oats, noon, Mealtime.BloodSugar)
        assertEquals("m2", sent()["meal_type_id"].asString)
        answer = { if ("meal-types" in it) 200 to "[]" else 201 to "{}" }
        asked.clear()
        assertEquals(MealFailure.NoLows, failure { sparky().add(oats, noon, Mealtime.BloodSugar) })
        assertTrue(asked.none { it.first.startsWith("POST") })
    }

    @Test fun `the mealtime he sees is the one saved, whatever the clock says`() {
        answer = { 201 to "{}" }
        sparky().add(Meal("Oats", listOf(Ingredient("Oats", "1 bowl", 40.0, Macros(150, 27, 5, 3)))), noon, Mealtime.Snack)
        assertEquals("snacks" to "12:05:09", sent()["meal_type"].asString to sent()["entry_time"].asString)
    }

    @Test fun `a food he renamed is saved under his name, as a new one`() {
        answer = { 201 to "{}" }
        val his = Ingredient("His Oats", "1 bowl", 40.0, Macros(150, 27, 5, 3), known = KnownFood("f1", "v1"))
        assertEquals(his, his.named("His Oats"))
        sparky().add(Meal("Oats", listOf(his.named("Overnight oats"))), noon, Mealtime.Lunch)
        val logged = sent().getAsJsonArray("items")[0].asJsonObject
        assertEquals("new" to "Overnight oats", logged["source"].asString to logged.getAsJsonObject("food")["name"].asString)
    }

    @Test fun `a meal's name is asked for once`() {
        diary(latte, latteName)
        val first = sparky().past(today).meals
        asked.clear()
        assertEquals(first, sparky().past(today, first).meals)
        assertEquals(1, asked.size)
    }

    @Test fun `a meal with a figure missing is not offered`() {
        for (bad in listOf(""""carbs":null""", """"carbs":-1""", """"serving_size":0""")) {
            val name = bad.substringBefore(':')
            diary(listOf(latte[0], latte[1].replace(Regex("$name:[0-9.]+"), bad)), latteName)
            asked.clear()
            val past = sparky().past(today)
            assertEquals(bad, emptyList<PastMeal>(), past.meals)
            assertEquals("but he ate its foods", setOf("fv1", "fv2"), past.foods)
            assertEquals("its name is not asked for", 1, asked.size)
        }
    }

    @Test fun `an amount in another unit than its serving is not offered`() {
        diary(listOf(latte[0].replace(""""unit":"g"""", """"unit":"cup""""), latte[1]), latteName)
        assertEquals(emptyList<PastMeal>(), sparky().past(today).meals)
    }

    @Test fun `a meal says when he had more at that mealtime than is offered`() {
        val fruit = listOf(entry("a1", "2026-03-13", "08:00:00", "Banana", 100.0, 27.0), entry("a2", "2026-03-13", "08:10:00", "Honey", 5.0, 80.0).replace(""""carbs":80.0""", """"carbs":null"""), entry("a3", "2026-03-13", "12:10:00", "Apple", 100.0, 14.0, type = "lunch"))
        fun partly() = sparky().past(today).meals.associate { it.meal.name to it.partly }
        diary(fruit)
        assertEquals("a food with no carbs", mapOf("Apple" to false, "Banana" to true), partly())
        diary(fruit.take(1) + latte)
        assertEquals("a meal with no name", mapOf("Banana" to true), partly())
        diary(fruit.take(1) + latte, latteName)
        assertEquals(mapOf("Banana" to false, "Milk Coffee" to false), partly())
    }

    @Test fun `a day that cannot be read keeps the meals of the others, and is the only one asked for again`() {
        diary(latte + entry("e3", "2026-03-12", "08:05:00", "Rice", 100.0, 28.0, meal = "m2"), latteName)
        val works = answer
        answer = { if (it.endsWith("2026-03-12")) 500 to "" else works(it) }
        val first = sparky().past(today)
        assertEquals(listOf("Milk Coffee") to MealFailure.Failed, first.meals.map { it.meal.name } to first.failure)
        asked.clear()
        answer = works
        diary(latte + entry("e3", "2026-03-12", "08:05:00", "Rice", 100.0, 28.0, meal = "m2"), latteName + ("2026-03-12" to """{"id":"m2","name":"Rice Bowl"}"""))
        val second = sparky().past(today, first.meals)
        assertEquals(listOf("Milk Coffee", "Rice Bowl") to null, second.meals.map { it.meal.name } to second.failure)
        assertEquals(listOf("2026-03-12"), asked.map { it.first.substringAfterLast('/') }.drop(1))
    }

    /** [call] has six calls for a day or a food under way at once, and never more. */
    private fun atOnce(call: () -> Unit) {
        val now = AtomicInteger()
        val top = AtomicInteger()
        val works = answer
        answer = { asked ->
            if ("by-date" in asked || "food-variants" in asked) {
                top.accumulateAndGet(now.incrementAndGet(), ::maxOf)
                Thread.sleep(150)
                now.decrementAndGet()
            }
            works(asked)
        }
        call()
        assertEquals(6, top.get())
    }

    @Test fun `days are asked for side by side, and no more once one fails`() {
        val days = (0L until 14L).map { today.minusDays(it) }
        diary(days.map { entry("e$it", "$it", "08:05:00", "Milk", 240.0, 4.8, meal = "m$it") }, days.associate { "$it" to """{"id":"m$it","name":"Milk $it"}""" })
        atOnce { assertEquals(days.map { "Milk $it" }, sparky().past(today).meals.map { it.meal.name }) }
        asked.clear()
        answer = answer.let { works -> { if ("by-date" in it) 500 to "" else works(it) } }
        assertEquals(MealFailure.Failed, sparky().past(today).failure)
        assertTrue("${asked.size}", asked.size <= 1 + 6)
    }

    @Test fun `the foods of a meal are checked side by side before it is saved`() {
        val foods = (1..8).map { "v$it" }
        diary(foods.map { entry("e$it", "2026-03-13", "08:05:00", "Food $it", 240.0, 4.8, meal = "m1", variant = it) }, latteName, foods.associateWith { serving(4.8) })
        val meal = sparky().past(today).meals.single().meal
        atOnce { sparky().add(meal, noon, Mealtime.Lunch) }
        assertEquals(foods, sent().getAsJsonArray("items").map { it.asJsonObject["variant_id"].asString })
    }

    @Test fun `a figure he left alone stays exact when another is corrected`() {
        val food = Ingredient("Syrup", "5 g", 5.0, Macros(13, 1, 0, 0), exact = Exact(13.0, 1.4, 0.0, 0.0))
        assertEquals(14, food.with(food.macros.copy(protein = 1)).scaled(50.0).macros.carbs)
    }

    @Test fun `a meal eaten again is logged as the same foods, with the words that find it`() {
        val foods = mapOf("v1" to serving(4.8), "v2" to serving(1.7))
        diary(latte, latteName, foods)
        sparky().add(sparky().past(today).meals.single().meal, noon, Mealtime.Lunch)
        val items = sent().getAsJsonArray("items").map { it.asJsonObject }
        assertEquals(listOf("existing" to 240.0, "existing" to 60.0), items.map { it["source"].asString to it["quantity"].asDouble })
        assertEquals("iced latte", sent()["description"].asString)
    }

    @Test fun `a food changed or deleted since is logged with the figures he approved`() {
        diary(latte, latteName, mapOf("v1" to serving(9.6)))
        sparky().add(sparky().past(today).meals.single().meal, noon, Mealtime.Lunch)
        val items = sent().getAsJsonArray("items").map { it.asJsonObject }
        assertEquals(listOf("new", "new"), items.map { it["source"].asString })
        assertEquals(5.0, items[0].getAsJsonObject("food")["carbs"].asDouble, 1e-9) // 12 g in 240 g
    }

    @Test fun `when a food cannot be looked up the meal is not saved`() {
        diary(latte, latteName)
        val meal = sparky().past(today).meals.single().meal
        asked.clear()
        answer = { 500 to "" }
        assertEquals(MealFailure.Failed, failure { sparky().add(meal, noon, Mealtime.Lunch) })
        assertTrue(asked.none { it.first.startsWith("POST") })
    }

    @Test fun `another amount takes its figures with it, from what they are and not as rounded`() {
        diary(listOf(entry("e1", "2026-03-13", "08:05:00", "Syrup", 5.0, 68.0, variant = "v1")), foods = mapOf("v1" to serving(68.0)))
        val syrup = sparky().past(today).meals.single().meal.ingredients.single()
        assertEquals(3, syrup.macros.carbs)
        val more = syrup.scaled(50.0)
        assertEquals("50 g" to 34, more.portion to more.macros.carbs)
        sparky().add(Meal("Syrup", listOf(more)), noon, Mealtime.Lunch)
        val item = sent().getAsJsonArray("items")[0].asJsonObject
        assertEquals("existing" to 50.0, item["source"].asString to item["quantity"].asDouble)
    }

    @Test fun `a changed figure of a food not kept in grams is logged for the amount eaten`() {
        diary(listOf(entry("e1", "2026-03-13", "08:05:00", "Banana", 2.0, 27.0, size = 1.0, unit = "medium")))
        val banana = sparky().past(today).meals.single().meal.ingredients.single()
        sparky().add(Meal("Banana", listOf(banana.with(banana.macros.copy(carbs = 50)))), noon, Mealtime.Lunch)
        val item = sent().getAsJsonArray("items")[0].asJsonObject
        assertEquals("medium" to 2.0, item["unit"].asString to item["quantity"].asDouble)
        val food = item.getAsJsonObject("food")
        assertEquals(Triple(2.0, "medium", 50.0), Triple(food["serving_size"].asDouble, food["serving_unit"].asString, food["carbs"].asDouble))
    }

    @Test fun `his foods are searched by name, each as one serving`() {
        answer = { 200 to """{"searchResults":[{"id":"f1","name":"Oat Milk","default_variant":${serving(6.5)}},{"id":"f2","name":"No Figures","default_variant":{"id":"v2","serving_size":100,"serving_unit":"g"}}]}""" }
        val milk = sparky().foods("oat & milk").single()
        assertEquals("GET /api/foods", asked.single().first)
        assertEquals("broadMatch=true&name=oat+%26+milk", query)
        assertEquals("Oat Milk" to 7, milk.name to milk.total.carbs)
        assertEquals("100 g", milk.ingredients.single().portion)
        assertEquals(KnownFood("f1", "v1", earlier = true), milk.ingredients.single().known)
    }

    @Test fun `a food found and changed before the save is logged with the figures he approved`() {
        answer = { 200 to """{"searchResults":[{"id":"f1","name":"Oat Milk","default_variant":${serving(7.0)}}]}""" }
        val milk = sparky().foods("oat").single()
        diary(emptyList(), foods = mapOf("v1" to serving(14.0)))
        sparky().add(milk, noon, Mealtime.Lunch)
        val item = sent().getAsJsonArray("items")[0].asJsonObject
        assertEquals("new" to 7.0, item["source"].asString to item.getAsJsonObject("food")["carbs"].asDouble)
    }

    @Test fun `all of his foods come in one call, each as one serving with its brand`() {
        fun saved(id: String, name: String, carbs: Double, more: String) = """{"id":"$id","name":"$name","default_variant":${serving(carbs)},$more}"""
        answer = { 200 to """{"totalCount":7,"foods":[
            ${saved("f1", "Spicy Deluxe", 24.0, """"brand":"Burger Barn","is_custom":true,"provider_type":"food_photo_estimate"""")},
            ${saved("f2", "Chicken", 0.0, """"brand":null,"is_custom":true,"provider_type":"food_photo_estimate"""")},
            ${saved("f3", "Seltzer", 0.0, """"brand":"","is_custom":true,"provider_type":null""")},
            ${saved("f4", "Unlisted", 0.0, """"brand":"Acme","is_custom":false,"provider_type":"openfoodfacts"""")},
            ${saved("f5", "Unlisted too", 0.0, """"is_custom":true,"provider_type":"fatsecret"""")},
            ${saved("f6", "Crackers", 60.0, """"is_custom":false,"provider_type":"usda"""")},
            {"id":"f7","name":"No Figures","default_variant":{"id":"v7","serving_size":100,"serving_unit":"g"}}]}""" }
        val foods = sparky().library().own
        assertEquals("GET /api/foods/foods-paginated", asked.single().first)
        assertEquals("foodFilter=mine&currentPage=1&itemsPerPage=1000&sortBy=name:asc", query)
        assertEquals("0 g from a product database can be a figure it does not have", listOf("Spicy Deluxe" to "Burger Barn", "Chicken" to null, "Seltzer" to null, "Crackers" to null), foods.map { it.name to it.brand })
        assertEquals(Triple("100 g", 24, KnownFood("f1", "v1", earlier = true)), foods.first().run { Triple(portion, macros.carbs, known) })
    }

    @Test fun `more than a thousand foods come page by page`() {
        answer = {
            val page = Regex("currentPage=(\\d+)").find(query!!)!!.groupValues[1].toInt()
            200 to (if (page == 1) 1..1000 else 1001..1002).joinToString(",", """{"totalCount":1002,"foods":[""", "]}") { """{"id":"f$it","name":"Food $it","is_custom":true,"default_variant":${serving(10.0)}}""" }
        }
        assertEquals((1..1002).map { "Food $it" }, sparky().library().own.map { it.name })
        assertEquals(2, asked.size)
    }

    @Test fun `a food typed in there with a brand, as a menu is, is apart from his others`() {
        fun saved(id: String, brand: String, more: String) = """{"id":"$id","name":"$id","brand":$brand,"is_custom":true,"default_variant":${serving(10.0)},$more}"""
        answer = { 200 to """{"foods":[${saved("menu", "\"Burger Barn\"", """"provider_type":null""")},${saved("plain", "null", """"provider_type":null""")},${saved("barcode", "\"Acme\"", """"provider_type":"openfoodfacts"""")},${saved("meal", "\"Burger Barn\"", """"provider_type":"food_photo_estimate"""")}]}""" }
        sparky().library().run {
            assertEquals(listOf("menu") to listOf("plain", "barcode", "meal"), branded.map { it.name } to own.map { it.name })
            assertEquals(listOf("barcode"), of("acme").map { it.name })
            assertEquals(setOf("menu", "meal"), of("Burger Barn").map { it.name }.toSet())
        }
    }

    @Test fun `with a restaurant named, a food of his by the same name counts only when it is of that one`() {
        fun fry(theirs: String?, named: String?): Ingredient {
            val brand = theirs?.let { "\"$it\"" } ?: "null"
            answer = { 200 to estimateOf(item("Oats", 30.0, """,${match("g").replace(""""brand":null""", """"brand":$brand""")},"preselect_match":true""")) }
            return sparky().estimate("oats", named).ingredients.single()
        }
        for (other in listOf("Acme", null)) assertEquals(Triple("Oats", null, "Burger Barn"), fry(other, "Burger Barn").run { Triple(name, known, brand) })
        assertEquals("f1" to "Burger Barn", fry("burger barn", "Burger Barn").run { known?.foodId to brand })
        assertEquals("he named none", "f1" to "Acme", fry("Acme", null).run { known?.foodId to brand })
    }

    @Test fun `a new food is kept with its restaurant, whatever he changes of it`() {
        answer = { 200 to ESTIMATE }
        val bowl = sparky().estimate("a rice bowl", "Burger Barn").asOne("rice bowl")
        for (food in listOf(bowl, bowl.with(bowl.macros.copy(carbs = 50)), bowl.named("Bowl"), bowl * 0.5)) {
            answer = { 201 to "{}" }
            sparky().add(Meal("Bowl", listOf(food)), noon, Mealtime.Lunch)
            assertEquals("Burger Barn", sent().getAsJsonArray("items").single().asJsonObject.getAsJsonObject("food")["brand"].asString)
        }
        sparky().add(Meal("Bowl", listOf(bowl.copy(brand = null))), noon, Mealtime.Lunch)
        assertFalse(sent().getAsJsonArray("items").single().asJsonObject.getAsJsonObject("food").has("brand"))
    }

    // Recipes

    /** A recipe's food, with [quantity] of it: [carbs] and the other figures are for 100 g. */
    private fun food(name: String, quantity: Double, carbs: Double) =
        """{"child_meal_id":null,"food_id":"f1","variant_id":"v1","food_name":"$name","quantity":$quantity,"unit":"g","serving_size":100,"serving_unit":"g","calories":80,"carbs":$carbs,"protein":2,"fat":1,"sodium":10}"""

    private fun recipe(name: String, foods: List<String>, servings: String = "1") =
        """{"id":"r1","name":"$name","serving_size":1,"serving_unit":"serving","total_servings":$servings,"created_at":"2026-03-13T18:20:00.000Z","foods":$foods}"""

    private fun read(vararg them: String): Recipes {
        answer = { 200 to them.toList().toString() }
        return sparky().recipes()
    }

    private fun recipes(vararg them: String) = read(*them).whole

    /** 49.8 g of carbs and 49.8 g: 99.6 g in all. */
    private val soup = listOf(food("Potatoes", 249.0, 20.0), food("Leeks", 498.0, 10.0))

    @Test fun `his own recipes come in one call, each the sum of its foods by their amounts`() {
        val made = recipes(recipe("Potato Soup", soup)).single()
        assertEquals(listOf("GET /api/meals" to KEY), asked.map { it.first to it.second })
        assertEquals("filter=mine", query)
        assertEquals("Potato Soup" to Instant.parse("2026-03-13T18:20:00Z"), made.name to made.entered)
        assertEquals(listOf("Potatoes", "Leeks"), made.foods.map { it.name })
        val whole = made.of(1.0)!!
        assertEquals(99.6, whole.exact.carbs, 1e-9)
        assertEquals(747 * 0.8, whole.exact.calories, 1e-9)
        assertEquals("Potato Soup" to "Whole recipe", whole.name to whole.portion)
        assertEquals(mapOf("sodium" to 74.7), whole.others.mapValues { Math.round(it.value * 1000) / 1000.0 })
    }

    @Test fun `a share is rounded once, at the end`() {
        // 12.45 g. From 100 g, the whole as it would be shown, it would be 12.5 g, so 13.
        val share = recipes(recipe("Potato Soup", soup)).single().of(1.0 / 8)!!
        assertEquals(12, share.macros.carbs)
        assertEquals(Triple("1/8 of the recipe", 0.125, "recipe"), Triple(share.portion, share.amount, share.unit))
    }

    @Test fun `a share of a recipe is saved as an estimate, since a recipe does not say what its foods are`() {
        val share = recipes(recipe("Potato Soup", soup)).single().of(0.25)!!
        answer = { 201 to "{}" }
        sparky().add(Meal("Lunch", listOf(share)), noon, Mealtime.Lunch)
        assertEquals("medium", items().single().getAsJsonObject("food")["ai_confidence"].asString)
    }

    @Test fun `a recipe split into servings goes by them`() {
        val made = recipes(recipe("Potato Soup", soup, servings = "\"6\"")).single()
        val some = made.of(1.5)!!
        assertEquals(listOf("1 1/2 servings", 1.5, "serving", 25), listOf(some.portion, some.amount, some.unit, some.macros.carbs))
        assertEquals("1 serving", made.of(1.0)!!.portion)
        assertEquals("all of it", 100, made.of(6.0)!!.macros.carbs)
        assertNull("more than it made", made.of(6.1))
    }

    @Test fun `no more than the whole of a recipe, and no nothing`() {
        val made = recipes(recipe("Potato Soup", soup)).single()
        for (count in listOf(2.0, 1.01, 0.0, -1.0)) assertNull("$count", made.of(count))
    }

    /** Any but the whole one is left out, but for its name: a share of it would be of the wrong whole. */
    private fun notOffered(bad: String) = read(bad, recipe("Whole", soup)).let { assertEquals(listOf("Whole") to listOf("Bad"), it.whole.map(Recipe::name) to it.incomplete) }

    @Test fun `a recipe with a figure missing is not offered`() =
        notOffered(recipe("Bad", listOf(soup[0], soup[1].replace(""""carbs":10.0""", """"carbs":null"""))))

    @Test fun `a recipe with an amount in another unit is not offered`() =
        notOffered(recipe("Bad", listOf(soup[0], soup[1].replace(""""unit":"g","serving_size"""", """"unit":"cup","serving_size""""))))

    @Test fun `a recipe with an amount in no unit is not offered`() {
        for (none in listOf("", """"unit":null,""", """"unit":" ",""")) notOffered(recipe("Bad", listOf(soup[0], soup[1].replace(""""unit":"g",""", none))))
    }

    @Test fun `a recipe that makes 0 servings is not offered`() = notOffered(recipe("Bad", soup, servings = "0"))

    @Test fun `a recipe that does not say how many servings it makes is not offered`() = notOffered(recipe("Bad", soup, servings = "null"))

    @Test fun `a recipe with a recipe inside it is not offered`() =
        notOffered(recipe("Bad", listOf(soup[0], soup[1].replace(""""child_meal_id":null""", """"child_meal_id":"r2""""))))

    @Test fun `a recipe with no foods is not offered`() = notOffered(recipe("Bad", emptyList()))

    @Test fun `a nutrient not every food lists is not given for the whole`() {
        assertEquals(emptyMap<String, Double>(), recipes(recipe("Soup", listOf(soup[0], soup[1].replace(""""sodium":10""", """"sodium":null""")))).single().of(1.0)!!.others)
    }

    @Test fun `a share is saved as one new food, and the diary has the same figures`() {
        for ((servings, count) in listOf("1" to 1.0 / 3, "6" to 1.5)) {
            val share = recipes(recipe("Potato Soup", soup, servings)).single().of(count)!!
            answer = { 201 to "{}" }
            sparky().add(Meal("Potato Soup", listOf(share)), noon, Mealtime.Lunch)
            val item = sent().getAsJsonArray("items").single().asJsonObject
            val food = item.getAsJsonObject("food")
            val unit = if (servings == "1") "recipe" else "serving"
            assertEquals(listOf("new", "Potato Soup", count, unit, unit), listOf(item["source"].asString, food["name"].asString, item["quantity"].asDouble, item["unit"].asString, food["serving_unit"].asString))
            assertEquals(share.macros.carbs.toDouble(), food["carbs"].asDouble, 1e-9)
            assertTrue(food.keySet().all { it in FOOD_FIELDS })
            // As SparkyFitness then has it: the food's own figures for its serving, and the amount eaten.
            val entry = food.deepCopy().apply {
                add("quantity", item["quantity"]); add("unit", item["unit"]); addProperty("food_name", "Potato Soup"); addProperty("food_id", "f9"); addProperty("variant_id", "v9")
                addProperty("id", "e9"); addProperty("entry_date", "2026-03-14"); addProperty("entry_time", "12:05:09"); addProperty("meal_type", "lunch")
            }
            answer = { 200 to "[$entry]" }
            val eaten = sparky().past(today).meals.single().meal.ingredients.single()
            assertEquals(share.macros to share.portion, eaten.macros to eaten.portion)
        }
    }

    @Test fun `an amount he types is a fraction, a mixed number or a decimal`() {
        for ((typed, read) in listOf("1/6" to 1.0 / 6, "1 1/2" to 1.5, " 2  3/4 " to 2.75, "0.75" to 0.75, ".5" to 0.5, "2" to 2.0, "11/2" to 5.5)) assertEquals(typed, read, amount(typed)!!, 1e-12)
        for (typed in listOf("", " ", "0", "0/4", "1/0", "1/", "/2", "1 2", "1 3/2", "1.5.2", "1.5/2", "-1", "half", "1/2 cup", "1,5", "1e3", "NaN", ".")) assertNull(typed, amount(typed))
    }

    @Test fun `an amount is read back in words`() {
        val words = listOf(1.0 / 8 to "1/8", 1.0 / 3 to "1/3", 1.5 to "1 1/2", 2.0 to "2", 5.5 to "5 1/2", 0.37 to "0.37", 1.0 / 999 to "0.001", 12.345 to "12.345")
        for ((amount, said) in words) assertEquals("$said ${if (amount > 1) "servings" else "serving"}", Ingredient.portion(amount, Ingredient.SERVING))
    }

    @Test fun `a product is counted as its label does, or by the serving`() {
        val bread = Product("Sourdough bread", 2.0, "slices", 2.0, listOf(220.0, 42.0, 8.0, 2.0))
        assertEquals("1 slice" to 21, bread.of(1.0)!!.let { it.portion to it.macros.carbs })
        assertEquals("1 1/2 slices", bread.of(1.5)!!.portion)
        val bar = Product("Oat bar", 1.0, "bar", 1.0, listOf(190.0, 29.0, 3.0, 7.0), weighs = Measure(40.0, "g"))
        assertEquals("2 bars, 80 g" to 58, bar.of(2.0)!!.let { it.portion to it.macros.carbs })
        val rice = Product("Rice", 100.0, "g", 40.0, listOf(350.0, 80.0, 7.0, 1.0))
        val two = rice.of(2.0)!!
        assertEquals(listOf("2 servings, 80 g", 80.0, "g", 64), listOf(two.portion, two.amount, two.unit, two.macros.carbs))
        for (none in listOf(0.0, -1.0)) assertNull(rice.of(none))
        assertNull("no carbs listed", rice.copy(figures = listOf(350.0, null, 7.0, 1.0)).of(1.0))
        assertNull("no serving", rice.copy(serving = null).of(1.0))
    }

    // Barcodes

    /** What he has when he says he has one serving, by the label's count or by servings. */
    private fun Product.aServing() = of(if (counts == unit) serving!! else 1.0)

    /** SparkyFitness's answer to a barcode: the food as it maps it, and the product as Open Food Facts has it. */
    private fun scanned(source: String, variant: String, raw: String = "null", id: String = ""): Product {
        answer = { 200 to """{"source":"$source","food":{${id}"name":"Oat Crunch Bar","default_variant":$variant},"barcode_raw":$raw}""" }
        return sparky().product("012345678905")
    }

    /** What it makes of a product with no carbohydrates listed: 0, as of any figure it does not find. */
    private fun mapped(carbs: Double, size: Double = 40.0, unit: String = "g") =
        """{"serving_size":$size,"serving_unit":"$unit","calories":190,"carbs":$carbs,"protein":3,"fat":7,"dietary_fiber":0,"sodium":95}"""

    private fun raw(nutriments: String, serving: String = "40") = """{"serving_quantity":$serving,"nutriments":{$nutriments}}"""
    private val listed = """"energy-kcal_100g":475,"proteins_100g":7.5,"fat_100g":17.5"""

    @Test fun `a barcode is looked up by its number, and its figures are for its serving`() {
        val bar = scanned("openfoodfacts", mapped(29.0), raw("""$listed,"carbohydrates_100g":72.5"""))
        assertEquals("GET /api/foods/barcode/012345678905" to KEY, asked.single().first to asked.single().second)
        assertNull(bar.lacks)
        assertEquals(Triple("Oat Crunch Bar", "1 serving, 40 g", Macros(190, 29, 3, 7)), bar.aServing()!!.let { Triple(it.name, it.portion, it.macros) })
        assertNull("no food of his", bar.aServing()!!.known)
        // What SparkyFitness has as 0 may be unknown, and is not kept as 0.
        assertEquals(mapOf("sodium" to 95.0), bar.aServing()!!.others)
    }

    @Test fun `a product with no carbohydrate figure is not listed, never 0`() {
        for (nutriments in listOf(listed, """$listed,"carbohydrates_100g":null""", """$listed,"carbohydrates_100g":""""", """$listed,"carbohydrates_unit":"g"""")) {
            val bar = scanned("openfoodfacts", mapped(0.0), raw(nutriments))
            assertEquals(nutriments, MealFailure.NoCarbs to null, bar.lacks to bar.aServing())
            assertEquals(listOf(190.0, null, 3.0, 7.0), bar.figures)
        }
        // Nothing to tell a 0 by.
        for (raw in listOf("null", "{}", "[]", """{"nutriments":null}""")) assertEquals(raw, MealFailure.NoCarbs, scanned("openfoodfacts", mapped(29.0), raw).lacks)
    }

    @Test fun `a figure for a serving of no known size is not listed`() {
        for (serving in listOf("null", "0", """"""""))
            assertEquals(serving, MealFailure.NoCarbs, scanned("openfoodfacts", mapped(0.0, size = 100.0), raw("""$listed,"carbohydrates_serving":29""", serving)).lacks)
        assertEquals(29, scanned("openfoodfacts", mapped(29.0), raw("""$listed,"carbohydrates_serving":29""")).aServing()!!.macros.carbs)
    }

    @Test fun `a product that lists 0 g has 0 g`() {
        for (zero in listOf("0", """"0"""")) assertEquals(0, scanned("openfoodfacts", mapped(0.0), raw("""$listed,"carbohydrates_100g":$zero""")).aServing()!!.macros.carbs)
    }

    @Test fun `another figure not listed is no figure either`() {
        val bar = scanned("openfoodfacts", mapped(29.0), raw(""""energy_100g":1987,"carbohydrates_100g":72.5,"fat_100g":17.5"""))
        assertEquals(MealFailure.NoProtein to null, bar.lacks to bar.aServing())
        assertEquals(listOf(MealFailure.NoCalories, MealFailure.NoCarbs, MealFailure.NoFat), listOf(0, 1, 3).map { i -> bar.copy(figures = List(4) { if (it == i) null else 1.0 }).lacks })
        assertEquals("kJ will do for calories", listOf(190.0, 29.0, null, 7.0), bar.figures)
    }

    @Test fun `carbs of 0 from another outside source are not listed`() {
        for (source in listOf("usda", "fatsecret", "yazio", "another")) {
            assertEquals(source, MealFailure.NoCarbs, scanned(source, mapped(0.0)).lacks)
            assertEquals(source, 29, scanned(source, mapped(29.0)).aServing()!!.macros.carbs)
        }
    }

    @Test fun `a product with no serving size has no amount, and its figures are for 100 g`() {
        val bar = scanned("openfoodfacts", mapped(72.5, size = 100.0), raw("""$listed,"carbohydrates_100g":72.5""", "null"))
        assertEquals(MealFailure.NoAmount to null, bar.lacks to bar.aServing())
        assertEquals(Triple(null, 100.0, "g"), Triple(bar.serving, bar.per, bar.unit))
    }

    @Test fun `with figures answered for 100 g the serving's are worked out`() {
        val bar = scanned("openfoodfacts", mapped(72.5, size = 100.0), raw("""$listed,"carbohydrates_100g":72.5""")).aServing()!!
        assertEquals("1 serving, 40 g" to 29, bar.portion to bar.macros.carbs)
    }

    @Test fun `a serving the label also counts is that many, and its weight`() {
        fun counted(size: Double, unit: String, metric: Double = 40.0, carbs: Double = 29.0, source: String = "openfoodfacts") = """{"source":"$source","food":{"name":"Oat Crunch Bar",
            "default_variant":${mapped(carbs, metric)},"variants":[${mapped(carbs, metric)},${mapped(29.0)},${mapped(29.0, size, unit)}]},"barcode_raw":${raw("""$listed,"carbohydrates_100g":72.5""")}}"""
        fun product(answered: String): Ingredient { answer = { 200 to answered }; return sparky().product("012345678905").aServing()!! }

        val bar = product(counted(1.0, "bar"))
        assertEquals(listOf("1 bar, 40 g", 1.0, "bar", Macros(190, 29, 3, 7)), listOf(bar.portion, bar.amount, bar.unit, bar.macros))
        assertEquals("2.5 bar, 100 g" to 73, bar.scaled(2.5).let { it.portion to it.macros.carbs })
        assertEquals("the weight stands when he corrects a figure", "2 bar, 80 g", bar.with(Macros(190, 30, 3, 7)).scaled(2.0).portion)
        assertEquals("2 cookies, 40 g" to 29, product(counted(2.0, "cookies")).let { it.portion to it.macros.carbs })
        assertEquals("answered for 100 g", "2 cookies, 40 g" to 29, product(counted(2.0, "cookies", 100.0, 72.5)).let { it.portion to it.macros.carbs })
        assertEquals("a unit too long to stand beside its number", "1 serving, 40 g", product(counted(1.0, "individually wrapped bar")).portion)
        assertEquals("another source's servings may be of other sizes", "1 serving, 40 g", product(counted(1.0, "bar", source = "fatsecret")).portion)

        sparky().add(Meal("Bar", listOf(bar)), LocalDateTime.of(2026, 1, 5, 8, 0), Mealtime.Breakfast)
        val item = sent().getAsJsonArray("items")[0].asJsonObject
        val food = item.getAsJsonObject("food")
        assertEquals(listOf("1.0", "bar", "1.0", "bar", "29.0"), listOf(item["quantity"], item["unit"], food["serving_size"], food["serving_unit"], food["carbs"]).map { it.asString })
    }

    @Test fun `a blank unit is none`() {
        for (blank in listOf("", " ")) for (source in listOf("local", "usda"))
            assertEquals("$source '$blank'", "g" to "serving", scanned(source, mapped(29.0, unit = blank)).let { it.unit to it.counts })
    }

    @Test fun `figures for 100 g or ml are never taken for another unit`() {
        for ((theirs, unit) in listOf("oz" to "g", "kg" to "g", "l" to "ml", "ml" to "ml"))
            assertEquals(theirs, unit, scanned("openfoodfacts", mapped(10.0, size = 100.0, unit = theirs), raw("""$listed,"carbohydrates_100g":10""", "null")).unit)
    }

    @Test fun `a number nobody knows is not found`() {
        answer = { 200 to """{"source":"not_found","food":null}""" }
        assertEquals(MealFailure.NotFound, failure { sparky().product("012345678905") })
        for (bad in listOf("<html>", "[]", "{}", """{"source":"usda","food":null}""")) {
            answer = { 200 to bad }
            assertEquals(bad, MealFailure.Failed, failure { sparky().product("012345678905") })
        }
    }

    @Test fun `carbs of 0 in a saved food that came from a product database are not listed`() {
        fun saved(fields: String, carbs: Double) = scanned("local", mapped(carbs), id = """"id":"f1",$fields""")
        val provider = """"is_custom":false,"provider_type":"openfoodfacts","provider_external_id":"012345678905","""
        assertEquals(MealFailure.NoCarbs to null, saved(provider, 0.0).let { it.lacks to it.aServing() })
        assertEquals(29, saved(provider, 29.0).aServing()!!.macros.carbs)
        assertEquals("his own food's 0 is his", 0, saved(""""is_custom":true,"provider_type":null,""", 0.0).aServing()!!.macros.carbs)
        // One that says neither, or both, may still hold a database's 0.
        for (unclear in listOf("", """"is_custom":true,"provider_type":"openfoodfacts",""")) assertEquals(unclear, MealFailure.NoCarbs, saved(unclear, 0.0).lacks)
    }

    @Test fun `a saved food found by its barcode keeps its ids, and is taken as it is`() {
        val his = scanned("local", """{"id":"v1","serving_size":1,"serving_unit":"bar","calories":0,"carbs":0,"protein":0,"fat":0}""", id = """"id":"f1","is_custom":true,""").aServing()!!
        assertEquals(KnownFood("f1", "v1", earlier = true), his.known)
        assertEquals("1 bar" to Macros.ZERO, his.portion to his.macros)
        assertEquals("a blank is no 0 there either", MealFailure.NoCarbs, scanned("local", mapped(29.0).replace("29.0", "null"), id = """"id":"f1",""").lacks)
    }

    @Test fun `each refusal has its words`() {
        val expected = listOf(
            Triple(401, """{"error":"Authentication required."}""", MealFailure.KeyRefused),
            Triple(403, """{"error":"This API key is read-only."}""", MealFailure.ReadOnlyKey),
            Triple(403, """{"error":"API key is disabled."}""", MealFailure.KeyRefused),
            Triple(422, """{"error":"x","code":"NO_AI_CONFIGURED"}""", MealFailure.NoModel),
            Triple(422, """{"error":"x","code":"PARSE_ERROR"}""", MealFailure.Failed),
            Triple(504, """{"error":"x","code":"TIMEOUT"}""", MealFailure.TooSlow),
            Triple(502, "<html>", MealFailure.CantReach),
            Triple(500, "", MealFailure.Failed),
        )
        for ((status, text, failure) in expected) {
            answer = { status to text }
            assertEquals("$status $text", failure, failure { sparky().estimate("rice") })
        }
    }

    @Test fun `an answer with no food, a missing carb figure or another shape is no estimate`() {
        answer = { 200 to estimateOf("") }
        assertEquals(MealFailure.NoFood, failure { sparky().estimate("hello") })
        for (bad in listOf("<html>", "", "[]", "{}", estimateOf(item("Rice", 1.0).replace(""""carbs_g":1.0,""", "")), estimateOf(item("Rice", -5.0)))) {
            answer = { 200 to bad }
            assertEquals(bad, MealFailure.Failed, failure { sparky().estimate("rice") })
        }
    }

    @Test fun `the key is tried on a request for no estimate, which costs nothing`() {
        answer = { 400 to """{"error":"Send an image, or a description of the meal.","code":"INVALID_REQUEST"}""" }
        sparky().check()
        assertEquals("POST /api/foods/estimate-food-photo", asked.single().first)
        assertEquals("""{"description":""}""", asked.single().third)
        answer = { 403 to """{"error":"This API key is read-only."}""" }
        assertEquals(MealFailure.ReadOnlyKey, failure { sparky().check() })
        answer = { 200 to "<html>" }
        assertEquals(MealFailure.Failed, failure { sparky().check() })
    }

    @Test fun `a slow server and one that is not there are told apart`() {
        slowMs = 600
        assertEquals(MealFailure.TooSlow, failure { sparky(estimateMs = 100).estimate("rice") })
        val gone = sparky()
        server.stop()
        assertEquals(MealFailure.CantReach, failure { gone.check() })
    }

    @Test fun `a redirect is not followed, so the key goes nowhere else`() {
        location = "http://127.0.0.1:${server.listeningPort}/elsewhere"
        answer = { 302 to "" }
        assertEquals(MealFailure.CantReach, failure { sparky().check() })
        assertEquals(1, asked.size)
    }

    @Test fun `a failure carries neither the key nor the address`() {
        answer = { 401 to """{"error":"$KEY"}""" }
        val e = assertThrows(MealException::class.java) { sparky().check() }
        assertFalse(KEY in e.stackTraceToString())
        assertFalse("127.0.0.1" in e.stackTraceToString())
    }

    @Test fun `a key no header can hold is refused, and the failure does not have it`() {
        val e = assertThrows(MealException::class.java) { SparkyFitness("http://127.0.0.1:${server.listeningPort}", "made-up\nkey").check() }
        assertEquals(MealFailure.KeyRefused, e.failure)
        assertFalse("made-up" in e.stackTraceToString())
        assertTrue(asked.isEmpty())
    }

    @Test fun `an empty answer to a save is not a meal kept`() {
        answer = { 200 to "" }
        assertEquals(MealFailure.Failed, failure { sparky().add(Meal("Oats", listOf(Ingredient("Oats", "1 bowl", 40.0, Macros(150, 27, 5, 3)))), noon, Mealtime.Lunch) })
    }

    @Test fun `a nutrient left blank does not lose the estimate`() {
        answer = { 200 to estimateOf(item("Oats", 30.0, ""","sodium_mg":null""")) }
        assertEquals(30, sparky().estimate("oats").total.carbs)
    }

    @Test fun `a port there is none of is no address`() = assertNull(SparkyFitness.address("food.example.com:99999"))

    @Test fun `the address is https, whatever way he types it`() {
        for (typed in listOf("https://food.example.com", " food.example.com ", "https://food.example.com/", "https://food.example.com/api/", "HTTPS://food.example.com/api"))
            assertEquals(typed, "https://food.example.com", SparkyFitness.address(typed))
        assertEquals("https://example.com:8443/food", SparkyFitness.address("example.com:8443/food/"))
        for (typed in listOf("", "http://food.example.com", "https://", "two words", "https://a:b@food.example.com")) assertNull(typed, SparkyFitness.address(typed))
    }

    @Test fun `the meal goes by the clock`() {
        val at = { h: Int -> Mealtime.at(LocalTime.of(h, 0)) }
        assertEquals(listOf(Mealtime.Snack, Mealtime.Breakfast, Mealtime.Breakfast, Mealtime.Lunch, Mealtime.Lunch, Mealtime.Dinner, Mealtime.Dinner, Mealtime.Snack), listOf(3, 4, 10, 11, 15, 16, 21, 22).map(at))
    }

    private companion object {
        val DAY: LocalDate = LocalDate.of(2026, 3, 14)
        val BEFORE: LocalDate = DAY.minusDays(1)
        val LUNCH = DiaryMeal("lunch", emptyList())
        val NOT_FOUND = 404 to """{"error":"Food entry not found."}"""
        const val KEY = "made-up-key-0123456789"
        val FOOD_FIELDS = setOf(
            "name", "brand", "serving_size", "serving_unit", "calories", "protein", "carbs", "fat", "dietary_fiber", "sugars", "saturated_fat", "polyunsaturated_fat",
            "monounsaturated_fat", "trans_fat", "cholesterol", "sodium", "potassium", "calcium", "iron", "vitamin_a", "vitamin_c", "ai_confidence",
        )

        fun item(name: String, carbs: Double, extra: String = "") =
            """{"name":"$name","portion_description":"1 bowl","estimated_grams":40,"preparation":"","calories_kcal":160,"carbs_g":$carbs,"protein_g":5,"fat_g":3,"fiber_g":4,"sugar_g":1,"item_confidence":"high","assumptions":[]$extra}"""

        fun match(unit: String) =
            """"match":{"food_id":"f1","variant_id":"v1","food_name":"His Oats","brand":null,"serving_size":40,"serving_unit":"$unit","match_score":1,"scaled":{"calories_kcal":150,"carbs_g":27,"protein_g":5,"fat_g":3,"fiber_g":4,"sugar_g":1}}"""

        /** A diary entry as the range call gives it: [carbs] and the other figures are for one serving of [size]. */
        fun entry(id: String, day: String, time: String, name: String, quantity: Double, carbs: Double, size: Double = 100.0, unit: String = "g", type: String = "breakfast", meal: String? = null, variant: String = "v1") =
            """{"id":"$id","food_id":"f$variant","variant_id":"$variant","food_entry_meal_id":${meal?.let { "\"$it\"" }},"entry_date":"$day","entry_time":"$time","meal_type":"$type","food_name":"$name","quantity":$quantity,"unit":"$unit","serving_size":$size,"serving_unit":"$unit","calories":60,"carbs":$carbs,"protein":3,"fat":2,"sodium":null}"""

        /** A food's serving as it is now. */
        fun serving(carbs: Double) = """{"id":"v1","serving_size":100,"serving_unit":"g","calories":60,"carbs":$carbs,"protein":3,"fat":2,"sodium":null}"""

        fun estimateOf(items: String) = """{"meal_summary":"Oats","overall_confidence":"high","items":[$items],"totals":{"carbs_g":999}}"""

        val ESTIMATE = """{"meal_summary":"Chicken Rice Bowl","overall_confidence":"medium","confidence_reason":"","items":[
            {"name":"White Rice","portion_description":"1 cup cooked","estimated_grams":150,"preparation":"","calories_kcal":205.7,"carbs_g":44.6,"protein_g":4.2,"fat_g":0.4,"fiber_g":0.6,"sugar_g":0.1,"sodium_mg":2,"item_confidence":"high","assumptions":[]},
            {"name":"Chicken Thigh","portion_description":"1 medium","estimated_grams":116,"preparation":"grilled","calories_kcal":210,"carbs_g":0.5,"protein_g":26,"fat_g":10.9,"fiber_g":0,"sugar_g":0,"item_confidence":"low","assumptions":[]}],
            "totals":{"calories_kcal":999,"carbs_g":999,"protein_g":999,"fat_g":999},"clarifying_questions":[]}"""
    }
}
