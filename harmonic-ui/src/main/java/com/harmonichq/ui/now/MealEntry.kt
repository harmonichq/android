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
import com.harmonichq.meals.SparkyFitness
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.meals.MealLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Describe meal, inside Bolus and Log carbs (#410): his words, SparkyFitness's estimate of them, and his approval of its
 * figures. The order is fixed: the estimate gives no carbs to anyone; [save] saves the meal in SparkyFitness, and only
 * once it is saved are its carbs handed on, to the panel's Carbs. It has no way to the pump.
 */
@Stable
internal class MealEntry(private val link: MealLink, private val scope: CoroutineScope, private val nowMs: () -> Long) {
    /** What it shows: his words, the estimate, or one ingredient's figures. */
    sealed interface Stage {
        data object Words : Stage
        data object Approve : Stage
        data class Fix(val index: Int) : Stage
    }

    /** A save of [meal] as eaten at [at]. Once it has [failed] nobody knows whether it was saved, until SparkyFitness is asked and has it: [saved]. */
    data class Attempt(val at: Long, val failed: MealFailure? = null, val saved: Boolean = false)

    /** The saved meals whose carbs, [grams] in all, were put in Carbs. */
    data class Used(val name: String, val grams: Int)

    var stage by mutableStateOf<Stage>(Stage.Words)
        private set
    var words by mutableStateOf("")
        private set
    var meal by mutableStateOf<Meal?>(null)
        private set
    /** SparkyFitness is estimating or saving. */
    var busy by mutableStateOf(false)
        private set
    /** Why there is no estimate. */
    var failure by mutableStateOf<MealFailure?>(null)
        private set
    private var used by mutableStateOf<Used?>(null)

    /** The words [meal] was estimated from. */
    private var estimated = ""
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

    /** The panel opens afresh, but for a meal that may be saved. */
    fun clear() {
        leave()
        used = null
        if (attempt?.failed != null) {
            stage = Stage.Approve
            return
        }
        words = ""
        reset()
    }

    /** Forgets the meal at hand; the one [used] stays. */
    private fun reset() {
        stage = Stage.Words
        meal = null
        failure = null
        attempt = null
    }

    fun type(text: String) {
        words = text.take(SparkyFitness.MAX_DESCRIPTION)
        failure = null
    }

    /** Estimate: asks SparkyFitness, which costs him a call of its model. The same words again bring back the estimate he left. When the meal before may be saved, SparkyFitness is asked first, and one it has is shown for him to use. */
    fun estimate() {
        val asked = words.trim()
        if (busy || asked.isEmpty()) return
        failure = null
        if (meal != null && asked == estimated) {
            stage = Stage.Approve
            return
        }
        val before = attempt?.takeIf { it.failed != null }
        ask({ if (before != null && link.saved(meal!!, before.at)) null else link.estimate(asked) }, { failure = it }) {
            if (it == null) attempt = Attempt(before!!.at, saved = true)
            else {
                meal = it
                estimated = asked
                attempt = null
            }
            stage = Stage.Approve
        }
    }

    fun fix(index: Int) {
        if (fixable) stage = Stage.Fix(index)
    }

    /** Done on an ingredient's figures. */
    fun fixed(index: Int, macros: Macros) = change(index) { list -> list.mapIndexed { i, it -> if (i == index) it.with(macros) else it } }

    fun remove(index: Int) = change(index) { list -> list.filterIndexed { i, _ -> i != index } }

    private fun change(index: Int, of: (List<Ingredient>) -> List<Ingredient>) {
        // A second tap would otherwise change the next ingredient.
        if (stage != Stage.Fix(index)) return
        meal = meal?.let { it.copy(ingredients = of(it.ingredients)) }
        stage = Stage.Approve
    }

    /** He approved the figures: the meal is saved in SparkyFitness, and once it is, [use] gets what Carbs, now [carbs], is to hold. */
    fun save(carbs: String, use: (Int) -> Unit) {
        val m = meal ?: return
        val grams = total(carbs) ?: return
        if (busy) return
        val before = attempt
        val name = listOfNotNull(behind(carbs)?.name, m.name).joinToString(", ")
        val done = {
            used = Used(name, grams)
            // Words he typed after it are for another meal.
            if (words.trim() == estimated) words = ""
            reset()
            use(grams)
        }
        if (before?.saved == true) return done()
        val at = before?.at ?: nowMs()
        attempt = Attempt(at)
        ask({ if (before == null || !link.saved(m, at)) link.save(m, at) }, { attempt = Attempt(at, failed = it) }) { done() }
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

    private fun <T> ask(request: suspend () -> T, failed: (MealFailure) -> Unit, then: (T) -> Unit) {
        busy = true
        val n = ++asking
        scope.launch {
            val answer = try {
                Result.success(request())
            } catch (e: MealException) {
                Result.failure(e)
            }
            if (n != asking) return@launch
            busy = false
            answer.fold(then) { failed((it as MealException).failure) }
        }
    }

    companion object {
        /** Carbs takes three digits. */
        const val MAX_GRAMS = 999
    }
}
