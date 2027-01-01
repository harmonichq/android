package com.harmonichq.ui.meals

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.Candy
import com.harmonichq.meals.DayFood
import com.harmonichq.meals.Diary
import com.harmonichq.meals.DiaryMeal
import com.harmonichq.meals.DiaryRow
import com.harmonichq.meals.DiaryFood
import com.harmonichq.meals.Found
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.KnownFood
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Library
import com.harmonichq.meals.Listed
import com.harmonichq.meals.Looked
import com.harmonichq.meals.Source
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.MealLine
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Measure
import com.harmonichq.meals.Past
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Product
import com.harmonichq.meals.Recipe
import com.harmonichq.meals.Recipes
import com.harmonichq.meals.SparkyFitness
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** A made-up SparkyFitness server. */
class FakeMeals(account: MealAccount = MealAccount.Connected("food.example.com")) : MealLink {
    override var account by mutableStateOf(account)
    override var connecting by mutableStateOf(false)
    val asked = mutableListOf<String>()
    /** The restaurant or maker of each it was [asked] about. */
    val brands = mutableListOf<String?>()
    /** The meals it was told to save, and those it has. */
    val saved = mutableListOf<Pair<Meal, Long>>()
    val mealtimes = mutableListOf<Mealtime>()
    val diary = mutableListOf<Pair<Meal, Long>>()
    /** It keeps the meal and its answer is lost: [failure] comes after. */
    var keepsAnyway = false
    val connects = mutableListOf<Pair<String, String>>()
    /** Its estimate of any words, but for those in [estimates]. */
    var meal = BOWL
    val estimates = mutableMapOf<String, Meal>()
    /** The words it holds an estimate of, or gives none for. */
    val holds = mutableMapOf<String, CompletableDeferred<Unit>>()
    val failures = mutableMapOf<String, MealFailure>()
    /** What he has eaten before, and his foods. */
    var past = emptyList<PastMeal>()
    var foods = emptyList<Meal>()
    var pastFailure: MealFailure? = null
    /** His recipes. */
    var recipes = emptyList<Recipe>()
    var incomplete = emptyList<String>()
    var recipesFailure: MealFailure? = null
    /** The foods he has saved, those typed in with a restaurant or maker, and the ids of all he ate lately. */
    var library = emptyList<Ingredient>()
    var branded = emptyList<Ingredient>()
    var eatenFoods = emptySet<String>()
    var libraryFailure: MealFailure? = null
    val searched = mutableListOf<String>()
    /** The products by their barcodes, and those it was asked for. */
    val products = mutableMapOf(BAR_CODE to BAR, BITES_CODE to BITES, OATS_CODE to OATS, BREAD_CODE to BREAD)
    val lookedUp = mutableListOf<String>()
    var failure: MealFailure? = null
    /** Holds each answer until it is completed. */
    var hold: CompletableDeferred<Unit>? = null

    /** The same for what he has eaten and his foods. */
    var holdLists: CompletableDeferred<Unit>? = null

    override fun connect(address: String, key: String) {
        connects += address to key
    }

    override var candies by mutableStateOf<List<Candy>>(emptyList())
    override var waiting by mutableStateOf(Diary.Waiting(0))
    override var hasLows by mutableStateOf<Boolean?>(true)
    /** His foods as a search on Find a food and Add candy finds them. */
    var found = emptyList<Found>()
    override fun lookForLows() = Unit
    override fun keep(candy: Candy) { candies = if (candies.any { it.id == candy.id }) candies.map { if (it.id == candy.id) candy else it } else candies + candy }
    override fun remove(candy: Candy) { candies = candies - candy }
    override fun makeDefault(candy: Candy) { candies = listOf(candy) + (candies - candy) }
    override suspend fun search(words: String): List<Found> {
        searched += words
        failure?.let { throw MealException(it) }
        return found
    }

