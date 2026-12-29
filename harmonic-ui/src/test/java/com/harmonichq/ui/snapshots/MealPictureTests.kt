package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.MealFailure
import com.harmonichq.ui.meals.FakeMeals
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.day
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

/** Describe meal (#410) in every state docs/design/describe-meal.md lists. Every food and figure is made up. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class MealPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val meals = FakeMeals()

    @Test fun bolus() = picture("bolus") {}
    @Test fun words() = picture("words") { type() }
    @Test fun eaten() = picture("eaten") { eatenBefore(); tap("Describe meal") }
    @Test fun eatenFound() = picture("eatenFound") { find("milk") }
    @Test fun eatenApprove() = picture("eatenApprove") { find("iced latte"); pick("Milk Coffee") }
    @Test fun eatenNoAnswer() = picture("eatenNoAnswer") { meals.pastFailure = MealFailure.CantReach; tap("Describe meal") }
    @Test fun fixAmount() = picture("fixAmount") {
        find("iced latte")
        pick("Milk Coffee")
        pick("Whole milk")
        rule.mainClock.advanceTimeBy(600)
        rule.onNode(hasSetTextAction() and hasText("Amount")).performTextReplacement("120")
    }
    @Test fun logEaten() = picture("logEaten", "Log carbs") { eatenBefore(); tap("Describe meal") }
    @Test fun estimating() = picture("estimating") { meals.hold = CompletableDeferred(); describe() }
    @Test fun noAnswer() = picture("noAnswer") { meals.failure = MealFailure.CantReach; describe() }
    @Test fun approve() = picture("approve") { describe() }
    @Test fun approveNine() = picture("approveNine") { meals.meal = FakeMeals.DINNER; describe() }
    @Test fun saving() = picture("saving") { describe(); meals.hold = CompletableDeferred(); tap("Save, use 62 g") }
    @Test fun notSaved() = picture("notSaved") { describe(); meals.failure = MealFailure.CantReach; tap("Save, use 62 g") }
    @Test fun savedAfterAll() = picture("savedAfterAll") {
        describe()
        meals.failure = MealFailure.TooSlow
        meals.keepsAnyway = true
        tap("Save, use 62 g")
        meals.failure = null
        rule.onNodeWithContentDescription("Back").performClick()
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithContentDescription("Meal").performTextInput(" and rice")
        tap("Estimate")
    }
    @Test fun leftNotSaved() = picture("leftNotSaved") { leave() }
    @Test fun leftSaved() = picture("leftSaved") { leave(); meals.failure = null; tap("Try again, save only") }
    @Test fun tooMany() = picture("tooMany") { meals.meal = FakeMeals.FEAST; describe() }
    @Test fun fix() = picture("fix") { describe(); rule.onNodeWithText("Teriyaki sauce", substring = true).performClick(); rule.mainClock.advanceTimeBy(300) }
    @Test fun saved() = picture("saved") { describe(); tap("Save, use 62 g") }
    @Test fun addsOne() = picture("addsOne") { describe(); tap("Save, use 62 g"); meals.meal = FakeMeals.COOKIE; describe() }
    @Test fun log() = picture("log", "Log carbs") {}
    @Test fun logApprove() = picture("logApprove", "Log carbs") { meals.meal = FakeMeals.COOKIE; describe() }
    @Test fun logSaved() = picture("logSaved", "Log carbs") { meals.meal = FakeMeals.COOKIE; describe(); tap("Save, use 28 g") }
    @Test fun settings() = settings("settings", MealAccount.Connected("food.example.com"), page = false)
    @Test fun settingsConnect() = settings("settingsConnect", MealAccount.NotConnected())
    @Test fun settingsRefused() = settings("settingsRefused", MealAccount.NotConnected("food.example.com", "API key refused"))
    @Test fun settingsConnected() = settings("settingsConnected", MealAccount.Connected("food.example.com"))

    /** A tap once what he reads has stood a moment. */
    private fun tap(words: String) {
        rule.mainClock.advanceTimeBy(600)
        rule.onNode(hasText(words) and hasClickAction()).performClick()
        rule.mainClock.advanceTimeBy(300)
    }

    private fun eatenBefore() {
        meals.past = FakeMeals.eaten(Instant.ofEpochMilli(inRange().nowMs).atZone(inRange().zone).toLocalDate())
        meals.foods = listOf(FakeMeals.OAT_MILK)
    }

    private fun find(words: String) {
        eatenBefore()
        tap("Describe meal")
        rule.onNodeWithContentDescription("Meal").performTextInput(words)
        rule.mainClock.advanceTimeBy(600)
    }

    private fun pick(name: String) {
        rule.mainClock.advanceTimeBy(600)
        rule.onNode(hasText(name, substring = true) and hasClickAction()).performClick()
        rule.mainClock.advanceTimeBy(300)
    }

    /** A save that failed, and Bolus opened again after it. */
    private fun leave() {
        describe()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        tap("Bolus")
        tap("Describe meal")
    }

    private fun type() {
        tap("Describe meal")
        rule.onNodeWithContentDescription("Meal").performTextInput(FakeMeals.WORDS)
        rule.mainClock.advanceTimeBy(300)
    }

    private fun describe() {
        type()
        tap("Estimate")
    }

    private fun picture(name: String, panel: String = "Bolus", steps: () -> Unit) {
        rule.setContent { HarmonicApp(pump = FakePump(connected(onBoard = 0.8)), now = FakeNow(inRange().copy(readings = day(212))), meals = meals) }
        tap(panel)
        // An answer still to come leaves its ring turning, which never settles.
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(600)
        steps()
        rule.mainClock.advanceTimeBy(600)
        shot(name)
    }

    private fun settings(name: String, account: MealAccount, page: Boolean = true) {
        meals.account = account
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = FakeNow(inRange()), meals = meals) }
        rule.onNodeWithContentDescription("Settings").performClick()
        if (page) rule.onNodeWithText("SparkyFitness").performClick()
        shot(name)
    }

    private fun shot(name: String) {
        val path = "src/test/snapshots/roborazzi/MealPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
