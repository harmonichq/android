package com.harmonichq.ui.food

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.Burn
import com.harmonichq.meals.DayFood
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.SparkyFitness
import com.harmonichq.ui.day.DAY_BODY
import com.harmonichq.ui.day.DayText
import com.harmonichq.ui.day.FakeDay
import com.harmonichq.ui.day.dayState
import com.harmonichq.ui.meals.FakeMeals
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.openSettings
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.theme.HarmonicColors
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Food (#431), driven through the shell as he would use it, against a fake SparkyFitness. Every food and figure is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class FoodTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = FakeNow(inRange())
    private val today = now.today
    private val meals = FakeMeals()

    private fun app() = rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = meals) }
    private fun tab(name: String) = rule.onNode(hasContentDescription(name) and isSelectable())
    private fun open(food: DayFood? = FakeFood.TODAY) {
        if (food != null) meals.days[today] = food
        app()
        tab("Food").performClick()
    }
    private fun text(words: String) = rule.onNodeWithText(words, useUnmergedTree = true)
    private fun shows(vararg words: String) = words.forEach { text(it).assertExists(it) }
    /** In the table of an open meal. */
    private fun figures(vararg said: String) = said.forEach { assertTrue(it, rule.onAllNodesWithContentDescription(it, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) }
    private fun gone(vararg words: String) = words.forEach { text(it).assertDoesNotExist() }
    /** The top card, by its action. */
    private fun card(words: String) = rule.onNode(hasText(words, substring = true) and hasClickAction())
    private fun meal(name: String) = rule.onNode(hasContentDescription(name, substring = true) and hasClickAction() and !isSelectable())
    private val ofToday get() = meals.daysRead.filter { it == today }
    private fun back() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    private fun yesterday() = rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width * 0.2f, height / 2f), Offset(width * 0.9f, height / 2f), 200) }

    private fun SemanticsNodeInteraction.color() = fetchSemanticsNode().let { node ->
        val laid = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(laid)
        laid.first().layoutInput.let { it.text.spanStyles.firstOrNull()?.item?.color ?: it.style.color }
    }

    @Test
    fun todayLeadsWithWhatIsLeftAndOpensToTheRest() {
        open()
        tab("Food").assertIsSelected()
        shows(DayText.date(today), "724", "calories left", "Breakfast", "435", "Lunch", "628", "Snacks", "165", "Blood sugar", "48")
        assertEquals(4, rule.onAllNodesWithText(" cal", useUnmergedTree = true).fetchSemanticsNodes().size)
        gone("Dinner", "1,276")
        card("calories left").performClick()
        shows("1,276", "eaten", "2,000", "goal", "2,500", "est. burn", "70 of 150 g", "146 of 200 g", "46 of 67 g")
        for (dial in listOf("Protein, 70 of 150 grams", "Carbs, 146 of 200 grams", "Fat, 46 of 67 grams")) rule.onNodeWithContentDescription(dial, substring = true, useUnmergedTree = true).assertExists(dial)
        // It stays as he left it.
        tab("Trends").performClick()
        tab("Food").performClick()
        shows("1,276")
        card("calories left").performClick()
        gone("1,276", "70 of 150 g")
    }

    @Test
    fun overTheGoalIsAmber() {
        open(FakeFood.OVER)
        shows("calories over")
        assertEquals(HarmonicColors.Amber, text("253").color())
        card("calories over").performClick()
        shows("2,013", "eaten", "1,760", "goal", "2,200", "est. burn")
    }

    @Test
    fun withNoBurnTodayHasADashForIt() {
        open(FakeFood.TODAY.copy(burn = null))
        shows("724", "calories left")
        card("calories left").performClick()
        shows("1,276", "2,000", "–", "est. burn")
    }

    @Test
    fun nothingEatenYetHasTheWholeGoalLeft() {
        open(FakeFood.EMPTY)
        shows("1,840", "calories left")
        gone("Breakfast")
    }

    /** What an earlier day leads with, whether over the goal, over the burn, with no burn or with nothing in it. */
    @Test
    fun anEarlierDayLeadsWithItsDeficitAndHasMeal() {
        meals.days[today.minusDays(1)] = FakeFood.PAST
        open()
        rule.onAllNodesWithText("Meal").onLast().assertExists()
        yesterday()
        shows(DayText.date(today.minusDays(1)), "1,016", "calorie deficit")
        rule.onAllNodesWithText("Meal").onLast().assertExists()
        card("calorie deficit").performClick()
        shows("1,834", "2,280", "2,850", "burned")
        fun now(food: DayFood) = rule.runOnIdle { meals.days[today.minusDays(1)] = food; meals.written++ }
        now(FakeFood.OVER)
        shows("187", "calorie deficit")
        assertEquals(HarmonicColors.Ink, text("187").color())
        now(FakeFood.OVER.copy(burn = Burn(1913, -100)))
        shows("100", "calories over the burn")
        assertEquals(HarmonicColors.Amber, text("100").color())
        now(FakeFood.PAST.copy(burn = null))
        shows("calories eaten", "–", "burned")
        now(FakeFood.EMPTY)
        card("calories eaten").assertTextContains("0")
    }

    @Test
    fun oneMealIsOpenAtATimeWithItsGramsAndFoods() {
        open()
        gone("Apple")
        meal("Lunch").performClick()
        shows("Cal", "Carbs", "Protein", "Fat", "Total", "Turkey sandwich", "Sourdough bread, Turkey breast, Cheddar, Mayonnaise", "Apple", "1 medium")
        figures("628 calories", "70 g carbs", "39 g protein", "21 g fat", "533 calories", "45 g carbs", "95 calories", "25 g carbs")
        assertEquals("the closed ones alone", 3, rule.onAllNodesWithText(" cal", useUnmergedTree = true).fetchSemanticsNodes().size)
        meal("Breakfast").performClick()
        gone("Apple")
        shows("Greek yogurt")
        meal("Blood sugar").performClick()
        gone("Greek yogurt")
        shows("Skittles", "12 pieces")
        meal("Blood sugar").performClick()
        gone("Skittles")
    }

    /** Every meal's calories and foods, so that the day is longer than the screen. */
    private val long = FakeFood.day(1200, 2000, 2500, *Array(12) { FakeFood.meal("Meal $it", FakeFood.one("Bread", "1 slice", 100, 4, 21, 1)) })

    @Test
    fun theCardIsOneLineWhileTheMealsAreScrolled() {
        open(long)
        rule.onNodeWithContentDescription("48 grams protein, 252 grams carbs, 12 grams fat", useUnmergedTree = true).assertExists()
        fun scroll(up: Boolean) = rule.onNodeWithTag(DAY_BODY).performTouchInput { if (up) swipe(Offset(width / 2f, height * 0.75f), Offset(width / 2f, height * 0.5f), 400) else swipe(Offset(width / 2f, height * 0.4f), Offset(width / 2f, height * 0.99f), 100) }
        scroll(up = true)
        shows("800", "left")
        gone("calories left")
        // A tap opens it there, and another makes it small again.
        card("left").performClick()
        shows("calories left", "1,200", "eaten")
        card("calories left").performClick()
        gone("calories left", "eaten")
        scroll(up = false)
        shows("calories left")
    }

    @Test
    fun aDayThatBarelyScrollsKeepsTheSmallCard() {
        // Longer than the screen by less than the card gives up.
        open(FakeFood.day(1200, 2000, 2500, *Array(8) { FakeFood.meal("Meal $it", FakeFood.one("Bread", "1 slice", 100, 4, 21, 1)) }))
        rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width / 2f, height * 0.75f), Offset(width / 2f, height * 0.3f), 400) }
        shows("800", "left")
        gone("calories left")
    }

    @Test
    fun aFigureThatIsMissingIsADash() {
        open(FakeFood.day(110, 2000, 2500, FakeFood.meal("Dinner", FakeFood.one("Stew", "1 bowl", null, 12, null, null), FakeFood.one("Bread", "1 slice", 110, 4, 21, null))))
        meal("Dinner").performClick()
        shows("1 bowl", "1 slice")
        figures("16 g protein", "21 g carbs", "Calories not known", "Carbs not known", "Fat not known")
        // The total and the bread: the sum has the bread alone.
        assertEquals(2, rule.onAllNodesWithText("110", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun aScreenReaderHearsEachFigureAndWhatOpens() {
        open()
        fun opens(node: SemanticsNodeInteraction) = SemanticsActions.Expand in node.fetchSemanticsNode().config
        card("calories left").assertTextContains("724")
        assertEquals(true, opens(card("calories left")))
        card("calories left").performClick()
        assertEquals(false, opens(card("calories left")))
        val lunch = rule.onNodeWithContentDescription("Lunch, 628 calories, 39 grams protein, 70 grams carbs, 21 grams fat")
        assertEquals(true, opens(lunch))
        lunch.performClick()
        assertEquals(false, opens(lunch))
    }

    @Test
    fun whenItCannotBeReadTheLastFiguresStayGrayWithTheirTime() {
        open()
        assertEquals(HarmonicColors.Ink, text("724").color())
        val read = DayText.time(Instant.ofEpochMilli(now.state.nowMs).atZone(now.state.zone).toLocalDateTime())
        rule.runOnIdle { meals.days.clear(); now.state = now.state.copy(nowMs = now.state.nowMs + 60_000 * 20) }
        // He leaves the app and comes back.
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        shows("724", "Breakfast", MealFailure.CantReach.words, "As of $read")
        assertEquals(HarmonicColors.Meta, text("724").color())
        rule.onAllNodesWithText("Meal").onLast().assertExists()
        rule.runOnIdle { meals.days[today] = FakeFood.OVER }
        rule.onNodeWithText("Try again").performClick()
        shows("253", "calories over")
        gone("724", MealFailure.CantReach.words, "As of $read")
    }

    @Test
    fun aReadThatFailsAfterANewerOneChangesNothing() {
        val first = CompletableDeferred<Unit>()
        meals.holdDay[today] = first
        open()
        rule.runOnIdle { meals.holdDay.clear() }
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        shows("724")
        rule.runOnIdle { first.completeExceptionally(MealException(MealFailure.CantReach)) }
        rule.waitForIdle()
        shows("724")
        gone(MealFailure.CantReach.words)
        assertEquals(HarmonicColors.Ink, text("724").color())
    }

    @Test
    fun mealSaysNothingIsLeftOnceTodayCannotBeRead() {
        open()
        rule.runOnIdle { meals.days.clear() }
        rule.onAllNodesWithText("Meal").onLast().performClick()
        shows("Type what you’re eating")
        gone("724 calories left")
    }

    @Test
    fun aDayNeverReadSaysOnlyThatItCannotBe() {
        open(null)
        shows(MealFailure.CantReach.words)
        gone("calories left")
        rule.onAllNodesWithText("Meal").onLast().assertExists()
        rule.runOnIdle { meals.days[today] = FakeFood.TODAY }
        rule.onNodeWithText("Try again").performClick()
        shows("724")
        gone(MealFailure.CantReach.words)
    }

    @Test
    fun aDayBeingReadNeverShowsAnothersFigures() {
        val yesterday = today.minusDays(1)
        meals.holdDay[yesterday] = CompletableDeferred()
        meals.days[yesterday] = FakeFood.PAST
        open()
        yesterday()
        shows(DayText.date(yesterday), "Processing data")
        gone("724", "calories left")
        // Back on today while the other is still being read, its answer is not today's.
        rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width * 0.9f, height / 2f), Offset(width * 0.2f, height / 2f), 200) }
        shows("724")
        rule.runOnIdle { meals.holdDay[yesterday]!!.complete(Unit) }
        shows("724", "calories left")
        gone("1,016")
        yesterday()
        shows("1,016")
    }

    @Test
    fun theCalendarOpensAnyDayUpToToday() {
        val chosen = today.minusDays(9)
        meals.days[chosen] = FakeFood.PAST
        open()
        rule.onNodeWithText(DayText.date(today)).performClick()
        rule.onNodeWithContentDescription(DayText.date(chosen)).performClick()
        shows(DayText.date(chosen), "1,016")
        rule.onNodeWithText(DayText.date(chosen)).performClick()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription(DayText.date(today)))
        rule.onNodeWithContentDescription(DayText.date(today)).performClick()
        shows("724")
        // A swipe on to tomorrow goes nowhere.
        rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width * 0.9f, height / 2f), Offset(width * 0.2f, height / 2f), 200) }
        shows(DayText.date(today))
    }

    @Test
    fun itIsReadWhenOpenedAndWhenSomethingWasWrittenAndNotOtherwise() {
        app()
        rule.waitForIdle()
        assertEquals(0, ofToday.size)
        meals.days[today] = FakeFood.TODAY
        tab("Food").performClick()
        rule.waitForIdle()
        assertEquals(listOf(today), ofToday)
        rule.mainClock.advanceTimeBy(Duration.ofMinutes(5).toMillis())
        assertEquals(1, ofToday.size)
        rule.runOnIdle { meals.days[today] = FakeFood.OVER; meals.written++ }
        shows("253")
        assertEquals(2, ofToday.size)
        tab("Home").performClick()
        tab("Food").performClick()
        rule.waitForIdle()
        assertEquals(3, ofToday.size)
    }

    @Test
    fun foodIsATabOnlyWhileConnected() {
        meals.account = MealAccount.NotConnected()
        app()
        tab("Food").assertDoesNotExist()
        rule.runOnIdle { meals.account = MealAccount.Connected("food.example.com"); meals.days[today] = FakeFood.TODAY }
        tab("Food").performClick()
        shows("724")
        rule.openSettings()
        rule.runOnIdle { meals.account = MealAccount.NotConnected() }
        back()
        tab("Home").assertIsSelected()
        tab("Food").assertDoesNotExist()
        // What it had is gone with it.
        rule.runOnIdle { meals.days.clear(); meals.account = MealAccount.Connected("other.example.com") }
        tab("Food").performClick()
        shows(MealFailure.CantReach.words)
        gone("724")
    }

    /** He disconnects in Settings, opened from Food, and Android ends the app there: Back has no Food to go to. */
    @Test
    fun disconnectedInAnEarlierProcessBackGoesHome() {
        val restored = StateRestorationTester(rule)
        meals.days[today] = FakeFood.TODAY
        var link = meals
        restored.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = link) }
        tab("Food").performClick()
        rule.openSettings()
        rule.runOnIdle { meals.account = MealAccount.NotConnected() }
        rule.waitForIdle()
        link = FakeMeals(MealAccount.NotConnected())
        restored.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        back()
        tab("Home").assertIsSelected()
    }

    /** The day beside it has a meal of the same name, which stays folded while the two pass. */
    @Test
    fun aSwipeOpensNothingOnTheDayBeside() {
        meals.days[today.minusDays(1)] = FakeFood.PAST
        open()
        yesterday()
        shows("1,016")
        rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width * 0.9f, height / 2f), Offset(width * 0.2f, height / 2f), 200) }
        meal("Lunch").performClick()
        shows("Turkey sandwich")
        rule.onNodeWithTag(DAY_BODY).performTouchInput { down(Offset(width * 0.2f, height / 2f)); moveTo(Offset(width * 0.5f, height / 2f)); moveTo(Offset(width * 0.6f, height / 2f)) }
        shows(DayText.date(today), "Turkey sandwich", "1,016")
        gone("Lentil soup")
    }

    /** A year at a time, once each, and Glucose is not asked for any of it. */
    @Test
    fun theCalendarHasADotForEachDayWithFoodAndAmberWhenOver() {
        val far = today.minusDays(400)
        meals.days += mapOf(today to FakeFood.OVER, today.minusDays(1) to FakeFood.PAST, today.minusDays(2) to FakeFood.OVER, today.minusDays(3) to FakeFood.OVER.copy(burn = Burn(1913, -100)), today.minusDays(4) to FakeFood.EMPTY, far to FakeFood.PAST)
        val day = FakeDay(dayState())
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = meals, day = day) }
        tab("Food").performClick()
        rule.waitForIdle()
        day.months.clear()
        rule.onNodeWithText(DayText.date(today)).performClick()
        rule.waitForIdle()
        fun says(day: LocalDate) = rule.onNodeWithContentDescription(DayText.date(day)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals(listOf("Over", "Food logged", "Food logged", "Over", null, null), (0L..5L).map { says(today.minusDays(it)) })
        assertEquals(1, meals.calendars.size)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription(DayText.date(far)))
        rule.waitForIdle()
        assertEquals("Food logged", says(far))
        // Every day once, each call no longer than SparkyFitness takes, and none to come.
        assertEquals(today, meals.calendars.first().second)
        meals.calendars.zipWithNext { newer, older -> assertEquals(newer.first.minusDays(1), older.second) }
        assertEquals(true, meals.calendars.size == 2 && meals.calendars.all { (from, to) -> ChronoUnit.DAYS.between(from, to) < SparkyFitness.MAX_DAYS })
        assertEquals(emptyList<YearMonth>(), day.months)
    }

    /** He opened it twice: the first answer comes last, and is from before he ate more. */
    @Test
    fun theCalendarKeepsTheAnswerAskedForLast() {
        meals.days[today] = FakeFood.PAST
        val first = CompletableDeferred<Unit>()
        meals.holdCalendar = first
        open()
        val title = rule.onNodeWithText(DayText.date(today))
        title.performClick()
        rule.waitForIdle()
        title.performClick()
        rule.waitForIdle()
        meals.holdCalendar = null
        meals.days[today] = FakeFood.OVER
        title.performClick()
        rule.waitForIdle()
        rule.runOnIdle { first.complete(Unit) }
        rule.waitForIdle()
        assertEquals(2, meals.calendars.size)
        assertEquals("Over", rule.onNodeWithContentDescription(DayText.date(today)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
    }

    @Test
    fun aCalendarThatCannotBeReadStillOpensItsDays() {
        meals.calendarFailure = MealFailure.CantReach
        val chosen = today.minusDays(9)
        meals.days[chosen] = FakeFood.PAST
        open()
        rule.onNodeWithText(DayText.date(today)).performClick()
        gone(MealFailure.CantReach.words)
        rule.onNodeWithContentDescription(DayText.date(chosen)).performClick()
        shows(DayText.date(chosen), "1,016")
    }

    @Test
    fun aTapOnItsTabShowsTodayAndSettingsAndAPanelLeaveTheDay() {
        val yesterday = today.minusDays(1)
        meals.days[yesterday] = FakeFood.PAST
        open()
        yesterday()
        rule.openSettings()
        back()
        shows(DayText.date(yesterday))
        meal("Dinner").performClick()
        rule.onNode(hasText("Salmon") and hasClickAction()).performClick()
        shows("Delete")
        back()
        gone("Delete")
        shows(DayText.date(yesterday), "Salmon")
        tab("Food").performClick()
        shows(DayText.date(today), "724")
        gone("Salmon")
        yesterday()
        shows(DayText.date(yesterday))
        tab("Home").performClick()
        tab("Food").performClick()
        shows(DayText.date(today), "724")
    }

    /** It is read once today is there, and says nothing before he goes to it. */
    @Test
    fun theDayBeforeIsReadyForASwipe() {
        val yesterday = today.minusDays(1)
        meals.days[yesterday] = FakeFood.PAST
        meals.holdDay[today] = CompletableDeferred()
        open()
        rule.waitForIdle()
        assertEquals(listOf(today), meals.daysRead)
        meals.holdDay[yesterday] = CompletableDeferred()
        rule.runOnIdle { meals.holdDay[today]!!.complete(Unit) }
        shows("724")
        assertEquals(HarmonicColors.Ink, text("724").color())
        assertEquals(listOf(today, yesterday), meals.daysRead)
        rule.runOnIdle { meals.holdDay[yesterday]!!.complete(Unit); meals.holdDay[yesterday] = CompletableDeferred() }
        shows("724")
        // The read that the swipe starts has not answered.
        yesterday()
        shows("1,016", "calorie deficit")
    }

    @Test
    fun aDayBeforeThatCannotBeReadChangesNothing() {
        open()
        rule.waitForIdle()
        assertEquals(listOf(today, today.minusDays(1)), meals.daysRead)
        shows("724")
        gone(MealFailure.CantReach.words)
        assertEquals(HarmonicColors.Ink, text("724").color())
        meals.holdDay[today.minusDays(1)] = CompletableDeferred()
        yesterday()
        gone(MealFailure.CantReach.words)
        shows("Processing data")
    }

    /** Android ended the app on Food and starts it there again, where his login is not read yet. */
    @Test
    fun aLoginStillBeingReadLeavesHimOnFood() {
        val restored = StateRestorationTester(rule)
        meals.days[today] = FakeFood.TODAY
        var link = meals
        restored.setContent { HarmonicApp(pump = FakePump(connected()), now = now, meals = link) }
        tab("Food").performClick()
        shows("724")
        link = FakeMeals(MealAccount.NotConnected()).apply { days[today] = FakeFood.TODAY }
        restored.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.runOnIdle { link.account = MealAccount.Connected("food.example.com") }
        tab("Food").assertIsSelected()
        shows("724")
    }

    @Test
    fun mealOpensFromFoodAndSaysWhatIsLeft() {
        open()
        rule.onAllNodesWithText("Meal").onLast().performClick()
        shows("724 calories left", "Type what you’re eating")
        assertEquals(listOf(today, today), ofToday)
    }

    /** Opened on Home: the line is not there until it is known, and says today's last figure while it is asked again. */
    @Test
    fun mealSaysWhatIsLeftOfTodayAlone() {
        meals.days[today] = FakeFood.OVER
        meals.holdDay[today] = CompletableDeferred()
        app()
        fun openMeal() = rule.onNode(hasText("Meal") and hasClickAction()).performClick()
        openMeal()
        shows("Type what you’re eating")
        rule.onNodeWithText("calories", substring = true).assertDoesNotExist()
        rule.runOnIdle { meals.holdDay[today]!!.complete(Unit) }
        shows("253 calories over")
        assertEquals(HarmonicColors.Amber, text("253 calories over").color())
        back()
        rule.runOnIdle { meals.holdDay[today] = CompletableDeferred() }
        openMeal()
        shows("253 calories over")
        back()
        rule.runOnIdle { now.state = now.state.copy(nowMs = now.state.nowMs + Duration.ofDays(1).toMillis()) }
        openMeal()
        rule.onNodeWithText("253", substring = true).assertDoesNotExist()
    }
}
