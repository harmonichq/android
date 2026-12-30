package com.harmonichq.meals

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import org.hamcrest.CoreMatchers.equalTo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ErrorCollector
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** Claude's Messages API, faked. The key and every food and figure are made up. */
class ClaudeTest {
    private class Asked(val what: String, val headers: Map<String, String>, val body: String)

    private val asked = mutableListOf<Asked>()
    private var answer: Pair<Int, String> = 200 to "{}"
    private var slowMs = 0L
    private var location: String? = null

    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            val body = HashMap<String, String>()
            if (session.method == Method.POST) session.parseBody(body)
            asked += Asked("${session.method} ${session.uri}", session.headers, body["postData"].orEmpty())
            Thread.sleep(slowMs)
            val (status, text) = answer
            val code = object : Response.IStatus { override fun getDescription() = "$status made-up"; override fun getRequestStatus() = status }
            return newFixedLengthResponse(code, "application/json", text).also { r -> location?.let { r.addHeader("Location", it) } }
        }
    }

    @Before fun start() = server.start()
    @After fun stop() = server.stop()

    private fun claude(key: String = KEY, timeoutMs: Int = 5_000) = Claude(key, "http://127.0.0.1:${server.listeningPort}", timeoutMs)
    private fun failure(call: () -> Unit) = assertThrows(MealException::class.java) { call() }.failure
    private fun sort(words: String = WORDS) = claude().sort(words, PAST, Recipes(), NOW)

    /** Claude's answer: its thinking, then [text]. */
    private fun says(text: String, stop: String = "end_turn") {
        val said = JsonObject().apply { addProperty("type", "text"); addProperty("text", text) }
        answer = 200 to """{"type":"message","role":"assistant","model":"claude-opus-5-6","content":[{"type":"thinking","thinking":"","signature":"s"},$said],"stop_reason":"$stop"}"""
    }

    private fun part(words: String, kind: String, vararg numbers: Int, other: Boolean = false, amount: String = "null", leftOut: List<Int> = emptyList(), swaps: List<String> = emptyList()) =
        """{"words":"$words","kind":"$kind","numbers":${numbers.toList()},"amount":$amount,"other_amount":$other,"left_out":$leftOut,"swaps":$swaps}"""
    private fun much(words: String, counts: String = "share") = """{"words":"$words","counts":"$counts"}"""
    private fun swap(food: Int, words: String, kind: String = "food", vararg numbers: Int, amount: String = "null") =
        """{"food":$food,"words":"$words","kind":"$kind","numbers":${numbers.toList()},"amount":$amount,"other_amount":false}"""
    private fun parts(vararg parts: String, mealtime: String = "null") = says("""{"parts":[${parts.joinToString(",")}],"mealtime":$mealtime}""")

    @Test fun `a sentence is a past meal and food to estimate`() {
        parts(part("same as lunch yesterday", "past_meal", 1), part("two eggs", "food"), mealtime = "\"dinner\"")
        assertEquals(Sorted(listOf(Said.Eaten("same as lunch yesterday", listOf(PAST[0]), otherAmount = false), Said.Food("two eggs")), Mealtime.Dinner), sort())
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

    @Test fun `a past meal it cannot find, and one in another amount, say so`() {
        parts(part("same as lunch yesterday", "past_meal_not_found"), part("two eggs", "past_meal", 4, other = true))
        assertEquals(listOf(Said.NotFound("same as lunch yesterday"), Said.Eaten("two eggs", listOf(PAST[1]), otherAmount = true)), sort().parts)
    }

    @Test fun `his words are his whatever the spaces and capitals`() {
        parts(part("Two eggs", "food"))
        assertEquals("Two eggs", (sort("two\n  eggs").parts.single() as Said.Food).words)
    }

    @Test fun `parts that are not in his words are a failed answer`() {
        for (answer in listOf(arrayOf(part("three eggs", "food")), arrayOf(ALL, part("a banana", "food")), arrayOf(ALL, part("  ", "food")), arrayOf(), arrayOf(part(WORDS, "guess")), arrayOf(part(WORDS, "other")))) {
            parts(*answer)
            assertEquals(MealFailure.CantReachClaude, failure { sort() })
        }
    }

    @Test fun `only joining words and commas stand between parts`() {
        val eggs = part("two eggs", "food")
        for (typed in listOf("two eggs", " Two eggs, ", "two eggs, and then toast", "two eggs on toast", "two eggs + toast")) {
            parts(*listOfNotNull(eggs, part("toast", "food").takeIf { "toast" in typed }).toTypedArray())
            assertEquals(typed, "two eggs", sort(typed).parts.first().words)
        }
        for (typed in listOf("two eggs, soup", "twenty-two eggs", "1.2 two eggs", "no two eggs", "dinner was two eggs", "two eggs の", "two eggs and 🍌", "two eggs = lunch")) {
            parts(eggs)
            assertEquals(typed, MealFailure.CantReachClaude, failure { sort(typed) })
        }
        parts(eggs, eggs)
        assertEquals("words he typed twice are two parts", 2, sort("two eggs, two eggs").parts.size)
        parts(part("mom's eggs", "food"))
        assertEquals("the apostrophe a phone types", 1, sort("Mom’s eggs").parts.size)
        parts(part("dinner was", "other"), eggs)
        assertEquals(listOf(Said.Other("dinner was"), Said.Food("two eggs")), sort("dinner was two eggs").parts)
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
            return (claude().sort(WORDS, lunch + PAST[1], Recipes(), NOW).parts.first() as Said.Eaten).meals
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
            assertEquals("$first $second", MealFailure.CantReachClaude, failure { claude().sort(WORDS, lunch(), Recipes(), NOW) })
        }
    }

    @Test fun `a mealtime with something left out is not found, and a meal in it is`() {
        val lunch = lunch(partly = true)
        for (there in listOf(lunch, lunch.take(1))) {
            parts(part("same as lunch yesterday", "past_meal", 1), part("two eggs", "food"))
            assertEquals(Said.NotFound("same as lunch yesterday"), claude().sort(WORDS, there, Recipes(), NOW).parts.first())
            assertTrue("Claude is told", diary()[0].asJsonObject["incomplete"].asBoolean)
            parts(part("same as lunch yesterday", "past_meal", 2), part("two eggs", "food"))
            assertEquals(there.take(1), (claude().sort(WORDS, there, Recipes(), NOW).parts.first() as Said.Eaten).meals)
        }
    }

    @Test fun `parts that repeat, overlap or are out of order are a failed answer`() {
        val lunch = part("same as lunch yesterday", "past_meal", 1)
        for (answer in listOf(arrayOf(lunch, lunch, part("two eggs", "food")), arrayOf(lunch, part(WORDS, "food")), arrayOf(part("two eggs", "food"), lunch))) {
            parts(*answer)
            assertEquals(MealFailure.CantReachClaude, failure { sort() })
        }
    }

    @Test fun `food words that a part leaves out are a failed answer`() {
        for (answer in listOf(part("two eggs", "food"), part("same as lunch yesterday", "past_meal", 1), part("eggs", "food"))) {
            parts(answer)
            assertEquals(answer, MealFailure.CantReachClaude, failure { sort() })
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
        assertEquals(MealFailure.CantReachClaude, failure { claude(timeoutMs = 200).sort(WORDS, PAST, Recipes(), NOW) })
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
        assertEquals(Sorted(listOf(Said.NotFound("same as lunch yesterday"), Said.Food("two eggs")), null), claude().sort(WORDS, emptyList(), Recipes(), NOW))
    }

    /** What Claude was last sent. */
    private fun sent() = JsonParser.parseString(JsonParser.parseString(asked.last().body).asJsonObject.getAsJsonArray("messages")[0].asJsonObject["content"].asString).asJsonObject

    /** One mealtime (1) of one meal (2), the recipes (3, 4, 5), and the meal's foods (6, 7, 8). */
    private val dinner = PastMeal("meal-id-1", Meal("Fish and rice", listOf("Salmon", "Rice", "Peas").map(::food)), LocalDate.of(2026, 3, 13), "dinner")
    private fun one(typed: String, part: String): Said {
        parts(part)
        return claude().sort(typed, listOf(dinner), RECIPES, NOW).parts.single()
    }
    private fun failed(typed: String, part: String) = assertEquals("$typed: $part", MealFailure.CantReachClaude, failure { one(typed, part) })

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
        assertEquals(Said.Cooked(typed, RECIPES.whole[0], false, Much("1/4", Much.Counts.Share)), one(typed, part(typed, "recipe", 3, amount = much("1/4"))))
        // None of that number, a meal, a food, one that is not offered, and two.
        for (numbers in listOf(intArrayOf(99), intArrayOf(0), intArrayOf(-1), intArrayOf(), intArrayOf(1), intArrayOf(6), intArrayOf(5), intArrayOf(3, 4))) {
            assertEquals("${numbers.toList()}", Said.NotFound(typed), one(typed, part(typed, "recipe", *numbers, amount = much("1/4"))))
        }
        assertEquals("a recipe is no past meal", Said.NotFound(typed), one(typed, part(typed, "past_meal", 3)))
    }

    @Test fun `an amount that is not in his words is a failed answer`() {
        val typed = "1/4 of the bean soup"
        for (amount in listOf("1/8", "a quarter", "", " ", "1/4 serving")) failed(typed, part(typed, "recipe", 3, amount = much(amount)))
        failed(typed, part(typed, "recipe", 3, amount = much("1/4", "grams")))
        // It is in his words, but in another part's.
        parts(part("two eggs", "food"), part("the bean soup", "recipe", 3, amount = much("two")))
        assertEquals(MealFailure.CantReachClaude, failure { claude().sort("two eggs and the bean soup", listOf(dinner), RECIPES, NOW) })
    }

    @Test fun `an amount that cuts a longer one of his is a failed answer`() {
        for ((said, cut) in listOf(
            "1 1/2" to "1/2", "1 1/2" to "1", "1/2" to "1", "1/2" to "2", "1 / 2" to "1", "1 / 2" to "2", "11/2" to "1/2", "two thirds" to "third", "two-thirds" to "thirds", "two thirds" to "two", "one and a half" to "a half", "one and a half" to "one",
            "2.5" to "5", "2.5" to "2", "25%" to "25", "25 percent" to "25", "1½" to "½", "1½" to "1", "1 1/2" to "1 1", "twenty five" to "five", "all but a quarter" to "a quarter", "half a dozen" to "half",
        )) {
            val typed = "$said of the bean soup"
            failed(typed, part(typed, "recipe", 3, amount = much(cut)))
            assertEquals(typed, said, (one(typed, part(typed, "recipe", 3, amount = much(said))) as Said.Cooked).much!!.words)
        }
        for (typed in listOf("1/4 more of the bean soup", "1/4 less of the bean soup", "1/4 and 1/8 of the bean soup")) failed(typed, part(typed, "recipe", 3, amount = much("1/4")))
    }

    @Test fun `foods are left out and swapped by number`() {
        val typed = "same as dinner yesterday, no peas. Swap rice for 80 g quinoa"
        val said = one(typed, part(typed, "past_meal", 1, leftOut = listOf(8), swaps = listOf(swap(7, "80 g quinoa")))) as Said.Eaten
        assertEquals(setOf(FoodOf(dinner, 2)) to listOf(Swap(FoodOf(dinner, 1), Said.Food("80 g quinoa"))), said.leftOut to said.swaps)
        val recipe = "same as dinner yesterday, 1/4 of the bean soup for the rice"
        assertEquals(Said.Cooked("1/4 of the bean soup", RECIPES.whole[0], false, Much("1/4", Much.Counts.Share)), (one(recipe, part(recipe, "past_meal", 1, swaps = listOf(swap(7, "1/4 of the bean soup", "recipe", 3, amount = much("1/4"))))) as Said.Eaten).swaps.single().new)
        assertEquals(Said.NotFound("1/4 of the bean soup"), (one(recipe, part(recipe, "past_meal", 1, swaps = listOf(swap(7, "1/4 of the bean soup", "recipe", 9)))) as Said.Eaten).swaps.single().new)
    }

    @Test fun `a food number from another meal is a failed answer`() {
        // The mealtimes 1 and 3, their meals 2 and 4, and the foods 5 and 6.
        for (food in listOf(6, 7, 0, 1, -1)) {
            parts(part("same as lunch yesterday", "past_meal", 1, leftOut = listOf(food)), part("two eggs", "food"))
            assertEquals("$food", MealFailure.CantReachClaude, failure { sort() })
            parts(part("same as lunch yesterday", "past_meal", 1, swaps = listOf(swap(food, "lunch"))), part("two eggs", "food"))
            assertEquals("swapped $food", MealFailure.CantReachClaude, failure { sort() })
        }
        // A recipe and new food have none to leave out.
        for (kind in listOf("recipe", "food")) failed("bean soup, no peas", part("bean soup, no peas", kind, 3, leftOut = listOf(8)))
    }

    @Test fun `a food both left out and swapped is a failed answer`() {
        val typed = "same as dinner yesterday, no rice, quinoa"
        failed(typed, part(typed, "past_meal", 1, leftOut = listOf(7), swaps = listOf(swap(7, "quinoa"))))
    }

    @Test fun `a meal with every food left out and nothing in its place is a failed answer`() {
        val typed = "same as dinner yesterday, quinoa"
        failed(typed, part(typed, "past_meal", 1, leftOut = listOf(6, 7, 8)))
        assertEquals(1, (one(typed, part(typed, "past_meal", 1, leftOut = listOf(7, 8), swaps = listOf(swap(6, "quinoa")))) as Said.Eaten).swaps.size)
    }

    @Test fun `a new food that is not in the part's words, or is there once for two swaps, is a failed answer`() {
        val typed = "same as dinner yesterday but 80 g quinoa for the rice"
        for (new in listOf("barley", "", "quinoa", "80 g quin", "g quinoa")) failed(typed, part(typed, "past_meal", 1, swaps = listOf(swap(7, new))))
        failed(typed, part(typed, "past_meal", 1, swaps = listOf(swap(7, "80 g quinoa"), swap(8, "80 g quinoa"))))
        failed(typed, part(typed, "past_meal", 1, swaps = listOf(swap(7, "80 g quinoa", "other"))))
        parts(part("same as lunch yesterday", "past_meal", 1, swaps = listOf(swap(5, "two eggs"))), part("two eggs", "food"))
        assertEquals("it is another part's", MealFailure.CantReachClaude, failure { sort() })
        // The meal it is swapped into, over again.
        failed(typed, part(typed, "past_meal", 1, swaps = listOf(swap(7, "80 g quinoa", "past_meal", 2))))
    }

    /** The meals of his diary, which [sorts] sends. */
    private var diary = listOf(dinner)
    private fun sorts(typed: String, vararg parts: String): List<Said> {
        parts(*parts)
        return claude().sort(typed, diary, RECIPES, NOW).parts
    }
    /** Each case of a table is checked, also after one that does not hold. */
    @get:Rule val cases = ErrorCollector()
    private fun fails(typed: String, vararg parts: String) = cases.checkThat("$typed: ${parts.toList()}", runCatching { sorts(typed, *parts) }.fold({ null }, { (it as MealException).failure }), equalTo(MealFailure.CantReachClaude))
    /** What Claude made of [typed] stands: [parts], one said of each. */
    private fun passes(typed: String, vararg parts: String) = cases.checkThat("$typed: ${parts.toList()}", runCatching { sorts(typed, *parts).size }.getOrNull(), equalTo(parts.size))

    @Test fun `a part that starts or ends inside an amount is a failed answer`() {
        for ((before, after, amount) in listOf(
            Triple("1", "1/2 servings of the bean soup", "1/2 servings"), Triple("two", "thirds of the bean soup", "thirds"), Triple("2", "5% of the bean soup", "5%"), Triple("1.", "5 servings of the bean soup", "5 servings"),
            Triple("1", "/ 2 of the bean soup", "2"), Triple("one and", "a half servings of the bean soup", "a half servings"), Triple("half", "a serving of the bean soup", "a serving"), Triple("3 x", "1/4 serving of the bean soup", "1/4 serving"),
            Triple("3x", "1/4 serving of the bean soup", "1/4 serving"), Triple("3 times", "1/4 serving of the bean soup", "1/4 serving"), Triple("1/2 or", "1/4 of the bean soup", "1/4"), Triple("all but", "a quarter of the bean soup", "a quarter"), Triple("all except", "a quarter of the bean soup", "a quarter"),
            Triple("all except for", "a quarter of the bean soup", "a quarter"), Triple("everything but", "a quarter of the bean soup", "a quarter"), Triple("twice", "1/4 of the bean soup", "1/4"),
        )) {
            val typed = "$before $after".replace("2 5%", "25%").replace("1. 5", "1.5")
            fails(typed, part(before, "other"), part(after, "recipe", 3, amount = much(amount, if ("serving" in amount) "servings" else "share")))
        }
        // With the amount in no part's "amount" it would be all of it.
        fails("half of dinner yesterday", part("half", "other"), part("of dinner yesterday", "past_meal", 1))
        fails("half dinner yesterday", part("half", "other"), part("dinner yesterday", "past_meal", 1))
        fails("two eggs", part("two", "other"), part("eggs", "food"))
        // The same words stand whole earlier: it is the place of the part that counts.
        fails("1/2 bagel, 1 1/2 servings of the bean soup", part("1/2 bagel", "food"), part("1", "other"), part("1/2 servings of the bean soup", "recipe", 3, amount = much("1/2 servings", "servings")))
        fails("the bean soup, 1/4 more bread", part("the bean soup, 1/4", "recipe", 3, amount = much("1/4")), part("more bread", "food"))
        fails("the bean soup, 1/4 serving x3", part("the bean soup, 1/4 serving", "recipe", 3, amount = much("1/4 serving", "servings")), part("x3", "other"))
    }

    @Test fun `a part after another's amount is its own`() {
        val soup = "1/4 of the bean soup"
        val some = part(soup, "recipe", 3, amount = much("1/4"))
        for ((before, joined) in listOf("two eggs" to ", ", "12g mayo" to " and ", "eggs x2" to ", ", "150 g rice" to " with ", "zucchini 150g" to " and ", "a coffee, 2" to ", ", "same as the 13th" to " and ", "zucchini 150g" to " ")) {
            passes(before + joined + soup, part(before, "food"), some)
        }
        for (before in listOf("dinner at 7", "dinner at 7pm", "dinner at 7:30", "not the pasta but")) passes("$before $soup", part(before, "other"), some)
        passes("eggs, 3x bacon", part("eggs", "food"), part("3x bacon", "food"))
        passes("1/2 bagel, 1/2 of the bean soup", part("1/2 bagel", "food"), part("1/2 of the bean soup", "recipe", 3, amount = much("1/2")))
    }

    /** Dinner yesterday with [new] for the rice. */
    private fun swapped(typed: String, new: String) = part(typed, "past_meal", 1, swaps = listOf(swap(7, new)))

    @Test fun `a new food that cuts its amount is a failed answer`() {
        val soup = "a quarter of the bean soup"
        for (but in listOf("all but", "all except", "all except for", "everything but")) {
            val typed = "dinner yesterday, swap rice for $but $soup"
            fails(typed, part(typed, "past_meal", 1, swaps = listOf(swap(7, soup, "recipe", 3, amount = much("a quarter")))))
        }
        for ((new, cut) in listOf(
            "zucchini, 150g" to "zucchini", "zucchini: 150 g" to "zucchini", "zucchini , 150g" to "zucchini", "zucchini (150g)" to "zucchini", "zucchini, about 150 g" to "zucchini", "zucchini ~150g" to "zucchini", "zucchini x2" to "zucchini", "zucchini x 2" to "zucchini",
            "1 1/2 cups of cooked rice" to "rice", "1 1/2 cups of cooked rice" to "cooked rice", "80 g of cooked brown rice" to "rice", "1 1/2 cups quinoa" to "1/2 cups quinoa", "one and a half cups quinoa" to "a half cups quinoa",
            "100 to 150 g quinoa" to "150 g quinoa", "2 x 80 g quinoa" to "80 g quinoa",
        )) {
            val typed = "same as dinner yesterday, swap peas for $new"
            fails(typed, swapped(typed, cut))
            passes(typed, swapped(typed, new))
        }
    }

    @Test fun `an amount that is another food's cuts no new food`() {
        for ((typed, new) in listOf(
            "same as dinner yesterday, swap rice for zucchini 150g and quinoa" to "quinoa", "same as dinner yesterday, swap rice for zucchini 150g plus quinoa" to "quinoa", "same as dinner yesterday, swap rice for 2 eggs and 80 g quinoa" to "80 g quinoa",
            "same as dinner yesterday, swap rice for zucchini 150g and 1/2 cup quinoa" to "1/2 cup quinoa", "same as dinner yesterday, 80 g peas, quinoa for rice" to "quinoa", "dinner yesterday, swap the 100 g rice for quinoa" to "quinoa",
            "dinner yesterday, change 100 g rice to quinoa" to "quinoa", "same as dinner on the 13th but quinoa for rice" to "quinoa", "dinner yesterday, 100 g rice → quinoa" to "quinoa", "dinner yesterday with all the trimmings but quinoa for rice" to "quinoa", "dinner yesterday, swap rice for quinoa, half the peas" to "quinoa",
        )) passes(typed, swapped(typed, new))
        // The 80 g stand with the chicken, which is a new food too.
        val typed = "dinner yesterday, swap rice for quinoa, 80 g chicken for salmon"
        passes(typed, part(typed, "past_meal", 1, swaps = listOf(swap(7, "quinoa"), swap(6, "80 g chicken"))))
    }

    @Test fun `an amount without its unit is a failed answer`() {
        for ((amount, counts) in listOf("1/2" to "share", "1/2" to "servings", "half" to "share")) for (unit in listOf("cup", "cups", "a cup", "of a cup", "big bowl", "slice", "tbsp", "oz", "g", "pound")) {
            fails("$amount $unit of the bean soup", part("$amount $unit of the bean soup", "recipe", 3, amount = much(amount, counts)))
        }
        // A quarter of a serving is none of the whole.
        for (unit in listOf("serving", "of a serving", "portion")) fails("1/4 $unit of the corn bread", part("1/4 $unit of the corn bread", "recipe", 4, amount = much("1/4")))
        for ((typed, amount) in listOf("1/4 serving of the corn bread" to much("1/4", "servings"), "half the corn bread" to much("half"), "1/2 of the whole corn bread" to much("1/2"), "half a batch of the corn bread" to much("half"))) {
            passes(typed, part(typed, "recipe", 4, amount = amount))
        }
        for ((typed, amount) in listOf("3 x 1/4 serving of the corn bread" to "1/4 serving", "1/4 serving x 3 of the corn bread" to "1/4 serving", "3 times 1/4 serving of the corn bread" to "1/4 serving", "all except for a quarter of the corn bread" to "a quarter")) {
            fails(typed, part(typed, "recipe", 4, amount = much(amount, if ("serving" in amount) "servings" else "share")))
        }
    }

    @Test fun `some of a meal of which no food is left is not found`() {
        val typed = "half of yesterday's dinner, but quinoa instead"
        fun all(amount: String, other: Boolean) = part(typed, "past_meal", 1, other = other, amount = amount, leftOut = listOf(6, 8), swaps = listOf(swap(7, "quinoa")))
        assertEquals(listOf(Said.NotFound(typed)), sorts(typed, all(much("half"), false)))
        assertEquals(listOf(Said.NotFound(typed)), sorts(typed, all("null", true)))
        assertEquals("with no change of the amount it is the new food", 1, (sorts(typed, all("null", false)).single() as Said.Eaten).swaps.size)
    }

    @Test fun `an amount in a part that names nothing is a failed answer`() {
        for ((meal, amount) in listOf(
            "same as dinner yesterday, " to "half", "yesterday's dinner, " to "200g", "yesterday's dinner, " to "200 g", "same as dinner yesterday, " to "2x", "same as dinner yesterday, " to "x2", "same as dinner yesterday, " to "twice",
            "same as dinner yesterday, " to "just half of it", "same as dinner yesterday, " to "about 1 1/2 servings", "same as dinner yesterday, " to "a cup", "same as dinner yesterday, " to "all but a quarter", "same as dinner yesterday, " to "1/12", "dinner yesterday, " to "half.",
        )) fails(meal + amount, part(meal.dropLast(2), "past_meal", 1), part(amount, "other"))
        fails("eggs, 3", part("eggs", "food"), part("3", "other"))
        fails("half, same as dinner yesterday", part("half", "other"), part("same as dinner yesterday", "past_meal", 1))
        for (day in listOf("2pm", "at 2", "7:30", "the 13th", "13th", "Dec 28", "12/28", "12/28/2026", "2026-12-28", "2 days ago", "dinner today")) passes("$day, two eggs", part(day, "other"), part("two eggs", "food"))
    }

    @Test fun `an amount after but is all of it, unless it is all but that`() {
        for ((typed, amount) in listOf(
            "same dinner as yesterday but half" to "half", "same dinner as yesterday, but 1/2" to "1/2", "same dinner as yesterday but half of it" to "half", "same dinner as yesterday but a quarter" to "a quarter",
        )) passes(typed, part(typed, "past_meal", 1, amount = much(amount)))
        for (typed in listOf("all of the bean soup but a quarter", "the whole pot of the bean soup but a quarter", "all but a quarter of the bean soup", "all of the good old bean soup I made but a quarter", "the bean soup except a quarter", "the bean soup minus a quarter")) {
            fails(typed, part(typed, "recipe", 3, amount = much("a quarter")))
        }
        val typed = "dinner yesterday, swap rice for all of the good old bean soup but a quarter of the corn bread"
        fails(typed, part(typed, "past_meal", 1, swaps = listOf(swap(7, "a quarter of the corn bread", "recipe", 4, amount = much("a quarter")))))
        val eggs = "yesterday's dinner except 2 eggs instead of rice"
        passes(eggs, swapped(eggs, "2 eggs"))
        fails("all but a quarter of the bean soup", part("all", "other"), part("but", "other"), part("a quarter of the bean soup", "recipe", 3, amount = much("a quarter")))
        // What was all of an earlier part is none of this one.
        passes("all of the corn bread, not the pasta but half of the bean soup", part("all of the corn bread", "recipe", 4), part("not the pasta but", "other"), part("half of the bean soup", "recipe", 3, amount = much("half")))
    }

    @Test fun `an amount after but that is only of one food is a failed answer`() {
        val meal = "same dinner as yesterday"
        for ((after, amount) in listOf(
            "half the rice" to "half", "half the rice" to "half the", "half rice" to "half", "half of the rice" to "half", "half of the rice" to "half of", "half as much rice" to "half", "1/2 the rice, no peas" to "1/2", "half of that rice" to "half",
            "only half the rice" to "half", "just half the rice" to "half",
        )) fails("$meal but $after", part("$meal but $after", "past_meal", 1, amount = much(amount)))
        for ((after, amount) in listOf(
            "half" to "half", "half." to "half", "half of it" to "half", "half of it" to "half of", "half of it" to "half of it", "a quarter of that" to "a quarter", "a quarter of that, please" to "a quarter", "half of them" to "half", "half of this" to "half", "half of everything" to "half", "only half" to "half", "just half of it" to "half",
        )) passes("$meal but $after", part("$meal but $after", "past_meal", 1, amount = much(amount)))
        passes("$meal, but 1/2", part("$meal, but 1/2", "past_meal", 1, amount = much("1/2")))
        passes("$meal but half, no peas", part("$meal but half, no peas", "past_meal", 1, amount = much("half"), leftOut = listOf(8)))
        passes("half the bean soup", part("half the bean soup", "recipe", 3, amount = much("half")))
        val rice = "$meal but half the rice"
        assertEquals("he is still to say", listOf(null, null, null), (sorts(rice, part(rice, "past_meal", 1, other = true)).single() as Said.Eaten).foods.map { it.second })
    }

    @Test fun `a share that he says of one food is a failed answer`() {
        fun eaten(name: String, vararg foods: String) = PastMeal("meal-id-1", Meal(name, foods.map(::food)), LocalDate.of(2026, 3, 13), "lunch")
        fun half(typed: String, amount: String = "half") = part(typed, "past_meal", 1, amount = much(amount))
        val bowl = eaten("Chicken rice bowl", "Brown rice", "Grilled chicken", "Cherry tomatoes")
        diary = listOf(bowl)
        for (typed in listOf(
            "same lunch with half the rice", "same lunch, half the rice", "same lunch with half of my rice", "same lunch with half rice", "half the rice from yesterday's lunch", "same lunch, half of those tomatoes", "same lunch with half tomato", "same lunch, half brown rice",
            "same lunch but half as much rice", "same lunch, half as much of the rice", "half the chicken from yesterday", "half the amount of rice", "half of the same rice", "half the lunch rice", "half of everything but the rice", "same lunch, half the usual rice", "same lunch, half the fries", "same lunch, half a tomato",
        )) fails(typed, half(typed))
        fails("same lunch with half the rice", half("same lunch with half the rice", "half the"))
        fails("same lunch with 25% of the rice", half("same lunch with 25% of the rice", "25%"))
        for (typed in listOf(
            "same lunch but half", "same lunch but half of it", "same lunch but only half", "same lunch but half as much", "same lunch but half as much as yesterday", "half of yesterday's lunch", "half of the lunch I had yesterday", "half my lunch from yesterday", "half of the chicken rice bowl I had on Monday",
            "half of that and no tomatoes", "same lunch, half the amount", "same lunch, half the portion size.", "half my usual lunch", "half the same as yesterday", "half chicken rice bowl", "half of lunch yesterday", "half of what I had for lunch",
        )) passes(typed, half(typed))
        // A meal called as its food is, with more to it, cannot be told from that food.
        for (rice in listOf(eaten("Rice", "Rice", "Beans"), eaten("Rice", "Brown rice", "Beans"))) {
            diary = listOf(rice)
            fails("half of the rice I had yesterday", half("half of the rice I had yesterday"))
        }
        // The two meals of one lunch are more than the one he names.
        diary = listOf(bowl, eaten("Lentil soup", "Lentil soup"))
        fails("half of the lentil soup", half("half of the lentil soup"))
        diary = listOf(eaten("Sweet potatoes", "Roasted sweet potatoes"))
        for (typed in listOf("half of the sweet potatoes I had yesterday", "half of yesterday's sweet potatoes", "same lunch but half the potatoes")) passes(typed, half(typed))
        // A new food can be some of a past meal too: the lunch is 3 and the peas are 10.
        diary = listOf(dinner, bowl)
        for ((new, ok) in listOf("half the rice from lunch" to false, "half of the lunch" to true)) {
            val typed = "same as dinner yesterday, $new instead of peas"
            val said = part(typed, "past_meal", 1, swaps = listOf(swap(10, new, "past_meal", 3, amount = much("half"))))
            if (ok) passes(typed, said) else fails(typed, said)
        }
        passes("half the bean soup", part("half the bean soup", "recipe", 5, amount = much("half")))
    }

    @Test fun `a food that ends in a word for a number is no part of an amount`() {
        val soup = "a quarter of the bean soup"
        for (food in listOf("a coke zero", "coffee with half and half")) passes("$food and $soup", part(food, "food"), part(soup, "recipe", 3, amount = much("a quarter")))
        fails("zero point five of the bean soup", part("zero point five of the bean soup", "recipe", 3, amount = much("five", "servings")))
    }

    @Test fun `the same letters in a longer word or number are not his words`() {
        for ((typed, amount) in listOf("one of the scones I made" to "one", "1 of the 12 muffins" to "1", "5% of the 25% cream soup" to "5%")) passes(typed, part(typed, "recipe", 4, amount = much(amount, "servings")))
        for ((typed, new) in listOf("dinner yesterday, swap pineapple for apple" to "apple", "dinner yesterday, milk instead of buttermilk" to "milk", "dinner yesterday, swap 100 g pineapple for apple" to "apple")) passes(typed, swapped(typed, new))
        for ((typed, amount) in listOf("1 1/2 of the bean soup" to "1/2", "25% of the bean soup" to "5%", "2.5 of the bean soup" to "5", "thirds of the bean soup" to "third")) fails(typed, part(typed, "recipe", 3, amount = much(amount)))
        for ((typed, new) in listOf("dinner yesterday, swap rice for pineapple" to "apple", "dinner yesterday, swap pineapple for apple, 150g" to "apple", "dinner yesterday, swap pineapple for apple,150g" to "apple")) fails(typed, swapped(typed, new))
        // Each is taken at its own place: the 80 g are the pineapple's.
        val typed = "dinner yesterday, 80 g pineapple for rice, apple for peas"
        passes(typed, part(typed, "past_meal", 1, swaps = listOf(swap(8, "apple"), swap(7, "80 g pineapple"))))
        fails("a pineapple", part("apple", "food"))
    }

    @Test fun `an amount that is taken more than once is a failed answer`() {
        for ((typed, amount) in listOf(
            "1/4 serving of the corn bread x3" to "1/4 serving", "1/4 serving of the corn bread x 3" to "1/4 serving", "1/4 serving of the corn bread, 3x" to "1/4 serving", "1/4 serving of the corn bread ×3." to "1/4 serving", "1/4 serving of the corn bread, times 3" to "1/4 serving",
            "1/4 serving of the corn bread, two times" to "1/4 serving", "half of the corn bread twice" to "half", "double my 1/4 serving of the corn bread" to "1/4 serving", "half of the corn bread, double" to "half",
        )) fails(typed, part(typed, "recipe", 4, amount = much(amount, if ("serving" in amount) "servings" else "share")))
        // A dish can be called that.
        for (typed in listOf("half of the double chocolate cake", "half of the twice-baked potatoes")) passes(typed, part(typed, "recipe", 4, amount = much("half")))
    }

    @Test fun `an amount at the end that nothing took is a failed answer`() {
        for ((typed, new) in listOf("dinner yesterday, zucchini for the rice, 150g" to "zucchini", "dinner yesterday, pasta instead of rice, 300g" to "pasta", "dinner yesterday, pasta instead of rice,about 300 g." to "pasta", "dinner yesterday, pasta instead of rice, a cup" to "pasta")) {
            fails(typed, swapped(typed, new))
        }
        fails("same as dinner yesterday, half", part("same as dinner yesterday, half", "past_meal", 1))
        fails("the bean soup, 1/4 serving", part("the bean soup, 1/4 serving", "recipe", 3))
        val soup = "dinner yesterday, for the rice the bean soup, half"
        fails(soup, part(soup, "past_meal", 1, swaps = listOf(swap(7, "the bean soup, half", "recipe", 3))))
        for ((typed, new) in listOf("dinner yesterday, for the rice pasta, 300g" to "pasta, 300g", "dinner yesterday, pasta instead of rice, 2pm" to "pasta", "yesterday's dinner, pasta instead of rice, no peas" to "pasta")) passes(typed, swapped(typed, new))
        val half = "dinner yesterday, quinoa for rice, half"
        passes(half, part(half, "past_meal", 1, amount = much("half"), swaps = listOf(swap(7, "quinoa"))))
        passes(half, part(half, "past_meal", 1, other = true, swaps = listOf(swap(7, "quinoa"))))
    }

    private companion object {
        const val KEY = "made-up-claude-key"
        const val WORDS = "same as lunch yesterday and two eggs"
        /** An answer with nothing wrong in it. */
        const val ALL = """{"words":"$WORDS","kind":"food","numbers":[],"amount":null,"other_amount":false,"left_out":[],"swaps":[]}"""
        val NOW: ZonedDateTime = ZonedDateTime.parse("2026-03-14T18:05-07:00")
        fun food(name: String) = Ingredient(name, "180 g", 180.0, Macros(4111, 4222, 4333, 4444), others = mapOf("sodium" to 4555.0), known = KnownFood("food-id", "variant-id"))
        val RECIPES = Recipes(
            listOf(Recipe("Bean soup", listOf(food("Beans"), food("Leeks")), 1.0, Instant.parse("2026-03-13T02:30:00Z")), Recipe("Corn bread", listOf(food("Corn")), 6.0, Instant.parse("2026-03-09T20:00:00Z"))),
            incomplete = listOf("Mystery stew"),
        )
        val PAST = listOf(
            PastMeal("meal-id-1", Meal("Turkey lunch", listOf(food("Turkey sandwich")), words = "the usual sandwich"), LocalDate.of(2026, 3, 13), "lunch", LocalTime.of(12, 40)),
            PastMeal("meal-id-2", Meal("Oats", listOf(food("Oats"))), LocalDate.of(2026, 3, 12), "breakfast"),
        )
    }
}
