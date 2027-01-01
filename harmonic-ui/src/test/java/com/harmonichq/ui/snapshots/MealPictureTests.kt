package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.FoodOf
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Looked
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Much
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Said
import com.harmonichq.meals.Swap
import com.harmonichq.ui.food.FakeFood
import com.harmonichq.ui.meals.ClaudeAccount
import com.harmonichq.ui.meals.FakeClaude
import com.harmonichq.ui.meals.FakeMeals
import com.harmonichq.ui.meals.FakeScanner
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.meals.Scan
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.day
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import java.io.File
import java.time.Instant
import java.time.LocalTime
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Meal (#419) in the states docs/design/meal.md lists, as far as it is built. Every food and figure is made up. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class MealPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val meals = FakeMeals()
    private val scanner = FakeScanner()
    private var claude: FakeClaude? = null

    // As the page draws them, from Now at 12:24: each has the name of its drawing in mockups/now.
    @Test fun mp1() = page("mp1-open") {}
    @Test fun mp2() = page("mp2-type") { type(SWAP) }
    @Test fun mp3() = page("mp3-result") { swap() }
    @Test fun mp4() = page("mp4-share") { type("roasted"); tap("Roasted sweet potatoes"); tap("1/4") }
    @Test fun mp4Again() = page("mp4-again") { type("roasted"); tap("Roasted sweet potatoes"); tap("1/4"); tap("Add"); pick("1/4 of the recipe") }
    /** With the day's calories over the table, beside when he ate. */
    @Test fun over() {
        meals.days[Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalDate()] = FakeFood.OVER
        page("over") { swap() }
    }
    @Test fun swiping() = page("swiping") { swap(); rule.onNodeWithText("Brown rice").performTouchInput { down(centerRight); moveBy(Offset(-220f, 0f)) } }
    @Test fun swipedOff() = page("swiped-off") { swap(); rule.onNodeWithText("Brown rice").performTouchInput { swipeLeft() } }
    @Test fun shared() = page("shared") { type("roasted"); tap("Roasted sweet potatoes"); tap("1/4"); tap("Add") }
    @Test fun mp5() = page("mp5-scan") {
        scan(Scan.Code(FakeMeals.BREAD_CODE)); tap("2"); tap("Add")
        addEach("12g mayo, 4oz turkey breast, 1oz cheddar", food("Turkey breast", "4 oz", 118, 2, 24, 1), food("Cheddar", "1 oz", 115, 1, 7, 9), food("Mayonnaise", "12 g", 82, 0, 0, 9))
    }
    @Test fun mp6() = page("mp6-find") { type("sweet") }
    @Test fun mp7() = page("mp7-notfound") { notFound() }
    @Test fun mp8() = page("mp8-fix") { notFound(); pick("Not found") }
    @Test fun mp9() = page("mp9-waiting") { meals.hold = CompletableDeferred(); add(PLUS) }
    @Test fun mp10() = page("mp10-food") { swap(); pick("0.5 cup") }
    @Test fun mp11() = page("mp11-name") { swap(); pick(", grilled zucchini") }
    @Test fun mp12() = page("mp12-servings") { type("lentil"); tap("Lentil soup"); tap("1") }
    @Test fun mp13() = page("mp13-long") { addEach("Tacos, beans, rice, chips and guac, and a beer", *FakeMeals.TACOS.ingredients.toTypedArray()) }
    @Test fun mp14() = page("mp14-saved") { swap(); tap("Save") }
    @Test fun mp15() = page("mp15-unfinished") { swap(); close(); tap("Meal") }
    @Test fun mp16() = page("mp16-unused") { swap(); tap("Save"); tap("Done"); tap("Meal") }
    @Test fun mp18() = page("mp18-more") { swap(); tap(MORE) }
    @Test fun mp19() = page("mp19-scanned") { scan(Scan.Code(FakeMeals.BREAD_CODE)) }
    @Test fun mp20() = page("mp20-other") { type("roasted"); tap("Roasted sweet potatoes"); tap("Other"); rule.onNodeWithContentDescription("Other").performTextInput("1/6") }
    @Test fun mp21() = page("mp21-frombolus", "Bolus") { swap() }
    @Test fun sentences() = page("sentences") { add(PLUS); claude!!.parts = { listOf(Said.Food("a cookie", "cookie")) }; meals.meal = FakeMeals.COOKIE; add("a cookie") }
    @Test fun mr1() = page("mr1-looking") { claude!!.hold = CompletableDeferred(); sandwich() }
    @Test fun mr2() = page("mr2-estimating") { meals.hold = CompletableDeferred(); sandwich() }
    @Test fun mr3() = page("mr3-rows") { sandwich() }
    @Test fun mr4() = page("mr4-parts") { sandwich(); pick("4 ingredients") }
    @Test fun mr5() = page("mr5-part") { sandwich(); pick("4 ingredients"); pick("Sourdough bread") }
    @Test fun mr6() = page("mr6-mixed") { meals.hold = CompletableDeferred(); add(PLUS) }

    @Test fun mq1() = page("mq1-share") { sandwich(); pick("4 ingredients") }
    @Test fun mq2() = page("mq2-half") { sandwich(); pick("4 ingredients"); tap("1/2") }
    @Test fun mq3() = page("mq3-earlier") {
        sandwich(); pick("4 ingredients"); tap("1/2"); tap("Done")
        pick("Eaten"); tap("AM"); rule.onNodeWithContentDescription("11 o'clock").performClick(); tap("OK")
    }
    @Test fun mq4() = page("mq4-saved-food") { meals.foods = listOf(FakeMeals.OAT_MILK.copy(name = "Oat Drink")); type("oat d"); pick("Saved food") }

    @Test fun mv1() = page("mv1-wait") { claude!!.holdLook = CompletableDeferred(); fryAndTacos(found = null) }
    @Test fun mv2() = page("mv2-done") { fryAndTacos() }
    @Test fun mv3() = page("mv3-from-web") { fryAndTacos(); pick("web estimate"); rule.onNode(hasText("Baja fish taco", substring = true)).performScrollTo() }
    @Test fun mv4() = page("mv4-listed") { fryAndTacos(); pick("from FatSecret") }
    @Test fun mv5() = page("mv5-next-time") { claude!!.parts = { listOf(Said.Saved(TACOS, FakeMeals.FISH_TACOS.food.copy(portion = "3 tacos"), Much(3.0, Much.Counts.Measure, "tacos"))) }; add(TACOS) }
    @Test fun mv6() = page("mv6-nothing") { noTacos() }
    @Test fun mv7() = page("mv7-nothing-tapped") { noTacos(); pick("Nothing found") }

    @Test fun mx1() = page("mx1-row") { fryAndTacos(FakeMeals.WHICH_TACOS) }
    @Test fun mx2() = page("mx2-which") { fryAndTacos(FakeMeals.WHICH_TACOS); pick("2 dishes fit") }
    @Test fun mx3() = page("mx3-size") {
        claude!!.finds["fries"] = Looked.Which(listOf(dish("Side fries", "1 side", 280, 36), dish("Large fries", "1 large", 620, 78)), bySize = true)
        claude!!.parts = { listOf(Said.Food("Burger Barn fries", "fries", "Burger Barn")) }
        add("Burger Barn fries")
        pick("Which size?")
    }
    @Test fun mx5() = page("mx5-three") {
        fryAndTacos(Looked.Which(listOf(
            dish("Chipotle fish taco plate with cilantro rice and beans", "1 plate", 1890, 96, "Black beans, corn, avocado"), dish("Grilled fish tacos", "3 tacos", 520, 24, "Peppers, onion, no rice"), dish("Kids fish tacos", "1 small plate", 410, 47, "Rice, cheese"),
        ), bySize = false)); pick("3 dishes fit")
    }

    private fun dish(name: String, portion: String, calories: Int, carbs: Int, about: String = "") = Looked.Web(food(name, portion, calories, carbs, 10, 10), emptyList(), about)

    private fun page(name: String, panel: String? = null, steps: () -> Unit) = picture(name, panel) {
        val today = Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalDate()
        meals.past = FakeMeals.lunches(today)
        meals.recipes = FakeMeals.cooked(today, now.state.zone)
        for (words in listOf("150g grilled zucchini", "grilled zucchini 150g")) meals.estimates[words] = FakeMeals.ZUCCHINI
        claude!!.parts = { past -> listOf(Said.Eaten("same lunch as yesterday", listOf(past.first())), Said.Food("150g grilled zucchini", "grilled zucchini")) }
        tap("Meal")
        steps()
    }

    private fun food(name: String, portion: String, calories: Int, carbs: Int, protein: Int, fat: Int) = Ingredient(name, portion, 100.0, Macros(calories, carbs, protein, fat))

    /** His own sentence: tomatoes left out, and zucchini for the sweet potatoes. */
    private fun swap() {
        claude!!.parts = { past ->
            // The page draws the rice first.
            val lunch = past.first().let { it.copy(meal = it.meal.copy(ingredients = it.meal.ingredients.sortedBy { food -> food.name != "Brown rice" })) }
            val foods = lunch.meal.ingredients.mapIndexed { i, food -> food.name to FoodOf(lunch, i) }.toMap()
            listOf(Said.Eaten(SWAP, listOf(lunch), leftOut = setOf(foods.getValue("Cherry tomatoes")), swaps = listOf(Swap(foods.getValue("Sweet potatoes"), Said.Food("grilled zucchini 150g", "grilled zucchini")))))
        }
        add(SWAP)
    }

    /** A chain's fry, which a database lists, and the tacos of a restaurant that publishes no figures (#456). */
    private fun fryAndTacos(found: Looked? = FakeMeals.FISH_TACOS) {
        claude!!.finds["medium fry"] = FakeMeals.FRY
        found?.let { claude!!.finds["fish tacos"] = it }
        claude!!.parts = { listOf(Said.Food("medium fry", "medium fry", "Burger Barn"), Said.Food("the fish tacos", "fish tacos", "Casa Luna")) }
        add("Burger Barn medium fry, and the fish tacos from Casa Luna")
    }

    private fun noTacos() {
        claude!!.parts = { listOf(Said.Food(TACOS, "fish tacos", "Casa Luna")) }
        add(TACOS)
    }

    /** A sandwich he describes, and an apple. */
    private fun sandwich() {
        meals.estimates["a turkey sandwich with cheddar and mayo"] = Meal("Turkey sandwich", listOf(
            food("Sourdough bread", "2 slices", 220, 42, 8, 2), food("Turkey breast", "4 oz", 118, 2, 24, 1), food("Cheddar", "1 oz", 115, 1, 7, 9), food("Mayonnaise", "1 tbsp", 94, 0, 0, 10),
        ))
        meals.estimates["an apple"] = Meal("Apple", listOf(food("Apple", "1 medium", 95, 25, 0, 0)))
        claude!!.parts = { listOf(Said.Food("a turkey sandwich with cheddar and mayo", "turkey sandwich"), Said.Food("an apple", "apple")) }
        add("A turkey sandwich with cheddar and mayo, and an apple")
    }

    /** [words] that name each of [foods], and what they are estimated as. */
    private fun addEach(words: String, vararg foods: Ingredient) {
        for (it in foods) meals.estimates[it.name] = Meal(it.name, listOf(it))
        claude!!.parts = { foods.map { Said.Food(it.name) } }
        add(words)
    }

    private fun notFound() {
        claude!!.parts = { past -> listOf(Said.Eaten("same lunch as yesterday", listOf(past.first())), Said.NotFound("banana bread from Sunday")) }
        add("Same lunch as yesterday, plus a slice of the banana bread from Sunday")
    }

    // The states it does not draw.
    @Test fun open() = picture("open") { meal() }
    @Test fun empty() = picture("empty") { tap("Meal") }
    @Test fun unread() = picture("unread") { meals.pastFailure = MealFailure.CantReach; tap("Meal") }
    @Test fun latte() = picture("latte", "Log carbs") { addLatte() }
    @Test fun both() = picture("both") { addLatte(); had("Oatmeal with Banana") }
    @Test fun type() = picture("type") { tap("Meal"); type("two scrambled eggs and a banana") }
    @Test fun ice() = picture("ice") { meal(); type("mil") }
    @Test fun estimating() = picture("wait") { tap("Meal"); meals.hold = CompletableDeferred(); add("two scrambled eggs and a banana") }
    @Test fun eggs() = picture("eggs") { addEggs() }
    @Test fun scannerNotReady() = picture("scannerNotReady") { meal(); scan(Scan.NotReady) }
    @Test fun bar() = picture("bar") {
        tap("Meal")
        val estimating = CompletableDeferred<Unit>()
        meals.hold = estimating
        add("two scrambled eggs and a banana")
        meals.hold = null
        scan(Scan.Code(FakeMeals.BAR_CODE))
    }
    @Test fun lookingUp() = picture("lookingUp") { addLatte(); meals.hold = CompletableDeferred(); scan(Scan.Code(FakeMeals.BAR_CODE)) }
    @Test fun mixed() = picture("mixed") { addEggs(); scan(Scan.Code(FakeMeals.BAR_CODE)); tap("1"); tap("Add") }
    @Test fun row() = picture("row") { addEggs(); scan(Scan.Code(FakeMeals.BAR_CODE)); tap("1"); tap("Add"); pick("Oat crunch bar") }
    @Test fun label() = picture("label") { tap("Meal"); scan(Scan.Code(FakeMeals.BITES_CODE)); pick("Granola bites") }
    @Test fun noAmount() = picture("noAmount") { tap("Meal"); scan(Scan.Code(FakeMeals.OATS_CODE)); pick("Rolled oats") }
    @Test fun notfound() = picture("notfound") { tap("Meal"); scan(Scan.Code(FakeMeals.NOBODYS_CODE)); pick("Barcode ") }
    @Test fun fix() = picture("fix") { addLatte(); pick("Whole milk"); rule.mainClock.advanceTimeBy(600); field("Amount").performTextReplacement("120") }
    @Test fun own() = picture("own") { tap("Meal"); type("Protein shake"); tap("Enter numbers") }
    @Test fun pie() = picture("pie") { addLatte(); noAnswer(); pick("slice of my mom's pie") }
    @Test fun trouble() = picture("trouble") {
        tap("Meal")
        meals.meal = FakeMeals.EGGS
        add("two scrambled eggs")
        noAnswer()
        meals.failure = null
        for (code in listOf(FakeMeals.BITES_CODE, FakeMeals.OATS_CODE, FakeMeals.NOBODYS_CODE)) scan(Scan.Code(code))
    }
    // From Now, at 18:10: his words, which Claude looks for in his diary.
    @Test fun same() = picture("same", null) { evening(); type(SAME) }
    @Test fun looking() = picture("looking", null) { evening(); claude!!.hold = CompletableDeferred(); add(SAME) }
    @Test fun sameadded() = picture("sameadded", null) { evening(); add(SAME) }
    @Test fun noclaude() = picture("noclaude", null) { evening(); claude!!.failure = MealFailure.CantReachClaude; add(SAME) }
    @Test fun claudepanel() = picture("claudepanel", null) { evening(); claude!!.failure = MealFailure.CantReachClaude; add(SAME); pick("Can't reach Claude") }
    @Test fun half() = picture("half", null) { evening(CUP); add("half of yesterday's lunch"); pick("White rice, cooked") }
    @Test fun halfRows() = picture("halfRows", null) { evening(CUP); add("half of yesterday's lunch") }
    @Test fun pastNotFound() = picture("pastNotFound", null) { evening(); claude!!.parts = { listOf(Said.NotFound("same as brunch last week")) }; add("same as brunch last week") }
    @Test fun many() = picture("many") { tap("Meal"); addEach("dinner", *FakeMeals.DINNER.ingredients.toTypedArray()) }
    @Test fun saving() = picture("saving") { addLatte(); meals.hold = CompletableDeferred(); tap("Save, use 13 g") }
    @Test fun unsaved() = picture("unsaved") { addLatte(); meals.failure = MealFailure.CantReach; tap("Save, use 13 g") }
    @Test fun unsavednow() = picture("unsavednow", null) { addLatte(); meals.failure = MealFailure.CantReach; tap("Save") }
    @Test fun unsavedused() = picture("unsavedused") { addLatte(); meals.failure = MealFailure.CantReach; tap("Save, use 13 g"); tap("Use 13 g") }
    // From Now, at 8:10, over the reading that stands in every picture here.
    @Test fun saved() = picture("saved", null) { threeFoods(); tap("Save") }
    @Test fun savedlatte() = picture("savedlatte", null) { addLatte(); tap("Save") }
    @Test fun savedchecking() = picture("savedchecking", null) { addLatte(); tap("Save"); now.recordedHold = CompletableDeferred(); tap("Bolus") }
    @Test fun savednobolus() = picture("savednobolus", null) { addLatte(); tap("Save"); now.state = now.state.copy(bolusAllowed = false) }
    @Test fun saveduse() = picture("saveduse", "Log carbs") { putAway(); pick("Saved ") }
    @Test fun bolusfulllatte() = picture("bolusfulllatte", null) { addLatte(); tap("Save"); tap("Bolus") }
    @Test fun logfulllatte() = picture("logfulllatte", null) { addLatte(); tap("Save"); tap("Log carbs") }
    @Test fun waiting() = picture("waiting", null) { addLatte(); tap("Save"); tap("Done"); tap("Meal") }
    @Test fun savedonly() = picture("savedonly", null) { addLatte(); now.recorded = { true }; tap("Save") }
    @Test fun reopened() = picture("reopened", null) { now.state = now.state.copy(nowMs = at(7, 20)); addLatte(); close(); now.state = now.state.copy(nowMs = at(8, 10)); tap("Meal") }
    @Test fun bolus() = picture("bolus") {}
    @Test fun log() = picture("log", "Log carbs") {}
    @Test fun frombolus() = picture("frombolus") { addLatte() }
    @Test fun second() = picture("second") {
        addLatte()
        tap("Save, use 13 g")
        tap("Meal")
        meals.meal = FakeMeals.COOKIE
        add("a cookie")
    }
    @Test fun typed() = picture("typed") { field("Carbs").performTextReplacement("30"); addLatte() }
    @Test fun settings() = settings("settings", MealAccount.Connected("food.example.com"), page = false)
    @Test fun settingsConnect() = settings("settingsConnect", MealAccount.NotConnected())
    @Test fun settingsRefused() = settings("settingsRefused", MealAccount.NotConnected("food.example.com", "API key refused"))
    @Test fun settingsConnected() = settings("settingsConnected", MealAccount.Connected("food.example.com"))

    /** A tap once what he reads has stood a moment. */
    private fun tap(words: String) {
        rule.mainClock.advanceTimeBy(600)
        rule.onAllNodes(hasText(words) and hasClickAction()).onLast().performClick()
        // What the tap changed is drawn only once the app is idle, and stands from then.
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(300)
    }

    private fun pick(name: String) {
        rule.mainClock.advanceTimeBy(600)
        rule.onNode(hasText(name, substring = true) and hasClickAction() and !hasSetTextAction()).performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(300)
    }

    private fun field(name: String) = rule.onNode(hasSetTextAction() and hasText(name))

    /** Meal, with what he has eaten before. */
    private fun meal() {
        meals.past = FakeMeals.eaten(Instant.ofEpochMilli(inRange().nowMs).atZone(inRange().zone).toLocalDate())
        meals.foods = listOf(FakeMeals.OAT_MILK)
        tap("Meal")
    }

    private fun scan(ends: Scan) {
        rule.mainClock.advanceTimeBy(600)
        scanner.next = ends
        rule.onNodeWithContentDescription("Barcode").performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(300)
    }

    private fun addLatte() {
        meal()
        had("Milk Coffee")
    }

    private fun had(name: String) {
        type(name)
        pick(name)
    }

    /** In the box, which the meal has only once he asks for it. */
    private fun type(words: String) {
        if (rule.onAllNodesWithContentDescription(BOX).fetchSemanticsNodes().isEmpty()) tap(MORE)
        rule.onNodeWithContentDescription(BOX).performTextInput(words)
        rule.mainClock.advanceTimeBy(600)
    }

    private fun add(words: String) {
        type(words)
        tap("Add")
    }

    private fun addEggs() {
        tap("Meal")
        meals.meal = Meal("Eggs and Banana", FakeMeals.EGGS.ingredients + FakeMeals.BANANA.ingredients.map { it.copy(unsure = true) })
        add("two scrambled eggs and a banana")
    }

    private fun noAnswer() {
        meals.failure = MealFailure.CantReach
        add("a slice of my mom's pie")
    }

    private fun threeFoods() {
        addEggs()
        type("Protein shake")
        tap("Enter numbers")
        listOf("Calories" to 160, "Carbs" to 9, "Protein" to 30, "Fat" to 2).forEach { (f, n) -> field(f).performTextReplacement("$n") }
        tap("Done")
    }

    /** A meal whose carbs went into the panel, which was closed with no Deliver or Log; Meal is open from that panel again. */
    private fun putAway() {
        addLatte()
        tap("Save, use 13 g")
        close()
        tap("Log carbs")
        tap("Meal")
    }

    private fun close() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
    }

    private fun at(hour: Int, minute: Int) = Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).with(LocalTime.of(hour, minute)).toInstant().toEpochMilli()

    private val now = FakeNow(inRange().copy(readings = day(212))).apply { recorded = { false } }

    /** Over Bolus or Log carbs, at the afternoon every other picture has; from Now, with no [panel], at 8:10, or at 18:10 with Claude; one the page draws at 12:24. */
    private fun picture(name: String, panel: String? = "Bolus", steps: () -> Unit) {
        val drawn = name.startsWith("mp") || name.startsWith("mr") || name.startsWith("mq") || name.startsWith("mv") || name.startsWith("mx") || name in setOf("shared", "sentences", "swiping", "swiped-off", "over")
        claude = FakeClaude().takeIf { name in WITH_CLAUDE || drawn }
        if (panel == null || drawn) now.state = now.state.let { s -> (s.nowMs - (if (drawn) at(12, 24) else if (claude == null) at(8, 10) else at(18, 10))).let { back -> s.copy(nowMs = s.nowMs - back, readings = s.readings.map { it.copy(timeMs = it.timeMs - back) }, boluses = emptyList(), basal = s.basal.map { it.copy(timeMs = it.timeMs - back) }) } }
        rule.setContent { HarmonicApp(pump = FakePump(connected(onBoard = 0.8)), now = now, meals = meals, scanner = scanner, claude = claude) }
        if (panel != null) tap(panel)
        // An answer still to come leaves its ring turning, which never settles.
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(600)
        steps()
        rule.mainClock.advanceTimeBy(600)
        shot(name)
    }

    @Test fun claude() = claude("claude", ClaudeAccount.NotConnected(), typed = "made-up-key")
    @Test fun claudeRefused() = claude("claudeRefused", ClaudeAccount.NotConnected("Claude refused the key"))
    @Test fun claudeon() = claude("claudeon", ClaudeAccount.Connected)
    @Test fun settingsClaude() = claude("settingsClaude", ClaudeAccount.NotConnected(), page = false)

    private fun claude(name: String, account: ClaudeAccount, typed: String? = null, page: Boolean = true) {
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = FakeNow(inRange()), meals = meals, claude = FakeClaude(account)) }
        rule.onNodeWithContentDescription("Settings").performClick()
        if (page) rule.onNodeWithText("Claude").performClick()
        if (typed != null) rule.onNodeWithContentDescription("API key").performTextInput(typed)
        shot(name)
    }

    /** Meal at dinner time, with Claude, which finds yesterday's lunch in what he types. */
    private fun evening(much: Much? = null) {
        claude!!.mealtime = Mealtime.Dinner
        claude!!.parts = { past -> listOf(Said.Eaten("lunch yesterday", listOf(past.first { it.type == "lunch" }), much)) }
        meal()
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
        rule.picture(path, asked = ASKED)
    }

    private companion object {
        const val TACOS = "Casa Luna fish tacos"
        const val BOX = "Type what you’re eating"
        const val MORE = "Type anything else"
        const val SWAP = "Same lunch as yesterday, no tomatoes. Swap sweet potatoes for grilled zucchini 150g"
        const val PLUS = "Same lunch as yesterday, plus 150g grilled zucchini"
        /** What docs/design/meal.md and meal-which.md have Meal ask and say in a sentence, and his own words on it. */
        val ASKED = Regex("How much of the whole recipe\\?|How much of it\\?|How many [a-z ]+\\?|Not found\\. Tap to fix|Not found in your meals or recipes\\. Fill in the numbers, or have it estimated\\.|Nothing found on the web\\. Fill in the numbers, or get a rough estimate with no sources\\.|Which (one|size)\\?(\\s[23] dishes fit)?|[A-Z][a-z, ]+\\. [0-9]+\u00a0[a-z\u00a0]+|Only the first time\\. Can take a few minutes\\.|(?i:([^.]+, )?(estimated|from FatSecret|saved food|as yesterday|scanned)\\.)|“?" + Regex.escape(SWAP) + "”?")
        /** Of several foods nobody can tell which it is of. */
        val CUP = Much(1.0, Much.Counts.Measure, "cup")
        const val SAME = "dinner today was the same as lunch yesterday"
        val WITH_CLAUDE = setOf("same", "looking", "sameadded", "noclaude", "claudepanel", "half", "halfRows", "pastNotFound", "many")
    }
}
