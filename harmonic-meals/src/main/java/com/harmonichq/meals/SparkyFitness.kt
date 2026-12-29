package com.harmonichq.meals

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.HttpRetryException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * His SparkyFitness server: it estimates a meal from words with the model he set up there, and keeps the meal in
 * his diary. Every call blocks and throws [MealException]. The [key] goes only to [address], in a header, and
 * redirects are not followed. Nothing here is logged.
 */
class SparkyFitness(private val address: String, private val key: String, private val estimateTimeoutMs: Int = 120_000, private val timeoutMs: Int = 20_000) {

    /**
     * Whether the server takes the [key] for what [estimate] needs. It asks for an estimate of no words, which SparkyFitness
     * turns down as empty only after it has let the key in, and before any model runs: it costs nothing and keeps nothing.
     */
    fun check() {
        try {
            call("POST", ESTIMATE, JsonObject().apply { addProperty("description", "") }, timeoutMs)
        } catch (e: Empty) {
            return
        }
        throw MealException(MealFailure.Failed)
    }

    /** The meal [description] says, as SparkyFitness's model estimates it. Nothing is kept there. */
    fun estimate(description: String): Meal {
        val body = JsonObject().apply { addProperty("description", description.trim().take(MAX_DESCRIPTION)) }
        val answer = parsed { call("POST", ESTIMATE, body, estimateTimeoutMs).asJsonObject.let(::meal) }
        if (answer.ingredients.isEmpty()) throw MealException(MealFailure.NoFood)
        return answer
    }

    /**
     * Keeps [meal] in the diary as eaten at [at], all its ingredients or none. One that fails may have been kept with
     * its answer lost, and SparkyFitness takes no id here to know a second try by: ask [has] before trying again.
     */
    fun add(meal: Meal, at: LocalDateTime) {
        val time = at.truncatedTo(ChronoUnit.SECONDS)
        val body = JsonObject().apply {
            addProperty("mode", "grouped")
            addProperty("entry_date", DateTimeFormatter.ISO_LOCAL_DATE.format(time))
            addProperty("entry_time", CLOCK.format(time))
            addProperty("meal_type", mealType(time.toLocalTime()))
            addProperty("name", meal.name.take(MAX_NAME))
            add("items", JsonArray().apply { meal.ingredients.forEach { add(item(it)) } })
        }
        // Kept only when SparkyFitness says so with the entry: an empty answer is not one.
        parsed { call("POST", "/api/food-entry-meals/from-photo-estimate", body, timeoutMs).asJsonObject }
    }

    /** Whether the diary has [meal] as eaten at [at]. */
    fun has(meal: Meal, at: LocalDateTime): Boolean =
        meals(at).any { it.text("name") == meal.name.take(MAX_NAME) && it.text("entry_time")?.startsWith(CLOCK.format(at)) == true }

    private fun meals(day: LocalDateTime): List<JsonObject> = parsed {
        call("GET", "/api/food-entry-meals/by-date/${DateTimeFormatter.ISO_LOCAL_DATE.format(day)}", null, timeoutMs).asJsonArray.map { it.asJsonObject }
    }

