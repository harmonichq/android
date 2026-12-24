package com.harmonichq.watch.simulator

import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Debug builds only. Made-up Dexcom readings for the watch simulator link, one
 * every 5 minutes as Dexcom sends them, on a slow wave between about 80 and
 * 200 mg/dL. Nothing here signs in to Dexcom or reaches the internet.
 */
class MadeUpGlucose(scope: CoroutineScope) : GlucoseFeed {
    private val _changes = MutableStateFlow(latest())
    override val changes: StateFlow<GlucoseReading?> = _changes

    init {
        scope.launch {
            while (true) {
                delay(EVERY_MS - System.currentTimeMillis() % EVERY_MS + 1_000)
                _changes.value = latest()
            }
        }
    }

    /** One more reading, taken now, so that what is worked out from it need not wait for the next. */
    fun now() {
        _changes.value = at(System.currentTimeMillis())
    }

    override fun latest(): GlucoseReading = at(System.currentTimeMillis() / EVERY_MS * EVERY_MS)

    override fun since(sinceMs: Long): List<GlucoseReading> {
        val first = (sinceMs + EVERY_MS - 1) / EVERY_MS * EVERY_MS
        return generateSequence(first) { it + EVERY_MS }.takeWhile { it <= System.currentTimeMillis() }.map(::at).toList()
    }

    private fun at(timeMs: Long): GlucoseReading {
        val mgdl = mgdl(timeMs)
        val perMinute = (mgdl - mgdl(timeMs - EVERY_MS)) / 5.0
        val trend = when {
            perMinute >= 2 -> Trend.SINGLE_UP
            perMinute >= 1 -> Trend.FORTY_FIVE_UP
            perMinute > -1 -> Trend.FLAT
            perMinute > -2 -> Trend.FORTY_FIVE_DOWN
            else -> Trend.SINGLE_DOWN
        }
        return GlucoseReading(timeMs, mgdl, trend)
    }

    private fun mgdl(timeMs: Long) = (140 + 60 * sin(2 * PI * timeMs / WAVE_MS)).roundToInt()

    private companion object {
        const val EVERY_MS = 5 * 60_000L
        const val WAVE_MS = 6 * 3600_000L
    }
}
