package com.harmonichq.bolus

import android.os.SystemClock
import com.jwoglom.controlx2.DataStore
import com.jwoglom.controlx2.shared.util.SendType
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.calculator.BolusCalcDecision
import com.jwoglom.pumpx2.pump.messages.calculator.BolusCalculatorBuilder
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.BolusCalcDataSnapshotRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQIOBRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBGRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BolusCalcDataSnapshotResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBGResponse
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * ControlX2's Bolus window calculator, as a [BolusQuotes]: the same
 * calculator over the same pump answers,
 * which `MainActivity` keeps in ControlX2's [DataStore].
 *
 * The pump's bolus settings and insulin on board are asked for again when
 * they are over a minute old, or from before [lastBolus] was sent or ended, never
 * from the cache, as the Bolus window does.
 * The blood sugar is Harmonic's own (Dexcom Share, or what he typed); with
 * none, the pump's last blood sugar is left out too, so the dose is for the
 * carbs alone. No condition is excluded: Harmonic asks none of the Bolus
 * window's questions, so the calculator's own choices stand. The quote is the
 * calculator's total, carbs and correction, in hundredths as it rounds them;
 * [Quote.of] takes On board as what the total leaves of them, so the recap
 * adds up to the dose.
 *
 * Build it on the main thread: it follows [DataStore]'s LiveData for as long
 * as the process lives, as Now does.
 */
class ControlX2Quotes(
    private val ds: DataStore,
    private val sendPumpCommands: (SendType, List<Message>) -> Unit,
    private val lastBolus: () -> Answer?,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val waitMs: Long = 10_000,
) : BolusQuotes {
    @Volatile private var settingsAt: Long? = null
    /** [lastBolus] as the settings came in. */
    @Volatile private var settingsAfter: Answer? = null
    @Volatile private var lastBgAt: Long? = null

    init {
        ds.bolusCalcDataSnapshot.observeForever { settingsAfter = lastBolus(); settingsAt = it?.let { clockMs() } }
        ds.bolusCalcLastBG.observeForever { lastBgAt = it?.let { clockMs() } }
    }

    override suspend fun quote(carbs: Int, bloodSugar: Int?): Quote? {
        withTimeoutOrNull(waitMs) {
            while (!fresh()) {
                val asOf = lastBolus()
                sendPumpCommands(SendType.STANDARD, listOf(ControlIQIOBRequest(), BolusCalcDataSnapshotRequest(), LastBGRequest()))
                // A bolus sent or ended meanwhile: what comes can be from before it, so it is asked for again.
                while (!fresh() && lastBolus() == asOf) delay(100)
            }
        } ?: return null
        val settings = ds.bolusCalcDataSnapshot.value ?: return null
        val calculator = buildBolusCalculator(settings, ds.bolusCalcLastBG.value?.takeIf { bloodSugar != null }, carbs, bloodSugar)
        val units = bolusCalcDecision(calculator).units ?: return null
        // The dose, the carbs and the correction as the calculator gives them; On board is what it took off.
        return Quote.of(
            carbs, bloodSugar, units.total, units.fromCarbs, units.fromBG,
            carbRatio = settings.carbRatio, target = settings.targetBg, correctionFactor = settings.isf,
        )
    }

    private fun fresh(): Boolean {
        val now = clockMs()
        return listOf(settingsAt, lastBgAt).all { it != null && now - it < FRESH_MS } && settingsAfter == lastBolus()
    }

    companion object {
        /** How long the pump's bolus settings and insulin on board are used before they are asked for again. */
        const val FRESH_MS = 60_000L
    }
}

// ControlX2's Bolus window calculator, kept when its screen went: no units typed and no
// condition excluded, as Harmonic asks for neither.
private fun buildBolusCalculator(
    dataSnapshot: BolusCalcDataSnapshotResponse?,
    lastBG: LastBGResponse?,
    carbsGrams: Int?,
    bgMgdl: Int?,
): BolusCalculatorBuilder {
    Timber.i("buildBolusCalculator: INPUT carbs=$carbsGrams bg=$bgMgdl dataSnapshot=$dataSnapshot lastBG=$lastBG")
    val bolusCalc = BolusCalculatorBuilder()
    if (dataSnapshot != null) bolusCalc.onBolusCalcDataSnapshotResponse(dataSnapshot)
    if (lastBG != null) bolusCalc.onLastBGResponse(lastBG)
    bolusCalc.setInsulinUnits(null)
    bolusCalc.setCarbsValueGrams(carbsGrams)
    bolusCalc.setGlucoseMgdl(bgMgdl)
    return bolusCalc
}

private fun bolusCalcDecision(bolusCalc: BolusCalculatorBuilder): BolusCalcDecision {
    val decision = bolusCalc.build().parse()
    Timber.i("bolusCalcDecision: OUTPUT units=${decision.units} conditions=${decision.conditions}")
    return decision
}
