package com.harmonichq.ui.shell

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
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
        val opening = midway("Settings") { rule.onNodeWithContentDescription("Settings").performClick() }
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
        rule.onNodeWithContentDescription("Overview").performClick()
        rule.waitForIdle()
        val switching = midway("Pump") { rule.onNodeWithContentDescription("Devices, needs attention").performClick() }
        assertGrowsInPlace(switching, titleLeft("Pump"))
    }

    /** Back from a tab returns to Now by popping, and is still a switch between tabs, not a drill. */
    @Test
    fun backFromATabToNowGrowsInPlace() {
        rule.setContent { HarmonicApp() }
        rule.onNodeWithContentDescription("Overview").performClick()
        rule.waitForIdle()
        val switching = midway("Now") { rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() } }
        assertGrowsInPlace(switching, titleLeft("Now"))
    }
}
