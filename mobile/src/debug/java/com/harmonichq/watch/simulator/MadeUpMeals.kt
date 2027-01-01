package com.harmonichq.watch.simulator

import android.app.NotificationManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.harmonichq.android.MealsOnWatch
import com.harmonichq.android.StatusNotification
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Library
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Past
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Recipes
import com.harmonichq.meals.Said
import com.harmonichq.meals.Sorted
import com.harmonichq.meals.SparkyFitness
import com.harmonichq.ui.meals.ClaudeAccount
import com.harmonichq.ui.meals.ClaudeLink
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.SpokenMeals
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.watch.WatchLink
import com.harmonichq.watch.WatchMeals
import kotlinx.coroutines.delay
import timber.log.Timber
import java.io.File
import java.time.ZoneId

/**
 * A made-up SparkyFitness and Claude for a meal spoken into the watch (#430). Every food he names, between "and"s, has 20 g of carbs. The meal is
 * worked out and saved by the app's own Meal, and nothing leaves the phone but what Android's speech recognizer does with the sound.
 */
class MadeUpMeals(app: Context) {
    private val server = object : MealLink by MealLink.None {
        override val account = MealAccount.Connected("made-up.invalid")
        private val saved = mutableListOf<Pair<Meal, Long>>()
        override suspend fun estimate(words: String, brand: String?) = Meal(words, listOf(Ingredient(words, "1 serving", 1.0, Macros(100, 20, 2, 1))))
        override suspend fun past(nowMs: Long, kept: List<PastMeal>) = Past(emptyList())
        override suspend fun library() = Library()
        override suspend fun recipes() = Recipes()
        override suspend fun saved(meal: Meal, atMs: Long) = SparkyFitness.Kept("made-up").takeIf { meal to atMs in saved }
        override suspend fun save(meal: Meal, atMs: Long, mealtime: Mealtime): String {
            saved += meal to atMs
            Timber.tag(SimulatedPump.TAG).i("meal saved: ${meal.ingredients.size} foods, ${meal.total.carbs} g, ${mealtime.words}")
            return "made-up"
        }
    }
    private val claude = object : ClaudeLink by ClaudeLink.None {
        override val account = ClaudeAccount.Connected
        override suspend fun sort(words: String, meals: List<PastMeal>, recipes: Recipes, saved: List<Ingredient>, brands: List<String>, nowMs: Long) = Sorted(words.split(" and ").map { Said.Food(it.trim()) }, null)
    }
    private val now = object : NowLink by NowLink.None {
        override var state by mutableStateOf(at())
        override fun refresh() { state = at() }
        private fun at() = NowState(nowMs = System.currentTimeMillis(), zone = ZoneId.systemDefault())
    }

    private val spoken = SpokenMeals.of(now, PumpLink.None, server, claude)
    val onWatch: WatchMeals = MealsOnWatch(app, server) { spoken }

    init {
        // Harmonic's screens do this; they may not have been opened.
        Snapshot.registerGlobalWriteObserver { app.mainExecutor.execute(Snapshot::sendApplyNotifications) }
        // The pump service's notification, which the service that listens waits for, unless that service is running.
        val manager = app.getSystemService(NotificationManager::class.java)
        if (manager.activeNotifications.none { it.id == StatusNotification.ID }) StatusNotification(app).run { manager.notify(StatusNotification.ID, build(glance(null, false), null)) }
    }

    companion object {
        /** Hands [recording] to [link] as the watch does, in its pieces and at its pace. The answers are the link's. */
        suspend fun speak(link: WatchLink, recording: File) {
            val meal = "sim-${System.currentTimeMillis()}"
            suspend fun send(type: String, vararg fields: Pair<String, Any>) =
                link.handle(mapOf("v" to WatchLink.VERSION, "type" to type, "id" to "$meal-$type", "sentAt" to System.currentTimeMillis() / 1000, "meal" to meal) + fields)
            val pieces = recording.readBytes().toList().chunked(PIECE)
            pieces.forEachIndexed { n, piece ->
                delay(piece.size * 1000L / BYTES_A_SECOND)
                send("sound", "n" to n, "sound" to piece)
            }
            Timber.tag(SimulatedPump.TAG).i("spoke ${recording.name}: ${pieces.size} pieces")
            send("soundEnd", "pieces" to pieces.size)
        }

        private const val PIECE = 16_384
        private const val BYTES_A_SECOND = 3_500
    }
}
