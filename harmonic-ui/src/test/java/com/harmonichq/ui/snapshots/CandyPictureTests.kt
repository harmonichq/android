package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.Outcome
import com.harmonichq.meals.Diary
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.PastMeal
import com.harmonichq.ui.meals.ClaudeAccount
import com.harmonichq.ui.meals.FakeClaude
import com.harmonichq.ui.meals.FakeMeals
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import java.io.File
import java.time.Instant
import java.time.LocalTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Candy (#427) as docs/design/candy.md draws it: each has the name of its drawing in mockups/now. Every food and figure is made up. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class CandyPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val meals = FakeMeals().apply { candies = FakeMeals.CANDIES; found = FakeMeals.BANANAS }
    private val now = FakeNow(inRange()).apply { answer = { _, id -> Answer(id, Outcome.LOGGED) } }

    @Test fun cd1() = log("cd1-log") {}
    @Test fun cd2() = log("cd2-count") { field("Skittles").performTextInput("12") }
    @Test fun cd3() = log("cd3-grams") { tap("Grams"); field("Carbs").performTextInput("15") }
    @Test fun cd4() = log("cd4-find") { find() }
    @Test fun cd5() = log("cd5-found") { find(); tap("Banana") }
    @Test fun cd6() = log("cd6-meal") {
        val today = Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalDate()
        fun had(days: Long, vararg names: String) = PastMeal("b$days", Meal(names.joinToString(", "), names.map { Ingredient(it, "30 g", 30.0, Macros(100, 20, 1, 1)) }), today.minusDays(days), "blood sugar", LocalTime.of(2, 0))
        meals.past = listOf(had(1, "Cereal", "milk", "Skittles"), had(3, "Peanut butter toast", "juice"), had(9, "Peanut butter toast", "juice"))
        tap("Meal")
    }
    @Test fun logged() = log("logged") { field("Skittles").performTextInput("12"); tap("Log 11 g") }
    @Test fun cd14() = log("cd14-none") { rule.runOnIdle { meals.candies = emptyList() }; close(); tap("Log carbs") }
    @Test fun cd7() = settings("cd7-settings")
    @Test fun cd8() = settings("cd8-candy", "Candy")
    @Test fun cd9() = settings("cd9-add", "Candy", "Add candy") { sour() }
    @Test fun cd10() = settings("cd10-match", "Candy", "Add candy") { sour(); tap("Sour Patch Kids") }
    @Test fun cd15() = settings("cd15-filled", "Candy", "Add candy") { sour(); tap("Sour Patch Kids"); field("Pieces").performTextInput("8") }
    @Test fun new() = settings("new", "Candy", "Add candy") { sour(); tap("“sour patch”") }
    @Test fun cd11() = settings("cd11-edit", "Candy", "Starburst")
    @Test fun cd17() = settings("cd17-changed", "Candy", "Starburst") { rule.onNodeWithContentDescription("Name").performTextReplacement("Starburst minis") }
    @Test fun cd12() { meals.waiting = Diary.Waiting(2, MealFailure.CantReach); settings("cd12-waiting", "SparkyFitness") }
    @Test fun cd13() { meals.hasLows = false; settings("cd13-nocategory", "SparkyFitness") }
    @Test fun cd16() { meals.waiting = Diary.Waiting(2, MealFailure.CantReach); settings("cd16-notsent") }

    private fun find() { tap("Find a food"); rule.onNodeWithContentDescription("Find a food").performTextInput("banana"); rule.mainClock.advanceTimeBy(600) }
    private fun sour() { meals.found = FakeMeals.SOUR.take(2); rule.onNodeWithContentDescription("Name").performTextInput("sour patch"); rule.mainClock.advanceTimeBy(600) }

    private fun open() = rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = meals, claude = FakeClaude(ClaudeAccount.Connected)) }

    private fun log(name: String, steps: () -> Unit) {
        open()
        tap("Log carbs")
        steps()
        shot(name)
    }

    private fun settings(name: String, vararg pages: String, steps: () -> Unit = {}) {
        open()
        rule.onNodeWithContentDescription("Settings").performClick()
        pages.forEach(::tap)
        steps()
        shot(name)
    }

    private fun close() { rule.waitForIdle(); rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() } }

    private fun tap(words: String) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
        rule.onAllNodes(hasText(words) and hasClickAction() and !hasSetTextAction()).onLast().performClick()
        rule.waitForIdle()
    }

    private fun field(name: String) = rule.onAllNodes(hasSetTextAction() and hasText(name)).onLast()

    private fun shot(name: String) {
        val path = "src/test/snapshots/roborazzi/CandyPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
