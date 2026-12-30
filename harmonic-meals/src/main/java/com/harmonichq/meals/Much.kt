package com.harmonichq.meals

import java.text.Normalizer

/**
 * How much of a past meal or a recipe he has: [words] are his own, and [counts] is what Claude takes them to count. The app reads the words.
 * Any it cannot read in full are no amount: each function is then null.
 */
data class Much(val words: String, val counts: Counts) {
    enum class Counts {
        Servings,
        /** Of the whole of it. */
        Share,
        /** A weight, a volume or a count of something, by its unit. */
        Measure,
    }

    /** The count for [Recipe.of]. What a recipe weighs is not known. */
    fun of(recipe: Recipe): Double? = when (counts) {
        Counts.Servings -> servings
        Counts.Share -> share?.let { it * recipe.servings }
        Counts.Measure -> null
    }

    /** All [foods] of what he ate, in this amount. Only a share can be of more than one, and any other has to be in that food's own unit. */
    fun of(foods: List<Ingredient>): List<Ingredient>? {
        if (counts == Counts.Share) return share?.let { by -> foods.map { it.scaled(it.amount * by) } }
        val food = foods.singleOrNull() ?: return null
        val amount = if (counts == Counts.Measure) measured(food.unit) else servings.takeIf { food.unit == Ingredient.SERVING }
        return amount?.let { listOf(food.scaled(it)) }
    }

    /** Less than the whole, or 100%. "1" is none: "1 of the muffins" is not all of them. */
    private val share: Double? get() {
        val said = figures(words).replace(OF_IT, "")
        PERCENT.matchEntire(said)?.let { percent -> return amount(percent.groupValues[1])?.div(100)?.takeIf { it <= 1 } }
        return amount(said.removePrefix("a "))?.takeIf { it < 1 }
    }

    private val servings get() = measured(Ingredient.SERVING) ?: amount(figures(words).removeSuffix(" of"))

    /** How many [unit] the words say, or null when they say another unit or none. */
    private fun measured(unit: String): Double? {
        if (unit.isBlank()) return null
        val its = unit.lowercase()
        val said = figures(words).removeSuffix(" of")
        val names = setOf(its, one(its), several(its)) + SAME.find { its in it }.orEmpty()
        val name = names.filter { said.endsWith(it) && said.dropLast(it.length).lastOrNull()?.isLetter() != true }.maxByOrNull { it.length } ?: return null
        val number = said.dropLast(name.length).trim()
        return if (number == "a" || number == "an") 1.0 else amount(number.removePrefix("a ").replace(OF_A, ""))
    }

    private companion object {
        val OF_IT = Regex("( of)?( the| a)?( whole)?( recipe| batch)?$")
        val OF_A = Regex("( of)?( an?)?$")
        val PERCENT = Regex("([0-9.]+) ?(?:%|percent|per cent)")
        /** Units he may write in more than one way. */
        val SAME = listOf(setOf("g", "gram", "grams"), setOf("oz", "ounce", "ounces"), setOf("tbsp", "tablespoon", "tablespoons"), setOf("tsp", "teaspoon", "teaspoons"))
    }
}

private val NUMBERS = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve").mapIndexed { i, name -> name to i + 1 }.toMap()
private val PARTS = mapOf("half" to 2, "halves" to 2, "third" to 3, "quarter" to 4, "fourth" to 4, "fifth" to 5, "sixth" to 6, "seventh" to 7, "eighth" to 8, "ninth" to 9, "tenth" to 10, "twelfth" to 12, "sixteenth" to 16)
    .flatMap { (name, under) -> listOf(name to under, name + "s" to under) }.toMap()
private val PART = Regex("(?:\\b([0-9]+) |\\ban? )?\\b(${PARTS.keys.sortedByDescending { it.length }.joinToString("|")})\\b")

/** [words] with their numbers in figures, as [amount] reads them: "one and a half" is 1 1/2, "two-thirds" is 2/3, and "1½" is 1 1/2. */
private fun figures(words: String) = marked(words.lowercase()).replace(Regex("(?<=[a-z0-9])-(?=[a-z0-9])"), " ")
    .replace(Regex("[a-z]+")) { NUMBERS[it.value]?.toString() ?: it.value }
    .replace(PART) { "${it.groupValues[1].ifEmpty { "1" }}/${PARTS[it.groupValues[2]]}" }
    .replace(Regex("([0-9]) and ([0-9]+/)"), "$1 $2")
    // "1/8th".
    .replace(Regex("(/[0-9]+)(?:th|rd|nd)s?\\b"), "$1")
    .replace(Regex("\\s+"), " ").replace(Regex(" ?/ ?"), "/").trim()

/** "1 1/2" for "1½": a sign for a fraction is one of its own to nobody else here. */
private fun marked(text: String) = text.map { if (it.category == CharCategory.OTHER_NUMBER) " " + Normalizer.normalize("$it", Normalizer.Form.NFKC).replace('\u2044', '/') else "$it" }.joinToString("").trim()

/**
 * Whether [some] stands in [words], both without capitals, and cuts no longer number of his wherever it does: "1/2" cuts "1 1/2", "third" cuts "two thirds", and
 * "zucchini" cuts "150 g zucchini". Of an [amount] it is also cut when more of one goes on around it, as in "a serving and a half", "all but a quarter" or "a quarter less".
 */
internal fun stands(some: String, words: String, amount: Boolean): Boolean {
    val it = marked(some).ifEmpty { return false }
    val text = marked(words)
    val places = generateSequence(text.indexOf(it)) { at -> text.indexOf(it, at + 1) }.takeWhile { at -> at >= 0 }.toList()
    return places.isNotEmpty() && places.none { at -> cut(text.substring(0, at), text.substring(at + it.length), amount) }
}

private fun cut(before: String, after: String, amount: Boolean): Boolean {
    if (RUNS_IN.containsMatchIn(before) || RUNS_ON.containsMatchIn(after)) return true
    val ahead = before.split(GAP).filter { it.isNotEmpty() }.dropLastWhile { it in LITTLE || !amount && it in LINKS }
    // Of a new food the amount can be a word off: "80 g quinoa".
    if (ahead.lastOrNull() in LINKS || ahead.takeLast(if (amount) 1 else 2).any(::number)) return true
    val rest = after.split(GAP).filter { it.isNotEmpty() }
    val next = (if (amount) rest.dropWhile { it in LITTLE || it in LINKS } else rest).firstOrNull()?.trimEnd(*STOPS)
    return !next.isNullOrEmpty() && (number(next) || amount && next in MORE)
}

private fun number(word: String) = word.first().isDigit() && word.last() !in STOPS || word in NUMBERS || word in PARTS || word in OTHER_NUMBERS

/** A letter, a digit or a stroke right beside it, or a point between two digits. */
private val RUNS_IN = Regex("[\\p{L}\\p{N}/]$|[0-9][.,:]$")
private val RUNS_ON = Regex("^[\\p{L}\\p{N}/%]|^[.,:][0-9]")
private val GAP = Regex("[\\s()-]+")
private val STOPS = charArrayOf(',', '.', ';', ':', '!', '?')
private val LITTLE = setOf("a", "an", "of")
/** What carries an amount on, or takes it from another. */
private val LINKS = setOf("and", "/", "&", "+", "plus", "or", "to", "but", "minus", "except", "without")
private val MORE = setOf("more", "less", "fewer", "extra")
private val OTHER_NUMBERS = setOf(
    "zero", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety",
    "hundred", "thousand", "dozen", "couple", "point", "percent", "per", "%", "twice", "double", "triple",
)
