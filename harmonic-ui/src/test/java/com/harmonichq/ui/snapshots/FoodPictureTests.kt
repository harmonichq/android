package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.Burn
import com.harmonichq.meals.DayFood
import com.harmonichq.meals.MealFailure
import com.harmonichq.ui.day.Bolus
import com.harmonichq.ui.day.DAY_BODY
import com.harmonichq.ui.day.DayText
import com.harmonichq.ui.day.FakeDay
import com.harmonichq.ui.day.dayState
import com.harmonichq.ui.day.sunday
import com.harmonichq.ui.food.FakeFood
import com.harmonichq.ui.food.today
import com.harmonichq.ui.meals.FakeMeals
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Food (#431) as docs/design/food.md draws it: each has the name of its drawing in mockups/now. Every food and figure is made up. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class FoodPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = FakeNow(inRange())
    private val meals = FakeMeals()
    private val day = FakeDay(dayState())

    @Test fun fd10() = food("fd10-today")
    @Test fun fd22() = food("fd22-rings") { card() }
    @Test fun fd11() = food("fd11-lunch") { open("Lunch") }
    @Test fun fd13() = food("fd13-scrolled") {
        card()
        open("Lunch")
        scroll()
    }
    @Test fun scrolled() = food("scrolled") { open("Lunch"); scroll() }
    @Test fun fd7() = food("fd7-past") { yesterday(FakeFood.PAST) }
    @Test fun overTheBurn() = food("overburn") { yesterday(FakeFood.OVER.copy(burn = Burn(900, -1113))); card() }
    @Test fun fd8() = food("fd8-over", FakeFood.OVER)
    @Test fun fd23() = food("fd23-over-rings", FakeFood.OVER) { card() }
    @Test fun fd16() = food("fd16-noburn", FakeFood.TODAY.copy(burn = null))
    @Test fun fd9() = food("fd9-empty", FakeFood.EMPTY)
    @Test fun fd14() = food("fd14-old") { rule.runOnIdle { meals.days.clear(); meals.written++ } }
    @Test fun fd15() = food("fd15-none", null)
    @Test fun fd26() {
        for (i in 1L..40L) if (i !in setOf(8L, 21L)) meals.days[now.today.minusDays(i)] = if (i in setOf(3L, 10L, 26L)) FakeFood.OVER.copy(burn = Burn(1900, -113)) else FakeFood.PAST
        food("fd26-calendar") { rule.onNodeWithText(DayText.date(now.today)).performClick() }
    }
    @Test fun fd6() = food("fd6-meal") { meal() }
    /** Meal on an earlier day, as docs/design/meal.md draws it (#443). */
    @Test fun mq5() = food("mq5-past-day") { yesterday(FakeFood.PAST); meal() }
    @Test fun mq6() = food("mq6-past-meal") { yesterday(FakeFood.PAST); meal(); rule.mainClock.advanceTimeBy(600); rule.onNode(hasText("Turkey Sandwich") and hasClickAction()).performClick() }
    @Test fun mealOver() = food("meal-over", FakeFood.OVER) { meal() }

    @Test fun fd4() = food("fd4-food") { open("Lunch"); tap("Apple") }
    @Test fun fd5() = food("fd5-group") { open("Lunch"); tap("Turkey sandwich") }
    @Test fun fd24() = food("fd24-half") {
        // The sandwich's carbs, as he dosed for them.
        day.state = day.state.copy(days = mapOf(now.today to sunday(logged = false).run { copy(date = now.today, timeline = timeline.copy(boluses = listOf(Bolus(now.today.atTime(12, 14), 4.5, 45.0, null, false)))) }))
        open("Lunch"); tap("Turkey sandwich")
        rule.onNode(hasText("Amount") and hasText("All") and hasClickAction()).performClick()
        rule.onNodeWithText("1/2").performClick()
    }
    @Test fun otherShare() = food("other-share") {
        open("Lunch"); tap("Turkey sandwich")
        rule.onNode(hasText("Amount") and hasText("All") and hasClickAction()).performClick()
        rule.onNodeWithText("Other").performClick()
    }
    @Test fun fd25() = food("fd25-undo") { open("Lunch"); tap("Apple"); tap("Delete") }
    @Test fun fd12() = food("fd12-part") { open("Lunch"); tap("Turkey sandwich"); tap("Sourdough bread") }
    @Test fun notSaved() = food("not-saved") {
        open("Lunch"); tap("Apple")
        rule.onNode(hasSetTextAction() and hasText("Amount", substring = true)).performTextReplacement("2")
        meals.refused += MealFailure.CantReach
        rule.onNodeWithText("Save").performClick()
    }

    /** A row, or a food in a panel over it. What a panel shows takes no tap until it has stood. */
    private fun tap(name: String) { rule.onAllNodes(hasText(name) and hasClickAction()).onLast().performClick(); rule.mainClock.advanceTimeBy(1_000) }
    private fun card() = rule.onNode(hasText("calorie", substring = true) and hasClickAction()).performClick()
    private fun scroll() = rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width / 2f, height * 0.75f), Offset(width / 2f, height * 0.3f), 400) }
    private fun open(meal: String) = rule.onNode(hasContentDescription(meal, substring = true) and hasClickAction()).performClick()
    private fun meal() {
        meals.past = FakeMeals.eaten(now.today)
        rule.onNode(hasText("Meal") and hasClickAction()).performClick()
    }
    private fun yesterday(food: DayFood) {
        meals.days[now.today.minusDays(1)] = food
        rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width * 0.2f, height / 2f), Offset(width * 0.9f, height / 2f), 200) }
    }

    private fun food(name: String, today: DayFood? = FakeFood.TODAY, steps: () -> Unit = {}) {
        if (today != null) meals.days[now.today] = today
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = meals, day = day) }
        rule.onNode(hasContentDescription("Food") and isSelectable()).performClick()
        steps()
        rule.waitForIdle()
        val path = "src/test/snapshots/roborazzi/FoodPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        // An abbreviation that the page has, and no sentence.
        rule.picture(path, asked = Regex("est\\. burn"))
    }
}
