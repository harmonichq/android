package com.harmonichq.ui.shell

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.day.FakeDay
import com.harmonichq.ui.day.dayState
import com.harmonichq.ui.meals.ClaudeAccount
import com.harmonichq.ui.meals.FakeClaude
import com.harmonichq.ui.meals.FakeMeals
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.openDevices
import com.harmonichq.ui.openSettings
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.Made
import com.harmonichq.ui.components.Badge
import com.harmonichq.ui.tuning.FakeRounds
import com.harmonichq.ui.tuning.RoundPanels
import com.harmonichq.ui.tuning.StartWired
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicPanel
import com.harmonichq.ui.components.Tab
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class HarmonicAppTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open() = rule.setContent {
        HarmonicApp(badges = mapOf(Tab.Day to Badge.Count(1)))
    }

    private fun back() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun opensIntoHomeWithFourTabs() {
        open()
        rule.onNodeWithContentDescription("Home").assertIsSelected()
        rule.onNodeWithContentDescription("Glucose, 1 waiting").assertExists()
        rule.onNodeWithContentDescription("Insights").assertExists()
        rule.onNodeWithContentDescription("Trends").assertExists()
        rule.onNodeWithContentDescription("Devices", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-night-xhdpi")
    fun aWideWindowPutsTheTabsOnARail() {
        open()
        rule.onNodeWithContentDescription("Home").assertIsSelected()
        rule.onNodeWithContentDescription("Devices", substring = true).assertDoesNotExist()
        eachOpensItsPage()
        rule.onNodeWithContentDescription("Trends").performClick()
        rule.openSettings()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Trends").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-night-xhdpi")
    fun theRailHasFoodOnceSparkyFitnessIsConnected() {
        val meals = FakeMeals(MealAccount.NotConnected())
        rule.setContent { HarmonicApp(meals = meals) }
        val food = rule.onNode(hasContentDescription("Food") and isSelectable())
        food.assertDoesNotExist()
        rule.runOnIdle { meals.account = MealAccount.Connected("food.example.com") }
        food.performClick()
        food.assertIsSelected()
    }

    /** Each tab opens the page of its name. Glucose has no day here, so its title is its name. */
    @Test
    fun eachTabOpensThePageOfItsName() {
        open()
        eachOpensItsPage()
    }

    private fun eachOpensItsPage() {
        for (tab in listOf("Glucose, 1 waiting", "Insights", "Trends", "Home")) {
            rule.onNodeWithContentDescription(tab).performClick()
            rule.onAllNodesWithText(tab.substringBefore(","), useUnmergedTree = true).assertCountEquals(2)
        }
    }

    @Test
    fun theGearCarriesThePumpsMarkOnEveryTab() {
        val pump = FakePump(Made.connected)
        rule.setContent { HarmonicApp(pump = pump, day = FakeDay(dayState())) }
        for (tab in listOf("Home", "Glucose", "Insights", "Trends")) {
            rule.onNode(hasContentDescription(tab, substring = true) and isSelectable()).performClick()
            for ((status, says) in listOf(Made.connected to "Settings", Made.lowInsulin to "Settings, needs attention", Made.notConnected to "Settings, needs attention")) {
                rule.runOnIdle { pump.status = status }
                rule.onNodeWithContentDescription(says).assertExists("$says on $tab")
            }
        }
    }

    @Test
    fun settingsSaysWhatThePumpNeedsOnDevicesRow() {
        val pump = FakePump(Made.connected)
        rule.setContent { HarmonicApp(pump = pump) }
        rule.openSettings()
        rule.onNodeWithText("Devices").assertExists()
        rule.onNodeWithText("Pump", substring = true).assertDoesNotExist()
        rule.runOnIdle { pump.status = Made.lowInsulin }
        rule.onNodeWithText("Pump alert").assertExists()
        rule.runOnIdle { pump.status = Made.notConnected }
        rule.onNodeWithText("Pump not connected").assertExists()
        rule.onNodeWithText("Pump alert").assertDoesNotExist()
    }

    @Test
    fun devicesOpensFromSettingsAndBackReturnsThere() {
        open()
        rule.openDevices()
        rule.onNodeWithText("Current source").assertExists()
        rule.onNodeWithContentDescription("Settings", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Send a problem report").assertExists()
        back()
        rule.onNodeWithContentDescription("Home").assertIsSelected()
    }

    /** Switching to Home would have saved Devices with it and put it straight back. */
    @Test
    fun startingATestFromDevicesGoesHome() {
        val rounds = FakeRounds()
        rule.setContent { StartWired(rounds) }
        rule.onNode(SemanticsMatcher("opens Devices") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Devices" }).performClick()
        rule.onNodeWithText("Current source").assertExists()
        rule.runOnIdle { RoundPanels.of(rounds).openStart() }
        rule.onAllNodes(hasText("Start") and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        assertEquals(1, rounds.asked.size)
        rule.onNode(hasContentDescription("Home", substring = true) and isSelectable()).assertIsSelected()
    }

    /** Claude only reads meals, so without SparkyFitness its row is not there; his key is kept. */
    @Test
    fun claudesRowIsThereOnlyWithSparkyFitness() {
        val meals = FakeMeals(MealAccount.NotConnected())
        val claude = FakeClaude(ClaudeAccount.Connected)
        rule.setContent { HarmonicApp(meals = meals, claude = claude) }
        rule.openSettings()
        rule.onNodeWithText("SparkyFitness").assertExists()
        rule.onNodeWithText("Claude").assertDoesNotExist()
        rule.runOnIdle { meals.account = MealAccount.Connected("food.example.com") }
        rule.onNodeWithText("Claude").assertExists()
        rule.runOnIdle { meals.account = MealAccount.NotConnected() }
        rule.onNodeWithText("Claude").assertDoesNotExist()
        assertEquals(ClaudeAccount.Connected, claude.account)
    }

    @Test
    fun backFromAnotherTabReturnsToHomeThenLeaves() {
        open()
        rule.onNodeWithContentDescription("Trends").performClick()
        rule.onNodeWithContentDescription("Trends").assertIsSelected()
        back()
        rule.onNodeWithContentDescription("Home").assertIsSelected()
        assertFalse(rule.activity.isFinishing)
        back()
        assertTrue(rule.activity.isFinishing)
    }

    @Test
    fun settingsOpensOverATabAndBackReturnsToIt() {
        open()
        rule.onNodeWithContentDescription("Insights").performClick()
        rule.openSettings()
        rule.onNodeWithText("Settings").assertExists()
        rule.onNodeWithContentDescription("Insights").assertDoesNotExist() // no bottom bar on Settings
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Insights").assertIsSelected()
    }

    @Test
    fun settingsNoLongerOffersControlX2() {
        open()
        rule.openSettings()
        rule.onNodeWithText("Send a problem report").assertExists()
        rule.onNodeWithText("ControlX2").assertDoesNotExist()
    }

    @Test
    fun panelIgnoresATapOutsideAndClosesOnBack() {
        rule.setContent {
            var open by remember { mutableStateOf(true) }
            Box(Modifier.fillMaxSize()) {
                Text("Behind")
                HarmonicPanel(visible = open, title = "Log carbs", onClose = { open = false }) {
                    HarmonicButton("Log", onClick = {})
                }
            }
        }
        rule.onNodeWithText("Log carbs").assertExists()
        rule.onNodeWithText("Behind").performTouchInput { click(Offset(10f, 10f)) }
        rule.onNodeWithText("Log carbs").assertExists()
        back()
        rule.onNodeWithText("Log carbs").assertDoesNotExist()
        assertFalse(rule.activity.isFinishing)
    }

    /** How far the Trends tab's label ends above the bottom of the screen, in dp, with a system navigation bar [navigationBarDp] tall. */
    private fun labelAboveBottom(navigationBarDp: Int): Float {
        open()
        val density = rule.activity.resources.displayMetrics.density
        rule.runOnUiThread {
            val compose = rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (navigationBarDp * density).toInt()))
                .build()
            ViewCompat.dispatchApplyWindowInsets(compose, insets)
        }
        rule.waitForIdle()
        val label = rule.onNodeWithText("Trends", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val screen = rule.onRoot().fetchSemanticsNode().boundsInRoot
        return (screen.bottom - label.bottom) / density
    }

    @Test
    fun withThreeButtonNavigationTheTabsSitRightAboveTheButtons() {
        // The buttons' bar is 48 dp; the room left for a gesture handle is not added above it.
        assertEquals(48f, labelAboveBottom(navigationBarDp = 48), 1f)
    }

    @Test
    fun withGestureNavigationTheTabsKeepTheirRoomForTheHandle() {
        assertEquals(20f, labelAboveBottom(navigationBarDp = 16), 1f)
    }
}
