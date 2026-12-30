package com.harmonichq.ui.meals

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.Outcome
import com.harmonichq.meals.Candy
import com.harmonichq.meals.Diary
import com.harmonichq.meals.Had
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.ui.now.CarbsNeeded
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Candy (#427) on Log carbs and in Settings, driven as he would, against a fake SparkyFitness and a fake pump. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class CandyTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = FakeNow(inRange()).apply { answer = { _, id -> Answer(id, Outcome.LOGGED) } }
    private val meals = FakeMeals().apply { candies = FakeMeals.CANDIES }

    private fun open(meals: MealLink = this.meals) = rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = meals) }
    private fun log(meals: MealLink = this.meals) { open(meals); tap("Log carbs") }
    private fun settings(vararg pages: String) { open(); rule.onNodeWithContentDescription("Settings").performClick(); pages.forEach(::tap) }

    /** A tap once what he reads has stood a moment. */
    private fun tap(words: String) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
        button(words).performClick()
        rule.waitForIdle()
    }

    private fun button(words: String) = rule.onAllNodes(hasText(words) and hasClickAction() and !hasSetTextAction()).onLast()
    private fun shows(words: String) = rule.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun field(name: String) = rule.onAllNodes(hasSetTextAction() and hasText(name)).onLast()
    private fun typed(name: String) = field(name).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun chosen() = rule.onNode(isSelected() and hasText("s", substring = true) and !hasText("Home")).fetchSemanticsNode().config[SemanticsProperties.Text].first().text

    @Test
    fun twelveOfTheDefaultAreLoggedAsTheirGramsAndInHisDiaryAsThatCandy() {
        log()
        assertEquals("Skittles", chosen())
        assertTrue(shows("0.9 g carbs each"))
        button("Log").assertIsNotEnabled()
        field("Skittles").performTextInput("12")
        tap("Log 11 g")
        assertEquals(listOf("log 11 c1"), now.sent)
        assertEquals(listOf<Had?>(Had(FakeMeals.SKITTLES, 12.0)), now.diary)
        assertTrue(shows("11 g") && shows("Logged") && shows("12 Skittles"))
        rule.mainClock.advanceTimeBy(3_000)
        tap("Log carbs")
        assertEquals("the next is the default again, with nothing typed", "Skittles" to "", chosen() to typed("Skittles"))
    }

    @Test
    fun anotherCandyClearsTheCountAndTheSameOneDoesNot() {
        log()
        field("Skittles").performTextInput("12.55")
        assertEquals("one decimal, for half of one", "12.5", typed("Skittles"))
        tap("Skittles")
        assertEquals("12.5", typed("Skittles"))
        tap("Starburst")
        assertEquals("", typed("Starburst"))
        button("Log").assertIsNotEnabled()
        tap("Grams")
        field("Carbs").performTextInput("15")
        tap("Log 15 g")
        assertEquals(listOf<Had?>(Had.grams(15)), now.diary)
    }

    @Test
    fun carbsNeededOpensOnItsGrams() {
        now.state = now.state.copy(carbsNeeded = CarbsNeeded("n1", 15, 58, 20))
        open()
        tap("Log")
        assertEquals("15" to "Grams", typed("Carbs") to chosen())
        tap("Log 15 g")
        assertEquals(listOf("log 15 c1") to listOf<Had?>(Had.grams(15)), now.sent.toList() to now.diary.toList())
    }

    @Test
    fun aFoodHeFindsIsCountedByItsServingsForThisEntry() {
        // The same food saved twice is one line.
        meals.found = FakeMeals.BANANAS + FakeMeals.BANANAS.first()
        log()
        field("Skittles").performTextInput("12")
        tap("Find a food")
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals("going back keeps the number", "12", typed("Skittles"))
        tap("Find a food")
        rule.onNodeWithContentDescription("Find a food").performTextInput("banana")
        rule.mainClock.advanceTimeBy(600)
        assertFalse("its carbs are not known", shows("Banana leaf"))
        assertEquals(1, rule.onAllNodesWithText("1 medium").fetchSemanticsNodes().size)
        tap("Banana")
        assertEquals("", typed("Banana"))
        assertTrue(shows("1 medium, 27 g carbs each"))
        field("Banana").performTextInput("2")
        tap("Log 54 g")
        assertEquals("Banana" to 2.0, now.diary.single()!!.let { it.candy.name to it.count })
        rule.mainClock.advanceTimeBy(3_000)
        tap("Log carbs")
        assertFalse(shows("Banana"))
    }

    @Test
    fun aSavedMealsCarbsAreInHisDiaryAlready() {
        log()
        tap("Meal")
        assertTrue(shows("Blood sugar"))
        rule.onNodeWithContentDescription("Type what you’re eating").performTextInput(FakeMeals.WORDS)
        tap("Add")
        tap("Save, use 62 g")
        assertEquals(listOf(Mealtime.BloodSugar), meals.mealtimes)
        assertEquals("62" to "Grams", typed("Carbs") to chosen())
        tap("Grams")
        tap("Log 62 g")
        assertEquals(listOf("log 62 c1") to listOf<Had?>(null), now.sent.toList() to now.diary.toList())
    }

    @Test
    fun whatHeTypesInPlaceOfAMealsCarbsIsForHisDiary() {
        log()
        tap("Meal")
        rule.onNodeWithContentDescription("Type what you’re eating").performTextInput(FakeMeals.WORDS)
        tap("Add")
        tap("Save, use 62 g")
        field("Carbs").performTextReplacement("")
        field("Carbs").performTextInput("9")
        tap("Log 9 g")
        assertEquals(listOf<Had?>(Had.grams(9)), now.diary)
    }

    @Test
    fun whatHeTypesStraightOverAMealsCarbsIsForHisDiary() {
        log()
        tap("Meal")
        rule.onNodeWithContentDescription("Type what you’re eating").performTextInput(FakeMeals.WORDS)
        tap("Add")
        tap("Save, use 62 g")
        field("Carbs").performTextReplacement("9")
        tap("Log 9 g")
        assertEquals("typed over the meal's", listOf<Had?>(Had.grams(9)), now.diary)
    }

    @Test
    fun theMealsCarbsTypedAgainAreStillTheMeals() {
        log()
        tap("Meal")
        rule.onNodeWithContentDescription("Type what you’re eating").performTextInput(FakeMeals.WORDS)
        tap("Add")
        tap("Save, use 62 g")
        tap("Skittles")
        tap("Grams")
        field("Carbs").performTextInput("62")
        tap("Log 62 g")
        assertEquals(listOf<Had?>(null), now.diary)
    }

    @Test
    fun withNoCategoryForLowsAMealGoesUnderTheClocksMealtime() {
        meals.hasLows = false
        log()
        tap("Meal")
        assertFalse(shows("Blood sugar"))
        val clock = Mealtime.at(java.time.Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalTime())
        rule.onAllNodesWithText(clock.words).onLast().performClick()
        rule.waitForIdle()
        assertTrue("the menu is open", Mealtime.entries.count { shows(it.words) } == Mealtime.entries.size - 1)
        assertFalse(shows("Blood sugar"))
    }

    @Test
    fun aMealThatFindsNoCategoryForLowsCanStillBeSaved() {
        meals.hasLows = null
        log()
        tap("Meal")
        rule.onNodeWithContentDescription("Type what you’re eating").performTextInput(FakeMeals.WORDS)
        tap("Add")
        meals.failure = MealFailure.NoLows
        tap("Save, use 62 g")
        assertTrue(shows("Meal not saved · No Blood sugar meal there"))
        assertFalse(shows("Try again"))
        meals.failure = null
        tap("Save, use 62 g")
        assertEquals(1, meals.diary.size)
        assertTrue(meals.mealtimes.last() != Mealtime.BloodSugar)
    }

    @Test
    fun withoutSparkyFitnessLogCarbsAndSettingsAreAsTheyWere() {
        log(FakeMeals(MealAccount.NotConnected()))
        field("Carbs").performTextInput("15")
        assertFalse(shows("Find a food") || shows("Grams") || shows("Log 15"))
        tap("Log")
        assertEquals(listOf("log 15 c1"), now.sent)
        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithContentDescription("Settings").performClick()
        assertFalse(shows("Candy"))
    }

    @Test
    fun aFoodOfHisIsAddedOnceItsPiecesAreKnown() {
        meals.candies = emptyList()
        meals.found = FakeMeals.SOUR
        settings("Candy", "Add candy")
        rule.onNodeWithContentDescription("Name").performTextInput("sour patch")
        tap("Sour Patch Kids")
        button("Add").assertIsNotEnabled()
        field("Pieces").performTextInput("8")
        assertTrue(shows("3 g carbs, 12.5 calories each"))
        tap("Add")
        meals.candies.single().let { assertEquals(listOf("Sour Patch Kids", 3.0, 12.5, "f Sour Patch Kids"), listOf(it.name, it.carbs, it.calories, it.known?.foodId)) }
        assertTrue(shows("Default") && shows("3 g carbs each"))
    }

    @Test
    fun aFoodWithNoCarbsListedIsNotAddedAsNone() {
        meals.found = FakeMeals.SOUR
        settings("Candy", "Add candy")
        rule.onNodeWithContentDescription("Name").performTextInput("sour patch")
        tap("Sour Patch Mini")
        field("Pieces").performTextInput("10")
        button("Add").assertIsNotEnabled()
    }

    @Test
    fun aNewCandyTakesTheCarbsHeEnters() {
        settings("Candy", "Add candy")
        rule.onNodeWithContentDescription("Name").performTextInput("Sour patch")
        tap("“Sour patch”")
        button("Add").assertIsNotEnabled()
        field("Carbs").performTextInput("3")
        tap("Add")
        meals.candies.last().let { assertEquals(listOf("Sour patch", 3.0, 12.0, null), listOf(it.name, it.carbs, it.calories, it.known)) }
        assertEquals("Skittles", meals.candies.first().name)
    }

    @Test
    fun aCandyIsRenamedAndCorrectedWithSaveOnly() {
        settings("Candy", "Starburst")
        button("Save").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Name").performTextReplacement("Starburst minis")
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(FakeMeals.CANDIES, meals.candies)
        tap("Starburst")
        rule.onNodeWithContentDescription("Name").performTextReplacement("Starburst minis")
        field("Carbs each").performTextReplacement("")
        button("Save").assertIsNotEnabled()
        field("Carbs each").performTextInput("2")
        tap("Save")
        assertEquals(Candy("Starburst minis", 2.0, 20.0, id = "st"), meals.candies[1])
        tap("Starburst minis")
        tap("Make default")
        assertEquals("st", meals.candies.first().id)
        tap("Skittles")
        tap("Remove")
        assertEquals(listOf("st", "gl"), meals.candies.map { it.id })
        repeat(2) { rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle() }
        tap("Log carbs")
        field("Starburst minis").performTextInput("3")
        tap("Log 6 g")
        assertEquals(listOf("log 6 c1") to listOf("Starburst minis" to 2.0), now.sent.toList() to now.diary.map { it!!.candy.name to it.candy.carbs })
    }

    @Test
    fun whatIsNotSentIsSaidInSettings() {
        meals.waiting = Diary.Waiting(2, MealFailure.CantReach)
        settings()
        assertTrue(shows("2 not sent"))
        tap("SparkyFitness")
        assertTrue(shows("Not sent yet") && shows("Can't reach SparkyFitness"))
        rule.runOnIdle { meals.hasLows = false; meals.waiting = Diary.Waiting(1, MealFailure.NoLows) }
        rule.waitForIdle()
        assertTrue(shows("Not found") && shows("Add Blood sugar there"))
    }
}
