package com.harmonichq.ui.now

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import kotlinx.coroutines.CompletableDeferred

/** Where Google's number keyboard starts on the design's 360 x 780 dp, as measured on the emulator, under its status bar. */
const val KEYBOARD_TOP = 477
const val STATUS_BAR = 24

/** What Harmonic's column has: its answer, nothing yet, or the longest reason the app gives for having none. */
internal enum class Harmonics { ANSWER, WAITING, ERROR }
const val LONG_ERROR = "Could not read the pump's On board or profile"

/** One Bolus panel at large text (#292), with made-up values: [kind], its text size, and what Harmonic's column has. */
internal data class LargeText(val kind: Kind, val scale: Float, val harmonics: Harmonics = Harmonics.ANSWER) {
    private val finish get() = kind == Kind.Finish
    private val onBoard get() = if (finish) 3.40 else 0.80
    private val link = FakeNow(if (finish) inRange().copy(preBolus = pending()) else inRange().copy(readings = day(212))).also {
        it.onBoard = onBoard
        if (harmonics == Harmonics.WAITING) it.harmonicHold = CompletableDeferred()
        it.harmonic = {
            when {
                harmonics == Harmonics.ERROR -> HarmonicAnswer("o1", error = LONG_ERROR)
                finish -> adding(142, lowest = 128, acting = 290)
                kind == Kind.PreBolus -> adding(212, lowest = 168, acting = 112, grams = 0)
                else -> adding(212, lowest = 168, acting = 65)
            }
        }
    }

    /** The app at [scale], which every case of one test shares: Android keeps it for the whole phone. */
    @Composable
    fun Content() = HarmonicApp(pump = FakePump(connected(onBoard = onBoard)), now = link)

    /** Opens the first step with its boxes filled in. */
    fun enter(rule: AndroidComposeTestRule<*, ComponentActivity>) {
        rule.onNodeWithText(if (finish) "Finish" else "Bolus").performClick()
        if (kind == Kind.PreBolus) rule.onNode(isToggleable() and hasText("Pre-bolus")).performClick()
        else rule.onNode(hasSetTextAction() and hasText("Carbs", substring = true)).performTextInput("45")
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
    }

    fun next(rule: AndroidComposeTestRule<*, ComponentActivity>) {
        rule.onNodeWithText("Next").performClick()
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
    }
}
