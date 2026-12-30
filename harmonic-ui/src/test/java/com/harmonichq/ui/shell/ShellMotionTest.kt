package com.harmonichq.ui.shell

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.openDevices
import com.harmonichq.ui.openSettings
import com.harmonichq.ui.glucose.FakeGlucose
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** How the shell moves between pages, read from a frame part way through each move. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class ShellMotionTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** The left edge of the topmost text reading [text]: a page's title, not its tab's label. */
    private fun titleLeft(text: String): Dp = with(rule.density) {
        rule.onAllNodesWithText(text).fetchSemanticsNodes()
            .minBy { it.positionInRoot.y }.positionInRoot.x.toDp()
    }

    /** Taps [act], lets a few frames run, returns where [title] is then, and lets the move finish. */
    private fun midway(title: String, act: () -> Unit): Dp {
        rule.mainClock.autoAdvance = false
        act()
        rule.mainClock.advanceTimeBy(64)
        val mid = titleLeft(title)
        rule.mainClock.advanceTimeBy(2_000)
        return mid
    }

    @Test
    fun settingsSlidesInFromTheRightAndBackSlidesItOut() {
        rule.setContent { HarmonicApp() }
        val opening = midway("Settings") { rule.openSettings() }
        val open = titleLeft("Settings")
        assertTrue("Settings comes in from the right: $opening, rests at $open", opening > open + 40.dp)

        val closing = midway("Settings") { rule.onNodeWithContentDescription("Back").performClick() }
        assertTrue("Back takes Settings out to the right: $closing", closing > open + 40.dp)
    }

    /** A switch grows the new tab slightly into place: a little off its resting place, never a slide. */
    private fun assertGrowsInPlace(switching: Dp, settled: Dp) =
        assertTrue("fades in where it rests: $switching against $settled", (switching - settled).value in 0.5f..16f)

    @Test
    fun switchingTabsGrowsInPlace() {
        rule.setContent { HarmonicApp() }
        rule.onNodeWithContentDescription("Trends").performClick()
        rule.waitForIdle()
        val switching = midway("Insights") { rule.onNodeWithContentDescription("Insights").performClick() }
        assertGrowsInPlace(switching, titleLeft("Insights"))
    }

    /** Devices is a page over Home, not a tab beside it. */
    @Test
    fun devicesSlidesInFromHomesReading() {
        rule.setContent { HarmonicApp() }
        rule.waitForIdle()
        val opening = midway("Devices") { rule.onNode(opensDevices).performClick() }
        val open = titleLeft("Devices")
        assertTrue("Devices comes in from the right: $opening, rests at $open", opening > open + 40.dp)
    }

    @Test
    fun pairSensorSlidesInFromDevices() {
        rule.setContent { HarmonicApp(glucose = FakeGlucose()) }
        rule.openDevices()
        rule.waitForIdle()
        val opening = midway("Pair sensor") { rule.onNodeWithText("Sensor connection").performClick() }
        val open = titleLeft("Pair sensor")
        assertTrue("Pair sensor comes in from the right: $opening, rests at $open", opening > open + 40.dp)
    }

    private val opensDevices = SemanticsMatcher("opens Devices") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Devices" }

    /** Back from a tab returns to Home by popping, and is still a switch between tabs, not a drill. */
    @Test
    fun backFromATabToHomeGrowsInPlace() {
        rule.setContent { HarmonicApp() }
        rule.onNodeWithContentDescription("Trends").performClick()
        rule.waitForIdle()
        val switching = midway("Home") { rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() } }
        assertGrowsInPlace(switching, titleLeft("Home"))
    }
}
