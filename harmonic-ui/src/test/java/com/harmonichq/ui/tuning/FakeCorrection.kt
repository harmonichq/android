package com.harmonichq.ui.tuning

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.harmonichq.ui.insights.Estimate
import com.harmonichq.ui.insights.FakeInsights
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.insights.RoundStart
import com.harmonichq.ui.insights.TuningReading
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.shell.HarmonicApp
import java.time.LocalDateTime
import kotlinx.coroutines.CompletableDeferred

/** The overnight correction round with made-up values. It records what it is asked, and [state] stays as a test sets it. */
class FakeCorrection(state: CorrectionState = CorrectionState(lowAlert = LowAlert.On(70), check = StartCheck(0.1, null))) : CorrectionLink {
    override var state by mutableStateOf(state)
    val asked = mutableListOf<String>()
    /** Start waits for this. */
    var hold: CompletableDeferred<Unit>? = null

    override fun askAtBedtime(on: Boolean) { asked += "ask $on"; state = state.copy(asksAtBedtime = on) }
    override fun dismissOffer() { asked += "dismiss"; state = state.copy(offered = false) }
    override suspend fun check() {}
    override suspend fun start(): Boolean { asked += "start"; hold?.await(); state = state.copy(round = correctionBolus(), offered = false); return true }
    override fun end() { asked += "end" }
    override fun reportShown() { asked += "shown"; state = state.copy(report = state.report?.copy(shown = true)) }
    override fun save(carbsEaten: Boolean?) { asked += "save $carbsEaten"; state = state.copy(report = state.report?.copy(answered = true)) }
}

/** The app with the round's switch on its page, as the real one has it, and the other night's own [overnight]. */
@Composable
fun CorrectionWired(
    correction: FakeCorrection, tuning: FakeTuning = FakeTuning(Made.everySource), now: FakeNow = remember { FakeNow(inRange()) },
    pump: FakePump = remember { FakePump(connected(onBoard = 0.1)) }, overnight: FakeOvernight = remember { FakeOvernight(OvernightState()) },
) = HarmonicApp(
    pump = pump, now = now, insights = FakeInsights(Made.severalMoves), tuning = tuning,
    rounds = remember { FakeRounds(RoundState()) }, carbRiseTest = RoundStart(true) {}, overnight = overnight, askAtBedtime = true, correction = correction,
)

// The lock's four steps, made up.
fun correctionOffer(alert: LowAlert = LowAlert.On(70)) = CorrectionState(asksAtBedtime = true, offered = true, lowAlert = alert, check = StartCheck(0.1, null))
fun correctionBolus() = CorrectionNow(CorrectionStep.Bolus, ControlIq.On)
fun correctionOff() = CorrectionNow(CorrectionStep.ControlIqOff, ControlIq.On, bolused = true)
fun correctionMorning() = CorrectionNow(CorrectionStep.Morning, ControlIq.Off, bolused = true, hours = 3 to 7, drop = 74)
fun correctionOn() = CorrectionNow(CorrectionStep.ControlIqOn, ControlIq.Off, bolused = true)

/** The lock's report: down 118, 44 mg/dL/U, and a range a little narrower with it. */
fun countedCorrection() = CorrectionReport(
    ready = true, shown = true,
    measured = MeasuredCorrection(TuningReading(LocalDateTime.of(2026, 12, 21, 23, 4), 44.0, from = 236.0, to = 118.0), 118.0, Estimate(47.0, 40.0, 54.0, margin = 14.0), Estimate(46.0, 40.0, 52.0, margin = 13.0)),
)
fun spoiledCorrection() = CorrectionReport(ready = true, shown = true, spoiled = SpoiledCorrection("Bolus", NOW_MS - 4 * 60_000L))
