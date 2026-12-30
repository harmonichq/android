package com.harmonichq.meals

import java.text.Normalizer
import java.time.DayOfWeek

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
/** "Two 1/4 servings" are two of them and not 2 1/4, which he would write in figures or with "and". */
private val SOME_OF_A_PART = NUMBERS.keys.joinToString("|").let { Regex("\\b(?:$it)\\s+[0-9]+\\s*/|\\b(?:$it|[0-9]+)\\s+(?:$it|an?)\\s+(?:${PARTS.keys.joinToString("|")})\\b") }

/** [words] with their numbers in figures, as [amount] reads them: "one and a half" is 1 1/2, "two-thirds" is 2/3, and "1½" is 1 1/2. Empty when it would be misread. */
private fun figures(words: String) = marked(words.lowercase()).replace(Regex("(?<=[a-z0-9])-(?=[a-z0-9])"), " ").let { if (SOME_OF_A_PART in it) "" else it }
    .replace(Regex("[a-z]+")) { NUMBERS[it.value]?.toString() ?: it.value }
    .replace(PART) { "${it.groupValues[1].ifEmpty { "1" }}/${PARTS[it.groupValues[2]]}" }
    .replace(Regex("([0-9]) and ([0-9]+/)"), "$1 $2")
    // "1/8th".
    .replace(Regex("(/[0-9]+)(?:th|rd|nd)s?\\b"), "$1")
    .replace(Regex("\\s+"), " ").replace(Regex(" ?/ ?"), "/").trim()

/** "1 1/2" for "1½": a sign for a fraction is one of its own to nobody else here. */
internal fun marked(text: String) = text.map { if (it.category == CharCategory.OTHER_NUMBER) " " + Normalizer.normalize("$it", Normalizer.Form.NFKC) else "$it" }.joinToString("").replace('\u2044', '/').trim()

/**
 * Whether [amount] stands in [words], and is all of his amount wherever it does: "1/2" cuts "1 1/2", "third" cuts "two thirds", and so it is when more of one goes
 * on around it, as in "a serving and a half", "all but a quarter" or "a quarter less", or it is taken more than once, as in "1/4 serving of the soup x3". Of what
 * [counts] it cannot be "1/2" of "1/2 cup".
 */
internal fun amountStands(amount: String, words: String, counts: Much.Counts) = stands(amount, words) { before, after ->
    val ahead = before.dropLastWhile { it in LITTLE || it == "for" }
    val rest = after.dropWhile { it in LITTLE || it in LINKS }
    val next = rest.firstOrNull()?.trimEnd(*STOPS).orEmpty()
    val unit = rest.dropWhile { it in LITTLE || it in SIZES }.firstOrNull()?.trimEnd(*STOPS)?.let(::one)
    // "Half of the double chocolate cake" is what the dish is called.
    val dish = after.dropWhile { it in LITTLE || it in ANOTHER }.let { if (it.size in 2 until after.size && it[0] in MULTIPLES) it.drop(1) else it }
    ahead.lastOrNull().let { it in LINKS && it != "but" } || ahead.allBut() || (before + dish).any { it.trimEnd(*STOPS).multiplies() } || ahead.numbered() || number(next) || next in MORE || counts != Much.Counts.Measure && unit in UNITS || counts == Much.Counts.Share && unit in SERVINGS
}

/** Whether the share [amount] is of all of the [meals] wherever it stands in [words], as in "half of yesterday's lunch", and not of one food, as in "same lunch with half the rice". */
internal fun ofAll(amount: String, words: String, meals: List<PastMeal>): Boolean {
    val foods = meals.flatMap { it.meal.ingredients }.map { named(it.name) }
    // Half of the only food is half of all of it.
    return foods.size == 1 || places(amount, words).all { at ->
        val said = amount.parted().takeLastWhile { it == "of" || it in THESE } + words.substring(at + amount.length).parted()
        ofAll(said.sentence().dropWhile { it in LITTLE }, meals.singleOrNull()?.let { named(it.meal.name) }, foods)
    }
}

