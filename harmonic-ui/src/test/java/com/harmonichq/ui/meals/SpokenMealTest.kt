package com.harmonichq.ui.meals

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.Outcome
import com.harmonichq.meals.DiaryRow
import com.harmonichq.meals.FoodOf
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.MealLine
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Much
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Said
import com.harmonichq.ui.day.DAY_BODY
import com.harmonichq.ui.day.DayText
import com.harmonichq.ui.food.FakeFood
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.SpokenMeals
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalTime

/** A meal he speaks into the watch (#430), beside the same Meal on the phone, against a fake SparkyFitness and a fake pump. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class SpokenMealTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = FakeNow(inRange())
    private val pump = FakePump(connected())
    private val meals = FakeMeals()
    private val claude = FakeClaude()
    /** The time it is. With the screens closed Home's stands still, until it is told to look. */
    private var clockMs = now.state.nowMs
    private val link = object : NowLink by now {
        override fun refresh() { now.state = now.state.copy(nowMs = clockMs) }
    }
    private val today get() = Instant.ofEpochMilli(clockMs).atZone(now.state.zone).toLocalDate()

    private fun open() {
        meals.past = FakeMeals.eaten(today)
        rule.setContent { HarmonicApp(pump = pump, now = link, meals = meals, claude = claude) }
        rule.waitForIdle()
    }

    private fun at(hour: Int, minute: Int) { clockMs = today.atTime(LocalTime.of(hour, minute)).atZone(now.state.zone).toInstant().toEpochMilli() }

    private val spoken get() = SpokenMeals.current()!!

    /** [ask] on the main thread, as the watch's adapter does. */
    private fun <T> begin(ask: suspend SpokenMeals.() -> T): Deferred<T> {
        lateinit var job: Deferred<T>
        rule.runOnUiThread { job = CoroutineScope(Dispatchers.Main.immediate).async { spoken.ask() } }
        rule.waitForIdle()
        return job
    }

    private fun <T> ask(ask: suspend SpokenMeals.() -> T): T = begin(ask).run { assertTrue("it was answered", isCompleted); getCompleted() }
    private fun speak(words: String = FakeMeals.WORDS, id: String = "m1") = ask { workOut(id, words) }
    private fun save(id: String = "m1") = ask { save(id) }
    private fun take(id: String = "m1") = ask { take(id) }

    private fun stand() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
    }

    private fun tap(words: String) {
        stand()
        rule.onAllNodes(hasText(words) and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    private fun close() {
        rule.waitForIdle()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun shows(words: String) = rule.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()
    private fun has(words: String) = rule.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun carbs() = rule.onNode(hasSetTextAction() and hasText("Carbs")).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun add(words: String) {
        if (rule.onAllNodesWithContentDescription(BOX).fetchSemanticsNodes().isEmpty()) tap("Type anything else")
        rule.onNodeWithContentDescription(BOX).performTextReplacement(words)
        tap("Add")
    }

    /** From the first step to Deliver. */
    private fun deliver() { repeat(2) { tap("Next") }; tap("Deliver") }
    private fun boluses() = now.sent.count { it.startsWith("bolus") }

    private val sentence = "same as lunch yesterday without the broccoli, and a cookie"
    private fun PastMeal.butBroccoli() = Said.Eaten("same as lunch yesterday", listOf(this), leftOut = setOf(FoodOf(this, 3)))

    /** The foods he has saved (#456). */
    @Test
    fun aSavedFoodHasItsOwnFiguresAndARestaurantIsEachFoods() {
        meals.library = listOf(FakeMeals.DELUXE)
        claude.finds["medium fry"] = FakeMeals.HALF_FRY
        claude.parts = { listOf(Said.Saved("Burger Barn spicy deluxe", FakeMeals.DELUXE, Much(230.0, Much.Counts.Measure, "g"), guessed = true), Said.Food("half a medium fry", "medium fry", "Burger Barn")) }
        open()
        val heard = speak("Burger Barn spicy deluxe, half a medium fry")
        assertEquals(listOf("Spicy deluxe" to "230 g, unsure", "Medium fry" to "0.5 medium, from FatSecret"), heard.foods.map { it.name to it.under })
        assertEquals(listOf(FakeMeals.DELUXE), claude.givenFoods)
        assertTrue(meals.asked.isEmpty())
        save()
        assertEquals(listOf(55 to "Burger Barn", 22 to "Burger Barn"), meals.saved.single().first.ingredients.map { it.macros.carbs to it.brand })
    }

    @Test
    fun aDishFromTheWebSaysItIsAnEstimateAndIsSavedOnce() {
        claude.parts = { listOf(Said.Food("fish tacos", "fish tacos", "Casa Luna")) }
        claude.finds["fish tacos"] = FakeMeals.FISH_TACOS
        open()
        val heard = speak("Casa Luna fish tacos")
        assertEquals(listOf(Triple("Fish tacos", "1 order of 3 tacos, web estimate", 58)), heard.foods.map { Triple(it.name, it.under, it.carbs) })
        save()
        assertEquals(listOf(FakeMeals.FISH_TACOS.food), meals.saved.single().first.ingredients)
        assertEquals(1, claude.looks.size)
    }

    @Test
    fun aDishHeHasToChooseHasNoCarbsOnTheWatch() {
        claude.parts = { listOf(Said.Food("fish tacos", "fish tacos", "Casa Luna")) }
        claude.finds["fish tacos"] = FakeMeals.WHICH_TACOS
        open()
        val heard = speak("Casa Luna fish tacos")
        assertEquals(listOf(Triple("Fish tacos", "Which one? 2 dishes fit", null)), heard.foods.map { Triple(it.name, it.under, it.carbs) })
        assertNull(heard.total)
    }

    @Test
    fun savedFoodsThatCouldNotBeReadStopTheCall() {
        meals.libraryFailure = MealFailure.CantReach
        open()
        assertNull(speak("a cookie").total)
        assertTrue(claude.asked.isEmpty() && meals.asked.isEmpty())
    }

    /** What the phone keeps of it (#453). */
    @Test
    fun theRecordHasTheMealItRepeatsAndWhereItsCarbsWent() {
        at(13, 24)
        meals.estimates["a cookie"] = COOKIE
        claude.parts = { given -> listOf(given.first { it.type == "lunch" }.butBroccoli(), Said.Food("a cookie", "cookie")) }
        open()
        speak(sentence)
        assertTrue("nothing before he approves", meals.lines.isEmpty())
        save()
        val approved = meals.lines<MealLine.Approved>().single()
        assertEquals(clockMs to "lunch", approved.ate to approved.mealtime)
        assertEquals(List(3) { "past meal" to "p2" } + ("estimate" to null), approved.foods.map { it.from to it.pastMeal })
        assertEquals("d1", meals.lines<MealLine.InDiary>().single().diary)
        take()
        ask { giveBack("m1") }
        take()
        ask { fed("m1", "w2", true, 74) }
        assertEquals(MealLine.Fed(approved.meal, clockMs, "bolus", "w2", null, 74, 74, typed = false), meals.lines<MealLine.Fed>().single())
    }

    /** The watch would use its carbs as those of now. */
    @Test
    fun aMealGivenAnotherTimeOnThePhoneIsAnotherForTheWatch() {
        at(13, 24)
        now.state = now.state.copy(nowMs = clockMs)
        open()
        speak()
        tap("Meal")
        stand()
        rule.onNode(hasText("Started", substring = true) and hasClickAction()).performClick()
        tap("Eaten now")
        rule.onNodeWithContentDescription("12 o'clock").performClick()
        tap("OK")
        close()
        assertEquals(SpokenMeals.Save.Changed, save())
        assertTrue(meals.saved.isEmpty())
    }

    /** Nobody picked the clock's mealtime it was worked out with. */
    @Test
    fun theMealtimeOfASpokenMealFollowsTheTimeHeGives() {
        at(17, 24)
        now.state = now.state.copy(nowMs = clockMs)
        open()
        speak()
        tap("Meal")
        stand()
        rule.onNode(hasText("Started", substring = true) and hasClickAction()).performClick()
        rule.onNodeWithText("Dinner").assertExists()
        tap("Eaten now")
        rule.onNodeWithContentDescription("1 o'clock").performClick()
        tap("OK")
        rule.onNodeWithText("Lunch").assertExists()
    }

    /** Picked while it was still worked out, it is his. */
    @Test
    fun theMealtimeHePickedForASpokenMealStays() {
        at(17, 24)
        now.state = now.state.copy(nowMs = clockMs)
        open()
        meals.hold = CompletableDeferred()
        val worked = begin { workOut("m1", FakeMeals.WORDS) }
        tap("Meal")
        stand()
        rule.onNode(hasText("Started", substring = true) and hasClickAction()).performClick()
        tap("Dinner")
        tap("Snack")
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        rule.waitForIdle()
        assertTrue(worked.isCompleted)
        tap("Eaten now")
        rule.onNodeWithContentDescription("1 o'clock").performClick()
        tap("OK")
        rule.onNodeWithText("Snack").assertExists()
    }

    /** Typed on the watch as on the phone: they are his diary's already, once. */
    @Test
    fun aSavedMealsCarbsTypedOnTheWatchAreTheMeals() {
        open()
        speak()
        save()
        assertFalse("another number is his own", ask { typed(15, "c1", false) })
        assertTrue(ask { typed(62, "c2", false) })
        assertFalse("once", ask { typed(62, "c3", false) })
        assertEquals(listOf("c2" to true), meals.lines<MealLine.Fed>().map { it.request to it.typed })
        assertFalse("nor by the meal itself", take())
    }

    @Test
    fun aSentenceGivesTheWatchTheSameFoodsAsTypedIntoMeal() {
        meals.estimates["a cookie"] = COOKIE
        claude.parts = { given -> listOf(given.first { it.type == "lunch" }.butBroccoli(), Said.Food("a cookie", "cookie")) }
        open()
        val meal = speak(sentence)
        assertEquals(listOf("White rice, cooked", "Grilled chicken thigh", "Teriyaki sauce", "Cookie"), meal.foods.map { it.name })
        assertEquals(listOf(45, 0, 9, 20), meal.foods.map { it.carbs })
        assertEquals(listOf("1 cup, as yesterday", "1 medium, as yesterday", "2 tbsp, unsure", "1 large, estimated"), meal.foods.map { it.under })
        assertEquals(listOf(false, false, true, false), meal.foods.map { it.unsure })
        assertEquals(listOf("Steamed broccoli") to 74, meal.leftOut to meal.total)
        assertEquals("only the new food", listOf("a cookie"), meals.asked)
        // It waits on the phone, as if he had typed it there and left.
        tap("Meal")
        assertTrue(shows("Not finished"))
        tap("Clear")
        add(sentence)
        for (name in meal.foods.map { it.name }) assertTrue(name, shows(name))
        rule.onNodeWithContentDescription("74 g carbs").assertExists()
        assertTrue(has("steamed\u00a0broccoli"))
        for (under in meal.foods.map { it.under }) assertTrue(under, has(under))
    }

    @Test
    fun eachNewFoodIsOneFoodAsOnMealOnceBothEstimatesAreIn() {
        val words = twoNewFoods()
        open()
        meals.holds["a cookie"] = CompletableDeferred()
        val worked = begin { workOut("m1", words) }
        assertFalse("the cookie is still to come", worked.isCompleted)
        rule.runOnIdle { meals.holds.getValue("a cookie").complete(Unit) }
        rule.waitForIdle()
        val meal = worked.getCompleted()
        assertEquals(listOf("Rice bowl" to 62, "Cookie" to 20), meal.foods.map { it.name to it.carbs })
        assertEquals(listOf("4 ingredients, unsure", "1 large, estimated"), meal.foods.map { it.under })
        assertEquals(82, meal.total)
        assertEquals(SpokenMeals.Save.Saved, save())
        tap("Meal")
        typed(words, meal)
        rule.onNodeWithContentDescription("82 g carbs").assertExists()
        tap("Save")
        assertEquals("the same is saved", meals.saved[0].first, meals.saved[1].first)
        assertEquals(listOf("Rice bowl", "Cookie"), meals.saved[0].first.ingredients.map { it.name })
    }

    @Test
    fun aNewFoodWhoseEstimateFailsHasNoFiguresAsOnMeal() {
        val words = twoNewFoods()
        meals.failures["a cookie"] = MealFailure.TooSlow
        open()
        val meal = speak(words)
        assertEquals(listOf("Cookie" to null, "Rice bowl" to 62), meal.foods.map { it.name to it.carbs })
        assertEquals(listOf(MealFailure.TooSlow.words, "4 ingredients, unsure"), meal.foods.map { it.under })
        assertNull(meal.total)
        assertEquals(SpokenMeals.Save.Changed, save())
        tap("Meal")
        tap("Clear")
        typed(words, meal)
        assertTrue(shows("Cookie needs carbs"))
        assertTrue(meals.saved.isEmpty())
    }

    /** Words for a rice bowl of four ingredients and a cookie, each estimated by itself. */
    private fun twoNewFoods(): String {
        meals.estimates["a cookie"] = COOKIE
        claude.parts = { listOf(Said.Food("a rice bowl", "rice bowl"), Said.Food("a cookie", "cookie")) }
        return "a rice bowl and a cookie"
    }

    /** [words] typed into Meal show what the watch has of [meal]. */
    private fun typed(words: String, meal: SpokenMeals.Worked) {
        add(words)
        for (food in meal.foods) assertTrue(food.name, shows(food.name) && has(food.under))
    }

    @Test
    fun aFoodWithNoFiguresHasNoCarbsAndTheMealNoTotal() {
        claude.parts = { given -> listOf(given.first { it.type == "lunch" }.butBroccoli(), Said.NotFound("the leftover thing")) }
        open()
        val meal = speak(sentence)
        // First, as on Meal.
        assertEquals("The leftover thing" to null, meal.foods.first().run { name to carbs })
        assertEquals("Not found", meal.foods.first().under)
        assertNull(meal.total)
        assertEquals(SpokenMeals.Save.Changed, save())
        assertTrue(meals.saved.isEmpty())
    }

    @Test
    fun wordsWithNoFoodGiveNone() {
        claude.parts = { listOf(Said.Other("never mind")) }
        open()
        assertTrue(speak("never mind").foods.isEmpty())
        tap("Meal")
        assertFalse(shows("Not finished"))
        close()
        claude.parts = null
        meals.failure = MealFailure.NoFood
        assertTrue(speak("a table", "m2").foods.isEmpty())
    }

    @Test
    fun withTheScreensClosedForAnHourItIsSavedAtTheRealTimeAndItsMealtime() {
        at(10, 30)
        open()
        rule.runOnIdle { link.refresh() }
        at(11, 40)
        speak()
        at(11, 41)
        assertEquals(SpokenMeals.Save.Saved, save())
        assertEquals(clockMs, meals.saved.single().second)
        assertEquals(listOf(Mealtime.Lunch), meals.mealtimes)
    }

    @Test
    fun aMealIsSavedOnceHoweverOftenItIsAsked() {
        open()
        speak()
        assertEquals(SpokenMeals.Save.Saved, save())
        assertEquals(SpokenMeals.Save.Saved, save())
        assertEquals(1, meals.saved.size)
        assertEquals(listOf(FakeMeals.BOWL.asOne(FakeMeals.WORDS)) to FakeMeals.WORDS, meals.saved.single().first.run { ingredients to words })
        assertTrue("nothing went to the pump", now.sent.isEmpty())
    }

    @Test
    fun twoAskedAtOnceSaveOne() {
        open()
        speak()
        meals.hold = CompletableDeferred()
        val both = List(2) { begin { save("m1") } }
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        rule.waitForIdle()
        assertEquals(List(2) { SpokenMeals.Save.Saved }, both.map { it.getCompleted() })
        assertEquals(1, meals.saved.size)
    }

    @Test
    fun aMealTheServerKeptWithoutAnAnswerIsNotSavedAgain() {
        open()
        speak()
        meals.keepsAnyway = true
        meals.failure = MealFailure.TooSlow
        assertEquals(SpokenMeals.Save.Not(MealFailure.TooSlow), save())
        assertFalse("its carbs are not to be used", take())
        meals.failure = null
        assertEquals(SpokenMeals.Save.Saved, save())
        assertEquals(1, meals.saved.size)
        assertTrue(take())
    }

    @Test
    fun aTryAgainAfterCarbsWereRecordedIsChanged() {
        open()
        speak()
        meals.keepsAnyway = true
        meals.failure = MealFailure.TooSlow
        save()
        meals.failure = null
        now.recorded = { true }
        assertEquals(SpokenMeals.Save.Changed, save())
        assertFalse(take())
    }

    @Test
    fun aSaveRefusedSaysWhyAndItsCarbsCannotBeTaken() {
        open()
        claude.mealtime = Mealtime.BloodSugar
        speak()
        for (why in listOf(MealFailure.ReadOnlyKey, MealFailure.CantReach)) {
            meals.failure = why
            assertEquals(SpokenMeals.Save.Not(why), save())
            assertFalse(take())
        }
    }

    @Test
    fun withNoCategoryForLowsNothingIsSavedAndTheMealWaits() {
        open()
        claude.mealtime = Mealtime.BloodSugar
        speak()
        meals.failure = MealFailure.NoLows
        assertEquals(SpokenMeals.Save.Not(MealFailure.NoLows), save())
        assertFalse(take())
        tap("Meal")
        assertTrue(shows("Not finished"))
    }

    @Test
    fun aFoodCorrectedOnThePhoneIsChanged() {
        open()
        speak()
        tap("Meal")
        resume()
        tap(BOWL)
        tap("Steamed broccoli")
        tap("Remove")
        tap("Done")
        assertEquals(SpokenMeals.Save.Changed, save())
        assertTrue(meals.saved.isEmpty() && shows("Save"))
    }

    @Test
    fun aMealtimeChangedOnThePhoneIsChanged() {
        at(8, 10)
        open()
        speak()
        tap("Meal")
        resume()
        tap("Breakfast")
        tap("Dinner")
        assertEquals(SpokenMeals.Save.Changed, save())
        assertTrue(meals.saved.isEmpty())
    }

    @Test
    fun aNameChangedOnThePhoneIsChanged() {
        open()
        speak()
        tap("Meal")
        resume()
        rule.onNode(SemanticsMatcher("changes the name") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Change name" }).performClick()
        rule.onNodeWithContentDescription("Name").performTextReplacement("Late lunch")
        tap("Done")
        assertEquals(SpokenMeals.Save.Changed, save())
        assertTrue(meals.saved.isEmpty())
    }

    @Test
    fun aMealFinishedOnThePhoneIsChanged() {
        open()
        speak()
        tap("Meal")
        resume()
        tap("Save")
        assertEquals(1, meals.saved.size)
        assertEquals(SpokenMeals.Save.Changed, save())
        assertEquals(1, meals.saved.size)
        assertFalse(take())
    }

    @Test
    fun aMealHalfTypedOnThePhoneIsStillThere() {
        open()
        tap("Meal")
        meals.meal = COOKIE
        add("a cookie")
        tap("Type anything else")
        type("half a sentence")
        meals.meal = FakeMeals.BOWL
        speak()
        assertEquals(SpokenMeals.Save.Saved, save())
        rule.waitForIdle()
        assertTrue("what he typed is in the box", has("half a sentence"))
        close()
        tap("Meal")
        assertTrue(shows("Not finished"))
        resume()
        assertTrue(shows("A cookie") && meals.saved.size == 1)
    }

    /** On Home at [hour], [minute]. */
    private fun later(hour: Int, minute: Int) {
        at(hour, minute)
        rule.runOnIdle { link.refresh() }
    }

    /** "a cookie", typed into Meal and left there. */
    private fun leaveCookie() {
        tap("Meal")
        add("a cookie")
        close()
    }

    @Test
    fun aTypedMealAndASpokenOneBothWaitAndTheOneStartedLastShows() {
        open()
        later(12, 0)
        leaveCookie()
        later(12, 10)
        speak("toast")
        tap("Meal")
        assertTrue(shows("Toast") && !shows("A cookie"))
        tap("Clear")
        assertTrue(shows("A cookie") && !shows("Toast"))
        resume()
        assertTrue(shows("Save"))
        assertEquals("cleared", SpokenMeals.Save.Changed, save())
    }

    @Test
    fun aFoodAddedToATypedMealLeavesTheSpokenOneWaiting() {
        open()
        later(12, 0)
        tap("Meal")
        add("a cookie")
        later(12, 10)
        speak("toast")
        add("an apple")
        close()
        tap("Meal")
        assertTrue(shows("Toast"))
        close()
        assertEquals(SpokenMeals.Save.Saved, save())
        tap("Meal")
        resume()
        assertTrue(shows("A cookie") && shows("An apple"))
    }

    @Test
    fun hisNextSentenceEndsTheSpokenMealAndNotTheTypedOne() {
        open()
        later(12, 0)
        leaveCookie()
        speak("toast")
        tap("Meal")
        close()
        later(12, 10)
        speak("soup", "m2")
        assertEquals("a newer one took its place", SpokenMeals.Save.Changed, save())
        tap("Meal")
        assertTrue(shows("Soup"))
        tap("Clear")
        assertTrue(shows("A cookie"))
        tap("Clear")
        assertFalse(shows("Not finished"))
    }

    @Test
    fun aSpokenMealLeftOpenOnThePhoneDoesNotTakeThePlaceOfTheNextOne() {
        open()
        later(12, 0)
        leaveCookie()
        later(12, 5)
        speak("toast")
        tap("Meal")
        resume()
        later(12, 10)
        speak("soup", "m2")
        close()
        tap("Meal")
        assertTrue(shows("Soup"))
        close()
        assertEquals(SpokenMeals.Save.Changed, save())
        assertEquals(SpokenMeals.Save.Saved, save("m2"))
        tap("Meal")
        assertTrue(shows("A cookie"))
    }

    @Test
    fun eachOfTheTwoWaitsForTwoHours() {
        open()
        later(10, 0)
        leaveCookie()
        later(11, 50)
        speak("toast")
        later(12, 1)
        tap("Meal")
        assertTrue(shows("Toast"))
        tap("Clear")
        assertFalse("the cookie is over", shows("Not finished"))
    }

    @Test
    fun withBothWaitingTheWatchSavesItsOwnAndItsCarbsAreUsedOnce() {
        open()
        now.recorded = { false }
        later(12, 0)
        leaveCookie()
        later(12, 10)
        speak("toast")
        tap("Meal")
        close()
        assertEquals(SpokenMeals.Save.Saved, save())
        assertEquals("Toast", meals.saved.single().first.name)
        assertTrue(take())
        assertFalse(take())
        tap("Meal")
        assertTrue(shows("A cookie") && !shows("Toast"))
    }

    @Test
    fun aSaveWithNoCategoryForLowsLeavesTheTypedMealOpenAndTheSpokenOneWaiting() {
        open()
        later(12, 0)
        tap("Meal")
        add("a cookie")
        later(12, 10)
        claude.mealtime = Mealtime.BloodSugar
        speak("toast")
        meals.failure = MealFailure.NoLows
        assertEquals(SpokenMeals.Save.Not(MealFailure.NoLows), save())
        rule.waitForIdle()
        assertTrue(shows("A cookie") && !shows("Toast"))
        close()
        tap("Meal")
        assertTrue(shows("Toast"))
        tap("Clear")
        assertTrue(shows("A cookie"))
    }

    /** The spoken "toast", opened on the phone with a tap on Not finished. */
    private fun openToast() {
        speak("toast")
        tap("Meal")
        resume()
    }

    @Test
    fun whatHeTypesOnceASpokenMealIsEmptiedIsATypedOne() {
        open()
        later(12, 0)
        openToast()
        tap("Toast")
        tap("Remove")
        add("a cookie")
        close()
        later(12, 10)
        speak("soup", "m2")
        tap("Meal")
        assertTrue(shows("Soup"))
        tap("Clear")
        assertTrue(shows("A cookie"))
    }

    @Test
    fun whatHeTypesOnceASpokenSentenceIsRemovedLeavesTheNextSpokenMealWaiting() {
        open()
        later(12, 0)
        openToast()
        tap("Edit")
        rule.onNodeWithContentDescription(BOX).performTextReplacement("")
        tap("Remove")
        later(12, 10)
        speak("soup", "m2")
        later(12, 20)
        add("a cookie")
        close()
        tap("Meal")
        assertTrue(shows("A cookie"))
        tap("Clear")
        assertTrue(shows("Soup"))
    }

    @Test
    fun hisNextSentenceTakesThePlaceOfTheLastAlsoWithTheClockSetBack() {
        open()
        later(12, 10)
        speak("toast")
        later(12, 0)
        speak("soup", "m2")
        tap("Meal")
        assertTrue(shows("Soup"))
        assertEquals(SpokenMeals.Save.Changed, save())
        assertEquals(SpokenMeals.Save.Saved, save("m2"))
    }

    @Test
    fun aSpokenMealThatFailedToSaveOnThePhoneWaitsBesideTheTypedOne() {
        open()
        later(12, 0)
        leaveCookie()
        later(12, 10)
        openToast()
        meals.failure = MealFailure.TooSlow
        tap("Save")
        meals.failure = null
        stand()
        rule.onNodeWithContentDescription("Back").performClick()
        close()
        tap("Meal")
        assertTrue(shows("Toast"))
        tap("Clear")
        assertTrue(shows("A cookie"))
    }

    @Test
    fun aSaveWithNoCategoryForLowsLeavesTheSpokenMealOpenWhenItWas() {
        open()
        later(12, 0)
        leaveCookie()
        later(12, 10)
        claude.mealtime = Mealtime.BloodSugar
        openToast()
        meals.failure = MealFailure.NoLows
        assertEquals(SpokenMeals.Save.Not(MealFailure.NoLows), save())
        rule.waitForIdle()
        assertTrue(shows("Toast") && !shows("A cookie"))
        close()
        tap("Meal")
        assertTrue(shows("Toast"))
        tap("Clear")
        assertTrue(shows("A cookie"))
    }

    @Test
    fun aTryAgainWithNoCategoryForLowsBringsBackTheMealHeHadOpen() {
        open()
        later(12, 0)
        tap("Meal")
        add("a cookie")
        later(12, 10)
        claude.mealtime = Mealtime.BloodSugar
        speak("toast")
        meals.failure = MealFailure.TooSlow
        assertEquals(SpokenMeals.Save.Not(MealFailure.TooSlow), save())
        meals.failure = MealFailure.NoLows
        assertEquals(SpokenMeals.Save.Not(MealFailure.NoLows), save())
        rule.waitForIdle()
        assertTrue(shows("A cookie") && !shows("Toast"))
    }

    @Test
    fun aSaveThatFailsWhileMealIsOpenOnAPastDayLeavesThatDaysMealOpen() {
        open()
        claude.mealtime = Mealtime.BloodSugar
        speak("toast")
        meals.failure = MealFailure.TooSlow
        assertEquals(SpokenMeals.Save.Not(MealFailure.TooSlow), save())
        rule.onNode(hasContentDescription("Food") and isSelectable()).performClick()
        rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width * 0.2f, height / 2f), Offset(width * 0.9f, height / 2f), 200) }
        tap("Meal")
        meals.failure = MealFailure.NoLows
        assertEquals(SpokenMeals.Save.Not(MealFailure.NoLows), save())
        rule.waitForIdle()
        assertTrue(has("For yesterday"))
    }

    @Test
    fun withBothWaitingOneChangedOnThePhoneIsNotSaved() {
        open()
        later(12, 0)
        leaveCookie()
        later(12, 10)
        speak("toast")
        tap("Meal")
        resume()
        tap("Lunch")
        tap("Dinner")
        close()
        assertEquals(SpokenMeals.Save.Changed, save())
        tap("Meal")
        assertTrue(shows("Toast"))
        tap("Clear")
        assertTrue(shows("A cookie") && meals.saved.isEmpty())
    }

    @Test
    fun aSaveUnderWayOnThePhoneIsWaitedForAndAFailedOneIsSettled() {
        open()
        tap("Meal")
        meals.meal = COOKIE
        add("a cookie")
        meals.hold = CompletableDeferred()
        tap("Save")
        meals.meal = FakeMeals.BOWL
        meals.keepsAnyway = true
        val first = meals.hold!!
        meals.hold = null
        speak()
        val saving = begin { save("m1") }
        assertFalse(saving.isCompleted)
        meals.failure = MealFailure.TooSlow
        rule.runOnIdle { first.complete(Unit) }
        rule.waitForIdle()
        // SparkyFitness does not say whether it has the cookie.
        assertEquals(SpokenMeals.Save.Not(MealFailure.TooSlow), saving.getCompleted())
        assertEquals(1, meals.saved.size)
        meals.failure = null
        assertEquals(SpokenMeals.Save.Saved, save())
        assertEquals(listOf("A cookie", BOWL), meals.saved.map { it.first.ingredients.first().name })
    }

    @Test
    fun carbsUsedOnThePhoneAfterAFailedSaveAreNotTheWatchsOnceItIsSaved() {
        now.recorded = { false }
        open()
        speak()
        meals.failure = MealFailure.CantReach
        assertEquals(SpokenMeals.Save.Not(MealFailure.CantReach), save())
        assertFalse("it still needs the save", take())
        meals.failure = null
        tap("Meal")
        tap("Log carbs")
        tap("Log 62 g")
        assertEquals(1, now.sent.size)
        assertEquals(SpokenMeals.Save.Changed, save())
        assertFalse(take())
        assertEquals(1, meals.diary.size)
    }

    @Test
    fun aFailedMealOfThePhoneThatIsNotThereIsNotLost() {
        open()
        tap("Meal")
        meals.meal = COOKIE
        add("a cookie")
        meals.failure = MealFailure.CantReach
        tap("Save")
        meals.failure = null
        meals.meal = FakeMeals.BOWL
        speak()
        assertEquals(SpokenMeals.Save.Saved, save())
        assertTrue(shows("Not finished"))
        resume()
        assertTrue(shows("A cookie"))
    }

    @Test
    fun aBolusOnTheWatchEndsTheOfferUnlessThePumpDidNotGetIt() {
        open()
        now.recorded = { false }
        speak()
        save()
        tap("Meal")
        assertTrue(has("carbs not used"))
        close()
        assertTrue(take())
        assertFalse("once", take())
        tap("Meal")
        assertFalse(has("carbs not used"))
        close()
        ask { giveBack("m1") }
        tap("Meal")
        assertTrue(has("carbs not used"))
        close()
        assertTrue(take())
    }

    /** Once he corrects its carbs on Food, or deletes it there, what Meal has of it is old (#443). */
    @Test
    fun aMealCorrectedOrDeletedOnFoodIsNoLongerOffered() {
        open()
        for ((n, change) in listOf<() -> Unit>(
            { tap("White Rice"); figure("Carbs", "20"); tap("Save") }, { tap("White Rice"); figure("Amount", "2"); tap("Save") }, { tap("White Rice"); tap("Delete") }, { tap("Delete") },
            // It says that it failed, and may have been done all the same.
            { tap("White Rice"); figure("Carbs", "20"); meals.refused += MealFailure.CantReach; tap("Save"); close() },
            // Undo does not bring the offer back.
            { tap("Delete"); tap("Undo") },
            { pick("Amount", "All", "1/2"); tap("Save") },
            // Eaten another day, it is none to dose for now.
            { rule.onNode(hasText("Day") and hasText("Today") and hasClickAction()).performClick(); rule.onNodeWithContentDescription(DayText.date(today.minusDays(1)), substring = true).performClick(); stand(); tap("Save") },
        ).withIndex()) {
            // Later than the change to the one before, which has the same name.
            clockMs += 60_000
            onFood("m$n") { change() }
            tap("Meal")
            assertFalse("$n", has("carbs not used"))
            close()
            assertFalse("$n on the watch", take("m$n"))
            assertFalse("$n typed", ask { typed(62, "b1", bolus = true) })
        }
    }

    @Test
    fun aChangeOnFoodThatLeavesItsCarbsKeepsTheOffer() {
        open()
        onFood("m1") { tap("White Rice"); figure("Fat", "9"); tap("Save") }
        tap("Meal")
        assertTrue(has("carbs not used"))
        close()
        assertTrue(take())
    }

    /** One of the same name, eaten another day, is another meal. */
    @Test
    fun aMealOfTheSameNameOnAnotherDayKeepsTheOffer() {
        open()
        val yesterday = today.minusDays(1)
        onFood("m1", { meals.days[yesterday] = bowl(); rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width * 0.2f, height / 2f), Offset(width * 0.9f, height / 2f), 200) }; stand() }) { tap("Delete") }
        tap("Meal")
        assertTrue(has("carbs not used"))
    }

    /** He deletes a wrong one and saves the meal anew, with the time he ate, which is before the deletion. */
    @Test
    fun aMealSavedAnewAfterADeletionIsOfferedWhateverTimeHeAte() {
        at(13, 24)
        now.state = now.state.copy(nowMs = clockMs)
        open()
        onFood("m1") { tap("Delete") }
        clockMs += 60_000
        rule.runOnUiThread(link::refresh)
        speak(id = "m2")
        tap("Meal")
        stand()
        rule.onNode(hasText("Started", substring = true) and hasClickAction()).performClick()
        tap("Eaten now")
        rule.onNodeWithContentDescription("12 o'clock").performClick()
        tap("OK")
        tap("Save")
        tap("Done")
        tap("Meal")
        assertTrue(has("carbs not used"))
    }

    /** The phone's clock went back since: the watch does not get the old carbs either. */
    @Test
    fun aChangeWithTheClockSetBackEndsTheOffer() {
        open()
        onFood("m1") { clockMs -= 30 * 60_000; rule.runOnUiThread(link::refresh); tap("Delete") }
        assertFalse(take())
    }

    @Test
    fun aMealDeletedDuringItsBolusIsNotOfferedWhenThePumpDidNotGetIt() {
        open()
        now.recorded = { false }
        speak()
        save()
        assertTrue(take())
        changeOnFood { tap("Delete") }
        ask { giveBack("m1") }
        tap("Meal")
        assertFalse(has("carbs not used"))
        close()
        assertFalse(take())
    }

    /** Its save was made and the answer lost. He deletes it on Food, and saves it again. */
    @Test
    fun aMealDeletedBeforeItsSaveWasKnownIsNotOffered() {
        open()
        now.recorded = { false }
        speak()
        meals.failure = MealFailure.CantReach
        assertEquals(SpokenMeals.Save.Not(MealFailure.CantReach), save())
        meals.failure = null
        changeOnFood { tap("Delete") }
        assertEquals(SpokenMeals.Save.Changed, save())
        assertFalse(take())
    }

    @Test
    fun aFoodByItselfWithTheMealsNameKeepsTheOffer() {
        open()
        now.recorded = { false }
        speak()
        save()
        val name = meals.saved.last().first.name
        meals.days[today] = FakeFood.day(416, 2000, null, FakeFood.meal("Lunch", FakeFood.one(name, "1 bowl", 416, 30, 45, 11)))
        rule.onNode(hasContentDescription("Food") and isSelectable()).performClick()
        rule.onNode(hasContentDescription("Lunch", substring = true) and hasClickAction()).performClick()
        tap(name)
        tap("Delete")
        rule.onNodeWithText("$name deleted").assertExists()
        assertTrue(take())
    }

    private fun pick(name: String, from: String, to: String) {
        rule.onNode(hasText(name) and hasText(from) and hasClickAction()).performClick()
        rule.onNodeWithText(to).performClick()
        stand()
    }

    private fun bowl() = FakeFood.day(416, 2000, null, FakeFood.meal("Lunch", DiaryRow("d${meals.saved.size}", meals.saved.last().first.name, listOf(FakeFood.food("White Rice", "1 cup", 206, 4, 45, 0).copy(id = "f${meals.saved.size}")), saved = true)))
    private fun figure(name: String, text: String) { rule.onNode(hasSetTextAction() and hasText(name)).performTextReplacement(text) }

    /** A meal saved from the watch as [id], opened on Food after [first] to [change] it. */
    private fun onFood(id: String, first: () -> Unit = {}, change: () -> Unit) {
        now.recorded = { false }
        speak(id = id)
        assertEquals(SpokenMeals.Save.Saved, save(id))
        tap("Meal")
        assertTrue("$id is offered", has("carbs not used"))
        close()
        changeOnFood(first, change)
    }

    private fun changeOnFood(first: () -> Unit = {}, change: () -> Unit) {
        meals.days[today] = bowl()
        rule.onNode(hasContentDescription("Food") and isSelectable()).performClick()
        first()
        val name = meals.saved.last().first.name
        if (!shows(name)) rule.onNode(hasContentDescription("Lunch", substring = true) and hasClickAction()).performClick()
        tap(name)
        change()
        stand()
        rule.onNode(hasContentDescription("Home") and isSelectable()).performClick()
        stand()
    }

    @Test
    fun carbsDosedOnThePhoneCannotBeTaken() {
        useIt("Bolus")
        deliver()
        assertEquals(1, boluses())
        assertFalse(take())
    }

    @Test
    fun carbsLoggedOnThePhoneCannotBeTaken() {
        useIt("Log carbs")
        tap("Log 62 g")
        assertEquals(1, now.sent.size)
        assertFalse(take())
    }

    @Test
    fun carbsInThePhonesBolusAreNotSentOnceTheWatchDeliveredThem() {
        useIt("Bolus")
        repeat(2) { tap("Next") }
        assertTrue(take())
        tap("Deliver")
        assertTrue("the panel closed", now.sent.isEmpty() && !shows("Deliver"))
    }

    @Test
    fun carbsInThePhonesLogAreNotLoggedOnceTheWatchHasThem() {
        useIt("Log carbs")
        assertTrue(take())
        tap("Log 62 g")
        assertTrue("the panel closed", now.sent.isEmpty() && !shows("Log 62 g"))
    }

    @Test
    fun tryAgainOnThePhoneSendsNothingOnceTheWatchDeliveredThem() {
        useIt("Bolus")
        now.answer = { _, id -> Answer(id, Outcome.NOT_SENT) }
        deliver()
        assertEquals(1, boluses())
        assertTrue(take())
        tap("Try again")
        assertTrue(boluses() == 1 && !shows("Try again"))
    }

    @Test
    fun tryAgainOnThePhoneStillSendsWhileTheWatchHasNot() {
        useIt("Bolus")
        now.answer = { _, id -> Answer(id, Outcome.NOT_SENT) }
        deliver()
        tap("Try again")
        assertEquals(2, boluses())
    }

    /** The spoken meal, saved from the watch and in the Carbs of [panel]. */
    private fun useIt(panel: String) {
        now.recorded = { false }
        open()
        speak()
        save()
        tap(panel)
        tap("Meal")
        stand()
        rule.onNode(hasText("Saved ", substring = true) and hasClickAction()).performClick()
        tap("Use 62 g")
        assertEquals("62", carbs())
    }

    /** Eat again on Food ends neither the meal he typed nor the one he spoke, also when he adds to it and leaves it: then only the typed one makes way. */
    @Test
    fun eatAgainLeavesTheTypedAndTheSpokenMealThatWait() {
        meals.days[today] = FakeFood.TODAY
        open()
        rule.onNode(hasContentDescription("Food") and isSelectable()).performClick()
        rule.onNode(hasContentDescription("Lunch", substring = true) and hasClickAction()).performClick()
        fun waiting(vararg names: String) {
            tap("Meal")
            for (name in names) {
                stand()
                assertTrue(name, shows("Not finished") && shows(name))
                tap("Clear")
            }
            stand()
            assertFalse(shows("Not finished"))
            close()
        }
        fun both() {
            tap("Meal")
            add("toast")
            close()
            at(14, 40)
            now.refresh()
            speak(id = "m${++said}")
            tap("Turkey sandwich")
            tap("Eat again")
            stand()
            assertTrue(shows("Cheddar"))
        }
        both()
        close()
        waiting(BOWL, "Toast")
        both()
        add("a cookie")
        close()
        assertEquals(SpokenMeals.Save.Saved, save("m$said"))
        waiting("Turkey sandwich")
    }
    private var said = 0

    @Test
    fun withNoMealtimeInHisWordsItIsTheClocksAndStaysThat() {
        at(10, 50)
        open()
        // Meal was last opened for a low.
        tap("Log carbs")
        tap("Meal")
        close()
        speak()
        at(11, 5)
        assertEquals(SpokenMeals.Save.Saved, save())
        assertEquals(listOf(Mealtime.Breakfast), meals.mealtimes)
    }

    private fun resume() {
        stand()
        rule.onNode(hasText("Started ", substring = true) and hasClickAction()).performClick()
        rule.waitForIdle()
    }
    private fun type(words: String) = rule.onNodeWithContentDescription(BOX).performTextReplacement(words)

    private companion object {
        const val BOX = "Type what you’re eating"
        /** The one food that [FakeMeals.WORDS] are. */
        val BOWL = FakeMeals.WORDS.replaceFirstChar(Char::uppercase)
        val COOKIE = Meal("Cookie", listOf(Ingredient("Cookie", "1 large", 1.0, Macros(200, 20, 2, 10))))
    }
}
