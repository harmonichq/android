package com.harmonichq.meals

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import kotlin.math.abs
import kotlin.math.floor

/** Something he says how much of by a count: a share or the servings of a [Recipe], or what a [Product]'s label counts. */
sealed interface Countable {
    val name: String

    /** What he counts, as it is saved: "recipe" for a share of one, "serving", or a label's own, such as "slices". */
    val counts: String

    /** [count] of it as eaten, worked out from figures that are not rounded, or null when there is not that much of it, or its figures are not known. */
    fun of(count: Double): Ingredient?
}

/**
 * A recipe of his own: [foods] are all that went in, which makes [servings]. One that was not split makes 1, the whole batch, and he has a share
 * of it. [entered] is when he put it in SparkyFitness, which does not say when it was cooked.
 */
data class Recipe(override val name: String, val foods: List<Ingredient>, val servings: Double, val entered: Instant) : Countable {
    override val counts get() = if (servings == 1.0) Ingredient.RECIPE else Ingredient.SERVING

    override fun of(count: Double): Ingredient? = if (count > 0 && count <= servings) whole.scaled(count) else null

    /** All of it as one food. A nutrient that not every food lists is not known of the whole. */
    private val whole: Ingredient get() {
        val exact = foods.map { it.exact }.reduce(Exact::plus)
        return Ingredient(name, Ingredient.portion(servings, counts), servings, exact.shown, others = foods.othersOfAll(), unit = counts, exact = exact, estimated = foods.any { it.estimated })
    }
}

/** The nutrients that every one of them lists, each added up. */
internal fun List<Ingredient>.othersOfAll() = map { it.others.keys }.reduce(Set<String>::intersect).associateWith { n -> sumOf { it.others.getValue(n) } }

/** His own recipes: those that can be worked out [whole], and the names of those that cannot, of which a share would be of the wrong whole. */
data class Recipes(val whole: List<Recipe> = emptyList(), val incomplete: List<String> = emptyList())

/** An amount he typed: a fraction, a mixed number or a decimal, such as 1/6, 1 1/2 or 0.75. Null for anything else, and for none at all. */
fun amount(typed: String): Double? {
    val text = typed.trim()
    val read = if (DECIMAL.matches(text)) text.toDouble() else FRACTION.matchEntire(text)?.let {
        val (whole, over, under) = it.destructured
        // "1 3/2" is a slip of a key.
        if (under.toInt() == 0 || whole.isNotEmpty() && over.toInt() >= under.toInt()) null else (whole.toIntOrNull() ?: 0) + over.toDouble() / under.toInt()
    }
    return read?.takeIf { it > 0 }
}

private val DECIMAL = Regex("[0-9]{1,3}(\\.[0-9]{1,3})?|\\.[0-9]{1,3}")
private val FRACTION = Regex("(?:([0-9]{1,3}) +)?([0-9]{1,3})/([0-9]{1,3})")

/** [amount] as he would say it: "1/8", "1 1/2", or "0.37" where it is no simple fraction. */
fun fraction(amount: Double): String {
    val whole = floor(amount + NEAR).toInt()
    val rest = amount - whole
    if (abs(rest) < NEAR) return "$whole"
    val under = UNDER.find { abs(rest - Math.round(rest * it).toDouble() / it) < NEAR } ?: return BigDecimal(amount).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    return (if (whole > 0) "$whole " else "") + "${Math.round(rest * under)}/$under"
}

private val UNDER = (2..12) + 16
/** Less than any two amounts he can type are apart. */
private const val NEAR = 0.0005

/** "1/8 of the recipe", or all of it. */
internal fun share(amount: Double) = if (amount == 1.0) "Whole recipe" else "${fraction(amount)} of the recipe"

/** "1/2 slice", "1 1/2 slices": [amount] of a label's [unit], which may say one or more of it. */
fun counted(amount: Double, unit: String) = "${fraction(amount)} ${if (amount > 1) several(unit) else one(unit)}"

/** One of a label's [unit]: "slice" for "slices". */
fun one(unit: String) = if (unit.endsWith("s") && !unit.endsWith("ss") && unit !in SHORT) unit.dropLast(1) else unit

/** More than one: "slices" for "slice". */
fun several(unit: String) = when {
    unit in SHORT || unit.endsWith("s") && !unit.endsWith("ss") || !unit.last().isLetter() -> unit
    listOf("ss", "ch", "sh", "x").any(unit::endsWith) -> unit + "es"
    else -> unit + "s"
}

/** Measures are the same for one and for more. */
private val SHORT = setOf("oz", "fl oz", "lb", "kg", "mg", "l", "cl", "dl", "tbsp", "tsp", "pcs")
