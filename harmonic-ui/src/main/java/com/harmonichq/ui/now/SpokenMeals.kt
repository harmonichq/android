package com.harmonichq.ui.now

import androidx.compose.runtime.snapshotFlow
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.ui.meals.ClaudeLink
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.pump.PumpLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A meal he spoke, in a [draft] of its own. The watch has it as [meal], null while a food has no figures, to be saved as his [mealtime]. */
internal class Spoken(val draft: MealEntry.Draft, val meal: Meal?, val mealtime: Mealtime) {
    /** Itself as saved, while [SpokenMeals.take] has its carbs, and what that took from the phone's offers. */
    var used = emptyList<MealEntry.Saved>()
    var held = emptyList<MealEntry.Saved>()
}

/**
 * The meals he speaks into the watch (#430), each by the id the watch gave it. Meal works them out and saves them as those he types there, and they are the
 * phone's too: one not saved is Meal's "Not finished", and the carbs of one that is saved are his to use once, on the watch or on the phone. It has no way to the pump.
 *
 * It works with the screens closed. Main thread only.
 */
class SpokenMeals internal constructor(private val link: NowLink, private val entry: MealEntry, private val scope: CoroutineScope) {
    /** A food as Meal shows it, with the line [under] it. With no [carbs] it has no figures. */
    class Food(val name: String, val under: String, val unsure: Boolean, val carbs: Int?)

    /** What came of his words: the [foods] in Meal's order, none when none was found, those he [leftOut] by name, and the [total], null when a food has no figures. */
    class Worked(val foods: List<Food>, val leftOut: List<String>, val total: Int?)

    /** What came of a save. */
    sealed interface Save {
        /** SparkyFitness has it, and its carbs are not used yet. */
        data object Saved : Save
        /** It is not as it went to the watch any more, or was finished or its carbs used on the phone. */
        data object Changed : Save
        data class Not(val why: MealFailure) : Save
    }

    /** The meal whose carbs the watch logged last. On any thread. */
    @Volatile var logged: String? = null

    private val spoken = mutableMapOf<String, Spoken>()
    private val saving = Mutex()

    /** [words] worked out as the meal [id]. */
    suspend fun workOut(id: String, words: String): Worked {
        link.refresh()
        val mine = entry.speak(words)
        snapshotFlow { mine.rows.none { it.waiting } }.first { it }
        link.refresh()
        val meal = mine.meal
        spoken[id] = Spoken(mine, meal, entry.settleMealtime(mine))
        val foods = mine.listed.takeUnless { all -> all.all { it.failure == MealFailure.NoFood } }.orEmpty()
        return Worked(foods.map { Food(it.title, it.under, it.food?.unsure == true, it.food?.macros?.carbs) }, mine.leftOut.values.flatten(), meal?.total?.carbs)
    }

    /** Saves the meal [id], once however often it is asked. It runs to its end, even when the watch goes. */
    suspend fun save(id: String): Save = scope.async {
        saving.withLock {
            link.refresh()
            spoken[id]?.let { entry.save(it) } ?: Save.Changed
        }
    }.await()

    /** The carbs of the saved meal [id] are used now, unless they were already: false. The phone offers none from then on. */
    fun take(id: String): Boolean {
        val s = spoken[id] ?: return false
        val mine = entry.savedAs(s) ?: return false
        s.held = entry.take(mine) ?: return false
        s.used = mine
        return true
    }

    /** The bolus or carbs [take] was for are known not to have been recorded. */
    fun giveBack(id: String) {
        val s = spoken[id] ?: return
        entry.release(s.held, s.used)
        s.held = emptyList()
        s.used = emptyList()
    }

    /** What [take] was for was sent in a [bolus] or logged, by the request [request], which had [grams]. */
    fun fed(id: String, request: String, bolus: Boolean, grams: Int) {
        link.refresh()
        entry.fed(spoken[id]?.used.orEmpty(), bolus, request, grams)
    }

    /** Whether [grams], which he typed on the watch and which were sent in a [bolus] or logged by the request [request], are a saved meal's, by hand as on the phone. Once for each meal. */
    fun typed(grams: Int, request: String, bolus: Boolean): Boolean {
        link.refresh()
        val meal = listOf(entry.typed(grams) ?: return false)
        entry.spend(meal)
        entry.fed(meal, bolus, request, grams, typed = true)
        return true
    }

    companion object {
        /** Those of the process's own Meal; null until Harmonic was opened. */
        fun current(): SpokenMeals? = NowPanels.current?.spoken

        /** As [current], over links of the caller's own. */
        fun of(link: NowLink, pump: PumpLink, meals: MealLink, claude: ClaudeLink): SpokenMeals = NowPanels.of(link, pump, emptyList(), meals, claude).spoken
    }
}
