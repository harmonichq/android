package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.now.LockedNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.needingCarbs
import com.harmonichq.ui.now.pending
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicTheme
import com.harmonichq.ui.tuning.ControlIq
import com.harmonichq.ui.tuning.FakeRounds
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.ReportContent
import com.harmonichq.ui.tuning.RoundNow
import com.harmonichq.ui.tuning.RoundPanels
import com.harmonichq.ui.tuning.RoundReport
import com.harmonichq.ui.tuning.RoundState
import com.harmonichq.ui.tuning.StartCheck
import com.harmonichq.ui.tuning.StartWired
import com.harmonichq.ui.tuning.controlIqOff
import com.harmonichq.ui.tuning.controlIqOn
import com.harmonichq.ui.tuning.counted
import com.harmonichq.ui.tuning.eat
import com.harmonichq.ui.tuning.flat
import com.harmonichq.ui.tuning.level
import com.harmonichq.ui.tuning.spoiled
import com.harmonichq.ui.tuning.toTuning
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The carb-rise test (#221) in the states docs/design/tuning.md lists, dark, 360 dp wide: the start panel and
 * the round in Now's slot in the app, and the report by itself. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class RoundPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    // The start panel.
    @Test fun start_panel() = start(StartCheck(0.0, null))
    @Test fun start_blocked() = start(StartCheck(1.2, InTheWay.onBoard(1.2)))
    @Test fun start_blockedOldReading() = start(StartCheck(0.0, InTheWay.OldReading))

    // Now, at each step, the round alone.
    @Test fun now_step1() = now(controlIqOff())
    @Test fun now_step2() = now(flat())
    @Test fun now_step2Back() = now(flat().copy(flatMinutes = 34, controlIq = ControlIq.Unknown, canLog = true))
    @Test fun now_step2NotToday() = now(flat().copy(notToday = true))
    @Test fun now_step3() = now(eat())
    @Test fun now_step3Ate() = now(eat().copy(risen = true))
    @Test fun now_step3NotificationsOff() = now(eat().copy(notificationsOff = true))
    @Test fun now_step3Logging() = now(eat().copy(canLog = false, logging = true))
    @Test fun now_step3NotLogged() = now(eat().copy(notLogged = true))
    @Test fun now_step4() = now(level())
    @Test fun now_step4Late() = now(level().copy(sinceCarbs = 100, rise = 57))
    @Test fun now_undo() = now(level().copy(sinceCarbs = 0, rise = null, undo = true))
    @Test fun now_step5() = now(controlIqOn(), counted().copy(answered = true))
    @Test fun now_step5New() = now(controlIqOn(), counted())
    @Test fun now_step5Unknown() = now(controlIqOn().copy(controlIq = ControlIq.Unknown), RoundReport(ready = false))
    @Test fun now_carbsAskedFor() = now(flat(), state = inRange().copy(forecast = needingCarbs()))
    @Test fun now_endRound() = now(level()) { rule.onNodeWithContentDescription("End round").performClick() }
    @Test fun now_logCarbs() = now(level()) { rule.onNodeWithText("Log carbs").performClick() }

    // The round beside other things.
    @Test fun now_underCarbsNeeded() = now(flat(), state = LockedNow.carbsNeeded, pump = LockedNow.carbsNeededPump)
    @Test fun now_swappedIn() = now(flat(), state = LockedNow.carbsNeeded, pump = LockedNow.carbsNeededPump) { rule.onNodeWithText("12 of 30 min").performClick() }
    @Test fun now_eatUnderPreBolus() = now(eat(), state = inRange().copy(preBolus = pending()))
    @Test fun now_three() = now(flat(), state = LockedNow.two, pump = LockedNow.carbsNeededPump)
    @Test fun now_threeList() = now(flat(), state = LockedNow.two, pump = LockedNow.carbsNeededPump) { rule.onNodeWithText("2 more").performClick() }

    // The report over Now, and once the round has gone.
    @Test fun now_report() = now(controlIqOn(), counted().copy(shown = false))
    @Test fun now_reportCounted() = now(controlIqOn(), counted().copy(shown = false)) { rule.onNodeWithText("No").performClick() }
    @Test fun now_checkReport() = now(null, counted())
    @Test fun now_checkReportUnderPreBolus() = now(null, counted(), state = inRange().copy(preBolus = pending()))

    // The report.
    @Test fun report_question() = report(counted())
    @Test fun report_counted() = report(counted()) { rule.onNodeWithText("No").performClick() }
    @Test fun report_otherCarbs() = report(counted()) { rule.onNodeWithText("Yes").performClick() }
    @Test fun report_spoiled() = report(spoiled())
    @Test fun report_firstTest() = report(counted().copy(before = null)) { rule.onNodeWithText("No").performClick() }
    @Test fun report_controlIqOn() = report(counted(), round = null)

    // Large text: no figure and no button is cut.
    @Test fun large_start() { large(); start(StartCheck(0.0, null)) }
    @Test fun large_step1() { large(1.3f); now(controlIqOff()) }
    @Test fun large_step2() { large(1.3f); now(flat()) }
    @Test fun large_step3() { large(1.3f); now(eat().copy(risen = true, notLogged = true)) }
    @Test fun large_step4() { large(1.3f); now(level()) }
    @Test fun large_step5() { large(1.3f); now(controlIqOn(), counted()) }
    @Test fun large_underCarbsNeeded() { large(1.3f); now(flat(), state = LockedNow.carbsNeeded, pump = LockedNow.carbsNeededPump) }
    @Test fun large_largest() { large(); now(flat()) }
    @Test fun large_largestStep4() { large(); now(level()) }
    @Test fun large_report() { large(); report(counted()) { rule.onNodeWithText("No").performClick() } }

    private fun large(scale: Float = 1.6f) = RuntimeEnvironment.setFontScale(scale)

    private fun start(check: StartCheck) {
        rule.setContent { StartWired(FakeRounds(RoundState(check = check))) }
        rule.toTuning()
        rule.onNodeWithText("Start test").performScrollTo().performClick()
        take()
    }

    private fun now(round: RoundNow?, report: RoundReport? = null, state: NowState = inRange(), pump: PumpStatus = connected(), act: () -> Unit = {}) {
        rule.setContent { HarmonicApp(pump = FakePump(pump), now = FakeNow(state), rounds = FakeRounds(RoundState(round = round, report = report)), tuning = FakeTuning()) }
        act()
        take()
    }

    private fun report(report: RoundReport, round: RoundNow? = controlIqOn(), act: () -> Unit = {}) {
        val link = FakeRounds(RoundState(round = round, report = report))
        val panels = RoundPanels.of(link).apply { openReport(link.state) }
        alone { Column { ReportContent(report, panels, link, FakeNow(inRange()), listOf(45.0)) } }
        act()
        take()
    }

    private fun alone(content: @Composable () -> Unit) = rule.setContent {
        HarmonicTheme { Column(Modifier.fillMaxSize().background(HarmonicColors.Canvas).padding(horizontal = 20.dp, vertical = 12.dp)) { content() } }
    }

    private fun take() {
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/RoundPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path, screen = name == "now_endRound")
    }
}