    /** What he ate each day; one with none is not reached. */
    val days = mutableStateMapOf<LocalDate, DayFood>()
    /** The days it was asked for, and what holds the answer for each until it is completed. */
    val daysRead = mutableListOf<LocalDate>()
    val holdDay = mutableMapOf<LocalDate, CompletableDeferred<Unit>>()
    override var written by mutableStateOf(0)
    override suspend fun day(day: LocalDate): DayFood {
        daysRead += day
        // Like the real one, a call under way goes on though nobody waits for it now.
        holdDay[day]?.let { withContext(Job()) { it.await() } }
        // Each answer is its own, as from the server.
        return days[day]?.copy() ?: throw MealException(MealFailure.CantReach)
    }

    /** What was asked of his diary, in order; the ones that fail are [refused], the first of it first. */
    val changes = mutableListOf<Any>()
    val refused = mutableListOf<MealFailure?>()
    var holdChange: CompletableDeferred<Unit>? = null
    /** The days the calendar asked for, and why it gets no answer. Its days are those of [days], without their meals. */
    val calendars = mutableListOf<Pair<LocalDate, LocalDate>>()
    var calendarFailure: MealFailure? = null
    var holdCalendar: CompletableDeferred<Unit>? = null
    override suspend fun days(from: LocalDate, to: LocalDate): Map<LocalDate, DayFood> {
        calendars += from to to
        calendarFailure?.let { throw MealException(it) }
        val answer = days.filterKeys { it in from..to }.mapValues { it.value.copy(meals = emptyList()) }
        holdCalendar?.let { withContext(Job()) { it.await() } }
        // The real one hands nothing to a call that was canceled.
        currentCoroutineContext().ensureActive()
        return answer
    }
    override suspend fun correct(food: DiaryFood) = change(food)
    /** [row] of [day] to [mealtime], null for its own, on the day [to]. */
    data class Move(val row: DiaryRow, val day: LocalDate, val mealtime: Mealtime?, val to: LocalDate = day)
    override suspend fun move(row: DiaryRow, meal: DiaryMeal, day: LocalDate, mealtime: Mealtime?, to: LocalDate) = change(Move(row, day, mealtime, to))
    override suspend fun time(row: DiaryRow, time: LocalTime) = change("${row.id} at $time")
    override suspend fun delete(row: DiaryRow) = change("delete ${row.id}")
    override suspend fun delete(food: DiaryFood, of: DiaryRow) = change("delete ${food.id} of ${of.id}")
    private suspend fun change(what: Any) {
        changes += what
        holdChange?.await()
        refused.removeFirstOrNull()?.let { throw MealException(it) }
        written++
    }

    override fun disconnect() {
        account = MealAccount.NotConnected()
    }

    override suspend fun estimate(words: String, brand: String?): Meal {
        asked += words
        brands += brand
        answer()
        holds[words]?.await()
        failures[words]?.let { throw MealException(it) }
        return estimates[words] ?: meal
    }

    /** What the food databases list, by the words. */
    val databases = mutableMapOf<String, List<Listed>>()
    override suspend fun listed(words: String): List<Listed> {
        failure?.let { throw MealException(it) }
        return databases[words].orEmpty()
    }

    override suspend fun past(nowMs: Long, kept: List<PastMeal>): Past {
        holdLists?.await()
        return Past(past, pastFailure, eatenFoods)
    }

    override suspend fun foods(words: String): List<Meal> {
        searched += words
        val found = foods
        holdLists?.await()
        return found
    }

    override suspend fun library(): Library {
        holdLists?.await()
        libraryFailure?.let { throw MealException(it) }
        return Library(library, branded)
    }

    override suspend fun recipes(): Recipes {
        holdLists?.await()
        recipesFailure?.let { throw MealException(it) }
        return Recipes(recipes, incomplete)
    }

    override suspend fun product(digits: String): Product {
        lookedUp += digits
        answer()
        return products[digits] ?: throw MealException(MealFailure.NotFound)
    }

    /** SparkyFitness lists a day's meals without their ids. */
    var noIds = false

    override suspend fun saved(meal: Meal, atMs: Long): SparkyFitness.Kept? {
        answer()
        return id(meal, atMs)?.let { SparkyFitness.Kept(it.takeIf { !noIds }) }
    }

    /** The first meal it has is "d1". */
    private fun id(meal: Meal, atMs: Long) = diary.indexOf(meal to atMs).takeIf { it >= 0 }?.let { "d${it + 1}" }

