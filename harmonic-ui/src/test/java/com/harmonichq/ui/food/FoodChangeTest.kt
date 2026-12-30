package com.harmonichq.ui.food

import android.os.Looper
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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.DayFood
import com.harmonichq.meals.DiaryFood
import com.harmonichq.meals.DiaryRow
import com.harmonichq.meals.Figures
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.MealLine
import com.harmonichq.meals.Mealtime
import com.harmonichq.ui.day.Bolus
import com.harmonichq.ui.day.CarbEntry
import com.harmonichq.ui.day.DayState
import com.harmonichq.ui.day.DayText
import com.harmonichq.ui.day.FakeDay
import com.harmonichq.ui.day.sunday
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

/** Correcting, moving and deleting what he ate (#431), through the shell against a fake SparkyFitness. Every food and figure is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class FoodChangeTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = FakeNow(inRange())
    private val meals = FakeMeals()
    private val day = FakeDay(DayState(now.today))
    private val apple = FakeFood.TODAY.meals[1].rows[1]
    private val sandwich = FakeFood.sandwich

    private fun lunch(food: DayFood = FakeFood.TODAY) {
        meals.days[now.today] = food
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = meals, day = day) }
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
    private fun undoOver() { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11)); stand() }
    private fun row(name: String, value: String) = rule.onNode(hasText(name) and hasText(value) and hasClickAction())
    private fun share(share: String, from: String = "All") {
        row("Amount", from).performClick()
        rule.onAllNodesWithText(share).onLast().performClick()
        stand()
    }
    private val yesterday get() = now.today.minusDays(1)
    private fun pickYesterday(from: String = "Today") {
        row("Day", from).performClick()
        rule.onNodeWithContentDescription(DayText.date(yesterday), substring = true).performClick()
        stand()
    }
    private fun shownDay(from: LocalDate, to: LocalDate) {
        rule.onNodeWithText(DayText.date(from)).performClick()
        rule.onNodeWithContentDescription(DayText.date(to), substring = true).performClick()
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
        assertEquals(2, meals.daysRead.count { it == now.today })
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

    /** It goes with the amount, has no box, and is not there where the entry does not say. */
    @Test
    fun fiberIsAFigureHeOnlyReads() {
        lunch()
        tap("Apple")
        rule.onNodeWithText("4 g").assertExists()
        type("Amount", "2")
        rule.onNodeWithText("8 g").assertExists()
        rule.onNode(hasSetTextAction() and hasText("Fiber")).assertDoesNotExist()
        box("Carbs", "50")
        tap("Save")
        tap("Turkey sandwich")
        tap("Cheddar")
        rule.onNodeWithText("Fiber").assertDoesNotExist()
    }

    /** Its foods are Meal's rows at the clock's mealtime, and only Meal's own Save saves them. */
    @Test
    fun eatAgainOpensMealWithTheFoodsAndSavesNothing() {
        now.recorded = { false }
        lunch()
        tap("Apple")
        rule.onNodeWithText("Eat again").assertDoesNotExist()
        tap("Delete")
        tap("Turkey sandwich")
        share("1/2")
        rule.onNodeWithText("Eat again").assertDoesNotExist()
        share("All", from = "1/2")
        tap("Eat again")
        closed()
        for (food in sandwich.foods) rule.onAllNodesWithText(food.name).onLast().assertExists()
        rule.onNode(hasText(Mealtime.at(LocalTime.of(14, 30)).words) and hasClickAction() and !hasContentDescription("calories", substring = true)).assertExists()
        assertEquals(emptyList<Any>(), meals.changes.filter { "Cheddar" in "$it" })
        assertEquals(emptyList<Any>(), meals.saved)
        tap("Save")
        val (meal, _) = meals.saved.single()
        assertEquals(sandwich.foods.map { it.name to it.amount }, meal.ingredients.map { it.name to it.portion })
        assertEquals(45, meal.total.carbs)
        val approved = meals.lines<MealLine.Approved>().single()
        assertEquals("the record says which meal it repeats", List(4) { "past meal" to "m1" }, approved.foods.map { it.from to it.pastMeal })
        assertEquals(now.state.nowMs, approved.ate)
        assertEquals(approved.meal to "d1", meals.lines<MealLine.InDiary>().single().run { this.meal to diary })
        tap("Log carbs")
        tap("Log 45 g")
        assertEquals(MealLine.Fed(approved.meal, now.state.nowMs, "carbs", now.sent.single().substringAfterLast(' '), 7, 45, 45, typed = false), meals.lines<MealLine.Fed>().single())
    }

    /** He closed Meal before the save was done. The meal it saved does not stand in for the one he asks for now. */
    @Test
    fun eatAgainAfterASaveHeDidNotWaitForOpensTheMealHeTapped() {
        lunch()
        tap("Turkey sandwich")
        tap("Eat again")
        val save = CompletableDeferred<Unit>()
        meals.hold = save
        tap("Save")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        stand()
        rule.runOnIdle { meals.hold = null; save.complete(Unit) }
        stand()
        tap("Turkey sandwich")
        tap("Eat again")
        tap("Save")
        assertEquals(2, meals.saved.size)
    }

    /** From Food he does not see that a meal waits, so it still does after he closes Eat again, or adds to it and saves it. */
    @Test
    fun eatAgainKeepsAMealThatWaits() {
        lunch()
        fun back() {
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            stand()
        }
        fun waits(name: String) {
            rule.onNode(hasText("Meal") and hasClickAction()).performClick()
            stand()
            rule.onNodeWithText("Not finished").assertExists()
            rule.onNodeWithText(name).assertExists()
        }
        rule.onNode(hasText("Meal") and hasClickAction()).performClick()
        stand()
        rule.onNode(hasSetTextAction()).performTextInput("Toast")
        stand()
        tap("Add")
        back()
        waits("Toast")
        back()
        tap("Turkey sandwich")
        tap("Eat again")
        back()
        waits("Toast")
        back()
        tap("Turkey sandwich")
        tap("Eat again")
        rule.onNodeWithText("Cheddar").assertExists()
        tap("Save")
        back()
        waits("Toast")
        back()
        // One he changed is his own, also with the same foods.
        tap("Turkey sandwich")
        tap("Eat again")
        tap("Turkey sandwich")
        rule.onNodeWithContentDescription("Name").performTextReplacement("Second lunch")
        tap("Done")
        back()
        waits("Second lunch")
    }

    /** SparkyFitness lacks a figure of one of its foods, so Meal could not add it up. */
    @Test
    fun aMealThatCannotBeWorkedOutHasNoEatAgain() {
        lunch(FakeFood.day(150, 2000, null, FakeFood.meal("Lunch", sandwich.copy(foods = sandwich.foods + FakeFood.food("Stew", "1 bowl", 150, null, 12, 5)))))
        tap("Turkey sandwich")
        rule.onNodeWithText("Done").assertExists()
        rule.onNodeWithText("Eat again").assertDoesNotExist()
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
    fun aFoodAndASavedMealMoveWithSave() {
        lunch()
        tap("Apple")
        pick("Snack")
        assertEquals(emptyList<Any>(), meals.changes)
        tap("Save")
        assertEquals(listOf<Any>(FakeMeals.Move(apple, now.today, Mealtime.Snack)), meals.changes)
        closed()
        tap("Turkey sandwich")
        rule.onNodeWithText("533 calories").assertExists()
        rule.onNodeWithText("Done").assertExists()
        pick("Dinner")
        assertEquals(1, meals.changes.size)
        tap("Save")
        assertEquals(FakeMeals.Move(sandwich, now.today, Mealtime.Dinner), meals.changes.last())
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
        assertEquals(listOf<Any>(twice, FakeMeals.Move(apple, now.today, Mealtime.Snack), twice, FakeMeals.Move(apple, now.today, Mealtime.Snack)), meals.changes)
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
        assertEquals(listOf<Any>(apple.foods.single(), FakeMeals.Move(apple, now.today, Mealtime.Lunch)), meals.changes.takeLast(2))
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
        closed()
        undoOver()
        assertEquals(listOf<Any>("delete Cheddar of m1"), meals.changes)
    }

    /** Saving one food would leave out what he picked for the meal. */
    @Test
    fun aFoodOfASavedMealDoesNotOpenWhileSomethingOfTheMealIsPicked() {
        lunch()
        tap("Turkey sandwich")
        pick("Dinner")
        rule.onNode(hasText("Cheddar") and hasClickAction()).assertIsNotEnabled()
        row("Meal", "Dinner").performClick()
        rule.onAllNodesWithText("Lunch").onLast().performClick()
        stand()
        share("1/2")
        rule.onNode(hasText("Cheddar") and hasClickAction()).assertIsNotEnabled()
        share("All", from = "1/2")
        tap("Cheddar")
        rule.onNodeWithContentDescription("Back").assertExists()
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
        assertEquals(2, meals.daysRead.count { it == now.today })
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
        undoOver()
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
        rule.onNodeWithText("Apple deleted").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithText("Delete").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithText("Apple deleted").assertExists()
    }

    @Test
    fun noChangeTouchesTheCarbsInHarmonic() {
        lunch()
        tap("Apple")
        type("Carbs", "40")
        tap("Save")
        tap("Apple")
        tap("Delete")
        undoOver()
        tap("Turkey sandwich")
        share("1/2")
        pick("Dinner")
        tap("Save")
        assertEquals(7, meals.changes.size)
        assertEquals(emptyList<String>(), now.sent)
    }

    @Test
    fun anotherDayGoesWithSaveAndInOneMoveWithTheMeal() {
        lunch()
        tap("Apple")
        pickYesterday()
        rule.onNode(hasText("Day") and hasText(DayText.date(yesterday))).assertExists()
        pick("Snack")
        assertEquals(emptyList<Any>(), meals.changes)
        tap("Save")
        assertEquals(listOf<Any>(FakeMeals.Move(apple, now.today, Mealtime.Snack, yesterday)), meals.changes)
        closed()
        tap("Turkey sandwich")
        pickYesterday()
        tap("Save")
        assertEquals(FakeMeals.Move(sandwich, now.today, null, yesterday), meals.changes.last())
    }

    @Test
    fun aTimeGoesWithSaveAndNothingElseOfItDoes() {
        lunch()
        for ((name, id) in listOf("Apple" to "Apple", "Turkey sandwich" to "m1")) {
            tap(name)
            row("Time", "12:10 PM").performClick()
            stand()
            tap("AM")
            tap("OK")
            row("Time", "12:10 AM").assertExists()
            tap("Save")
            assertEquals("$id at 00:10", meals.changes.last())
            closed()
        }
        assertEquals(2, meals.changes.size)
    }

    @Test
    fun aFoodWithNoTimeHasADashAndOneInASavedMealNoDayAndNoTime() {
        lunch(FakeFood.day(95, 2000, null, FakeFood.meal("Lunch", FakeFood.one("Apple", "1 medium", 95, 0, 25, 0), sandwich)))
        tap("Apple")
        row("Time", "–").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        stand()
        tap("Turkey sandwich")
        tap("Cheddar")
        for (none in listOf("Day", "Time")) rule.onNode(hasText(none) and hasClickAction()).assertDoesNotExist()
    }

    @Test
    fun halfOfASavedMealIsHalfOfEachFoodAlsoAfterATryThatFailedPartWay() {
        lunch()
        tap("Turkey sandwich")
        share("1/2")
        rule.onNodeWithText("267 calories").assertExists()
        rule.onNodeWithText("2 oz · 1 g carbs").assertExists()
        meals.refused += listOf(null, MealFailure.CantReach)
        tap("Save")
        rule.onNodeWithText(MealFailure.CantReach.words).assertExists()
        assertEquals(2, meals.changes.size)
        tap("Save")
        assertEquals(sandwich.foods.map { it.copy(quantity = it.quantity / 2) }, meals.changes.drop(2))
        closed()
    }

    @Test
    fun anotherShareIsTypedAndSaveIsDarkUntilItIsOne() {
        lunch()
        tap("Turkey sandwich")
        share("Other")
        save.assertIsNotEnabled()
        rule.onNodeWithContentDescription("Other").performTextReplacement("1/4")
        tap("Save")
        assertEquals(sandwich.foods.map { it.quantity / 4 }, meals.changes.map { (it as DiaryFood).quantity })
    }

    /** SparkyFitness may have taken some of it, so All is a change then too. */
    @Test
    fun afterAFailedShareAllCanBeSaved() {
        lunch()
        tap("Turkey sandwich")
        share("1/2")
        meals.refused += listOf(null, MealFailure.CantReach)
        tap("Save")
        share("All", from = "1/2")
        tap("Save")
        assertEquals(sandwich.foods, meals.changes.drop(2))
    }

    /** The old figures stay when the day cannot be read again. A save from them would undo the one before. */
    @Test
    fun aFoodHeChangedDoesNotOpenUntilTheDayIsReadAgain() {
        lunch()
        tap("Apple")
        type("Amount", "2")
        meals.days.clear()
        tap("Save")
        closed()
        rule.onAllNodes(hasText("Apple")).onLast().performClick()
        stand()
        closed()
        tap("Turkey sandwich")
        rule.onNodeWithText("533 calories").assertExists()
        tap("Done")
        meals.days[now.today] = FakeFood.TODAY.copy(eaten = 1371)
        tap("Try again")
        tap("Apple")
        rule.onNodeWithText("Delete").assertExists()
    }

    /** The move may have been made, though its answer was lost: the same one again tells where the food is, and the next goes on from there. */
    @Test
    fun anotherDayAfterAMoveThatFailedGoesOnFromTheFirst() {
        lunch()
        tap("Apple")
        pickYesterday()
        meals.refused += MealFailure.CantReach
        tap("Save")
        row("Day", DayText.date(yesterday)).performClick()
        rule.onNodeWithContentDescription(DayText.date(now.today.minusDays(2)), substring = true).performClick()
        stand()
        tap("Save")
        assertEquals(listOf<Any>(FakeMeals.Move(apple, now.today, null, yesterday), FakeMeals.Move(apple, now.today, null, yesterday), FakeMeals.Move(apple, yesterday, null, now.today.minusDays(2))), meals.changes)
        closed()
    }

    /** The day was asked for before the change was done, and answers after it. */
    @Test
    fun aReadFromBeforeTheChangeDoesNotLetTheFoodOpen() {
        lunch()
        tap("Apple")
        type("Amount", "2")
        val change = CompletableDeferred<Unit>()
        meals.holdChange = change
        tap("Save")
        val read = CompletableDeferred<Unit>()
        meals.holdDay[now.today] = read
        // Something else is written, such as a candy, while it is saved.
        rule.runOnIdle { meals.written++ }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        stand()
        shownDay(now.today, yesterday)
        rule.runOnIdle { change.complete(Unit) }
        stand()
        rule.runOnIdle { read.complete(Unit) }
        stand()
        meals.holdDay[now.today] = CompletableDeferred()
        shownDay(yesterday, now.today)
        tap("Lunch")
        rule.onAllNodes(hasText("Apple")).onLast().performClick()
        stand()
        closed()
    }

    /** What stands in the box is what is sent. */
    @Test
    fun aShareHeTypesDuringASaveIsNotShown() {
        lunch()
        tap("Turkey sandwich")
        share("Other")
        val box = rule.onNodeWithContentDescription("Other")
        box.performTextReplacement("1/2")
        meals.holdChange = CompletableDeferred()
        meals.refused += MealFailure.CantReach
        tap("Save")
        box.performTextReplacement("3/4")
        rule.waitForIdle()
        box.assertTextContains("1/2")
        rule.runOnIdle { meals.holdChange!!.complete(Unit) }
        stand()
        box.assertTextContains("1/2")
        box.performTextReplacement("3/4")
        box.assertTextContains("3/4")
        meals.changes.clear()
        tap("Save")
        assertEquals(sandwich.foods.map { it.copy(quantity = it.quantity * 0.75) }, meals.changes)
    }

    @Test
    fun aFoodThatLacksAFigureMovesWithoutIt() {
        val stew = FakeFood.one("Stew", "1 bowl", 150, null, 12, 5)
        lunch(FakeFood.day(150, 2000, null, FakeFood.meal("Lunch", stew)))
        tap("Stew")
        save.assertIsNotEnabled()
        pick("Dinner")
        type("Protein", "9")
        type("Protein", "")
        tap("Save")
        assertEquals(listOf<Any>(FakeMeals.Move(stew, now.today, Mealtime.Dinner)), meals.changes)
    }

    @Test
    fun undoSendsNothingAndTheDaysCaloriesStayTheServersUntilItIsDeleted() {
        lunch()
        tap("Apple")
        tap("Delete")
        rule.onNodeWithText("Apple").assertDoesNotExist()
        rule.onNodeWithText("724").assertExists()
        tap("Undo")
        rule.onNodeWithText("Apple").assertExists()
        rule.onNodeWithText("Apple deleted").assertDoesNotExist()
        undoOver()
        assertEquals(emptyList<Any>(), meals.changes)
    }

    @Test
    fun aDeleteIsSentAfterUndoAlsoOnceHeHasLeftFood() {
        lunch()
        tap("Apple")
        tap("Delete")
        rule.onNode(hasContentDescription("Home") and isSelectable()).performClick()
        stand()
        assertEquals(emptyList<Any>(), meals.changes)
        undoOver()
        assertEquals(listOf<Any>("delete Apple"), meals.changes)
    }

    @Test
    fun aDeleteThatFailsPutsTheRowBackAndSaysWhy() {
        lunch()
        tap("Apple")
        tap("Delete")
        meals.refused += MealFailure.CantReach
        undoOver()
        rule.onNodeWithText("Apple").assertExists()
        rule.onNodeWithText(MealFailure.CantReach.words).assertExists()
        rule.onNodeWithText("Undo").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(11_000)
        rule.onNodeWithText(MealFailure.CantReach.words).assertDoesNotExist()
    }

    /** [carbs] that Harmonic has, by the minutes after the meal's 12:10 PM: grams from a bolus, or logged. */
    private fun harmonicHas(bolus: List<Pair<Long, Double>> = emptyList(), logged: List<Pair<Long, Double>> = emptyList()) {
        val at = now.today.atTime(12, 10)
        val empty = sunday(logged = false)
        day.state = day.state.copy(days = mapOf(now.today to empty.copy(
            date = now.today, timeline = empty.timeline.copy(boluses = bolus.map { (min, g) -> Bolus(at.plusMinutes(min), 4.0, g, null, false) }),
            carbEntries = logged.mapIndexed { i, (min, g) -> CarbEntry(i.toLong(), at.plusMinutes(min), g, "exact", "manual") },
        )))
    }

    @Test
    fun harmonicsOwnCarbsShowWhileTheyDifferAndOnlyForTheOneEntryThatIsTheMeals() {
        lunch()
        val line = rule.onNodeWithText("Harmonic still has 45 g")
        fun says(it: Boolean) {
            tap("Turkey sandwich")
            line.assertDoesNotExist()
            share("1/2")
            if (it) line.assertExists() else line.assertDoesNotExist()
            share("All", from = "1/2")
            line.assertDoesNotExist()
            tap("Done")
        }
        says(false)
        harmonicHas(bolus = listOf(5L to 45.0, 40L to 20.0)); says(true)
        harmonicHas(logged = listOf(100L to 45.0)); says(true)
        harmonicHas(bolus = listOf(5L to 45.0), logged = listOf(10L to 45.0)); says(false)
        harmonicHas(bolus = listOf(121L to 45.0)); says(false)
        harmonicHas(bolus = listOf(-1L to 45.0)); says(false)
        harmonicHas(bolus = listOf(5L to 46.0)); says(false)
        // Another entry of 45 g may be on the next day, which is not read.
        meals.days[now.today] = FakeFood.day(533, 2000, 2500, FakeFood.meal("Lunch", sandwich.copy(time = LocalTime.of(22, 30))))
        rule.runOnIdle { meals.written++ }
        harmonicHas(bolus = listOf(625L to 45.0)); says(false)
    }
}
