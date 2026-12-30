package com.harmonichq.ui.food

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.DiaryFood
import com.harmonichq.meals.DiaryMeal
import com.harmonichq.meals.DiaryRow
import com.harmonichq.meals.Figures
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.amount
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.now.NowPanels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * The food or saved meal he opened on Food, and its correcting, moving and deleting in SparkyFitness (#431). The carbs in Harmonic never change with it.
 * [carbs] is told, before SparkyFitness is, which saved meal of a day will have others, or be gone from it: Meal may still offer the old ones.
 */
@Stable
internal class FoodChange(private val link: MealLink, private val scope: CoroutineScope, private val days: FoodDays, private val carbs: (String, LocalDate) -> Unit) {
    var opened by mutableStateOf<Opened?>(null)
        private set
    private val underWay = mutableListOf<Opened>()
    /** What he deleted last, while Undo still takes that back: SparkyFitness has not been asked yet (#443). */
    var deleted by mutableStateOf<Deleted?>(null)
        private set
    /** Why the last delete did not go through. */
    var failed by mutableStateOf<MealFailure?>(null)
    /** The rows and foods he deleted, by their ids, from the tap on. */
    private val gone = mutableStateListOf<String>()

    /** The rows he changed, by their day and id, each with the last read asked for by then: they are old until a later one is here. */
    private val old = mutableStateMapOf<Pair<LocalDate, String>, Int>()

    /** Whether [row] of [day] can be opened. One that is old would put back what he changed, since a correction sends the whole entry. */
    fun opens(day: LocalDate, row: DiaryRow) = days[day].read > (old[day to row.id] ?: -1)

    /** The rows of [meal] without what he deleted. */
    fun left(meal: DiaryMeal) = meal.rows.filter { it.id !in gone }.map { row -> row.copy(foods = row.foods.filter { it.id !in gone }) }.filter { it.foods.isNotEmpty() }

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

    /** The amounts and figures first, then the day and the meal, then the time. After a try that failed all go again, since any may have been done. */
    fun save(o: Opened) {
        if (!o.saves || o.doing != null) return
        o.doing = "Saving"
        o.failed = null
        underWay += o
        scope.launch {
            try {
                val foods = o.corrected
                if (foods.isNotEmpty()) {
                    o.correction?.run { sent = true } ?: run { o.shareSent = true }
                    if (o.row.saved && o.carbs != o.row.figures.carbs) carbs(o.row.name, o.day)
                    foods.forEach { link.correct(it) }
                }
                if (o.moves) {
                    if (o.row.saved && o.to != null) carbs(o.row.name, o.day)
                    move(o)
                }
                o.time?.let {
                    o.timeSent = true
                    link.time(o.row, it)
                }
                aged(o)
                if (opened === o) opened = null
            } catch (e: MealException) {
                aged(o)
                o.failed = e.failure
                o.tried = true
                // Some of it may have been done.
                days.read(o.day)
            }
            o.doing = null
            underWay -= o
        }
    }

    /**
     * SparkyFitness moves an entry only from the day it is on, or once more to where it is. One whose move to another day failed may be on either, so that move
     * goes again before one to somewhere else.
     */
    private suspend fun move(o: Opened) {
        val to = o.to ?: o.day
        o.sent?.takeIf { it.second != o.from && it != o.mealtime to to }?.let { (mealtime, day) ->
            link.move(o.row, o.meal, o.from, mealtime, day)
            o.from = day
        }
        o.sent = o.mealtime to to
        link.move(o.row, o.meal, o.from, o.mealtime, to)
    }

    private fun aged(o: Opened) = setOf(o.day, o.to ?: o.day).forEach { old[it to o.row.id] = days.asked }

    /** It is gone from Food at once, and from SparkyFitness once Undo is over, also when he has left Food. One deleted before it waits no longer. */
    fun delete(o: Opened) {
        if (o.doing != null) return
        if (o.row.saved) carbs(o.row.name, o.day)
        val part = o.correction?.food?.takeIf { o.row.saved }
        val last = deleted
        val now = Deleted(o.day, o.row, part)
        gone += now.id
        deleted = now
        failed = null
        opened = null
        now.wait = scope.launch {
            delay(NowPanels.UNDO_FOR_MS)
            send(now)
        }
        if (last != null) {
            last.wait?.cancel()
            scope.launch { send(last) }
        }
    }

    fun undo() {
        val d = deleted ?: return
        d.wait?.cancel()
        gone -= d.id
        deleted = null
    }

    private suspend fun send(d: Deleted) {
        if (deleted === d) deleted = null
        try {
            if (d.part != null) link.delete(d.part, d.row) else link.delete(d.row)
        } catch (e: MealException) {
            gone -= d.id
            failed = e.failure
            // It may have been done.
            days.read(d.day)
        }
    }

    /** A [row] of [day], or only the food [part] of that saved meal. */
    class Deleted(val day: LocalDate, val row: DiaryRow, val part: DiaryFood?) {
        val id get() = part?.id ?: row.id
        val name get() = part?.name ?: row.name
        var wait: Job? = null
    }
}

/** A [row] of [meal] on [day] as he opened it, and what he does with it. Nothing he picks is asked of SparkyFitness before his Save. */
@Stable
internal class Opened(val day: LocalDate, val meal: DiaryMeal, val row: DiaryRow) {
    /** What he corrects: the food, or one of the saved meal's; null while the meal itself is on screen. */
    var correction by mutableStateOf(if (row.saved) null else Correction(row.foods.single()))
        private set
    /** Another mealtime, day and time of day that he picked. */
    var mealtime by mutableStateOf<Mealtime?>(null)
        private set
    var to by mutableStateOf<LocalDate?>(null)
        private set
    var time by mutableStateOf<LocalTime?>(null)
        private set
    /** How much of the saved meal he had, of what the diary has; null while [other], which he types, is no amount. */
    val share get() = other?.let(::amount) ?: picked.takeIf { other == null }
    private var picked by mutableStateOf(1.0)
    var other by mutableStateOf<String?>(null)
        private set
    /** What SparkyFitness is asked for now. */
    var doing by mutableStateOf<String?>(null)
    var failed by mutableStateOf<MealFailure?>(null)
    /** Each was sent: when that failed, SparkyFitness may have made it all the same, so putting it back is a change too. */
    var sent: Pair<Mealtime?, LocalDate>? = null
    var shareSent by mutableStateOf(false)
    var timeSent = false
    /** The day the entry was last known to be on. */
    var from = day
    /** A change failed. */
    var tried = false

    val part get() = row.saved && correction != null
    val moves get() = mealtime != null || to != null
    private val shared get() = share != 1.0 || shareSent
    /** None of its foods opens while something of the meal itself is picked: saving the food would leave that out. */
    val opens get() = !differs
    /** The saved meal's foods at his [share] of them. */
    val foods get() = share.let { by -> if (by == null || by == 1.0) row.foods else row.foods.map { it.copy(quantity = it.quantity * by) } }
    /** The foods whose amount or figures go to SparkyFitness. */
    val corrected: List<DiaryFood> get() = when (val c = correction) {
        null -> if (shared) foods else emptyList()
        else -> listOfNotNull(c.corrected.takeIf { c.changed })
    }
    /** The saved meal as Meal takes it, to eat again (#443); null when a food of it cannot be worked out, or with something picked here. */
    val again: Meal? get() = if (differs || correction != null) null else row.foods.mapNotNull { it.again }.takeIf { it.size == row.foods.size }?.let { Meal(row.name, it) }
    /** What it comes to as it stands on screen: the saved meal, also while one food of it is corrected. */
    val carbs get() = Figures.sum((correction?.let { c -> row.foods.map { if (it.id == c.food.id) c.corrected ?: it else it } } ?: foods).map { it.figures }).carbs
    /** Something differs, though what he types may be no amount yet. */
    val differs get() = (correction?.changed ?: shared) || moves || time != null
    val saves get() = differs && if (correction != null) correction?.run { corrected != null || !changed } == true else share != null

    fun pick(mealtime: Mealtime) = change { this.mealtime = mealtime.takeIf { sent != null || !it.has(meal.type) } }
    fun pick(to: LocalDate) = change { this.to = to.takeIf { sent != null || it != day } }
    fun pick(time: LocalTime) = change { this.time = time.takeIf { timeSent || it != row.time?.truncatedTo(ChronoUnit.MINUTES) } }
    fun pick(share: Double) = change { picked = share; other = null }
    fun type(share: String) = change { other = share }

    fun open(food: DiaryFood) = show(Correction(food))
    fun back() = show(null)

    private fun show(correction: Correction?) = change {
        this.correction = correction
        failed = null
    }

    /** What he picked while it is saved would be lost. */
    private inline fun change(it: () -> Unit) { if (doing == null) it() }

    companion object {
        /** "All" first; Other is typed. */
        val SHARES = listOf(1.0, 0.5, 0.75, 1.5)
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
    /** An entry may lack a figure, and is then no food to send, but nor is it changed until he types. */
    val changed get() = sent || corrected?.let { it != food } ?: (amount != had || typed.any { (figure, text) -> text != shown(figure) })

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

    /** At his amount. It cannot be corrected. */
    val fiber get() = scaled.fiber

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
