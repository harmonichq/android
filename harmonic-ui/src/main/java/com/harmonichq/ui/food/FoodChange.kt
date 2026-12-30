package com.harmonichq.ui.food

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.DiaryFood
import com.harmonichq.meals.DiaryMeal
import com.harmonichq.meals.DiaryRow
import com.harmonichq.meals.Figures
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.ui.meals.MealLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * The food or saved meal he opened on Food, and its correcting, moving and deleting in SparkyFitness (#431). The carbs in Harmonic never change with it.
 * [carbs] is told, before SparkyFitness is, which saved meal of a day will have others: Meal may still offer the old ones.
 */
@Stable
internal class FoodChange(private val link: MealLink, private val scope: CoroutineScope, private val days: FoodDays, private val carbs: (String, LocalDate) -> Unit) {
    var opened by mutableStateOf<Opened?>(null)
        private set
    private val underWay = mutableListOf<Opened>()

    /** One whose change is under way opens as he left it, so that no second change goes beside it. */
    fun open(day: LocalDate, meal: DiaryMeal, row: DiaryRow) {
        if (opened == null) opened = underWay.firstOrNull { it.row.id == row.id } ?: Opened(day, meal, row)
    }

    /** From a food of a saved meal to the meal. After a change that failed the meal may be another by now, so the panel closes, and Food has it as it is. */
    fun back(o: Opened) = if (o.tried) close() else o.back()

    /** A change under way goes on. */
    fun close() {
        opened = null
    }

    /** The amount and figures first, and then the meal. After a try that failed both go again, since either may have been done. */
    fun save(o: Opened) {
        val correction = o.correction ?: return
        val food = correction.corrected ?: return
        change(o, "Saving") {
            if (correction.changed) {
                correction.sent = true
                if (o.row.saved && food.figures.carbs != correction.food.figures.carbs) carbs(o.row.name, o.day)
                link.correct(food)
            }
            if (!o.part) o.mealtime?.let { move(o, it) }
        }
    }

    /** A saved meal goes to another mealtime as soon as he picks it. */
    fun pick(o: Opened, mealtime: Mealtime) {
        o.mealtime = mealtime.takeIf { o.moveSent || !it.has(o.meal.type) }
        if (o.row.saved) o.mealtime?.let { change(o, "Saving") { move(o, it) } }
    }

    private suspend fun move(o: Opened, mealtime: Mealtime) {
        o.moveSent = true
        link.move(o.row, o.day, mealtime)
    }

    fun delete(o: Opened) = change(o, "Deleting") {
        if (o.row.saved) carbs(o.row.name, o.day)
        val part = o.correction?.food?.takeIf { o.row.saved }
        if (part != null) link.delete(part, o.row) else link.delete(o.row)
    }

    private fun change(o: Opened, doing: String, ask: suspend () -> Unit) {
        if (o.doing != null) return
        o.doing = doing
        o.failed = null
        underWay += o
        scope.launch {
            try {
                ask()
                if (opened === o) opened = null
            } catch (e: MealException) {
                o.failed = e.failure
                o.tried = true
                // Some of it may have been done.
                days.read(o.day)
            }
            o.doing = null
            underWay -= o
        }
    }
}

/** A [row] of [meal] on [day] as he opened it, and what he does with it. */
@Stable
internal class Opened(val day: LocalDate, val meal: DiaryMeal, val row: DiaryRow) {
    /** What he corrects: the food, or one of the saved meal's; null while the meal itself is on screen. */
    var correction by mutableStateOf(if (row.saved) null else Correction(row.foods.single()))
        private set
    /** Another mealtime that he picked. */
    var mealtime by mutableStateOf<Mealtime?>(null)
    /** What SparkyFitness is asked for now. */
    var doing by mutableStateOf<String?>(null)
    var failed by mutableStateOf<MealFailure?>(null)
    /** A move was sent: when it failed, SparkyFitness may have made it all the same. */
    var moveSent = false
    /** A change failed. */
    var tried = false

    val part get() = row.saved && correction != null
    val saves get() = correction?.run { corrected != null && (changed || !part && mealtime != null) } == true

    fun open(food: DiaryFood) = show(Correction(food))
    fun back() = show(null)

    private fun show(correction: Correction?) {
        if (doing != null) return
        this.correction = correction
        failed = null
    }
}

/** The amount and figures of [food] as he types them. Another amount scales the figures, but one he typed stays. */
@Stable
internal class Correction(val food: DiaryFood) {
    private val had = Ingredient.number(food.quantity)
    var amount by mutableStateOf(had)
        private set
    /** The food at the last amount that is one. */
    private var scaled by mutableStateOf(food)
    private val typed = mutableStateMapOf<String, String>()
    /** It was sent: when that failed, SparkyFitness may have taken it all the same. */
    var sent by mutableStateOf(false)
    val changed get() = sent || corrected != food

    fun type(amount: String) {
        // The field also says when only its caret moved.
        if (amount == this.amount) return
        this.amount = amount
        quantity()?.let { scaled = food.copy(quantity = it) }
    }

    /** What he had may have more decimals than the field shows. */
    private fun quantity() = (if (amount == had) food.quantity else amount.toDoubleOrNull())?.takeIf { it > 0 }

    operator fun get(figure: String) = typed[figure] ?: shown(figure)
    operator fun set(figure: String, text: String) {
        if (text != this[figure]) typed[figure] = text
    }

    private fun shown(figure: String) = scaled.figures.let(FIGURES.getValue(figure))?.roundToInt()?.toString().orEmpty()

    /** The food as he corrected it; null while a box is empty or the amount is 0. */
    val corrected: DiaryFood? get() {
        if (quantity() == null || FIGURES.keys.any { this[it].isEmpty() }) return null
        fun his(figure: String) = typed[figure]?.takeIf { it != shown(figure) }?.toDouble()
        val figures = Figures(his(CALORIES), his(PROTEIN), his(CARBS), his(FAT))
        return if (figures == Figures(null, null, null, null)) scaled else scaled.with(figures)
    }

    companion object {
        const val CALORIES = "Calories"
        const val CARBS = "Carbs"
        const val PROTEIN = "Protein"
        const val FAT = "Fat"
        /** In Meal's order. */
        val FIGURES: Map<String, (Figures) -> Double?> = linkedMapOf(CALORIES to { it.calories }, CARBS to { it.carbs }, PROTEIN to { it.protein }, FAT to { it.fat })
    }
}