    /** What the phone keeps of his meals. */
    val lines = mutableListOf<MealLine>()
    override fun record(line: MealLine) { lines += line }
    inline fun <reified T : MealLine> lines() = lines.filterIsInstance<T>()

    override suspend fun save(meal: Meal, atMs: Long, mealtime: Mealtime): String? {
        saved += meal to atMs
        mealtimes += mealtime
        if (keepsAnyway) diary += meal to atMs
        if (failure == MealFailure.NoLows) hasLows = false
        answer()
        if (!keepsAnyway) diary += meal to atMs
        written++
        return id(meal, atMs)
    }

    private suspend fun answer() {
        hold?.await()
        failure?.let { throw MealException(it) }
    }

    companion object {
        val SKITTLES = Candy("Skittles", 0.9, 3.75, id = "sk")
        val CANDIES = listOf(SKITTLES, Candy("Starburst", 4.0, 20.0, id = "st"), Candy("Glucose tablets", 4.0, 15.0, id = "gl"))
        private fun found(name: String, size: Double, unit: String, carbs: Double?, calories: Double?) = Found(name, size, unit, carbs, calories, 0.0, 0.0, KnownFood("f $name", "v"))
        val BANANAS = listOf(found("Banana", 1.0, "medium", 27.0, 105.0), found("Banana bread", 1.0, "slice", 33.0, 196.0), found("Banana chips", 30.0, "g", 17.0, 156.0), found("Banana leaf", 1.0, "leaf", null, null))
        val SOUR = listOf(found("Sour Patch Kids", 30.0, "g", 24.0, 100.0), found("Sour Patch Watermelon", 7.0, "pieces", 25.0, 110.0), found("Sour Patch Mini", 30.0, "g", null, null))
        val FEAST = Meal("Party Platter", listOf(food("Party platter", "1 platter", 6400, 1010, 180, 190)))
        const val WORDS = "cup of rice, a grilled chicken thigh with teriyaki, some broccoli"
        private fun food(name: String, portion: String, calories: Int, carbs: Int, protein: Int, fat: Int, unsure: Boolean = false) = Ingredient(name, portion, 100.0, Macros(calories, carbs, protein, fat), unsure)

        val BOWL = Meal("Chicken Rice Bowl", listOf(
            food("White rice, cooked", "1 cup", 205, 45, 4, 0), food("Grilled chicken thigh", "1 medium", 210, 0, 26, 11),
            food("Teriyaki sauce", "2 tbsp", 48, 9, 2, 0, unsure = true), food("Steamed broccoli", "1 cup", 55, 8, 4, 1),
        ))
        val DINNER = Meal("Teriyaki Chicken Dinner", listOf(food("Homemade sourdough grilled cheese sandwich", "1 sandwich, about 2 slices of bread and butter", 1180, 112, 38, 64)) + BOWL.ingredients + listOf(
            food("Miso soup", "1 bowl", 84, 8, 6, 3), food("Edamame", "1/2 cup", 94, 7, 9, 4), food("Pickled ginger", "1 tbsp", 8, 2, 0, 0), food("Green tea with honey", "1 mug", 64, 17, 0, 0, unsure = true),
        ))
        /** Everyday meals, the last eaten first; the fake phone's day is [today]. */
        fun eaten(today: LocalDate) = listOf(
            PastMeal("p1", LATTE, today.minusDays(1), "breakfast", LocalTime.of(8, 5)),
            PastMeal("p2", BOWL, today.minusDays(1), "lunch", LocalTime.of(12, 40)),
            PastMeal("p3", LATTE, today.minusDays(2), "breakfast", LocalTime.of(7, 50)),
            PastMeal("p4", Meal("Turkey Sandwich", listOf(food("Turkey sandwich", "180 g", 390, 41, 26, 13))), today.minusDays(3), "lunch", LocalTime.of(12, 15)),
            PastMeal("p5", Meal("Oatmeal with Banana", listOf(food("Oatmeal", "240 g", 158, 27, 6, 3), food("Banana", "118 g", 105, 27, 1, 0))), today.minusDays(4), "breakfast", LocalTime.of(8, 20)),
            PastMeal("p6", Meal("Spaghetti Bolognese", listOf(food("Spaghetti bolognese", "400 g", 560, 72, 28, 17))), today.minusDays(9), "dinner", LocalTime.of(19, 10)),
        )
        /** The model named it otherwise than he did. */
        val LATTE = Meal("Milk Coffee", listOf(
            Ingredient("Whole milk", "240 g", 240.0, Macros(146, 12, 8, 8)), Ingredient("Espresso", "60 g", 60.0, Macros(5, 1, 0, 0)),
        ), words = "iced latte")
        val OAT_MILK = Meal("Oat Milk", listOf(food("Oat Milk", "100 g", 48, 7, 1, 2)))
        val BANANA = Meal("Banana", listOf(food("Banana", "1 medium", 105, 27, 1, 0)))
        val EGGS = Meal("Scrambled Eggs", listOf(food("Scrambled eggs", "2 large", 180, 2, 12, 13)))
        const val BAR_CODE = "0012345678905"
        const val BITES_CODE = "12345670"
        const val OATS_CODE = "10012345678902"
        const val NOBODYS_CODE = "012345678905"
        val BAR = Product("Oat crunch bar", 1.0, "bar", 1.0, listOf(190.0, 29.0, 3.0, 7.0), weighs = Measure(40.0, "g"))
        /** One with no carbs listed, and one with no serving size, whose figures are for 100 g. */
        val BITES = Product("Granola bites", 30.0, "g", 30.0, listOf(140.0, null, 3.0, 6.0))
        val OATS = Product("Rolled oats", 100.0, "g", null, listOf(380.0, 60.0, 13.0, 7.0))
        const val BREAD_CODE = "0099999999990"
        /** Its label counts slices, two to a serving. */
        val BREAD = Product("Sourdough bread", 2.0, "slices", 2.0, listOf(220.0, 42.0, 8.0, 2.0))

        /** His recipes, the last entered [days] ago each: the whole of the first has 104 g of carbs, a serving of the third 28 g. */
        fun cooked(today: LocalDate, zone: ZoneId) = listOf(
            recipe("Roasted sweet potatoes", 1.0, today.minusDays(1), zone, "Sweet potatoes" to Macros(448, 104, 8, 2), "Olive oil" to Macros(120, 0, 0, 14)),
            recipe("Potato soup", 1.0, today.minusDays(3), zone, "Potatoes" to Macros(1088, 200, 30, 20), "Cream" to Macros(400, 16, 10, 36)),
            recipe("Lentil soup", 6.0, today.minusDays(3), zone, "Lentils" to Macros(1140, 168, 72, 18)),
            recipe("Banana muffins", 12.0, today.minusDays(4), zone, "Muffin batter" to Macros(2400, 360, 48, 84)),
            recipe("Chili", 1.0, today.minusDays(5), zone, "Beans and beef" to Macros(1800, 160, 120, 70)),
            recipe("Granola", 10.0, today.minusDays(6), zone, "Oats and nuts" to Macros(2500, 300, 60, 120)),
            recipe("Pasta sauce", 1.0, today.minusDays(6), zone, "Tomatoes" to Macros(400, 60, 12, 14)),
            recipe("Apple pie", 8.0, today.minusDays(8), zone, "Apples and crust" to Macros(2800, 400, 24, 120)),
        ).mapIndexed { i, r -> r.copy(entered = r.entered.minusSeconds(60L * i)) }
        private fun recipe(name: String, servings: Double, day: LocalDate, zone: ZoneId, vararg foods: Pair<String, Macros>) =
            Recipe(name, foods.map { (food, figures) -> Ingredient(food, "500 g", 500.0, figures) }, servings, day.atTime(18, 0).atZone(zone).toInstant())

        /** Ten lunches, the last eaten first, as docs/design/meal.md draws them. */
        fun lunches(today: LocalDate): List<PastMeal> {
            val sandwich = Meal("Turkey sandwich", listOf(cup("Sourdough bread", 2.0, "slices", 220, 42, 8, 2), cup("Turkey breast", 4.0, "oz", 118, 2, 24, 1)))
            val chicken = Meal("Chicken rice bowl", BOWL.ingredients)
            val burger = Meal("Burger and fries", listOf(food("Cheeseburger", "1 burger", 540, 40, 28, 29), food("Fries", "1/2 order", 180, 24, 2, 8)), words = "burger, half the sweet potato fries")
            return listOf(LUNCH, sandwich, chicken, burger, chicken, EGGS, chicken, BANANA, chicken, OAT_MILK).mapIndexed { i, it -> PastMeal("l$i", it, today.minusDays(i + 1L), "lunch", LocalTime.of(12, 30)) }
        }
        private fun cup(name: String, amount: Double, unit: String, calories: Int, carbs: Int, protein: Int, fat: Int) = Ingredient(name, Ingredient.portion(amount, unit), amount, Macros(calories, carbs, protein, fat), unit = unit)
        val LUNCH = Meal("Turkey, rice, sweet potatoes, tomatoes", listOf(
            cup("Sweet potatoes", 150.0, "g", 135, 26, 3, 0), cup("Brown rice", 0.5, "cup", 109, 23, 2, 1), cup("Turkey breast", 4.0, "oz", 118, 2, 24, 1), cup("Cherry tomatoes", 50.0, "g", 9, 2, 0, 0),
        ))
        val ZUCCHINI = Meal("Grilled zucchini", listOf(food("Grilled zucchini", "150 g", 32, 5, 2, 1)))
        val TACOS = Meal("Taco night", listOf(
            food("Beef tacos", "2 tacos", 380, 30, 20, 20), food("Black beans", "1/2 cup", 114, 20, 8, 0), food("Mexican rice", "1/2 cup", 130, 24, 3, 3), food("Tortilla chips", "1 oz", 140, 19, 2, 7),
            food("Guacamole", "2 tbsp", 45, 2, 1, 4), food("Salsa", "2 tbsp", 10, 2, 0, 0), food("Beer", "12 oz", 153, 13, 2, 0),
        ))
        /** A saved food, kept per 100 g: 230 g of it has 55 g of carbs. */
        val DELUXE = Ingredient("Spicy deluxe", "100 g", 100.0, Macros(240, 24, 14, 11), known = KnownFood("f deluxe", "v deluxe", earlier = true), brand = "Burger Barn")
        /** Half of a medium fry that FatSecret lists, 43 g of carbs in one. */
        val FRY = Looked.There(Ingredient("Medium fry", "1 medium", 1.0, Macros(330, 43, 4, 16), unit = "medium", brand = "Burger Barn", whole = 1.0), "FatSecret")
        val HALF_FRY = FRY.copy(food = FRY.food.scaled(0.5))
        /** Tacos of a restaurant that publishes no figures. */
        val TACO_SOURCES = listOf(
            Source("Casa Luna dinner menu", "https://www.casaluna.example/dinner", "What is in the dish"), Source("Baja fish taco, 1 taco", "https://tacofacts.example/baja", "Carbs of a similar taco"),
        )
        val FISH_TACOS = Looked.Web(Ingredient("Fish tacos", "1 order of 3 tacos", 3.0, Macros(640, 58, 31, 30), unit = "tacos", brand = "Casa Luna", estimated = true, whole = 3.0), TACO_SOURCES)
        /** Two dishes of that restaurant that "fish tacos" fits. */
        val WHICH_TACOS = Looked.Which(listOf(
            FISH_TACOS.copy(food = FISH_TACOS.food.copy(name = "Baja fish tacos", portion = "3 tacos"), about = "Battered cod, slaw"),
            Looked.Web(Ingredient("Grilled fish tacos", "3 tacos", 3.0, Macros(480, 39, 34, 18), unit = "tacos", brand = "Casa Luna", estimated = true, whole = 3.0), TACO_SOURCES.take(1), "Mahi, mango salsa"),
        ), bySize = false)
        val COOKIE = Meal("Chocolate Chip Cookie", listOf(food("Chocolate chip cookie", "1 large", 220, 28, 2, 11)))
    }
}
