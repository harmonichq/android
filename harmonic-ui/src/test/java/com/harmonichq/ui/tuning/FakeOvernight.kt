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
import kotlinx.coroutines.CompletableDeferred

/** The overnight basal round with made-up values. It records what it is asked, and [state] stays as a test sets it. */
class FakeOvernight(state: OvernightState = OvernightState(check = StartCheck(0.0, null))) : OvernightLink {
    override var state by mutableStateOf(state)
    val asked = mutableListOf<String>()
    /** Start waits for this. */
    var hold: CompletableDeferred<Unit>? = null

    override fun askAtBedtime(on: Boolean) { asked += "ask $on"; state = state.copy(asksAtBedtime = on) }
    override fun dismissOffer() { asked += "dismiss"; state = state.copy(offered = false) }
    override suspend fun check() {}
    override suspend fun start(): Boolean {
        asked += "start"
        hold?.await()
        state = state.copy(round = nightOff(), offered = false)
        return true
    }
    override fun end() { asked += "end" }
    override fun reportShown() { asked += "shown"; state = state.copy(report = state.report?.copy(shown = true)) }
    override fun save(carbsEaten: Boolean?) { asked += "save $carbsEaten"; state = state.copy(report = state.report?.copy(answered = true)) }
}

/** The app with the night's switch on its page, as the real one has it. */
@Composable
fun NightWired(
    overnight: FakeOvernight, rounds: FakeRounds = FakeRounds(), tuning: FakeTuning = FakeTuning(Made.noRounds.copy(programmed = Made.lockProfile)),
    now: FakeNow = remember { FakeNow(inRange()) }, pump: FakePump = remember { FakePump(connected(onBoard = 0.0)) },
) {
    HarmonicApp(
        pump = pump, now = now, insights = FakeInsights(Made.threeNights), tuning = tuning,
        rounds = rounds, carbRiseTest = RoundStart(rounds.state.startable) {}, overnight = overnight, askAtBedtime = true,
    )
}

// The lock's three steps, made up.
fun nightOff() = OvernightNow(OvernightStep.ControlIqOff, ControlIq.On)
fun morning() = OvernightNow(OvernightStep.Morning, ControlIq.Off, hours = 3 to 6, drift = 6)
fun nightOn() = OvernightNow(OvernightStep.ControlIqOn, ControlIq.Off)

/** The lock's report: 12 mg/dL over 6 hours, and 0.89 a rate that would have held. */
fun countedNight() = OvernightReport(ready = true, measured = MeasuredNight(Made.testNights(0.89).single().copy(drift = 12.0), 6), shown = true)
fun spoiledNight() = OvernightReport(ready = true, spoiled = SpoiledNight("Bolus", NOW_MS - 4 * 60_000L), shown = true)
