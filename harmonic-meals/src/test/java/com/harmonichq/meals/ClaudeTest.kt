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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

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
    private fun sort(words: String = WORDS) = claude().sort(words, PAST, NOW)

    /** Claude's answer: its thinking, then [text]. */
    private fun says(text: String, stop: String = "end_turn") {
        val said = JsonObject().apply { addProperty("type", "text"); addProperty("text", text) }
        answer = 200 to """{"type":"message","role":"assistant","model":"claude-opus-5-6","content":[{"type":"thinking","thinking":"","signature":"s"},$said],"stop_reason":"$stop"}"""
    }

    private fun part(words: String, kind: String, meal: Int? = null, other: Boolean = false) = """{"words":"$words","kind":"$kind","meal":$meal,"other_amount":$other}"""
    private fun parts(vararg parts: String, mealtime: String = "null") = says("""{"parts":[${parts.joinToString(",")}],"mealtime":$mealtime}""")

    @Test fun `a sentence is a past meal and food to estimate`() {
        parts(part("same as lunch yesterday", "past_meal", 1), part("two eggs", "food"), mealtime = "\"dinner\"")
        assertEquals(Sorted(listOf(Said.Eaten("same as lunch yesterday", PAST[0], otherAmount = false), Said.Food("two eggs")), Mealtime.Dinner), sort())
    }

    @Test fun `one request, with the key in a header and the model's own settings`() {
        parts(part("two eggs", "food"))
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
        parts(part("two eggs", "food"))
        sort()
        val body = asked.single().body
        for (there in listOf(WORDS, "2026-03-14", "Saturday", "18:05", "Turkey lunch", "Turkey sandwich", "180 g", "the usual sandwich", "2026-03-13", "Friday", "12:40", "lunch")) assertTrue(there, there in body)
        // The figures, their names and SparkyFitness's own ids.
        for (gone in listOf("4111", "4222", "4333", "4444", "4555", "meal-id", "food-id", "variant-id", "calories", "protein", "sodium", "carbs", "glucose", "insulin")) assertFalse(gone, body.contains(gone, ignoreCase = true))
    }

    @Test fun `a number it was not sent is not found`() {
        for (number in listOf(0, 3, -1, null)) {
            parts(part("same as lunch yesterday", "past_meal", number))
            assertEquals(listOf(Said.NotFound("same as lunch yesterday")), sort().parts)
        }
    }

    @Test fun `a past meal it cannot find, and one in another amount, say so`() {
        parts(part("same as lunch yesterday", "past_meal_not_found"), part("two eggs", "past_meal", 2, other = true))
        assertEquals(listOf(Said.NotFound("same as lunch yesterday"), Said.Eaten("two eggs", PAST[1], otherAmount = true)), sort().parts)
    }

    @Test fun `his words are his whatever the spaces and capitals`() {
        parts(part("Two eggs", "food"))
        assertEquals("Two eggs", (sort("same as lunch yesterday and two\n  eggs").parts.single() as Said.Food).words)
    }

    @Test fun `parts that are not in his words are a failed answer`() {
        for (answer in listOf(arrayOf(part("three eggs", "food")), arrayOf(part("two eggs", "food"), part("a banana", "food")), arrayOf(part("  ", "food")), arrayOf(), arrayOf(part("two eggs", "guess")))) {
            parts(*answer)
            assertEquals(MealFailure.CantReachClaude, failure { sort() })
        }
    }

    @Test fun `an answer of another shape is a failed one`() {
        for (text in listOf("", "Sure!", "[]", """{"parts":null,"mealtime":null}""", """{"parts":[{"words":"two eggs"}],"mealtime":null}""", """{"parts":[${part("two eggs", "food")}],"mealtime":"brunch"}""")) {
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
            says("""{"parts":[${part("two eggs", "food")}],"mealtime":null}""", stop)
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
        assertEquals(MealFailure.CantReachClaude, failure { claude(timeoutMs = 200).sort(WORDS, PAST, NOW) })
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
        parts(part("same as lunch yesterday", "past_meal_not_found"))
        assertEquals(Sorted(listOf(Said.NotFound("same as lunch yesterday")), null), claude().sort(WORDS, emptyList(), NOW))
        assertNull(sort().mealtime)
    }

    private companion object {
        const val KEY = "made-up-claude-key"
        const val WORDS = "same as lunch yesterday and two eggs"
        val NOW: LocalDateTime = LocalDateTime.of(2026, 3, 14, 18, 5)
        fun food(name: String) = Ingredient(name, "180 g", 180.0, Macros(4111, 4222, 4333, 4444), others = mapOf("sodium" to 4555.0), known = KnownFood("food-id", "variant-id"))
        val PAST = listOf(
            PastMeal("meal-id-1", Meal("Turkey lunch", listOf(food("Turkey sandwich")), words = "the usual sandwich"), LocalDate.of(2026, 3, 13), "lunch", LocalTime.of(12, 40)),
            PastMeal("meal-id-2", Meal("Oats", listOf(food("Oats"))), LocalDate.of(2026, 3, 12), "breakfast"),
        )
    }
}
