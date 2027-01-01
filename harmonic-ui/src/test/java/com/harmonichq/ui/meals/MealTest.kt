package com.harmonichq.ui.meals

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.Outcome
import com.harmonichq.meals.FoodOf
import com.harmonichq.meals.Ingredient
import org.robolectric.Shadows.shadowOf
import androidx.compose.ui.test.performScrollTo
import com.harmonichq.meals.KnownFood
import com.harmonichq.meals.Looked
import com.harmonichq.meals.Listed
import com.harmonichq.meals.Exact
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.MealLine
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Much
import com.harmonichq.meals.Much.Counts
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Said
import com.harmonichq.meals.Swap
import com.harmonichq.ui.day.DAY_BODY
import com.harmonichq.ui.now.CarbsNeeded
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.suggested
import com.harmonichq.ui.now.NowPanels
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** Meal (#419), driven as he would use it, against a fake SparkyFitness and a fake pump. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class MealTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = FakeNow(inRange())
    private val pump = FakePump(connected())
    private val scanner = FakeScanner()
    private var claude: FakeClaude? = null
    private val today get() = Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalDate()

    private fun open(meals: MealLink?, panel: String = "Bolus") {
        rule.setContent { HarmonicApp(pump = pump, now = now, meals = meals, scanner = scanner, claude = claude) }
        tap(panel)
    }

    /** Meal opened from [panel], at [time] if given, over [meals]. */
    private fun meal(meals: FakeMeals, panel: String = "Bolus", time: LocalTime? = null) {
        if (time != null) now.state = now.state.copy(nowMs = today.atTime(time).atZone(now.state.zone).toInstant().toEpochMilli())
        open(meals, panel)
        tap("Meal")
    }

    private fun eaten(vararg others: Meal) = FakeMeals().apply {
        past = FakeMeals.eaten(today)
        foods = others.toList()
    }

    private fun stand() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
    }

    /** A tap once what he reads has stood a moment. */
    private fun tap(words: String) {
        stand()
        tapAtOnce(words)
    }

    /** Now stands behind a panel, with some of the same words. */
    private fun button(words: String) = rule.onAllNodes(hasText(words) and hasClickAction()).onLast()

    private fun tapAtOnce(words: String) = button(words).performClick()

    /** A tap on the row or the line that has [name]. */
    private fun pick(name: String) {
        stand()
        rule.onNode(hasText(name, substring = true) and hasClickAction() and !hasSetTextAction()).performClick()
    }

    private fun back() {
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Back").performClick()
    }

    private fun close() {
        rule.waitForIdle()
        // The phone's own Back closes a panel.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun shows(words: String) = rule.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()
    private fun has(words: String) = rule.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty()
    /** How many figures of the meal's table read so, such as "62 g carbs". */
    private fun figures(words: String) = rule.onAllNodesWithContentDescription(words).fetchSemanticsNodes().size
    private fun field(name: String) = rule.onNode(hasSetTextAction() and hasText(name))
    private fun carbs() = field("Carbs").fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun box() = rule.onNodeWithContentDescription(BOX)
    private fun dark(words: String) = button(words).assertIsNotEnabled()

    /** In the box, which the meal has only once he asks for it. */
    private fun type(words: String) {
        if (rule.onAllNodesWithContentDescription(BOX).fetchSemanticsNodes().isEmpty()) tap(MORE)
        box().performTextReplacement(words)
        stand()
    }

    /** What he has had before, by its name. */
    private fun had(name: String) {
        type(name)
        pick(name)
    }

    private fun rows(name: String) = rule.onAllNodesWithText(name).fetchSemanticsNodes().size

    /** His words, for SparkyFitness to estimate. */
    private fun add(words: String) {
        type(words)
        tap("Add")
    }

    /** The meal he has at hand, one estimate, as he opens it from [panel]. */
    private fun bowl(panel: String = "Bolus") = FakeMeals().also {
        meal(it, panel)
        add(FakeMeals.WORDS)
    }

    private fun enter(name: String, vararg figures: Int) {
        type(name)
        tap("Enter numbers")
        listOf("Calories", "Carbs", "Protein", "Fat").zip(figures.toList()).forEach { (f, n) -> field(f).performTextReplacement("$n") }
        tap("Done")
    }

    @Test
    fun nothingIsAddedWithoutSparkyFitness() {
        open(FakeMeals(MealAccount.NotConnected()))
        assertTrue(shows("Carbs") && !shows("Meal"))
    }

    @Test
    fun logCarbsIsUnchangedWithoutSparkyFitness() {
        open(null, "Log carbs")
        assertTrue(shows("Log") && !shows("Meal"))
    }

    // One meal from several places

    @Test
    fun aPastMealAnEstimateAndHisOwnFiguresAreSavedOnceAndFillBolus() = mix("Bolus")

    @Test
    fun aPastMealAnEstimateAndHisOwnFiguresAreSavedOnceAndFillLogCarbs() = mix("Log carbs")

    private fun mix(panel: String) {
        val meals = eaten().apply { estimates["two scrambled eggs"] = FakeMeals.EGGS }
        meal(meals, panel, LocalTime.of(8, 10))
        had("Milk Coffee")
        add("two scrambled eggs")
        enter("Protein shake", 160, 9, 30, 2)
        // 13 + 2 + 9, and the calories 151 + 180 + 160.
        assertTrue(figures("24 g carbs") == 1 && figures("491 calories") == 1)
        assertTrue(has("240 g, as yesterday") && has("2 large, estimated"))
        assertTrue("nothing before he approves", meals.saved.isEmpty())
        rule.onNodeWithText("Lunch").assertDoesNotExist()
        rule.onNode(hasText(if (panel == "Log carbs") Mealtime.BloodSugar.words else clock().name) and hasClickAction()).performClick()
        tap("Lunch")
        tap("Save, use 24 g")
        assertEquals("24", carbs())
        val (saved, at) = meals.saved.single()
        assertEquals("Milk Coffee, two scrambled eggs, protein shake", saved.name)
        assertEquals(FakeMeals.LATTE.ingredients + FakeMeals.EGGS.asOne("Two scrambled eggs"), saved.ingredients.dropLast(1))
        assertEquals(Macros(160, 9, 30, 2), saved.ingredients.last().macros)
        assertEquals("iced latte, two scrambled eggs", saved.words)
        assertEquals(now.state.nowMs, at)
        assertEquals(listOf(Mealtime.Lunch), meals.mealtimes)
        assertTrue(shows("Milk Coffee, two scrambled eggs, protein shake"))
        assertTrue("nothing went to the pump", now.sent.isEmpty())
    }

    // What the phone keeps of a meal (#453)

    private fun recorded(meals: FakeMeals) = meals.lines<MealLine.Approved>().last()
    private fun fed(meals: FakeMeals) = meals.lines<MealLine.Fed>()

    @Test
    fun theRecordSaysWhereEachFigureIsFrom() {
        val meals = eaten(FakeMeals.OAT_MILK).apply { recipes = FakeMeals.cooked(today, now.state.zone) }
        meal(meals)
        had("Milk Coffee")
        had("Oat Milk")
        tap("Done")
        had("Potato soup")
        tap("1/4")
        tap("Add")
        add(FakeMeals.WORDS)
        add(FakeMeals.BAR_CODE)
        tap("1")
        tap("Add")
        enter("Protein shake", 160, 9, 30, 2)
        assertTrue("nothing before he approves", meals.lines.isEmpty())
        tap("Save, use ${13 + 7 + 54 + 62 + 29 + 9} g")
        val foods = recorded(meals).foods
        assertEquals(listOf("past meal", "past meal", "saved food", "recipe", "estimate", "barcode", "own"), foods.map { it.from })
        assertEquals(listOf("p1", "p1", null, null, null, null, null), foods.map { it.pastMeal })
        assertEquals("Potato soup" to FakeMeals.BAR_CODE, foods[3].recipe to foods[5].barcode)
        assertEquals("an estimate he left alone stands once", List(4) { "estimate" } to null, foods[4].parts!!.map { it.from } to foods[4].estimate)
        assertEquals(meals.saved.single().first.ingredients.map { it.macros.carbs }, foods.map { it.carbs })
    }

    @Test
    fun theRecordKeepsTheEstimateHeCorrected() {
        val meals = bowl()
        pick("4 ingredients")
        tap("White rice, cooked")
        field("Carbs").performTextReplacement("30")
        tap("Done")
        tap("Done")
        tap("Save, use 47 g")
        val food = recorded(meals).foods.single()
        assertEquals("estimate" to 47, food.from to food.carbs)
        assertEquals(listOf("own" to 30, "estimate" to 0, "estimate" to 9, "estimate" to 8), food.parts!!.map { it.from to it.carbs })
        assertEquals(listOf(45, 0, 9, 8), food.estimate!!.map { it.carbs })
    }

    @Test
    fun theRecordJoinsATypedMealToItsDiaryAndTheBolusThePumpGot() {
        now.answer = { _, id -> Answer(id, Outcome.NOT_SENT) }
        val meals = bowl()
        tap("Save, use 62 g")
        val meal = recorded(meals).meal
        assertEquals(meal to "d1", meals.lines<MealLine.InDiary>().single().run { this.meal to diary })
        repeat(2) { tap("Next") }
        tap("Deliver")
        assertTrue("the pump did not get it", fed(meals).isEmpty())
        now.answer = { _, id -> Answer(id, Outcome.SENT, running = true) }
        tap("Try again")
        assertEquals(MealLine.Fed(meal, now.state.nowMs, "bolus", now.sent.last().substringAfterLast(' '), null, 62, 62, typed = false), fed(meals).single())
    }

    @Test
    fun theRecordJoinsAMealToTheNumberHeTypedOverIt() {
        val meals = bowl("Log carbs")
        tap("Save, use 62 g")
        field("Carbs").performTextReplacement("50")
        tap("Log 50 g")
        assertEquals(MealLine.Fed(recorded(meals).meal, now.state.nowMs, "carbs", now.sent.single().substringAfterLast(' '), 7, 62, 50, typed = false), fed(meals).single())
        assertEquals("the number is his own still", 50, now.diary.single()!!.grams)
    }

    @Test
    fun aMealWhoseSaveFailedIsOneMealInTheRecord() {
        val meals = bowl()
        meals.failure = MealFailure.TooSlow
        meals.keepsAnyway = true
        tap("Save, use 62 g")
        assertTrue(meals.lines<MealLine.InDiary>().isEmpty())
        meals.failure = null
        tap("Try again")
        assertEquals(listOf(recorded(meals).meal to "d1"), meals.lines<MealLine.InDiary>().map { it.meal to it.diary })
        assertEquals(1, meals.lines<MealLine.Approved>().size)
    }

    private fun clock() = Mealtime.at(Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalTime())

    @Test
    fun hisApprovalSavesTheMealAndOnlyThenFillsCarbs() {
        val meals = bowl()
        assertEquals(listOf(FakeMeals.WORDS), meals.asked)
        // The meal's figures, and those of its one food, as the ingredients behind it add up.
        for (figure in listOf("518 calories", "62 g carbs", "36 g protein", "12 g fat")) assertEquals(figure, 2, figures(figure))
        assertTrue( shows("4 ingredients, unsure") && !has("White rice"))
        assertTrue(meals.saved.isEmpty())
        meals.hold = CompletableDeferred()
        tap("Save, use 62 g")
        assertTrue(shows("Saving") && !shows("Next"))
        assertEquals(ALL_WORDS to FakeMeals.BOWL.total, meals.saved.single().first.ingredients.single().let { it.name to it.macros })
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertEquals("62", carbs())
        assertTrue(shows("Next"))
        assertTrue("nothing went to the pump", now.sent.isEmpty())
    }

    @Test
    fun logCarbsLogsOnlyOnLog() {
        bowl("Log carbs")
        tap("Save, use 62 g")
        assertEquals("62", carbs())
        assertTrue(now.sent.isEmpty())
        tap("Log 62 g")
        assertEquals(1, now.sent.count { it.startsWith("log 62 ") })
    }

    @Test
    fun hisOwnNameAndTheClocksMealtimeAreSaved() {
        val meals = eaten()
        meal(meals, time = LocalTime.of(8, 10))
        had("Milk Coffee")
        rule.onNodeWithContentDescription("Name").assertDoesNotExist()
        tapTitle("Milk Coffee")
        rule.onNodeWithContentDescription("Name").performTextReplacement("Morning coffee")
        tap("Done")
        tap("Save, use 13 g")
        assertEquals("Morning coffee", meals.saved.single().first.name)
        assertEquals(listOf(Mealtime.Breakfast), meals.mealtimes)
        assertTrue(shows("Morning coffee"))
    }

    private fun tapTitle(name: String) {
        stand()
        rule.onNode(hasText(name) and hasClickAction()).performClick()
    }

    // What Save says, and what Carbs then holds

    @Test
    fun oneMoreMealAddsToTheFirstAndReplacesWhatHeTyped() {
        val meals = bowl()
        tap("Save, use 62 g")
        meals.meal = FakeMeals.COOKIE
        tap("Meal")
        add("a cookie")
        tap("Save, add 28 g")
        assertEquals("90", carbs())
        assertTrue(has(", some broccoli, A cookie"))
        field("Carbs").performTextReplacement("70")
        assertTrue(!has("A cookie"))
        tap("Meal")
        add("a cookie")
        tap("Save, use 28 g, not 70 g")
        assertEquals("28", carbs())
        assertTrue(shows("A cookie"))
    }

    @Test
    fun theNextBolusStartsWithNoMeal() {
        bowl()
        tap("Save, use 62 g")
        close()
        tap("Bolus")
        assertEquals("", carbs())
        assertTrue(!has("white rice") && !has("White rice"))
    }

    @Test
    fun moreCarbsThanTheFieldTakesSaysSo() {
        meal(FakeMeals().apply { meal = FakeMeals.FEAST })
        add("a platter")
        assertTrue(shows("Carbs over 999 g"))
        dark("Save, use 1010 g")
    }

    @Test
    fun moreFoodsThanSparkyFitnessTakesCannotBeSaved() {
        claude = FakeClaude().apply { parts = { List(25) { Said.Food("cookie $it") } } }
        val meals = eaten(FakeMeals.BANANA).apply { meal = FakeMeals.COOKIE }
        meal(meals)
        add("a banquet")
        rule.onNode(hasText("Save, use 700 g") and hasClickAction()).assertIsEnabled()
        type("banana")
        pick("Saved food")
        tap("Done")
        dark("Save, use 727 g")
    }

    @Test
    fun theMealIsATableOfTheSameFourFigures() {
        val meals = eaten()
        meal(meals)
        had("Milk Coffee")
        for (words in listOf("Cal", "Carbs", "Protein", "Fat", "Total", "Eaten now")) assertTrue(words, shows(words))
        assertFalse("no larger total", shows("g carbs"))
        val latte = FakeMeals.LATTE
        for (row in latte.ingredients.map { it.macros } + latte.total) {
            for (words in listOf("${row.calories} calories", "${row.carbs} g carbs", "${row.protein} g protein", "${row.fat} g fat")) assertTrue(words, figures(words) > 0)
        }
    }

    // A food swiped off (#456)

    private fun swipeOff(name: String, left: Boolean = true) {
        // The meal can be named as its only food is.
        rule.onNode(hasText(name) and hasClickAction() and hasContentDescription("carbs", substring = true, ignoreCase = true)).performTouchInput { if (left) swipeLeft() else swipeRight() }
        stand()
    }

    @Test
    fun aFoodSwipedOffIsGoneAndUndoBringsItBackAsItWas() {
        val meals = eaten()
        meal(meals)
        had("Milk Coffee")
        val foods = FakeMeals.LATTE.ingredients
        val all = foods.sumOf { it.macros.carbs }
        for ((food, left) in listOf(foods.first() to true, foods.last() to false)) {
            swipeOff(food.name, left)
            assertTrue(!shows(food.name) && shows("${food.name} removed") && shows("Save, use ${all - food.macros.carbs} g"))
            tap("Undo")
            assertTrue(shows(food.name) && !has("removed") && shows("Save, use $all g"))
        }
        tap("Save, use $all g")
        assertEquals("in its place, as it was", foods, meals.saved.single().first.ingredients)
    }

    @Test
    fun undoIsOfferedForAWhileAlsoOnceTheMealIsEmpty() {
        val meals = eaten().apply { meal = FakeMeals.COOKIE }
        meal(meals)
        add("a cookie")
        val left = "Save, use ${FakeMeals.COOKIE.total.carbs} g"
        swipeOff("A cookie")
        assertTrue(!shows(left) && shows("A cookie removed"))
        tap("Undo")
        assertTrue(shows(left) && shows("“a cookie”"))
        swipeOff("A cookie")
        rule.mainClock.advanceTimeBy(NowPanels.UNDO_FOR_MS)
        rule.waitForIdle()
        assertTrue(!shows("Undo") && !has("removed"))
    }

    @Test
    fun undoIsGoneOnceHeSaves() {
        val meals = eaten()
        meal(meals)
        had("Milk Coffee")
        val (off, left) = FakeMeals.LATTE.ingredients
        swipeOff(off.name)
        assertTrue(shows("Undo"))
        meals.hold = CompletableDeferred()
        tap("Save, use ${left.macros.carbs} g")
        assertTrue(shows("Saving") && !shows("Undo") && !has("removed"))
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        rule.waitForIdle()
        assertEquals(listOf(left), meals.saved.single().first.ingredients)
    }

    @Test
    fun aBarcodeNotFoundIsSwipedOffToo() {
        val meals = eaten().apply { hold = CompletableDeferred() }
        meal(meals)
        scan(FakeMeals.NOBODYS_CODE)
        val row = "Barcode ${FakeMeals.NOBODYS_CODE}"
        assertTrue(shows(row))
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        swipeOff(row)
        assertTrue(!shows(row) && shows("$row removed"))
        tap("Undo")
        assertTrue(shows(row))
    }

    // Rows with no figures

    @Test
    fun saveIsDarkWhileARowIsEstimating() {
        val meals = eaten().apply { hold = CompletableDeferred() }
        meal(meals)
        had("Milk Coffee")
        add("a cookie")
        assertTrue(shows("Estimating a cookie…"))
        // The latte's own figures are there; what the whole adds up to is not known.
        assertEquals("the total's four alone", 4, rows("–"))
        dark("Save")
        meals.meal = FakeMeals.COOKIE
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue(!has("Estimating") && shows("Save, use 41 g"))
    }

    @Test
    fun aRowWithNoAnswerSaysWhyAndIsNeverTakenAsZero() {
        val meals = eaten().apply { failure = MealFailure.NoModel }
        meal(meals)
        had("Milk Coffee")
        add("a cookie")
        assertTrue(has("A cookie"))
        assertTrue(has("No AI provider set up in SparkyFitness") && rows("–") == 5)
        dark("Save")
        tap("A cookie")
        dark("Done")
        tap("Remove")
        meals.failure = null
        tap("Save, use 13 g")
        assertEquals("13", carbs())
        assertEquals(FakeMeals.LATTE.ingredients, meals.saved.single().first.ingredients)
    }

    @Test
    fun aRowWithNoAnswerIsTriedAgainOrFilledIn() {
        val meals = FakeMeals().apply { failure = MealFailure.CantReach }
        meal(meals)
        add("a cookie")
        tap("A cookie")
        meals.failure = null
        meals.meal = FakeMeals.COOKIE
        tap("Try again")
        assertTrue(shows("Save, use 28 g"))
        meals.failure = MealFailure.CantReach
        add("pie")
        tap("Pie")
        listOf("Calories", "Carbs", "Protein").forEach { field(it).performTextReplacement("30") }
        dark("Done")
        field("Fat").performTextReplacement("0")
        tap("Done")
        tap("Save, use 58 g")
        assertEquals("a cookie, pie", meals.saved.single().first.words)
    }

    @Test
    fun anAnswerForWordsHeTookBackChangesNothing() {
        val meals = eaten().apply { hold = CompletableDeferred() }
        meal(meals)
        had("Milk Coffee")
        add("a cookie")
        tap("Edit")
        enter("Tea", 1, 1, 1, 1)
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue(shows("Save, use 14 g") && !has("A cookie"))
    }

    @Test
    fun anAnswerForAMealThatIsGoneChangesNothing() {
        val meals = FakeMeals().apply { hold = CompletableDeferred() }
        meal(meals)
        add("a cookie")
        close()
        tap("Bolus")
        tap("Meal")
        tap("Clear")
        assertTrue(!shows("Not finished"))
        val before = meals.hold!!
        meals.hold = CompletableDeferred()
        add("a cookie")
        rule.runOnIdle { before.complete(Unit) }
        assertTrue("its own answer is still to come", shows("Estimating…") && !has("ingredients"))
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue(shows("Save, use 62 g"))
        assertEquals(2, meals.asked.size)
    }

    @Test
    fun theSameWordsAgainAreNotPaidForTwice() {
        val meals = FakeMeals().apply { meal = FakeMeals.COOKIE; hold = CompletableDeferred() }
        meal(meals)
        add("a cookie")
        add("a cookie")
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue("both have the one answer", shows("Save, use 56 g"))
        add("a cookie")
        assertTrue(shows("Save, use 84 g"))
        assertEquals(listOf("a cookie"), meals.asked)
        tap("Save, use 84 g")
        assertEquals("a cookie", meals.saved.single().first.words)
        // They are known for one meal only.
        tap("Meal")
        add("a cookie")
        assertEquals(2, meals.asked.size)
    }

    // Barcodes

    private fun scan(ends: Scan?) {
        stand()
        scanner.next = ends
        rule.onNodeWithContentDescription("Barcode").performClick()
        rule.waitForIdle()
    }

    private fun scan(digits: String) = scan(Scan.Code(digits))
    private fun typedIn(name: String) = field(name).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test
    fun aScannedProductIsCountedAndSavedWithTheRestInBolus() = scanned("Bolus")

    @Test
    fun aScannedProductIsCountedAndSavedWithTheRestInLogCarbs() = scanned("Log carbs")

    private fun scanned(panel: String) {
        val meals = eaten()
        meal(meals, panel)
        had("Milk Coffee")
        scan(FakeMeals.BAR_CODE)
        assertTrue(shows("Oat crunch bar") && shows("Scanned, 29 g carbs a bar") && shows("How many bars?"))
        tap("1")
        tap("Add")
        assertTrue(shows("1 bar, 40 g, scanned") && figures("29 g carbs") == 1 && shows("Save, use 42 g"))
        // Counted, it is a food like any other: its panel, and its amount takes the figures along.
        pick("Oat crunch bar")
        assertEquals(listOf("1", "190", "29", "3", "7"), listOf("Amount", "Calories", "Carbs", "Protein", "Fat").map(::typedIn))
        field("Amount").performTextReplacement("2")
        assertEquals("58", typedIn("Carbs"))
        tap("Done")
        assertTrue(shows("2 bars, 80 g, scanned"))
        tap("Save, use 71 g")
        assertEquals("71", carbs())
        val saved = meals.saved.single().first
        assertEquals("Milk Coffee, oat crunch bar", saved.name)
        assertEquals(2.0 to Macros(380, 58, 6, 14), saved.ingredients.last().let { it.amount to it.macros })
        assertEquals("a barcode is no description", "iced latte", saved.words)
        assertTrue("no model was asked, and nothing went to the pump", meals.asked.isEmpty() && now.sent.isEmpty())
    }

    @Test
    fun theDigitsOfABarcodeAreLookedUpAndOtherNumbersAreWords() {
        val meals = FakeMeals()
        meal(meals)
        val barcodes = listOf(FakeMeals.BITES_CODE, FakeMeals.NOBODYS_CODE, FakeMeals.BAR_CODE, FakeMeals.OATS_CODE)
        val words = listOf("1234567", "123456789", "12345678901", "123456789012345", "12345670 g", "1234 5670")
        barcodes.forEach { add(it); if (shows("How many bars?")) back() }
        words.forEach(::add)
        assertEquals(barcodes, meals.lookedUp)
        assertEquals(words, meals.asked)
    }

    @Test
    fun saveIsDarkForAProductWithSomethingNotListed() {
        val meals = eaten()
        meal(meals)
        had("Milk Coffee")
        for ((digits, why) in listOf(FakeMeals.BITES_CODE to "No carbs listed", FakeMeals.OATS_CODE to "No amount", FakeMeals.NOBODYS_CODE to "Not found")) {
            scan(digits)
            assertTrue(why, shows(why))
            assertEquals("the total's four, and that food", 5, rows("–"))
            dark("Save")
            pick(why)
            assertTrue("asking again changes nothing", !shows("Try again"))
            dark("Done")
            tap("Remove")
        }
        assertTrue(shows("Save, use 13 g"))
    }

    @Test
    fun aFigureThatIsMissingIsNamed() {
        val meals = eaten()
        meal(meals)
        listOf("calories" to 0, "protein" to 2, "fat" to 3).forEach { (figure, i) ->
            meals.products[FakeMeals.BITES_CODE] = FakeMeals.BITES.copy(figures = List(4) { if (it == i) null else 5.0 })
            scan(FakeMeals.BITES_CODE)
            assertTrue(figure, shows("No $figure listed") && shows("Granola bites needs $figure"))
            pick("No $figure listed")
            tap("Remove")
        }
    }

    @Test
    fun aFigureThatIsNotListedIsEmptyUntilHeFillsItIn() {
        val meals = FakeMeals()
        meal(meals)
        scan(FakeMeals.BITES_CODE)
        pick("Granola bites")
        assertEquals(listOf("30", "140", "", "3", "6"), listOf("Amount", "Calories", "Carbs", "Protein", "Fat").map(::typedIn))
        field("Amount").performTextReplacement("60")
        assertEquals(listOf("280", "", "6", "12"), listOf("Calories", "Carbs", "Protein", "Fat").map(::typedIn))
        dark("Done")
        // Right for 60 g, so half of it for 30.
        field("Carbs").performTextReplacement("40")
        field("Amount").performTextReplacement("30")
        assertEquals("20", typedIn("Carbs"))
        tap("Done")
        tap("Save, use 20 g")
        assertEquals(Macros(140, 20, 3, 6), meals.saved.single().first.ingredients.single().macros)
    }

    @Test
    fun aCarbFigureOf0ThatHeTypesIsHis() {
        val meals = FakeMeals()
        meal(meals)
        scan(FakeMeals.BITES_CODE)
        pick("Granola bites")
        field("Carbs").performTextReplacement("0")
        tap("Done")
        tap("Save, use 0 g")
        assertEquals(0, meals.saved.single().first.total.carbs)
    }

    @Test
    fun aProductKnownPer100gGetsItsFiguresFromTheAmount() {
        val meals = FakeMeals()
        meal(meals)
        scan(FakeMeals.OATS_CODE)
        pick("Rolled oats")
        assertEquals(List(5) { "" }, listOf("Amount", "Calories", "Carbs", "Protein", "Fat").map(::typedIn))
        // Key by key, and back to nothing, which is not 100 g again.
        for (amount in listOf("4", "")) field("Amount").performTextReplacement(amount)
        assertEquals("2", typedIn("Carbs"))
        for (amount in listOf("4", "40")) field("Amount").performTextReplacement(amount)
        assertEquals(listOf("152", "24", "5", "3"), listOf("Calories", "Carbs", "Protein", "Fat").map(::typedIn))
        field("Amount").performTextReplacement("")
        dark("Done")
        field("Amount").performTextReplacement("40")
        tap("Done")
        assertTrue(shows("40 g, scanned"))
        tap("Save, use 24 g")
        assertEquals(40.0 to Macros(152, 24, 5, 3), meals.saved.single().first.ingredients.single().let { it.amount to it.macros })
    }

    @Test
    fun aFigureTypedBeforeTheAmountStands() {
        val meals = FakeMeals()
        meal(meals)
        scan(FakeMeals.OATS_CODE)
        pick("Rolled oats")
        field("Carbs").performTextReplacement("30")
        field("Amount").performTextReplacement("4")
        field("Amount").performTextReplacement("40")
        assertEquals("152" to "30", typedIn("Calories") to typedIn("Carbs"))
    }

    @Test
    fun aFigureTypedBeforeTheAmountGoesWithTheNextOne() {
        // 80 over a marked 40, and 80 once he has been elsewhere: each is another amount.
        val ways = listOf(listOf("80"), listOf(null, "4", "", "8", "80"), listOf(null, "408", "40", "4", "80"))
        meal(eaten())
        had("Milk Coffee")
        for (way in ways) {
            scan(FakeMeals.OATS_CODE)
            pick("Rolled oats")
            field("Carbs").performTextReplacement("30")
            field("Amount").requestFocus()
            // A slip of a key on the way to 40 is none.
            for (amount in listOf("5", "", "4", "45", "4", "40")) field("Amount").performTextReplacement(amount)
            assertEquals("$way", listOf("152", "30", "5", "3"), listOf("Calories", "Carbs", "Protein", "Fat").map(::typedIn))
            for (amount in way) if (amount == null) { field("Fat").requestFocus(); field("Amount").requestFocus() } else field("Amount").performTextReplacement(amount)
            assertEquals("$way", listOf("304", "60", "10", "6"), listOf("Calories", "Carbs", "Protein", "Fat").map(::typedIn))
            tap("Done")
            assertTrue("$way", shows("80 g") && shows("Save, use 73 g"))
            pick("Rolled oats")
            tap("Remove")
        }
    }

    @Test
    fun aSecondTapOnTryAgainDoesNotOpenTheScanner() {
        val meals = FakeMeals()
        meal(meals)
        meals.failure = MealFailure.CantReach
        scan(FakeMeals.BAR_CODE)
        pick("Barcode ")
        meals.failure = null
        tap("Try again")
        // How many bars, it asks; Back is for the meal, whose scanner takes no tap at once.
        back()
        scanner.next = Scan.Code(FakeMeals.OATS_CODE)
        rule.onNodeWithContentDescription("Barcode").performClick()
        rule.waitForIdle()
        assertTrue(shows("Oat crunch bar") && !shows("Rolled oats"))
        scan(FakeMeals.OATS_CODE)
        assertTrue(shows("Rolled oats"))
    }

    @Test
    fun aBarcodeNobodyKnowsIsFilledInByHand() {
        val meals = FakeMeals()
        meal(meals)
        scan(FakeMeals.NOBODYS_CODE)
        pick("Barcode 012345678905")
        assertEquals("a barcode is no name", "", rule.onNodeWithContentDescription("Name").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        listOf("Calories", "Carbs", "Protein", "Fat").forEach { field(it).performTextReplacement("5") }
        dark("Done")
        rule.onNodeWithContentDescription("Name").performTextReplacement("Corner shop bar")
        tap("Done")
        tap("Save, use 5 g")
        assertEquals("Corner shop bar", meals.saved.single().first.name)
    }

    @Test
    fun aLookupWithNoAnswerIsTriedAgain() {
        val meals = FakeMeals().apply { failure = MealFailure.CantReach }
        meal(meals)
        scan(FakeMeals.BAR_CODE)
        pick("Can't reach SparkyFitness")
        meals.failure = null
        tap("Try again")
        tap("1")
        tap("Add")
        assertTrue(shows("Save, use 29 g"))
        assertEquals(List(2) { FakeMeals.BAR_CODE }, meals.lookedUp)
    }

    @Test
    fun aScanAnsweredAfterItsRowIsGoneAddsNothing() {
        val meals = eaten().apply { hold = CompletableDeferred() }
        meal(meals)
        had("Milk Coffee")
        scan(FakeMeals.BAR_CODE)
        assertTrue(shows("Looking up barcode…"))
        dark("Save")
        pick("Barcode ${FakeMeals.BAR_CODE}")
        tap("Remove")
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue(shows("Save, use 13 g") && !has("Oat crunch bar"))
    }

    @Test
    fun aCodeReadAfterTheMealIsGoneAddsNothing() {
        val meals = FakeMeals()
        meal(meals)
        scan(null)
        close()
        tap("Bolus")
        tap("Meal")
        rule.runOnIdle { scanner.last(Scan.Code(FakeMeals.BAR_CODE)) }
        assertTrue(meals.lookedUp.isEmpty() && !has("Oat crunch bar"))
    }

    @Test
    fun closingTheScannerChangesNothing() {
        val meals = eaten()
        meal(meals)
        type("two eggs")
        scan(Scan.Closed)
        assertEquals("two eggs", box().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        assertTrue(shows("Add") && !shows("Scanner not ready") && meals.lookedUp.isEmpty())
    }

    @Test
    fun wordsNotAddedYetStayThroughAScan() {
        val meals = FakeMeals()
        meal(meals)
        type("two eggs")
        scan(FakeMeals.BAR_CODE)
        assertTrue(shows("Oat crunch bar"))
        back()
        tap("two eggs")
        assertEquals("two eggs", box().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun aScannerThatCannotOpenSaysSoAndTheDigitsCanBeTyped() {
        val meals = FakeMeals()
        meal(meals)
        scan(Scan.NotReady)
        assertTrue(shows("Scanner not ready"))
        add(FakeMeals.BAR_CODE)
        assertTrue(shows("Oat crunch bar") && !shows("Scanner not ready"))
        back()
        scan(Scan.NotReady)
        scan(FakeMeals.BITES_CODE)
        assertTrue(shows("Granola bites") && !shows("Scanner not ready"))
        assertEquals(3, scanner.opened)
    }

    // A meal he has eaten before, from his words

    private val sandwich = Meal("Turkey Sandwich", FakeMeals.eaten(LocalDate.EPOCH)[3].meal.ingredients, words = "the usual")

    /** Claude finds [found] in "same as lunch yesterday and two eggs", which was lunch yesterday with SparkyFitness. */
    private fun said(vararg found: (PastMeal) -> Said) = FakeClaude().also { c ->
        claude = c
        c.parts = { given -> found.map { it(given.single { m -> m.meal.name == sandwich.name }) } }
    }

    private fun lunches() = FakeMeals().apply {
        past = listOf(PastMeal("p1", sandwich, today.minusDays(1), "lunch", LocalTime.of(12, 40)), PastMeal("p2", FakeMeals.LATTE, today.minusDays(1), "breakfast", LocalTime.of(8, 5)))
        estimates["two eggs"] = FakeMeals.EGGS
        // No other words are to be estimated.
        meal = FakeMeals.FEAST
    }

    private val same: (PastMeal) -> Said = { Said.Eaten("same as lunch yesterday", listOf(it)) }
    private val eggs: (PastMeal) -> Said = { Said.Food("two eggs") }

    @Test
    fun aSentenceIsAPastMealWithTheDiarysFiguresAndOneEstimate() {
        val claude = said(same, eggs)
        val meals = lunches()
        meal(meals)
        add(SAME_AND_EGGS)
        assertEquals(listOf(SAME_AND_EGGS), claude.asked)
        assertEquals(meals.past, claude.given)
        assertEquals("only the eggs", listOf("two eggs"), meals.asked)
        assertTrue(has("g, as yesterday") && has("2 large, estimated"))
        assertTrue("nothing before he approves", meals.saved.isEmpty())
        tap("Save, use 43 g")
        val saved = meals.saved.single().first
        assertEquals(sandwich.ingredients + FakeMeals.EGGS.asOne("Two eggs"), saved.ingredients)
        assertEquals("Turkey Sandwich, two eggs", saved.name)
        assertEquals("the usual, two eggs", saved.words)
        assertEquals("43", carbs())
        assertTrue("nothing went to the pump", now.sent.isEmpty())
    }

    @Test
    fun aLunchLoggedFoodByFoodIsAllOfIt() {
        claude = FakeClaude().apply { parts = { given -> listOf(Said.Other("dinner today was"), Said.Eaten("the same as lunch yesterday", given.filter { it.type == "lunch" })) } }
        val apple = PastMeal("p3", FakeMeals.COOKIE, today.minusDays(1), "lunch", LocalTime.of(12, 45))
        val meals = lunches().apply { past = listOf(apple) + past }
        meal(meals)
        add("dinner today was the same as lunch yesterday")
        assertEquals(2, rule.onAllNodes(hasText(", as yesterday", substring = true) and hasClickAction()).fetchSemanticsNodes().size)
        tap("Save, use ${sandwich.total.carbs + FakeMeals.COOKIE.total.carbs} g")
        assertEquals(FakeMeals.COOKIE.ingredients + sandwich.ingredients, meals.saved.single().first.ingredients)
        assertTrue("words that name no food are not estimated", meals.asked.isEmpty())
    }

    @Test
    fun eachFoodHeNamesIsARowAndAnEstimateAskedForTogether() {
        said({ Said.Food("a turkey sandwich with mayo", "turkey sandwich") }, { Said.Food("an apple", "apple") })
        val (meals, holds) = slow("a turkey sandwich with mayo" to SUB, "an apple" to APPLE)
        meal(meals)
        add(TWO)
        assertEquals("both before either is answered", listOf("a turkey sandwich with mayo", "an apple"), meals.asked)
        assertTrue(shows("Estimating…"))
        dark("Save")
        rule.runOnIdle { holds[1].complete(Unit) }
        assertTrue("the apple stands while the sandwich is waited for", shows("Apple") && shows("1 medium, estimated") && shows("Estimating turkey sandwich…"))
        dark("Save")
        rule.runOnIdle { holds[0].complete(Unit) }
        assertTrue(!has("Estimating") && shows("Turkey sandwich") && shows("3 ingredients, estimated") && !has("Mayonnaise"))
        order("Turkey sandwich", "Apple")
        val saved = approved(meals, 69)
        // 42 + 2 + 0 of the sandwich.
        assertEquals(listOf("Turkey sandwich" to Macros(432, 44, 32, 13), "Apple" to Macros(95, 25, 0, 0)), saved.ingredients.map { it.name to it.macros })
        assertEquals("Turkey sandwich, apple" to TWO, saved.name to saved.words)
    }

    @Test
    fun logCarbsGetsTheSumOfTheIngredients() {
        said({ Said.Food("a turkey sandwich with mayo", "turkey sandwich") }, { Said.Food("an apple", "apple") })
        val meals = lunches().apply { estimates["a turkey sandwich with mayo"] = SUB; estimates["an apple"] = APPLE }
        meal(meals, "Log carbs")
        add(TWO)
        approved(meals, SUB.total.carbs + APPLE.total.carbs)
    }

    @Test
    fun hisWordsShowOnceWhileHeWaits() {
        val claude = said({ Said.Food("a turkey sandwich with mayo", "turkey sandwich") }, { Said.Food("an apple", "apple") }).apply { hold = CompletableDeferred() }
        val meals = lunches().apply { hold = CompletableDeferred() }
        meal(meals)
        add(TWO)
        fun once() = rule.onAllNodesWithText(TWO, substring = true, ignoreCase = true).fetchSemanticsNodes().size == 1 && rows("–") == 4 && !has("Waiting for")
        assertTrue(once() && shows("Looking in your diary…"))
        rule.runOnIdle { claude.hold!!.complete(Unit) }
        assertTrue(once() && shows("Estimating…") && !has("sandwich…") && !shows("Apple"))
    }

    @Test
    fun oneFoodWithNoEstimateKeepsTheOther() {
        said({ Said.Food("a turkey sandwich with mayo", "turkey sandwich") }, { Said.Food("an apple", "apple") })
        val meals = FakeMeals().apply { estimates["a turkey sandwich with mayo"] = SUB; estimates["an apple"] = APPLE; failures["an apple"] = MealFailure.TooSlow }
        meals.past = lunches().past
        meal(meals)
        add(TWO)
        assertTrue(shows("Apple") && shows("SparkyFitness took too long") && figures("44 g carbs") == 1 && shows("Apple needs carbs"))
        dark("Save")
        meals.failures.clear()
        tap("Apple")
        tap("Try again")
        assertEquals("the apple alone, again", listOf("a turkey sandwich with mayo", "an apple", "an apple"), meals.asked)
        approved(meals, 69)
    }

    /** The sandwich alone, and its ingredients. */
    private fun ingredients(): FakeMeals {
        said({ Said.Food("a turkey sandwich with mayo", "turkey sandwich") })
        val meals = lunches().apply { meal = SUB }
        meal(meals)
        add("a turkey sandwich with mayo")
        pick("3 ingredients")
        return meals
    }

    @Test
    fun anIngredientHeChangesOrRemovesTakesTheFoodAlong() {
        val meals = ingredients()
        assertTrue(shows("44") && shows("432 calories · 32 g protein · 13 g fat") && shows("2 slices, estimated"))
        pick("Sourdough bread")
        field("Amount").performTextReplacement("50")
        tap("Done")
        assertTrue("half the bread", shows("23") && shows("21"))
        pick("Mayonnaise")
        back()
        pick("Mayonnaise")
        tap("Remove")
        assertTrue(!has("Mayonnaise") && shows("228 calories · 28 g protein · 2 g fat"))
        tap("Done")
        assertTrue(shows("2 ingredients, estimated"))
        assertEquals(listOf("Turkey sandwich" to Macros(228, 23, 28, 2)), approved(meals, 23).ingredients.map { it.name to it.macros })
    }

    @Test
    fun halfOfAFoodHasHalfOfEachIngredient() {
        val meals = ingredients()
        tap("1/2")
        // 21 + 1 + 0 of 42, 2 and 0.
        assertTrue(shows("22") && shows("21"))
        tap("Done")
        assertTrue(shows("1/2 of it, 3 ingredients, estimated"))
        pick("3 ingredients")
        tap("All")
        assertTrue("nothing is lost on the way", shows("44") && shows("432 calories · 32 g protein · 13 g fat"))
        tap("1/2")
        tap("Done")
        assertEquals(22, approved(meals, 22).ingredients.single().macros.carbs)
    }

    @Test
    fun anotherShareIsTypedAndAFigureHeCorrectedGoesWithIt() {
        val meals = ingredients()
        pick("Sourdough bread")
        field("Carbs").performTextReplacement("30")
        tap("Done")
        tap("Other")
        rule.onNodeWithContentDescription("Other").performTextReplacement("1/")
        dark("Done")
        rule.onNodeWithContentDescription("Other").performTextReplacement("1/3")
        assertTrue(shows("1/3 of it") && shows("10"))
        tap("Done")
        // 10 of the bread's 30, and 1 of the turkey's 2.
        assertTrue(shows("1/3 of it, 3 ingredients, estimated"))
        pick("3 ingredients")
        assertTrue("what he had is on show", shows("1/3"))
        tap("Done")
        approved(meals, 11)
    }

    /** "3" is on the way to "3/4", and "1/" to "1/3". */
    @Test
    fun aShareHeStartedToTypeIsNotHisUntilDone() {
        val meals = ingredients()
        tap("Other")
        rule.onNodeWithContentDescription("Other").performTextReplacement("3")
        rule.onNodeWithContentDescription("Other").performTextReplacement("3/")
        assertTrue(shows("–"))
        back()
        assertTrue(shows("44"))
        tap("Other")
        rule.onNodeWithContentDescription("Other").performTextReplacement("3")
        assertTrue(shows("132"))
        pick("Sourdough bread")
        assertEquals("the bread of one sandwich", "42", carbs())
        back()
        tap("Done")
        approved(meals, 44)
    }

    /** The box says 0.385, which is not quite what he has. */
    @Test
    fun aShareOpenedAgainStaysAsItWas() {
        said({ Said.Food("a turkey sandwich with mayo", "turkey sandwich") })
        val exact = Exact(0.0, 1300.0, 0.0, 0.0)
        val meals = lunches().apply { meal = SUB.copy(ingredients = SUB.ingredients.take(2).map { it.copy(macros = exact.shown, exact = exact) }) }
        meal(meals)
        add("a turkey sandwich with mayo")
        pick("2 ingredients")
        tap("Other")
        rule.onNodeWithContentDescription("Other").performTextReplacement("5/13")
        tap("Done")
        pick("2 ingredients")
        assertTrue(has("500"))
        tap("0.385")
        tap("Done")
        pick("2 ingredients")
        assertTrue(has("500"))
    }

    @Test
    fun allAfterAThirdIsWhatItWas() {
        said({ Said.Food("a turkey sandwich with mayo", "turkey sandwich") })
        val half = Exact(100.5, 12.5, 2.5, 1.5)
        val meals = lunches().apply { meal = SUB.copy(ingredients = SUB.ingredients.map { it.copy(macros = half.shown, exact = half) }) }
        meal(meals)
        add("a turkey sandwich with mayo")
        pick("3 ingredients")
        assertTrue(shows("39"))
        tap("Other")
        rule.onNodeWithContentDescription("Other").performTextReplacement("1/3")
        tap("Done")
        pick("3 ingredients")
        tap("All")
        pick("Sourdough bread")
        tap("Done")
        assertTrue("nothing was corrected", shows("100 g, estimated"))
        tap("Done")
        approved(meals, 39)
    }

    @Test
    fun anIngredientWithNoAmountIsSharedToo() {
        said({ Said.Food("a turkey sandwich with mayo", "turkey sandwich") })
        val meals = lunches().apply { meal = SUB.copy(ingredients = SUB.ingredients.map { it.copy(amount = 0.0, portion = "some") }) }
        meal(meals)
        add("a turkey sandwich with mayo")
        pick("3 ingredients")
        tap("1/2")
        assertTrue(!has("some"))
        tap("Done")
        approved(meals, 22)
    }

    // A saved food asks for its amount

    @Test
    fun aSavedFoodOpensOnItsAmountToTypeOver() {
        val meals = eaten(FakeMeals.OAT_MILK)
        meal(meals)
        had("Oat Milk")
        val amount = field("Amount").fetchSemanticsNode().config
        assertEquals(true, amount[SemanticsProperties.Focused])
        assertEquals(TextRange(0, 3), amount[SemanticsProperties.TextSelectionRange])
        field("Amount").performTextInput("300")
        tap("Done")
        assertTrue(shows("300 g, saved food"))
        assertEquals(21, approved(meals, 21).ingredients.single().macros.carbs)
    }

    @Test
    fun backFromASavedFoodsAmountKeepsOneServing() {
        val meals = eaten(FakeMeals.OAT_MILK)
        meal(meals)
        had("Oat Milk")
        back()
        assertTrue(shows("100 g, saved food"))
        approved(meals, 7)
    }

    // When he ate it

    /** The clock, to [hour] in the half of the day it opens on, with its minutes as they are. */
    private fun eatenAt(hour: Int) {
        pick("Eaten")
        rule.onNodeWithContentDescription("$hour o'clock").performClick()
        rule.waitForIdle()
    }

    @Test
    fun theTimeHeAteIsSavedAndItsMealtimeFollows() {
        val meals = coffee(save = false)
        assertTrue(shows("Eaten now"))
        at(11, 30)
        eatenAt(9)
        tap("OK")
        assertTrue(shows("Eaten 9:30") && shows("Breakfast"))
        tap("Save")
        assertEquals(time(9, 30), meals.saved.single().second)
        assertEquals(listOf(Mealtime.Breakfast), meals.mealtimes)
    }

    @Test
    fun aMealtimeHePickedStaysWhateverTheTime() {
        val meals = coffee(save = false)
        at(11, 30)
        rule.onNode(hasText("Lunch") and hasClickAction()).performClick()
        tap("Snack")
        eatenAt(9)
        tap("OK")
        tap("Save")
        assertEquals(listOf(Mealtime.Snack), meals.mealtimes)
    }

    @Test
    fun noTimeLaterThanNowCanBePicked() {
        coffee(save = false)
        eatenAt(9)
        dark("OK")
    }

    /** He may have dosed for it since he ate. */
    @Test
    fun carbsOfAMealEatenEarlierGoToBolusOnlyOnceNothingWasRecordedSince() = earlierFromBolus(recorded = false) { assertEquals("13", carbs()) }

    @Test
    fun carbsOfAMealEatenEarlierAreNotUsedAfterABolus() = earlierFromBolus(recorded = true) { assertTrue(shows("Saved") && !shows("Next") && !has("Use 13 g")) }

    @Test
    fun carbsOfAMealEatenEarlierAreNotUsedWhenItIsNotKnown() = earlierFromBolus(recorded = null) { assertTrue(shows("Saved") && !shows("Next") && !has("Use 13 g")) }

    @Test
    fun aMealTheDiaryHasWithoutAnIdIsNotSavedAgain() {
        val meals = bowl().apply { noIds = true }
        meals.failure = MealFailure.TooSlow
        meals.keepsAnyway = true
        tap("Save, use 62 g")
        val saves = meals.saved.size
        meals.failure = null
        tap("Try again")
        assertEquals(saves, meals.saved.size)
        assertEquals(listOf(recorded(meals).meal to null), meals.lines<MealLine.InDiary>().map { it.meal to it.diary })
    }

    /** The entry he logs has the time of Log. */
    @Test
    fun theRecordHasTheTimeHeAte() {
        now.recorded = { false }
        val meals = eaten()
        meal(meals, "Log carbs", LocalTime.of(10, 30))
        had("Milk Coffee")
        eatenAt(9)
        tap("OK")
        tap("Save, use 13 g")
        tap("Log 13 g")
        assertEquals(time(9, 30) to time(10, 30), recorded(meals).run { ate to t })
        assertEquals(recorded(meals).meal to time(10, 30), fed(meals).single().run { meal to t })
    }

    private fun earlierFromBolus(recorded: Boolean?, then: () -> Unit) {
        now.recorded = { recorded }
        meal(eaten(), time = LocalTime.of(10, 30))
        had("Milk Coffee")
        eatenAt(9)
        tap("OK")
        tap("Save, use 13 g")
        rule.waitForIdle()
        assertEquals(listOf(time(9, 30)), now.recordedAsked)
        then()
    }

    /** Its carbs are not offered, and his diary has them all the same. */
    @Test
    fun carbsOfAMealEatenLongAgoAreInHisDiaryOnce() {
        coffee(save = false)
        at(11, 30)
        eatenAt(9)
        tap("OK")
        tap("Save")
        assertTrue(shows("Saved") && !shows("g carbs"))
        tap("Done")
        assertTrue(!typedInLogCarbs(13))
    }

    @Test
    fun aFoodAddedOnceTheLastIsRemovedIsAMealOfNow() {
        val meals = coffee(save = false)
        at(11, 30)
        eatenAt(9)
        tap("OK")
        for (food in listOf("Whole milk", "Espresso")) { tap(food); tap("Remove") }
        had("Milk Coffee")
        assertTrue(shows("Eaten now"))
        tap("Save")
        assertEquals(time(11, 30), meals.saved.single().second)
    }

    // A past day, from Food

    private fun yesterdaysMeal(meals: FakeMeals = eaten()): FakeMeals {
        now.recorded = { false }
        now.state = now.state.copy(nowMs = time(12, 20))
        rule.setContent { HarmonicApp(pump = pump, now = now, meals = meals, scanner = scanner, claude = claude) }
        rule.onNode(hasContentDescription("Food") and isSelectable()).performClick()
        stand()
        rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width * 0.2f, height / 2f), Offset(width * 0.9f, height / 2f), 200) }
        tap("Meal")
        return meals
    }

    @Test
    fun aMealForYesterdayIsSavedThereAndItsCarbsAreNeverOffered() {
        val meals = yesterdaysMeal()
        assertTrue(shows("For yesterday"))
        had("Milk Coffee")
        assertTrue(shows("For yesterday") && shows("Eaten 12:20"))
        eatenAt(1)
        tap("OK")
        tap("Save")
        assertEquals(time(13, 20, days = -1), meals.saved.single().second)
        assertTrue(shows("Milk Coffee · Lunch yesterday") && !shows("Log carbs") && !shows("g carbs"))
        tap("Done")
        rule.onNode(hasContentDescription("Home") and isSelectable()).performClick()
        tap("Meal")
        assertTrue(!has("carbs not used") && !shows("For yesterday"))
        close()
        assertTrue("carbs of today are other carbs", typedInLogCarbs(13))
    }

    @Test
    fun aFoodAddedOnceYesterdaysMealIsEmptiedIsOfToday() {
        val meals = yesterdaysMeal()
        had("Milk Coffee")
        eatenAt(1)
        tap("OK")
        close()
        rule.onNode(hasContentDescription("Home") and isSelectable()).performClick()
        tap("Bolus")
        tap("Meal")
        pick("For yesterday, started 12:20")
        for (food in listOf("Whole milk", "Espresso")) { tap(food); tap("Remove") }
        assertTrue(!shows("For yesterday"))
        had("Milk Coffee")
        assertTrue(!shows("For yesterday") && shows("Eaten now"))
        tap("Save, use 13 g")
        assertEquals(time(12, 20), meals.saved.single().second)
    }

    @Test
    fun aFoodAddedOnceTodaysMealIsEmptiedOnYesterdayIsOfYesterday() {
        now.recorded = { false }
        val meals = eaten()
        now.state = now.state.copy(nowMs = time(12, 20))
        rule.setContent { HarmonicApp(pump = pump, now = now, meals = meals, scanner = scanner, claude = claude) }
        tap("Meal")
        had("Milk Coffee")
        close()
        rule.onNode(hasContentDescription("Food") and isSelectable()).performClick()
        stand()
        rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width * 0.2f, height / 2f), Offset(width * 0.9f, height / 2f), 200) }
        tap("Meal")
        pick("Started 12:20")
        assertTrue(!shows("For yesterday"))
        for (food in listOf("Whole milk", "Espresso")) { tap(food); tap("Remove") }
        had("Milk Coffee")
        assertTrue(shows("For yesterday"))
        tap("Save")
        assertEquals(time(12, 20, days = -1), meals.saved.single().second)
        assertTrue(!shows("g carbs"))
    }

    @Test
    fun aMealLeftForYesterdayStaysYesterdays() {
        val meals = yesterdaysMeal()
        had("Milk Coffee")
        close()
        rule.onNode(hasContentDescription("Home") and isSelectable()).performClick()
        tap("Bolus")
        tap("Meal")
        assertTrue(!shows("For yesterday"))
        pick("For yesterday, started 12:20")
        assertTrue(shows("For yesterday"))
        now.recorded = { false }
        meals.failure = MealFailure.CantReach
        tap("Save")
        assertTrue("nor when it is not saved", shows("Try again") && !has("Use 13 g"))
        meals.failure = null
        tap("Try again")
        assertTrue("nothing goes to Bolus", shows("Saved") && !has("Use 13 g") && !shows("Next"))
        assertEquals(time(12, 20, days = -1), meals.diary.single().second)
    }

    @Test
    fun anAnswerForAnotherFoodLeavesTheIngredientHeIsCorrecting() {
        said({ Said.Food("a turkey sandwich with mayo", "turkey sandwich") }, { Said.Food("an apple", "apple") })
        val (meals, holds) = slow("a turkey sandwich with mayo" to SUB, "an apple" to APPLE)
        meal(meals)
        add(TWO)
        rule.runOnIdle { holds[0].complete(Unit) }
        pick("3 ingredients")
        pick("Sourdough bread")
        field("Carbs").performTextReplacement("30")
        rule.runOnIdle { holds[1].complete(Unit) }
        assertEquals("what he typed stands", "30", carbs())
        tap("Done")
        tap("Done")
        // 30 + 2 + 0 of the sandwich, and the apple's 25.
        approved(meals, 57)
    }

    @Test
    fun aClaudeAnswerLeavesTheIngredientHeIsCorrecting() {
        val meals = ingredients()
        tap("Done")
        val hold = CompletableDeferred<Unit>()
        claude!!.apply { this.hold = hold; parts = { listOf(Said.Food("an apple", "apple")) } }
        meals.estimates["an apple"] = APPLE
        add("an apple")
        pick("3 ingredients")
        pick("Sourdough bread")
        field("Carbs").performTextReplacement("30")
        rule.runOnIdle { hold.complete(Unit) }
        assertEquals("what he typed stands", "30", carbs())
        tap("Done")
        tap("Done")
        approved(meals, 57)
    }

    @Test
    fun aFoodHeCorrectedInEveryIngredientIsNoEstimate() {
        ingredients()
        for ((i, name) in listOf("Sourdough bread", "Turkey breast", "Mayonnaise").withIndex()) {
            pick(name)
            field("Carbs").performTextReplacement("${10 + i}")
            tap("Done")
            if (i == 1) assertTrue("one is still an estimate", shows("1 tbsp, estimated"))
        }
        tap("Done")
        assertTrue(shows("3 ingredients") && !has("estimate"))
    }

    @Test
    fun oneNewFoodIsEstimatedByAllHeTyped() {
        said({ Said.Food("two eggs on toast") })
        val meals = lunches().apply { estimates["two eggs on toast please"] = FakeMeals.EGGS }
        meal(meals)
        add("two eggs on toast please")
        assertEquals(listOf("two eggs on toast please"), meals.asked)
    }

    @Test
    fun theLastIngredientRemovedTakesTheFoodWithIt() {
        ingredients()
        for (name in listOf("Sourdough bread", "Turkey breast")) { pick(name); tap("Remove") }
        tap("Done")
        assertTrue("its amount is not the mayonnaise's", shows("Estimated") && !has("tbsp"))
        tap("Turkey sandwich")
        pick("Mayonnaise")
        tap("Remove")
        assertTrue(!has("Save") && !has("estimate"))
    }

    @Test
    fun removeOnTheIngredientsTakesTheWholeFood() {
        ingredients()
        tap("Remove")
        assertTrue(!has("Save") && !has("Sourdough bread"))
    }

    @Test
    fun theSentenceFindsTheSavedMealAgain() {
        said({ Said.Food("a turkey sandwich with mayo", "turkey sandwich") }, { Said.Food("an apple", "apple") })
        val meals = lunches().apply { estimates["a turkey sandwich with mayo"] = SUB; estimates["an apple"] = APPLE }
        meal(meals)
        add(TWO)
        val saved = approved(meals, 69)
        meals.past = listOf(PastMeal("p9", saved, today.minusDays(1), "lunch", LocalTime.of(12, 40)))
        reopen()
        type(TWO)
        assertTrue(shows("Matches") && shows("Turkey sandwich, apple"))
    }

    @Test
    fun aNotFoundMealHeHasEstimatedHasSparkyFitnessesNameForIt() {
        said({ Said.NotFound("lunch yesterday") })
        val meals = lunches().apply { meal = FakeMeals.BOWL }
        meal(meals)
        add("lunch yesterday")
        pick("Not found")
        tap("Estimate")
        val saved = approved(meals, 62)
        assertEquals(Triple("Chicken Rice Bowl", listOf("Chicken Rice Bowl"), ""), Triple(saved.name, saved.ingredients.map { it.name }, saved.words))
    }

    /** A server that answers each of [estimates] only once its own hold is let go, in their order. */
    private fun slow(vararg estimates: Pair<String, Meal>): Pair<FakeMeals, List<CompletableDeferred<Unit>>> {
        val holds = estimates.map { CompletableDeferred<Unit>() }
        return lunches().apply { estimates.forEachIndexed { i, (words, meal) -> this.estimates[words] = meal; this.holds[words] = holds[i] } } to holds
    }

    private val SUB = Meal("Turkey sandwich", listOf(ingredient("Sourdough bread", "2 slices", Macros(220, 42, 8, 2)), ingredient("Turkey breast", "4 oz", Macros(118, 2, 24, 1)), ingredient("Mayonnaise", "1 tbsp", Macros(94, 0, 0, 10))))
    private val APPLE = Meal("Apple", listOf(ingredient("Apple", "1 medium", Macros(95, 25, 0, 0))))
    private fun ingredient(name: String, portion: String, figures: Macros) = Ingredient(name, portion, 100.0, figures)

    @Test
    fun wordsThatNameNoFoodAreNotEstimated() {
        claude = FakeClaude().apply { parts = { listOf(Said.Other("dinner today was"), Said.Food("two eggs")) } }
        val meals = lunches()
        meal(meals)
        add("dinner today was two eggs")
        assertEquals(listOf("two eggs"), meals.asked)
    }

    @Test
    fun aPastMealNotFoundIsARowOfItsOwnAndNotEstimated() {
        said({ Said.NotFound("same as lunch yesterday") }, eggs)
        val meals = lunches()
        meal(meals)
        add(SAME_AND_EGGS)
        assertEquals(listOf("two eggs"), meals.asked)
        assertTrue(shows("Same as lunch yesterday") && shows("Not found. Tap to fix"))
        dark("Save")
        tap("Same as lunch yesterday")
        assertTrue("asking again finds no more", !shows("Try again"))
        listOf("Calories", "Carbs", "Protein", "Fat").forEach { field(it).performTextReplacement("5") }
        rule.onNodeWithContentDescription("Name").performTextReplacement("Leftovers")
        tap("Done")
        tap("Save, use 7 g")
        assertEquals("words that found nothing do not go with the meal", "two eggs", meals.saved.single().first.words)
    }

    @Test
    fun aPastMealInAnotherAmountHasNoFiguresUntilHeGivesOne() {
        said({ Said.Eaten("a cup of yesterday's lunch", listOf(it), Much(1.0, Counts.Measure, "cup")) })
        val meals = lunches()
        meal(meals)
        add("a cup of yesterday's lunch")
        assertTrue(shows("No amount") && shows("–"))
        dark("Save")
        pick("Turkey sandwich")
        assertTrue(shows("100 g, as yesterday"))
        assertEquals(List(5) { "" }, listOf("Amount", "Calories", "Carbs", "Protein", "Fat").map(::typedIn))
        dark("Done")
        field("Amount").performTextReplacement("50")
        assertEquals(listOf("195", "21", "13", "7"), listOf("Calories", "Carbs", "Protein", "Fat").map(::typedIn))
        tap("Done")
        assertTrue(shows("50 g, 1/2 of yesterday’s"))
        tap("Save, use 21 g")
        assertEquals(50.0, meals.saved.single().first.ingredients.single().amount, 0.0)
        assertTrue("nothing was estimated", meals.asked.isEmpty())
    }

    @Test
    fun noAnswerFromClaudeIsOneRowAndNoEstimate() {
        for (why in listOf(MealFailure.CantReachClaude, MealFailure.ClaudeRefusedKey)) assertTrue(why.words, "Claude" in why.words)
        val claude = said(same, eggs).apply { failure = MealFailure.CantReachClaude }
        val meals = lunches()
        meal(meals)
        add(SAME_AND_EGGS)
        assertTrue(shows(SAME_AND_EGGS.replaceFirstChar(Char::uppercase)) && shows("Can't reach Claude"))
        dark("Save")
        assertTrue(meals.asked.isEmpty())
        assertEquals("not asked again unasked", 1, claude.asked.size)
        claude.failure = null
        pick("Can't reach Claude")
        tap("Try again")
        assertEquals(2, claude.asked.size)
        assertTrue(shows("Save, use 43 g"))
    }

    @Test
    fun theSameWordsTwiceAskClaudeOnce() {
        val claude = said(same).apply { hold = CompletableDeferred() }
        val meals = lunches()
        meal(meals)
        repeat(2) { add("same as lunch yesterday") }
        assertEquals(2, rule.onAllNodesWithText("Looking in your diary…").fetchSemanticsNodes().size)
        rule.runOnIdle { claude.hold!!.complete(Unit) }
        assertTrue(shows("Save, use 82 g"))
        add("same as lunch yesterday")
        assertTrue(shows("Save, use 123 g"))
        assertEquals(1, claude.asked.size)
    }

    @Test
    fun anAnswerAfterItsRowIsGoneAddsNothing() {
        val claude = said(same, eggs).apply { hold = CompletableDeferred(); mealtime = Mealtime.Snack }
        val meals = lunches()
        meal(meals, time = LocalTime.of(18, 0))
        add(SAME_AND_EGGS)
        assertTrue(shows("Looking in your diary…"))
        tap("Edit")
        enter("Tea", 1, 1, 1, 1)
        rule.runOnIdle { claude.hold!!.complete(Unit) }
        assertTrue(meals.asked.isEmpty() && shows("Dinner") && !has("Turkey sandwich"))
    }

    @Test
    fun aRowRemovedBeforeTheDiaryIsReadSendsNothing() {
        val claude = said(same)
        val meals = lunches().apply { holdLists = CompletableDeferred() }
        meal(meals)
        add("same as lunch yesterday")
        tap("Edit")
        enter("Tea", 1, 1, 1, 1)
        rule.runOnIdle { meals.holdLists!!.complete(Unit) }
        assertTrue(claude.asked.isEmpty())
    }

    @Test
    fun theSameWordsOnAnotherDayAskAgain() {
        val claude = said(same)
        val meals = lunches()
        meal(meals, time = LocalTime.of(23, 50))
        val weekday = today.minusDays(1).dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
        add("same as lunch yesterday")
        now.state = now.state.copy(nowMs = now.state.nowMs + 20 * 60_000)
        add("same as lunch yesterday")
        assertEquals(2, claude.asked.size)
        // By the day it was asked on, not the day Meal was opened.
        assertTrue(has("as yesterday") && has("as $weekday"))
    }

    @Test
    fun theSameWordsAfterMidnightWaitForTheirOwnAnswer() {
        val claude = said(same).apply { hold = CompletableDeferred() }
        val meals = lunches()
        meal(meals, time = LocalTime.of(23, 59))
        add("same as lunch yesterday")
        now.state = now.state.copy(nowMs = now.state.nowMs + 2 * 60_000)
        add("same as lunch yesterday")
        rule.runOnIdle { claude.hold!!.complete(Unit) }
        assertEquals(2, claude.asked.size)
        assertTrue(has("as yesterday") && has("as ${today.minusDays(2).dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)}"))
    }

    @Test
    fun tryAgainWithTheKeyTakenOutIsAnEstimate() {
        val claude = said(same).apply { failure = MealFailure.ClaudeRefusedKey }
        val meals = lunches()
        meal(meals)
        add("two eggs")
        claude.disconnect()
        pick("Claude refused the key")
        tap("Try again")
        assertEquals(listOf("two eggs"), meals.asked)
        assertEquals(1, claude.asked.size)
    }

    @Test
    fun aSentenceClaudeDidNotAnswerIsNoName() {
        said(same).failure = MealFailure.CantReachClaude
        val meals = lunches()
        meal(meals)
        add("same as lunch yesterday")
        pick("Can't reach Claude")
        listOf("Calories", "Carbs", "Protein", "Fat").forEach { field(it).performTextReplacement("5") }
        dark("Done")
        rule.onNodeWithContentDescription("Name").performTextReplacement("Leftovers")
        tap("Done")
        tap("Save, use 5 g")
        assertEquals("tomorrow the words would point at this meal", "Leftovers" to "", meals.saved.single().first.run { name to words })
    }

    @Test
    fun aMealtimeGoesWithTheRowsThatNamedIt() {
        said(same).mealtime = Mealtime.Dinner
        val meals = lunches()
        meal(meals, time = LocalTime.of(12, 10))
        enter("Tea", 1, 1, 1, 1)
        add("dinner today was the same as lunch yesterday")
        assertTrue(shows("Dinner"))
        pick("Turkey sandwich")
        tap("Remove")
        assertTrue(shows("Lunch") && !shows("Dinner"))
    }

    @Test
    fun withNoKeyHisWordsAreEstimated() {
        claude = FakeClaude(ClaudeAccount.NotConnected())
        val meals = lunches()
        meal(meals)
        add("two eggs")
        assertEquals(listOf("two eggs"), meals.asked)
        assertTrue(claude!!.asked.isEmpty() && has("2 large, estimated"))
    }

    @Test
    fun wordsClaudeDidNotAnswerAreEstimatedByHisTap() = estimatedAnyway(MealFailure.CantReachClaude) { claude!!.failure = it }

    @Test
    fun wordsAreEstimatedByHisTapThoughTheDiaryIsNotRead() = estimatedAnyway(MealFailure.TooSlow) { pastFailure = it }

    @Test
    fun wordsAreEstimatedByHisTapThoughHisRecipesAreNotRead() = estimatedAnyway(MealFailure.TooSlow) { recipesFailure = it }

    /** His words may point at another meal, so the food goes by SparkyFitness's name, and they are not saved with it. */
    private fun estimatedAnyway(why: MealFailure, fails: FakeMeals.(MealFailure) -> Unit) {
        said(same)
        val meals = lunches().apply { meal = FakeMeals.COOKIE; fails(why) }
        meal(meals)
        add("a cookie")
        pick("A cookie")
        assertTrue(shows(why.words) && shows("Try again") && meals.asked.isEmpty())
        tap("Estimate")
        assertEquals(listOf("a cookie"), meals.asked)
        assertTrue(shows("Chocolate chip cookie"))
        tap("Save, use 28 g")
        assertEquals("", meals.saved.single().first.words)
    }

    @Test
    fun aDiaryThatWasNotReadIsSaidAndNothingIsAsked() {
        val claude = said(same)
        val meals = lunches().apply { pastFailure = MealFailure.CantReach }
        meal(meals)
        add("same as lunch yesterday")
        assertTrue(shows("Same as lunch yesterday") && shows("Can't reach SparkyFitness"))
        assertTrue(claude.asked.isEmpty() && meals.asked.isEmpty())
        meals.pastFailure = null
        pick("Can't reach SparkyFitness")
        tap("Try again")
        assertTrue(shows("Save, use 41 g"))
    }

    @Test
    fun wordsWaitForTheDiaryToBeRead() {
        val claude = said(same)
        val meals = lunches().apply { holdLists = CompletableDeferred() }
        meal(meals)
        add("same as lunch yesterday")
        assertTrue(claude.asked.isEmpty() && shows("Looking in your diary…"))
        rule.runOnIdle { meals.holdLists!!.complete(Unit) }
        assertTrue(shows("Save, use 41 g"))
    }

    @Test
    fun theMealtimeHisWordsNameIsSaved() {
        said(same).mealtime = Mealtime.Dinner
        val meals = lunches()
        meal(meals, time = LocalTime.of(12, 10))
        add("dinner today was the same as lunch yesterday")
        tap("Save, use 41 g")
        assertEquals(listOf(Mealtime.Dinner), meals.mealtimes)
    }

    @Test
    fun theMealtimeHePickedWinsOverHisWords() {
        said(same).mealtime = Mealtime.Dinner
        val meals = lunches()
        meal(meals, time = LocalTime.of(12, 10))
        rule.onNode(hasText("Lunch") and hasClickAction()).performClick()
        tap("Snack")
        add("dinner today was the same as lunch yesterday")
        tap("Save, use 41 g")
        assertEquals(listOf(Mealtime.Snack), meals.mealtimes)
    }

    @Test
    fun theNextMealGoesByTheClockAgain() {
        said(same).mealtime = Mealtime.Snack
        val meals = lunches()
        meal(meals, time = LocalTime.of(12, 10))
        add("a snack, the same as lunch yesterday")
        pick("Turkey sandwich")
        tap("Remove")
        assertTrue(shows("Lunch") && !shows("Snack"))
    }

    // From Claude's answer to the carbs

    /** The number that Claude was sent for the recipe or the food [name], a food of the last meal in his diary. */
    private fun JSONObject.recipe(name: String) = getJSONArray("recipes").number(name)
    private fun JSONObject.food(name: String) = getJSONArray("mealtimes").getJSONObject(0).getJSONArray("meals").getJSONObject(0).getJSONArray("foods").number(name)
    private fun JSONArray.number(name: String) = (0 until length()).map(::getJSONObject).single { it.getString("name") == name }.getInt("number")

    /** He types [typed], Claude's raw answer to it is [part], and the meal is saved with [grams]. */
    private fun answered(typed: String, grams: Int, part: (JSONObject) -> String): Pair<FakeMeals, Meal> {
        val meals = kitchen { Said.Food("") }
        meals.estimates["zucchini"] = FakeMeals.ZUCCHINI
        claude!!.answers = { """{"mealtime":null,"parts":[{"words":"$typed","name":"","brand":"","item":"",${part(it)}}]}""" }
        add(typed)
        return meals to approved(meals, grams)
    }

    @Test
    fun aPastMealGoesFromClaudesAnswerToCarbs() {
        val (meals, saved) = answered("what I had for lunch yesterday", 53) { """"kind":"past_meal","numbers":[1],"amount":null,"guessed":false,"left_out":[],"swaps":[],"amounts":[]""" }
        assertEquals(FakeMeals.LUNCH.ingredients, saved.ingredients)
        assertTrue(meals.asked.isEmpty())
    }

    @Test
    fun aShareOfARecipeGoesFromClaudesAnswerToCarbs() {
        // A third of 216 g.
        val (meals, saved) = answered("a third of the potato soup", 72) { """"kind":"recipe","numbers":[${it.recipe("Potato soup")}],"amount":{"number":0.333333,"kind":"share","unit":""},"guessed":false,"left_out":[],"swaps":[],"amounts":[]""" }
        assertEquals("1/3 of the recipe", saved.ingredients.single().portion)
        assertEquals("they point at a recipe, so they are not kept as this meal's words", "", saved.words)
        assertTrue(meals.asked.isEmpty())
    }

    @Test
    fun newFoodGoesFromClaudesAnswerToCarbs() {
        val (meals, saved) = answered("zucchini", 5) { """"kind":"food","numbers":[],"amount":null,"guessed":false,"left_out":[],"swaps":[],"amounts":[]""" }
        assertEquals(listOf("zucchini"), meals.asked)
        assertEquals("Zucchini", saved.ingredients.single().name)
    }

    @Test
    fun aDropAndASwapInAShareGoFromClaudesAnswerToCarbs() {
        val (meals, saved) = answered("half of yesterday's lunch, no tomatoes, zucchini and not sweet potatoes", 18) {
            """"kind":"past_meal","numbers":[1],"amount":{"number":0.5,"kind":"share","unit":""},"guessed":false,"left_out":[${it.food("Cherry tomatoes")}],
            "swaps":[{"food":${it.food("Sweet potatoes")},"words":"zucchini","name":"zucchini","brand":"","item":"","kind":"food","numbers":[],"amount":null,"guessed":false}],"amounts":[]"""
        }
        assertEquals("only the zucchini", listOf("zucchini"), meals.asked)
        // All of the zucchini, and half of the rice's 23 g and of the turkey's 2 g.
        assertEquals(listOf("Zucchini" to 5, "Brown rice" to 12, "Turkey breast" to 1), saved.ingredients.map { it.name to it.macros.carbs })
    }

    @Test
    fun aFoodsOwnAmountGoesFromClaudesAnswerToCarbs() {
        val (_, saved) = answered("half of yesterday's lunch but a full cup of rice", 61) {
            """"kind":"past_meal","numbers":[1],"amount":{"number":0.5,"kind":"share","unit":""},"guessed":false,"left_out":[],"swaps":[],"amounts":[{"food":${it.food("Brown rice")},"amount":{"number":1,"kind":"measure","unit":"cup"}}]"""
        }
        // Half a cup was 23 g.
        assertEquals(listOf(13, 46, 1, 1), saved.ingredients.map { it.macros.carbs })
    }

    // The foods he has saved (#456)

    /** He types [BARN], and Claude finds the saved one in the amount [much] and a fry that a database lists. */
    private fun barn(much: Much? = Much(230.0, Counts.Measure, "g"), guessed: Boolean = false, panel: String = "Bolus"): FakeMeals {
        val meals = FakeMeals().apply { library = listOf(FakeMeals.DELUXE); meal = FakeMeals.FEAST }
        claude = FakeClaude().apply { parts = { listOf(Said.Saved("Burger Barn spicy deluxe", FakeMeals.DELUXE, much, guessed), Said.Food("half a medium fry", "medium fry", "Burger Barn")) }; finds["medium fry"] = FakeMeals.HALF_FRY }
        meal(meals, panel)
        add(BARN)
        return meals
    }

    @Test
    fun aSavedFoodHasItsOwnFiguresForTheAmountInBolus() = savedFood("Bolus")

    @Test
    fun aSavedFoodHasItsOwnFiguresForTheAmountInLogCarbs() = savedFood("Log carbs")

    private fun savedFood(panel: String) {
        val meals = barn(panel = panel)
        assertEquals(listOf(FakeMeals.DELUXE), claude!!.givenFoods)
        assertEquals("only the fry, by the restaurant he named once", listOf(Triple("Burger Barn half a medium fry", "medium fry", "Burger Barn")), claude!!.looks)
        assertTrue("SparkyFitness estimates nothing", meals.asked.isEmpty())
        assertTrue(shows("Spicy deluxe") && shows("230 g, saved food") && shows("Medium fry"))
        // 55 g and 22 g.
        val saved = approved(meals, 77)
        assertEquals(FakeMeals.DELUXE.scaled(230.0), saved.ingredients.first())
    }

    @Test
    fun aSavedFoodGoesFromClaudesAnswerToCarbs() {
        val meals = kitchen { Said.Food("") }
        meals.library = listOf(FakeMeals.DELUXE)
        reopen()
        claude!!.answers = { """{"mealtime":null,"parts":[{"words":"a spicy deluxe","name":"","brand":"","item":"","kind":"saved_food","numbers":[${it.getJSONArray("saved_foods").number("Spicy deluxe")}],"amount":{"number":230,"kind":"measure","unit":"g"},"guessed":false,"left_out":[],"swaps":[],"amounts":[]}]}""" }
        add("a spicy deluxe")
        assertEquals(FakeMeals.DELUXE.known, approved(meals, 55).ingredients.single().known)
        assertTrue("nothing is estimated", meals.asked.isEmpty())
    }

    private val chowder = FakeMeals.DELUXE.copy(name = "Chowder", known = KnownFood("f chowder", "v chowder"), brand = "The Chowder House")
    private val granola = FakeMeals.DELUXE.copy(name = "Granola", known = KnownFood("f granola", "v granola"), brand = null)

    /** A menu he has saved (#471). */
    @Test
    fun aRestaurantsFoodsAreLeftOutButForThoseHeHasEaten() {
        claude = FakeClaude()
        meal(FakeMeals().apply { library = listOf(granola); branded = listOf(FakeMeals.DELUXE, FakeMeals.DELUXE.copy(name = "Fry", known = KnownFood("f fry", "v fry")), chowder); eatenFoods = setOf("f chowder") })
        add("two eggs")
        assertEquals("one he ate goes, whatever his diary had of it", listOf("Granola", "Chowder"), claude!!.givenFoods.map { it.name })
        assertEquals(listOf("Burger Barn"), claude!!.givenBrands)
    }

    @Test
    fun aFoodOfARestaurantHeNamesIsFoundAmongThoseHeHasSavedOfIt() {
        val meals = FakeMeals().apply { branded = listOf(FakeMeals.DELUXE, chowder); databases["The Chowder House chowder"] = listOf(Listed(FakeMeals.FRY.food, "FatSecret")) }
        claude = FakeClaude().apply {
            parts = { listOf(Said.Food("chowder from the chowda house", "chowder", "The Chowder House")) }
            finds["chowder"] = Looked.Saved(chowder.scaled(230.0).copy(unsure = true))
        }
        meal(meals)
        add("chowder from the chowda house")
        assertEquals("his own first", listOf(Listed(chowder, null), Listed(FakeMeals.FRY.food, "FatSecret")), claude!!.listed)
        assertTrue(shows("230 g, unsure"))
        pick("230 g, unsure")
        assertTrue(shows("The Chowder House, saved food."))
        tap("Done")
        assertTrue(shows("230 g, saved food"))
        assertEquals(chowder.known, approved(meals, 55).ingredients.single().known)
        assertTrue("nothing is estimated", meals.asked.isEmpty())
    }

    /** He corrects a saved food in its panel. 230 g of it has 55 g. */
    private fun fixed(much: Much? = Much(230.0, Counts.Measure, "g"), change: () -> Unit): Meal {
        val meals = kitchen { Said.Saved("a spicy deluxe", FakeMeals.DELUXE, much) }
        add("a spicy deluxe")
        pick("230 g, saved food")
        change()
        tap("Done")
        return approved(meals, 60)
    }

    @Test
    fun aFigureHeCorrectsOfASavedFoodIsSavedAsThatFood() {
        val food = fixed { field("Carbs").performTextReplacement("60") }.ingredients.single()
        assertEquals(FakeMeals.DELUXE.known!!.copy(corrected = true) to "Burger Barn", food.known to food.brand)
        assertEquals("the figures he left are as exact as they were", 552.0, food.exact.calories, 1e-9)
    }

    /** The diary has [food] as a meal of two days ago, and the saved food has 55 g in 230 g. */
    private fun again(meals: FakeMeals, food: Ingredient): Ingredient {
        val entry = food.copy(known = food.known!!.copy(earlier = true, corrected = false))
        meals.past = listOf(PastMeal("p deluxe", Meal("Deluxe lunch", listOf(entry)), today.minusDays(2), "lunch", LocalTime.of(12, 40)))
        meals.library = listOf(FakeMeals.DELUXE)
        meals.saved.clear()
        reopen()
        had("Deluxe lunch")
        return approved(meals, food.macros.carbs).ingredients.single().also { assertEquals("it corrects nothing", entry.known, it.known) }
    }

    @Test
    fun aMealAddedAgainFromTheDiaryHasTheCorrectedCarbs() {
        val meals = kitchen { Said.Saved("a spicy deluxe", FakeMeals.DELUXE, Much(230.0, Counts.Measure, "g")) }
        add("a spicy deluxe")
        pick("230 g, saved food")
        field("Carbs").performTextReplacement("60")
        tap("Done")
        assertEquals(60, again(meals, approved(meals, 60).ingredients.single()).macros.carbs)
    }

    @Test
    fun aDiaryEntryHeCorrectedOnFoodKeepsItsOwnFigures() {
        val meals = FakeMeals()
        meal(meals)
        val entry = FakeMeals.DELUXE.scaled(230.0).let { it.copy(macros = it.macros.copy(carbs = 48), exact = it.exact.copy(carbs = 48.0)) }
        assertEquals(48, again(meals, entry).macros.carbs)
    }

    @Test
    fun anotherAmountOfASavedFoodCorrectsNothing() =
        assertEquals(FakeMeals.DELUXE.known, fixed { field("Amount").performTextReplacement("250") }.ingredients.single().known)

    @Test
    fun aSavedFoodUnderAnotherNameIsANewOne() =
        assertNull(fixed { field("Carbs").performTextReplacement("60"); rule.onNodeWithContentDescription("Name").performTextReplacement("Mild deluxe") }.ingredients.single().known)

    @Test
    fun aRestaurantHeNamesOnceIsEachFoodsAndIsSavedWithIt() {
        said({ Said.Food("Burger Barn spicy deluxe", "spicy deluxe", "Burger Barn") }, { Said.Food("half a medium fry", "medium fry", "Burger Barn") })
        val claude = claude!!.apply { finds["spicy deluxe"] = Looked.There(FakeMeals.DELUXE.scaled(230.0).copy(known = null), "FatSecret"); finds["medium fry"] = FakeMeals.HALF_FRY }
        val meals = lunches()
        meal(meals)
        add(BARN)
        assertEquals(listOf(Triple("Burger Barn spicy deluxe", "spicy deluxe", "Burger Barn"), Triple("Burger Barn half a medium fry", "medium fry", "Burger Barn")), claude.looks)
        assertEquals(listOf("Spicy deluxe" to "Burger Barn", "Medium fry" to "Burger Barn"), approved(meals, 77).ingredients.map { it.name to it.brand })
    }

    @Test
    fun theSameWordsOfARestaurantAreLookedUp() {
        said({ Said.Food("Burger Barn fries", "fries", "Burger Barn") })
        val claude = claude!!.apply { failure = MealFailure.TooSlow; finds["fries"] = FakeMeals.FRY }
        val meals = lunches().apply { estimates["Burger Barn fries"] = FakeMeals.COOKIE }
        meal(meals)
        add("Burger Barn fries")
        pick("Burger Barn fries")
        tap("Estimate")
        claude.failure = null
        add("Burger Barn fries")
        assertEquals("the first had no restaurant to go by", listOf<String?>(null) to 1, meals.brands to claude.looks.size)
    }

    @Test
    fun aGuessedAmountIsUnsureUntilHeGivesOne() {
        val meals = barn(guessed = true)
        assertTrue(shows("230 g, unsure"))
        pick("230 g, unsure")
        field("Amount").performTextReplacement("200")
        tap("Done")
        assertTrue(shows("200 g, saved food") && !has("unsure"))
        // 48 g and 22 g.
        approved(meals, 70)
    }

    @Test
    fun aGuessedAmountHeLeavesAsItIsIsHis() {
        barn(guessed = true)
        pick("230 g, unsure")
        tap("Done")
        assertTrue(shows("230 g, saved food") && !has("unsure"))
    }

    @Test
    fun aSavedFoodInAnotherMeasureHasNoAmountUntilHeGivesOne() {
        val meals = barn(Much(1.0, Counts.Measure, "sandwich"))
        assertTrue(shows("No amount"))
        dark("Save")
        pick("No amount")
        field("Amount").performTextReplacement("230")
        tap("Done")
        assertEquals(FakeMeals.DELUXE.known to "Burger Barn", approved(meals, 77).ingredients.first().run { known to brand })
    }

    @Test
    fun aSavedEstimateInAnotherMeasureStaysAnEstimateOnceHeGivesAnAmount() {
        val tacos = FakeMeals.FISH_TACOS.food.copy(portion = "3 tacos", known = KnownFood("f tacos", "v tacos", earlier = true))
        val meals = kitchen { Said.Saved("a plate of fish tacos", tacos, Much(1.0, Counts.Measure, "plate")) }
        add("a plate of fish tacos")
        pick("No amount")
        field("Amount").performTextReplacement("3")
        tap("Done")
        assertTrue(shows("3 tacos, saved estimate"))
        pick("saved estimate")
        rule.onNodeWithContentDescription("Name").performTextReplacement("Baja tacos")
        tap("Done")
        assertEquals(true to null, approved(meals, 58).ingredients.single().run { estimated to known })
    }

    // A dish looked up (#456)

    /** He names tacos of a restaurant, which are looked up. */
    private fun tacos(found: Looked? = FakeMeals.FISH_TACOS, more: List<Said> = emptyList(), before: FakeMeals.(FakeClaude) -> Unit = {}): FakeMeals {
        val meals = FakeMeals().apply { meal = FakeMeals.COOKIE }
        claude = FakeClaude().apply { parts = { listOf(Said.Food("fish tacos", "fish tacos", "Casa Luna")) + more }; found?.let { finds["fish tacos"] = it } }
        meals.before(claude!!)
        meal(meals)
        add("Casa Luna fish tacos")
        return meals
    }

    @Test
    fun aDishADatabaseListsHasItsFigures() {
        val meals = tacos(Looked.There(FakeMeals.FISH_TACOS.food.copy(portion = "1 plate", amount = 1.0, unit = "plate", estimated = false), "FatSecret")) { databases["Casa Luna fish tacos"] = listOf(Listed(FakeMeals.FRY.food, "FatSecret")) }
        assertEquals("Claude has what the databases list", listOf(Listed(FakeMeals.FRY.food, "FatSecret")), claude!!.listed)
        assertTrue(shows("1 plate, from FatSecret") && meals.asked.isEmpty())
        pick("from FatSecret")
        assertTrue(shows("Casa Luna, from FatSecret.") && !shows("Sources"))
        tap("Done")
        assertFalse(approved(meals, 58).ingredients.single().estimated)
    }

    @Test
    fun aDishWithSomethingAddedIsFoundByItsNameOnTheMenu() {
        val typed = "Casa Luna fish tacos with grilled peppers"
        val listed = listOf(Listed(FakeMeals.FISH_TACOS.food.copy(name = "Fish Tacos", portion = "1 plate", amount = 1.0, unit = "plate", estimated = false, whole = 1.0), "FatSecret"))
        val meals = FakeMeals().apply { databases["Casa Luna fish tacos"] = listed }
        claude = FakeClaude().apply {
            parts = { listOf(Said.Food(typed, "fish tacos with grilled peppers", "Casa Luna", "fish tacos")) }
            finds["fish tacos with grilled peppers"] = Looked.There(listed.single().food.copy(name = "Fish tacos with grilled peppers"), "FatSecret")
        }
        meal(meals)
        add(typed)
        assertEquals(listed to listOf(Triple(typed, "fish tacos with grilled peppers", "Casa Luna")), claude!!.listed to claude!!.looks)
        assertTrue(shows("Fish tacos with grilled peppers") && shows("1 plate, from FatSecret"))
        assertFalse(approved(meals, 58).ingredients.single().estimated)
    }

    @Test
    fun aDishFromTheWebSaysSoAndItsPanelListsTheSources() {
        val meals = tacos()
        assertTrue(shows("1 order of 3 tacos, web estimate"))
        pick("web estimate")
        assertTrue(shows("Casa Luna") && shows("Sources"))
        rule.onNode(hasText("web estimate", substring = true)).assertDoesNotExist()
        assertTrue(has("What is in the dish · casaluna.example"))
        rule.onNode(hasText("Baja fish taco", substring = true) and hasClickAction()).performScrollTo().performClick()
        assertEquals("https://tacofacts.example/baja", shadowOf(rule.activity).nextStartedActivity.dataString)
        tap("Done")
        assertEquals(FakeMeals.FISH_TACOS.food, approved(meals, 58).ingredients.single())
        assertEquals("web estimate", meals.lines.filterIsInstance<MealLine.Approved>().single().foods.single().from)
    }

    @Test
    fun aDishTakenByTheMenusNameShowsThatName() {
        val meals = tacos(FakeMeals.FISH_TACOS.copy(food = FakeMeals.FISH_TACOS.food.copy(name = "Baja Shrimp Tacos")))
        assertTrue(shows("Baja Shrimp Tacos") && !shows("Fish tacos") && shows("1 order of 3 tacos, web estimate"))
        assertEquals("Baja Shrimp Tacos", approved(meals, 58).ingredients.single().name)
    }

    /** Which dish (#471). */
    @Test
    fun ofTwoDishesThatFitHeSaysWhichAndHasItsFigures() {
        val meals = tacos(FakeMeals.WHICH_TACOS)
        assertTrue(shows("Fish tacos needs a choice") && has("2 dishes fit") && !shows("Which one?"))
        dark("Save")
        pick("2 dishes fit")
        assertTrue(shows("Which one?") && shows("“Fish tacos”, Casa Luna") && shows("Web estimates"))
        assertTrue(shows("Mahi, mango salsa. 3\u00a0tacos") && shows("480") && shows("39 g"))
        back()
        dark("Save")
        pick("2 dishes fit")
        pick("Grilled fish tacos")
        assertTrue(shows("Grilled fish tacos") && shows("3 tacos, web estimate") && !has("dishes fit"))
        pick("web estimate")
        assertTrue("its own sources", has("casaluna.example") && !has("tacofacts.example"))
        tap("Done")
        assertEquals((FakeMeals.WHICH_TACOS.dishes[1] as Looked.Web).food, approved(meals, 39).ingredients.single())
        assertEquals("nothing is looked up again", 1, claude!!.looks.size)
    }

    @Test
    fun noneOfTheDishesIsHisOwnNumbersOrAnEstimate() {
        val meals = tacos(FakeMeals.WHICH_TACOS)
        pick("2 dishes fit")
        tap("None of these")
        assertTrue(shows("Nothing found on the web. Fill in the numbers, or get a rough estimate with no sources.") && shows("Remove"))
        tap("Estimate")
        assertEquals("Fish tacos", approved(meals, 28).ingredients.single().name)
        assertEquals(1, claude!!.looks.size)
    }

    @Test
    fun twoFoodsEachWaitForAChoice() {
        val fries = Looked.Which(listOf(FakeMeals.FRY.copy(food = Ingredient("Small fry", "1 small", 1.0, Macros(230, 30, 3, 11), unit = "small", brand = "Burger Barn", whole = 1.0)), FakeMeals.FRY), bySize = true)
        val meals = tacos(FakeMeals.WHICH_TACOS, more = listOf(Said.Food("a fry", "fry", "Burger Barn"))) { it.finds["fry"] = fries }
        pick("Which size?")
        assertTrue(shows("From FatSecret") && !has("estimates"))
        pick("Small fry")
        assertTrue(shows("1 small, from FatSecret") && shows("Fish tacos needs a choice"))
        dark("Save")
        pick("2 dishes fit")
        pick("Baja fish tacos")
        approved(meals, 88)
    }

    @Test
    fun aDishChosenOfThoseHeHasSavedIsThatSavedFood() {
        val grilled = FakeMeals.DELUXE.copy(name = "Grilled deluxe", known = KnownFood("f grilled", "v grilled"))
        val meals = tacos(Looked.Which(listOf(Looked.Saved(FakeMeals.DELUXE.scaled(230.0)), Looked.Saved(grilled.scaled(150.0), "No breading")), bySize = false))
        pick("2 dishes fit")
        assertTrue(shows("Saved foods") && shows("No breading. 150\u00a0g"))
        pick("Grilled deluxe")
        assertTrue(shows("150 g, saved food"))
        assertEquals(grilled.known, approved(meals, 36).ingredients.single().known)
    }

    @Test
    fun aMealLeftWithAChoiceOpenStillHasIt() {
        val meals = tacos(FakeMeals.WHICH_TACOS)
        close()
        tap("Bolus")
        tap("Meal")
        assertTrue(shows("Not finished"))
        pick("Started")
        pick("2 dishes fit")
        pick("Baja fish tacos")
        approved(meals, 58)
        assertEquals(1, claude!!.looks.size)
    }

    @Test
    fun anotherAmountOfADishFromTheWebTakesItsFiguresAlong() {
        val meals = tacos()
        pick("web estimate")
        field("Amount").performTextReplacement("1.5")
        tap("Done")
        assertTrue(shows("1.5 tacos, web estimate"))
        assertTrue(approved(meals, 29).ingredients.single().estimated)
    }

    @Test
    fun aDishTheTwoLooksDifferOnIsUnsureUntilHeChangesIt() {
        val meals = tacos(FakeMeals.FISH_TACOS.copy(food = FakeMeals.FISH_TACOS.food.copy(unsure = true)))
        assertTrue(shows("1 order of 3 tacos, unsure"))
        pick("unsure")
        assertTrue(shows("Sources"))
        tap("Done")
        assertTrue("left as it was", shows("1 order of 3 tacos, unsure"))
        pick("unsure")
        field("Amount").performTextReplacement("1.5")
        tap("Done")
        assertTrue(shows("1.5 tacos, web estimate") && !has("unsure"))
        approved(meals, 29)
    }

    @Test
    fun aFigureHeCorrectsOfADishFromTheWebIsHisOwn() {
        val meals = tacos()
        pick("web estimate")
        field("Carbs").performTextReplacement("50")
        assertFalse(shows("Sources"))
        tap("Done")
        assertTrue(shows("1 order of 3 tacos") && !has("estimate"))
        assertFalse(approved(meals, 50).ingredients.single().estimated)
    }

    @Test
    fun theWaitNamesWhatIsLookedUpAndTheRestIsThere() {
        val hold = CompletableDeferred<Unit>()
        val meals = tacos(found = null, more = listOf(Said.Food("half a medium fry", "medium fry", "Burger Barn"), Said.Food("a cookie", "cookie"))) { it.finds["medium fry"] = FakeMeals.HALF_FRY; it.holdLook = hold }
        assertTrue(shows("Looking up fish tacos on the web…") && shows("Only the first time. Can take a few minutes."))
        assertTrue(shows("0.5 medium, from FatSecret") && meals.brands == listOf<String?>(null))
        dark("Save")
        claude!!.finds["fish tacos"] = FakeMeals.FISH_TACOS
        hold.complete(Unit)
        // 58 g, 22 g and the cookie's 28 g.
        approved(meals, 108)
    }

    @Test
    fun theSameDishIsLookedUpOnceInAMeal() {
        val meals = tacos()
        add("Casa Luna fish tacos")
        assertEquals(1, claude!!.looks.size)
        approved(meals, 116)
    }

    @Test
    fun aDishHeHasSavedIsNotLookedUpAgainAndStaysAnEstimate() {
        val saved = FakeMeals.FISH_TACOS.food.copy(portion = "3 tacos", known = KnownFood("f tacos", "v tacos", earlier = true))
        val meals = tacos()
        approved(meals, 58)
        meals.library = listOf(saved)
        meals.foods = listOf(Meal("Fish tacos", listOf(saved)))
        claude!!.parts = { listOf(Said.Saved("Casa Luna fish tacos", claude!!.givenFoods.single(), Much(3.0, Counts.Measure, "tacos"))) }
        close()
        tap("Meal")
        type("tacos")
        assertTrue(has("Saved estimate, 3 tacos"))
        add("Casa Luna fish tacos")
        assertTrue(shows("3 tacos, saved estimate"))
        assertEquals(1, claude!!.looks.size)
        pick("saved estimate")
        assertTrue(shows("Casa Luna, saved estimate."))
    }

    @Test
    fun aDishThatIsNotFoundCanBeEstimated() {
        val meals = tacos(found = null)
        assertTrue(shows("Nothing found on the web") && shows("Fish tacos needs carbs"))
        dark("Save")
        pick("Nothing found on the web")
        assertTrue(shows("Nothing found on the web. Fill in the numbers, or get a rough estimate with no sources.") && !shows("Try again"))
        tap("Estimate")
        assertEquals(listOf("Casa Luna fish tacos") to listOf("Casa Luna"), meals.asked to meals.brands)
        assertEquals("Fish tacos", approved(meals, 28).ingredients.single().name)
    }

    @Test
    fun aLookThatFailedCanBeTriedAgainOrEstimated() {
        val meals = tacos { it.lookFailure = MealFailure.NoWebSearch }
        assertTrue(shows("Web search is off in the Claude Console"))
        pick("Web search is off")
        assertTrue(shows("Estimate"))
        claude!!.lookFailure = null
        tap("Try again")
        assertEquals(2 to 1, claude!!.looks.size to claude!!.asked.size)
        approved(meals, 58)
        assertTrue(meals.asked.isEmpty())
    }

    /** It may be one he has saved. */
    @Test
    fun aDishIsNotLookedUpWhileHisSavedFoodsCannotBeRead() {
        val meals = tacos { it.lookFailure = MealFailure.NoWebSearch }
        claude!!.lookFailure = null
        meals.libraryFailure = MealFailure.CantReach
        reopen()
        pick("Started")
        pick("Web search is off")
        tap("Try again")
        assertTrue(shows("Can't reach SparkyFitness"))
        assertEquals(1, claude!!.looks.size)
        meals.libraryFailure = null
        meals.branded = listOf(chowder.copy(brand = "Casa Luna"))
        pick("Can't reach SparkyFitness")
        tap("Try again")
        assertEquals("with what he has saved", listOf("Chowder"), claude!!.listed.map { it.food.name })
        approved(meals, 58)
    }

    @Test
    fun withNoRestaurantNothingIsLookedUp() {
        said(eggs)
        meal(lunches())
        add("two eggs")
        assertTrue(claude!!.looks.isEmpty() && has("estimated"))
    }

    @Test
    fun withNoClaudeKeyADishIsEstimatedAsBefore() {
        claude = FakeClaude(ClaudeAccount.NotConnected())
        val meals = FakeMeals().apply { meal = FakeMeals.COOKIE }
        meal(meals)
        add("Casa Luna fish tacos")
        assertEquals(listOf("Casa Luna fish tacos") to 0, meals.asked to claude!!.looks.size)
    }

    @Test
    fun savedFoodsThatCouldNotBeReadStopTheCall() {
        claude = FakeClaude()
        val meals = FakeMeals().apply { libraryFailure = MealFailure.CantReach; meal = FakeMeals.COOKIE }
        meal(meals)
        add("a cookie")
        assertTrue(shows("Can't reach SparkyFitness") && claude!!.asked.isEmpty() && meals.asked.isEmpty())
        meals.libraryFailure = null
        pick("Can't reach SparkyFitness")
        tap("Try again")
        assertTrue(shows("Save, use 28 g"))
    }

    @Test
    fun aSavedFoodIsFoundByItsRestaurant() {
        meal(eaten(Meal("Spicy deluxe", listOf(FakeMeals.DELUXE))))
        type("burger barn")
        assertTrue(shows("Spicy deluxe") && shows("Saved food, 100 g"))
    }

    // What his words come to

    /** Yesterday's lunch, sweet potatoes 26 g, rice 23 g, turkey 2 g and tomatoes 2 g, and his recipes, with [said] what Claude makes of his words. */
    private fun kitchen(panel: String = "Bolus", said: FakeMeals.(PastMeal) -> Said): FakeMeals {
        val meals = FakeMeals().apply { past = FakeMeals.lunches(today); recipes = FakeMeals.cooked(today, now.state.zone); meal = FakeMeals.FEAST }
        claude = FakeClaude().apply { parts = { listOf(meals.said(it.first())) } }
        meal(meals, panel)
        return meals
    }

    private fun FakeMeals.dish(name: String) = recipes.single { it.name == name }
    private fun PastMeal.its(name: String) = FoodOf(this, meal.ingredients.indexOfFirst { it.name == name })
    private fun PastMeal.said(words: String, much: Much? = null, out: List<String> = emptyList(), swaps: Map<String, Said> = emptyMap()) =
        Said.Eaten(words, listOf(this), much, out.map { its(it) }.toSet(), swaps.map { (old, new) -> Swap(its(old), new) })

    /** Saved with [grams] in all, which are then in Carbs, and nothing sent to the pump. */
    private fun approved(meals: FakeMeals, grams: Int): Meal {
        tap("Save, use $grams g")
        assertEquals("$grams", carbs())
        assertTrue("nothing went to the pump", now.sent.isEmpty())
        return meals.saved.single().first.also { assertEquals(grams, it.total.carbs) }
    }

    /** Meal reads his diary and his recipes again. */
    private fun reopen() {
        close()
        tap("Bolus")
        tap("Meal")
    }

    private fun swapped() = kitchen { it.said(SWAP, out = listOf("Cherry tomatoes"), swaps = mapOf("Sweet potatoes" to Said.Food("zucchini"))) }.also { it.estimates["zucchini"] = FakeMeals.ZUCCHINI }

    @Test
    fun aNewFoodWithNoEstimateKeepsTheMealFromBeingSaved() {
        val meals = swapped().apply { failure = MealFailure.CantReach }
        add(SWAP)
        assertTrue(shows("Zucchini") && shows("Can't reach SparkyFitness"))
        dark("Save")
        meals.failure = null
        pick("Can't reach SparkyFitness")
        tap("Try again")
        approved(meals, 30)
    }

    @Test
    fun whatWasLeftOutGoesWithItsSentence() {
        val meals = swapped()
        add(SWAP)
        assertTrue(shows("Left out: sweet\u00a0potatoes, cherry\u00a0tomatoes"))
        claude!!.parts = { listOf(it.first().said("same lunch as yesterday")) }
        tap("Edit")
        add("same lunch as yesterday")
        assertTrue(!has("Left out"))
        // All four again: 26, 23, 2 and 2 g.
        approved(meals, 53)
    }

    @Test
    fun aWeightOfARecipeHasNoAmountUntilHePicksOne() {
        val typed = "150 g of the sweet potatoes I made"
        val meals = kitchen { Said.Cooked(typed, dish("Roasted sweet potatoes"), Much(150.0, Counts.Measure, "g")) }
        add(typed)
        assertTrue(shows("Roasted sweet potatoes") && shows("No amount") && shows("Roasted sweet potatoes needs an amount"))
        dark("Save")
        pick("No amount")
        assertTrue(shows("How much of the whole recipe?") && shows("–"))
        tap("1/4")
        tap("Done")
        assertTrue(shows("1/4 of the recipe, cooked yesterday"))
        approved(meals, 26)
        assertTrue(meals.asked.isEmpty())
    }

    @Test
    fun anotherAmountOfAPastMealSaysHowMuchOfItThatIs() {
        val meals = FakeMeals().apply { past = FakeMeals.eaten(today) }
        claude = FakeClaude()
        meal(meals)
        val sandwich = meals.past[3]
        val friday = today.minusDays(3).dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
        val long = DateTimeFormatter.ofPattern("MMM d", Locale.US).format(today.minusDays(9))
        for ((past, much, says) in listOf(
            Triple(sandwich, Much(0.666667, Counts.Share), "66.67 g, 2/3 of $friday’s"), Triple(meals.past[5], Much(0.25, Counts.Share), "25 g, 1/4 of $long’s"), Triple(sandwich, Much(0.37, Counts.Share), "37 g, 37% of $friday’s"),
            Triple(sandwich, Much(150.0, Counts.Measure, "g"), "150 g, 1 1/2 times $friday’s"), Triple(sandwich, Much(1.0, Counts.Share), "100 g, as $friday"), Triple(sandwich, Much(0.2, Counts.Measure, "g"), "0.2 g, under 1% of $friday’s"),
            Triple(sandwich.copy(day = today), Much(0.5, Counts.Share), "50 g, 1/2 of today’s"),
        )) {
            claude!!.parts = { listOf(past.said(says, much)) }
            add(says)
            assertTrue(says, shows(says))
            tap("Edit")
        }
    }

    @Test
    fun aSwapForARecipeNotFoundIsNotEstimated() {
        val typed = "same lunch as yesterday, some of my beet salad instead of rice"
        val meals = kitchen { it.said(typed, swaps = mapOf("Brown rice" to Said.NotFound("some of my beet salad"))) }
        add(typed)
        assertTrue(shows("Some of my beet salad") && shows("Not found. Tap to fix"))
        dark("Save")
        assertTrue(meals.asked.isEmpty())
        // Nor are its words the name of a food, also after an estimate he asked for that did not come.
        meals.failure = MealFailure.CantReach
        pick("Not found")
        tap("Estimate")
        assertEquals(listOf("some of my beet salad"), meals.asked)
        pick("Some of my beet salad")
        listOf("Calories", "Carbs", "Protein", "Fat").forEach { field(it).performTextReplacement("5") }
        dark("Done")
        rule.onNodeWithContentDescription("Name").performTextReplacement("Beet salad")
        tap("Done")
        meals.failure = null
        // Sweet potatoes 26 g, his 5 g, turkey 2 g and tomatoes 2 g.
        assertEquals("", approved(meals, 35).words)
    }

    @Test
    fun recipesThatCouldNotBeReadStopTheCall() {
        val typed = "1/4 of the roasted sweet potatoes"
        val meals = FakeMeals().apply { past = FakeMeals.lunches(today); recipes = FakeMeals.cooked(today, now.state.zone); recipesFailure = MealFailure.CantReach }
        claude = FakeClaude().apply { parts = { listOf(Said.Cooked(typed, meals.dish("Roasted sweet potatoes"), Much(0.25, Counts.Share))) } }
        meal(meals)
        add(typed)
        assertTrue(shows(typed) && shows("Can't reach SparkyFitness"))
        assertTrue(claude!!.asked.isEmpty() && meals.asked.isEmpty())
        dark("Save")
        meals.recipesFailure = null
        pick("Can't reach SparkyFitness")
        tap("Try again")
        assertEquals(meals.recipes, claude!!.givenRecipes.whole)
        approved(meals, 26)
    }

    @Test
    fun claudeKnowsOfARecipeThatIsNotOffered() {
        val meals = kitchen { Said.NotFound("some mystery stew") }
        meals.incomplete = listOf("Mystery stew")
        reopen()
        add("some mystery stew")
        assertEquals(listOf("Mystery stew"), claude!!.givenRecipes.incomplete)
        assertTrue(shows("Not found. Tap to fix") && meals.asked.isEmpty())
    }

    @Test
    fun theSameWordsAfterHeCookedAskAgain() {
        val typed = "1/4 of the roasted sweet potatoes"
        val meals = kitchen { Said.NotFound(typed) }
        val made = meals.recipes
        meals.recipes = emptyList()
        reopen()
        add(typed)
        assertTrue(shows("Not found. Tap to fix"))
        meals.recipes = made
        claude!!.parts = { listOf(Said.Cooked(typed, meals.dish("Roasted sweet potatoes"), Much(0.25, Counts.Share))) }
        reopen()
        pick(typed)
        tap("Edit")
        add(typed)
        assertEquals(2, claude!!.asked.size)
        assertTrue(shows("Save, use 26 g"))
    }

    // The list

    private fun order(vararg names: String) = names.map { rule.onAllNodesWithText(it).fetchSemanticsNodes().first().boundsInRoot.top }.let { assertEquals(names.toList().toString(), it.sorted(), it) }

    /** A line of Meal's lists, and nothing of Now behind them. */
    private val offered = hasClickAction() and hasAnyAncestor(hasScrollToIndexAction())

    /** What stands under [heading] on Meal as it opens, in its order. */
    private fun under(heading: String) = rule.onAllNodes(offered).fetchSemanticsNodes().filter { n -> n.boundsInRoot.top > rule.onNodeWithText(heading).fetchSemanticsNode().boundsInRoot.top }
        .sortedBy { it.boundsInRoot.top }.map { it.config[SemanticsProperties.Text].joinToString(" | ") }

    @Test
    fun itOpensWithNoMealOfAnotherMealtime() {
        meal(eaten(), time = LocalTime.of(8, 10))
        // The coffee is yesterday's, so it is not there by its own name too.
        assertEquals(listOf("Yesterday’s breakfast | Whole milk, espresso", "Oatmeal with Banana | Breakfast ${weekday(4)}"), under("Breakfast again"))
        // The page follows the mealtime at the top.
        tap("Breakfast")
        tap("Lunch")
        assertEquals(listOf("Yesterday’s lunch | White rice, cooked, grilled chicken thigh, teriyaki sauce, steamed broccoli", "Turkey Sandwich | Lunch ${weekday(3)}"), under("Lunch again"))
        tap("Lunch")
        tap("Snack")
        assertTrue("a part with nothing in it is not there", !has("again"))
    }

    private fun weekday(ago: Long) = today.minusDays(ago).dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)

    /** A dish estimated anew each time has other figures each time. */
    @Test
    fun theSameDishWithOtherFiguresIsOneMeal() {
        val meals = FakeMeals().apply {
            past = listOf(44, 40, 47).mapIndexed { i, carbs -> PastMeal("s$i", Meal(if (i == 1) "turkey sandwich" else "Turkey sandwich", listOf(Ingredient("Turkey sandwich", "", 200.0, Macros(400, carbs, 25, 12)))), today.minusDays(i + 2L), "lunch", LocalTime.of(12, 30)) }
        }
        meal(meals, time = LocalTime.of(12, 0))
        assertTrue(shows("3 of your last 3 lunches"))
        type("turkey")
        assertEquals(1, rows("Turkey sandwich") + rows("turkey sandwich"))
        pick("Turkey sandwich")
        assertTrue("the last one's", shows("Save, use 44 g"))
    }

    @Test
    fun aFoodSavedTwiceIsOneMatch() {
        meal(eaten(FakeMeals.OAT_MILK, FakeMeals.OAT_MILK, FakeMeals.OAT_MILK.copy(ingredients = FakeMeals.OAT_MILK.ingredients.map { it.copy(macros = Macros(60, 9, 1, 2)) })))
        type("oat")
        assertEquals("one with other carbs is another", 2, rows("Oat Milk"))
    }

    @Test
    fun atMostTwoRecipesAndThreeMeals() {
        val lunch = LocalTime.of(12, 30)
        fun had(id: String, meal: Meal, ago: Long) = PastMeal(id, meal, today.minusDays(ago), "lunch", lunch)
        val meals = FakeMeals().apply {
            // Bowl: 2 of the last 6 lunches. The cookie and the banana once each, the cookie last.
            past = listOf(had("a", FakeMeals.EGGS, 1), had("b", FakeMeals.COOKIE, 2), had("c", FakeMeals.BANANA, 3), had("d", FakeMeals.BOWL, 4), had("e", FakeMeals.BOWL, 5), had("f", FakeMeals.OAT_MILK, 6))
            recipes = FakeMeals.cooked(today, now.state.zone).reversed()
        }
        meal(meals, time = lunch)
        assertEquals(listOf("Yesterday’s lunch | Scrambled eggs", "Chicken Rice Bowl | 2 of your last 6 lunches", "Chocolate Chip Cookie | Lunch ${weekday(2)}"), under("Lunch again"))
        assertEquals(listOf("Roasted sweet potatoes | Yesterday", "Potato soup | ${weekday(3)}", "5 more"), under("Cooked this week").take(3))
        tap("5 more")
        assertTrue(shows("Lentil soup") && shows("${weekday(3)}, 6 servings") && shows("Pasta sauce"))
        // 8 days old: he can still type its name.
        assertTrue(!shows("Apple pie"))
        tap("Pasta sauce")
        assertTrue(shows("How much of the whole recipe?"))
        back()
        assertTrue("Back is to the list", shows("Granola"))
        back()
        type("apple")
        assertTrue(shows("Apple pie"))
    }

    /** Matches: what he eats around this hour is first, also across midnight, then the last eaten. A meal with no time is only last eaten. */
    @Test
    fun matchesStartWithWhatHeEatsAroundThisHour() {
        val meals = FakeMeals().apply {
            past = listOf(
                PastMeal("a", FakeMeals.EGGS.copy(name = "Toast and eggs"), today.minusDays(2), "lunch", LocalTime.of(12, 30)),
                PastMeal("b", FakeMeals.BANANA.copy(name = "Toast and banana"), today.minusDays(11), "snacks"),
                PastMeal("c", FakeMeals.COOKIE.copy(name = "Toast and cookie"), today.minusDays(12), "snacks", LocalTime.of(23, 30)),
            )
        }
        meal(meals, time = LocalTime.of(0, 30))
        type("toast")
        order("Toast and cookie", "Toast and eggs", "Toast and banana")
    }

    @Test
    fun twoRecipesHaveNoMore() {
        meal(FakeMeals().apply { recipes = FakeMeals.cooked(today, now.state.zone).take(2) })
        assertTrue(shows("Potato soup") && !has(" more"))
    }

    @Test
    fun allOfYesterdaysLunchIsOneTap() {
        val meals = eaten().apply { past = listOf(PastMeal("p0", FakeMeals.COOKIE, today.minusDays(1), "lunch", LocalTime.of(12, 50))) + past }
        meal(meals, time = LocalTime.of(12, 10))
        tap("Yesterday’s lunch")
        tap("Save, use 90 g")
        assertEquals(FakeMeals.COOKIE.ingredients + FakeMeals.BOWL.ingredients, meals.saved.single().first.ingredients)
    }

    @Test
    fun yesterdaysLunchIsNotOfferedWithSomeOfItMissing() {
        val meals = eaten().apply { past = past.map { it.copy(partly = it.id == "p2") } }
        meal(meals, time = LocalTime.of(12, 10))
        assertTrue(!has("Yesterday’s lunch") && shows("Turkey Sandwich"))
    }

    // No carbs where he picks

    @Test
    fun noListShowsCarbs() {
        meal(eaten(FakeMeals.OAT_MILK).apply { recipes = FakeMeals.cooked(today, now.state.zone) }, time = LocalTime.of(8, 10))
        fun none(where: String) {
            stand()
            val texts = rule.onAllNodes(offered).fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text] }.map { it.text }
            // Neither the word nor a number on its own.
            assertTrue("$where: $texts", texts.isNotEmpty() && texts.none { "carbs" in it || it.all(Char::isDigit) })
        }
        none("as it opens")
        type("oat")
        assertTrue(shows("Matches") && shows("Oat Milk"))
        none("Matches")
        back()
        tap("5 more")
        none("Cooked this week")
    }

    // Recipes and how much

    private fun recipes(panel: String = "Bolus") = FakeMeals().also {
        it.recipes = FakeMeals.cooked(today, now.state.zone)
        meal(it, panel)
    }

    @Test
    fun aQuarterOfARecipeReachesBolusOnceSaved() = quarter("Bolus")

    @Test
    fun aQuarterOfARecipeReachesLogCarbsOnceSaved() = quarter("Log carbs")

    private fun quarter(panel: String) {
        val meals = recipes(panel)
        tap("Roasted sweet potatoes")
        assertTrue(shows("Cooked yesterday") && shows("How much of the whole recipe?") && shows("–"))
        dark("Add")
        tap("1/4")
        assertTrue(shows("26") && shows("142 calories · 2 g protein · 4 g fat"))
        assertTrue(meals.saved.isEmpty())
        tap("Add")
        assertTrue(shows("1/4 of the recipe, cooked yesterday"))
        tap("Save, use 26 g")
        assertEquals("26", carbs())
        assertTrue(shows("Roasted sweet potatoes"))
        val food = meals.saved.single().first.ingredients.single()
        assertEquals(listOf("Roasted sweet potatoes", 0.25, "recipe", Macros(142, 26, 2, 4)), listOf(food.name, food.amount, food.unit, food.macros))
        assertTrue("no model was asked, and nothing went to the pump", meals.asked.isEmpty() && now.sent.isEmpty())
    }

    @Test
    fun aRecipeWithServingsAsksHowMany() {
        val meals = recipes()
        type("lentil")
        tap("Lentil soup")
        assertTrue(shows("Cooked ${weekday(3)}, makes 6 servings") && shows("How many servings?"))
        tap("1 1/2")
        tap("Add")
        assertTrue(shows("1 1/2 servings, cooked ${weekday(3)}"))
        tap("Save, use 42 g")
        assertEquals(1.5 to "serving", meals.saved.single().first.ingredients.single().let { it.amount to it.unit })
    }

    @Test
    fun anotherShareIsTypedAndShownAsRead() {
        recipes()
        tap("Lentil soup".also { type("lentil") })
        tap("Other")
        dark("Add")
        fun other(typed: String) = rule.onNodeWithContentDescription("Other").performTextReplacement(typed)
        for (typed in listOf("1 1/2", "1.5")) {
            other(typed)
            assertTrue(typed, shows("1 1/2 servings") && shows("42"))
        }
        for (not in listOf("", "1 1", "half", "7", "0")) {
            other(not)
            assertTrue(not, shows("–"))
            dark("Add")
        }
        other("1 1/2")
        tap("Add")
        assertTrue(shows("Save, use 42 g"))
        // Opened again it is as he typed it.
        pick("1 1/2 servings")
        assertTrue(shows("Done") && shows("42"))
    }

    @Test
    fun moreThanTheWholeRecipeLeavesAddDark() {
        recipes()
        tap("Potato soup")
        tap("Other")
        for ((typed, fits) in listOf("2" to false, "1 1/8" to false, "1" to true, "1/6" to true)) {
            rule.onNodeWithContentDescription("Other").performTextReplacement(typed)
            rule.waitForIdle()
            if (fits) button("Add").assertIsEnabled() else dark("Add")
        }
        tap("Add")
        assertTrue(shows("1/6 of the recipe, cooked ${weekday(3)}") && shows("Save, use 36 g"))
    }

    @Test
    fun aShareOpenedAgainIsChangedAndNotAddedTwice() {
        val meals = recipes()
        tap("Roasted sweet potatoes")
        tap("1/4")
        tap("Add")
        pick("1/4 of the recipe")
        tap("1/2")
        tap("Done")
        assertTrue(shows("1/2 of the recipe, cooked yesterday") && shows("Save, use 52 g"))
        pick("1/2 of the recipe")
        tap("Remove")
        assertTrue(!has("of the recipe") && !has("Save"))
        assertTrue(meals.saved.isEmpty())
    }

    @Test
    fun aScanAsksHowManyOfWhatItsLabelCounts() {
        val meals = FakeMeals()
        meal(meals)
        scan(FakeMeals.BREAD_CODE)
        assertTrue(shows("Scanned, 21 g carbs a slice") && shows("How many slices?") && shows("–"))
        dark("Add")
        // Two slices are one serving, not two.
        tap("2")
        assertTrue(shows("42"))
        tap("Add")
        assertTrue(shows("2 slices, scanned"))
        tap("Save, use 42 g")
        assertEquals(2.0 to Macros(220, 42, 8, 2), meals.saved.single().first.ingredients.single().let { it.amount to it.macros })
    }

    @Test
    fun aCountedScanIsCorrectedByHand() {
        val meals = FakeMeals()
        meal(meals)
        scan(FakeMeals.BREAD_CODE)
        tap("2")
        tap("Add")
        pick("2 slices")
        assertTrue(!shows("How many slices?") && shows("Remove"))
        assertEquals("2" to "42", typedIn("Amount") to typedIn("Carbs"))
        field("Carbs").performTextReplacement("50")
        tap("Done")
        // His figure is no longer the label's.
        assertTrue(shows("2 slices") && shows("Save, use 50 g"))
        pick("2 slices")
        field("Amount").performTextReplacement("1")
        assertEquals("110" to "25", typedIn("Calories") to typedIn("Carbs"))
        tap("Done")
        assertTrue(shows("1 slice"))
        tap("Save, use 25 g")
        assertEquals(1.0 to Macros(110, 25, 4, 1), meals.saved.single().first.ingredients.single().let { it.amount to it.macros })
    }

    @Test
    fun aProductWithNoCountAsksForServings() {
        val meals = FakeMeals()
        meals.products[FakeMeals.BITES_CODE] = FakeMeals.BITES.copy(figures = listOf(140.0, 20.0, 3.0, 6.0))
        meal(meals)
        scan(FakeMeals.BITES_CODE)
        assertTrue(shows("Scanned, 20 g carbs a serving of 30 g") && shows("How many servings?"))
        tap("1 1/2")
        tap("Add")
        assertTrue(shows("1 1/2 servings, 45 g, scanned") && shows("Save, use 30 g"))
        pick("45 g, scanned")
        assertEquals("45", typedIn("Amount"))
        field("Amount").performTextReplacement("60")
        tap("Done")
        assertTrue(shows("60 g, scanned") && shows("Save, use 40 g"))
    }

    @Test
    fun aScanHeDidNotAnswerHasNoFigures() {
        meal(FakeMeals())
        scan(FakeMeals.BREAD_CODE)
        back()
        assertTrue(shows("Sourdough bread") && shows("No amount") && shows("Sourdough bread needs an amount"))
        dark("Save")
        pick("No amount")
        assertTrue(shows("How many slices?"))
    }

    /** Bread, not yet looked up, in a meal with a coffee. */
    private fun lookingUp() = eaten().apply { hold = CompletableDeferred() }.also {
        meal(it)
        had("Milk Coffee")
        scan(FakeMeals.BREAD_CODE)
        assertTrue(shows("Looking up barcode…"))
    }

    private fun FakeMeals.answers() = rule.runOnIdle { hold!!.complete(Unit) }

    @Test
    fun aScanAnsweredWithItsRowOpenAsksHowMany() {
        val meals = lookingUp()
        pick("Barcode ${FakeMeals.BREAD_CODE}")
        assertTrue(shows("Remove"))
        meals.answers()
        assertTrue(shows("How many slices?") && !shows("Amount"))
        dark("Add")
        tap("1")
        tap("Add")
        assertTrue(shows("1 slice, scanned") && shows("Save, use 34 g"))
    }

    /** Answered while he is [elsewhere], the bread has no figures until he says how many. */
    private fun uncounted(elsewhere: () -> Unit, back: () -> Unit) {
        val meals = lookingUp()
        elsewhere()
        meals.answers()
        assertTrue(!shows("How many slices?"))
        back()
        assertTrue(shows("No amount") && shows("Sourdough bread needs an amount"))
        dark("Save")
        pick("No amount")
        assertTrue(shows("How many slices?"))
    }

    @Test
    fun aScanAnsweredWithTheMealsNameOpenHasNoFigures() = uncounted({ tap("Milk Coffee") }, ::back)

    @Test
    fun aScanAnsweredWithAnotherFoodOpenHasNoFigures() = uncounted({ pick("Whole milk") }, ::back)

    @Test
    fun aScanAnsweredWithMealClosedHasNoFigures() = uncounted(::close) { tap("Bolus"); tap("Meal"); pick("Started") }

    @Test
    fun aTapMeantForWhatStoodBeforeChoosesNothing() {
        meal(FakeMeals())
        scan(FakeMeals.BREAD_CODE)
        tapAtOnce("1")
        tapAtOnce("Other")
        assertTrue(shows("–") && shows("1 1/2"))
        dark("Add")
        tap("1")
        assertTrue(shows("21"))
    }

    @Test
    fun aLabelThatCountsServingsSaysNoSizeOfOne() {
        val meals = FakeMeals()
        meals.products[FakeMeals.BAR_CODE] = FakeMeals.BAR.copy(unit = "serving")
        meal(meals)
        scan(FakeMeals.BAR_CODE)
        assertTrue(shows("Scanned, 29 g carbs a serving") && shows("How many servings?"))
        tap("1/2")
        tap("Add")
        assertTrue(shows("1/2 serving, 20 g, scanned"))
    }

    @Test
    fun recipesAndTheDiaryAreReadEachWithoutTheOther() {
        val meals = eaten().apply { recipesFailure = MealFailure.CantReach; recipes = FakeMeals.cooked(today, now.state.zone) }
        meal(meals, time = LocalTime.of(8, 10))
        assertTrue(shows("Can't reach SparkyFitness") && shows("Oatmeal with Banana"))
        meals.recipesFailure = null
        meals.pastFailure = MealFailure.TooSlow
        meals.past = emptyList()
        tap("Try again")
        assertTrue(shows("SparkyFitness took too long") && shows("Potato soup") && !shows("Can't reach SparkyFitness"))
    }

    // Edit

    /** "same as lunch yesterday and two eggs", with the eggs put right, beside a shake of his own. */
    private fun sentence(): FakeMeals {
        said(same, eggs)
        val meals = lunches().apply { recipes = FakeMeals.cooked(today, now.state.zone) }
        meal(meals)
        enter("Shake", 160, 9, 30, 2)
        add(SAME_AND_EGGS)
        pick("2 large, estimated")
        field("Carbs").performTextReplacement("5")
        rule.onNodeWithContentDescription("Name").performTextReplacement("My eggs")
        tap("Done")
        assertTrue(shows("Save, use 55 g") && shows("“$SAME_AND_EGGS”"))
        return meals
    }

    /** Of the sentence nothing is left; the shake is. */
    private fun replaced(save: String) {
        assertTrue(shows(save) && shows("Shake") && !has("My eggs") && !has("Turkey sandwich") && !has(SAME_AND_EGGS))
        rule.onNodeWithContentDescription(BOX).assertDoesNotExist()
    }

    @Test
    fun editReplacesAllThatTheSentenceGave() {
        val meals = sentence()
        claude!!.parts = { listOf(Said.Food("toast")) }
        meals.estimates["toast"] = FakeMeals.COOKIE
        tap("Edit")
        assertEquals(SAME_AND_EGGS, box().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        add("toast")
        replaced("Save, use 37 g")
        assertTrue(shows("“toast”"))
    }

    @Test
    fun aSentenceEmptiedIsRemovedWithAllItGave() {
        sentence()
        tap("Edit")
        type("")
        tap("Remove")
        replaced("Save, use 9 g")
    }

    @Test
    fun aSentenceIsRemovedWhileItIsWorkedOut() {
        val meals = eaten().apply { hold = CompletableDeferred() }
        meal(meals)
        add("a cookie")
        tap("Edit")
        type("")
        tap("Remove")
        assertTrue("the box is there again", !has("Estimating") && !shows(MORE) && !has("Save"))
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue("its late answer adds nothing", !has("Save"))
    }

    @Test
    fun editLeftWithBackChangesNothing() {
        sentence()
        tap("Edit")
        type("toast")
        back()
        assertTrue(shows("Save, use 55 g") && shows("“$SAME_AND_EGGS”"))
        // And what he adds next is one more.
        enter("Tea", 1, 1, 1, 1)
        assertTrue(shows("Save, use 56 g"))
    }

    /** Two eggs in the meal, and "toast" typed and not added: a scan leaves it in the box. Then Edit. */
    private fun editOverToast() {
        val meals = FakeMeals().apply { estimates["two eggs"] = FakeMeals.EGGS; estimates["three eggs"] = FakeMeals.EGGS }
        meal(meals)
        add("two eggs")
        type("toast")
        scan(FakeMeals.BREAD_CODE)
        tap("1")
        tap("Add")
        assertTrue(shows("toast"))
        tap("Edit")
        assertEquals("two eggs", typedInBox())
    }

    private fun typedInBox() = box().fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test
    fun wordsNotAddedAreBackOnceTheEditIsAdded() {
        editOverToast()
        add("three eggs")
        assertTrue(shows("“three eggs”") && !shows("“two eggs”"))
        tap("toast")
        assertEquals("toast", typedInBox())
    }

    @Test
    fun wordsNotAddedAreBackOnceHeLeavesTheEdit() {
        editOverToast()
        type("three eggs")
        back()
        assertTrue(shows("“two eggs”"))
        tap("toast")
        assertEquals("toast", typedInBox())
    }

    @Test
    fun wordsNotAddedDoNotOutliveTheMeal() {
        editOverToast()
        close()
        tap("Bolus")
        tap("Meal")
        assertTrue(!has("toast"))
    }

    @Test
    fun aMatchTappedWhileEditingReplacesTheSentence() {
        sentence()
        tap("Edit")
        type("iced latte")
        pick("Milk Coffee")
        replaced("Save, use 22 g")
    }

    @Test
    fun aRecipeAScanOrHisOwnNumbersWhileEditingReplaceTheSentence() {
        sentence()
        tap("Edit")
        type("roasted")
        tap("Roasted sweet potatoes")
        tap("1/4")
        tap("Add")
        replaced("Save, use 35 g")
        add(SAME_AND_EGGS)
        tap("Edit")
        scan(FakeMeals.BREAD_CODE)
        tap("1")
        tap("Add")
        replaced("Save, use 56 g")
        add(SAME_AND_EGGS)
        tap("Edit")
        enter("Tea", 1, 1, 1, 1)
        replaced("Save, use 57 g")
    }

    @Test
    fun anAnswerForASentenceHeReplacedAddsNothing() {
        val meals = FakeMeals().apply { hold = CompletableDeferred() }
        meal(meals)
        add("two eggs")
        tap("Edit")
        val first = meals.hold!!
        meals.hold = null
        meals.meal = FakeMeals.COOKIE
        add("a cookie")
        rule.runOnIdle { first.complete(Unit) }
        assertTrue(shows("Save, use 28 g"))
    }

    @Test
    fun eachOfTwoSentencesHasItsOwnEdit() {
        val meals = FakeMeals().apply { estimates["two eggs"] = FakeMeals.EGGS; meal = FakeMeals.COOKIE }
        meal(meals)
        // The same words twice are two sentences.
        repeat(2) { add("a cookie") }
        add("two eggs")
        assertEquals(3, rows("Edit"))
        stand()
        rule.onAllNodes(hasText("Edit") and hasClickAction()).onFirst().performClick()
        add("two eggs")
        assertTrue("one cookie is left", rows("A cookie") == 1 && shows("Save, use 32 g"))
    }

    // Not found

    @Test
    fun aPastMealNotFoundIsEstimatedOnlyByHisTap() {
        said({ Said.NotFound("banana bread from Sunday") }, same)
        val meals = lunches()
        meals.meal = FakeMeals.COOKIE
        meal(meals)
        add("same as lunch yesterday and banana bread from Sunday")
        assertTrue(shows("Banana bread from Sunday needs carbs") && meals.asked.isEmpty())
        order("Banana bread from Sunday", "Turkey sandwich")
        pick("Not found")
        assertTrue(shows("Not found in your meals or recipes. Fill in the numbers, or have it estimated."))
        assertTrue(meals.asked.isEmpty())
        tap("Estimate")
        assertEquals(listOf("banana bread from Sunday"), meals.asked)
        tap("Save, use 69 g")
        // They point at Sunday's: tomorrow they would find this meal for it.
        assertEquals("the usual", meals.saved.single().first.words)
    }

    /** "lunch yesterday" is not found, he has it estimated, and that fails. Then its panel. */
    private fun estimateFailed(): FakeMeals {
        said({ Said.NotFound("lunch yesterday") })
        val meals = lunches()
        meal(meals)
        add("lunch yesterday")
        pick("Not found")
        meals.failure = MealFailure.CantReach
        tap("Estimate")
        meals.failure = null
        pick("Can't reach SparkyFitness")
        return meals
    }

    @Test
    fun wordsForAnotherMealAreNotSavedWithHisOwnNumbers() {
        val meals = estimateFailed()
        rule.onNodeWithContentDescription("Name").performTextReplacement("Soup")
        listOf("Calories" to 200, "Carbs" to 30, "Protein" to 5, "Fat" to 6).forEach { (f, n) -> field(f).performTextReplacement("$n") }
        tap("Done")
        tap("Save, use 30 g")
        // Tomorrow they would find this meal for another.
        assertEquals("Soup" to "", meals.saved.single().first.let { it.name to it.words })
    }

    @Test
    fun wordsForAnotherMealAreNoNameOnceTheirEstimateFailed() {
        estimateFailed()
        assertEquals("", rule.onNodeWithContentDescription("Name").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun aMealEatenBeforeIsFoundByHisWordsOrWhenHeAteItAndNothingIsEstimated() {
        val meals = eaten()
        meal(meals, "Log carbs")
        type("lunch yesterday")
        assertTrue(shows("Yesterday’s lunch") && has("White rice, cooked, grilled") && !has("Milk Coffee") && !has("Turkey Sandwich"))
        type("iced latte")
        assertTrue(has("Milk Coffee") && has("Yesterday, “iced latte”") && !has("Chicken Rice Bowl"))
        had("Milk Coffee")
        for (figure in listOf("Whole milk", "Espresso")) assertTrue(figure, has(figure))
        assertTrue(figures("151 calories") == 1 && figures("13 g carbs") == 1)
        tap("Save, use 13 g")
        assertEquals("13", carbs())
        assertEquals(FakeMeals.LATTE to now.state.nowMs, meals.saved.single())
        assertTrue(meals.asked.isEmpty() && now.sent.isEmpty())
    }

    @Test
    fun aFoodOfHisIsFoundAndItsAmountTakesItsFiguresAlong() {
        val meals = eaten(FakeMeals.OAT_MILK)
        meal(meals)
        type("oat")
        assertEquals(listOf("oat"), meals.searched)
        pick("Saved food, 100 g")
        field("Amount").performTextReplacement("250")
        tap("Done")
        assertTrue(has("250 g"))
        tap("Save, use 18 g")
        assertEquals(Macros(120, 18, 3, 5), meals.saved.single().first.total)
        assertTrue(meals.asked.isEmpty())
    }

    @Test
    fun typingMoreKeepsTheFirstFoodsAndOpensAnEmptyBox() {
        val meals = eaten().apply { recipes = FakeMeals.cooked(today, now.state.zone); estimates["two eggs"] = FakeMeals.EGGS }
        meal(meals)
        had("Milk Coffee")
        tap(MORE)
        assertTrue(shows("Add to meal") && shows("Enter numbers"))
        assertEquals("", box().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        assertTrue("nothing under it", !shows("Matches") && !has("again") && !shows("Cooked this week"))
        dark("Add")
        back()
        assertTrue(shows("Save, use 13 g"))
        add("two eggs")
        assertTrue(shows("Whole milk") && shows("Espresso") && shows("Two eggs") && shows("Save, use 15 g"))
        back()
        assertEquals("", carbs())
        // His rows wait where he left them.
        tap("Meal")
        assertTrue(shows("Save, use 15 g"))
    }

    @Test
    fun aRowThatMovedUnderHisFingerIsNotPicked() {
        val meals = eaten().apply { holdLists = CompletableDeferred() }
        meal(meals)
        type("iced latte")
        meals.holdLists!!.complete(Unit)
        rule.waitForIdle()
        tapRow("Milk Coffee")
        assertTrue("the past came late", !has("Save"))
        meals.holdLists = CompletableDeferred()
        meals.foods = listOf(FakeMeals.OAT_MILK)
        type("milk")
        meals.holdLists!!.complete(Unit)
        rule.waitForIdle()
        tapRow("Oat Milk")
        assertTrue("the foods came late", !has("Save, "))
        pick("Oat Milk")
        tap("Done")
        assertTrue(shows("Save, use 7 g"))
    }

    private fun tapRow(name: String) = rule.onNode(hasText(name, substring = true) and hasClickAction() and !hasSetTextAction()).performClick()

    @Test
    fun foodsFoundForWordsHeHasChangedAreNotOffered() {
        val meals = FakeMeals().apply { foods = listOf(FakeMeals.OAT_MILK); holdLists = CompletableDeferred() }
        meal(meals)
        type("oat")
        meals.foods = emptyList()
        type("oat m")
        meals.holdLists!!.complete(Unit)
        rule.waitForIdle()
        assertEquals(listOf("oat", "oat m"), meals.searched)
        assertTrue(!has("Oat Milk"))
    }

    @Test
    fun pastMealsThatCannotBeReadSayWhyAndCanBeAskedForAgain() {
        val meals = FakeMeals().apply { pastFailure = MealFailure.TooSlow }
        meal(meals)
        assertTrue(shows("SparkyFitness took too long"))
        meals.pastFailure = null
        meals.past = FakeMeals.eaten(today)
        tap("Try again")
        assertTrue(!shows("SparkyFitness took too long"))
        type("iced latte")
        assertTrue(has("Milk Coffee"))
        add("rice")
        assertTrue(shows("Save, use 62 g"))
    }

    // Taps

    @Test
    fun aTapAsTheAnswerAppearsSavesNothing() {
        val meals = FakeMeals().apply { hold = CompletableDeferred() }
        meal(meals)
        add(FakeMeals.WORDS)
        stand()
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        tapAtOnce("Save, use 62 g")
        assertTrue(meals.saved.isEmpty())
        // Done on its ingredients stands where Save comes.
        pick("4 ingredients")
        tap("Done")
        tapAtOnce("Save, use 62 g")
        assertTrue(meals.saved.isEmpty())
        tap("Save, use 62 g")
        assertEquals("62", carbs())
    }

    @Test
    fun aSecondTapOnRemoveTakesNothingMore() {
        bowl()
        pick("4 ingredients")
        tap("White rice, cooked")
        stand()
        val remove = rule.onNode(hasText("Remove") and hasClickAction()).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnIdle { remove(); remove() }
        assertTrue(has("Grilled chicken thigh"))
        tap("Done")
        assertTrue(shows("Save, use 17 g") && has("3 ingredients"))
    }

    @Test
    fun aSecondTapOnDoneAddsNoSecondFood() {
        val meals = FakeMeals()
        meal(meals)
        type("Shake")
        tap("Enter numbers")
        listOf("Calories", "Carbs", "Protein", "Fat").forEach { field(it).performTextReplacement("9") }
        stand()
        val done = rule.onNode(hasText("Done") and hasClickAction()).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnIdle { done(); done() }
        assertTrue(shows("Save, use 9 g"))
    }

    // One food's figures

    @Test
    fun aFigureHeCorrectsIsTheOneSavedAndUsed() {
        val meals = bowl()
        pick("4 ingredients")
        pick("Teriyaki sauce")
        field("Carbs").performTextReplacement("14")
        tap("Done")
        pick("Steamed broccoli")
        tap("Remove")
        assertTrue("his figure is no estimate", !has("unsure") && !has("2 tbsp, estimated"))
        tap("Done")
        tap("Save, use 59 g")
        assertEquals(ALL_WORDS to Macros(463, 59, 32, 11), meals.saved.single().first.ingredients.single().let { it.name to it.macros })
        assertEquals("59", carbs())
    }

    @Test
    fun aFoodHeRenamesIsSavedUnderHisName() {
        val meals = eaten()
        meal(meals)
        had("Milk Coffee")
        pick("Whole milk")
        field("Whole milk").performTextReplacement("Oat drink")
        tap("Done")
        // It is no longer the meal he had.
        assertTrue(shows("Oat drink, espresso"))
        tap("Save, use 13 g")
        assertEquals(listOf("Oat drink", "Espresso"), meals.saved.single().first.ingredients.map { it.name })
    }

    @Test
    fun aFoodWithNoAmountOrNoNameCannotBeDone() {
        bowl()
        pick("4 ingredients")
        tap("White rice, cooked")
        for (none in listOf("", "0", ".")) {
            field("Amount").performTextReplacement(none)
            dark("Done")
        }
        field("Amount").performTextReplacement("100")
        rule.onNode(hasText("Done") and hasClickAction()).assertIsEnabled()
        field("White rice, cooked").performTextReplacement(" ")
        dark("Done")
    }

    @Test
    fun aCorrectedFigureStandsWhenAmountIsOnlyTouched() {
        bowl()
        pick("4 ingredients")
        tap("White rice, cooked")
        field("Carbs").performTextReplacement("60")
        field("Amount").performTextInputSelection(TextRange(0))
        tap("Done")
        tap("Done")
        tap("Save, use 77 g")
        assertEquals("77", carbs())
    }

    @Test
    fun aCorrectedFigureGoesWithTheAmount() {
        val meals = eaten()
        meal(meals)
        had("Milk Coffee")
        pick("Whole milk")
        field("Carbs").performTextReplacement("20")
        // As he types it, a key at a time.
        for (key in listOf("", "1", "12", "120")) field("Amount").performTextReplacement(key)
        tap("Done")
        assertTrue(has("120 g"))
        tap("Save, use 11 g")
        assertEquals(Macros(78, 11, 4, 4), meals.saved.single().first.total)
    }

    @Test
    fun keysFasterThanThePanelIsDrawnKeepTheFigures() {
        val meals = eaten()
        meal(meals)
        had("Milk Coffee")
        pick("Whole milk")
        val amount = field("Amount").fetchSemanticsNode().config[SemanticsActions.SetText].action!!
        rule.runOnUiThread { for (key in listOf("1", "12", "120")) amount(AnnotatedString(key)) }
        tap("Done")
        tap("Save, use 7 g")
        assertEquals(Macros(78, 7, 4, 4), meals.saved.single().first.total)
    }

    // A save with no answer

    @Test
    fun aMealThatIsNotSavedGivesNoCarbsAndStandsStill() {
        val meals = bowl()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        assertTrue(shows("Meal not saved · Can't reach SparkyFitness") && !shows("Next"))
        // Its figures stay as they were sent, and a try again is for the same meal at the same time.
        rule.onNodeWithText("4 ingredients", substring = true).assertIsNotEnabled()
        rule.onNodeWithText(MORE).assertDoesNotExist()
        rule.onNodeWithText("Edit").assertDoesNotExist()
        meals.failure = null
        now.recorded = { false }
        tap("Try again")
        assertEquals(1, meals.saved.toSet().size)
        assertEquals(1, meals.diary.size)
        assertEquals("62", carbs())
    }

    // Its carbs, all the same (#443)

    /** The bowl, 62 g, whose save failed; the pump says no more than [recorded] of a bolus or carbs since. */
    private fun unsaved(panel: String = "Bolus", recorded: Boolean? = false): FakeMeals {
        now.recorded = { recorded }
        return bowl(panel).also {
            it.failure = MealFailure.CantReach
            tap(if (panel == "Meal") "Save" else "Save, use 62 g")
            it.failure = null
        }
    }

    /** Try again, and SparkyFitness has it, once: Done alone. */
    private fun savedLater(meals: FakeMeals) {
        assertTrue(has("Meal not saved") && !has("Use 62 g"))
        tap("Try again")
        assertTrue(shows("Saved") && !shows("g carbs"))
        tap("Done")
        assertEquals(1, meals.diary.size)
    }

    @Test
    fun aMealThatIsNotSavedGivesItsCarbsToBolusOnce() {
        val meals = unsaved()
        tap("Use 62 g")
        assertEquals("62", carbs())
        assertTrue(has("Not in your diary · "))
        assertTrue(now.sent.isEmpty())
        deliver()
        assertEquals(1, now.sent.size)
        tap("Bolus")
        tap("Meal")
        savedLater(meals)
        back()
        assertEquals("", carbs())
    }

    @Test
    fun aMealThatIsNotSavedGivesItsCarbsToLogCarbsFromNow() {
        val meals = unsaved("Meal")
        tap("Log carbs")
        assertEquals("62", carbs())
        tap("Log 62 g")
        assertTrue(now.sent.single().startsWith("log 62 "))
        assertNull("the meal is still to be saved there", now.diary.single())
        close()
        tap("Meal")
        savedLater(meals)
    }

    @Test
    fun aMealThatIsNotSavedGivesNoCarbsAfterABolusOrWhenItIsNotKnown() {
        unsaved(recorded = null)
        assertTrue(shows("Try again") && !shows("Use 62 g"))
        now.recorded = { true }
        close()
        tap("Bolus")
        tap("Meal")
        assertTrue(shows("Try again") && !shows("Use 62 g"))
    }

    @Test
    fun aBolusNotSentGivesTheCarbsOfAMealThatIsNotSavedBack() {
        unsaved()
        now.answer = { _, id -> Answer(id, Outcome.NOT_SENT) }
        tap("Use 62 g")
        deliver()
        tap("Bolus")
        tap("Meal")
        assertTrue(shows("Use 62 g"))
        tap("Try again")
        assertTrue("saved now, and still his to use", shows("Saved") && shows("62"))
        tap("Use 62 g")
        assertTrue(carbs() == "62" && !has("Not in your diary"))
    }

    @Test
    fun aMealChangedAfterItsCarbsWereUsedDoesNotOfferThemAgain() {
        val meals = unsaved()
        tap("Use 62 g")
        deliver()
        tap("Bolus")
        tap("Meal")
        back()
        pick("Started")
        meals.meal = FakeMeals.COOKIE
        add("a cookie")
        assertTrue(shows("Save") && !has("Save, "))
        tap("Save")
        assertTrue(shows("Saved") && !shows("g carbs"))
        assertEquals(1, meals.diary.size)
    }

    @Test
    fun aMealDosedWithAnotherNumberDoesNotOfferItsCarbsAgain() {
        unsaved()
        tap("Use 62 g")
        field("Carbs").performTextReplacement("70")
        deliver()
        tap("Bolus")
        tap("Meal")
        back()
        pick("Started")
        tap("Save")
        assertTrue(shows("Saved") && !shows("g carbs"))
    }

    @Test
    fun aMealWhoseCarbsWereNotUsedHasThemOnceItIsFinished() {
        val meals = unsaved()
        back()
        assertTrue(shows("Not finished") && !has("carbs not used"))
        pick("Started")
        tap("Save, use 62 g")
        assertTrue(carbs() == "62" && !has("Not in your diary"))
        assertEquals(1, meals.diary.size)
    }

    @Test
    fun aSaveWithNoAnswerIsLookedForBeforeItIsTriedAgain() {
        val meals = bowl()
        meals.failure = MealFailure.TooSlow
        meals.keepsAnyway = true
        tap("Save, use 62 g")
        meals.failure = null
        now.recorded = { false }
        tap("Try again")
        assertEquals("62", carbs())
        assertEquals("not a second time", 1, meals.saved.size)
        assertEquals(1, meals.diary.size)
    }

    @Test
    fun aTryAgainAfterABolusOrCarbsPutsNothingInCarbs() = triedAgain(recorded = true)

    @Test
    fun aTryAgainWithItNotKnownPutsNothingInCarbs() = triedAgain(recorded = null)

    /** The panel stays open between the two, so he has not left the meal. */
    private fun triedAgain(recorded: Boolean?) {
        val meals = bowl()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        meals.failure = null
        now.recorded = { recorded }
        tap("Try again")
        seen()
        assertEquals("", carbs())
        assertEquals(1, meals.diary.size)
    }

    @Test
    fun aTryAgainAfterTwoHoursPutsNothingInCarbs() {
        val meals = bowl()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        meals.failure = null
        now.recorded = { false }
        rule.runOnIdle { now.state = now.state.copy(nowMs = now.state.nowMs + 2 * 3_600_000L) }
        tap("Try again")
        // The clock's mealtime is another by now.
        assertTrue(shows("Saved") && !shows("Next"))
        tap("Done")
        back()
        assertEquals("", carbs())
    }

    @Test
    fun aSaveThatTookAMinuteIsAskedAboutToo() {
        val meals = bowl()
        now.recorded = { true }
        meals.hold = CompletableDeferred()
        tap("Save, use 62 g")
        rule.runOnIdle {
            // Now's own clock stands still while the app is away, as it does here.
            ShadowSystemClock.advanceBy(Duration.ofMinutes(1))
            meals.hold!!.complete(Unit)
        }
        seen()
        assertEquals("", carbs())
    }

    @Test
    fun carbsHeTypesWhileATryAgainIsAskedAboutStand() {
        val meals = bowl()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        meals.failure = null
        now.recorded = { false }
        val first = CompletableDeferred<Unit>()
        now.recordedHold = first
        tap("Try again")
        close()
        now.recordedHold = null
        tap("Bolus")
        field("Carbs").performTextReplacement("30")
        tap("Meal")
        rule.runOnIdle { first.complete(Unit) }
        rule.waitForIdle()
        assertTrue(shows("Saved") && !shows("Next"))
        tap("Done")
        back()
        assertEquals("30", carbs())
    }

    /** They would hide Not finished, and Add would take the place of the meal he left. */
    @Test
    fun wordsHeDidNotAddAreGoneWithAMealNotSaved() {
        val meals = eaten()
        meal(meals)
        had("Milk Coffee")
        type("toast")
        scan(FakeMeals.BAR_CODE)
        tap("1")
        tap("Add")
        meals.failure = MealFailure.CantReach
        tap("Save, use 42 g")
        meals.failure = null
        back()
        assertTrue(shows("Not finished") && !has("toast"))
        pick("Started")
        assertTrue(shows("Save, use 42 g"))
    }

    @Test
    fun aLookWithNoAnswerSavesNothingEither() {
        val meals = bowl()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        tap("Try again")
        assertTrue(shows("Meal not saved · Can't reach SparkyFitness"))
        assertEquals(1, meals.saved.size)
    }

    @Test
    fun backFromAMealNotSavedStartsAnother() {
        val meals = bowl()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        meals.failure = null
        meals.meal = FakeMeals.COOKIE
        back()
        assertTrue(!has("4 ingredients") && shows("Not finished"))
        add("a cookie")
        tap("Save, use 28 g")
        assertEquals("28", carbs())
        assertEquals(listOf(listOf(FakeMeals.COOKIE.asOne("A cookie"))), meals.diary.map { it.first.ingredients })
    }

    @Test
    fun backFromAMealNotSavedLeavesItToFinish() {
        val meals = bowl()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        meals.failure = null
        back()
        pick("Started")
        assertTrue("his to change again", has("4 ingredients") && shows("Edit"))
        tap("Save, use 62 g")
        assertEquals("62", carbs())
        assertEquals(1, meals.diary.size)
    }

    @Test
    fun backFindsAMealThatWasSavedAndGivesNoCarbs() {
        val meals = bowl()
        meals.failure = MealFailure.TooSlow
        meals.keepsAnyway = true
        tap("Save, use 62 g")
        meals.failure = null
        back()
        seen()
        assertEquals("", carbs())
        assertEquals(1, meals.diary.size)
    }

    /** Saved in SparkyFitness, with Done alone, and back to the panel it came from. */
    private fun seen() {
        rule.waitForIdle()
        assertTrue(shows("Saved") && (has(" · " + clock().name) || has(" · Blood sugar")) && !has("Save, ") && !shows("Next"))
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
        tap("Done")
        assertTrue("another can be started", !shows("Saved"))
        back()
    }

    @Test
    fun backWithNoAnswerLeavesAndTheMealIsStillSeenThrough() {
        val meals = bowl()
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        back()
        assertEquals("", carbs())
        tap("Meal")
        assertTrue(has("Meal not saved"))
    }

    /** Back from a meal that was not saved, while the diary is slow to say whether it has it. */
    private fun looking() = bowl().also {
        it.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        it.failure = null
        it.hold = CompletableDeferred()
        back()
        assertTrue(shows("Looking in your diary"))
    }

    @Test
    fun leavingWhileTheDiaryIsSlowDropsItsLateAnswer() {
        val meals = looking()
        back()
        assertEquals("", carbs())
        tap("Meal")
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue("he is looking at it again", has("Meal not saved") && has("4 ingredients"))
    }

    @Test
    fun closingWhileTheDiaryIsSlowDoesNotLoseTheMeal() {
        val meals = looking()
        close()
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        tap("Bolus")
        tap("Meal")
        assertTrue(has("Meal not saved"))
    }

    @Test
    fun aSecondTapInTheListAddsNothingMore() {
        meal(eaten())
        type("Milk Coffee")
        val add = rule.onNode(hasText("Milk Coffee") and hasClickAction() and !hasSetTextAction()).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnIdle { add(); add() }
        assertTrue(shows("Save, use 13 g"))
    }

    @Test
    fun tryingAgainLeavesCarbsHeTypedSince() = typedSince("Bolus")

    @Test
    fun tryingAgainLeavesCarbsHeTypedSinceInLogCarbs() = typedSince("Log carbs")

    private fun typedSince(panel: String) {
        val meals = bowl(panel)
        meals.failure = MealFailure.CantReach
        tap("Save, use 62 g")
        back()
        meals.failure = null
        field("Carbs").performTextReplacement("72")
        tap("Meal")
        tap("Try again")
        seen()
        assertEquals("72", carbs())
        assertEquals(1, meals.diary.size)
    }

    @Test
    fun aMealLeftFromBeforeIsSavedButNeverPutInTheNextBolus() {
        val meals = bowl()
        meals.failure = MealFailure.TooSlow
        meals.keepsAnyway = true
        tap("Save, use 62 g")
        close()
        meals.failure = null
        tap("Bolus")
        tap("Meal")
        assertTrue(shows("Meal not saved · SparkyFitness took too long"))
        tap("Try again")
        seen()
        assertEquals("", carbs())
        assertEquals("not a second time", 1, meals.diary.size)
    }

    @Test
    fun closingDuringASaveLosesNeitherTheMealNorHisWayToCancel() {
        val meals = bowl()
        meals.hold = CompletableDeferred()
        tap("Save, use 62 g")
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
        close()
        rule.mainClock.advanceTimeBy(600)
        assertTrue("the server does not hold him", !shows("Saving"))
        // Opened again before the answer: the same save, not a second.
        tap("Bolus")
        tap("Meal")
        assertTrue(shows("Saving"))
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        seen()
        assertEquals("", carbs())
        assertEquals(1, meals.diary.size)
    }

    @Test
    fun aMealSavedAfterThePanelClosedIsSaidNextTime() {
        val meals = bowl()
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
        tap("Meal")
        seen()
    }

    // From Now, and what the carbs are for

    /** Meal from Now at 8:10, with the coffee in it, 13 g; saved, unless [save] is false. The pump says no more than [recorded] of a bolus or carbs since. */
    private fun coffee(recorded: Boolean? = false, save: Boolean = true) = eaten().also {
        now.recorded = { recorded }
        now.state = now.state.copy(nowMs = time(8, 10))
        open(it, "Meal")
        had("Milk Coffee")
        if (save) tap("Save")
    }

    private fun time(hour: Int, minute: Int, days: Long = 0) = today.plusDays(days).atTime(hour, minute).atZone(now.state.zone).toInstant().toEpochMilli()

    private fun at(hour: Int, minute: Int, days: Long = 0) = rule.runOnIdle { now.state = now.state.copy(nowMs = time(hour, minute, days)) }

    /** Saved in SparkyFitness, and whether its carbs are still his to use. */
    private fun offered(): Boolean {
        stand()
        assertTrue(shows("Saved") && has("Milk Coffee · Breakfast") && shows("Done"))
        val figures = shows("13") && shows("g carbs")
        assertEquals(figures, !has("Next") && rule.onAllNodes(hasText("Log carbs") and hasClickAction()).fetchSemanticsNodes().size == 2)
        return figures
    }

    private val unused = "Saved, carbs not used"

    /** Whether Meal, opened from [panel], has the coffee first in its list; closed again. */
    private fun listed(panel: String? = null): Boolean {
        if (panel != null) tap(panel)
        tap("Meal")
        stand()
        return has(unused).also { close() }
    }

    @Test
    fun fromNowAMealIsSavedAndItsCarbsReachBolusOnce() {
        val meals = coffee()
        assertTrue(offered())
        assertEquals("nothing is asked about before it is saved", listOf(time(8, 10)), now.recordedAsked)
        tap("Bolus")
        assertEquals("asked again as it is used", 2, now.recordedAsked.size)
        assertEquals("13", carbs())
        assertTrue("its name under them", shows("Milk Coffee"))
        assertTrue(now.sent.isEmpty())
        deliver()
        assertTrue(now.sent.single().startsWith("bolus "))
        // Whatever the read says after that.
        assertTrue(!listed() && !listed("Log carbs"))
        assertEquals(1, meals.saved.size)
    }

    @Test
    fun fromNowItsCarbsReachLogCarbsOnce() {
        coffee()
        tap("Log carbs")
        assertEquals("13", carbs())
        assertTrue(shows("Milk Coffee"))
        tap("Log 13 g")
        assertTrue(now.sent.single().startsWith("log 13 "))
        close()
        assertTrue(!listed() && !listed("Bolus"))
    }

    /** From Bolus's first step, to the end. */
    private fun deliver() {
        tap("Next")
        tap("Next")
        tap("Deliver")
        rule.waitForIdle()
        close()
        rule.runOnIdle { now.state = now.state.copy(bolus = null) }
    }

    @Test
    fun onlyABolusKnownNotToBeSentBringsTheOfferBack() {
        coffee()
        close()
        for (outcome in Outcome.entries - Outcome.NOT_SENT + Outcome.NOT_SENT) {
            now.answer = { _, id -> Answer(id, outcome) }
            tap("Bolus")
            tap("Meal")
            pick("Saved 8:10")
            tap("Use 13 g")
            deliver()
            assertEquals("$outcome", outcome == Outcome.NOT_SENT, listed())
            if (outcome != Outcome.NOT_SENT) again()
        }
    }

    @Test
    fun onlyCarbsKnownNotToBeLoggedBringTheOfferBack() {
        coffee()
        close()
        for (outcome in Outcome.entries - Outcome.NOT_LOGGED + Outcome.NOT_LOGGED) {
            now.answer = { _, id -> Answer(id, outcome) }
            tap("Log carbs")
            tap("Meal")
            pick("Saved 8:10")
            tap("Use 13 g")
            tap("Log 13 g")
            close()
            assertEquals("$outcome", outcome == Outcome.NOT_LOGGED, listed())
            if (outcome != Outcome.NOT_LOGGED) again()
        }
    }

    /** [grams] typed in Log carbs and logged, and whether his diary was to get them. */
    private fun typedInLogCarbs(grams: Int): Boolean {
        tap("Log carbs")
        field("Carbs").performTextReplacement("$grams")
        tap("Log $grams g")
        close()
        return now.diary.last() != null
    }

    /** With the pump away Saved has Done alone, and he types them: his diary has the meal already. */
    @Test
    fun aSavedMealsCarbsTypedByHandAreInHisDiaryOnce() {
        coffee(recorded = null)
        tap("Done")
        assertTrue("another number is his own", typedInLogCarbs(15))
        now.answer = { _, id -> Answer(id, Outcome.NOT_LOGGED) }
        assertTrue(!typedInLogCarbs(13))
        now.answer = { _, id -> Answer(id, Outcome.LOGGED) }
        assertTrue("still the meal's", !typedInLogCarbs(13))
        assertTrue("and once only", typedInLogCarbs(13))
    }

    @Test
    fun carbsOfAMealAlreadyUsedAreHisOwnWhenHeTypesThem() {
        coffee()
        tap("Bolus")
        deliver()
        assertTrue(typedInLogCarbs(13))
    }

    /** Fast carbs for a low are new food, whatever a meal before them had. */
    @Test
    fun carbsNeededAreNoMealsThoughItHadAsMany() {
        coffee(recorded = null)
        tap("Done")
        now.state = now.state.copy(carbsNeeded = CarbsNeeded("n1", 13, 58, 20))
        tap("Log")
        tap("Log 13 g")
        assertTrue(now.diary.last() != null)
    }

    /** A suggestion the pump did not get has nothing to do with the carbs he typed meanwhile. */
    @Test
    fun aSuggestionNotSentDoesNotBringBackCarbsHeTyped() {
        coffee(recorded = null)
        tap("Done")
        now.state = now.state.copy(suggestion = suggested())
        now.hold = CompletableDeferred()
        now.answer = { _, id -> Answer(id, Outcome.NOT_SENT) }
        tap("Deliver")
        close()
        val held = now.hold!!
        now.hold = null
        now.answer = { _, id -> Answer(id, Outcome.LOGGED) }
        assertTrue(!typedInLogCarbs(13))
        now.answer = { _, id -> Answer(id, Outcome.NOT_SENT) }
        rule.runOnIdle { held.complete(Unit) }
        now.answer = { _, id -> Answer(id, Outcome.LOGGED) }
        assertTrue("once only", typedInLogCarbs(13))
    }

    @Test
    fun theSameDishTodayIsOfferedBeforeYesterdays() {
        val meals = FakeMeals().apply {
            past = listOf(44, 40).mapIndexed { i, carbs -> PastMeal("s$i", Meal("Turkey sandwich", listOf(Ingredient("Turkey sandwich", "", 200.0, Macros(400, carbs, 25, 12)))), today.minusDays(i.toLong()), "lunch", LocalTime.of(12, 0)) }
        }
        meal(meals, time = LocalTime.of(17, 0))
        type("turkey")
        pick("Turkey sandwich")
        assertTrue("the last one's", shows("Save, use 44 g"))
    }

    @Test
    fun theSameDishTodayIsOfferedAgainBeforeYesterdays() {
        val meals = FakeMeals().apply {
            past = listOf(44, 40).mapIndexed { i, carbs -> PastMeal("s$i", Meal("Turkey sandwich", listOf(Ingredient("Turkey sandwich", "", 200.0, Macros(400, carbs, 25, 12)))), today.minusDays(i.toLong()), "lunch", LocalTime.of(12, 0)) }
        }
        meal(meals, time = LocalTime.of(13, 0))
        assertEquals(1, under("Lunch again").size)
        pick("Turkey sandwich")
        assertTrue("the last one's", shows("Save, use 44 g"))
    }

    @Test
    fun carbsTypedTwoHoursAfterAMealAreHisOwn() {
        coffee(recorded = null)
        tap("Done")
        at(10, 10)
        assertTrue(typedInLogCarbs(13))
    }

    /** The same coffee, saved again from Now. */
    private fun again() {
        tap("Meal")
        had("Milk Coffee")
        tap("Save")
        close()
    }

    /** From the tap on Deliver, before the pump has answered. */
    @Test
    fun theOfferIsGoneWhileTheBolusIsBeingSent() {
        coffee()
        tap("Bolus")
        now.hold = CompletableDeferred()
        tap("Next")
        tap("Next")
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(600)
        tapAtOnce("Deliver")
        rule.mainClock.advanceTimeBy(600)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.mainClock.advanceTimeBy(600)
        tapAtOnce("Log carbs")
        rule.mainClock.advanceTimeBy(600)
        tapAtOnce("Meal")
        rule.mainClock.advanceTimeBy(600)
        assertTrue(shows("Had before") || shows(BOX))
        assertTrue(!has(unused))
    }

    @Test
    fun aSuggestionDeliveredEndsTheOfferToo() {
        coffee()
        close()
        rule.runOnIdle { now.state = now.state.copy(suggestion = suggested()) }
        tap("Deliver")
        close()
        rule.runOnIdle { now.state = now.state.copy(bolus = null) }
        assertTrue(!listed())
    }

    @Test
    fun aMealAfterWhichABolusOrCarbsWereRecordedIsOnlySaid() {
        coffee(recorded = true)
        assertTrue(!offered())
        tap("Done")
        assertTrue("back on Now", !shows("Saved") && !has("calories"))
        now.recorded = { false }
        assertTrue("and never offered again", !listed())
    }

    @Test
    fun aMealIsOnlySaidWhileItIsNotKnownWhatWasRecordedSince() {
        coffee(recorded = null)
        assertTrue(!offered())
        close()
        assertTrue(!listed())
        now.recorded = { false }
        assertTrue("once it is known that nothing was", listed())
    }

    @Test
    fun savingStandsUntilItIsKnownWhatWasRecordedSince() {
        coffee(save = false)
        now.recordedHold = CompletableDeferred()
        tap("Save")
        assertTrue(shows("Saving") && !shows("Saved"))
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
        rule.runOnIdle { now.recordedHold!!.complete(Unit) }
        assertTrue(offered())
    }

    @Test
    fun aBolusGivenOnThePumpBeforeTheTapLeavesDoneAlone() {
        for (use in listOf("Bolus", "Log carbs")) {
            if (use == "Bolus") coffee() else { now.recorded = { false }; tap("Meal"); had("Milk Coffee"); tap("Save") }
            assertTrue(offered())
            now.recorded = { true }
            tap(use)
            assertTrue(!offered())
            tap("Done")
        }
        assertTrue(now.sent.isEmpty())
    }

    @Test
    fun closingWhileItIsAskedUsesNothing() {
        coffee()
        now.recordedHold = CompletableDeferred()
        tap("Bolus")
        dark("Bolus")
        dark("Log carbs")
        close()
        rule.runOnIdle { now.recordedHold!!.complete(Unit) }
        rule.waitForIdle()
        assertTrue("he closed it: Bolus does not open", !shows("Next"))
        assertTrue("and nothing is lost", listed())
    }

    @Test
    fun theOfferEndsAtTwoHours() {
        coffee()
        close()
        at(10, 9)
        assertTrue(listed())
        at(10, 10)
        assertTrue(!listed())
    }

    @Test
    fun theOfferEndsAtTwoHoursWhereItStands() {
        coffee()
        at(10, 10)
        assertTrue(!offered())
    }

    @Test
    fun withThePumpNotConnectedDoneStandsAlone() {
        coffee()
        assertTrue(offered())
        rule.runOnIdle { pump.status = pump.status.copy(connected = false) }
        assertTrue(!offered())
    }

    @Test
    fun bolusIsDarkWhileThePumpCannotTakeOne() {
        coffee()
        rule.runOnIdle { now.state = now.state.copy(bolusAllowed = false) }
        dark("Bolus")
        tap("Log carbs")
        assertEquals("13", carbs())
    }

    @Test
    fun useFromBolusSavesNothingAgain() = useFrom("Bolus")

    @Test
    fun useFromLogCarbsSavesNothingAgain() = useFrom("Log carbs")

    private fun useFrom(panel: String) {
        val meals = coffee()
        tap("Done")
        tap(panel)
        field("Carbs").performTextReplacement("30")
        tap("Meal")
        // First, over what he eats most at this hour.
        assertTrue(shows(unused) && shows("Saved 8:10"))
        pick("Saved 8:10")
        assertTrue(shows("Saved") && shows("Milk Coffee · Breakfast"))
        tap("Use 13 g, not 30 g")
        assertEquals("13", carbs())
        assertTrue(shows("Milk Coffee"))
        assertEquals(1, meals.saved.size)
        // In Carbs already, so not there to be added to itself.
        tap("Meal")
        stand()
        assertTrue(!has(unused))
    }

    @Test
    fun twoSavedMealsAddUp() {
        val meals = coffee()
        tap("Done")
        tap("Meal")
        had("Oatmeal with Banana")
        tap("Save")
        tap("Done")
        tap("Bolus")
        tap("Meal")
        stand()
        rule.onAllNodes(hasText("Saved 8:10") and hasClickAction()).onFirst().performClick()
        rule.waitForIdle()
        val first = if (shows("Use 13 g")) 13 else 54
        tap("Use $first g")
        tap("Meal")
        pick("Saved 8:10")
        tap("Add ${67 - first} g")
        assertEquals("67", carbs())
        assertEquals(2, meals.saved.size)
        deliver()
        assertTrue(!listed())
    }

    @Test
    fun aMealPutInBolusAndNotDeliveredIsStillHisToUse() {
        now.recorded = { false }
        meal(eaten())
        had("Milk Coffee")
        tap("Save, use 13 g")
        close()
        assertTrue(listed())
    }

    /** A bolus between two meals is for the first alone. */
    @Test
    fun aBolusBetweenTwoMealsEndsTheFirstOffer() {
        coffee()
        close()
        at(8, 30)
        tap("Meal")
        had("Oatmeal with Banana")
        tap("Save")
        close()
        now.recorded = { since -> since < time(8, 20) }
        tap("Meal")
        stand()
        assertTrue(shows("Saved 8:30") && !shows("Saved 8:10"))
    }

    @Test
    fun itIsNotListedWhileAMealHasRows() {
        coffee()
        tap("Done")
        tap("Meal")
        assertTrue(has(unused))
        had("Oatmeal with Banana")
        tap(MORE)
        assertTrue(shows("Add to meal") && !has(unused))
    }

    // A meal left before Save

    @Test
    fun aMealLeftBeforeSaveIsBackForTwoHoursFromItsStart() {
        coffee(save = false)
        at(8, 40)
        add("two eggs")
        close()
        at(10, 9)
        tap("Meal")
        assertTrue(shows("Not finished") && shows("Started 8:10"))
        pick("Started 8:10")
        assertTrue(has("Whole milk") && has("4 ingredients") && shows("Save"))
        close()
        at(10, 11)
        tap("Meal")
        assertTrue(!shows("Not finished") && !has("Started"))
    }

    @Test
    fun withTheClockSetBackNothingIsOffered() {
        coffee()
        close()
        at(8, 0)
        assertTrue(!listed())
        // Nor once it has caught up: what was recorded meanwhile has a time from before the save.
        at(8, 30)
        assertTrue(!listed())
    }

    @Test
    fun aMealtimeHePickedForNothingIsNotKept() {
        coffee()
        close()
        tap("Meal")
        tap("Breakfast")
        tap("Dinner")
        assertTrue(shows("Dinner"))
        close()
        tap("Meal")
        assertTrue(shows("Breakfast") && !shows("Dinner"))
    }

    @Test
    fun aMealHeLeftIsStillThereWithTheClockSetBack() {
        coffee(save = false)
        close()
        at(7, 0)
        tap("Meal")
        assertTrue(shows("Not finished") && has("Started") && shows("Milk Coffee"))
    }

    @Test
    fun wordsAskedAboutBeforeHeClosedAreNotPaidForAgain() {
        val meals = coffee(save = false)
        meals.meal = FakeMeals.COOKIE
        add("a cookie")
        pick("1 large, estimated")
        tap("Remove")
        close()
        tap("Meal")
        pick("Started")
        add("a cookie")
        assertEquals(1, meals.asked.size)
    }

    @Test
    fun startedGoesWithTheLastFood() {
        coffee(save = false)
        close()
        tap("Meal")
        pick("Started")
        listOf("Espresso", "Whole milk").forEach { tap(it); tap("Remove") }
        close()
        tap("Meal")
        assertTrue(!has("Started") && !shows("Clear"))
    }

    /** Beside a coffee he did not finish. */
    private fun besideNotFinished(save: String, adds: (FakeMeals) -> Unit) {
        val meals = coffee(save = false).apply { recipes = FakeMeals.cooked(today, now.state.zone); meal = FakeMeals.COOKIE }
        close()
        tap("Bolus")
        tap("Meal")
        assertTrue(shows("Not finished"))
        adds(meals)
        assertTrue(save, shows(save) && !has("Whole milk") && !has("Espresso"))
        close()
        tap("Bolus")
        tap("Meal")
        assertTrue("the new one waits now", rows("Clear") == 1 && !has("Whole milk, espresso, "))
        pick("Started")
        assertTrue(!has("Espresso"))
        tap(save)
        assertEquals(1, meals.saved.size)
        assertTrue(meals.saved.single().first.ingredients.none { it.name == "Espresso" })
    }

    @Test
    fun aSentenceBesideNotFinishedStartsAnotherMeal() = besideNotFinished("Save, use 28 g") { add("a cookie") }

    @Test
    fun aRecipeBesideNotFinishedStartsAnotherMeal() = besideNotFinished("Save, use 26 g") { tap("Roasted sweet potatoes"); tap("1/4"); tap("Add") }

    @Test
    fun aMealBesideNotFinishedStartsAnotherMeal() = besideNotFinished("Save, use 54 g") { pick("Oatmeal with Banana") }

    @Test
    fun aScanBesideNotFinishedStartsAnotherMeal() = besideNotFinished("Save, use 42 g") { scan(FakeMeals.BREAD_CODE); tap("2"); tap("Add") }

    @Test
    fun hisOwnNumbersBesideNotFinishedStartAnotherMeal() = besideNotFinished("Save, use 9 g") { enter("Shake", 160, 9, 30, 2) }

    @Test
    fun lookingWithoutAddingKeepsTheMealHeLeft() {
        coffee(save = false).recipes = FakeMeals.cooked(today, now.state.zone)
        close()
        tap("Meal")
        tap("Roasted sweet potatoes")
        back()
        type("oat")
        close()
        tap("Meal")
        pick("Started 8:10")
        assertTrue(shows("Whole milk") && shows("Espresso"))
    }

    @Test
    fun aSavedMealIsListedOnceWhileItsCarbsAreNotUsed() {
        coffee()
        close()
        tap("Meal")
        stand()
        assertEquals(1, rule.onAllNodes(hasText("Milk Coffee") and hasClickAction()).fetchSemanticsNodes().size)
        assertTrue("yesterday's is the same", !shows("Yesterday’s breakfast"))
        close()
        now.recorded = { true }
        tap("Meal")
        stand()
        assertTrue("what he has eaten is still there", shows("Yesterday’s breakfast"))
        assertTrue(!has(unused))
    }

    @Test
    fun clearStartsAnotherMeal() {
        val meals = coffee(save = false)
        assertTrue("not on a meal he has not left", !has("Started"))
        close()
        tap("Bolus")
        tap("Meal")
        tap("Clear")
        assertTrue(!has("Started") && !shows("Milk Coffee"))
        had("Oatmeal with Banana")
        assertTrue(!has("Started"))
        tap("Save, use 54 g")
        assertEquals("Oatmeal with Banana", meals.saved.single().first.name)
    }

    @Test
    fun aSaveWithNoAnswerIsStillThereTheNextDay() {
        val meals = coffee(save = false)
        meals.failure = MealFailure.CantReach
        tap("Save")
        close()
        at(9, 0, days = 1)
        meals.failure = null
        tap("Meal")
        assertTrue(has("Meal not saved") && !has("Started"))
        tap("Try again")
        assertTrue("its two hours are over", !offered())
        assertEquals(listOf(time(8, 10, days = -1)), meals.diary.map { it.second })
    }

    @Test
    fun backFromMealOnNowClosesIt() {
        coffee(save = false)
        back()
        rule.mainClock.advanceTimeBy(600)
        assertTrue(!has("calories") && !shows("Next"))
    }

    @Test
    fun aMealSavedAfterItWasClosedOnNowIsSaidNextTime() {
        val meals = coffee(save = false)
        meals.hold = CompletableDeferred()
        tap("Save")
        close()
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        tap("Meal")
        assertTrue(offered())
        close()
        tap("Meal")
        assertTrue("once", !shows("Saved") && has(unused))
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

    private companion object {
        /** All he typed for [FakeMeals.BOWL], as the name of the one food it is with no Claude. */
        val ALL_WORDS = FakeMeals.WORDS.replaceFirstChar(Char::uppercase)
        const val TWO = "a turkey sandwich with mayo and an apple"
        const val BOX = "Type what you’re eating"
        const val MORE = "Type anything else"
        const val SAME_AND_EGGS = "same as lunch yesterday and two eggs"
        const val BARN = "Burger Barn spicy deluxe, half a medium fry"
        const val SWAP = "yesterday's lunch with zucchini, not sweet potatoes, and no tomatoes"
    }
}
