package com.harmonichq.ui.food

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.DayFood
import com.harmonichq.meals.DiaryFood
import com.harmonichq.meals.DiaryRow
import com.harmonichq.meals.Figures
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.ui.meals.FakeMeals
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Correcting, moving and deleting what he ate (#431), through the shell against a fake SparkyFitness. Every food and figure is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class FoodChangeTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = FakeNow(inRange())
    private val meals = FakeMeals()
    private val apple = FakeFood.TODAY.meals[1].rows[1]
    private val sandwich = FakeFood.sandwich

    private fun lunch(food: DayFood = FakeFood.TODAY) {
        meals.days[now.today] = food
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = meals) }
        rule.onNode(hasContentDescription("Food") and isSelectable()).performClick()
        rule.onNode(hasContentDescription("Lunch", substring = true) and hasClickAction()).performClick()
    }
    /** What a panel shows takes no tap until it has stood. */
    private fun stand() { rule.waitForIdle(); rule.mainClock.advanceTimeBy(1_000); rule.waitForIdle() }
    private fun tap(words: String) {
        rule.onAllNodes(hasText(words) and hasClickAction()).onLast().performClick()
        stand()
    }
    private fun box(name: String) = rule.onNode(hasSetTextAction() and hasText(name))
    private fun type(name: String, text: String) = box(name).performTextReplacement(text)
    private fun box(name: String, text: String) = box(name).assertTextContains(text)
    private val save get() = rule.onNodeWithText("Save")
    private fun pick(mealtime: String) {
        rule.onNode(hasText("Meal") and hasText("Lunch") and hasClickAction()).performClick()
        rule.onAllNodesWithText(mealtime).onLast().performClick()
        stand()
    }
    private fun closed() = rule.onNodeWithText("Delete").assertDoesNotExist()

    @Test
    fun anotherAmountScalesTheFiguresAndSaveIsDarkUntilSomethingDiffers() {
        lunch()
        tap("Apple")
        for ((name, figure) in listOf("Calories" to "95", "Carbs" to "25", "Protein" to "0", "Fat" to "0")) box(name, figure)
        save.assertIsNotEnabled()
        type("Amount", "2")
        box("Calories", "190")
        box("Carbs", "50")
        type("Amount", "1")
        save.assertIsNotEnabled()
        for (none in listOf("", "0", "0.")) {
            type("Amount", none)
            save.assertIsNotEnabled()
        }
        type("Amount", "2")
        type("Fat", "")
        save.assertIsNotEnabled()
        type("Fat", "0")
        tap("Save")
        // The figures of one stay exactly the entry's.
        assertEquals(listOf<Any>(apple.foods.single().copy(quantity = 2.0)), meals.changes)
        closed()
        assertEquals(2, meals.daysRead.size)
    }

    @Test
    fun aFigureHeTypesStaysWhateverTheAmount() {
        lunch()
        tap("Apple")
        type("Calories", "120")
        save.assertIsEnabled()
        type("Amount", "2")
        box("Calories", "120")
        box("Carbs", "50")
        tap("Save")
        val sent = meals.changes.single() as DiaryFood
        assertEquals(Figures(120.0, 0.0, 50.0, 0.0), sent.figures)
        assertEquals(2.0 to "Apple", sent.quantity to sent.name)
    }

    /** A figure SparkyFitness lacks is an empty box, and never 0. */
    @Test
    fun aMissingFigureIsHisToFillBeforeASave() {
        lunch(FakeFood.day(150, 2000, null, FakeFood.meal("Lunch", FakeFood.one("Stew", "1 bowl", 150, null, 12, 5))))
        tap("Stew")
        type("Amount", "2")
        save.assertIsNotEnabled()
        type("Protein", "9")
        tap("Save")
        assertEquals(Figures(300.0, 9.0, 24.0, 10.0), (meals.changes.single() as DiaryFood).figures)
    }

    @Test
    fun aFoodMovesWithSaveAndASavedMealAtOnce() {
        lunch()
        tap("Apple")
        pick("Snack")
        assertEquals(emptyList<Any>(), meals.changes)
        tap("Save")
        assertEquals(listOf<Any>(Triple(apple, now.today, Mealtime.Snack)), meals.changes)
        closed()
        tap("Turkey sandwich")
        rule.onNodeWithText("533 calories").assertExists()
        pick("Dinner")
        assertEquals(Triple(sandwich, now.today, Mealtime.Dinner), meals.changes.last())
        closed()
    }

    /** The amount is taken and the move fails: Save again sends both, and both end right. */
    @Test
    fun aMoveThatFailsAfterTheAmountSaysSoAndSaveAgainEndsWithBoth() {
        lunch()
        tap("Apple")
        type("Amount", "2")
        pick("Snack")
        meals.refused += listOf(null, MealFailure.CantReach)
        tap("Save")
        rule.onNodeWithText(MealFailure.CantReach.words).assertExists()
        box("Amount", "2")
        rule.onNode(hasText("Meal") and hasText("Snack")).assertExists()
        tap("Save")
        val twice = apple.foods.single().copy(quantity = 2.0)
        assertEquals(listOf<Any>(twice, Triple(apple, now.today, Mealtime.Snack), twice, Triple(apple, now.today, Mealtime.Snack)), meals.changes)
        closed()
    }

    /** SparkyFitness may have taken what failed, so putting it back is a change too. */
    @Test
    fun afterAFailedSaveTheOldAmountAndMealCanBeSaved() {
        lunch()
        tap("Apple")
        type("Amount", "2")
        pick("Snack")
        meals.refused += listOf(null, MealFailure.CantReach)
        tap("Save")
        type("Amount", "1")
        rule.onNode(hasText("Meal") and hasText("Snack") and hasClickAction()).performClick()
        rule.onAllNodesWithText("Lunch").onLast().performClick()
        stand()
        tap("Save")
        assertEquals(listOf<Any>(apple.foods.single(), Triple(apple, now.today, Mealtime.Lunch)), meals.changes.takeLast(2))
    }

    @Test
    fun aFoodInASavedMealHasBackToItAndNoMealOfItsOwn() {
        lunch()
        tap("Turkey sandwich")
        tap("Sourdough bread")
        rule.onNode(hasText("Meal") and hasText("Lunch")).assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        stand()
        rule.onNodeWithText("533 calories").assertExists()
        tap("Cheddar")
        tap("Delete")
        assertEquals(listOf<Any>("delete Cheddar of m1"), meals.changes)
        closed()
    }

    /** A move of the whole meal that failed is not sent with one food of it. */
    @Test
    fun aFoodsSaveMovesNoMeal() {
        lunch()
        tap("Turkey sandwich")
        meals.refused += MealFailure.CantReach
        pick("Dinner")
        tap("Cheddar")
        save.assertIsNotEnabled()
        type("Amount", "2")
        tap("Save")
        assertEquals(2, meals.changes.size)
        assertEquals("Cheddar", (meals.changes.last() as DiaryFood).name)
    }

    /** SparkyFitness may have taken it, so the meal on screen could be wrong: Back goes to the day, read again. */
    @Test
    fun backFromAFoodWhoseChangeFailedClosesToTheDay() {
        lunch()
        tap("Turkey sandwich")
        tap("Cheddar")
        type("Amount", "2")
        meals.refused += MealFailure.CantReach
        tap("Save")
        rule.onNodeWithText(MealFailure.CantReach.words).assertExists()
        rule.onNodeWithContentDescription("Back").performClick()
        stand()
        closed()
        assertEquals(2, meals.daysRead.size)
    }

    /** He closes the panel while it saves and opens the food again: it is still being saved, and takes nothing more. */
    @Test
    fun closedDuringAChangeItOpensAgainStillUnderWay() {
        meals.holdChange = CompletableDeferred()
        lunch()
        tap("Apple")
        type("Amount", "2")
        tap("Save")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        stand()
        rule.onNodeWithText("Saving").assertDoesNotExist()
        tap("Apple")
        rule.onNodeWithText("Saving").assertExists()
        type("Amount", "3")
        box("Amount", "2")
        meals.refused += MealFailure.CantReach
        rule.runOnIdle { meals.holdChange!!.complete(Unit) }
        stand()
        rule.onNodeWithText(MealFailure.CantReach.words).assertExists()
        save.assertIsEnabled()
        assertEquals(1, meals.changes.size)
    }

    @Test
    fun deleteSendsOnlyWhatHeOpened() {
        lunch()
        tap("Apple")
        tap("Delete")
        closed()
        tap("Turkey sandwich")
        tap("Delete")
        closed()
        assertEquals(listOf<Any>("delete Apple", "delete m1"), meals.changes)
    }

    @Test
    fun aChangeUnderWayTakesNoSecondTap() {
        meals.holdChange = CompletableDeferred()
        lunch()
        tap("Apple")
        type("Amount", "2")
        tap("Save")
        rule.onNodeWithText("Saving").assertExists()
        rule.onNodeWithText("Delete").assertDoesNotExist()
        rule.onNodeWithText("Save").assertDoesNotExist()
        rule.onNode(hasText("Meal") and hasText("Lunch") and hasClickAction()).assertIsNotEnabled()
        rule.runOnIdle { meals.holdChange!!.complete(Unit) }
        stand()
        closed()
        assertEquals(1, meals.changes.size)
    }

    /** Delete asks nothing first, so a second tap meant for a row does not land on it. */
    @Test
    fun aTapAsThePanelOpensDeletesNothing() {
        lunch()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onAllNodes(hasText("Apple") and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(450)
        rule.waitForIdle()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<Any>(), meals.changes)
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        assertEquals(1, meals.changes.size)
    }

    @Test
    fun noChangeTouchesTheCarbsInHarmonic() {
        lunch()
        tap("Apple")
        type("Carbs", "40")
        tap("Save")
        tap("Apple")
        tap("Delete")
        assertEquals(2, meals.changes.size)
        assertEquals(emptyList<String>(), now.sent)
    }
}
