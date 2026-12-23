package com.harmonichq.ui.tuning

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithText
import com.harmonichq.ui.insights.Estimate
import java.time.LocalDateTime
import com.harmonichq.ui.insights.RoundStart
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import kotlinx.coroutines.CompletableDeferred

/** The carb-rise test with made-up values. It records what it is asked, and [state] stays as a test sets it. */
class FakeRounds(state: RoundState = RoundState(check = StartCheck(0.0, null))) : RoundLink {
    override var state by mutableStateOf(state)
    val asked = mutableListOf<String>()
    var starts = true
    /** Start waits for this. */
    var hold: CompletableDeferred<Unit>? = null

    override suspend fun check() {}
    override suspend fun start(grams: Int): Boolean {
        asked += "start $grams"
        hold?.await()
        if (starts) state = state.copy(round = controlIqOff())
        return starts
    }
    override fun end() { asked += "end" }
    override fun done() { asked += "done" }
    override fun undo() { asked += "undo" }
    override fun undoOver() { asked += "undo over"; state = state.copy(round = state.round?.copy(undo = false)) }
    override fun reportShown() { asked += "shown"; state = state.copy(report = state.report?.copy(shown = true)) }
    override fun save(otherCarbs: Boolean?) { asked += "save $otherCarbs"; state = state.copy(report = state.report?.copy(answered = true)) }
}

/** The app with Start on the correction factor, as the real one has it. */
@Composable
fun StartWired(rounds: FakeRounds, now: FakeNow = FakeNow(inRange())) {
    val panels = remember(rounds) { RoundPanels.of(rounds) }
    HarmonicApp(
        pump = FakePump(connected(onBoard = 0.0)), now = now, rounds = rounds, roundPanels = panels,
        carbRiseTest = RoundStart(rounds.state.canStart, panels::openStart),
    )
}

/** To Insights' Tuning tab, whose rows open the settings' pages. */
fun ComposeTestRule.toTuning() {
    onNodeWithContentDescription("Insights").performClick()
    onNodeWithText("Tuning", useUnmergedTree = true).performClick()
}

/** To [setting]'s page, where its tests are. */
fun ComposeTestRule.toPage(setting: String = "Correction factor") {
    toTuning()
    onNodeWithText(setting).performScrollTo().performClick()
}

/** Start on [test]'s row, "carb-rise test". */
fun ComposeTestRule.start(test: String = "carb-rise test") = onNodeWithContentDescription("Start $test").performScrollTo()

/** [test]'s switch. */
fun ComposeTestRule.atBedtime(test: String = "overnight test") = onNodeWithContentDescription("Ask for $test at bedtime").performScrollTo()

/** [words] in the panel that is up: the page under it can say them too. */
fun ComposeTestRule.inPanel(words: String) = onAllNodesWithText(words).onLast()

// The lock's five steps, made up.
fun controlIqOff() = RoundNow(RoundStep.ControlIqOff, 15, ControlIq.On)
fun flat() = RoundNow(RoundStep.Flat, 15, ControlIq.Off, flatMinutes = 12)
fun eat() = RoundNow(RoundStep.Eat, 15, ControlIq.Off, flatMinutes = 34, canLog = true)
fun level() = RoundNow(RoundStep.Level, 15, ControlIq.Off, flatMinutes = 34, sinceCarbs = 40, rise = 31)
fun controlIqOn() = RoundNow(RoundStep.ControlIqOn, 15, ControlIq.Off)

/** The lock's reports: 57 mg/dL for 15 g is 3.8 a gram, and at 10 g/U 38 mg/dL/U. */
fun counted() = RoundReport(ready = true, measured = Measured(LocalDateTime.of(2026, 12, 21, 14, 10), 57, 3.8, 38), before = Estimate(38.0, 30.0, 46.0, margin = 20.0), after = Estimate(38.0, 31.0, 45.0, margin = 18.0), shown = true)
fun spoiled() = RoundReport(ready = true, spoiled = Spoiled("Bolus", NOW_MS - 4 * 60_000L, RoundStep.Level), before = Estimate(38.0, 30.0, 46.0, margin = 20.0), shown = true)
