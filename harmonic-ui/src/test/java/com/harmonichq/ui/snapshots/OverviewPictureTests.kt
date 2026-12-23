package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.components.Badge
import com.harmonichq.ui.components.BottomBar
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.overview.FakeOverview
import com.harmonichq.ui.overview.MadeOverview
import com.harmonichq.ui.overview.Window
import com.harmonichq.ui.overview.OverviewPage
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.Made
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Overview in every state the design lists, at the design's 360 x 780 dp, dark, each the size of
 * one phone in `mockups/now/`. Every number in them is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class OverviewPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** The top of Overview over 14 days, as o4-overview.png draws it on the right. */
    @Test fun overview_top() = overview()

    /** Scrolled to Basal estimate and Climb by meal size, as o5-lower.png draws it on the left. */
    @Test fun overview_basalAndMeals() = overview(scrollTo = "Basal estimate")

    /** The same, before the window's first basal estimate: the ring and its words in the chart's place (#158). */
    @Test fun overview_basalWaiting() = overview(
        scrollTo = "Basal estimate",
        overview = FakeOverview(mapOf(Window.Days14 to MadeOverview.answer(Window.Days14).copy(basal = null))).apply { updating = true },
    )

    /** Scrolled on to Insulin summary and Bolus review, as o5-lower.png draws it on the right. */
    @Test fun overview_insulin() = overview(scrollTo = "Insulin summary")

    // States the design carries over from the website (2026-12-17).
    /** No answer and nothing being worked out (an empty store): the window switch over three empty cards. */
    @Test fun overview_empty() = overview(overview = FakeOverview(emptyMap()))

    // The working mark, w1-working.png (2026-12-17).
    /** Before the engine's first answer, while it works: the window switch over the ring and its words. */
    @Test fun overview_waiting() = overview(overview = FakeOverview(emptyMap()).apply { updating = true })

    /** w1-working.png, middle: older answers while newer ones are worked out, "Updating" beside the gear. */
    @Test fun overview_updating() = overview(overview = FakeOverview().apply { updating = true })

    /** Nothing in the period before: each figure prints without ▲ or ▼. */
    @Test fun overview_noPrevious() = overview(overview = FakeOverview(mapOf(Window.Days14 to MadeOverview.noPrevious)))

    /** A window with nothing in it: "–" for each figure, "No data" in each card under its title. */
    @Test fun overview_noData() = overview(overview = FakeOverview(mapOf(Window.Days14 to MadeOverview.nothing)))

    /**
     * Opens Overview in the shell, or, with [scrollTo], lays it out as the shell does over the bottom
     * bar and scrolls until that card sits 4 dp under the top bar, where the pictures put it.
     */
    private fun overview(scrollTo: String? = null, overview: FakeOverview = FakeOverview()) {
        if (scrollTo == null) {
            rule.setContent {
                HarmonicApp(badges = mapOf(Tab.Day to Badge.Count(1)), pump = FakePump(Made.connected), overview = overview)
            }
            rule.onNodeWithContentDescription("Overview").performClick()
        } else {
            val scroll = ScrollState(0)
            rule.setContent {
                HarmonicTheme {
                    Column(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) {
                        Box(Modifier.weight(1f)) { OverviewPage(overview, onSettings = {}, scroll = scroll) }
                        BottomBar(selected = Tab.Overview, onSelect = {})
                    }
                }
            }
            // A card's title sits 12 dp into the card; the top bar ends 4 dp under the 48 dp gear.
            // The title is placed unclipped, below the screen's edge.
            val title = rule.onNodeWithText(scrollTo).fetchSemanticsNode().positionInRoot.y
            val bar = rule.onNodeWithContentDescription("Settings").fetchSemanticsNode().boundsInRoot.bottom
            val by = title - bar - with(rule.density) { (12 + 4 + 4).dp.toPx() }
            rule.runOnIdle { scroll.dispatchRawDelta(by) }
        }
        rule.waitForIdle()
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.startsWith("overview_") }.methodName
        val path = "src/test/snapshots/roborazzi/OverviewPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