/** The same of what is [said] after the amount. The [meal] has its name when there is one, and [foods] have theirs. */
private fun ofAll(said: List<String>, meal: List<String>?, foods: List<List<String>>): Boolean {
    val first = said.firstOrNull()
    if (first == "everything") return said.getOrNull(1) !in LESS
    if (first == "it" || first == "them") return true
    if (first == "as" && said.getOrNull(1) == "much") return said.drop(2).namesNone()
    val name = said.dropWhile { it in THESE }
    if (name.dropWhile { it in USUAL }.dropWhile { it in WHOLE }.namesNone()) return true
    // A meal called "Rice" cannot be told from the rice in it.
    if (meal != null && meal.isNotEmpty() && foods.none { food -> meal.all { word -> food.any { alike(it, word) } } }) {
        val rest = meal.fold(name as List<String>?) { left, word -> left?.dropWhile { it in NO_NAME }?.takeIf { it.isNotEmpty() && alike(it[0], word) }?.drop(1) }
        if (rest?.namesNone() == true) return true
    }
    return first !in THESE && foods.none { food -> food.any { alike(it, first!!) } }
}

/** Nothing more is named: his words end, or go on as they do after a name. */
private fun List<String>.namesNone() = isEmpty() || first() in AFTER

/** The words up to the first stop, without it. */
private fun List<String>.sentence() = (indexOfFirst { it.last() in STOPS || it.first() in STOPS }.takeIf { it >= 0 }?.let { at -> take(at) + get(at).let { if (it.first() in STOPS) "" else it.trimEnd(*STOPS) } } ?: this).filter { it.isNotEmpty() }

/** The words of a food's or a meal's [name] that name something. */
private fun named(name: String) = marked(name).lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it !in NO_NAME }

/** One and several of the same: "tomato" and "tomatoes", "berry" and "berries". */
private fun alike(a: String, b: String): Boolean {
    fun forms(word: String) = setOf(word, one(word), word.removeSuffix("es"), if (word.endsWith("ies")) word.dropLast(3) + "y" else word)
    return forms(a).any { it in forms(b) }
}

/** The same of a new [food], whose amount can be some words before it or after it: "zucchini" cuts "150 g zucchini" and "zucchini, 150 g". */
internal fun foodStands(food: String, words: String) = stands(food, words) { before, after ->
    val run = before.takeLastWhile { it !in BREAKS && it.last() !in STOPS && it.any(Char::isLetterOrDigit) }
    val rest = after.map { it.trim(*STOPS) }.filter { it.isNotEmpty() }.dropWhile { it in ABOUT || it in TIMES }
    goesOn(before, food.parted()) || run.indices.any { run.take(it + 1).numbered() } ||
        // "Quinoa, half the peas" is no half of the quinoa.
        rest.take(1).numbered() && rest.drop(1).dropWhile { it in LITTLE }.firstOrNull() !in ANOTHER
}

/** Whether an amount goes on from [before], the end of one part of his words, to [after], the start of the next: neither part has it whole then. */
internal fun torn(before: String, after: String): Boolean {
    val ahead = before.parted().ifEmpty { return false }
    val rest = after.parted()
    return goesOn(ahead, rest) || rest.first() == "of" && ahead.last().last() !in STOPS || rest.first().trimEnd(*STOPS).let { it in TIMES || !it.first().isDigit() && BY.matches(it) }
}

/** Whether [words] are an amount and nothing else, as "half", "200 g", "x2" and "all but a quarter" are: they say it of some other food. A time or a day is none. */
internal fun onlyAmount(words: String): Boolean {
    val all = words.parted().map { it.trim(*STOPS) }.filter { it.isNotEmpty() }
    fun unit(word: String) = one(word).let { it in UNITS || it in SERVINGS }
    return !DAY.matches(words.trim(' ', *STOPS)) && all.any { number(it) || unit(it) || it.multiplies() } &&
        all.none(WHEN::matches) && all.all { number(it) || unit(it) || it.multiplies() || it in BESIDE }
}

