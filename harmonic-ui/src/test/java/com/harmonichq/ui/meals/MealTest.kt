package com.harmonichq.ui.meals

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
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
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.PastMeal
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
import java.time.LocalTime

/** Meal (#419), driven as he would use it, against a fake SparkyFitness and a fake pump. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class MealTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = FakeNow(inRange())
    private val scanner = FakeScanner()
    private val today get() = Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalDate()

    private fun open(meals: MealLink?, panel: String = "Bolus") {
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = meals, scanner = scanner) }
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

    private fun tapAtOnce(words: String) = rule.onNode(hasText(words) and hasClickAction()).performClick()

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
    private fun box() = rule.onNodeWithContentDescription("Add food")
    private fun dark(button: String) = rule.onNode(hasText(button) and hasClickAction()).assertIsNotEnabled()

    private fun type(words: String) {
        box().performTextReplacement(words)
        stand()
    }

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
        tap("Enter figures")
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
        pick("Milk Coffee")
        add("two scrambled eggs")
        enter("Protein shake", 160, 9, 30, 2)
        // 13 + 2 + 9, and the calories 151 + 180 + 160.
        for (figure in listOf("24", "491")) assertTrue(figure, shows(figure))
        assertTrue(has("240 g · Breakfast yesterday") && has("2 large · Estimated"))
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
        // Every figure of every food, and the meal's.
        for (figure in listOf("518", "62", "36", "12", "205", "45", "210", "26", "11", "48", "9", "55")) assertTrue(figure, shows(figure))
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
        pick("Milk Coffee")
        rule.onNodeWithContentDescription("Name").assertDoesNotExist()
        tapTitle("Milk Coffee")
        rule.onNodeWithContentDescription("Name").performTextReplacement("Morning coffee")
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
        pick("Milk Coffee")
        add("a cookie")
        assertTrue(shows("Estimating"))
        // The latte's own figures are there; what the whole adds up to is not known.
        assertEquals(4, rule.onAllNodesWithText("–").fetchSemanticsNodes().size)
        dark("Save")
        meals.meal = FakeMeals.COOKIE
        rule.runOnIdle { meals.hold!!.complete(Unit) }
        assertTrue(!shows("Estimating") && shows("Save, use 41 g"))
    }

    @Test
    fun aRowWithNoAnswerSaysWhyAndIsNeverTakenAsZero() {
        val meals = eaten().apply { failure = MealFailure.NoModel }
        meal(meals)
        pick("Milk Coffee")
        add("a cookie")
        assertTrue(has("a cookie"))
        assertTrue(has("No AI provider set up in SparkyFitness") && rule.onAllNodesWithText("–").fetchSemanticsNodes().size == 4)
        dark("Save")
        pick("a cookie")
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
        pick("a cookie")
        meals.failure = null
        meals.meal = FakeMeals.COOKIE
        tap("Try again")
        assertTrue(shows("Save, use 28 g"))
        meals.failure = MealFailure.CantReach
        add("pie")
        pick("pie")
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
        pick("Milk Coffee")
        add("a cookie")
        pick("a cookie")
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
        val before = meals.hold!!
        meals.hold = CompletableDeferred()
        add("a cookie")
        rule.runOnIdle { before.complete(Unit) }
        assertTrue("its own answer is still to come", shows("Estimating") && !has("White rice"))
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
    fun aScannedProductIsCorrectedAndSavedWithTheRestInBolus() = scanned("Bolus")

    @Test
    fun aScannedProductIsCorrectedAndSavedWithTheRestInLogCarbs() = scanned("Log carbs")

    private fun scanned(panel: String) {
        val meals = eaten()
        meal(meals, panel)
        pick("Milk Coffee")
        scan(FakeMeals.BAR_CODE)
        assertTrue(shows("Oat crunch bar") && shows("1 bar, 40 g") && shows("29") && shows("Save, use 42 g"))
        pick("Oat crunch bar")
        assertTrue("Amount says it", typedIn("Amount") == "1" && !shows("1 bar, 40 g"))
        field("Amount").performTextReplacement("2")
        assertEquals("58", typedIn("Carbs"))
        tap("Done")
        assertTrue(shows("2 bar, 80 g"))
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
        (barcodes + words).forEach(::add)
        assertEquals(barcodes, meals.lookedUp)
        assertEquals(words, meals.asked)
    }

    @Test
    fun saveIsDarkForAProductWithSomethingNotListed() {
        val meals = eaten()
        meal(meals)
        pick("Milk Coffee")
        for ((digits, why) in listOf(FakeMeals.BITES_CODE to "No carbs listed", FakeMeals.OATS_CODE to "No amount", FakeMeals.NOBODYS_CODE to "Not found")) {
            scan(digits)
            assertTrue(why, shows(why))
            assertEquals(4, rule.onAllNodesWithText("–").fetchSemanticsNodes().size)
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
        assertTrue(shows("40 g"))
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
        pick("Milk Coffee")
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
        assertTrue(shows("Save, use 29 g"))
        assertEquals(List(2) { FakeMeals.BAR_CODE }, meals.lookedUp)
    }

    @Test
    fun aScanAnsweredAfterItsRowIsGoneAddsNothing() {
        val meals = eaten().apply { hold = CompletableDeferred() }
        meal(meals)
        pick("Milk Coffee")
        scan(FakeMeals.BAR_CODE)
        assertTrue(shows("Looking up barcode"))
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
        scan(Scan.NotReady)
        scan(FakeMeals.BITES_CODE)
        assertTrue(shows("Granola bites") && !shows("Scanner not ready"))
        assertEquals(3, scanner.opened)
    }

    // The list

    private fun order(vararg names: String) = names.map { rule.onAllNodesWithText(it).fetchSemanticsNodes().first().boundsInRoot.top }.let { assertEquals(names.toList().toString(), it.sorted(), it) }

    @Test
    fun whatHeEatsMostAtThisHourIsFirst() {
        meal(eaten(), time = LocalTime.of(8, 10))
        // The latte twice around 8, the oatmeal once; then the last eaten.
        order("Milk Coffee", "Oatmeal with Banana", "Chicken Rice Bowl", "Turkey Sandwich", "Spaghetti Bolognese")
        assertEquals("the latte is there once", 1, rule.onAllNodesWithText("Milk Coffee").fetchSemanticsNodes().size)
    }

    @Test
    fun atAnotherHourAnotherMealIsFirst() {
        meal(eaten(), time = LocalTime.of(20, 0))
        order("Spaghetti Bolognese", "Milk Coffee", "Chicken Rice Bowl", "Turkey Sandwich", "Oatmeal with Banana")
    }

    @Test
    fun aroundMidnightTheHoursWrap() {
        val snack = PastMeal("p7", FakeMeals.COOKIE, today.minusDays(12), "snacks", LocalTime.of(23, 30))
        val untimed = PastMeal("p8", FakeMeals.BANANA, today.minusDays(11), "snacks")
        val meals = eaten().apply { past = past + untimed + snack }
        meal(meals, time = LocalTime.of(0, 30))
        order("Chocolate Chip Cookie", "Milk Coffee", "Spaghetti Bolognese", "Banana")
    }

    @Test
    fun aMealEatenBeforeIsFoundByHisWordsOrWhenHeAteItAndNothingIsEstimated() {
        val meals = eaten()
        meal(meals, "Log carbs")
        type("lunch yesterday")
        assertTrue(has("Chicken Rice Bowl") && !has("Milk Coffee") && !has("Turkey Sandwich"))
        type("iced latte")
        assertTrue(has("Milk Coffee") && has("Breakfast yesterday · iced latte") && !has("Chicken Rice Bowl"))
        pick("Milk Coffee")
        for (figure in listOf("Whole milk", "Espresso", "146", "151", "13")) assertTrue(figure, has(figure))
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
        pick("Saved food · 100 g")
        pick("100 g")
        field("Amount").performTextReplacement("250")
        tap("Done")
        assertTrue(has("250 g"))
        tap("Save, use 18 g")
        assertEquals(Macros(120, 18, 3, 5), meals.saved.single().first.total)
        assertTrue(meals.asked.isEmpty())
    }

    @Test
    fun aTapInTheBoxShowsTheListAgainAndBackTheRows() {
        meal(eaten())
        pick("Milk Coffee")
        box().performClick()
        assertTrue(shows("Enter figures") && shows("Turkey Sandwich") && !has("Breakfast yesterday"))
        back()
        assertTrue(shows("Save, use 13 g"))
        back()
        assertEquals("", carbs())
        // His rows wait where he left them.
        tap("Meal")
        assertTrue(shows("Save, use 13 g"))
    }

    @Test
    fun aRowThatMovedUnderHisFingerIsNotPicked() {
        val meals = eaten().apply { holdLists = CompletableDeferred() }
        meal(meals)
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
        assertTrue(!shows("SparkyFitness took too long") && has("Milk Coffee"))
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
        tap("Enter figures")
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
        assertTrue("his figure is no estimate", !has("Unsure") && !has("2 tbsp · Estimated"))
        tap("Save, use 59 g")
        assertEquals(listOf(Macros(205, 45, 4, 0), Macros(210, 0, 26, 11), Macros(48, 14, 2, 0)), meals.saved.single().first.ingredients.map { it.macros })
        assertEquals("59", carbs())
    }

    @Test
    fun aFoodHeRenamesIsSavedUnderHisName() {
        val meals = eaten()
        meal(meals)
        pick("Milk Coffee")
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
        pick("Milk Coffee")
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
        pick("Milk Coffee")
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
        rule.onNodeWithContentDescription("Add food").assertDoesNotExist()
        meals.failure = null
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
        tap("Try again")
        assertEquals("62", carbs())
        assertEquals("not a second time", 1, meals.saved.size)
        assertEquals(1, meals.diary.size)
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
        assertTrue(shows("Saved in SparkyFitness") && has(clock().name + " · ") && !has("Save, ") && !shows("Next"))
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
        tap("Done")
        assertTrue("another can be started", !shows("Saved in SparkyFitness"))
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
        stand()
        val add = rule.onNode(hasText("Milk Coffee", substring = true) and hasClickAction()).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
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
