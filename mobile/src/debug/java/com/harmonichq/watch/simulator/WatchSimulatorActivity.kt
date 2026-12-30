package com.harmonichq.watch.simulator

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import com.harmonichq.android.HarmonicSuggestions
import com.harmonichq.android.ListeningService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Debug builds only. Starts [WatchSimulator] and shows what the simulated pump
 * and the made-up readings are doing, once a second. Opened over adb, which
 * holds DUMP; other apps cannot open it:
 *
 *   adb shell am start -n com.harmonichq.android/com.harmonichq.watch.simulator.WatchSimulatorActivity
 *
 * Add `--es asks bolus` or `--es asks carbs` to have a suggested bolus or Carbs needed, `--es asks nothing`
 * for neither, `--ei units 45` or `--ei grams 8` for another amount (units in hundredths), `--ez quiet true`
 * for a muted time. `--es recording made-up.ogg` speaks that file, from the app's own folder on the shared storage, into the
 * watch, `--ei after 20` seconds later (#430). The log has its words only with `--ez says true`. Add `--ez stop true` to stop the link. The garmin repo's
 * `tools/simulator-link.sh` does all of this.
 */
class WatchSimulatorActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var text: TextView
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val tick = object : Runnable {
        override fun run() {
            text.text = status()
            main.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        text = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            setPadding(32, 96, 32, 32)
        }
        setContentView(text)
        if (intent.getBooleanExtra("stop", false)) WatchSimulator.stop() else WatchSimulator.start(this)
        if (listOf("asks", "units", "grams", "quiet").any(intent::hasExtra)) WatchSimulator.ask(
            intent.getStringExtra("asks")?.let { MadeUpAdvice.Asks.valueOf(it.uppercase()) },
            intent.getIntExtra("units", 0).takeIf { it > 0 }, intent.getIntExtra("grams", 0).takeIf { it > 0 },
            if (intent.hasExtra("quiet")) intent.getBooleanExtra("quiet", false) else null,
        )
        intent.getStringExtra("recording")?.let { WatchSimulator.speak(this, File(getExternalFilesDir(null), it), intent.getIntExtra("after", 0), intent.getBooleanExtra("says", false)) }
    }

    override fun onResume() {
        super.onResume()
        main.post(tick)
        // As Harmonic does on its own screen.
        if (WatchSimulator.running != null && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) ListeningService.start(this)
    }

    override fun onPause() {
        main.removeCallbacks(tick)
        super.onPause()
    }

    private fun status(): String {
        val r = WatchSimulator.running ?: return "Watch simulator link: stopped"
        val reading = r.glucose.latest()
        val last = r.pump.lastBolus
        return buildString {
            appendLine("Watch simulator link (debug build)")
            appendLine("Connect IQ: tethered, adb port 7381")
            appendLine()
            appendLine("Made-up reading: ${reading.mgdl} mg/dL ${reading.trend?.arrow ?: ""} at ${clock.format(Date(reading.timeMs))}")
            appendLine()
            appendLine("Made-up forecast, asks: ${r.advice.asks.name.lowercase()}")
            appendLine("  Suggested bolus up: ${HarmonicSuggestions.shown?.let { "${it.hundredths} hundredths" } ?: "none"}")
            appendLine("  Carbs needed up: ${HarmonicSuggestions.shownCarbs?.grams ?: "none"}")
            appendLine()
            appendLine("Simulated pump")
            appendLine("  On board: ${r.pump.onBoardMilliunits} thousandths")
            appendLine("  Running: ${r.pump.runningText() ?: "none"}")
            appendLine("  Last: ${last?.let { "${it.milliunits} thousandths at ${clock.format(Date(it.time * 1000))}" } ?: "none"}")
            appendLine()
            appendLine("Pump log")
            r.pump.events().forEach { appendLine("  $it") }
        }
    }
}
