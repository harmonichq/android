package com.harmonichq.ui.meals

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealFailure
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant

/** Describe meal (#410), driven as he would use it, against a fake SparkyFitness and a fake pump. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class DescribeMealTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = FakeNow(inRange())

    private fun open(meals: MealLink?, panel: String = "Bolus") {
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = meals) }
        tap(panel)
    }

    /** A tap once what he reads has stood a moment. */
    private fun tap(words: String) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
        tapAtOnce(words)
    }

    private fun tapAtOnce(words: String) = rule.onNode(hasText(words) and hasClickAction()).performClick()

    private fun close() {
        rule.waitForIdle()
        // The phone's own Back closes a panel.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun shows(words: String) = rule.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()
    private fun carbs() = rule.onNode(hasSetTextAction() and hasText("Carbs")).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun describe(words: String = FakeMeals.WORDS) {
        tap("Describe meal")
        rule.onNodeWithContentDescription("Meal").performTextInput(words)
        tap("Estimate")
    }

    @Test
    fun nothingIsAddedWithoutSparkyFitness() {
        open(FakeMeals(MealAccount.NotConnected()))
        assertTrue(shows("Carbs") && !shows("Describe meal"))
    }

    @Test
    fun logCarbsIsUnchangedWithoutSparkyFitness() {
        open(null, "Log carbs")
        assertTrue(shows("Log") && !shows("Describe meal"))
    }

    @Test
    fun aTapAsTheEstimateAppearsSavesNothing() {
        val meals = FakeMeals().apply { hold = CompletableDeferred() }
        open(meals)
        describe()
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        tapAtOnce("Save, use 62 g")
        assertTrue(meals.saved.isEmpty())
        // The same words again show the estimate at once, under the finger that tapped Estimate.
        rule.onNodeWithContentDescription("Back").performClick()
        tap("Estimate")
        tapAtOnce("Save, use 62 g")
        assertTrue(meals.saved.isEmpty())
        // Done on an ingredient stands where Save comes.
        rule.onNodeWithText("Teriyaki sauce", substring = true).performClick()
        tap("Done")
        tapAtOnce("Save, use 62 g")
        assertTrue(meals.saved.isEmpty())
        tap("Save, use 62 g")
        assertEquals("62", carbs())
    }

    @Test
    fun closingDuringASaveLosesNeitherTheMealNorHisWayToCancel() {
        val meals = FakeMeals()
        open(meals)
        describe()
        meals.hold = CompletableDeferred()
        tap("Save, use 62 g")
        close()
        rule.mainClock.advanceTimeBy(600)
        assertTrue("the server does not hold him", !shows("Saving"))
        // Opened again before the answer: the same save, not a second.
        tap("Bolus")
        tap("Describe meal")
        assertTrue(shows("Saving"))
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue(rule.onAllNodesWithText("Meal saved · ", substring = true).fetchSemanticsNodes().isNotEmpty())
        tap("Done")
        assertTrue(shows("Estimate"))
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals("", carbs())
        assertEquals(1, meals.diary.size)
    }

    @Test
    fun aMealSavedAfterThePanelClosedIsSaidNextTime() {
        val meals = FakeMeals()
        open(meals)
        describe()
        meals.hold = CompletableDeferred()
        tap("Save, use 62 g")
        close()
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        rule.waitForIdle()
        assertTrue(!shows("Next"))
        // Nor is it forgotten when he only opens Bolus.
        tap("Bolus")
        close()
        tap("Bolus")
        assertEquals("", carbs())
        tap("Describe meal")
        assertTrue(rule.onAllNodesWithText("Meal saved · ", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun aMealLeftFromBeforeIsSavedButNeverPutInTheNextBolus() {
        val meals = FakeMeals()
        open(meals)
        describe()
        meals.failure = MealFailure.TooSlow
        meals.keepsAnyway = true
        tap("Save, use 62 g")
        close()
        meals.failure = null
        tap("Bolus")
        tap("Describe meal")
        assertTrue(rule.onAllNodesWithText("SparkyFitness took too long", substring = true).fetchSemanticsNodes().isNotEmpty())
        tap("Try again, save only")
        assertTrue(!shows("Use 62 g"))
        assertEquals("not a second time", 1, meals.diary.size)
        tap("Done")
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals("", carbs())
    }

    @Test
    fun newWordsFirstFindOutWhetherTheMealBeforeWasSaved() {
        val meals = FakeMeals()
        open(meals)
        describe()
        meals.failure = MealFailure.TooSlow
        meals.keepsAnyway = true
        tap("Save, use 62 g")
        meals.failure = null
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Meal").performTextReplacement("a bowl of rice and chicken")
        tap("Estimate")
        assertTrue(shows("Meal saved"))
        assertEquals("no second estimate is paid for", 1, meals.asked.size)
        tap("Use 62 g")
        assertEquals("62", carbs())
        assertEquals(1, meals.diary.size)
    }

    /** A save that fails, then Back to the panel, his own [typed] carbs, and Describe meal again on the same meal. */
    private fun failThenType(meals: FakeMeals, button: String, typed: String) {
        meals.failure = MealFailure.CantReach
        tap(button)
        meals.failure = null
        repeat(2) { rule.waitForIdle(); rule.onNodeWithContentDescription("Back").performClick() }
        rule.onNode(hasSetTextAction() and hasText("Carbs")).performTextReplacement(typed)
        tap("Describe meal")
        tap("Estimate")
    }

    /** The meal is saved, and what he typed stands. */
    private fun savesOnly(meals: FakeMeals, typed: String, meal: Meal) {
        tap("Try again, save only")
        assertTrue(rule.onAllNodesWithText("Carbs unchanged", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals(meal, meals.diary.last().first)
        tap("Done")
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(typed, carbs())
    }

    @Test
    fun tryingAgainLeavesCarbsHeTypedSince() {
        val meals = FakeMeals()
        open(meals)
        describe()
        failThenType(meals, "Save, use 62 g", "72")
        savesOnly(meals, "72", FakeMeals.BOWL)
    }

    @Test
    fun tryingAgainLeavesCarbsHeTypedSinceInLogCarbs() {
        val meals = FakeMeals()
        open(meals, "Log carbs")
        describe()
        failThenType(meals, "Save, use 62 g", "72")
        savesOnly(meals, "72", FakeMeals.BOWL)
    }

    @Test
    fun tryingASecondMealAgainLeavesCarbsHeTypedSince() = secondMeal("Bolus")

    @Test
    fun tryingASecondMealAgainLeavesCarbsHeTypedSinceInLogCarbs() = secondMeal("Log carbs")

    private fun secondMeal(panel: String) {
        val meals = FakeMeals()
        open(meals, panel)
        describe()
        tap("Save, use 62 g")
        meals.meal = FakeMeals.COOKIE
        describe("a cookie")
        failThenType(meals, "Save, add 28 g", "90")
        savesOnly(meals, "90", FakeMeals.COOKIE)
    }

    @Test
    fun tryingAgainSaysWhatItPutsInCarbs() {
        val meals = FakeMeals()
        open(meals)
        describe()
        tap("Save, use 62 g")
        meals.meal = FakeMeals.COOKIE
        describe("a cookie")
        meals.failure = MealFailure.CantReach
        tap("Save, add 28 g")
        meals.failure = null
        tap("Try again, add 28 g")
        assertEquals("90", carbs())
    }

    @Test
    fun newWordsReplaceAMealThatWasNotSaved() {
        val meals = FakeMeals()
        open(meals)
        describe()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        meals.failure = null
        meals.meal = FakeMeals.COOKIE
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Meal").performTextReplacement("a cookie")
        tap("Estimate")
        tap("Save, use 28 g")
        assertEquals("28", carbs())
        assertEquals(listOf(FakeMeals.COOKIE), meals.diary.map { it.first })
    }

    @Test
    fun moreCarbsThanTheFieldTakesSaysSo() {
        open(FakeMeals().apply { meal = FakeMeals.FEAST })
        describe()
        assertTrue(shows("Carbs over 999 g"))
        rule.onNode(hasText("Save, use 1010 g") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun aSecondTapOnRemoveTakesNothingMore() {
        open(FakeMeals())
        describe()
        rule.onNodeWithText("White rice", substring = true).performClick()
        val remove = rule.onNode(hasText("Remove") and hasClickAction()).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnIdle { remove(); remove() }
        assertTrue(shows("Save, use 17 g") && shows("Grilled chicken thigh"))
    }

    @Test
    fun hisApprovalSavesTheMealAndOnlyThenFillsCarbs() {
        val meals = FakeMeals()
        open(meals)
        describe()
        assertEquals(listOf(FakeMeals.WORDS), meals.asked)
        // Every figure of every ingredient, and the meal's.
        for (figure in listOf("Chicken Rice Bowl", "518", "62", "36", "12", "205", "45", "210", "26", "11", "48", "9", "55")) assertTrue(figure, shows(figure))
        assertTrue(meals.saved.isEmpty())

        meals.hold = CompletableDeferred()
        tap("Save, use 62 g")
        assertTrue(shows("Saving") && !shows("Next"))
        assertEquals(FakeMeals.BOWL, meals.saved.single().first)
        assertEquals(now.state.nowMs, meals.saved.single().second)

        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertEquals("62", carbs())
        assertTrue(shows("Next") && shows("Chicken Rice Bowl"))
        assertTrue("nothing went to the pump", now.sent.isEmpty())
    }

    @Test
    fun aMealThatIsNotSavedGivesNoCarbs() {
        val meals = FakeMeals()
        open(meals)
        describe()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        assertTrue(shows("Meal not saved · Can't reach SparkyFitness"))
        // Its figures stay as they were sent, and a try again is for the same meal at the same time.
        rule.onNodeWithText("Teriyaki sauce", substring = true).assertIsNotEnabled()
        meals.failure = null
        tap("Try again, use 62 g")
        assertEquals(1, meals.saved.toSet().size)
        assertEquals(1, meals.diary.size)
        assertEquals("62", carbs())
    }

    @Test
    fun backFromAMealNotSavedLeavesCarbsToHim() {
        val meals = FakeMeals()
        open(meals)
        describe()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        repeat(2) { rule.onNodeWithContentDescription("Back").performClick() }
        assertEquals("", carbs())
        assertTrue(shows("Describe meal"))
    }

    @Test
    fun aFigureHeCorrectsIsTheOneSavedAndUsed() {
        val meals = FakeMeals()
        open(meals)
        describe()
        rule.onNodeWithText("Teriyaki sauce", substring = true).performClick()
        rule.onNode(hasSetTextAction() and hasText("Carbs")).performTextReplacement("14")
        tap("Done")
        rule.onNodeWithText("Steamed broccoli", substring = true).performClick()
        tap("Remove")
        tap("Save, use 59 g")
        assertEquals(listOf(Macros(205, 45, 4, 0), Macros(210, 0, 26, 11), Macros(48, 14, 2, 0)), meals.saved.single().first.ingredients.map { it.macros })
        assertEquals("59", carbs())
    }

    @Test
    fun aFailedEstimateSaysWhyAndTheSameEstimateIsNotPaidForTwice() {
        val meals = FakeMeals().apply { failure = MealFailure.NoModel }
        open(meals)
        describe()
        assertTrue(shows("No AI provider set up in SparkyFitness"))
        meals.failure = null
        tap("Try again")
        assertTrue(shows("Save, use 62 g"))
        rule.onNodeWithContentDescription("Back").performClick()
        tap("Estimate")
        assertTrue(shows("Save, use 62 g"))
        assertEquals(2, meals.asked.size)
    }

    @Test
    fun anEstimateHeLeftIsNotShown() {
        val meals = FakeMeals().apply { hold = CompletableDeferred() }
        open(meals)
        describe()
        assertTrue(shows("Estimating"))
        rule.onNodeWithContentDescription("Back").performClick()
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue(shows("Next") && !shows("Save, use 62 g"))
        assertEquals("", carbs())
    }

    @Test
    fun oneMoreMealAddsToTheFirstUntilHeTypesOverIt() {
        val meals = FakeMeals()
        open(meals)
        describe()
        tap("Save, use 62 g")
        meals.meal = FakeMeals.COOKIE
        describe("a cookie")
        tap("Save, add 28 g")
        assertEquals("90", carbs())
        assertTrue(shows("Chicken Rice Bowl, Chocolate Chip Cookie"))
        rule.onNode(hasSetTextAction() and hasText("Carbs")).performTextReplacement("70")
        assertTrue(!shows("Chicken Rice Bowl, Chocolate Chip Cookie"))
        describe("a cookie")
        assertTrue(shows("Save, use 28 g"))
    }

    @Test
    fun logCarbsTakesAMealTooAndLogsOnlyOnLog() {
        val meals = FakeMeals()
        open(meals, "Log carbs")
        describe()
        tap("Save, use 62 g")
        assertEquals("62", carbs())
        assertTrue(now.sent.isEmpty())
        tap("Log")
        assertEquals(1, now.sent.count { it.startsWith("log 62 ") })
    }

    @Test
    fun theNextBolusStartsWithNoMeal() {
        val meals = FakeMeals()
        open(meals)
        describe()
        tap("Save, use 62 g")
        close()
        tap("Bolus")
        assertEquals("", carbs())
        assertTrue(!shows("Chicken Rice Bowl"))
    }

    private val today get() = Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalDate()

    private fun type(words: String) {
        rule.onNodeWithContentDescription("Meal").performTextReplacement(words)
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
    }

    private fun has(words: String) = rule.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun pick(name: String) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
        rule.onNode(hasText(name, substring = true) and hasClickAction()).performClick()
    }

    @Test
    fun aMealEatenBeforeIsFoundByTheWordsHeTypesAndNothingIsEstimated() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        open(meals)
        tap("Describe meal")
        // The latte he has each morning is there once.
        assertEquals(1, rule.onAllNodesWithText("Milk Coffee", substring = true).fetchSemanticsNodes().size)
        type("iced latte")
        assertTrue(has("Milk Coffee") && has("Breakfast yesterday") && !has("Chicken Rice Bowl"))
        pick("Milk Coffee")
        for (figure in listOf("Whole milk", "Espresso", "146", "151", "13")) assertTrue(figure, has(figure))
        assertTrue("nothing before he approves", meals.saved.isEmpty())
        repeat(2) { rule.onNodeWithContentDescription("Back").performClick() }
        assertEquals("nor in Carbs", "", carbs())
        tap("Describe meal")
        pick("Milk Coffee")
        tap("Save, use 13 g")
        assertEquals("13", carbs())
        assertEquals(FakeMeals.LATTE to now.state.nowMs, meals.saved.single())
        assertTrue(meals.asked.isEmpty() && now.sent.isEmpty())
    }

    @Test
    fun lunchYesterdayIsFoundByWhenHeAteIt() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        open(meals, "Log carbs")
        tap("Describe meal")
        type("lunch yesterday")
        assertTrue(has("Chicken Rice Bowl") && !has("Milk Coffee") && !has("Turkey Sandwich"))
        pick("Chicken Rice Bowl")
        tap("Save, use 62 g")
        assertEquals("62", carbs())
        assertTrue(meals.asked.isEmpty())
    }

    @Test
    fun aFoodOfHisIsFoundAndItsAmountTakesItsFiguresAlong() {
        val meals = FakeMeals().apply { foods = listOf(FakeMeals.OAT_MILK) }
        open(meals)
        tap("Describe meal")
        type("oat")
        assertEquals(listOf("oat"), meals.searched)
        pick("Saved food · 100 g")
        pick("100 g")
        rule.onNode(hasSetTextAction() and hasText("Amount")).performTextReplacement("250")
        tap("Done")
        assertTrue(has("250 g"))
        tap("Save, use 18 g")
        assertEquals(Macros(120, 18, 3, 5), meals.saved.single().first.total)
        assertEquals("18", carbs())
        assertTrue(meals.asked.isEmpty())
    }

    @Test
    fun anIngredientWithNoAmountCannotBeDone() {
        open(FakeMeals())
        describe()
        rule.onNodeWithText("White rice", substring = true).performClick()
        for (none in listOf("", "0", ".")) {
            rule.onNode(hasSetTextAction() and hasText("Amount")).performTextReplacement(none)
            rule.onNode(hasText("Done") and hasClickAction()).assertIsNotEnabled()
        }
    }

    @Test
    fun estimateIsStillAskedForAfterAMealHePickedAndLeft() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        open(meals)
        tap("Describe meal")
        type("iced latte")
        pick("Milk Coffee")
        rule.onNodeWithContentDescription("Back").performClick()
        tap("Estimate")
        assertEquals(listOf("iced latte"), meals.asked)
        assertTrue(shows("Save, use 62 g"))
    }

    @Test
    fun aCorrectedFigureStandsWhenAmountIsOnlyTouched() {
        val meals = FakeMeals()
        open(meals)
        describe()
        pick("White rice")
        rule.onNode(hasSetTextAction() and hasText("Carbs")).performTextReplacement("60")
        rule.onNode(hasSetTextAction() and hasText("Amount")).performTextInputSelection(TextRange(0))
        tap("Done")
        tap("Save, use 77 g")
        assertEquals("77", carbs())
    }

    @Test
    fun theEstimateIsStillThereAfterAMealHePickedToCompare() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        open(meals)
        describe("iced latte")
        rule.onNodeWithContentDescription("Back").performClick()
        pick("Milk Coffee")
        assertTrue(shows("Save, use 13 g"))
        rule.onNodeWithContentDescription("Back").performClick()
        tap("Estimate")
        assertTrue(shows("Save, use 62 g"))
        assertEquals("paid for once", listOf("iced latte"), meals.asked)
    }

    @Test
    fun anEstimateAlreadySavedDoesNotComeBackAsNewAfterAPick() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        open(meals)
        describe("iced latte")
        // He picks another to compare first, so that this estimate is one that came back.
        rule.onNodeWithContentDescription("Back").performClick()
        pick("Milk Coffee")
        rule.onNodeWithContentDescription("Back").performClick()
        tap("Estimate")
        failThenType(meals, "Save, use 62 g", "72")
        tap("Try again, save only")
        assertTrue(has("Carbs unchanged"))
        rule.onNodeWithContentDescription("Back").performClick()
        pick("Milk Coffee")
        rule.onNodeWithContentDescription("Back").performClick()
        tap("Estimate")
        assertEquals("estimated afresh", listOf("iced latte", "iced latte"), meals.asked)
    }

    @Test
    fun aRowThatMovedUnderHisFingerIsNotPicked() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today); holdLists = CompletableDeferred() }
        open(meals)
        tap("Describe meal")
        meals.holdLists!!.complete(Unit)
        rule.waitForIdle()
        rule.onNode(hasText("Milk Coffee", substring = true) and hasClickAction()).performClick()
        assertTrue("the past came late", !shows("Save, use 13 g"))
        meals.holdLists = CompletableDeferred()
        meals.foods = listOf(FakeMeals.OAT_MILK)
        type("milk")
        meals.holdLists!!.complete(Unit)
        rule.waitForIdle()
        rule.onNode(hasText("Oat Milk", substring = true) and hasClickAction()).performClick()
        assertTrue("the foods came late", !shows("Save, use 7 g"))
        pick("Oat Milk")
        assertTrue(shows("Save, use 7 g"))
    }

    @Test
    fun foodsFoundForWordsHeHasChangedAreNotOffered() {
        val meals = FakeMeals().apply { foods = listOf(FakeMeals.OAT_MILK); holdLists = CompletableDeferred() }
        open(meals)
        tap("Describe meal")
        type("oat")
        meals.foods = emptyList()
        type("oat m")
        meals.holdLists!!.complete(Unit)
        rule.waitForIdle()
        assertEquals(listOf("oat", "oat m"), meals.searched)
        assertTrue(!has("Oat Milk"))
    }

    @Test
    fun aPickedMealWhoseSaveFailedIsSavedOnce() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        open(meals)
        tap("Describe meal")
        pick("Milk Coffee")
        meals.failure = MealFailure.TooSlow
        meals.keepsAnyway = true
        tap("Save, use 13 g")
        meals.failure = null
        // Another first: SparkyFitness has the one before, and shows it.
        rule.onNodeWithContentDescription("Back").performClick()
        pick("Chicken Rice Bowl")
        assertTrue(shows("Meal saved") && shows("Use 13 g"))
        rule.onNodeWithContentDescription("Back").performClick()
        pick("Milk Coffee")
        assertTrue(shows("Meal saved"))
        tap("Use 13 g")
        assertEquals("13", carbs())
        assertEquals(1, meals.diary.size)
        assertEquals(1, meals.saved.size)
    }

    @Test
    fun tryAgainSavesAPickedMealThatFailed() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        open(meals)
        tap("Describe meal")
        pick("Milk Coffee")
        meals.failure = MealFailure.CantReach
        tap("Save, use 13 g")
        assertEquals(0, meals.diary.size)
        meals.failure = null
        tap("Try again, use 13 g")
        assertEquals("13", carbs())
        assertEquals(FakeMeals.LATTE to now.state.nowMs, meals.diary.single())
    }

    @Test
    fun aCorrectedFigureGoesWithTheAmount() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        open(meals)
        tap("Describe meal")
        pick("Milk Coffee")
        pick("Whole milk")
        rule.onNode(hasSetTextAction() and hasText("Carbs")).performTextReplacement("20")
        // As he types it, a key at a time.
        for (key in listOf("", "1", "12", "120")) rule.onNode(hasSetTextAction() and hasText("Amount")).performTextReplacement(key)
        tap("Done")
        assertTrue(shows("120 g"))
        tap("Save, use 11 g")
        assertEquals(Macros(78, 11, 4, 4), meals.saved.single().first.total)
    }

    @Test
    fun keysFasterThanThePanelIsDrawnKeepTheFigures() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        open(meals)
        tap("Describe meal")
        pick("Milk Coffee")
        pick("Whole milk")
        val amount = rule.onNode(hasSetTextAction() and hasText("Amount")).fetchSemanticsNode().config[SemanticsActions.SetText].action!!
        rule.runOnUiThread { for (key in listOf("1", "12", "120")) amount(AnnotatedString(key)) }
        tap("Done")
        tap("Save, use 7 g")
        assertEquals(Macros(78, 7, 4, 4), meals.saved.single().first.total)
    }

    @Test
    fun tryAgainAfterAPickThatFailedPicksItAgainAndEstimatesNothing() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        open(meals)
        describe()
        meals.failure = MealFailure.TooSlow
        tap("Save, use 62 g")
        rule.onNodeWithContentDescription("Back").performClick()
        type("")
        pick("Milk Coffee")
        assertTrue(shows("SparkyFitness took too long"))
        meals.failure = null
        tap("Try again")
        assertTrue(shows("Save, use 13 g"))
        assertEquals(listOf(FakeMeals.WORDS), meals.asked)
    }

    @Test
    fun aMealHePicksFirstFindsOutWhetherTheOneBeforeWasSaved() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        open(meals)
        describe()
        meals.failure = MealFailure.TooSlow
        meals.keepsAnyway = true
        tap("Save, use 62 g")
        meals.failure = null
        rule.onNodeWithContentDescription("Back").performClick()
        type("latte")
        pick("Milk Coffee")
        assertTrue(shows("Meal saved") && shows("Use 62 g"))
        assertEquals(1, meals.diary.size)
    }

    @Test
    fun pastMealsThatCannotBeReadSayWhyAndLeaveEstimate() {
        open(FakeMeals().apply { pastFailure = MealFailure.TooSlow })
        tap("Describe meal")
        assertTrue(shows("SparkyFitness took too long"))
        type("rice")
        tap("Estimate")
        assertTrue(shows("Save, use 62 g"))
    }

    @Test
    fun settingsConnectsTheServer() {
        val meals = FakeMeals(MealAccount.NotConnected())
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = meals) }
        rule.onNodeWithContentDescription("Settings").performClick()
        assertTrue(shows("Not set up"))
        rule.onNodeWithText("SparkyFitness").performClick()
        rule.onNodeWithContentDescription("Server address").performTextInput("food.example.com")
        rule.onNodeWithContentDescription("API key").performTextInput("made-up-key")
        tap("Connect")
        assertEquals(listOf("food.example.com" to "made-up-key"), meals.connects)
        rule.runOnIdle { meals.account = MealAccount.NotConnected("food.example.com", "API key refused") }
        assertTrue(shows("API key refused"))
        assertEquals("made-up-key".length, rule.onNodeWithContentDescription("API key").fetchSemanticsNode().config[SemanticsProperties.EditableText].length)
        rule.runOnIdle { meals.account = MealAccount.Connected("food.example.com") }
        tap("Disconnect")
        assertEquals(MealAccount.NotConnected(), meals.account)
    }
}
