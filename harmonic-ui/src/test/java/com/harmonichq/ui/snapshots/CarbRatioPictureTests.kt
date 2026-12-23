package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.tuning.CarbRatioPanels
import com.harmonichq.ui.tuning.CarbRatioReport
import com.harmonichq.ui.tuning.CarbRatioState
import com.harmonichq.ui.tuning.FakeCarbRatio
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.RatioWired
import com.harmonichq.ui.tuning.StartCheck
import com.harmonichq.ui.tuning.countedRatio
import com.harmonichq.ui.tuning.ratioOn
import com.harmonichq.ui.tuning.spoiledRatio
import com.harmonichq.ui.tuning.toTuning
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The carb ratio round (#224) as docs/design/tuning-rounds.md has it, dark, 360 dp wide: its tests on Carb ratio's page, its
 * start panel and its report. Its card on Now is not built. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class CarbRatioPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()
    private val panels = CarbRatioPanels()

    @Test fun ratio_tuning() { wired(); rule.toTuning(); take() }
    @Test fun ratio_page() = page()
    @Test fun ratio_source() = page { rule.onNodeWithText("Everyday meals").performScrollTo(); rule.onAllNodesWithText("Tests")[0].performClick() }

    @Test fun ratio_start() = start(StartCheck(0.0, null))
    @Test fun ratio_startBlocked() = start(StartCheck(0.0, InTheWay("Last carbs", "50 min ago")))

    @Test fun ratio_report() = report(countedRatio())
    @Test fun ratio_reportCounted() = report(countedRatio()) { rule.onNodeWithText("No").performClick() }
    @Test fun ratio_reportCarbs() = report(countedRatio()) { rule.onNodeWithText("Yes").performClick() }
    @Test fun ratio_reportSpoiled() = report(spoiledRatio(), on = true)

    @Test fun ratio_largeStart() { large(); start(StartCheck(0.0, null)) }
    @Test fun ratio_largeReport() { large(); report(countedRatio()) { rule.onNodeWithText("No").performClick() } }

    private fun large() = RuntimeEnvironment.setFontScale(1.6f)

    private fun wired(state: CarbRatioState = CarbRatioState(check = StartCheck(0.0, null)), tests: Boolean = true) = rule.setContent {
        RatioWired(FakeCarbRatio(state), panels, tuning = FakeTuning(Made.everySource.copy(ratioTests = if (tests) Made.ratioTests(9.1, 8.8) else emptyList())))
    }

    private fun page(then: () -> Unit = {}) {
        wired()
        rule.toTuning()
        rule.onNodeWithText("Carb ratio").performScrollTo().performClick()
        then()
        take()
    }

    private fun start(check: StartCheck) {
        wired(CarbRatioState(check = check))
        rule.runOnIdle { panels.openStart(20) }
        take()
    }

    private fun report(report: CarbRatioReport, on: Boolean = false, act: () -> Unit = {}) {
        val state = CarbRatioState(round = ratioOn().takeIf { !on }, report = report)
        wired(state, tests = false)
        rule.runOnIdle { panels.openReport(state) }
        act()
        take()
    }

    private fun take() {
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/CarbRatioPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
