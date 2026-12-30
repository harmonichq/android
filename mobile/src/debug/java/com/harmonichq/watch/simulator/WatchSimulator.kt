package com.harmonichq.watch.simulator

import android.content.Context
import android.os.PowerManager
import com.harmonichq.android.HarmonicPreBolus
import com.harmonichq.android.HarmonicSuggestions
import com.harmonichq.android.SuggestionsOnWatch
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.ControlX2Quotes
import com.harmonichq.bolus.LoggedCarbs
import com.harmonichq.watch.AndroidRecognizer
import com.harmonichq.watch.ConnectIqWatch
import com.harmonichq.watch.HarmonicWatch
import com.harmonichq.watch.SdkGarminConnect
import com.harmonichq.watch.WatchLink
import com.harmonichq.watch.WatchMeals
import com.harmonichq.watch.WatchSound
import com.jwoglom.controlx2.DataStore
import com.jwoglom.controlx2.Prefs
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BolusCalcDataSnapshotResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBGResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File

/**
 * Debug builds only. Harmonic's watch link, as the app runs it, joined to the
 * Connect IQ simulator on this computer instead of a watch, with a
 * [SimulatedPump], [MadeUpGlucose], [MadeUpAdvice] and [MadeUpMeals] in place of the pump, Dexcom, the forecast, and SparkyFitness and Claude. The
 * watch's messages go through the same [ConnectIqWatch], bolus layer and
 * calculator as in the app. Garmin's SDK runs in its tethered mode: the app
 * listens on port 7381, and `adb forward tcp:7381 tcp:7381` joins it to the
 * simulator (garmin repo, `docs/simulator.md`).
 *
 * The SDK is one per process, so the app's own watch link is stopped first.
 */
object WatchSimulator {
    class Running(
        val pump: SimulatedPump,
        val glucose: MadeUpGlucose,
        val advice: MadeUpAdvice,
        val watch: ConnectIqWatch,
        /** The same link with its answers in the log, for [speak]. */
        val logged: WatchLink,
        val meals: WatchMeals,
        val scope: CoroutineScope,
    )

    @Volatile var running: Running? = null
        private set
    /** Puts what the recording says in the log, for made-up speech. */
    @Volatile private var says = false

    /** An [answer] with no word of his in it. */
    private fun sizes(answer: Map<String, Any>) = answer.map { (key, value) ->
        "$key " + when {
            key == "type" -> value
            value is String -> "${value.length} letters"
            value is List<*> -> "${value.size} in it"
            else -> "a number"
        }
    }.joinToString()

    /** Starts the link, once per process. Call it on the main thread. */
    fun start(context: Context) {
        if (running != null) return
        if (Timber.treeCount == 0) Timber.plant(Timber.DebugTree())
        val app = context.applicationContext
        HarmonicWatch.stop()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds = DataStore()
        lateinit var requests: BolusRequests
        val pump = SimulatedPump { answer -> onAnswer(answer, ds, requests) }
        requests = BolusRequests.open(File(app.filesDir, "watch-simulator/bolus"), pump)
        val quotes = ControlX2Quotes(ds, { _, messages -> messages.forEach(pump::send) }, { requests.lastBolus() })
        val glucose = MadeUpGlucose(scope)
        val advice = MadeUpAdvice(pump, glucose) { requests }
        // Deliver looks at it. Not InsulinActionsOn, which also lets the app's own service start.
        Prefs(app).setInsulinDeliveryActions(true)
        HarmonicSuggestions.useForTesting(advice.sources())
        HarmonicSuggestions.settings(app).run { turnBoluses(true); turnCarbs(true) }
        HarmonicSuggestions.start(app)
        val carbs = { it: LoggedCarbs -> Timber.tag(SimulatedPump.TAG).i("carb log: ${it.grams} g"); Unit }
        val meals = MadeUpMeals(app)
        val power = app.getSystemService(PowerManager::class.java)
        val recognizers = { AndroidRecognizer.all(app) }
        val watch = ConnectIqWatch(
            SdkGarminConnect(app, toSimulator = true), { requests }, quotes, glucose, pump, HarmonicPreBolus.of(app),
            advice = SuggestionsOnWatch(app, carbLog = carbs), meals = meals.onWatch, power = power, recognizers = recognizers,
        )
        watch.start()
        val logged = WatchLink({ if (it["type"] != "state") Timber.tag(SimulatedPump.TAG).i("answer: ${if (says) it else sizes(it)}") }, { requests }, quotes, glucose, pump, meals = meals.onWatch, sound = WatchSound(scope, power, recognizers))
        running = Running(pump, glucose, advice, watch, logged, meals.onWatch, scope)
        Timber.tag(SimulatedPump.TAG).i("started: tethered Connect IQ on port 7381, simulated pump, made-up readings")
    }

    /** Asks him for [what] from a reading taken now, with the amount, and whether it is a muted time, as last given. */
    fun ask(what: MadeUpAdvice.Asks?, hundredths: Int?, grams: Int?, quiet: Boolean?) = running?.run {
        what?.let { advice.asks = it }
        hundredths?.let { advice.hundredths = it }
        grams?.let { advice.grams = it }
        quiet?.let { advice.quiet = it }
        glucose.now()
    }

    /** [recording], made-up speech, is spoken into the watch in [afterS] seconds, when the screen can be off. What comes of it is in the log, its words only when it [says] so. */
    fun speak(context: Context, recording: File, afterS: Int, says: Boolean) = running?.run {
        WatchSimulator.says = says
        val power = context.getSystemService(PowerManager::class.java)
        scope.launch {
            delay(afterS * 1000L)
            Timber.tag(SimulatedPump.TAG).i("speaking: speak ${meals.speak}, screen on ${power.isInteractive}")
            MadeUpMeals.speak(logged, recording)
        }
    }

    fun stop() {
        val r = running ?: return
        running = null
        r.watch.stop()
        HarmonicSuggestions.useForTesting(HarmonicSuggestions.Sources())
        r.pump.stop()
        r.scope.cancel()
        Timber.tag(SimulatedPump.TAG).i("stopped")
    }

    /** The pump's answers go where ControlX2's would: the calculator's to its store, every one to the bolus layer. */
    private fun onAnswer(answer: Message, ds: DataStore, requests: BolusRequests) {
        when (answer) {
            is BolusCalcDataSnapshotResponse -> ds.bolusCalcDataSnapshot.postValue(answer)
            is LastBGResponse -> ds.bolusCalcLastBG.postValue(answer)
        }
        // As CommService hands every pump message to both.
        HarmonicSuggestions.onPumpMessage(answer)
        requests.onPumpMessage(answer)
    }
}
