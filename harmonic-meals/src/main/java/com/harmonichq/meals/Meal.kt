package com.harmonichq.meals

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt

/** Calories in kcal, and grams of carbs, protein and fat, whole as he sees and approves them. */
data class Macros(val calories: Int, val carbs: Int, val protein: Int, val fat: Int) {
    operator fun plus(o: Macros) = Macros(calories + o.calories, carbs + o.carbs, protein + o.protein, fat + o.fat)

    companion object {
        val ZERO = Macros(0, 0, 0, 0)
    }
}

/** The four figures as SparkyFitness has them, not rounded, so that another amount of a food is worked out from what it is. */
data class Exact(val calories: Double, val carbs: Double, val protein: Double, val fat: Double) {
    operator fun plus(o: Exact) = Exact(calories + o.calories, carbs + o.carbs, protein + o.protein, fat + o.fat)
    operator fun times(by: Double) = Exact(calories * by, carbs * by, protein * by, fat * by)

    val shown get() = Macros(calories.roundToInt(), carbs.roundToInt(), protein.roundToInt(), fat.roundToInt())

    /** Without what a double leaves over: 12.5 taken times 1/3 and then 3 is 12.5 again, and 13 g. */
    internal val even get() = Exact(even(calories), even(carbs), even(protein), even(fat))
    private fun even(figure: Double) = (Math.round(figure * 1e6) / 1e6).takeIf { abs(it - figure) < 1e-9 } ?: figure

    /** Whether [o] is the same but for how the two were worked out. */
    internal fun near(o: Exact) = listOf(calories - o.calories, carbs - o.carbs, protein - o.protein, fat - o.fat).all { abs(it) < 0.01 }
}

/**
 * A food SparkyFitness already has, by its ids there. [earlier]: the figures were read from the diary or a search, and the food may have changed since.
 * [corrected]: he changed a figure of it, which the food gets when the meal is saved.
 */
data class KnownFood(val foodId: String, val variantId: String, val earlier: Boolean = false, val corrected: Boolean = false)

/** So much of a unit. */
data class Measure(val amount: Double, val unit: String)

/**
 * One ingredient as eaten: [portion] in words, [amount] in [unit], its [macros]. [unsure] is the model's own low
 * confidence. [others] are its other nutrients by SparkyFitness's names, for the diary only. [known] is the food
 * in SparkyFitness that [macros] come from, or that he corrects with them. [exact] is [macros] before rounding.
 * [weighs] is what [amount] comes to, when it is counted and the label gives both: 1 bar, 40 g. [brand] is the restaurant or maker, when he or the food names one.
 * [estimated]: the figures are a model's, or it cannot be told that they are not. SparkyFitness marks a food saved with it as an estimate. [whole] is the [amount] of one serving or order, by which a new food is saved.
 */
