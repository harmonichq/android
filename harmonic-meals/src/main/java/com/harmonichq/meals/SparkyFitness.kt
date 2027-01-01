package com.harmonichq.meals

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.net.URI
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * His SparkyFitness server: it estimates a meal from words with the model he set up there, and keeps the meal in
 * his diary, where a meal he has eaten before is found again with no model. Every call blocks and throws [MealException]. The [key] goes only to [address], in a header, and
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

    /**
     * The meal [description] says, as SparkyFitness's model estimates it, of [brand] if he named a restaurant or maker. Nothing is kept there.
     * SparkyFitness finds a food of his by its name alone, so with a [brand] one of another is not used.
     */
    fun estimate(description: String, brand: String? = null): Meal {
        val words = description.trim().take(MAX_DESCRIPTION)
        val body = JsonObject().apply { addProperty("description", words) }
        val answer = parsed { call("POST", ESTIMATE, body, estimateTimeoutMs).asJsonObject.let { meal(it, brand) } }.copy(words = words)
        if (answer.ingredients.isEmpty()) throw MealException(MealFailure.NoFood)
        return answer
    }

    /**
     * What the diary has of the [DAYS] days up to [today], the last eaten first: each meal, and each food entered on its own.
     * One with a figure missing is left out. A meal's name takes a call for its day, so those in [kept] are not asked for again.
     * When one of those calls fails no more are begun, and the meals named by then come with why.
     */
    fun past(today: LocalDate, kept: List<PastMeal> = emptyList()): Past {
        val from = today.minusDays(DAYS - 1L)
        val entries = parsed { call("GET", "/api/food-entries/range/$from/$today", null, timeoutMs).asJsonArray.map { it.asJsonObject } }
        val named = kept.associate { it.id to it.meal }.toMutableMap()
        // Only those with every figure, so that a day is never asked for a meal that is not offered.
        val logged = entries.groupBy { it.text("food_entry_meal_id") ?: it.text("id").orEmpty() }
        val eaten = logged.filterValues { foods -> foods.all { eaten(it) != null } }
        val unnamed = eaten.values.map { it.first() }.filter { it.text("food_entry_meal_id").let { id -> id != null && id !in named } }.mapNotNull { it.day() }.distinct()
        val (days, failure) = sideBySide(unnamed, ::meals)
        // His words are the description, or the notes when they are long.
        days.flatten().forEach { m -> named[m.text("id").orEmpty()] = Meal(m.text("name").orEmpty(), emptyList(), m.text("description") ?: m.text("notes").orEmpty()) }
        val meals = eaten.mapNotNull { (id, foods) ->
            val first = foods.first()
            val ingredients = foods.mapNotNull(::eaten)
            val day = first.day() ?: return@mapNotNull null
            val meal = if (first.text("food_entry_meal_id") == null) Meal(ingredients.first().name, ingredients)
            else named[id]?.takeIf { it.name.isNotBlank() }?.copy(ingredients = ingredients) ?: return@mapNotNull null
            PastMeal(id, meal, day, first.text("meal_type").orEmpty(), first.time())
        }.sortedWith(compareByDescending<PastMeal> { it.day }.thenByDescending { it.time ?: LocalTime.MIN })
        val gone = (logged - meals.map { it.id }.toSet()).values.flatten().map { it.day() to it.text("meal_type").orEmpty() }.toSet()
        return Past(meals.map { it.copy(partly = it.day to it.type in gone) }, failure?.failure, entries.mapNotNull { it.text("food_id") }.toSet())
    }

    /**
     * What he ate on [day] and what is left of it. SparkyFitness works out the calories, by the settings he has there. It does not have a
     * saved meal's name in that answer, so a day with one takes a second call.
     */
    fun day(day: LocalDate): DayFood = parsed {
        val summary = call("GET", "/api/daily-summary?date=$day", null, timeoutMs).asJsonObject
        val balance = summary.child("calorieBalance")!!
        val goals = summary.child("adjustedGoals") ?: summary.child("goals") ?: JsonObject()
        val entries = summary.getAsJsonArray("foodEntries").map { it.asJsonObject }
        val saves = if (entries.any { it.text("food_entry_meal_id") != null }) meals(day).associateBy { it.text("id") } else emptyMap()
        // The entries come in the order of his mealtimes.
        val meals = entries.groupBy { it.text("meal_type").orEmpty() }.map { (type, eaten) ->
            DiaryMeal(type, eaten.groupBy { it.text("food_entry_meal_id") ?: it.text("id")!! }.map { (id, foods) ->
                val saved = foods.first().text("food_entry_meal_id") != null
                // A saved meal's time is its own: another one leaves its foods' as they were.
                if (saved) DiaryRow(id, saves[id]?.text("name")?.ifBlank { null } ?: "Meal", foods.map(::diaryFood), saved = true, saves[id]?.time())
                else DiaryRow(id, foods.first().text("food_name").orEmpty(), foods.map(::diaryFood), saved = false, foods.first().time())
            })
        }
        balance.day(Figures(null, goals.amount("protein"), goals.amount("carbs"), goals.amount("fat")), meals.sortedBy { it.lows })
    }

    /** The calories of each day [from] to [to], at most [MAX_DAYS], in one call (#443): without its meals and its goals in grams, which that answer does not have. */
    fun days(from: LocalDate, to: LocalDate): Map<LocalDate, DayFood> = parsed {
        call("GET", "/api/daily-summary/range?startDate=$from&endDate=$to", null, timeoutMs).asJsonObject.getAsJsonArray("days").map { it.asJsonObject }
            .associate { LocalDate.parse(it.text("date")!!) to it.day(Figures(null, null, null, null), emptyList()) }
    }

    private fun JsonObject.day(goals: Figures, meals: List<DiaryMeal>) =
        DayFood(calories("eaten"), calories("remaining"), child("maintenance")?.let { Burn(it.calories("calories"), it.calories("remaining")) }, goals, meals)

    private fun diaryFood(entry: JsonObject) = DiaryFood(
        entry.text("id")!!, entry.text("food_name").orEmpty(), entry.number("quantity"), entry.text("unit").orEmpty(),
        Figures(entry.amount("calories"), entry.amount("protein"), entry.amount("carbs"), entry.amount("fat")),
        entry.amount("serving_size"), entry.text("serving_unit"), entry.text("brand_name"), entry.amount("dietary_fiber"), eaten(entry),
    )

    /**
     * Puts [food] in the place of the entry with its id. Its name and its figures for a serving go with it: SparkyFitness would take the food's
     * present ones for an amount alone, and does for the nutrients not sent. Sent again it is the same.
     */
    fun correct(food: DiaryFood) {
        val body = JsonObject().apply {
            addProperty("quantity", food.quantity)
            addProperty("food_name", food.name)
            addProperty("brand_name", food.brand)
            addProperty("serving_size", food.size)
            addProperty("serving_unit", food.servingUnit)
            addProperty("calories", food.each.calories)
            addProperty("protein", food.each.protein)
            addProperty("carbs", food.each.carbs)
            addProperty("fat", food.each.fat)
            food.fiberEach?.let { addProperty("dietary_fiber", it) }
        }
        parsed { call("PUT", "/api/food-entries/${food.id}", body, timeoutMs).asJsonObject }
    }

    /**
     * Moves [row] of [meal] on [day] to his [mealtime], or its own when that is null, on the day [to]: a saved meal with its foods. Nothing else of it
     * changes, and sent again it is the same.
     */
    fun move(row: DiaryRow, meal: DiaryMeal, day: LocalDate, mealtime: Mealtime?, to: LocalDate) {
        val type = category { mealtime?.has(it) ?: (it == meal.type) } ?: throw MealException(if (mealtime == Mealtime.BloodSugar) MealFailure.NoLows else MealFailure.Failed)
        fun ids(sent: Boolean) = JsonArray().apply { if (sent) add(row.id) }
        val body = JsonObject().apply {
            addProperty("sourceDate", "$day")
            addProperty("targetDate", "$to")
            addProperty("targetMealTypeId", type.first)
            add("foodEntryIds", ids(!row.saved))
            add("loggedMealIds", ids(row.saved))
        }
        // It has no words for done: anything else is another server's answer.
        parsed { require(call("POST", "/api/food-entries/move", body, timeoutMs).isJsonNull) }
    }

    /** [row] was eaten at [time]. Nothing else of it is sent, so nothing else changes: a saved meal's foods sent with it would be made again. */
    fun time(row: DiaryRow, time: LocalTime) {
        val body = JsonObject().apply { addProperty("entry_time", CLOCK.format(time)) }
        parsed { call("PUT", if (row.saved) "/api/food-entry-meals/${row.id}" else "/api/food-entries/${row.id}", body, timeoutMs).asJsonObject }
    }

    /** Deletes [row], a saved meal with its foods. One that is gone already counts as deleted. */
    fun delete(row: DiaryRow) = gone(if (row.saved) "/api/food-entry-meals/${row.id}" else "/api/food-entries/${row.id}")

    /** Deletes [food] of the saved meal [of], and the meal once SparkyFitness has nothing more in it, which would stay there empty. */
    fun delete(food: DiaryFood, of: DiaryRow) {
        gone("/api/food-entries/${food.id}")
        // Asked of the meal itself, which may have been moved to another day since.
        val empty = try {
            parsed { call("GET", "/api/food-entry-meals/${of.id}", null, timeoutMs).asJsonObject.getAsJsonArray("foods").isEmpty }
        } catch (e: Gone) {
            return
        }
        if (empty) delete(of)
    }

    private fun gone(path: String) {
        try {
            parsed { require(call("DELETE", path, null, timeoutMs).run { isJsonNull || isJsonObject }) }
        } catch (e: Gone) {
            // It was, or an answer to the same was lost.
        }
    }

    /** His foods with all of [words] in their name, each as one serving of it. SparkyFitness sends as many as he has set there. */
    fun foods(words: String): List<Meal> = parsed { searched(words).mapNotNull(::food) }

    /**
     * All of his own foods that have every figure, each as one serving of it. SparkyFitness keeps 0 for a figure that a product database does not have,
     * so one from there with no carbs is left out.
     */
    fun library(): Library = parsed {
        val foods = mutableListOf<JsonObject>()
        for (page in 1..PAGES) {
            val more = call("GET", "/api/foods/foods-paginated?foodFilter=mine&currentPage=$page&itemsPerPage=$PAGE&sortBy=name:asc", null, timeoutMs).asJsonObject.getAsJsonArray("foods")
            foods += more.map { it.asJsonObject }
            if (more.size() < PAGE) break
        }
        val saved = foods.mapNotNull { o -> food(o)?.ingredients?.single()?.takeIf { it.exact.carbs > 0 || byHand(o) || o.text("provider_type") == ESTIMATED }?.let { it to o } }
        // One from a barcode, a database or Meal has a source there.
        val (branded, own) = saved.partition { (food, o) -> food.brand != null && o.text("provider_type").isNullOrBlank() }
        Library(own.map { it.first }, branded.map { it.first })
    }

    /**
     * The first [LISTED] foods that each of the [DATABASES] he has on there finds for [words], in their order (#456): every serving of one on its own. A database that fails is passed over.
     * SparkyFitness has 0 for a figure a database does not have, so a serving with no carbs or no calories is left out. Nothing is kept there. Its answer about the databases can have his keys for them, which are not read.
     */
    fun listed(words: String): List<Listed> = parsed {
        val on = call("GET", "/api/external-providers", null, timeoutMs).asJsonArray.map { it.asJsonObject }.filter { it.get("is_active") == JsonPrimitive(true) }
        val there = DATABASES.mapNotNull { (type, name) -> on.find { it.text("provider_type") == type }?.text("id")?.let { Triple(type, name, it) } }
        sideBySide(there) { (type, name, id) ->
            try {
                parsed {
                    call("GET", "/api/v2/foods/search/$type?query=${URLEncoder.encode(words.trim(), "UTF-8")}&providerId=${URLEncoder.encode(id, "UTF-8")}&pageSize=$LISTED", null, timeoutMs)
                        .asJsonObject.getAsJsonArray("foods").take(LISTED).flatMap { servings(it.asJsonObject) }.map { Listed(it, name) }
                }
            } catch (e: MealException) {
                emptyList()
            }
        }.first.flatten()
    }

    private fun servings(food: JsonObject): List<Ingredient> =
        (listOfNotNull(food.child("default_variant")) + food.get("variants")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it as? JsonObject }.orEmpty()).mapNotNull { serving ->
            runCatching {
                val size = serving.servingSize()
                serving.portion(food.text("name")!!, size, serving.text("serving_unit")!!, known = null).copy(brand = food.text("brand")?.trim()?.ifEmpty { null }, whole = size)
            }.getOrNull()?.takeIf { it.exact.carbs > 0 && it.exact.calories > 0 }
        }.distinctBy { it.portion }

    /** His foods with all of [words] in their brand and name, those with a figure missing too. */
    fun search(words: String): List<Found> = parsed { searched(words).mapNotNull(::found) }

    private fun searched(words: String) =
        call("GET", "/api/foods?broadMatch=true&name=${URLEncoder.encode(words.trim(), "UTF-8")}", null, timeoutMs).asJsonObject.getAsJsonArray("searchResults").map { it.asJsonObject }

    /** The meal category he keeps for lows, its id and its name, or null when he has none. */
    fun lows(): Pair<String, String>? = category(Mealtime.BloodSugar::has)

    private fun category(named: (String) -> Boolean) = parsed {
        call("GET", "/api/meal-types", null, timeoutMs).asJsonArray.map { it.asJsonObject }.firstOrNull { named(it.text("name").orEmpty()) }?.let { it.text("id")!! to it.text("name")!! }
    }

    /**
     * Keeps [eaten] in the diary under [lows], with his own name and figures for it. Sent again it is the same entry, since SparkyFitness
     * takes an id here, and so is a food it has to make first.
     */
    fun add(eaten: Eaten) {
        val lows = (lows() ?: throw MealException(MealFailure.NoLows)).first
        val candy = eaten.had.candy
        try {
            add(eaten, lows, candy.known ?: make(candy))
        } catch (e: Gone) {
            add(eaten, lows, make(candy))
        }
    }

    private fun add(eaten: Eaten, lows: String, food: KnownFood) {
        val candy = eaten.had.candy
        val body = figures(candy).apply {
            addProperty("client_id", eaten.clientId)
            addProperty("food_id", food.foodId)
            addProperty("variant_id", food.variantId)
            addProperty("food_name", kept(candy.name))
            addProperty("quantity", eaten.had.count * candy.size / candy.pieces)
            addProperty("unit", candy.unit)
            addProperty("meal_type_id", lows)
            addProperty("entry_date", DateTimeFormatter.ISO_LOCAL_DATE.format(eaten.at))
            addProperty("entry_time", CLOCK.format(eaten.at))
        }
        parsed { call("POST", "/api/food-entries", body, timeoutMs).asJsonObject }
    }

    /** The food [candy] is, made there the first time it is asked for. */
    private fun make(candy: Candy): KnownFood {
        val body = figures(candy).apply {
            addProperty("client_id", candy.id)
            addProperty("name", kept(candy.name))
            addProperty("protein", candy.protein * candy.pieces)
            addProperty("fat", candy.fat * candy.pieces)
        }
        return parsed { call("POST", "/api/foods", body, timeoutMs).asJsonObject.let { KnownFood(it.text("id")!!, it.child("default_variant")!!.text("id")!!) } }
    }

    private fun figures(candy: Candy) = JsonObject().apply {
        addProperty("serving_size", candy.size)
        addProperty("serving_unit", candy.unit)
        addProperty("calories", candy.calories * candy.pieces)
        addProperty("carbs", candy.carbs * candy.pieces)
    }

    /** His own recipes. Of one that cannot be worked out whole there is only the name. */
    fun recipes(): Recipes = parsed {
        val all = call("GET", "/api/meals?filter=mine", null, timeoutMs).asJsonArray.map { it.asJsonObject }.map { it to recipe(it) }
        Recipes(all.mapNotNull { it.second }, all.filter { it.second == null }.mapNotNull { it.first.text("name") })
    }

    /** The product with the barcode [digits], from his own foods or a product database. It asks no model, and nothing is kept. */
    fun product(digits: String): Product = parsed {
        val answer = call("GET", "/api/foods/barcode/${URLEncoder.encode(digits, "UTF-8")}", null, timeoutMs).asJsonObject
        val source = answer.text("source")!!
        if (source == "not_found") throw MealException(MealFailure.NotFound)
        product(answer.child("food")!!, source, answer.child("barcode_raw"))
    }

    /**
     * Keeps [meal] in the diary as his [mealtime], eaten at [at], all its ingredients or none. One that fails may have been kept with
     * its answer lost, and SparkyFitness takes no id here to know a second try by: ask [find] before trying again. Returns the diary's id of it, if the answer has it.
     */
    fun add(meal: Meal, at: LocalDateTime, mealtime: Mealtime): String? {
        val time = at.truncatedTo(ChronoUnit.SECONDS)
        val lows = if (mealtime == Mealtime.BloodSugar) lows() ?: throw MealException(MealFailure.NoLows) else null
        // Before the save, which logs a food with the figures it has by then.
        val correct = meal.ingredients.filter { it.known?.corrected == true }.distinctBy { it.known!!.variantId }
        val (kept, refused) = sideBySide(correct, ::correct)
        refused?.let { throw it }
        val now = correct.map { it.known!!.variantId }.zip(kept).toMap()
        val (foods, failure) = sideBySide(meal.ingredients) {
            val variant = it.known?.variantId
            val stands = when {
                variant == null -> true
                now[variant] == false -> false
                correct.any { one -> one === it } -> true
                it.known.earlier || variant in now -> unchanged(it)
                else -> true
            }
            if (stands) it else it.copy(known = null)
        }
        failure?.let { throw it }
        val body = JsonObject().apply {
            addProperty("mode", "grouped")
            addProperty("entry_date", DateTimeFormatter.ISO_LOCAL_DATE.format(time))
            addProperty("entry_time", CLOCK.format(time))
            addProperty("meal_type", lows?.second ?: mealtime.type)
            lows?.let { (id) -> addProperty("meal_type_id", id) }
            addProperty("name", kept(meal.name))
            if (meal.words.isNotEmpty()) addProperty("description", meal.words.take(MAX_DESCRIPTION))
            add("items", JsonArray().apply { foods.forEach { add(item(it)) } })
        }
        // Kept only when SparkyFitness says so with the entry: an empty answer is not one.
        return parsed { call("POST", "/api/food-entry-meals/from-photo-estimate", body, timeoutMs).asJsonObject.text("food_entry_meal_id") }
    }

    /** A meal the diary has, under [id], if SparkyFitness said it. */
    data class Kept(val id: String?)

    /** [meal] as eaten at [at] in the diary, or null when it does not have it. */
    fun find(meal: Meal, at: LocalDateTime): Kept? =
        meals(at.toLocalDate()).find { it.text("name")?.trim() == kept(meal.name) && it.text("entry_time")?.startsWith(CLOCK.format(at)) == true }?.let { Kept(it.text("id")) }

    /** Gives the food [i] is of the figures he approved, for the food's own serving. False when it cannot have them: it is gone, not his, or in another unit now. */
    private fun correct(i: Ingredient): Boolean {
        val known = i.known!!
        try {
            val food = parsed { call("GET", "/api/foods/food-variants/${known.variantId}", null, timeoutMs).asJsonObject }
            if (food.text("serving_unit") != i.unit) return false
            val his = parsed { i.exact * (food.servingSize() / i.amount) }
            call("PUT", "/api/foods/food-variants/${known.variantId}", JsonObject().apply {
                addProperty("food_id", known.foodId)
                addProperty("calories", his.calories)
                addProperty("carbs", his.carbs)
                addProperty("protein", his.protein)
                addProperty("fat", his.fat)
                addProperty("source", "manual")
                // No longer an estimate.
                add("ai_confidence", JsonNull.INSTANCE)
            }, timeoutMs)
        } catch (e: Gone) {
            return false
        } catch (e: NotHis) {
            return false
        }
        return true
    }

    /** Whether the food [i] is of still has its figures: SparkyFitness would log it with the food's own, not with those he approved. */
    private fun unchanged(i: Ingredient): Boolean {
        val food = try {
            call("GET", "/api/foods/food-variants/${i.known!!.variantId}", null, timeoutMs)
        } catch (e: Gone) {
            return false
        }
        return runCatching { food.asJsonObject.let { it.text("serving_unit") == i.unit && (it.exact() * (i.amount / it.servingSize())).near(i.exact) } }.getOrDefault(false)
    }

    private fun meals(day: LocalDate): List<JsonObject> = parsed {
        call("GET", "/api/food-entry-meals/by-date/$day", null, timeoutMs).asJsonArray.map { it.asJsonObject }
    }

    /** What [ask] gives for each of [all], in their order, [AT_ONCE] calls at a time. Once one fails no more are begun, and those answered by then come with why. */
    private fun <T, R> sideBySide(all: List<T>, ask: (T) -> R): Pair<List<R>, MealException?> {
        val threads = Executors.newFixedThreadPool(AT_ONCE)
        try {
            val answers = mutableListOf<R>()
            for (some in all.chunked(AT_ONCE)) {
                var failure: MealException? = null
                some.map { threads.submit(Callable { runCatching { ask(it) } }) }.forEach { asked ->
                    asked.get().onSuccess(answers::add).onFailure { failure = it as? MealException ?: throw it }
                }
                failure?.let { return answers to it }
            }
            return answers to null
        } finally {
            threads.shutdown()
        }
    }

    private fun call(method: String, path: String, body: JsonObject?, readMs: Int): JsonElement = request(method, address + path, mapOf("X-API-Key" to key), body, readMs, ::failure)

    /** SparkyFitness's answer to words that are none. */
    private class Empty : MealException(MealFailure.Failed)

    /** SparkyFitness no longer has the food or the entry. */
    private class Gone : MealException(MealFailure.Failed)

    /** The food is someone else's, such as one his family shares with him. */
    private class NotHis : MealException(MealFailure.Failed)

    private fun failure(status: Int, text: String): MealException {
        val said = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()
        return MealException(when (said?.text("code")) {
            "INVALID_REQUEST" -> return Empty()
            "NO_AI_CONFIGURED", "UNSUPPORTED_PROVIDER", "API_KEY_MISSING" -> MealFailure.NoModel
            "TIMEOUT" -> MealFailure.TooSlow
            null -> when (status) {
                401 -> MealFailure.KeyRefused
                403 -> said?.text("error").orEmpty().let {
                    if (it.startsWith("Forbidden: You do not have permission to update this food")) return NotHis()
                    if ("read-only" in it) MealFailure.ReadOnlyKey else MealFailure.KeyRefused
                }
                404 -> if ((said?.text("error") ?: said?.text("message"))?.contains("not found") == true) return Gone() else MealFailure.CantReach
                // Something in front of the server, a sign-in page or a proxy with nothing behind it.
                in 300..399, 502, 503 -> MealFailure.CantReach
                504 -> MealFailure.TooSlow
                // What it answers, of all its answers with 500, when a saved meal to delete is gone.
                500 -> if (said?.text("error") == "Food entry meal not found or not authorized to delete.") return Gone() else MealFailure.Failed
                else -> MealFailure.Failed
            }
            else -> MealFailure.Failed
        })
    }

    private fun meal(o: JsonObject, brand: String?) = Meal(
        o.text("meal_summary")?.trim()?.ifEmpty { null } ?: "Meal",
        o.getAsJsonArray("items").map { ingredient(it.asJsonObject, brand) },
    )

    private fun ingredient(o: JsonObject, brand: String?): Ingredient {
        val grams = o.number("estimated_grams")
        // SparkyFitness's own choice: a food of his with the same name. Only one kept in grams, so what he sees is what the diary works out.
        val match = o.child("match")?.takeIf { o.get("preselect_match")?.takeIf { p -> p.isJsonPrimitive }?.asBoolean == true && it.text("serving_unit") == "g" && grams > 0 }
            ?.takeIf { brand == null || it.text("brand")?.trim().equals(brand, ignoreCase = true) }
        val known = match?.let { m -> KnownFood(m.text("food_id") ?: return@let null, m.text("variant_id") ?: return@let null) }
        val scaled = match?.child("scaled")?.takeIf { known != null }
        val from = scaled ?: o
        val exact = Exact(from.number("calories_kcal"), from.number("carbs_g"), from.number("protein_g"), from.number("fat_g"))
        return Ingredient(
            name = (if (scaled != null) match.text("food_name") else null) ?: o.text("name")?.ifBlank { null } ?: "Food",
            portion = o.text("portion_description").orEmpty(),
            amount = grams,
            macros = exact.shown,
            unsure = o.text("item_confidence") == "low",
            others = OTHERS.mapNotNull { (theirs, food) -> from.get(theirs)?.takeUnless { it.isJsonNull }?.let { food to from.number(theirs) } }.toMap(),
            known = known.takeIf { scaled != null },
            exact = exact,
            brand = brand ?: match?.text("brand")?.trim()?.ifEmpty { null }.takeIf { scaled != null },
            // Also of a food of his: how much of it he has is the model's, and under another name it is saved anew.
            estimated = true,
        )
    }

    /**
     * A diary entry as it was eaten, or a recipe's food, which has the same shape; null with a figure missing. Its figures are for a serving, which it carries. SparkyFitness can
     * keep an amount in another unit than the serving's, 2 cups by a serving of 100 g, and nothing there says how the two compare: null too.
     * Nor does the entry say whether the food was an estimate, so it counts as one.
     */
    private fun eaten(entry: JsonObject): Ingredient? = runCatching {
        val unit = entry.text("serving_unit")!!
        require((entry.text("unit") ?: unit).equals(unit, ignoreCase = true))
        entry.portion(entry.text("food_name")!!, entry.number("quantity"), unit, known(entry.text("food_id"), entry.text("variant_id"))).copy(estimated = true)
    }.getOrNull()

    /** A recipe with all of its foods, or null when one of them has a figure missing or an amount in another unit or in none, or is a recipe itself. */
    private fun recipe(recipe: JsonObject): Recipe? = runCatching {
        val foods = recipe.getAsJsonArray("foods").map { it.asJsonObject }
        require(foods.isNotEmpty() && foods.all { it.get("child_meal_id")?.isJsonNull != false && !it.text("unit").isNullOrBlank() })
        Recipe(recipe.text("name")!!, foods.map { eaten(it)!! }, recipe.number("total_servings").also { require(it > 0) }, Instant.parse(recipe.text("created_at")!!))
    }.getOrNull()

    /** A food from his own as one serving, an estimate while SparkyFitness has it as one, or null with a figure missing. */
    private fun food(food: JsonObject): Meal? = runCatching {
        val serving = food.child("default_variant")!!
        val name = food.text("name")!!
        Meal(name, listOf(serving.portion(name, serving.servingSize(), serving.text("serving_unit")!!, known(food.text("id"), serving.text("id"))).copy(brand = food.text("brand")?.trim()?.ifEmpty { null }, estimated = serving.text("ai_confidence") != null)))
    }.getOrNull()

    private fun found(food: JsonObject): Found? = runCatching {
        val serving = food.child("default_variant")!!
        Found(
            food.text("name")!!, serving.servingSize(), serving.text("serving_unit")!!, serving.amount("carbs"), serving.amount("calories"),
            serving.amount("protein") ?: 0.0, serving.amount("fat") ?: 0.0, known(food.text("id"), serving.text("id"))!!,
        )
    }.getOrNull()

    /**
     * A food SparkyFitness found by its barcode in [source]. It has 0 for a figure it did not find, so one from outside counts only
     * when there is more to go by: [raw], the product as Open Food Facts has it, or for carbs from anywhere else that they are not 0.
     * A saved food can hold such a 0 too, unless he or his family made it by hand.
     */
    private fun product(food: JsonObject, source: String, raw: JsonObject?): Product {
        val variant = food.child("default_variant") ?: JsonObject()
        val saved = source == "local"
        val byHand = saved && byHand(food)
        val off = source == "openfoodfacts"
        val size = variant.amount("serving_size")?.takeIf { it > 0 }
        val serving = if (off) raw?.amount("serving_quantity")?.takeIf { it > 0 } else size
        val nutriments = raw?.child("nutriments")
        fun listed(vararg names: String) = names.any { nutriments?.amount("${it}_100g") != null || serving != null && nutriments?.amount("${it}_serving") != null }
        val carbs = variant.amount("carbs")
        val figures = listOf(
            variant.amount("calories").takeIf { !off || listed("energy-kcal", "energy-kj", "energy") },
            carbs.takeIf { if (off) listed("carbohydrates") else byHand || carbs != 0.0 },
            variant.amount("protein").takeIf { !off || listed("proteins") },
            variant.amount("fat").takeIf { !off || listed("fat") },
        )
        val unit = variant.text("serving_unit")?.ifBlank { null } ?: Ingredient.GRAMS
        // Open Food Facts keeps figures by the 100 g or ml, whatever unit SparkyFitness reads in the serving's words.
        val metric = if (!off) unit else if (unit.lowercase() in LIQUID) "ml" else Ingredient.GRAMS
        val per = size ?: 100.0
        // The same serving as the label counts it, such as 1 bar. SparkyFitness leaves it out where the label's weight is another.
        val counted = if (off && serving != null) food.counted() else null
        return Product(
            name = food.text("name")?.ifBlank { null } ?: "Food",
            per = if (counted != null) per / serving!! * counted.amount else per,
            unit = counted?.unit ?: metric,
            serving = counted?.amount ?: serving,
            // Figures for an amount nobody knows are none.
            figures = if (size == null) figures.map { null } else figures,
            others = OTHERS.mapNotNull { (_, theirs) -> variant.amount(theirs)?.takeIf { saved || it > 0 }?.let { theirs to it } }.toMap(),
            known = if (saved) known(food.text("id"), variant.text("id")) else null,
            weighs = counted?.let { Measure(per, metric) },
        )
    }

    /** Whether he or his family typed this saved food in. */
    private fun byHand(food: JsonObject) = food.get("is_custom") == JsonPrimitive(true) && food.text("provider_type").isNullOrBlank()

    /** The serving this food also has by the piece. Its other servings are in g, ml or the like. */
    private fun JsonObject.counted(): Measure? = get("variants")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it as? JsonObject }?.firstNotNullOfOrNull {
        val unit = it.text("serving_unit")?.trim().orEmpty()
        val amount = it.amount("serving_size")
        if (amount != null && amount > 0 && unit.length in 1..MAX_COUNTED && unit.lowercase() !in METRIC) Measure(amount, unit) else null
    }

    private fun item(i: Ingredient) = JsonObject().apply {
        // SparkyFitness takes a new food per 100 g. One with no weight is kept as 100 g of itself, and one in another unit per serving of it, or else per amount eaten.
        val amount = if (i.amount > 0) i.amount else 100.0
        addProperty("quantity", amount)
        addProperty("unit", i.unit)
        if (i.known != null) {
            addProperty("source", "existing")
            addProperty("food_id", i.known.foodId)
            addProperty("variant_id", i.known.variantId)
        } else {
            addProperty("source", "new")
            add("food", JsonObject().apply {
                val size = if (i.unit == Ingredient.GRAMS) 100.0 else i.whole ?: amount
                fun perServing(name: String, eaten: Double) = addProperty(name, eaten * size / amount)
                addProperty("name", kept(i.name))
                i.brand?.let { addProperty("brand", kept(it)) }
                addProperty("serving_size", size)
                addProperty("serving_unit", i.unit)
                perServing("calories", i.macros.calories.toDouble())
                perServing("carbs", i.macros.carbs.toDouble())
                perServing("protein", i.macros.protein.toDouble())
                perServing("fat", i.macros.fat.toDouble())
                i.others.forEach { (name, amount) -> perServing(name, amount) }
                // With it SparkyFitness marks the food as an estimate.
                if (i.estimated) addProperty("ai_confidence", if (i.unsure) "low" else "medium")
            })
        }
    }

    companion object {
        /** SparkyFitness's longest description, and its longest name of a food or meal. */
        const val MAX_DESCRIPTION = 1000

        /** The most days SparkyFitness gives the calories of in one call. */
        const val MAX_DAYS = 366

        /** The most foods SparkyFitness takes in one meal. */
        const val MAX_FOODS = 25

        /** How many calls [sideBySide] has under way. */
        private const val AT_ONCE = 6

        /** How far back [past] looks. A key may make 100 calls a minute, and each day with a meal takes one the first time. */
        const val DAYS = 30
        private const val ESTIMATE = "/api/foods/estimate-food-photo"
        private const val MAX_NAME = 200

        /** How many of his foods SparkyFitness is asked for at once, and how often at most: more than he has. */
        private const val PAGE = 1000
        private const val PAGES = 20

        /** The food databases [listed] asks, by SparkyFitness's name and by their own. */
        private val DATABASES = listOf("fatsecret" to "FatSecret", "usda" to "USDA", "openfoodfacts" to "Open Food Facts")
        private const val LISTED = 10

        /** What SparkyFitness says of a food that was made as a meal was saved, as the app's own are. */
        private const val ESTIMATED = "food_photo_estimate"

        /** [name] as it is saved, and looked for again: a cut can leave a space at its end, which a server may drop. */
        fun kept(name: String) = name.take(MAX_NAME).trim()

        /** The longest unit that stands beside its number in the row's panel. */
        private const val MAX_COUNTED = 16
        private val METRIC = setOf("g", "ml", "kg", "l", "oz")
        private val LIQUID = setOf("ml", "cl", "dl", "l", "fl oz")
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

        /** An amount, which can be neither missing, negative nor endless: a carb figure is never guessed as 0. */
        private fun JsonObject.number(name: String): Double = get(name).asDouble.also { require(it.isFinite() && it in 0.0..100_000.0) }

        /** The same where it may be missing. */
        private fun JsonObject.amount(name: String): Double? = runCatching { number(name) }.getOrNull()

        /** Whole calories of a day's balance, which can be under 0. */
        private fun JsonObject.calories(name: String): Int = get(name).asDouble.also { require(it.isFinite()) }.roundToInt()

        /** What a diary entry or a food's serving has: figures for [servingSize] of it. */
        private fun JsonObject.servingSize() = number("serving_size").also { require(it > 0) }
        private fun JsonObject.exact() = Exact(number("calories"), number("carbs"), number("protein"), number("fat"))
        private fun JsonObject.day() = runCatching { LocalDate.parse(text("entry_date")!!.take(10)) }.getOrNull()
        private fun JsonObject.time() = runCatching { LocalTime.parse(text("entry_time")!!) }.getOrNull()
        private fun known(food: String?, variant: String?) = if (food != null && variant != null) KnownFood(food, variant, earlier = true) else null
        private fun JsonObject.portion(name: String, amount: Double, unit: String, known: KnownFood?): Ingredient {
            require(amount > 0)
            val by = amount / servingSize()
            val exact = exact() * by
            val others = OTHERS.mapNotNull { (_, theirs) -> get(theirs)?.takeUnless { it.isJsonNull }?.let { theirs to number(theirs) * by } }.toMap()
            return Ingredient(name, Ingredient.portion(amount, unit), amount, exact.shown, others = others, known = known, unit = unit, exact = exact)
        }
    }
}
