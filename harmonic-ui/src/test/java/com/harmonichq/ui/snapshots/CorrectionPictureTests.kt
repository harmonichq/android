package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.insights.BasalHeld
import com.harmonichq.ui.insights.Estimate
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.insights.SettingSuggestion
import com.harmonichq.ui.insights.Source
import com.harmonichq.ui.insights.TuningReading
import com.harmonichq.ui.insights.TuningState
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicTheme
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.carbsNeeded
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.suggested
import com.harmonichq.ui.tuning.CorrectionNow
import com.harmonichq.ui.tuning.CorrectionPage
import com.harmonichq.ui.tuning.CorrectionPanels
import com.harmonichq.ui.tuning.CorrectionReport
import com.harmonichq.ui.tuning.CorrectionState
import com.harmonichq.ui.tuning.CorrectionWired
import com.harmonichq.ui.tuning.FakeCorrection
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.LowAlert
import com.harmonichq.ui.tuning.StartCheck
import com.harmonichq.ui.tuning.bedtimeSwitch
import com.harmonichq.ui.tuning.correctionBolus
import com.harmonichq.ui.tuning.correctionMorning
import com.harmonichq.ui.tuning.correctionOff
import com.harmonichq.ui.tuning.correctionOffer
import com.harmonichq.ui.tuning.correctionOn
import com.harmonichq.ui.tuning.countedCorrection
import com.harmonichq.ui.tuning.spoiledCorrection
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime

