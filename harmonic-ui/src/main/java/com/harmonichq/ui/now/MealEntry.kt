package com.harmonichq.ui.now

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.SparkyFitness
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.meals.MealLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Describe meal, inside Bolus and Log carbs (#410): his words, SparkyFitness's estimate of them or a meal he has eaten before (#416),
 * and his approval of its figures. The order is fixed: neither gives carbs to anyone; [save] saves the meal in SparkyFitness, and only
 * once it is saved are its carbs handed on, to the panel's Carbs. It has no way to the pump.
 */
@Stable
internal class MealEntry(private val link: MealLink, private val scope: CoroutineScope, private val zone: () -> ZoneId, private val nowMs: () -> Long) {
    /** What it shows: his words, the estimate, or one ingredient's figures. */
    sealed interface Stage {
        data object Words : Stage
        data object Approve : Stage
        data class Fix(val index: Int) : Stage
    }

    /**
     * A save of [meal] as eaten at [at], approved with [carbs] in Carbs. Once it has [failed] nobody knows whether it was saved, until SparkyFitness is asked and has it: [saved].
     * [left] is one from before the panel was opened, whose carbs may be dosed by now, or from before he changed Carbs: it is only seen through and never put in Carbs.
     */
    data class Attempt(val at: Long, val carbs: String, val failed: MealFailure? = null, val saved: Boolean = false, val left: Boolean = false)

    /** The saved meals whose carbs, [grams] in all, were put in Carbs. */
    data class Used(val name: String, val grams: Int)

    /** A meal he can take with no estimate; [under] says when he ate it, or how much of the food it is. */
    data class Offered(val meal: Meal, val under: String)

    var stage by mutableStateOf<Stage>(Stage.Words)
        private set
    var words by mutableStateOf("")
        private set
    var meal by mutableStateOf<Meal?>(null)
        private set
    /** SparkyFitness is estimating, saving, or looking whether the meal before was saved. */
    var busy by mutableStateOf(false)
        private set
    /** Why there is no estimate. */
    var failure by mutableStateOf<MealFailure?>(null)
        private set
    /** [busy] with an estimate, not with a meal he picked. */
    var estimating by mutableStateOf(false)
        private set
    /** Why the meals he has eaten are not here. */
    var pastFailure by mutableStateOf<MealFailure?>(null)
        private set
    /** What he has eaten, as SparkyFitness last had it, and the foods its last search found. */
    private var past by mutableStateOf<List<PastMeal>>(emptyList())
    private var foods by mutableStateOf<List<Meal>>(emptyList())
    private var reading: Job? = null
    private var used by mutableStateOf<Used?>(null)

    /** The words [meal] came from, and whether as their estimate. */
    private var asked = ""
    private var isEstimate = false
    /** The estimate that [meal] took the place of, by its words: it is paid for. */
    private var paid: Pair<String, Meal>? = null
    /** The meal he picked last, which Try again picks again. */
    private var picked by mutableStateOf<Offered?>(null)
    /** The meal he picked that [meal] was, before he changed anything. */
    private var source: Meal? = null
    /** The save of [meal], once tried. A try again is for the same meal at the same time, so its figures stay as they were, and the meal stays at hand until SparkyFitness has said whether it has it. */
    var attempt by mutableStateOf<Attempt?>(null)
        private set
    /** Counts what was asked and what was left, so that an answer to something left is never used. */
    private var asking = 0

    /** Whether SparkyFitness is set up. */
    val offered get() = link.account is MealAccount.Connected
    val saving get() = busy && stage == Stage.Approve
    val fixable get() = !busy && attempt == null

    /** The saved meals behind [carbs], as Carbs has them now: none once he has typed another number. */
    fun behind(carbs: String) = used?.takeIf { it.grams.toString() == carbs }

    /** What Carbs would hold after [meal], or null when that is more than it takes. */
    fun total(carbs: String): Int? = meal?.let { it.total.carbs + (behind(carbs)?.grams ?: 0) }?.takeIf { it <= MAX_GRAMS }

    /**
     * What he can take with no estimate: with no words, what he ate last; with words, the meals and foods that have them all,
     * each in its name, its ingredients, the words he once described it with, or when he ate it ("lunch yesterday").
     */
    val offers: List<Offered> get() {
        val typed = wordsOf(words)
        val today = Instant.ofEpochMilli(nowMs()).atZone(zone()).toLocalDate()
        val eaten = past.map { Offered(it.meal, under(it, today)) }
            .filter { o -> has(typed, listOf(o.meal.name, o.under) + o.meal.ingredients.map { it.name }) }
            // The same meal again is one line, the last.
            .distinctBy { key(it.meal) }
        val names = eaten.map { it.meal.name.lowercase() }.toSet()
        val others = if (typed.isEmpty()) emptyList() else foods.filter { it.name.lowercase() !in names && has(typed, listOf(it.name)) }.map { Offered(it, "Saved food · ${it.ingredients.first().portion}") }
        return (eaten + others).take(MAX_OFFERS)
    }

    /** The panel opens afresh, but for a meal whose save was tried: that one is shown until he taps Done or describes another. */
    fun clear() {
        if (!saving) leave()
        used = null
        val a = attempt
        if (a != null) {
            attempt = a.copy(left = true)
            stage = Stage.Approve
        } else {
            words = ""
            reset()
        }
    }

    /** Describe meal is opened with [carbs] in Carbs. Others than he approved the meal with are his own, and stand. */
    fun open(carbs: String) {
        attempt = attempt?.let { if (it.carbs == carbs) it else it.copy(left = true) }
        // A food may have changed since the last search.
        foods = emptyList()
        if (reading?.isActive == true) return
        reading = scope.launch {
            var why: MealFailure? = null
            pastFailure = failing { link.past(nowMs(), past).let { past = it.meals; why = it.failure } } ?: why
        }
    }

    /** Done on a meal [Attempt.left] that is saved. Words he typed after it are for another meal, and stay. */
    fun seen() {
        if (words.trim() == asked) words = ""
        reset()
    }

    /** Forgets the meal at hand; the one [used] stays. */
    private fun reset() {
        stage = Stage.Words
        meal = null
        failure = null
        attempt = null
        paid = null
    }

    fun type(text: String) {
        words = text.take(SparkyFitness.MAX_DESCRIPTION)
        failure = null
    }

    /** Looks for his words among his foods, which costs no estimate. Without an answer there are only the meals he has eaten. */
    suspend fun search() {
        val typed = words.trim()
        if (typed.length < 2) return
        failing { link.foods(typed).let { if (typed == words.trim()) foods = it } }
    }

    /** Whether [go] has something to do. */
    val canGo get() = words.isNotBlank() || again != null
    private val again get() = picked?.takeIf { failure != null }

    /** The button under his words: Estimate, or the same again as what failed. */
    fun go() = again.let { if (it != null) pick(it) else estimate() }

    /** Estimate: asks SparkyFitness, which costs him a call of its model. The same words again bring back the estimate he left. */
    private fun estimate() {
        val typed = words.trim()
        if (busy || typed.isEmpty()) return
        if (meal != null && isEstimate && typed == asked) {
            failure = null
            stage = Stage.Approve
            return
        }
        picked = null
        show(estimate = true) { paid?.takeIf { it.first == typed }?.second ?: link.estimate(typed) }
    }

    /** He picked [offered]: its own figures are shown for him to approve, and nothing is estimated. */
    fun pick(offered: Offered) {
        if (busy) return
        // The meal whose save was tried, again: it is that one he sees through, and not a second one for the diary.
        if (attempt != null && key(offered.meal) in listOfNotNull(meal, source).map(::key)) {
            failure = null
            stage = Stage.Approve
            return
        }
        picked = offered
        show(estimate = false) { offered.meal }
    }

    /** The meal [get] gives, to approve. When the meal before may be saved, SparkyFitness is asked first, and one it has is shown for him to use. */
    private fun show(estimate: Boolean, get: suspend () -> Meal) {
        failure = null
        val typed = words.trim()
        val before = attempt?.takeIf { it.failed != null }
        val n = ++asking
        busy = true
        estimating = estimate
        scope.launch {
            var found: Meal? = null
            val why = failing { if (before == null || !link.saved(meal!!, before.at)) found = get() }
            if (n != asking) return@launch
            busy = false
            if (why != null) {
                failure = why
                return@launch
            }
            if (found == null) attempt = before!!.copy(failed = null, saved = true)
            else {
                // Not one whose save was tried: it may be in the diary and its carbs dosed, so it does not come back as new.
                if (isEstimate) paid = meal?.takeIf { attempt == null }?.let { asked to it }
                meal = found
                asked = typed
                isEstimate = estimate
                source = found.takeIf { !estimate }
                attempt = null
            }
            stage = Stage.Approve
        }
    }

    fun fix(index: Int) {
        if (fixable) stage = Stage.Fix(index)
    }

    /** Done on an ingredient's figures, [changed] as he left it. */
    fun fixed(index: Int, changed: Ingredient) = change(index) { list -> list.mapIndexed { i, it -> if (i == index) changed else it } }

    fun remove(index: Int) = change(index) { list -> list.filterIndexed { i, _ -> i != index } }

    private fun change(index: Int, of: (List<Ingredient>) -> List<Ingredient>) {
        // A second tap would otherwise change the next ingredient.
        if (stage != Stage.Fix(index)) return
        meal = meal?.let { it.copy(ingredients = of(it.ingredients)) }
        stage = Stage.Approve
    }

    /**
     * He approved the figures: the meal is saved in SparkyFitness, and once it is, [use] gets what Carbs, now [carbs], is to hold.
     * Not when he has left the meal by then, which [here] tells, or opened the panel afresh.
     */
    fun save(carbs: String, here: () -> Boolean, use: (Int) -> Unit) {
        val m = meal ?: return
        val grams = total(carbs) ?: return
        if (busy) return
        val name = listOfNotNull(behind(carbs)?.name, m.name).joinToString(", ")
        val done = {
            used = Used(name, grams)
            seen()
            use(grams)
        }
        val before = attempt
        if (before?.saved == true) return done()
        val at = before?.at ?: nowMs()
        attempt = before?.copy(failed = null) ?: Attempt(at, carbs)
        busy = true
        scope.launch {
            val why = failing { if (before == null || !link.saved(m, at)) link.save(m, at) }
            busy = false
            val a = attempt
            if (why == null && a?.left == false && here()) done()
            else attempt = a?.copy(failed = why, saved = why == null)
        }
    }

    /** One step back; false from the first, which leaves for the panel it came from. A save is not gone back on. */
    fun back(): Boolean {
        if (saving) return true
        val first = stage == Stage.Words
        leave()
        failure = null
        stage = if (stage is Stage.Fix) Stage.Approve else Stage.Words
        return !first
    }

    /** What SparkyFitness still answers is not used. */
    private fun leave() {
        asking++
        busy = false
    }

    private suspend fun failing(request: suspend () -> Unit): MealFailure? = try {
        request()
        null
    } catch (e: MealException) {
        e.failure
    }

    companion object {
        /** Carbs takes three digits. */
        const val MAX_GRAMS = 999

        /** More than he would look through; his words bring the others. */
        private const val MAX_OFFERS = 20

        /** What makes two meals the same to him. */
        private fun key(meal: Meal) = meal.name.lowercase() to meal.total

        private fun wordsOf(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

        /** Whether every word [typed] starts one of the words of [texts]. */
        private fun has(typed: List<String>, texts: List<String>): Boolean {
            val all = texts.flatMap(::wordsOf)
            return typed.all { t -> all.any { it.startsWith(t) } }
        }

        /** "Lunch yesterday", "Dinner Monday" or "Breakfast Mar 3", and the words he described it with, since the model may have named it otherwise. */
        private fun under(past: PastMeal, today: LocalDate): String {
            val day = when (val ago = today.toEpochDay() - past.day.toEpochDay()) {
                0L -> "today"
                1L -> "yesterday"
                in 2L..6L -> past.day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
                else -> DAY.format(past.day)
            }
            val at = "${past.type} $day".trim().replaceFirstChar(Char::uppercase)
            val words = past.meal.words
            return if (words.isBlank() || words.equals(past.meal.name, ignoreCase = true)) at else "$at · $words"
        }

        private val DAY = DateTimeFormatter.ofPattern("MMM d", Locale.US)
    }
}
