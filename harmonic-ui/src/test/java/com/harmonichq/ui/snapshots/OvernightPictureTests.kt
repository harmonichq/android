package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.LastTest
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.insights.Setting
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.carbsNeeded
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.suggested
import com.harmonichq.ui.tuning.ControlIq
import com.harmonichq.ui.tuning.FakeOvernight
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.NightWired
import com.harmonichq.ui.tuning.OvernightPanels
import com.harmonichq.ui.tuning.OvernightReport
import com.harmonichq.ui.tuning.OvernightState
import com.harmonichq.ui.tuning.StartCheck
import com.harmonichq.ui.tuning.countedNight
import com.harmonichq.ui.tuning.morning
import com.harmonichq.ui.tuning.nightOff
import com.harmonichq.ui.tuning.nightOn
import com.harmonichq.ui.tuning.spoiledNight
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
 * The overnight basal round (#223) as docs/design/tuning-rounds.md has it, dark, 360 dp wide: its page of
 * tests, its start panel, its report, its place on Now, and Bolus until Control-IQ is on. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class OvernightPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun night_page() = page(asks = true)

    @Test fun night_start() = start(StartCheck(0.0, null))
    @Test fun night_startLowAlertOff() = start(StartCheck(0.0, InTheWay("Low alert", "Off on pump")))

    @Test fun night_report() = report(countedNight())
    @Test fun night_reportCounted() = report(countedNight()) { rule.onNodeWithText("No").performClick() }
    @Test fun night_reportCarbs() = report(countedNight()) { rule.onNodeWithText("Yes").performClick() }
    @Test fun night_reportSpoiled() = report(spoiledNight(), on = true)

    @Test fun night_bolusControlIqOff() = bolus(ControlIq.Off)
    @Test fun night_bolusControlIqUnknown() = bolus(ControlIq.Unknown)

    // Now's slot: the offer, each step and the report, alone and with others.
    @Test fun night_nowOffer() = now(OvernightState(offered = true))
    @Test fun night_nowOfferUnderSuggestion() = now(OvernightState(offered = true), inRange().copy(suggestion = suggested()))
    @Test fun night_nowStep1() = now(OvernightState(round = nightOff()))
    @Test fun night_nowStep2() = now(OvernightState(round = morning()))
    @Test fun night_nowStep2NotificationsOff() = now(OvernightState(round = morning().copy(notificationsOff = true)))
    @Test fun night_nowStep3() = now(OvernightState(round = nightOn()))
    @Test fun night_nowStep3Report() = now(OvernightState(round = nightOn(), report = countedNight()))
    @Test fun night_nowStep3UnderCarbsNeeded() = now(OvernightState(round = nightOn()), inRange().copy(carbsNeeded = carbsNeeded()))
    @Test fun night_nowUnderCarbsNeeded() = now(OvernightState(round = morning()), inRange().copy(carbsNeeded = carbsNeeded()))
    @Test fun night_nowReportLeft() = now(OvernightState(report = countedNight()))
    @Test fun night_largeNowOffer() { RuntimeEnvironment.setFontScale(1.3f); now(OvernightState(offered = true)) }
    @Test fun night_largeNowStep2() { large(); now(OvernightState(round = morning())) }
    @Test fun night_largeNowStep3() { RuntimeEnvironment.setFontScale(1.3f); now(OvernightState(round = nightOn(), report = countedNight())) }

    @Test fun night_largeStart() { large(); start(StartCheck(0.0, null)) }
    @Test fun night_largeReport() { large(); report(countedNight()) { rule.onNodeWithText("No").performClick() } }
    @Test fun night_largeBolus() { large(); bolus(ControlIq.Unknown) }

    private fun large() = RuntimeEnvironment.setFontScale(1.6f)

    private fun now(night: OvernightState, state: NowState = inRange()) {
        rule.setContent { NightWired(FakeOvernight(night), now = FakeNow(state)) }
        take()
    }

    private fun page(asks: Boolean) {
        val nights = FakeTuning(Made.noRounds.copy(programmed = Made.lockProfile, testNights = Made.testNights(0.88, 0.92), lastTests = mapOf(Setting.Basal to LastTest(LocalDate.of(2026, 11, 12), 0.92))))
        rule.setContent { NightWired(FakeOvernight(OvernightState(asksAtBedtime = asks)), tuning = nights) }
        rule.toTuning()
        rule.onNodeWithText("Basal").performScrollTo().performClick()
        rule.onNodeWithText("Overnight test").performScrollTo().performClick()
        take()
    }

    private fun start(check: StartCheck) {
        val night = FakeOvernight(OvernightState(check = check))
        rule.setContent { NightWired(night) }
        rule.runOnIdle { OvernightPanels.of(night).openStart() }
        take()
    }

    private fun report(report: OvernightReport, on: Boolean = false, act: () -> Unit = {}) {
        val night = FakeOvernight(OvernightState(round = nightOn().takeIf { !on }, report = report))
        rule.setContent { NightWired(night) }
        rule.runOnIdle { OvernightPanels.of(night).openReport() }
        act()
        take()
    }

    private fun bolus(controlIq: ControlIq) {
        rule.setContent { NightWired(FakeOvernight(OvernightState(round = nightOn().copy(controlIq = controlIq)))) }
        rule.onNodeWithText("Bolus").performClick()
        take()
    }

    private fun take() {
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/OvernightPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