/** Whether a part of his words ends in an amount after a comma that is not in what was [taken] of it, as in "zucchini for the rice, 150g". */
internal fun endsInAmount(words: String, taken: String?): Boolean {
    val at = COMMA.findAll(words.trimEnd(' ', *STOPS)).lastOrNull() ?: return false
    val last = words.substring(at.range.last + 1)
    return onlyAmount(last) && (taken == null || places(taken, last).isEmpty())
}

/** Where [some] stands in [words], both as [marked] and without capitals. It does not in a longer word or number: "apple" in "pineapple", or "5%" in "25%". */
internal fun places(some: String, words: String): List<Int> {
    fun whole(at: Int) = at == 0 || at == words.length || INSIDE.none { (left, right) -> left.containsMatchIn(words.substring(0, at)) && right.containsMatchIn(words.substring(at)) }
    if (some.isEmpty()) return emptyList()
    return generateSequence(words.indexOf(some)) { at -> words.indexOf(some, at + 1) }.takeWhile { at -> at >= 0 }.filter { at -> whole(at) && whole(at + some.length) }.toList()
}

/** Whether [some] has [places] in [words], and is not [cut] by the words before and after it in any. */
private fun stands(some: String, words: String, cut: (List<String>, List<String>) -> Boolean) =
    places(some, words).let { all -> all.isNotEmpty() && all.none { at -> cut(words.substring(0, at).parted(), words.substring(at + some.length).parted()) } }

/** Whether the amount that [rest] starts with is only the end of one: of "two thirds", "1 and 1/2", "3 x 80 g", "100 to 150 g" or "all but a quarter". */
private fun goesOn(before: List<String>, rest: List<String>): Boolean {
    val ahead = before.dropLastWhile { it in LITTLE }
    if (ahead.numbered() && ahead.last().bare()) return true
    val next = rest.dropWhile { it in LITTLE }.firstOrNull()?.trimEnd(*STOPS).orEmpty()
    if (number(next) && ahead.dropLastWhile { it == "for" }.allBut()) return true
    val whole = ahead.dropLast(1)
    return when (ahead.lastOrNull()) {
        in TIMES -> whole.numbered()
        "/", "or", "to" -> whole.numbered() && number(next)
        // "150g and 1/2 cup" are two amounts, and "half and half" is a food.
        in PLUS -> whole.numbered() && whole.last().bare() && whole.last() !in PARTS && (next in PARTS || number(next) && '/' in next)
        else -> false
    }
}

/** They end as "all but" does, and as "all of the soup but" does too: what follows is what he leaves. "Yesterday's lunch but half" is half. */
private fun List<String>.allBut() = lastOrNull() in LESS && any { it in ALL }

private fun String.multiplies() = this in TIMES || this in MULTIPLES || BY.matches(this)

private fun String.parted() = split(GAP).filter { it.isNotEmpty() }

/** Its last word is a number, and no time or day. */
private fun List<String>.numbered() = isNotEmpty() && number(last()) && !WHEN.matches(last()) && getOrNull(size - 2) != "at"

private fun number(word: String) = word.isNotEmpty() && (word.first().isDigit() && word.last() !in STOPS || word in NUMBERS || word in PARTS || word in OTHER_NUMBERS || BY.matches(word))

/** With no unit of its own, as "150g" has: what follows may be its unit, or more of it. */
private fun String.bare() = !first().isDigit() || Regex("[0-9.,/]+(%|x|×|th|rd|nd)?").matches(this)