data class Ingredient(
    val name: String,
    val portion: String,
    val amount: Double,
    val macros: Macros,
    val unsure: Boolean = false,
    val others: Map<String, Double> = emptyMap(),
    val known: KnownFood? = null,
    val unit: String = GRAMS,
    val exact: Exact = macros.run { Exact(calories.toDouble(), carbs.toDouble(), protein.toDouble(), fat.toDouble()) },
    val weighs: Measure? = null,
    val brand: String? = null,
    val estimated: Boolean = false,
    val whole: Double? = null,
) {
    /** With the figures he typed, which correct the food they came from and are no estimate. One he left alone stays as exact as it was. */
    fun with(typed: Macros): Ingredient {
        if (typed == macros) return this
        fun figure(typed: Int, shown: Int, exact: Double) = if (typed == shown) exact else typed.toDouble()
        val kept = Exact(
            figure(typed.calories, macros.calories, exact.calories), figure(typed.carbs, macros.carbs, exact.carbs),
            figure(typed.protein, macros.protein, exact.protein), figure(typed.fat, macros.fat, exact.fat),
        )
        return copy(macros = typed, unsure = false, estimated = false, known = known?.copy(corrected = true), exact = kept)
    }

    /** Under the [name] he gave it. SparkyFitness logs a food of its own by that food's name, so this is no longer one. */
    fun named(name: String) = if (name == this.name) this else copy(name = name, known = null)

    /** [amount] of the same food instead: every figure goes with it. */
    fun scaled(amount: Double) = scaled(amount, amount / this.amount)

    /** [by] times what he had of it. With no amount it has none after either, and its [portion] would no longer be true. */
    operator fun times(by: Double) = (if (amount > 0) scaled(amount * by, by) else scaled(0.0, by).copy(portion = "")).run { exact.even.let { copy(macros = it.shown, exact = it) } }

    private fun scaled(amount: Double, by: Double): Ingredient {
        val exact = exact * by
        val weighs = weighs?.run { copy(amount = this.amount * by) }
        return copy(portion = portion(amount, unit, weighs), amount = amount, macros = exact.shown, others = others.mapValues { it.value * by }, exact = exact, weighs = weighs)
    }

    companion object {
        const val GRAMS = "g"
        const val SERVING = "serving"
        /** All of a recipe that was not split into servings. */
        const val RECIPE = "recipe"

        /** An amount as he reads it: "150 g", "0.5 cup", "1 bar, 40 g", "1/8 of the recipe", "1 1/2 servings". */
        fun portion(amount: Double, unit: String, weighs: Measure? = null): String =
            when (unit) { RECIPE -> share(amount); SERVING -> counted(amount, unit); else -> "${number(amount)} $unit" } + weighs?.let { ", " + portion(it.amount, it.unit) }.orEmpty()

        /** To two decimals, with none that say nothing. */
        fun number(amount: Double): String = BigDecimal(amount).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }
}

/**
 * A packaged food, by its barcode: calories, and grams of carbs, protein and fat, for [per] [unit] of it, each null when it is
 * not listed. [serving] is one serving in [unit], null when the product states none. [known] is the food, when it is one of his.
 * [weighs] is what [per] comes to, when [unit] is counted. [estimated]: as an [Ingredient]'s.
 */
data class Product(
    override val name: String,
    val per: Double,
    val unit: String,
    val serving: Double?,
    val figures: List<Double?>,
    val others: Map<String, Double> = emptyMap(),
    val known: KnownFood? = null,
    val weighs: Measure? = null,
    val estimated: Boolean = false,
) : Countable {
    /** What its label counts, or its servings when that is only a weight or a volume. */
    override val counts get() = if (measured) Ingredient.SERVING else unit
    private val measured get() = unit.lowercase() in setOf(Ingredient.GRAMS, "ml")

    override fun of(count: Double): Ingredient? {
        if (lacks != null || count <= 0) return null
        if (!measured) return worded(basis.scaled(count))
        val some = basis.scaled(count * serving!!)
        return some.copy(portion = "${counted(count, counts)}, ${some.portion}")
    }

    /** [some] of it with its amount in the label's own words: "2 slices", "1 bar, 40 g". One in g or ml says that alone. */
    fun worded(some: Ingredient) =
        if (measured) some else some.copy(portion = counted(some.amount, unit) + some.weighs?.let { ", " + Ingredient.portion(it.amount, it.unit) }.orEmpty())

    /** What keeps it from having figures by a count, the carbs first. */
    val lacks: MealFailure? get() = when {
        figures[1] == null -> MealFailure.NoCarbs
        figures[0] == null -> MealFailure.NoCalories
        figures[2] == null -> MealFailure.NoProtein
        figures[3] == null -> MealFailure.NoFat
        serving == null -> MealFailure.NoAmount
        else -> null
    }

    /**
     * What another amount is worked out from. It has 0 for a figure that is not listed, so it is for no one to see or save
     * without asking [figures] first.
     */
    val basis: Ingredient get() {
        val (calories, carbs, protein, fat) = figures.map { it ?: 0.0 }
        val exact = Exact(calories, carbs, protein, fat)
        return Ingredient(name, Ingredient.portion(per, unit, weighs), per, exact.shown, others = others, known = known.takeIf { null !in figures }, unit = unit, exact = exact, weighs = weighs, estimated = estimated)
    }
}

/**
 * A meal and its ingredients. Its [total] is always the sum of the figures shown, never the model's own total.
 * [words] are the ones he described it with, which the diary keeps, so that the same words find it again.
 */
