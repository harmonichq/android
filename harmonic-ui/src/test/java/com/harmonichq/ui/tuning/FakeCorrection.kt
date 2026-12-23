package com.harmonichq.ui.tuning

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.harmonichq.ui.insights.Estimate
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.insights.TuningReading
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicTheme
import java.time.LocalDateTime

/** The overnight correction round with made-up values. It records what it is asked, and [state] stays as a test sets it. */
class FakeCorrection(state: CorrectionState = CorrectionState(lowAlert = LowAlert.On(70), check = StartCheck(0.1, null))) : CorrectionLink {
    override var state by mutableStateOf(state)
    val asked = mutableListOf<String>()

    override fun askAtBedtime(on: Boolean) { asked += "ask $on"; state = state.copy(asksAtBedtime = on) }
    override fun dismissOffer() { asked += "dismiss" }
    override suspend fun check() {}
    override suspend fun start(): Boolean { asked += "start"; state = state.copy(round = correctionBolus()); return true }
    override fun end() { asked += "end" }
    override fun reportShown() { asked += "shown" }
    override fun save(carbsEaten: Boolean?) { asked += "save $carbsEaten"; state = state.copy(report = state.report?.copy(answered = true)) }
}

/** The round's panels over nothing: the app does not have them before Now has the round's card. */
@Composable
fun CorrectionWired(correction: FakeCorrection, panels: CorrectionPanels, tuning: FakeTuning = FakeTuning(Made.everySource), onStarted: () -> Unit = {}) = HarmonicTheme {
    Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) {
        CorrectionPanelHost(panels, correction, tuning, remember { FakeNow(inRange()) }, remember { FakePump(connected(onBoard = 0.1)) }, onStarted)
    }
}

// The lock's four steps, made up.
fun correctionBolus() = CorrectionNow(CorrectionStep.Bolus, ControlIq.On)
fun correctionOff() = CorrectionNow(CorrectionStep.ControlIqOff, ControlIq.On)
fun correctionMorning() = CorrectionNow(CorrectionStep.Morning, ControlIq.Off, hours = 3 to 7, drop = 74)
fun correctionOn() = CorrectionNow(CorrectionStep.ControlIqOn, ControlIq.Off)

/** The lock's report: down 118, 44 mg/dL/U, and a range a little narrower with it. */
fun countedCorrection() = CorrectionReport(
    ready = true, shown = true,
    measured = MeasuredCorrection(TuningReading(LocalDateTime.of(2026, 12, 21, 23, 4), 44.0, from = 236.0, to = 118.0), 118.0, Estimate(47.0, 40.0, 54.0, margin = 14.0), Estimate(46.0, 40.0, 52.0, margin = 13.0)),
)
fun spoiledCorrection() = CorrectionReport(ready = true, shown = true, spoiled = SpoiledCorrection("Bolus", NOW_MS - 4 * 60_000L))