/** What ends and starts beside each other inside one word or number: letters, digits, strokes and signs, or a point between two digits. */
private val INSIDE = listOf("[\\p{L}\\p{N}/]$" to "^[\\p{L}\\p{N}/%]", "[0-9]$" to "^[.,:][0-9]", "[0-9][.,:]$" to "^[0-9]").map { (left, right) -> Regex(left) to Regex(right) }
/** One that is not inside a number. */
private val COMMA = Regex("(?<![0-9])[,;:]|[,;:](?![0-9])")
private val GAP = Regex("[\\s()~-]+")
private val STOPS = charArrayOf(',', '.', ';', ':', '!', '?')
/** "7pm", "7:30" and "13th". */
private val WHEN = Regex("[0-9]{1,2}(:[0-9]{2})?(am|pm)|[0-9]{1,2}:[0-9]{2}|[0-9]+(st|nd|rd|th)")
/** "12/28", "12/28/2026" and "2026". A fraction with 1 above, a half or a sixteenth is an amount. */
private val DAY = Regex("[0-9]{1,4}[/-][0-9]{1,2}[/-][0-9]{1,4}|(19|20)[0-9]{2}|([2-9]|1[0-2])/(1[3-57-9]|2[0-9]|3[01])")
/** "x3" and "3x". */
private val BY = Regex("[x×][0-9]+|[0-9]+[x×]")
private val LITTLE = setOf("a", "an", "of")
private val TIMES = setOf("x", "×", "times")
private val MULTIPLES = setOf("twice", "double", "triple")
private val PLUS = setOf("and", "&", "+", "plus")
/** What is left of [ALL] is another amount. */
private val LESS = setOf("but", "minus", "except", "without")
private val ALL = setOf("all", "everything", "whole", "entire")
/** What carries an amount on, or takes it from another. */
private val LINKS = PLUS + LESS + TIMES + setOf("/", "or", "to")
/** An amount before one of these is not of the food after it. */
private val BREAKS = PLUS + LESS + setOf("or", "to", "for", "with", "by", "instead")
private val ABOUT = setOf("about", "around", "roughly", "approximately")
private val ANOTHER = setOf("the", "my")
private val NO_NAME = setOf("a", "an", "and", "of", "the", "with", "in", "on")
/** After one of these he names what it is some of. */
private val THESE = setOf("the", "my", "that", "this", "those", "these")
/** They say which one and not what. */
private val USUAL = setOf("usual", "typical", "same", "whole", "entire")
/** All of a meal, by no name. */
private val WHOLE = Mealtime.entries.map { it.name.lowercase() } + setOf("supper", "meal", "amount", "portion", "size")
/** What may follow a name. "Of" may not: "half the amount of rice" is of the rice. */
private val AFTER = PLUS + DayOfWeek.entries.map { it.name.lowercase() } +
    setOf("i", "we", "that", "which", "from", "on", "at", "yesterday", "today", "earlier", "last", "again", "as", "but", "with", "without", "no", "instead", "please")
private val MORE = setOf("more", "less", "fewer", "extra")
private val OTHER_NUMBERS = setOf(
    "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety",
    "hundred", "thousand", "dozen", "couple", "point", "percent", "per", "%",
) + MULTIPLES
private val SERVINGS = setOf(Ingredient.SERVING, "portion", "helping")
/** Of a measure, by [one] of them. */
private val UNITS = setOf(
    "g", "gram", "kg", "kilo", "mg", "oz", "ounce", "fl", "fluid", "lb", "pound", "ml", "cl", "dl", "l", "liter", "litre", "pint", "quart", "gallon", "tbsp", "tablespoon", "tsp", "teaspoon",
    "spoon", "spoonful", "cup", "cupful", "mug", "glass", "glasse", "bowl", "bowlful", "plate", "ladle", "scoop", "can", "bottle", "slice", "piece", "handful",
)
private val SIZES = setOf("big", "large", "small", "medium", "little", "full", "heaping", "level")
/** Words that may stand in an amount and are none themselves. */
private val BESIDE = LITTLE + LINKS + ABOUT + ALL + MORE + SIZES + setOf("it", "just", "only", "for")
