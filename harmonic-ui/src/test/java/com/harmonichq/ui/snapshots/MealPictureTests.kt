package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Said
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

    @Test fun open() = picture("open") { meal() }
    @Test fun empty() = picture("empty") { tap("Meal") }
    @Test fun unread() = picture("unread") { meals.pastFailure = MealFailure.CantReach; tap("Meal") }
    @Test fun latte() = picture("latte", "Log carbs") { addLatte() }
    @Test fun more() = picture("more") { addLatte(); tapBox() }
    @Test fun both() = picture("both") { addLatte(); tapBox(); pick("Oatmeal with Banana") }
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
    @Test fun mixed() = picture("mixed") { addEggs(); scan(Scan.Code(FakeMeals.BAR_CODE)) }
    @Test fun row() = picture("row") { addEggs(); scan(Scan.Code(FakeMeals.BAR_CODE)); pick("Oat crunch bar") }
    @Test fun label() = picture("label") { tap("Meal"); scan(Scan.Code(FakeMeals.BITES_CODE)); pick("Granola bites") }
    @Test fun noAmount() = picture("noAmount") { tap("Meal"); scan(Scan.Code(FakeMeals.OATS_CODE)); pick("Rolled oats") }
    @Test fun notfound() = picture("notfound") { tap("Meal"); scan(Scan.Code(FakeMeals.NOBODYS_CODE)); pick("Barcode ") }
    @Test fun fix() = picture("fix") { addLatte(); pick("Whole milk"); rule.mainClock.advanceTimeBy(600); field("Amount").performTextReplacement("120") }
    @Test fun own() = picture("own") { tap("Meal"); type("Protein shake"); tap("Enter figures") }
    @Test fun pie() = picture("pie") { addLatte(); noAnswer(); pick("a slice of my mom's pie") }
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
    @Test fun half() = picture("half", null) { evening(otherAmount = true); add("half of yesterday's lunch"); pick("White rice, cooked") }
    @Test fun halfRows() = picture("halfRows", null) { evening(otherAmount = true); add("half of yesterday's lunch") }
    @Test fun pastNotFound() = picture("pastNotFound", null) { evening(); claude!!.parts = { listOf(Said.NotFound("same as brunch last week")) }; add("same as brunch last week") }
    @Test fun many() = picture("many") { tap("Meal"); meals.meal = FakeMeals.DINNER; add("dinner") }
    @Test fun saving() = picture("saving") { addLatte(); meals.hold = CompletableDeferred(); tap("Save, use 13 g") }
    @Test fun unsaved() = picture("unsaved") { addLatte(); meals.failure = MealFailure.CantReach; tap("Save, use 13 g") }
    // From Now, at 8:10, over the reading that stands in every picture here.
    @Test fun saved() = picture("saved", null) { threeFoods(); tap("Save") }
    @Test fun savedlatte() = picture("savedlatte", null) { addLatte(); tap("Save") }
    @Test fun savedchecking() = picture("savedchecking", null) { addLatte(); tap("Save"); now.recordedHold = CompletableDeferred(); tap("Bolus") }
    @Test fun savednobolus() = picture("savednobolus", null) { addLatte(); tap("Save"); now.state = now.state.copy(bolusAllowed = false) }
    @Test fun saveduse() = picture("saveduse", "Log carbs") { putAway(); pick("Saved, carbs not used") }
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
    private fun tapBox() {
        box().performClick()
        rule.waitForIdle()
    }

    private fun box() = rule.onNodeWithContentDescription("Add food")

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
        pick("Milk Coffee")
    }

    private fun type(words: String) {
        box().performTextInput(words)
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
        tap("Enter figures")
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

    /** Over Bolus or Log carbs, at the afternoon every other picture has; from Now, with no [panel], at 8:10, or at 18:10 with Claude. */
    private fun picture(name: String, panel: String? = "Bolus", steps: () -> Unit) {
        claude = FakeClaude().takeIf { name in WITH_CLAUDE }
        if (panel == null) now.state = now.state.let { s -> (s.nowMs - (if (claude == null) at(8, 10) else at(18, 10))).let { back -> s.copy(nowMs = s.nowMs - back, readings = s.readings.map { it.copy(timeMs = it.timeMs - back) }, boluses = emptyList(), basal = s.basal.map { it.copy(timeMs = it.timeMs - back) }) } }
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
    private fun evening(otherAmount: Boolean = false) {
        claude!!.mealtime = Mealtime.Dinner
        claude!!.parts = { past -> listOf(Said.Eaten("lunch yesterday", listOf(past.first { it.type == "lunch" }), otherAmount)) }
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
        rule.picture(path)
    }

    private companion object {
        const val SAME = "dinner today was the same as lunch yesterday"
        val WITH_CLAUDE = setOf("same", "looking", "sameadded", "noclaude", "claudepanel", "half", "halfRows", "pastNotFound")
    }
}