/**
 * The overnight correction round (#225) as docs/design/tuning-rounds.md has it, dark, 360 dp wide: its switch on Correction factor's page, its
 * start panel, its report, its place on Now, and Bolus while it runs. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class CorrectionPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun correction_page() = page(BasalHeld.Known)
    @Test fun correction_pageNotTested() = page(BasalHeld.NotTested)
    @Test fun correction_pageOutside() = page(BasalHeld.OutsideRange)

    @Test fun correction_pageWaits() = page(BasalHeld.Known, waits)
    @Test fun correction_largePageWaits() { large(); page(BasalHeld.Known, waits) }
    @Test fun correction_pageWaitsForHours() = page(BasalHeld.Known, waitsForHours)
    @Test fun correction_largePageWaitsForHours() { large(); page(BasalHeld.Known, waitsForHours) }

    @Test fun correction_start() = start(LowAlert.On(70))
    @Test fun correction_startAlertOff() = start(LowAlert.Off)
    @Test fun correction_startBlocked() = start(LowAlert.Unknown, InTheWay("Overnight basal", "Outside range"))

    @Test fun correction_report() = report(countedCorrection())
    @Test fun correction_reportCounted() = report(countedCorrection()) { rule.onNodeWithText("No").performClick() }
    @Test fun correction_reportCarbs() = report(countedCorrection()) { rule.onNodeWithText("Yes").performClick() }
    @Test fun correction_reportSpoiled() = report(spoiledCorrection(), on = true)

    @Test fun correction_bolusStep1() = bolus(correctionBolus())
    @Test fun correction_bolusControlIqOff() = bolus(correctionOn())

    // Now's slot: the offer, each step and the report, alone and with others.
    @Test fun correction_nowOffer() = now(correctionOffer())
    @Test fun correction_nowOfferAlertOff() = now(correctionOffer(LowAlert.Off))
    @Test fun correction_nowOfferUnderSuggestion() = now(correctionOffer(), inRange().copy(suggestion = suggested()))
    @Test fun correction_nowStep1() = now(CorrectionState(round = correctionBolus()))
    @Test fun correction_nowStep2() = now(CorrectionState(round = correctionOff()))
    @Test fun correction_nowStep3() = now(CorrectionState(round = correctionMorning()))
    @Test fun correction_nowStep3NotificationsOff() = now(CorrectionState(round = correctionMorning().copy(notificationsOff = true)))
    @Test fun correction_nowStep4() = now(CorrectionState(round = correctionOn()))
    @Test fun correction_nowStep4Report() = now(CorrectionState(round = correctionOn(), report = countedCorrection()))
    @Test fun correction_nowUnderCarbsNeeded() = now(CorrectionState(round = correctionMorning()), inRange().copy(carbsNeeded = carbsNeeded()))
    @Test fun correction_nowReportLeft() = now(CorrectionState(report = countedCorrection()))
    @Test fun correction_largeNowOffer() { RuntimeEnvironment.setFontScale(1.3f); now(correctionOffer(LowAlert.Off)) }
    @Test fun correction_largeNowStep1() { large(); now(CorrectionState(round = correctionBolus())) }
    @Test fun correction_largeNowStep3() { large(); now(CorrectionState(round = correctionMorning().copy(notificationsOff = true))) }

    @Test fun correction_largeStart() { large(); start(LowAlert.Off) }
    @Test fun correction_largeReport() { large(); report(countedCorrection()) { rule.onNodeWithText("No").performScrollTo().performClick() } }
    @Test fun correction_largePage() { large(); page(BasalHeld.NotTested) }

    private fun large() = RuntimeEnvironment.setFontScale(1.6f)

    /** Two nights that agree on 34, and nothing else, with 45 on the pump. */
    private val waits = Made.everySource.copy(
        programmed = Made.oneSegment.map { it.copy(correction = 45) }, correctionFactor = Estimate(34.0, 25.0, 43.0, margin = 24.0), suggestions = emptyList(), strongerWaits = listOf(0 to 1440),
        sources = listOf(Source("Overnight corrections", listOf(33.0, 35.0).mapIndexed { i, it -> TuningReading(LocalDateTime.of(2026, 12, 3 + i, 23, 0), it, from = 236.0, to = 236 - 2.5 * it) }, "34")),
    )

    /** Two nights that agree on 60, with 30 on the pump until noon, which is suggested a step, and 90 after it, which is not. */
    private val waitsForHours = Estimate(60.0, 45.0, 75.0, margin = 24.0).let { e ->
        val sources = listOf(Source("Overnight corrections", listOf(59.0, 61.0).mapIndexed { i, it -> TuningReading(LocalDateTime.of(2026, 12, 3 + i, 23, 0), it, from = 236.0, to = 236 - 1.5 * it) }, "60"))
        Made.everySource.copy(
            programmed = listOf(0 to 30, 720 to 90).map { (start, factor) -> Made.oneSegment.single().copy(startMinutes = start, correction = factor) }, correctionFactor = e, sources = sources,
            suggestions = listOf(SettingSuggestion("setting:correction_factor:0:30>33", "Correction factor", 0, 720, 30.0, 33.0, e, "mg/dL/U", 0, sources)), strongerWaits = listOf(720 to 1440),
        )
    }

    private fun page(basal: BasalHeld, state: TuningState = Made.everySource) {
        val switch = FakeCorrection().bedtimeSwitch(basal)
        rule.setContent { HarmonicTheme { Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) { CorrectionPage(switch, state) } } }
        rule.onNodeWithText(if (state.strongerWaits.isEmpty()) "Ask to test at bedtime" else "Only with overnight corrections").performScrollTo()
        take()
    }

    private fun now(correction: CorrectionState, state: NowState = inRange()) {
        rule.setContent { CorrectionWired(FakeCorrection(correction), now = FakeNow(state)) }
        take()
    }

    private fun bolus(round: CorrectionNow) {
        rule.setContent { CorrectionWired(FakeCorrection(CorrectionState(round = round))) }
        rule.onAllNodesWithText("Bolus").filterToOne(hasClickAction()).performClick()
        take()
    }

    private fun start(lowAlert: LowAlert, inTheWay: InTheWay? = null) {
        val correction = FakeCorrection(CorrectionState(lowAlert = lowAlert, check = StartCheck(0.1, inTheWay)))
        rule.setContent { CorrectionWired(correction) }
        rule.runOnIdle { CorrectionPanels.of(correction).openStart() }
        take()
    }

    private fun report(report: CorrectionReport, on: Boolean = false, act: () -> Unit = {}) {
        val correction = FakeCorrection(CorrectionState(round = correctionOn().takeIf { !on }, report = report))
        rule.setContent { CorrectionWired(correction) }
        rule.runOnIdle { CorrectionPanels.of(correction).openReport() }
        act()
        take()
    }

    private fun take() {
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/CorrectionPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
