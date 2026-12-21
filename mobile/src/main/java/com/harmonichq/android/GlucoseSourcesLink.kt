package com.harmonichq.android

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.NewestReadings
import com.harmonichq.glucose.sensor.Pairing
import com.harmonichq.glucose.sensor.SensorState
import com.harmonichq.ui.glucose.DexcomAppPackage
import com.harmonichq.ui.glucose.GlucoseLink
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/** The phone's sensor link as Glucose's screens use it: its state, pairing and last reading time, and its four calls. */
internal class SensorHandle(
    val state: StateFlow<SensorState>,
    val pairing: StateFlow<Pairing?>,
    val lastReadingAtMs: StateFlow<Long?>,
    val pair: (code: String) -> Unit,
    val stopPairing: () -> Unit,
    val forgetSensor: () -> Unit,
    val recheck: () -> Unit,
)

/**
 * Harmonic's Glucose and Pair sensor screens over `harmonic-glucose`, one per process ([of]). The
 * sensor link is loaded once, on [io], never on the main thread; until it has loaded, and for the
 * whole process if loading fails, there is no sensor state and the calls do nothing. Each source's
 * newest reading is read on [io] at start, on every new reading and on [refresh], which also rechecks
 * the sensor's permission and looks for the Dexcom app again. Nothing here asks for a permission, and
 * neither the applicator code nor the sensor's address is logged.
 */
class GlucoseSourcesLink internal constructor(
    newest: () -> NewestReadings,
    changes: StateFlow<GlucoseReading?>,
    private val loadSensor: () -> SensorHandle,
    private val dexcomInstalled: () -> Boolean,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) : GlucoseLink {
    private val readNewest = newest
    /** Set and read on [scope]'s thread, the main thread in the app. */
    private var handle: SensorHandle? = null

    override var newest by mutableStateOf(NewestReadings(null, null, null))
        private set
    override var sensor by mutableStateOf<SensorState?>(null)
        private set
    override var sensorLastReadingAtMs by mutableStateOf<Long?>(null)
        private set
    override var pairing by mutableStateOf<Pairing?>(null)
        private set
    override var dexcomAppInstalled by mutableStateOf(false)
        private set

    init {
        scope.launch {
            val loaded = withContext(io) {
                try {
                    loadSensor()
                } catch (e: Exception) {
                    // The class only: a message could carry the sensor's address.
                    Timber.w("Glucose: the sensor link could not load (%s)", e.javaClass.simpleName)
                    null
                }
            } ?: return@launch
            handle = loaded
            launch { loaded.state.collect { sensor = it } }
            launch { loaded.pairing.collect { pairing = it } }
            launch { loaded.lastReadingAtMs.collect { sensorLastReadingAtMs = it } }
        }
        scope.launch { changes.collect { readNewest() } }
        scope.launch { dexcomAppInstalled = withContext(io) { dexcomInstalled() } }
    }

    private suspend fun readNewest() {
        newest = withContext(io) { readNewest.invoke() }
    }

    override fun refresh() {
        handle?.recheck?.invoke()
        scope.launch {
            readNewest()
            dexcomAppInstalled = withContext(io) { dexcomInstalled() }
        }
    }

    override fun pair(code: String) { handle?.pair?.invoke(code) }
    override fun stopPairing() { handle?.stopPairing?.invoke() }
    override fun forgetSensor() { handle?.forgetSensor?.invoke() }

    companion object {
        @Volatile private var one: GlucoseSourcesLink? = null

        fun of(context: Context): GlucoseSourcesLink = one ?: synchronized(this) {
            one ?: make(context.applicationContext).also { one = it }
        }

        private fun make(app: Context) = GlucoseSourcesLink(
            newest = { Glucose.newest(app) },
            changes = Glucose.feed(app).changes,
            loadSensor = {
                val sensor = Glucose.sensor(app)
                SensorHandle(
                    state = sensor.state,
                    pairing = sensor.pairing,
                    lastReadingAtMs = sensor.lastReadingAtMs,
                    pair = sensor::pair,
                    stopPairing = sensor::stopPairing,
                    forgetSensor = sensor::forgetSensor,
                    recheck = sensor::recheckPermission,
                )
            },
            dexcomInstalled = { installed(app, DexcomAppPackage) },
            scope = MainScope(),
            io = Dispatchers.IO,
        )

        private fun installed(app: Context, name: String) = try {
            app.packageManager.getPackageInfo(name, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
