package com.harmonichq.ui.snapshots

import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.components.Badge
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.day.FakeDay
import com.harmonichq.ui.day.dayState
import com.harmonichq.ui.day.realDay
import com.harmonichq.ui.day.realLow
import com.harmonichq.ui.insights.FakeInsights
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.InsightsAnswers
import com.harmonichq.ui.insights.TuningState
import com.harmonichq.ui.insights.beforeTheChange
import com.harmonichq.ui.insights.beforeTheChangeProfile
import com.harmonichq.ui.insights.changeFollowed
import com.harmonichq.ui.insights.changeFollowedProfile
import com.harmonichq.ui.notification.StatusGlance
import com.harmonichq.ui.notification.asShade
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.RealMoment
import com.harmonichq.ui.now.easingDown
import com.harmonichq.ui.now.fallingAndCarbsNeeded
import com.harmonichq.ui.now.fallingBeforeMeal
import com.harmonichq.ui.now.highAndSuggested
import com.harmonichq.ui.now.mealAnswer
import com.harmonichq.ui.now.mealQuote
import com.harmonichq.ui.overview.FakeOverview
import com.harmonichq.ui.overview.Window
import com.harmonichq.ui.overview.realThirtyDays
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.Made
import com.harmonichq.ui.pump.ProfileSegment
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.tuning.toPage
import com.harmonichq.ui.tuning.toTuning
import java.io.File
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Now, its Forecast page, the Bolus panel and the standing notification at real moments of Connor's
 * ([RealMoment]), one real day and its low on Day, two real moments of Insights and Tuning, and thirty
 * real days on Overview, drawn by the app itself.
 * The docs site (site/) shows these pictures: docs/site-pictures.md says what each is and how to redo it.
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
    @Test fun page_noBolus() = now(easingDown) { openForecast("Lowest", part = true) }

    @Test fun notification_high() = notification(highAndSuggested)
    @Test fun notification_inRange() = notification(easingDown)
    @Test fun notification_collapsed_high() = notification(highAndSuggested, collapsed = true)
    @Test fun notification_collapsed_inRange() = notification(easingDown, collapsed = true)

    @Test fun day_real() = shell("Glucose") { HarmonicApp(pump = FakePump(Made.connected), day = FakeDay(dayState(prompts = emptyList(), day = realDay()))) }
    @Test fun day_real_chart() = shell("Glucose", { rule.onNodeWithContentDescription("Open the chart").performClick() }) {
        HarmonicApp(pump = FakePump(Made.connected), day = FakeDay(dayState(prompts = emptyList(), day = realDay())))
    }
    @Test fun day_real_low() = shell("Glucose, 1 waiting", { rule.onNodeWithText("Lows").performClick() }) {
        HarmonicApp(badges = mapOf(Tab.Day to Badge.Count(1)), pump = FakePump(Made.connected), day = FakeDay(dayState(prompts = listOf(realLow()), day = realDay())))
    }
    @Test fun overview_real() = overview()
    @Test fun overview_real_meals() = overview { rule.onNodeWithText("Insulin summary").performScrollTo() }

    /** The Bolus panel's compare step before a real meal, glucose falling. */
    @Test fun compare_real() {
        val link = FakeNow(fallingBeforeMeal.now()).apply { calculator = ::mealQuote; harmonic = { mealAnswer } }
        rule.setContent { HarmonicApp(pump = FakePump(fallingBeforeMeal.pump()), now = link) }
        rule.onNodeWithText("Bolus").performClick()
        rule.onNode(hasSetTextAction() and hasText("Carbs", substring = true)).performTextInput("65")
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithText("Next").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.picture(path())
    }

    @Test fun insights_real() = insights(changeFollowed(), changeFollowedProfile)
    @Test fun tuning_real() = insights(beforeTheChange(), beforeTheChangeProfile) { rule.toTuning() }
    @Test fun basal_real() = insights(beforeTheChange(), beforeTheChangeProfile) { rule.toPage("Basal") }
    @Test fun carbRatio_real() = insights(beforeTheChange(), beforeTheChangeProfile) { rule.toPage("Carb ratio") }
    @Test fun change_real() = insights(changeFollowed(), changeFollowedProfile) {
        rule.toPage("Basal")
        rule.onNodeWithContentDescription("Watched change").performScrollTo().performClick()
    }

    private fun overview(then: () -> Unit = {}) = shell("Trends", { rule.onNodeWithText("30 days").performClick(); then() }) {
        HarmonicApp(pump = FakePump(Made.connected), overview = FakeOverview(mapOf(Window.Days30 to realThirtyDays())))
    }

    private fun insights(answers: InsightsAnswers, programmed: List<ProfileSegment>, then: () -> Unit = {}) = shell("Insights", then) {
        HarmonicApp(pump = FakePump(Made.connected), insights = FakeInsights(answers), tuning = FakeTuning(TuningState(programmed)))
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

    /** By Lowest's or the card's [words], or a [part] of them. */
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
                        addView(views.apply(context.asShade(), this))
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
