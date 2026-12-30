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
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.Outcome
import com.harmonichq.meals.FoodOf
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Much
import com.harmonichq.meals.Much.Counts
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Said
import com.harmonichq.meals.Swap
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.suggested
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
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
        assertTrue(shows("24") && has("491 calories"))
        assertTrue(has("240 g, as yesterday") && has("2 large, estimated"))
        assertTrue("nothing before he approves", meals.saved.isEmpty())
        rule.onNodeWithText("Lunch").assertDoesNotExist()
        rule.onNode(hasText(clock().name) and hasClickAction()).performClick()
        tap("Lunch")
        tap("Save, use 24 g")
        assertEquals("24", carbs())
        val (saved, at) = meals.saved.single()
        assertEquals("Milk Coffee, scrambled eggs, protein shake", saved.name)
        assertEquals(FakeMeals.LATTE.ingredients + FakeMeals.EGGS.ingredients, saved.ingredients.dropLast(1))
        assertEquals(Macros(160, 9, 30, 2), saved.ingredients.last().macros)
        assertEquals("iced latte, two scrambled eggs", saved.words)
        assertEquals(now.state.nowMs, at)
        assertEquals(listOf(Mealtime.Lunch), meals.mealtimes)
        assertTrue(shows("Milk Coffee, scrambled eggs, protein shake"))
        assertTrue("nothing went to the pump", now.sent.isEmpty())
    }

    private fun clock() = Mealtime.at(Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalTime())

    @Test
    fun hisApprovalSavesTheMealAndOnlyThenFillsCarbs() {
        val meals = bowl()
        assertEquals(listOf(FakeMeals.WORDS), meals.asked)
        // The meal's figures, and the carbs of every food.
        assertTrue(shows("518 calories · 36 g protein · 12 g fat"))
        for (figure in listOf("62", "45", "0", "9", "8")) assertTrue(figure, shows(figure))
        assertTrue(meals.saved.isEmpty())
        meals.hold = CompletableDeferred()
        tap("Save, use 62 g")
        assertTrue(shows("Saving") && !shows("Next"))
        assertEquals(FakeMeals.BOWL.ingredients, meals.saved.single().first.ingredients)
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
        tap("Log")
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
        assertTrue(has(", steamed broccoli, Chocolate chip cookie"))
        field("Carbs").performTextReplacement("70")
        assertTrue(!has("Chocolate chip cookie"))
        tap("Meal")
        add("a cookie")
        tap("Save, use 28 g, not 70 g")
        assertEquals("28", carbs())
        assertTrue(shows("Chocolate chip cookie"))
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
        val meals = eaten(FakeMeals.BANANA).apply { meal = Meal("Banquet", List(25) { FakeMeals.COOKIE.ingredients.single().copy(name = "Cookie $it") }) }
        meal(meals)
        add("a banquet")
        rule.onNode(hasText("Save, use 700 g") and hasClickAction()).assertIsEnabled()
        type("banana")
        pick("Saved food")
        dark("Save, use 727 g")
    }

    // Rows with no figures

    @Test
    fun saveIsDarkWhileARowIsEstimating() {
        val meals = eaten().apply { hold = CompletableDeferred() }
        meal(meals)
        had("Milk Coffee")
        add("a cookie")
        assertTrue(shows("Estimating…"))
        // The latte's own figures are there; what the whole adds up to is not known.
        assertEquals("the total, and that food", 2, rows("–"))
        dark("Save")
        meals.meal = FakeMeals.COOKIE
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue(!shows("Estimating…") && shows("Save, use 41 g"))
    }

    @Test
    fun aRowWithNoAnswerSaysWhyAndIsNeverTakenAsZero() {
        val meals = eaten().apply { failure = MealFailure.NoModel }
        meal(meals)
        had("Milk Coffee")
        add("a cookie")
        assertTrue(has("A cookie"))
        assertTrue(has("No AI provider set up in SparkyFitness") && rows("–") == 2)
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
    fun anAnswerForARowHeRemovedChangesNothing() {
        val meals = eaten().apply { hold = CompletableDeferred() }
        meal(meals)
        had("Milk Coffee")
        add("a cookie")
        tap("A cookie")
        tap("Remove")
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue(shows("Save, use 13 g") && !has("White rice"))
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
        assertTrue("its own answer is still to come", shows("Estimating…") && !has("White rice"))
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
        assertTrue(shows("1 bar, 40 g, scanned") && shows("29") && shows("Save, use 42 g"))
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
            assertEquals("the total, and that food", 2, rows("–"))
            dark("Save")
            pick(why)
            assertTrue("asking again changes nothing", !shows("Try again"))
            dark("Done")
            tap("Remove")
        }
        assertTrue(shows("Save, use 13 g"))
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

    private val same: (PastMeal) -> Said = { Said.Eaten("same as lunch yesterday", listOf(it), otherAmount = false) }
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
        assertEquals(sandwich.ingredients + FakeMeals.EGGS.ingredients, saved.ingredients)
        assertEquals("Turkey Sandwich, scrambled eggs", saved.name)
        assertEquals("the usual, two eggs", saved.words)
        assertEquals("43", carbs())
        assertTrue("nothing went to the pump", now.sent.isEmpty())
    }

    @Test
    fun aLunchLoggedFoodByFoodIsAllOfIt() {
        claude = FakeClaude().apply { parts = { given -> listOf(Said.Other("dinner today was"), Said.Eaten("the same as lunch yesterday", given.filter { it.type == "lunch" }, otherAmount = false)) } }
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
    fun allThereIsToEstimateIsOneEstimate() {
        said({ Said.Food("toast") }, same, { Said.Food("jam") })
        val meals = lunches()
        meals.estimates["toast, jam"] = FakeMeals.COOKIE
        meal(meals)
        add("toast, same as lunch yesterday and jam")
        assertEquals(listOf("toast, jam"), meals.asked)
        order("Chocolate chip cookie", "Turkey sandwich")
    }

    @Test
    fun wordsWithNoPastMealGoToTheEstimateAsHeTypedThem() {
        claude = FakeClaude().apply { parts = { listOf(Said.Food("two eggs"), Said.Food("toast")) } }
        val meals = lunches()
        meal(meals)
        add("two eggs on toast")
        assertEquals(listOf("two eggs on toast"), meals.asked)
    }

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
        said({ Said.Eaten("half of yesterday's lunch", listOf(it), otherAmount = true) })
        val meals = lunches()
        meal(meals)
        add("half of yesterday's lunch")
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
        tap(SAME_AND_EGGS.replaceFirstChar(Char::uppercase))
        assertTrue(shows("Looking in your diary…"))
        tap("Remove")
        rule.runOnIdle { claude.hold!!.complete(Unit) }
        assertTrue(meals.asked.isEmpty() && shows("Dinner") && !has("Turkey sandwich"))
    }

    @Test
    fun aRowRemovedBeforeTheDiaryIsReadSendsNothing() {
        val claude = said(same)
        val meals = lunches().apply { holdLists = CompletableDeferred() }
        meal(meals)
        add("same as lunch yesterday")
        tap("Same as lunch yesterday")
        tap("Remove")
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

    // His own ways to say it

    /** Yesterday's lunch, sweet potatoes 26 g, rice 23 g, turkey 2 g and tomatoes 2 g, and his recipes, with [said] what Claude makes of his words. */
    private fun kitchen(panel: String = "Bolus", said: FakeMeals.(PastMeal) -> Said): FakeMeals {
        val meals = FakeMeals().apply { past = FakeMeals.lunches(today); recipes = FakeMeals.cooked(today, now.state.zone); meal = FakeMeals.FEAST }
        claude = FakeClaude().apply { parts = { listOf(meals.said(it.first())) } }
        meal(meals, panel)
        return meals
    }

    private fun FakeMeals.dish(name: String) = recipes.single { it.name == name }
    private fun PastMeal.its(name: String) = FoodOf(this, meal.ingredients.indexOfFirst { it.name == name })
    private fun PastMeal.said(words: String, much: Much? = null, otherAmount: Boolean = false, out: List<String> = emptyList(), swaps: Map<String, Said> = emptyMap()) =
        Said.Eaten(words, listOf(this), otherAmount, much, out.map { its(it) }.toSet(), swaps.map { (old, new) -> Swap(its(old), new) })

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

    @Test
    fun hisTypicalMorningLatte() {
        claude = FakeClaude().apply { parts = { given -> listOf(given.first { it.meal.name == "Milk Coffee" }.said("my typical morning latte")) } }
        val meals = eaten()
        meal(meals)
        add("my typical morning latte")
        assertTrue(shows("240 g, as yesterday"))
        // Milk 12 g and espresso 1 g.
        assertEquals(FakeMeals.LATTE, approved(meals, 13))
        assertTrue(meals.asked.isEmpty())
    }

    @Test
    fun whatGoesOnAScannedBread() {
        val typed = "12g mayo, 4oz turkey breast, 1oz cheddar"
        val meals = kitchen { Said.Food(typed) }
        fun food(name: String, portion: String, carbs: Int) = Ingredient(name, portion, 100.0, Macros(100, carbs, 0, 0))
        meals.estimates[typed] = Meal("Sandwich filling", listOf(food("Mayonnaise", "12 g", 0), food("Turkey breast", "4 oz", 2), food("Cheddar", "1 oz", 1)))
        scan(FakeMeals.BREAD_CODE)
        tap("2")
        tap("Add")
        add(typed)
        assertEquals("one estimate", listOf(typed), meals.asked)
        // Two slices of bread 42 g, turkey 2 g and cheddar 1 g.
        assertEquals(listOf("Sourdough bread", "Mayonnaise", "Turkey breast", "Cheddar"), approved(meals, 45).ingredients.map { it.name })
    }

    @Test
    fun aQuarterServingOfABatchHeDidNotSplit() {
        val typed = "1/4 serving of the roasted sweet potatoes I made yesterday"
        val meals = kitchen("Log carbs") { Said.Cooked(typed, dish("Roasted sweet potatoes"), false, Much("1/4 serving", Counts.Servings)) }
        add(typed)
        assertTrue(shows("1/4 of the recipe, cooked yesterday"))
        // A quarter of 104 g.
        assertEquals(listOf(0.25 to "recipe"), approved(meals, 26).ingredients.map { it.amount to it.unit })
        assertTrue(meals.asked.isEmpty())
    }

    @Test
    fun anEighthOfThePotatoSoup() {
        val typed = "1/8 of the potato soup I created a few days ago"
        val meals = kitchen { Said.Cooked(typed, dish("Potato soup"), false, Much("1/8", Counts.Share)) }
        add(typed)
        assertTrue(shows("1/8 of the recipe, cooked ${weekday(3)}"))
        // An eighth of 216 g.
        val saved = approved(meals, 27)
        assertEquals("Potato soup" to 0.125, saved.name to saved.ingredients.single().amount)
        assertEquals("they point at a recipe, so they are not kept as this meal's words", "", saved.words)
    }

    private fun swapped() = kitchen { it.said(SWAP, out = listOf("Cherry tomatoes"), swaps = mapOf("Sweet potatoes" to Said.Food("grilled zucchini 150g"))) }.also { it.estimates["grilled zucchini 150g"] = FakeMeals.ZUCCHINI }

    @Test
    fun theSameLunchWithNoTomatoesAndAnotherVegetable() {
        val meals = swapped()
        add(SWAP)
        assertEquals("only the zucchini", listOf("grilled zucchini 150g"), meals.asked)
        assertTrue(shows("150 g, estimated") && shows("4 oz, as yesterday"))
        assertTrue(shows("Left out: sweet\u00a0potatoes, cherry\u00a0tomatoes"))
        // Zucchini 5 g, rice 23 g and turkey 2 g.
        assertEquals(listOf("Grilled zucchini", "Brown rice", "Turkey breast"), approved(meals, 30).ingredients.map { it.name })
    }

    @Test
    fun aNewFoodWithNoEstimateKeepsTheMealFromBeingSaved() {
        val meals = swapped().apply { failure = MealFailure.CantReach }
        add(SWAP)
        assertTrue(shows("Grilled zucchini 150g") && shows("Can't reach SparkyFitness"))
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
        claude!!.parts = { listOf(it.first().said("same lunch as yesterday")) }
        tap("Edit")
        add("same lunch as yesterday")
        assertTrue(!has("Left out"))
        // All four again: 26, 23, 2 and 2 g.
        approved(meals, 53)
    }

    @Test
    fun aShareOfARecipeWithServingsIsOfAllOfIt() {
        for ((typed, much, row) in listOf(
            Triple("1/4 serving of the lentil soup", Much("1/4 serving", Counts.Servings), "1/4 serving, cooked"),
            // A quarter of the 168 g that 6 servings have.
            Triple("1/4 of the lentil soup", Much("1/4", Counts.Share), "1 1/2 servings, cooked"),
        )) {
            if (claude == null) kitchen { Said.Food("") }
            claude!!.parts = { listOf(Said.Cooked(typed, FakeMeals.cooked(today, now.state.zone).single { it.name == "Lentil soup" }, false, much)) }
            add(typed)
            assertTrue(typed, has(row))
        }
        // 1/24 of it is 7 g, and a quarter of it 42 g.
        assertTrue(shows("7") && shows("42") && shows("Save, use 49 g"))
    }

    @Test
    fun aWeightOfARecipeHasNoAmountUntilHePicksOne() {
        val typed = "150 g of the sweet potatoes I made"
        val meals = kitchen { Said.Cooked(typed, dish("Roasted sweet potatoes"), false, Much("150 g", Counts.Measure)) }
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
    fun moreOfARecipeThanThereIsHasNoAmount() {
        kitchen { Said.Cooked("2 servings of the potato soup", dish("Potato soup"), false, Much("2 servings", Counts.Servings)) }
        add("2 servings of the potato soup")
        assertTrue(shows("No amount"))
        dark("Save")
    }

    @Test
    fun aChangeThatCannotBeWorkedOutHasNoAmount() {
        val meals = kitchen { Said.Food("") }
        for (said in listOf<(PastMeal) -> Said>(
            { it.said("same lunch as yesterday but half the rice", otherAmount = true) },
            { it.said("150 g of yesterday's lunch", Much("150 g", Counts.Measure)) },
            { it.said("a bit of yesterday's lunch", Much("a bit", Counts.Share)) },
            // Whether the beans are half too, he does not say.
            { it.said("half of yesterday's lunch, sweet potatoes with rice", Much("half", Counts.Share), swaps = mapOf("Brown rice" to Said.NotFound("sweet potatoes"))) },
        )) {
            claude!!.parts = { listOf(said(it.first())) }
            add(said(meals.past.first()).words)
            assertTrue(shows("No amount") && !has(", as yesterday"))
            dark("Save")
            tap("Edit")
        }
        assertTrue(meals.asked.isEmpty())
    }

    @Test
    fun aShareOfAPastMealIsOfEachOfItsFoods() {
        val meals = kitchen { it.said("half of yesterday's lunch, no tomatoes", Much("half", Counts.Share), out = listOf("Cherry tomatoes")) }
        add("half of yesterday's lunch, no tomatoes")
        assertTrue(shows("Left out: cherry\u00a0tomatoes") && shows("75 g, 1/2 of yesterday’s"))
        // 13 g, 11.5 g and 1 g, each rounded for itself.
        assertEquals(listOf(13, 12, 1), approved(meals, 26).ingredients.map { it.macros.carbs })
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
            Triple(sandwich, Much("2/3", Counts.Share), "66.67 g, 2/3 of $friday’s"), Triple(meals.past[5], Much("1/4", Counts.Share), "25 g, 1/4 of $long’s"), Triple(sandwich, Much("37%", Counts.Share), "37 g, 37% of $friday’s"),
            Triple(sandwich, Much("150 g", Counts.Measure), "150 g, 1 1/2 times $friday’s"), Triple(sandwich, Much("100%", Counts.Share), "100 g, as $friday"), Triple(sandwich, Much("0.2 g", Counts.Measure), "0.2 g, under 1% of $friday’s"),
            Triple(sandwich.copy(day = today), Much("half", Counts.Share), "50 g, 1/2 of today’s"),
        )) {
            claude!!.parts = { listOf(past.said(much.words, much)) }
            add(much.words)
            assertTrue(says, shows(says))
            tap("Edit")
        }
    }

    @Test
    fun aSwapInAShareOfAPastMealHasNoAmountEither() {
        val meals = FakeMeals().apply { past = FakeMeals.lunches(today); recipes = FakeMeals.cooked(today, now.state.zone); estimates["quinoa"] = QUINOA; estimates["two eggs"] = FakeMeals.EGGS }
        claude = FakeClaude().apply { parts = { listOf(it.first().said("half of yesterday's lunch, no sweet potatoes, turkey or tomatoes, quinoa for the rice", Much("half", Counts.Share), out = listOf("Sweet potatoes", "Turkey breast"), swaps = mapOf("Brown rice" to Said.Food("quinoa"))), Said.Food("two eggs")) } }
        meal(meals)
        add("half of yesterday's lunch, no sweet potatoes, turkey or tomatoes, quinoa for the rice and two eggs")
        assertEquals("the eggs are an estimate of their own", setOf("quinoa", "two eggs"), meals.asked.toSet())
        assertTrue(shows("Quinoa") && shows("No amount") && shows("2 large, estimated"))
        dark("Save")
        pick("Quinoa")
        assertTrue(shows("185 g, estimated"))
        assertEquals(List(5) { "" }, listOf("Amount", "Calories", "Carbs", "Protein", "Fat").map(::typedIn))
        field("Amount").performTextReplacement("74")
        assertEquals("16", typedIn("Carbs"))
        tap("Done")
        assertTrue(shows("74 g, estimated"))
        dark("Save")
        pick("Cherry tomatoes")
        field("Amount").performTextReplacement("50")
        tap("Done")
        // Quinoa 16 g, tomatoes 2 g and eggs 2 g.
        approved(meals, 20)
    }

    @Test
    fun aSwapOfAnyKindInAChangedPastMealHasNoAmount() {
        val meals = kitchen { Said.Food("") }
        meals.meal = QUINOA
        for (new in listOf(
            Said.Cooked("1/4 of the lentil soup", meals.dish("Lentil soup"), false, Much("1/4", Counts.Share)),
            Said.Eaten("the eggs I had for lunch", listOf(meals.past[5]), false),
            Said.NotFound("my beet salad"),
        )) for (changed in listOf<(PastMeal, Map<String, Said>) -> Said>({ it, swaps -> it.said("half of yesterday's lunch, ${new.words} for the rice", Much("half", Counts.Share), swaps = swaps) }, { it, swaps -> it.said("a bit less of yesterday's lunch, ${new.words} for the rice", otherAmount = true, swaps = swaps) })) {
            claude!!.parts = { listOf(changed(it.first(), mapOf("Brown rice" to new))) }
            add(changed(meals.past.first(), emptyMap()).words)
            if (new is Said.NotFound) {
                // Estimated because he asks for it, it is still in an amount he has not said.
                pick("My beet salad")
                tap("Estimate")
            }
            assertTrue("$new", !has("g, estimated") && !has("cooked") && !has("as "))
            assertEquals("$new", 4, rule.onAllNodesWithText("No amount", substring = true).fetchSemanticsNodes().size)
            dark("Save")
            tap("Edit")
        }
    }

    @Test
    fun anEstimateThatFailedStillHasNoAmountOnceItComes() {
        val meals = kitchen { it.said("half of yesterday's lunch, quinoa for the rice", Much("half", Counts.Share), swaps = mapOf("Brown rice" to Said.Food("quinoa"))) }
        meals.meal = Meal("Quinoa", QUINOA.ingredients + Ingredient("Salt", "a pinch", 0.0, Macros(0, 3, 0, 0)))
        meals.failure = MealFailure.CantReach
        add("half of yesterday's lunch, quinoa for the rice")
        meals.failure = null
        pick("Can't reach SparkyFitness")
        tap("Try again")
        assertTrue(shows("Quinoa") && shows("Salt") && !has("estimated"))
        // It came with no amount that another could be worked out from.
        pick("Salt")
        assertTrue(!has("estimated"))
        field("Amount").performTextReplacement("10")
        assertEquals("", typedIn("Carbs"))
        dark("Done")
    }

    /** The number that Claude was sent for the food [name] of the last meal in his diary, and for that meal. */
    private fun JSONObject.last() = getJSONArray("mealtimes").getJSONObject(0).getJSONArray("meals").getJSONObject(0)
    private fun JSONObject.food(name: String) = last().getJSONArray("foods").let { foods -> (0 until foods.length()).map(foods::getJSONObject) }.single { it.getString("name") == name }.getInt("number")

    @Test
    fun hisSentenceGoesFromClaudesAnswerToCarbs() {
        val meals = FakeMeals().apply { past = FakeMeals.lunches(today); recipes = FakeMeals.cooked(today, now.state.zone); estimates["grilled zucchini 150g"] = FakeMeals.ZUCCHINI }
        claude = FakeClaude().apply {
            answers = { sent ->
                """{"mealtime":null,"parts":[{"words":"$SWAP","kind":"past_meal","numbers":[1],"amount":null,"other_amount":false,"left_out":[${sent.food("Cherry tomatoes")}],
                "swaps":[{"food":${sent.food("Sweet potatoes")},"words":"grilled zucchini 150g","kind":"food","numbers":[],"amount":null,"other_amount":false}]}]}"""
            }
        }
        meal(meals)
        add(SWAP)
        assertEquals(listOf("grilled zucchini 150g"), meals.asked)
        assertTrue(shows("Left out: sweet\u00a0potatoes, cherry\u00a0tomatoes"))
        // Rice 23 g, turkey 2 g and zucchini 5 g.
        assertEquals(listOf("Grilled zucchini", "Brown rice", "Turkey breast"), approved(meals, 30).ingredients.map { it.name })
    }

    @Test
    fun halfOfYesterdaysHelpingIsNoneOfTheRecipe() {
        val typed = "half of yesterday's sweet potatoes"
        val meals = FakeMeals().apply { recipes = FakeMeals.cooked(today, now.state.zone) }
        // He had 26 g of the 104 g he made.
        meals.past = listOf(PastMeal("h", Meal("Roasted sweet potatoes", listOf(meals.dish("Roasted sweet potatoes").of(0.25)!!)), today.minusDays(1), "dinner"))
        claude = FakeClaude().apply {
            answers = { sent ->
                assertEquals("it is sent the recipe too", "Roasted sweet potatoes", sent.getJSONArray("recipes").getJSONObject(0).getString("name"))
                """{"mealtime":null,"parts":[{"words":"$typed","kind":"past_meal","numbers":[${sent.last().getInt("number")}],"amount":{"words":"half","counts":"share"},"other_amount":false,"left_out":[],"swaps":[]}]}"""
            }
        }
        meal(meals)
        add(typed)
        assertTrue(shows("1/8 of the recipe, 1/2 of yesterday’s"))
        approved(meals, 13)
    }

    @Test
    fun aShareOfAMealOfWhichNoFoodIsLeftIsNotFound() {
        val typed = "half of yesterday's pasta, but rice instead"
        val meals = FakeMeals().apply { past = listOf(PastMeal("p", Meal("Pasta", listOf(Ingredient("Pasta", "200 g", 200.0, Macros(300, 60, 10, 2)))), today.minusDays(1), "dinner")) }
        claude = FakeClaude().apply {
            answers = { sent ->
                """{"mealtime":null,"parts":[{"words":"$typed","kind":"past_meal","numbers":[1],"amount":{"words":"half","counts":"share"},"other_amount":false,"left_out":[],
                "swaps":[{"food":${sent.food("Pasta")},"words":"rice","kind":"food","numbers":[],"amount":null,"other_amount":false}]}]}"""
            }
        }
        meal(meals)
        add(typed)
        assertTrue(shows("Half of yesterday's pasta, but rice instead") && shows("Not found. Tap to fix"))
        dark("Save")
        assertTrue("the rice is not estimated without his half", meals.asked.isEmpty())
    }

    @Test
    fun aSwapForARecipeOfHisHasTheRecipesFigures() {
        val typed = "same lunch as yesterday, 1/4 of the sweet potatoes I made instead of rice"
        val meals = kitchen { it.said(typed, swaps = mapOf("Brown rice" to Said.Cooked("1/4 of the sweet potatoes I made", dish("Roasted sweet potatoes"), false, Much("1/4", Counts.Share)))) }
        add(typed)
        assertTrue(shows("1/4 of the recipe, cooked yesterday") && shows("Left out: brown\u00a0rice"))
        // Sweet potatoes 26 g, the recipe's 26 g, turkey 2 g and tomatoes 2 g.
        approved(meals, 56)
        assertTrue("and no estimate", meals.asked.isEmpty())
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
    fun theRecipeAndAHelpingOfItAreToldApart() {
        val meals = kitchen { Said.Food("") }
        meals.past = listOf(PastMeal("h", Meal("Roasted sweet potatoes", listOf(meals.dish("Roasted sweet potatoes").of(0.25)!!)), today.minusDays(1), "dinner")) + meals.past
        reopen()
        claude!!.parts = { listOf(Said.Cooked("1/4 of the roasted sweet potatoes", meals.dish("Roasted sweet potatoes"), false, Much("1/4", Counts.Share))) }
        add("1/4 of the roasted sweet potatoes")
        // A quarter of the 104 g he made.
        assertTrue(shows("1/4 of the recipe, cooked yesterday") && shows("Save, use 26 g"))
        assertEquals("Claude has both to pick from", listOf("Roasted sweet potatoes", "Roasted sweet potatoes"), listOf(claude!!.given.first().meal.name, claude!!.givenRecipes.whole.first().name))
        claude!!.parts = { listOf(it.first().said("half of yesterday's sweet potatoes", Much("half", Counts.Share))) }
        tap("Edit")
        add("half of yesterday's sweet potatoes")
        // Half of the 26 g he had.
        assertTrue(shows("1/8 of the recipe, 1/2 of yesterday’s") && shows("Save, use 13 g"))
    }

    @Test
    fun recipesThatCouldNotBeReadStopTheCall() {
        val typed = "1/4 of the roasted sweet potatoes"
        val meals = FakeMeals().apply { past = FakeMeals.lunches(today); recipes = FakeMeals.cooked(today, now.state.zone); recipesFailure = MealFailure.CantReach }
        claude = FakeClaude().apply { parts = { listOf(Said.Cooked(typed, meals.dish("Roasted sweet potatoes"), false, Much("1/4", Counts.Share))) } }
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
        claude!!.parts = { listOf(Said.Cooked(typed, meals.dish("Roasted sweet potatoes"), false, Much("1/4", Counts.Share))) }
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
        pick("Scrambled eggs")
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
        assertTrue("one cookie is left", rows("Chocolate chip cookie") == 1 && shows("Save, use 32 g"))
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
        for (figure in listOf("Whole milk", "Espresso", "151 calories", "13")) assertTrue(figure, has(figure))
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
        pick("100 g, saved food")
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
        assertTrue(shows("Whole milk") && shows("Espresso") && shows("Scrambled eggs") && shows("Save, use 15 g"))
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
        // Done on a food stands where Save comes.
        pick("Teriyaki sauce")
        tap("Done")
        tapAtOnce("Save, use 62 g")
        assertTrue(meals.saved.isEmpty())
        tap("Save, use 62 g")
        assertEquals("62", carbs())
    }

    @Test
    fun aSecondTapOnRemoveTakesNothingMore() {
        bowl()
        tap("White rice, cooked")
        stand()
        val remove = rule.onNode(hasText("Remove") and hasClickAction()).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnIdle { remove(); remove() }
        assertTrue(shows("Save, use 17 g") && has("Grilled chicken thigh"))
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
        pick("Teriyaki sauce")
        field("Carbs").performTextReplacement("14")
        tap("Done")
        pick("Steamed broccoli")
        tap("Remove")
        assertTrue("his figure is no estimate", !has("unsure") && !has("2 tbsp, estimated"))
        tap("Save, use 59 g")
        assertEquals(listOf(Macros(205, 45, 4, 0), Macros(210, 0, 26, 11), Macros(48, 14, 2, 0)), meals.saved.single().first.ingredients.map { it.macros })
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
        tap("White rice, cooked")
        field("Carbs").performTextReplacement("60")
        field("Amount").performTextInputSelection(TextRange(0))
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
        rule.onNodeWithText("Teriyaki sauce", substring = true).assertIsNotEnabled()
        rule.onNodeWithText(MORE).assertDoesNotExist()
        rule.onNodeWithText("Edit").assertDoesNotExist()
        meals.failure = null
        now.recorded = { false }
        tap("Try again")
        assertEquals(1, meals.saved.toSet().size)
        assertEquals(1, meals.diary.size)
        assertEquals("62", carbs())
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
        assertTrue(!has("White rice"))
        add("a cookie")
        tap("Save, use 28 g")
        assertEquals("28", carbs())
        assertEquals(listOf(FakeMeals.COOKIE.ingredients), meals.diary.map { it.first.ingredients })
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
        assertTrue(shows("Saved") && has(" · " + clock().name) && !has("Save, ") && !shows("Next"))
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
        assertTrue("he is looking at it again", has("Meal not saved") && has("White rice"))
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
        tap("Log")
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
            tap("Log")
            close()
            assertEquals("$outcome", outcome == Outcome.NOT_LOGGED, listed())
            if (outcome != Outcome.NOT_LOGGED) again()
        }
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
        assertTrue(shows("Lunch again") || shows("Breakfast again"))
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
        assertTrue(has("Whole milk") && has("White rice") && shows("Save"))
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
        const val BOX = "Type what you’re eating"
        const val MORE = "Type anything else"
        const val SAME_AND_EGGS = "same as lunch yesterday and two eggs"
        val QUINOA = Meal("Quinoa", listOf(Ingredient("Quinoa", "1 cup", 185.0, Macros(222, 39, 8, 4))))
        const val SWAP = "Same lunch as yesterday, no tomatoes. Swap sweet potatoes for grilled zucchini 150g"
    }
}