data class Meal(val name: String, val ingredients: List<Ingredient>, val words: String = "") {
    val total: Macros get() = ingredients.fold(Macros.ZERO) { sum, i -> sum + i.macros }

    /**
     * All of an estimate as the one food he [called] it: its figures are the [total], so its carbs are those of the [ingredients] as shown. A nutrient that
     * not every ingredient lists is not known of the whole, nor is a brand that not all of them have. A single ingredient is itself under his name, and still a food of his when that is its name.
     */
    fun asOne(called: String): Ingredient {
        val name = called.replaceFirstChar(Char::uppercase)
        ingredients.singleOrNull()?.let { return if (it.name.equals(name, ignoreCase = true)) it else it.named(name) }
        return Ingredient(name, "", ingredients.sumOf { it.amount }, total, unsure = ingredients.any { it.unsure }, others = ingredients.othersOfAll(), brand = ingredients.map { it.brand }.distinct().singleOrNull(), estimated = ingredients.any { it.estimated })
    }
}

/**
 * [meal] as his diary has it on [day], at [time] if it says. [type] is its meal there, such as "lunch", and [id] SparkyFitness's own.
 * [partly]: he had more that day at that mealtime, which is not offered since a figure or a name of it is missing.
 */
data class PastMeal(val id: String, val meal: Meal, val day: LocalDate, val type: String, val time: LocalTime? = null, val partly: Boolean = false)

/** The meals of a day in his diary: [type] is SparkyFitness's name for one. He reads its own name here, or [words]. */
enum class Mealtime(val type: String, words: String? = null) {
    Breakfast("breakfast"),
    Lunch("lunch"),
    Dinner("dinner"),
    Snack("snacks"),
    /** The category he made himself for lows (#427), whatever else its name there has. */
    BloodSugar("blood sugar", "Blood sugar");

    val words = words ?: name

    /** Whether what the diary has as [type] is this. */
    fun has(type: String) = if (this == BloodSugar) type.contains(this.type, ignoreCase = true) else type == this.type

    companion object {
        /** The one a time of day falls in. */
        fun at(time: LocalTime) = when (time.hour) {
            in 4..10 -> Breakfast
            in 11..15 -> Lunch
            in 16..21 -> Dinner
            else -> Snack
        }
    }
}

/** [meals] he has eaten, the last first, and the [failure] that kept some from being read. [foods] are the ids of all the foods he had in them, and in those left out for a missing figure. */
data class Past(val meals: List<PastMeal>, val failure: MealFailure? = null, val foods: Set<String> = emptySet())

/** The foods he has saved: [own], and those typed in there with a [branded] restaurant or maker. He can have many under one restaurant, and nothing there tells a restaurant's dish from a food he typed in himself (#471). */
data class Library(val own: List<Ingredient> = emptyList(), val branded: List<Ingredient> = emptyList()) {
    /** All of the restaurant or maker [brand]. */
    fun of(brand: String) = (own + branded).filter { it.brand.equals(brand, ignoreCase = true) }
}

/** Why SparkyFitness, or Claude, did not do what was asked, in the words the screens show. */
enum class MealFailure(val words: String) {
    CantReach("Can't reach SparkyFitness"),
    KeyRefused("API key refused"),
    ReadOnlyKey("API key is read-only"),
    NoModel("No AI provider set up in SparkyFitness"),
    TooSlow("SparkyFitness took too long"),
    NoFood("No food found"),
    NotFound("Not found"),
    NoCarbs("No carbs listed"),
    NoCalories("No calories listed"),
    NoProtein("No protein listed"),
    NoFat("No fat listed"),
    NoAmount("No amount"),
    NoLows("No Blood sugar meal there"),
    CantReachClaude("Can't reach Claude"),
    ClaudeRefusedKey("Claude refused the key"),
    NothingFound("Nothing found on the web"),
    NoWebSearch("Web search is off in the Claude Console"),
    Failed("SparkyFitness couldn't do it"),
}

/** Carries only [failure]: never the address, the key or what the server said, since exceptions reach logs. */
open class MealException(val failure: MealFailure) : Exception(failure.name)
