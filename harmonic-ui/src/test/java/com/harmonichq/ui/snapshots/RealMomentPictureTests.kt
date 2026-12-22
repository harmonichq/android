package com.harmonichq.ui.snapshots

import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.day.FakeDay
import com.harmonichq.ui.day.dayState
import com.harmonichq.ui.day.realDay
import com.harmonichq.ui.notification.StatusGlance
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.RealMoment
import com.harmonichq.ui.now.easingDown
import com.harmonichq.ui.now.fallingAndCarbsNeeded
import com.harmonichq.ui.now.highAndSuggested
import com.harmonichq.ui.overview.FakeOverview
import com.harmonichq.ui.overview.Window
import com.harmonichq.ui.overview.realFourteenDays
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.Made
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneId

/**
 * Now, its Forecast page and the standing notification at three real moments of Connor's
 * ([RealMoment]), one real day on Day and fourteen on Overview's top, drawn by the app itself.
 * The docs site (site/) shows these pictures.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class RealMomentPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun now_suggested() = now(highAndSuggested)
    @Test fun now_suggested_6h() = now(highAndSuggested) { rule.onNodeWithText("6h").performClick() }
    @Test fun now_suggested_24h() = now(highAndSuggested) { rule.onNodeWithText("24h").performClick() }
    @Test fun page_suggested() = now(highAndSuggested) { openForecast("needed") }
    @Test fun now_carbsNeeded() = now(fallingAndCarbsNeeded)
    @Test fun page_carbsNeeded() = now(fallingAndCarbsNeeded) { openForecast("Low in", part = true) }
    @Test fun now_noBolus() = now(easingDown)
    @Test fun page_noBolus() = now(easingDown) { openForecast("Forecast") }

    @Test fun notification_high() = notification(highAndSuggested)
    @Test fun notification_inRange() = notification(easingDown)
    @Test fun notification_collapsed_high() = notification(highAndSuggested, collapsed = true)
    @Test fun notification_collapsed_inRange() = notification(easingDown, collapsed = true)

    @Test fun day_real() = shell("Day") { HarmonicApp(pump = FakePump(Made.connected), day = FakeDay(dayState(prompts = emptyList(), day = realDay()))) }
    @Test fun day_real_chart() = shell("Day", { rule.onNodeWithContentDescription("Open the chart").performClick() }) {
        HarmonicApp(pump = FakePump(Made.connected), day = FakeDay(dayState(prompts = emptyList(), day = realDay())))
    }
    @Test fun overview_real() = shell("Overview") {
        HarmonicApp(pump = FakePump(Made.connected), overview = FakeOverview(mapOf(Window.Days14 to realFourteenDays())))
    }

    private fun shell(tab: String, then: () -> Unit = {}, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent(content)
        rule.onNodeWithContentDescription(tab).performClick()
        rule.waitForIdle()
        then()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.picture(path())
    }

    /** The row and both cards say Forecast or lead to it; the arrow on each is what opens the page. */
    /** By the card's [words], or a [part] of them. */
    private fun openForecast(words: String, part: Boolean = false) {
        rule.onNodeWithText(words, substring = part).performClick()
        rule.mainClock.advanceTimeBy(1_000)
    }

    /** The clock is stopped for the turning ring. */
    private fun now(moment: RealMoment, then: () -> Unit = {}) {
        rule.mainClock.autoAdvance = false
        rule.setContent { HarmonicApp(pump = FakePump(moment.pump()), now = FakeNow(moment.now())) }
        rule.mainClock.advanceTimeBy(500)
        then()
        rule.mainClock.advanceTimeBy(500)
        rule.picture(path())
    }

    /** As NotificationPictureTests draws it: expanded in 304 dp, or [collapsed] in 212 dp, on the dark shade's card. */
    private fun notification(moment: RealMoment, collapsed: Boolean = false) {
        val readings = moment.glucose().filter { it.timeMs >= StatusGlance.since(NOW_MS) }
        val glance = StatusGlance(readings, moment.pumpsOnBoard, true, NOW_MS, ZoneId.of("UTC"))
        rule.setContent {
            AndroidView(
                factory = { context ->
                    FrameLayout(context).apply {
                        setBackgroundColor(DARK_CARD)
                        val views = if (collapsed) glance.collapsed(context, glance.charts(context)) else glance.expanded(context, glance.charts(context))
                        addView(views.apply(context, this))
                    }
                },
                modifier = Modifier.width(if (collapsed) 212.dp else 304.dp),
            )
        }
        rule.waitForIdle()
        rule.picture(path())
    }

    private fun path(): String {
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        return "src/test/snapshots/roborazzi/RealMomentPictureTests/$name.png".also { File(it).parentFile?.mkdirs() }
    }

    private companion object {
        /** A notification's card in Android 17's dark shade, sampled on the emulator. */
        const val DARK_CARD = 0xFF151721.toInt()
    }
}
