package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.LastTest
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.insights.Setting
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.carbsNeeded
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.tuning.CarbRatioPanels
import com.harmonichq.ui.tuning.CarbRatioReport
import com.harmonichq.ui.tuning.CarbRatioState
import com.harmonichq.ui.tuning.FakeCarbRatio
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.RatioWired
import com.harmonichq.ui.tuning.StartCheck
import com.harmonichq.ui.tuning.countedRatio
import com.harmonichq.ui.tuning.ratioBolus
import com.harmonichq.ui.tuning.ratioEat
import com.harmonichq.ui.tuning.ratioFlat
import com.harmonichq.ui.tuning.ratioLevel
import com.harmonichq.ui.tuning.ratioOff
import com.harmonichq.ui.tuning.ratioOn
import com.harmonichq.ui.tuning.spoiledRatio
import com.harmonichq.ui.tuning.toTuning
import java.io.File
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The carb ratio round (#224) as docs/design/tuning-rounds.md has it, dark, 360 dp wide: its page, its
 * start panel, its report and its place on Now. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class CarbRatioPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun ratio_page() = page()

    @Test fun ratio_start() = start(StartCheck(0.0, null))
    @Test fun ratio_startBlocked() = start(StartCheck(0.0, InTheWay("Last carbs", "50 min ago")))

    @Test fun ratio_report() = report(countedRatio())
    @Test fun ratio_reportCounted() = report(countedRatio()) { rule.onNodeWithText("No").performClick() }
    @Test fun ratio_reportCarbs() = report(countedRatio()) { rule.onNodeWithText("Yes").performClick() }
    @Test fun ratio_reportSpoiled() = report(spoiledRatio(), on = true)

    @Test fun ratio_largeStart() { large(); start(StartCheck(0.0, null)) }
    @Test fun ratio_largeReport() { large(); report(countedRatio()) { rule.onNodeWithText("No").performClick() } }

    // Now's slot: each step and the report, alone and with others.
    @Test fun ratio_nowStep1() = now(CarbRatioState(round = ratioOff()))
    @Test fun ratio_nowStep2() = now(CarbRatioState(round = ratioFlat()))
    @Test fun ratio_nowStep2NotToday() = now(CarbRatioState(round = ratioFlat().copy(notToday = true, notificationsOff = true)))
    @Test fun ratio_nowStep3Bolus() = now(CarbRatioState(round = ratioBolus()))
    @Test fun ratio_nowStep3BolusPanel() = now(CarbRatioState(round = ratioBolus())) { rule.onNodeWithText("Bolus").performClick() }
    @Test fun ratio_nowStep3PreBolusPanel() = now(CarbRatioState(round = ratioBolus())) { rule.onNodeWithText("Bolus").performClick(); rule.onNodeWithText("Pre-bolus").performClick() }
    @Test fun ratio_nowStep3Eat() = now(CarbRatioState(round = ratioEat()))
    @Test fun ratio_nowStep3BolusGoingOut() = now(CarbRatioState(round = ratioBolus()), inRange().copy(bolus = CurrentBolus("b7", 200, 45, Outcome.SENT, running = true)))
    @Test fun ratio_nowStep4() = now(CarbRatioState(round = ratioLevel()))
    @Test fun ratio_nowStep5Report() = now(CarbRatioState(round = ratioOn(), report = countedRatio()))
    @Test fun ratio_nowUnderCarbsNeeded() = now(CarbRatioState(round = ratioEat()), inRange().copy(carbsNeeded = carbsNeeded()))
    @Test fun ratio_nowStep5UnderCarbsNeeded() = now(CarbRatioState(round = ratioOn()), inRange().copy(carbsNeeded = carbsNeeded()))
    @Test fun ratio_nowReportLeft() = now(CarbRatioState(report = countedRatio()))
    @Test fun ratio_largeNowStep3Eat() { large(); now(CarbRatioState(round = ratioEat())) }
    @Test fun ratio_largeNowStep4() { large(); now(CarbRatioState(round = ratioLevel())) }

    private fun now(state: CarbRatioState, now: NowState = inRange(), then: () -> Unit = {}) {
        rule.setContent { RatioWired(FakeCarbRatio(state), now = FakeNow(now)) }
        then()
        take()
    }

    private fun large() = RuntimeEnvironment.setFontScale(1.6f)

    private fun wired(state: CarbRatioState = CarbRatioState(check = StartCheck(0.0, null)), tests: Boolean = true): CarbRatioPanels {
        val ratio = FakeCarbRatio(state)
        rule.setContent { RatioWired(ratio, tuning = FakeTuning(Made.everySource.copy(ratioTests = if (tests) Made.ratioTests(9.1, 8.8) else emptyList(), lastTests = if (tests) mapOf(Setting.CarbRatio to LastTest(LocalDate.of(2026, 12, 4), 8.8)) else emptyMap()))) }
        return CarbRatioPanels.of(ratio)
    }

    private fun page() {
        wired()
        rule.toTuning()
        rule.onNodeWithText("Carb ratio").performScrollTo().performClick()
        rule.onNodeWithText("Ratio test").performScrollTo().performClick()
        take()
    }

    private fun start(check: StartCheck) {
        val panels = wired(CarbRatioState(check = check))
        rule.runOnIdle { panels.openStart(20) }
        take()
    }

    private fun report(report: CarbRatioReport, on: Boolean = false, act: () -> Unit = {}) {
        val state = CarbRatioState(round = ratioOn().takeIf { !on }, report = report)
        val panels = wired(state, tests = false)
        rule.runOnIdle { panels.openReport() }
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
