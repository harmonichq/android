package com.harmonichq.ui.tuning

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.harmonichq.ui.insights.FakeInsights
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.insights.RoundStart
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp

/** The carb ratio round with made-up values. It records what it is asked, and [state] stays as a test sets it. */
class FakeCarbRatio(state: CarbRatioState = CarbRatioState(check = StartCheck(0.0, null))) : CarbRatioLink {
    override var state by mutableStateOf(state)
    val asked = mutableListOf<String>()

    override suspend fun check() {}
    override suspend fun start(grams: Int): Boolean {
        asked += "start $grams"
        state = state.copy(round = ratioOff().copy(grams = grams))
        return true
    }
    override fun end() { asked += "end" }
    override fun done() { asked += "done" }
    override fun reportShown() { asked += "shown" }
    override fun save(otherCarbs: Boolean?) { asked += "save $otherCarbs"; state = state.copy(report = state.report?.copy(answered = true)) }
}

/** The app with Carb ratio's Start test, which the real one does not have before Now has the round's card. */
@Composable
fun RatioWired(
    ratio: FakeCarbRatio, panels: CarbRatioPanels = remember { CarbRatioPanels() }, rounds: FakeRounds = FakeRounds(), overnight: FakeOvernight = FakeOvernight(),
    tuning: FakeTuning = FakeTuning(Made.everySource),
) {
    val pump = remember { FakePump(connected(onBoard = 0.0)) }
    val now = remember { FakeNow(inRange()) }
    val insights = remember { FakeInsights(Made.severalMoves) }
    HarmonicApp(
        pump = pump, now = now, insights = insights, tuning = tuning, rounds = rounds, carbRiseTest = RoundStart(rounds.state.startable) {},
        overnight = overnight, carbRatio = ratio, carbRatioPanels = panels, startsCarbRatio = true,
    )
}

// The lock's five steps, made up.
fun ratioOff() = CarbRatioNow(RoundStep.ControlIqOff, 20, ControlIq.On)
fun ratioFlat() = CarbRatioNow(RoundStep.Flat, 20, ControlIq.Off, flatMinutes = 12)
fun ratioBolus() = CarbRatioNow(RoundStep.Eat, 20, ControlIq.Off)
fun ratioEat() = CarbRatioNow(RoundStep.Eat, 20, ControlIq.Off, bolused = true, canSayAte = true)
fun ratioLevel() = CarbRatioNow(RoundStep.Level, 20, ControlIq.Off, sinceBolus = 80, change = 22)
fun ratioOn() = CarbRatioNow(RoundStep.ControlIqOn, 20, ControlIq.Off)

/** The lock's report: from 118 to 131, and 8.8 a ratio that would have ended level. */
fun countedRatio() = CarbRatioReport(ready = true, measured = Made.ratioTests(8.8).single(), shown = true)
fun spoiledRatio() = CarbRatioReport(ready = true, spoiled = Spoiled("Bolus", NOW_MS - 4 * 60_000L, RoundStep.Level), shown = true)
