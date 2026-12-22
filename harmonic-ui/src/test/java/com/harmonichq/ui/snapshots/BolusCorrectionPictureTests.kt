package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.HarmonicAnswer
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.day
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.pending
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The Bolus panel's Correction switch (#165) in every state docs/design/bolus-correction.md lists, at
 * its 360 x 780 dp, dark. Made-up numbers from [FakeNow]: 45 g, 1 U per 10 g, target 110, 1 U per 34,
 * 0.80 U on board (3.40 U for Finish).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class BolusCorrectionPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    // Step one, entry.
    @Test fun entry_aboveTarget_on() = panel(212)
    @Test fun entry_aboveTarget_off() = panel(212) { correctionOff() }
    @Test fun entry_belowTarget_on() = panel(96)
    @Test fun entry_belowTarget_off() = panel(96) { correctionOff() }
    @Test fun entry_below70_on() = panel(62)
    @Test fun entry_below70_off() = panel(62) { correctionOff() }
    /** 0.58 U of correction, all of it covered by the 0.80 U on board. */
    @Test fun entry_onBoardCovers() = panel(130)
    @Test fun entry_noBloodSugar() = panel(null)
    @Test fun entry_preBolus() = panel(212) { rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick() }
    @Test fun entry_finish_off() = panel(142, finish = true) { correctionOff() }

    // Step two, the comparison with Harmonic.
    @Test fun compare_aboveTarget_off() = panel(212) { correctionOff(); next() }
    @Test fun compare_belowTarget_on() = panel(96) { next() }
    @Test fun compare_below70_off() = panel(62) { correctionOff(); next() }
    @Test fun compare_finish_off() = panel(142, finish = true) { correctionOff(); next() }
    @Test fun compare_typed_off() = panel(212) { correctionOff(); next(); dose("4.00") }

    // Step three, the recap.
    @Test fun recap_aboveTarget_off() = panel(212) { correctionOff(); next(); next() }
    @Test fun recap_belowTarget_on() = panel(96) { next(); next() }
    @Test fun recap_belowTarget_off() = panel(96) { correctionOff(); next(); next() }
    @Test fun recap_below70_off() = panel(62) { correctionOff(); next(); next() }
    @Test fun recap_noBloodSugar() = panel(null) { next(); next() }
    @Test fun recap_typed_off() = panel(212) { correctionOff(); next(); dose("4.00"); next() }
    @Test fun recap_typed_below70_off() = panel(62) { correctionOff(); next(); dose("4.00"); next() }
    @Test fun recap_finish_off() = panel(142, finish = true) { correctionOff(); next(); next() }

    private fun correctionOff() {
        rule.onNode(isToggleable() and hasText("Correction")).performClick()
        rule.mainClock.advanceTimeBy(300)
    }

    private fun next() {
        rule.onNodeWithText("Next").performClick()
        rule.mainClock.advanceTimeBy(300)
    }

    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasText(label, substring = true))

    private fun dose(units: String) {
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput(units)
    }

    /** Made up to fill the column as the locked pictures do; not what the rule would say for 45 g. */
    private fun harmonic(bg: Int?) = HarmonicAnswer("o1", bloodSugar = bg, lowest = bg?.plus(66), bolusInsulinActing = 112, carbsOnBoard = 57, required = when { bg == null || bg < 70 -> 0; bg < 110 -> 80; else -> 410 })

    /** The panel over Now with 45 g in it, at [bg] or with no reading; then [act]. */
    private fun panel(bg: Int?, finish: Boolean = false, act: () -> Unit = {}) {
        val readings = if (bg == null) day(212, lastAgoMin = 52) else day(bg, if (bg < 110) Trend.FORTY_FIVE_DOWN else Trend.FORTY_FIVE_UP)
        val onBoard = if (finish) 3.40 else 0.80
        val link = FakeNow(inRange().copy(readings = readings, preBolus = if (finish) pending() else null))
        link.onBoard = onBoard
        link.harmonic = { harmonic(bg) }
        rule.setContent { HarmonicApp(pump = FakePump(connected(onBoard = onBoard)), now = link) }
        rule.onNodeWithText(if (finish) "Finish" else "Bolus").performClick()
        field("Carbs").performTextInput("45")
        rule.mainClock.advanceTimeBy(300)
        act()
        rule.waitForIdle()
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/BolusCorrectionPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