    private fun call(method: String, path: String, body: JsonObject?, readMs: Int): JsonElement {
        val connection = try {
            URL(address + path).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            throw MealException(MealFailure.CantReach)
        }
        try {
            connection.setRequestProperty("X-API-Key", key)
        } catch (e: IllegalArgumentException) {
            // No header can hold it, so it is no key. The exception has the key in it and goes no further.
            throw MealException(MealFailure.KeyRefused)
        }
        try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_MS
            connection.readTimeout = readMs
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                val bytes = body.toString().toByteArray()
                // Sent once: without this a lost connection has the body sent again unasked, a second estimate paid for or a second meal kept.
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (status !in 200..299) throw failure(status, text)
            return parsed { JsonParser.parseString(text) }
        } catch (e: SocketTimeoutException) {
            throw MealException(if (e.message?.contains("connect", ignoreCase = true) == true) MealFailure.CantReach else MealFailure.TooSlow)
        } catch (e: HttpRetryException) {
            // How a 401 comes back when the body is sent once.
            throw failure(e.responseCode(), "")
        } catch (e: IOException) {
            throw MealException(MealFailure.CantReach)
        } finally {
            connection.disconnect()
        }
    }

    /** SparkyFitness's answer to words that are none. */
    private class Empty : MealException(MealFailure.Failed)

    private fun failure(status: Int, text: String): MealException {
        val said = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()
        return MealException(when (said?.text("code")) {
            "INVALID_REQUEST" -> return Empty()
            "NO_AI_CONFIGURED", "UNSUPPORTED_PROVIDER", "API_KEY_MISSING" -> MealFailure.NoModel
            "TIMEOUT" -> MealFailure.TooSlow
            null -> when (status) {
                401 -> MealFailure.KeyRefused
                403 -> if (said?.text("error")?.contains("read-only") == true) MealFailure.ReadOnlyKey else MealFailure.KeyRefused
                // Something in front of the server, a sign-in page or a proxy with nothing behind it.
                in 300..399, 404, 502, 503 -> MealFailure.CantReach
                504 -> MealFailure.TooSlow
                else -> MealFailure.Failed
            }
            else -> MealFailure.Failed
        })
    }

    private fun meal(o: JsonObject) = Meal(
        o.text("meal_summary")?.trim()?.ifEmpty { null } ?: "Meal",
        o.getAsJsonArray("items").map { ingredient(it.asJsonObject) },
    )

    private fun ingredient(o: JsonObject): Ingredient {
        val grams = o.number("estimated_grams")
        // SparkyFitness's own choice: a food of his with the same name. Only one kept in grams, so what he sees is what the diary works out.
        val match = o.child("match")?.takeIf { o.get("preselect_match")?.takeIf { p -> p.isJsonPrimitive }?.asBoolean == true && it.text("serving_unit") == "g" && grams > 0 }
        val known = match?.let { m -> KnownFood(m.text("food_id") ?: return@let null, m.text("variant_id") ?: return@let null) }
        val scaled = match?.child("scaled")?.takeIf { known != null }
        val from = scaled ?: o
        return Ingredient(
            name = (if (scaled != null) match.text("food_name") else null) ?: o.text("name")?.ifBlank { null } ?: "Food",
            portion = o.text("portion_description").orEmpty(),
            grams = grams,
            macros = Macros(from.whole("calories_kcal"), from.whole("carbs_g"), from.whole("protein_g"), from.whole("fat_g")),
            unsure = o.text("item_confidence") == "low",
            others = OTHERS.mapNotNull { (theirs, food) -> from.get(theirs)?.takeUnless { it.isJsonNull }?.let { food to from.number(theirs) } }.toMap(),
            known = known.takeIf { scaled != null },
        )
    }

    private fun item(i: Ingredient) = JsonObject().apply {
        // SparkyFitness takes a new food per 100 g. One with no weight is kept as 100 g of itself.
        val grams = if (i.grams > 0) i.grams else 100.0
        addProperty("quantity", grams)
        addProperty("unit", "g")
        if (i.known != null) {
            addProperty("source", "existing")
            addProperty("food_id", i.known.foodId)
            addProperty("variant_id", i.known.variantId)
        } else {
            addProperty("source", "new")
            add("food", JsonObject().apply {
                fun per100(name: String, amount: Double) = addProperty(name, amount * 100 / grams)
                addProperty("name", i.name.take(MAX_NAME))
                addProperty("serving_size", 100)
                addProperty("serving_unit", "g")
                per100("calories", i.macros.calories.toDouble())
                per100("carbs", i.macros.carbs.toDouble())
                per100("protein", i.macros.protein.toDouble())
                per100("fat", i.macros.fat.toDouble())
                i.others.forEach { (name, amount) -> per100(name, amount) }
                addProperty("ai_confidence", if (i.unsure) "low" else "medium")
            })
        }
    }

    companion object {
        /** SparkyFitness's longest description, and its longest name of a food or meal. */
        const val MAX_DESCRIPTION = 1000
        private const val ESTIMATE = "/api/foods/estimate-food-photo"
        private const val MAX_NAME = 200
        private const val CONNECT_MS = 10_000
        private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss")

        /** What else an estimate has of an ingredient, and what a food in SparkyFitness calls it. */
        private val OTHERS = listOf(
            "fiber_g" to "dietary_fiber", "sugar_g" to "sugars", "saturated_fat_g" to "saturated_fat", "polyunsaturated_fat_g" to "polyunsaturated_fat",
            "monounsaturated_fat_g" to "monounsaturated_fat", "trans_fat_g" to "trans_fat", "cholesterol_mg" to "cholesterol", "sodium_mg" to "sodium",
            "potassium_mg" to "potassium", "calcium_mg" to "calcium", "iron_mg" to "iron", "vitamin_a_mcg" to "vitamin_a", "vitamin_c_mg" to "vitamin_c",
        )

        /**
         * The server's address from what he [typed], or null when it is none: https only, since the key goes with every
         * call. With no scheme it is https. A path stays, less a slash or "/api" at its end.
         */
        fun address(typed: String): String? {
            val t = typed.trim()
            val uri = runCatching { URI(if ("://" in t) t else "https://$t") }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrEmpty() || uri.port > 65_535 || uri.userInfo != null || uri.query != null || uri.fragment != null) return null
            return "https://${uri.authority}${uri.path.orEmpty().trimEnd('/').removeSuffix("/api").trimEnd('/')}"
        }

        /** The SparkyFitness meal a time of day falls in. */
        internal fun mealType(at: LocalTime) = when (at.hour) {
            in 4..10 -> "breakfast"
            in 11..15 -> "lunch"
            in 16..21 -> "dinner"
            else -> "snacks"
        }

        /** What [read] makes of an answer; one of another shape than SparkyFitness's is a failure. */
        private fun <T> parsed(read: () -> T): T = try {
            read()
        } catch (e: MealException) {
            throw e
        } catch (e: RuntimeException) {
            throw MealException(MealFailure.Failed)
        }

        private fun JsonObject.child(name: String) = get(name)?.takeIf { it.isJsonObject }?.asJsonObject
        private fun JsonObject.text(name: String) = get(name)?.takeIf { it.isJsonPrimitive }?.asString

        /** An amount, which can be neither missing, negative nor endless: a carb figure is never guessed as 0. */
        private fun JsonObject.number(name: String): Double = get(name).asDouble.also { require(it.isFinite() && it in 0.0..100_000.0) }
        private fun JsonObject.whole(name: String) = number(name).roundToInt()
    }
}
