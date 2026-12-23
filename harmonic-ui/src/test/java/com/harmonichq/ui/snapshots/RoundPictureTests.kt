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
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicTheme
import com.harmonichq.ui.tuning.ControlIq
import com.harmonichq.ui.tuning.FakeRounds
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.ReportContent
import com.harmonichq.ui.tuning.RoundCard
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
 * The carb-rise test (#221) in the states docs/design/tuning.md lists, dark, 360 dp wide: the start panel in the
 * app, and the round's card and report each by itself. None shows the round on Now, whose layout is open (#238). Every value is made up.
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

    // The card at each step.
    @Test fun card_step1() = card(controlIqOff())
    @Test fun card_step2() = card(flat())
    @Test fun card_step2Back() = card(flat().copy(flatMinutes = 34, controlIq = ControlIq.Unknown, canLog = true))
    @Test fun card_step2NotToday() = card(flat().copy(notToday = true))
    @Test fun card_step3() = card(eat())
    @Test fun card_step3Ate() = card(eat().copy(risen = true))
    @Test fun card_step3NotificationsOff() = card(eat().copy(notificationsOff = true))
    @Test fun card_step3Logging() = card(eat().copy(canLog = false, logging = true))
    @Test fun card_step3NotLogged() = card(eat().copy(notLogged = true))
    @Test fun card_step4() = card(level())
    @Test fun card_step4Late() = card(level().copy(sinceCarbs = 100, rise = 57))
    @Test fun card_step5() = card(controlIqOn(), counted().copy(answered = true))
    @Test fun card_step5New() = card(controlIqOn(), counted())
    @Test fun card_step5Unknown() = card(controlIqOn().copy(controlIq = ControlIq.Unknown), RoundReport(ready = false))
    @Test fun card_carbsAskedFor() = card(flat(), carbsNeeded = 15)
    @Test fun card_endRound() = card(level()) { rule.onNodeWithContentDescription("End round").performClick() }

    // The report.
    @Test fun report_question() = report(counted())
    @Test fun report_counted() = report(counted()) { rule.onNodeWithText("No").performClick() }
    @Test fun report_otherCarbs() = report(counted()) { rule.onNodeWithText("Yes").performClick() }
    @Test fun report_spoiled() = report(spoiled())
    @Test fun report_firstTest() = report(counted().copy(before = null, after = null)) { rule.onNodeWithText("No").performClick() }
    @Test fun report_controlIqOn() = report(counted(), round = null)

    // Large text: nothing is cut.
    @Test fun large_start() { large(); start(StartCheck(0.0, null)) }
    @Test fun large_step1() { large(); card(controlIqOff()) }
    @Test fun large_step3() { large(); card(eat()) }
    @Test fun large_step4() { large(); card(level()) }
    @Test fun large_report() { large(); report(counted()) { rule.onNodeWithText("No").performClick() } }

    private fun large() = RuntimeEnvironment.setFontScale(1.6f)

    private fun start(check: StartCheck) {
        rule.setContent { StartWired(FakeRounds(RoundState(check = check))) }
        rule.toTuning()
        rule.onNodeWithText("Start test").performScrollTo().performClick()
        take()
    }

    private fun card(round: RoundNow, report: RoundReport? = null, carbsNeeded: Int? = null, act: () -> Unit = {}) {
        alone { RoundCard(round, report, carbsNeeded, FakeRounds()) {} }
        act()
        take()
    }

    private fun report(report: RoundReport, round: RoundNow? = controlIqOn(), act: () -> Unit = {}) {
        val link = FakeRounds(RoundState(round = round, report = report))
        val panels = RoundPanels().apply { openReport(link.state) }
        alone { Column { ReportContent(report, panels, link, FakeNow(inRange())) } }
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
        rule.picture(path, screen = name == "card_endRound")
    }
}
