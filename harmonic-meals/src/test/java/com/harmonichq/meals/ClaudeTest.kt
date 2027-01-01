package com.harmonichq.meals

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** Claude's Messages API, faked. The key and every food and figure are made up. */
class ClaudeTest {
    private class Asked(val what: String, val headers: Map<String, String>, val body: String)

    private val asked = mutableListOf<Asked>()
    private var answer: Pair<Int, String> = 200 to "{}"
    /** Those before [answer]. */
    private val first = mutableListOf<Pair<Int, String>>()
    private var slowMs = 0L
    private var location: String? = null

    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            val body = HashMap<String, String>()
            if (session.method == Method.POST) session.parseBody(body)
            asked += Asked("${session.method} ${session.uri}", session.headers, body["postData"].orEmpty())
            Thread.sleep(slowMs)
            val (status, text) = first.removeFirstOrNull() ?: answer
            val code = object : Response.IStatus { override fun getDescription() = "$status made-up"; override fun getRequestStatus() = status }
            return newFixedLengthResponse(code, "application/json", text).also { r -> location?.let { r.addHeader("Location", it) } }
        }
    }

    @Before fun start() = server.start()
    @After fun stop() = server.stop()

    private fun claude(key: String = KEY, timeoutMs: Int = 5_000) = Claude(key, "http://127.0.0.1:${server.listeningPort}", timeoutMs)
    private fun failure(call: () -> Unit) = assertThrows(MealException::class.java) { call() }.failure
    private fun sort(words: String = WORDS) = claude().sort(words, PAST, Recipes(), emptyList(), NOW)

    /** What web fetch returns of the page at [address]. */
    private fun page(address: String) = """{"type":"web_fetch_tool_result","tool_use_id":"srvtoolu_2","content":{"type":"web_fetch_result","url":"$address","content":{"type":"document","source":{"type":"text","media_type":"text/plain","data":"Made up"}},"retrieved_at":"2026-03-14T18:00:00Z"}}"""

    /** Claude's answer: its thinking, the pages it [fetched], then [text]. */
    private fun says(text: String, stop: String = "end_turn", fetched: List<String> = emptyList()) { answer = saying(text, stop, fetched) }
    private fun saying(text: String, stop: String = "end_turn", fetched: List<String> = emptyList()): Pair<Int, String> {
        val said = JsonObject().apply { addProperty("type", "text"); addProperty("text", text) }
        return 200 to """{"type":"message","role":"assistant","model":"claude-opus-5-6","content":[{"type":"thinking","thinking":"","signature":"s"},${fetched.joinToString("") { page(it) + "," }}$said],"stop_reason":"$stop"}"""
    }

    private fun part(words: String, kind: String, vararg numbers: Int, amount: String = "null", leftOut: List<Int> = emptyList(), swaps: List<String> = emptyList(), amounts: List<String> = emptyList(), name: String = "", brand: String = "", item: String = "", guessed: Boolean = false) =
        """{"words":"$words","name":"$name","brand":"$brand","item":"$item","kind":"$kind","numbers":${numbers.toList()},"amount":$amount,"guessed":$guessed,"left_out":$leftOut,"swaps":$swaps,"amounts":$amounts}"""
    private fun amount(number: String, kind: String = "share", unit: String = "") = """{"number":$number,"kind":"$kind","unit":"$unit"}"""
    private fun swap(food: Int, words: String, kind: String = "food", vararg numbers: Int, amount: String = "null", name: String = "", brand: String = "", item: String = "", guessed: Boolean = false) =
        """{"food":$food,"words":"$words","name":"$name","brand":"$brand","item":"$item","kind":"$kind","numbers":${numbers.toList()},"amount":$amount,"guessed":$guessed}"""
    private fun parts(vararg parts: String, mealtime: String = "null") = says("""{"parts":[${parts.joinToString(",")}],"mealtime":$mealtime}""")

    // Looking a dish up (#456)

    private fun found(listed: List<Listed> = LISTED) = claude().look("Casa Luna fish tacos", "fish tacos", "Casa Luna", listed)
    private fun look() = found() as Looked.One
    private fun source(address: String, title: String = "Casa Luna menu", gave: String = "What is in the dish") = """{"title":"$title","address":"$address","gave":"$gave"}"""
    private fun dishes(vararg dishes: String, found: String = "estimate", size: Boolean = false) = """{"found":"$found","size":$size,"dishes":[${dishes.joinToString(",")}]}"""
    private fun dish(amount: String = "3", carbs: String = "58", count: String = "3", unit: String = "tacos", sources: List<String> = listOf(source("https://casaluna.example/menu")), calories: String = "640", dish: String = "", about: String = "") =
        """{"number":null,"amount":$amount,"guessed":false,"dish":"$dish","about":"$about","estimate":{"order":"1 order of 3 tacos","count":$count,"unit":"$unit","calories":$calories,"carbs":$carbs,"protein":31,"fat":30,"sources":$sources}}"""
    private fun web(amount: String = "3", carbs: String = "58", count: String = "3", unit: String = "tacos", sources: List<String> = listOf(source("https://casaluna.example/menu")), calories: String = "640", dish: String = "") =
        dishes(dish(amount, carbs, count, unit, sources, calories, dish))
    private fun serving(number: String = "2", amount: String = "0.5", dish: String = "", guessed: Boolean = false) = """{"number":$number,"amount":$amount,"guessed":$guessed,"dish":"$dish","about":"","estimate":null}"""
    private fun there(number: String = "2", amount: String = "0.5", dish: String = "", guessed: Boolean = false) = dishes(serving(number, amount, dish, guessed), found = "listed")
    private val nothing = dishes(found = "nothing")
    private fun body(at: Int = asked.lastIndex) = JsonParser.parseString(asked[at].body).asJsonObject

    @Test fun `a look has the web tools and what is listed, with no figure`() {
        says(there())
        look()
        val one = asked.single()
        assertEquals("claude-opus-5-6", body()["model"].asString)
        assertEquals(listOf("web_search_20260318" to 10, "web_fetch_20260318" to 15), body().getAsJsonArray("tools").map { it.asJsonObject }.map { it["type"].asString to it["max_uses"].asInt })
        assertEquals(60_000, body().getAsJsonArray("tools")[1].asJsonObject["max_content_tokens"].asInt)
        assertEquals("high" to 32_000, body().getAsJsonObject("output_config")["effort"].asString to body()["max_tokens"].asInt)
        assertFalse("not documented with web search", body().has("fallbacks") || "anthropic-beta" in one.headers)
        assertEquals(
            JsonParser.parseString("""{"typed":"Casa Luna fish tacos","name":"fish tacos","brand":"Casa Luna","listed":[
                {"number":1,"database":"USDA","name":"Taco, fish","serving":"100 g"},{"number":2,"database":"FatSecret","name":"Fish Tacos","brand":"Casa Luna","serving":"1 plate"}]}"""),
            sent(),
        )
        for (figure in listOf("4111", "4222", "4333", "4444", "4555")) assertFalse(figure, figure in one.body)
        assertFalse(KEY in one.body)
    }

    @Test fun `a listed food has the database's figures for what he has of it, under his name for it`() {
        says(there())
        val found = look() as Looked.There
        assertEquals("FatSecret", found.database)
        found.food.run {
            assertEquals(listOf("Fish tacos", "Casa Luna", "0.5 plate"), listOf(name, brand, portion))
            assertEquals(Macros(300, 25, 15, 14), macros)
            assertFalse(estimated)
        }
    }

    @Test fun `a listed item is taken with something small added, under his name for it`() {
        says(there(amount = "1"))
        val found = claude().look("Casa Luna fish tacos with grilled peppers", "fish tacos with grilled peppers", "Casa Luna", LISTED) as Looked.There
        assertEquals(listOf("FatSecret", "Fish tacos with grilled peppers", "50"), listOf(found.database, found.food.name, "${found.food.macros.carbs}"))
        assertTrue("It is still that item when they add or leave off something small" in body()["system"].asString)
    }

    @Test fun `an estimate is for one order, with its sources`() {
        says(web(), fetched = listOf("https://casaluna.example/menu"))
        val found = look() as Looked.Web
        assertEquals(listOf(Source("Casa Luna menu", "https://casaluna.example/menu", "What is in the dish")), found.sources)
        found.food.run {
            assertEquals(listOf("Fish tacos", "Casa Luna", "1 order of 3 tacos", "tacos"), listOf(name, brand, portion, unit))
            assertEquals(Macros(640, 58, 31, 30) to 3.0, macros to amount)
            assertTrue(estimated)
        }
    }

    @Test fun `a menu with calories alone gives them as published, and its source says the carbs are estimated`() {
        val menu = "https://casaluna.example/menu.pdf"
        says(web(amount = "1.5", carbs = "44", calories = "520", sources = listOf(source(menu, gave = "Its own calories, carbs estimated"))), fetched = listOf("https://casaluna.example/menu", menu))
        val found = look() as Looked.Web
        assertEquals(260 to 22, found.food.macros.run { calories to carbs })
        assertEquals(listOf(Source("Casa Luna menu", menu, "Its own calories, carbs estimated")), found.sources)
        assertTrue("its carbs are a model's", found.food.estimated)
    }

    @Test fun `a dish his words only fit in part goes by the menu's own name for it`() {
        for (answer in listOf(web(dish = "Baja Shrimp Tacos"), there(dish = "Baja Shrimp Tacos"))) {
            says(answer)
            assertEquals("Baja Shrimp Tacos" to "Casa Luna", look().food.run { name to brand })
        }
        assertTrue("whenever their words fit more than one of this restaurant's dishes, or none of them exactly" in body()["system"].asString)
    }

    @Test fun `a restaurant's own full figures are used as published`() {
        val page = "https://casaluna.example/nutrition"
        says(web(carbs = "47", calories = "530", sources = listOf(source(page, gave = "Its own figures"))), fetched = listOf(page))
        val found = look() as Looked.Web
        assertEquals(Macros(530, 47, 31, 30), found.food.macros)
        assertEquals("Its own figures", found.sources.single().gave)
    }

    @Test fun `a restaurant that publishes nothing gets an estimate from similar dishes`() {
        val similar = "https://tacofacts.example/baja"
        says(web(sources = listOf(source(similar, "Baja fish taco", "Carbs of a similar taco"))), fetched = listOf("https://casaluna.example/menu", similar))
        val found = look() as Looked.Web
        assertEquals(Macros(640, 58, 31, 30) to true, found.food.macros to found.food.estimated)
        assertEquals(listOf(similar), found.sources.map { it.address })
    }

    @Test fun `a listed food he has saved is that food, by its own name`() {
        val deluxe = Ingredient("Spicy deluxe", "100 g", 100.0, Macros(240, 24, 14, 11), known = KnownFood("food-id", "variant-id", earlier = true), brand = "Casa Luna")
        says(there("1", "230", dish = "Deluxe", guessed = true))
        val found = found(listOf(Listed(deluxe, null)) + LISTED) as Looked.Saved
        assertEquals(deluxe.scaled(230.0).copy(unsure = true), found.food)
        val sent = sent().getAsJsonArray("listed").map { it.asJsonObject }
        assertEquals(listOf("saved", "USDA", "FatSecret"), sent.map { it["database"].asString })
        assertEquals("no figure and no id", setOf("number", "database", "name", "brand", "serving"), sent[0].keySet())
        says(there("1", "100"))
        assertEquals(deluxe, (found(listOf(Listed(deluxe, null))) as Looked.One).food)
    }

    @Test fun `Claude is told to go by the restaurant's own pages before similar dishes`() {
        says(web())
        look()
        val told = body(0)["system"].asString
        val steps = listOf("such as an extra patty, no bun or a second item", "When the serving is one they have saved, and is only a weight or a volume", "own figures first: its menu", "a PDF menu or nutrition page it links to", "exactly as published", "Add nothing to it that they did not name", "take it off or add it to all four figures", "in two sizes", "publishes calories and not the rest", "Calories from alcohol are not carbs, protein or fat", "the three add up to less than its calories", "Only when it publishes no calories for the dish", "comparable dishes")
        assertEquals(steps.map { true }, steps.map { it in told })
        assertEquals(steps, steps.sortedBy(told::indexOf))
    }

    // The cold check (#471)

    private val menu = "https://casaluna.example/menu"
    private val other = "https://casaluna.example/lunch"

    @Test fun `an estimate is checked by a second look that is told the pages and nothing of the first`() {
        first += saying(web(calories = "641", carbs = "57", dish = "Baja Shrimp Tacos"), fetched = listOf(menu))
        says(web(calories = "620", carbs = "62", dish = "Shrimp Tacos"), fetched = listOf(other))
        val found = look() as Looked.Web
        assertEquals("the first stands", Triple(641, 57, "Baja Shrimp Tacos"), found.food.run { Triple(macros.calories, macros.carbs, name) })
        assertFalse(found.food.unsure)
        assertEquals(2, asked.size)
        assertEquals(JsonParser.parseString("""{"typed":"Casa Luna fish tacos","name":"fish tacos","brand":"Casa Luna","listed":[],"pages":["$menu"]}"""), sent())
        for (told in listOf("641", "57", "Baja", "earlier answer")) assertFalse(told, told in asked[1].body)
        assertEquals(body(0)["tools"] to body(0)["output_config"], body(1)["tools"] to body(1)["output_config"])
        assertTrue(body(1)["system"].asString.startsWith(body(0)["system"].asString))
    }

    @Test fun `when the two differ a third look decides, and its food is unsure`() {
        for ((calories, carbs) in listOf("640" to "80", "900" to "58")) {
            asked.clear()
            first += listOf(saying(web(), fetched = listOf(menu)), saying(web(calories = calories, carbs = carbs), fetched = listOf(other)))
            says(web(calories = "700", carbs = "71", sources = listOf(source(menu), source(other), source("https://typed.example"))))
            val found = look() as Looked.Web
            assertEquals(Triple(700, 71, true), found.food.run { Triple(macros.calories, macros.carbs, unsure) })
            assertEquals("pages read in any of the looks", listOf(menu, other), found.sources.map { it.address })
            assertEquals(3, asked.size)
            assertEquals(listOf(menu, other), sent().getAsJsonArray("pages").map { it.asString })
            assertEquals(listOf(58.0, carbs.toDouble()), sent().getAsJsonArray("answers").map { it.asJsonArray.single().asJsonObject["carbs"].asDouble })
            assertTrue("never with a middle of the two" in body()["system"].asString)
        }
    }

    @Test fun `two answers agree within 5 g or 15 percent of the carbs, and 5 percent of the calories`() {
        fun differ(one: String, two: String): Boolean {
            asked.clear()
            first += saying(one)
            says(two)
            return look().food.unsure.also { assertEquals(if (it) 3 else 2, asked.size) }
        }
        for ((one, near, far) in listOf(Triple("100", "112", "120"), Triple("20", "25", "26"))) {
            assertFalse("$one g and $near g", differ(web(carbs = one), web(carbs = near)))
            assertTrue("$one g and $far g", differ(web(carbs = one), web(carbs = far)))
        }
        assertFalse("600 and 630", differ(web(calories = "600"), web(calories = "630")))
        assertTrue("600 and 640", differ(web(calories = "600"), web(calories = "640")))
    }

    @Test fun `the two are compared for what he has of it`() {
        // 40 g and 52 g in the order, and 10 g and 13 g in a quarter of it.
        first += listOf(saying(web(count = "4", amount = "1", carbs = "40")), saying(web(count = "1", amount = "0.25", carbs = "52")))
        assertEquals(10 to false, look().food.run { macros.carbs to unsure })
    }

    @Test fun `with no answer to check by, the first stands and is unsure`() {
        for (none in listOf(500 to "{}", saying(nothing), saying("no JSON"), saying(web(), stop = "refusal"), saying(there("1")))) {
            asked.clear()
            first += saying(web())
            answer = none
            assertEquals(58 to true, look().food.run { macros.carbs to unsure })
            assertEquals(2, asked.size)
        }
    }

    @Test fun `with no answer to decide by, the first stands and is unsure`() {
        first += listOf(saying(web()), saying(web(carbs = "90")))
        answer = 500 to "{}"
        assertEquals(58 to true, look().food.run { macros.carbs to unsure })
        assertEquals(3, asked.size)
    }

    // Which dish (#471)

    private val baja = dish(dish = "Baja Fish Tacos", about = "Battered cod, slaw")
    private fun grilled(carbs: String = "39", calories: String = "480") = dish(dish = "Grilled Fish Tacos", about = "Mahi, salsa", carbs = carbs, calories = calories)
    private fun Looked.carbs() = (this as Looked.Which).dishes.map { Triple(it.food.name, it.food.macros.carbs, it.food.unsure) }

    @Test fun `of two dishes that fit he says which, each checked by its name`() {
        first += saying(dishes(baja, grilled()), fetched = listOf(menu))
        says(dishes(dish(dish = "baja fish tacos", carbs = "60"), grilled()))
        val which = found() as Looked.Which
        assertEquals(listOf(Triple("Baja Fish Tacos", 58, false), Triple("Grilled Fish Tacos", 39, false)), which.carbs())
        assertEquals(listOf("Battered cod, slaw", "Mahi, salsa") to false, which.dishes.map { it.about } to which.bySize)
        assertTrue(which.dishes.all { it.food.brand == "Casa Luna" && it is Looked.Web && it.sources.single().address == menu })
        assertEquals("one check for both", 2, asked.size)
        assertEquals(listOf("Baja Fish Tacos", "Grilled Fish Tacos"), sent().getAsJsonArray("dishes_to_answer").map { it.asString })
        assertEquals("nothing else of the first", setOf("typed", "name", "brand", "listed", "pages", "dishes_to_answer"), sent().keySet())
    }

    @Test fun `of two dishes only the one the looks differ on is decided and unsure`() {
        first += listOf(saying(dishes(baja, grilled())), saying(dishes(baja, grilled(carbs = "70"))))
        says(dishes(dish(dish = "Baja Fish Tacos", carbs = "10"), grilled(carbs = "66")))
        assertEquals(listOf(Triple("Baja Fish Tacos", 58, false), Triple("Grilled Fish Tacos", 66, true)), found().carbs())
        assertEquals(3, asked.size)
        assertEquals(listOf(listOf(58.0, 39.0), listOf(58.0, 70.0)), sent().getAsJsonArray("answers").map { one -> one.asJsonArray.map { it.asJsonObject["carbs"].asDouble } })
    }

    @Test fun `a check of other dishes leaves all unsure`() {
        for (other in listOf(dishes(baja), dishes(grilled(), baja), dishes(baja, dish(dish = "Shrimp Tacos")))) {
            asked.clear()
            first += saying(dishes(baja, grilled()))
            says(other)
            assertEquals(listOf(Triple("Baja Fish Tacos", 58, true), Triple("Grilled Fish Tacos", 39, true)), found().carbs())
            assertEquals(2, asked.size)
        }
    }

    @Test fun `dishes too close to matter are the best fit, by the menu's name`() {
        says(dishes(baja, grilled(carbs = "53", calories = "600")))
        assertEquals(Triple("Baja Fish Tacos", 58, false), look().food.run { Triple(name, macros.carbs, unsure) })
        // Apart in the calories alone, and in the carbs alone.
        for (apart in listOf(grilled(carbs = "58", calories = "570"), grilled(carbs = "52", calories = "640"))) {
            says(dishes(baja, apart))
            assertEquals(2, (found() as Looked.Which).dishes.size)
        }
    }

    @Test fun `three sizes of one dish are asked for by size`() {
        says(dishes(dish(dish = "Kids tacos", carbs = "20"), dish(dish = "Tacos"), dish(dish = "Large tacos", carbs = "90"), size = true))
        val which = found() as Looked.Which
        assertEquals(listOf("Kids tacos", "Tacos", "Large tacos") to true, which.dishes.map { it.food.name } to which.bySize)
    }

    @Test fun `two he has saved are asked for by their own names, which can be the same`() {
        fun saved(id: String, carbs: Int) = Listed(Ingredient("Fish Tacos", "1 order", 1.0, Macros(600, carbs, 30, 30), known = KnownFood(id, "v $id", earlier = true), unit = "order", brand = "Casa Luna"), null)
        says(dishes(serving("1", "1", "Fish Tacos"), serving("2", "1", "Fish Tacos"), found = "listed"))
        val which = found(listOf(saved("small", 40), saved("large", 70))) as Looked.Which
        assertEquals(listOf("small", "large"), which.dishes.map { (it as Looked.Saved).food.known?.foodId })
        assertEquals(1, asked.size)
    }

    @Test fun `two that a database lists are asked for with its figures and no check`() {
        val small = Listed(LISTED[1].food.copy(name = "Kids Fish Tacos"), "FatSecret")
        says(dishes(serving("2", "1", "Fish Tacos"), serving("3", "0.5", "Kids Fish Tacos"), found = "listed"))
        val which = found(LISTED + small) as Looked.Which
        assertEquals(listOf("FatSecret", "FatSecret"), which.dishes.map { (it as Looked.There).database })
        assertEquals(1, asked.size)
        // Of two databases it is a failed answer: one name stands over them.
        says(dishes(serving("1", "100", "Taco"), serving("2", "1", "Fish Tacos"), found = "listed"))
        assertEquals(MealFailure.CantReachClaude, failure { found() })
    }

    @Test fun `a listed food is not checked`() {
        says(there())
        assertFalse(look().food.unsure)
        assertEquals(1, asked.size)
    }

    @Test fun `half an order has half of its figures, and says so`() {
        says(web(amount = "1.5"))
        val found = look() as Looked.Web
        assertEquals("1.5 tacos" to 29, found.food.portion to found.food.macros.carbs)
    }

    @Test fun `only an https source is kept, and three at most`() {
        val pages = listOf("http://a.example", "javascript:alert(1)", "https://", "not an address", "https://b.example/1", "https://b.example/2", "https://b.example/3", "https://b.example/4")
        says(web(sources = pages.map(::source)), fetched = pages)
        assertEquals(listOf("https://b.example/1", "https://b.example/2", "https://b.example/3"), (look() as Looked.Web).sources.map { it.address })
    }

    @Test fun `a source is a page that was fetched, not one only typed or one that did not open`() {
        val gone = """{"type":"web_fetch_tool_result","tool_use_id":"srvtoolu_3","content":{"type":"web_fetch_tool_result_error","error_code":"url_not_accessible"}}"""
        val found = """{"type":"web_search_tool_result","tool_use_id":"srvtoolu_1","content":[{"type":"web_search_result","url":"https://found.example/taco","title":"Taco"}]}"""
        // A page fetched before a pause counts too.
        first += 200 to """{"content":[$found,$gone,${page("https://casaluna.example/menu/")}],"stop_reason":"pause_turn"}"""
        says(web(sources = listOf("https://typed.example/taco", "https://found.example/taco", "https://casaluna.example/menu", "https://b.example/1").map(::source)), fetched = listOf("https://b.example/1"))
        assertEquals(listOf("https://casaluna.example/menu", "https://b.example/1"), (look() as Looked.Web).sources.map { it.address })
    }

    @Test fun `with no source left the figures still stand`() {
        says(web())
        val found = look() as Looked.Web
        assertEquals(emptyList<Source>() to 58, found.sources to found.food.macros.carbs)
    }

    @Test fun `words that name no food find nothing`() {
        says(nothing)
        assertEquals(MealFailure.NothingFound, failure { look() })
    }

    @Test fun `a look's answer of another shape is a failed one`() {
        for (bad in listOf(there("0"), there("3"), there("null"), there(amount = "0"), there(amount = "-1"), web(amount = "0"), web(count = "0"), web(carbs = "-1"), web(carbs = "null"), web(unit = " "), dishes(), dishes(*Array(4) { dish(dish = "Taco $it") }), dishes(dish(), dish()), "{}", "no JSON")) {
            says(bad)
            assertEquals(bad, MealFailure.CantReachClaude, failure { look() })
        }
        for (stop in listOf("max_tokens", "refusal", "schema_enforcement_failed")) {
            says(web(), stop)
            assertEquals(stop, MealFailure.CantReachClaude, failure { look() })
        }
    }

    private val paused = """[{"type":"thinking","thinking":"","signature":"s"},{"type":"server_tool_use","id":"srvtoolu_1","name":"web_search","input":{"query":"casa luna menu"}}]"""
    private fun pause() = 200 to """{"content":$paused,"stop_reason":"pause_turn","container":{"id":"container_1","expires_at":"2026-03-14T18:00:00Z"}}"""

    @Test fun `a pause is sent back as it is, and the look goes on`() {
        first += listOf(pause(), pause())
        says(web())
        assertEquals(58, look().food.macros.carbs)
        val messages = body(2).getAsJsonArray("messages").map { it.asJsonObject }
        assertEquals(listOf("user", "assistant", "assistant"), messages.map { it["role"].asString })
        assertEquals(JsonParser.parseString(paused), messages[1]["content"])
        assertEquals("container_1", body(2)["container"].asString)
        assertEquals(body(0)["tools"], body(2)["tools"])
    }

    @Test fun `a look that keeps pausing is given up`() {
        repeat(12) { first += pause() }
        assertEquals(MealFailure.CantReachClaude, failure { look() })
        assertEquals(9, asked.size)
    }

    @Test fun `a search that failed on the way is no failed look`() {
        val text = JsonObject().apply { addProperty("type", "text"); addProperty("text", web()) }
        answer = 200 to """{"content":[{"type":"text","text":"I will search."},{"type":"web_search_tool_result","tool_use_id":"srvtoolu_1","content":{"type":"web_search_tool_result_error","error_code":"max_uses_exceeded"}},$text],"stop_reason":"end_turn"}"""
        assertEquals(58, look().food.macros.carbs)
    }

    @Test fun `web search that is off says so, and other refusals are as before`() {
        answer = 400 to """{"type":"error","error":{"type":"invalid_request_error","message":"Web search is not enabled for this organization."}}"""
        assertEquals(MealFailure.NoWebSearch, failure { look() })
        for ((status, why) in listOf(400 to MealFailure.CantReachClaude, 401 to MealFailure.ClaudeRefusedKey, 529 to MealFailure.CantReachClaude)) {
            answer = status to """{"type":"error","error":{"type":"some_error","message":"made up"}}"""
            assertEquals("$status", why, failure { look() })
        }
    }

    @Test fun `a sentence is a past meal and food to estimate`() {
        parts(part("same as lunch yesterday", "past_meal", 1), part("two eggs", "food"), mealtime = "\"dinner\"")
        assertEquals(Sorted(listOf(Said.Eaten("same as lunch yesterday", listOf(PAST[0])), Said.Food("two eggs")), Mealtime.Dinner), sort())
    }

    @Test fun `each food he names is a part, with the name he calls it`() {
        parts(part("a turkey sandwich with mayo", "food", name = "turkey sandwich"), part("an apple", "food", name = " apple "), part("same as lunch yesterday", "past_meal", 1, swaps = listOf(swap(5, "80 g quinoa", name = "quinoa"))))
        val said = sort().parts
        assertEquals(listOf(Said.Food("a turkey sandwich with mayo", "turkey sandwich"), Said.Food("an apple", "apple")), said.take(2))
        assertEquals(Said.Food("80 g quinoa", "quinoa"), (said[2] as Said.Eaten).swaps.single().new)
        // It is asked for the name, of a swap's new food too, and an answer with none is a failed one.
        val schema = JsonParser.parseString(asked.single().body).asJsonObject.getAsJsonObject("output_config").getAsJsonObject("format").toString()
        assertEquals(2, Regex(""""words","name"""").findAll(schema).count())
        parts("""{"words":"$WORDS","kind":"food","numbers":[],"amount":null,"left_out":[],"swaps":[],"amounts":[]}""")
        assertEquals(MealFailure.CantReachClaude, failure { sort() })
    }

    @Test fun `a restaurant's food has its plain name on the menu too, and one with none goes by his name`() {
        val deluxe = "Burger Barn spicy deluxe with grilled peppers"
        parts(part(deluxe, "food", name = "spicy deluxe with grilled peppers", brand = "Burger Barn", item = " spicy deluxe "), part("medium fry", "food", name = "medium fry", brand = "Burger Barn"))
        assertEquals(listOf(Said.Food(deluxe, "spicy deluxe with grilled peppers", "Burger Barn", "spicy deluxe"), Said.Food("medium fry", "medium fry", "Burger Barn", "medium fry")), sort().parts)
    }

    @Test fun `one request, with the key in a header and the model's own settings`() {
        parts(ALL)
        sort()
        val one = asked.single()
        assertEquals("POST /v1/messages", one.what)
        assertEquals(KEY, one.headers["x-api-key"])
        assertEquals("2026-10-21", one.headers["anthropic-version"])
        assertEquals("server-side-fallback-2026-07-01", one.headers["anthropic-beta"])
        val body = JsonParser.parseString(one.body).asJsonObject
        assertEquals("claude-opus-5-6", body["model"].asString)
        assertEquals(8000, body["max_tokens"].asInt)
        assertEquals("default", body["fallbacks"].asString)
        assertEquals("low", body.getAsJsonObject("output_config")["effort"].asString)
        assertEquals("json_schema", body.getAsJsonObject("output_config").getAsJsonObject("format")["type"].asString)
        assertFalse(KEY in one.body)
    }

    @Test fun `it is sent his words, the time, and what and when he ate, and no figure or id`() {
        parts(ALL)
        sort()
        val body = asked.single().body
        for (there in listOf(WORDS, "2026-03-14", "Saturday", "18:05", "Turkey lunch", "Turkey sandwich", "180 g", "the usual sandwich", "2026-03-13", "Friday", "12:40", "lunch")) assertTrue(there, there in body)
        // The figures, their names and SparkyFitness's own ids.
        for (gone in listOf("4111", "4222", "4333", "4444", "4555", "meal-id", "food-id", "variant-id", "calories", "protein", "sodium", "carbs", "glucose", "insulin")) assertFalse(gone, body.contains(gone, ignoreCase = true))
    }

    @Test fun `a number it was not sent is not found`() {
        for (numbers in listOf(intArrayOf(0), intArrayOf(5), intArrayOf(-1), intArrayOf(), intArrayOf(1, 5))) {
            parts(part("same as lunch yesterday", "past_meal", *numbers), part("two eggs", "food"))
            assertEquals(Said.NotFound("same as lunch yesterday"), sort().parts.first())
        }
    }

    /** The mealtimes Claude was last sent. */
    private fun diary() = sent().getAsJsonArray("mealtimes")

    /** Lunch yesterday, logged food by food. */
    private fun lunch(partly: Boolean = false) = listOf("Apple", "Turkey sandwich").mapIndexed { i, name ->
        PastMeal("meal-id-$i", Meal(name, listOf(food(name))), LocalDate.of(2026, 3, 13), "lunch", LocalTime.of(12, 45 - 5 * i), partly)
    }

    @Test fun `a mealtime is all he had then, and a meal in it is that alone`() {
        val lunch = lunch()
        fun meant(vararg numbers: Int): List<PastMeal> {
            parts(part("same as lunch yesterday", "past_meal", *numbers), part("two eggs", "food"))
            return (claude().sort(WORDS, lunch + PAST[1], Recipes(), emptyList(), NOW).parts.first() as Said.Eaten).meals
        }
        assertEquals(lunch, meant(1))
        assertEquals(listOf(lunch[0]), meant(2))
        assertEquals(listOf(lunch[1]), meant(3))
        assertEquals("the next mealtime", listOf(PAST[1]), meant(4))
        assertEquals("each once", lunch, meant(1, 2, 3))
        val first = diary()[0].asJsonObject
        assertFalse(first.has("incomplete"))
        assertEquals(listOf(1, 2, 3), listOf(first["number"].asInt) + first.getAsJsonArray("meals").map { it.asJsonObject["number"].asInt })
    }

    @Test fun `a meal in two parts is a failed answer`() {
        for ((first, second) in listOf(1 to 2, 2 to 1, 2 to 2)) {
            parts(part("same as lunch yesterday", "past_meal", first), part("two eggs", "past_meal", second))
            assertEquals("$first $second", MealFailure.CantReachClaude, failure { claude().sort(WORDS, lunch(), Recipes(), emptyList(), NOW) })
        }
        // The dinner in place of its own rice.
        failed("dinner", part("dinner", "past_meal", 1, swaps = listOf(swap(7, "dinner", "past_meal", 2))))
    }

    @Test fun `a mealtime with something left out is not found, and a meal in it is`() {
        val lunch = lunch(partly = true)
        for (there in listOf(lunch, lunch.take(1))) {
            parts(part("same as lunch yesterday", "past_meal", 1), part("two eggs", "food"))
            assertEquals(Said.NotFound("same as lunch yesterday"), claude().sort(WORDS, there, Recipes(), emptyList(), NOW).parts.first())
            assertTrue("Claude is told", diary()[0].asJsonObject["incomplete"].asBoolean)
            parts(part("same as lunch yesterday", "past_meal", 2), part("two eggs", "food"))
            assertEquals(there.take(1), (claude().sort(WORDS, there, Recipes(), emptyList(), NOW).parts.first() as Said.Eaten).meals)
        }
    }

    @Test fun `an answer of another shape is a failed one`() {
        for (text in listOf("", "Sure!", "[]", """{"parts":null,"mealtime":null}""", """{"parts":[{"words":"two eggs"}],"mealtime":null}""", """{"parts":[$ALL],"mealtime":"brunch"}""")) {
            says(text)
            assertEquals(text, MealFailure.CantReachClaude, failure { sort() })
        }
        for (raw in listOf("", "not json", "{}", """{"content":[],"stop_reason":"end_turn"}""")) {
            answer = 200 to raw
            assertEquals(raw, MealFailure.CantReachClaude, failure { sort() })
        }
    }

    @Test fun `an answer that stopped for any other reason is not used`() {
        for (stop in listOf("refusal", "max_tokens", "schema_enforcement_failed", "pause_turn")) {
            says("""{"parts":[$ALL],"mealtime":null}""", stop)
            assertEquals(stop, MealFailure.CantReachClaude, failure { sort() })
        }
    }

    @Test fun `each refusal gives its reason, and is not asked again`() {
        for ((status, why) in listOf(401 to MealFailure.ClaudeRefusedKey, 403 to MealFailure.ClaudeRefusedKey, 400 to MealFailure.CantReachClaude, 429 to MealFailure.CantReachClaude, 500 to MealFailure.CantReachClaude, 529 to MealFailure.CantReachClaude)) {
            asked.clear()
            answer = status to """{"type":"error","error":{"type":"made_up","message":"no $KEY"}}"""
            assertEquals("$status", why, failure { sort() })
            assertEquals("$status", 1, asked.size)
        }
    }

    @Test fun `a redirect is not followed`() {
        answer = 307 to ""
        location = "http://127.0.0.1:${server.listeningPort}/elsewhere"
        assertEquals(MealFailure.CantReachClaude, failure { sort() })
        assertEquals(1, asked.size)
    }

    @Test fun `no answer in time is one`() {
        slowMs = 600
        assertEquals(MealFailure.CantReachClaude, failure { claude(timeoutMs = 200).sort(WORDS, PAST, Recipes(), emptyList(), NOW) })
        server.stop()
        assertEquals(MealFailure.CantReachClaude, failure { sort() })
    }

    @Test fun `the key is checked against the model's own page, which asks it nothing`() {
        answer = 200 to """{"type":"model","id":"claude-opus-5-6"}"""
        claude().check()
        assertEquals("GET /v1/models/claude-opus-5-6", asked.single().what)
        assertEquals(KEY, asked.single().headers["x-api-key"])
        answer = 401 to "{}"
        assertEquals(MealFailure.ClaudeRefusedKey, failure { claude().check() })
    }

    @Test fun `the key is in no exception`() {
        fun texts(e: Throwable?): String = generateSequence(e) { it.cause }.joinToString { it.toString() + it.suppressed.joinToString() }
        answer = 401 to """{"error":{"message":"bad key $KEY"}}"""
        for (key in listOf(KEY, "$KEY\nX: y")) {
            val e = assertThrows(MealException::class.java) { claude(key).check() }
            assertEquals(MealFailure.ClaudeRefusedKey, e.failure)
            assertFalse(KEY in texts(e))
        }
    }

    @Test fun `nothing eaten still asks`() {
        parts(part("same as lunch yesterday", "past_meal_not_found"), part("two eggs", "food"))
        assertEquals(Sorted(listOf(Said.NotFound("same as lunch yesterday"), Said.Food("two eggs")), null), claude().sort(WORDS, emptyList(), Recipes(), emptyList(), NOW))
    }

    /** What Claude was last sent. */
    private fun sent() = JsonParser.parseString(JsonParser.parseString(asked.last().body).asJsonObject.getAsJsonArray("messages")[0].asJsonObject["content"].asString).asJsonObject

    /** One mealtime (1) of one meal (2), the recipes (3, 4, 5), and the meal's foods (6, 7, 8). */
    private val dinner = PastMeal("meal-id-1", Meal("Fish and rice", listOf("Salmon", "Rice", "Peas").map(::food)), LocalDate.of(2026, 3, 13), "dinner")
    private fun one(typed: String, part: String): Said {
        parts(part)
        return claude().sort(typed, listOf(dinner), RECIPES, SAVED, NOW).parts.single()
    }
    private fun failed(typed: String, part: String) = assertEquals("$typed: $part", MealFailure.CantReachClaude, failure { one(typed, part) })

    @Test fun `it is told the restaurants whose foods are left out, and to name one as it is there`() {
        parts(part("a fry from the barn", "food", name = "fry", brand = "Burger Barn", item = "fry"))
        val said = claude().sort("a fry from the barn", emptyList(), Recipes(), emptyList(), NOW, listOf("Burger Barn", "Casa Luna")).parts.single() as Said.Food
        assertEquals("Burger Barn", said.brand)
        assertEquals(listOf("Burger Barn", "Casa Luna"), sent().getAsJsonArray("saved_brands").map { it.asString })
        val told = JsonParser.parseString(asked.single().body).asJsonObject["system"].asString
        for (rule in listOf("are left out of \"saved_foods\"", "a nickname or a misspelling, write it exactly as it is there", "such as a medium fry, is then new food")) assertTrue(rule, rule in told)
    }

    @Test fun `it is sent his recipes, with no figure and no id`() {
        one("bean soup", part("bean soup", "food"))
        val made = sent().getAsJsonArray("recipes").map { it.asJsonObject }
        assertEquals(listOf(3, 4, 5), made.map { it["number"].asInt })
        assertEquals(listOf("Bean soup", "Corn bread", "Mystery stew"), made.map { it["name"].asString })
        // 02:30 on the 13th by UTC.
        assertEquals(listOf("Thursday 2026-03-12", "Monday 2026-03-09"), made.take(2).map { it["day"].asString })
        assertEquals(listOf(1.0, 6.0), made.take(2).map { it["servings"].asDouble })
        assertEquals("""[{"name":"Beans","amount":"180 g"},{"name":"Leeks","amount":"180 g"}]""", made[0]["foods"].toString())
        assertEquals("of one that is not offered, no more than its name", """{"number":5,"incomplete":true,"name":"Mystery stew"}""", made[2].toString())
        assertEquals(listOf(6, 7, 8), diary()[0].asJsonObject.getAsJsonArray("meals")[0].asJsonObject.getAsJsonArray("foods").map { it.asJsonObject["number"].asInt })
        val body = asked.single().body
        for (gone in listOf("4111", "4222", "4333", "4444", "4555", "meal-id", "food-id", "variant-id", "calories", "protein", "sodium", "carbs")) assertFalse(gone, body.contains(gone, ignoreCase = true))
    }

    @Test fun `a recipe goes by its number, and one it was not sent is not found`() {
        val typed = "1/4 of the bean soup"
        assertEquals(Said.Cooked(typed, RECIPES.whole[0], Much(0.25, Much.Counts.Share)), one(typed, part(typed, "recipe", 3, amount = amount("0.25"))))
        // None of that number, a meal, a food, one that is not offered, and two.
        for (numbers in listOf(intArrayOf(99), intArrayOf(0), intArrayOf(-1), intArrayOf(), intArrayOf(1), intArrayOf(6), intArrayOf(5), intArrayOf(3, 4))) {
            assertEquals("${numbers.toList()}", Said.NotFound(typed), one(typed, part(typed, "recipe", *numbers, amount = amount("0.25"))))
        }
        assertEquals("a recipe is no past meal", Said.NotFound(typed), one(typed, part(typed, "past_meal", 3)))
    }

    @Test fun `it is sent the foods he has saved, by name, brand and serving, with no figure and no id`() {
        one("a spicy deluxe", part("a spicy deluxe", "food"))
        assertEquals("""[{"number":9,"name":"Spicy deluxe","amount":"100 g","brand":"Burger Barn"},{"number":10,"name":"Oat milk","amount":"1 cup"}]""", sent()["saved_foods"].toString())
        val body = asked.single().body
        for (gone in listOf("4111", "4222", "4333", "4444", "4555", "food-id", "variant-id")) assertFalse(gone, gone in body)
    }

    @Test fun `a saved food goes by its number, in the amount given`() {
        val typed = "a spicy deluxe"
        assertEquals(Said.Saved(typed, SAVED[0], Much(230.0, Much.Counts.Measure, "g"), guessed = true), one(typed, part(typed, "saved_food", 9, amount = amount("230", "measure", "g"), guessed = true)))
        assertEquals(Said.Saved(typed, SAVED[1], Much(2.0, Much.Counts.Measure, "cups")), one(typed, part(typed, "saved_food", 10, amount = amount("2", "measure", "cups"))))
        // A food of the diary, a recipe, a meal, none, and two.
        for (numbers in listOf(intArrayOf(8), intArrayOf(3), intArrayOf(1), intArrayOf(11), intArrayOf(), intArrayOf(9, 10))) {
            assertEquals("${numbers.toList()}", Said.NotFound(typed), one(typed, part(typed, "saved_food", *numbers, amount = amount("230", "measure", "g"))))
        }
        assertEquals("one is no recipe", Said.NotFound(typed), one(typed, part(typed, "recipe", 9)))
        val swapped = one("dinner, a spicy deluxe for the salmon", part("dinner", "past_meal", 1, swaps = listOf(swap(6, typed, "saved_food", 9, amount = amount("230", "measure", "g")))))
        assertEquals(Said.Saved(typed, SAVED[0], Much(230.0, Much.Counts.Measure, "g")), (swapped as Said.Eaten).swaps.single().new)
    }

    @Test fun `a saved food's figures go with its amount, and only a measure is one`() {
        fun now(amount: Double, counts: Much.Counts, unit: String = "", guessed: Boolean = false) = Said.Saved("it", SAVED[0], Much(amount, counts, unit), guessed).now
        val some = now(230.0, Much.Counts.Measure, "g", guessed = true)!!
        assertEquals(Triple("230 g", 9711, true), Triple(some.portion, some.macros.carbs, some.unsure))
        assertEquals(SAVED[0].known, some.known)
        assertFalse(now(230.0, Much.Counts.Measure, "g")!!.unsure)
        for (none in listOf(now(0.5, Much.Counts.Share), now(1.0, Much.Counts.Servings), now(1.0, Much.Counts.Measure, "sandwich"), Said.Saved("it", SAVED[0]).now)) assertEquals(null, none)
    }

    @Test fun `a restaurant named once is each food's, and is asked about with it`() {
        parts(part("Burger Barn spicy deluxe", "food", name = "spicy deluxe", brand = "Burger Barn"), part("half a medium fry", "food", name = "medium fry", brand = " Burger Barn "), part("an apple", "food", name = "apple"))
        val foods = sort().parts.map { it as Said.Food }
        assertEquals(listOf("Burger Barn", "Burger Barn", null), foods.map { it.brand })
        assertEquals(listOf("Burger Barn spicy deluxe", "Burger Barn half a medium fry", "an apple"), foods.map { it.ask() })
    }

    @Test fun `foods are left out, swapped and in an amount of their own by number`() {
        val typed = "same as dinner yesterday, half the salmon and no peas. Swap rice for 80 g quinoa"
        val said = one(typed, part(typed, "past_meal", 1, leftOut = listOf(8), swaps = listOf(swap(7, "80 g quinoa")), amounts = listOf("""{"food":6,"amount":${amount("0.5")}}""")))
        assertEquals(Said.Eaten(typed, listOf(dinner), null, setOf(FoodOf(dinner, 2)), listOf(Swap(FoodOf(dinner, 1), Said.Food("80 g quinoa"))), mapOf(FoodOf(dinner, 0) to Much(0.5, Much.Counts.Share))), said)
        fun new(number: Int) = (one(typed, part(typed, "past_meal", 1, swaps = listOf(swap(7, "bean soup", "recipe", number, amount = amount("0.25"))))) as Said.Eaten).swaps.single().new
        assertEquals(Said.Cooked("bean soup", RECIPES.whole[0], Much(0.25, Much.Counts.Share)), new(3))
        assertEquals(Said.NotFound("bean soup"), new(9))
    }

    @Test fun `a food number from another meal is a failed answer`() {
        // The mealtimes 1 and 3, their meals 2 and 4, and the foods 5 and 6.
        for (food in listOf(6, 7, 0, 1, -1)) {
            parts(part("same as lunch yesterday", "past_meal", 1, leftOut = listOf(food)), part("two eggs", "food"))
            assertEquals("$food", MealFailure.CantReachClaude, failure { sort() })
            parts(part("same as lunch yesterday", "past_meal", 1, swaps = listOf(swap(food, "lunch"))), part("two eggs", "food"))
            assertEquals("swapped $food", MealFailure.CantReachClaude, failure { sort() })
            parts(part("same as lunch yesterday", "past_meal", 1, amounts = listOf("""{"food":$food,"amount":${amount("0.5")}}""")), part("two eggs", "food"))
            assertEquals("half of $food", MealFailure.CantReachClaude, failure { sort() })
        }
        // A recipe and new food have none to leave out.
        for (kind in listOf("recipe", "food")) failed("bean soup, no peas", part("bean soup, no peas", kind, 3, leftOut = listOf(8)))
    }

    @Test fun `a food that is changed twice is a failed answer`() {
        val quinoa = swap(7, "quinoa")
        val half = """{"food":7,"amount":${amount("0.5")}}"""
        for (twice in listOf(
            part("dinner", "past_meal", 1, leftOut = listOf(7), swaps = listOf(quinoa)), part("dinner", "past_meal", 1, leftOut = listOf(7), amounts = listOf(half)), part("dinner", "past_meal", 1, swaps = listOf(quinoa), amounts = listOf(half)),
            part("dinner", "past_meal", 1, swaps = listOf(quinoa, quinoa)), part("dinner", "past_meal", 1, amounts = listOf(half, half)),
        )) failed("dinner", twice)
    }

    @Test fun `an amount is a number above 0, and a share is no more than the whole`() {
        fun much(amount: String) = (one("bean soup", part("bean soup", "recipe", 3, amount = amount)) as Said.Cooked).much
        assertEquals(Much(1.0, Much.Counts.Share), much(amount("1")))
        assertEquals(Much(1.5, Much.Counts.Servings), much(amount("1.5", "servings")))
        assertEquals(Much(150.0, Much.Counts.Measure, "g"), much(amount("150", "measure", "g")))
        for (bad in listOf(amount("1.01"), amount("0"), amount("-0.5"), amount("0", "servings"), amount("-2", "measure", "g"), amount("1e999", "servings"), amount("\"some\""), amount("0.5", "carbs"))) {
            failed("bean soup", part("bean soup", "recipe", 3, amount = bad))
            failed("dinner", part("dinner", "past_meal", 1, amounts = listOf("""{"food":7,"amount":$bad}""")))
        }
    }

    @Test fun `the answer has no place for a figure`() {
        parts(ALL)
        sort()
        val names = Regex("\"([a-z_]+)\":").findAll(JsonParser.parseString(asked.single().body).asJsonObject.getAsJsonObject("output_config").toString()).map { it.groupValues[1] }.toSet()
        val schema = setOf("effort", "format", "type", "schema", "additionalProperties", "required", "properties", "items", "enum", "anyOf")
        assertEquals(setOf("parts", "words", "name", "brand", "item", "guessed", "kind", "numbers", "number", "unit", "amount", "amounts", "left_out", "swaps", "food", "mealtime"), names - schema)
    }

    private companion object {
        val LISTED = listOf(
            Listed(Ingredient("Taco, fish", "100 g", 100.0, Macros(4111, 4222, 4333, 4444)), "USDA"),
            Listed(Ingredient("Fish Tacos", "1 plate", 1.0, Macros(600, 50, 30, 28), others = mapOf("sodium" to 4555.0), unit = "plate", brand = "Casa Luna", whole = 1.0), "FatSecret"),
        )
        const val KEY = "made-up-claude-key"
        const val WORDS = "same as lunch yesterday and two eggs"
        /** An answer with nothing wrong in it. */
        const val ALL = """{"words":"$WORDS","name":"","brand":"","item":"","kind":"food","numbers":[],"amount":null,"guessed":false,"left_out":[],"swaps":[],"amounts":[]}"""
        val NOW: ZonedDateTime = ZonedDateTime.parse("2026-03-14T18:05-07:00")
        fun food(name: String) = Ingredient(name, "180 g", 180.0, Macros(4111, 4222, 4333, 4444), others = mapOf("sodium" to 4555.0), known = KnownFood("food-id", "variant-id"))
        val RECIPES = Recipes(
            listOf(Recipe("Bean soup", listOf(food("Beans"), food("Leeks")), 1.0, Instant.parse("2026-03-13T02:30:00Z")), Recipe("Corn bread", listOf(food("Corn")), 6.0, Instant.parse("2026-03-09T20:00:00Z"))),
            incomplete = listOf("Mystery stew"),
        )
        val SAVED = listOf(food("Spicy deluxe").copy(portion = "100 g", amount = 100.0, brand = "Burger Barn"), food("Oat milk").copy(portion = "1 cup", amount = 1.0, unit = "cup"))
        val PAST = listOf(
            PastMeal("meal-id-1", Meal("Turkey lunch", listOf(food("Turkey sandwich")), words = "the usual sandwich"), LocalDate.of(2026, 3, 13), "lunch", LocalTime.of(12, 40)),
            PastMeal("meal-id-2", Meal("Oats", listOf(food("Oats"))), LocalDate.of(2026, 3, 12), "breakfast"),
        )
    }
}
