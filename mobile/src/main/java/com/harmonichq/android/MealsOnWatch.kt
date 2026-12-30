package com.harmonichq.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.now.SpokenMeals
import com.harmonichq.watch.WatchFood
import com.harmonichq.watch.WatchMeal
import com.harmonichq.watch.WatchMeals
import com.harmonichq.watch.WatchSaved
import com.harmonichq.watch.WatchSpeak
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Meal's [SpokenMeals] as the watch link asks for them (#430): the link runs beside the main thread, and they are on it. */
internal class MealsOnWatch(private val app: Context, private val meals: MealLink = SparkyFitnessLink.of(app), private val spoken: () -> SpokenMeals? = SpokenMeals::current) : WatchMeals {
    override val speak get() = when {
        // Android 13 is the first that lets an app hand over a recording.
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || meals.account !is MealAccount.Connected -> null
        app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> WatchSpeak.MIC
        ListeningService.up && spoken() != null -> WatchSpeak.READY
        else -> WatchSpeak.OPEN
    }

    override var logged: String?
        get() = spoken()?.logged
        set(meal) { spoken()?.logged = meal }

    override fun askForMicrophone() = MicrophonePrompt.again(app)

    override suspend fun workOut(meal: String, words: String): WatchMeal = here { workOut(meal, words) }
        ?.run { WatchMeal(foods.map { WatchFood(it.name, it.under, it.unsure, it.carbs) }, leftOut, total) } ?: WatchMeal(emptyList())

    override suspend fun save(meal: String): WatchSaved = when (val save = here { save(meal) }) {
        SpokenMeals.Save.Saved -> WatchSaved(WatchSaved.Outcome.SAVED)
        SpokenMeals.Save.Changed, null -> WatchSaved(WatchSaved.Outcome.CHANGED)
        is SpokenMeals.Save.Not -> WatchSaved(WatchSaved.Outcome.NOT_SAVED, save.why.words)
    }

    override suspend fun take(meal: String) = here { take(meal) } == true

    override suspend fun giveBack(meal: String) {
        here { giveBack(meal) }
    }

    override suspend fun fed(meal: String, request: String, bolus: Boolean, grams: Int) {
        here { fed(meal, request, bolus, grams) }
    }

    override suspend fun typed(grams: Int, request: String, bolus: Boolean) = here { typed(grams, request, bolus) } == true

    private suspend fun <T> here(ask: suspend SpokenMeals.() -> T): T? = withContext(Dispatchers.Main) { spoken()?.ask() }
}

/** Whether Android's prompt for the microphone was shown (#430): once, and once more after he tapped the microphone on the watch with it off. */
internal object MicrophonePrompt {
    /** Kept with the prompt for notifications, in the file a new phone does not get. */
    const val FILE = "harmonic-asked"
    private const val KEY = "microphone"

    private fun file(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun shown(context: Context) = file(context).getBoolean(KEY, false)
    fun wasShown(context: Context) = file(context).edit().putBoolean(KEY, true).apply()
    fun again(context: Context) = file(context).edit().putBoolean(KEY, false).apply()
}
