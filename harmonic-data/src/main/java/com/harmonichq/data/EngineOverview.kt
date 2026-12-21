package com.harmonichq.data

import android.content.Context
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.overview.BasalSlot
import com.harmonichq.ui.overview.OverviewAnswer
import com.harmonichq.ui.overview.OverviewLink
import com.harmonichq.ui.overview.Window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** What Overview reads from the engine ([Engine] on the phone; a fake in tests): `saved` reads what is kept at once. */
internal interface OverviewEngine {
    suspend fun overview(saved: Boolean): Engine.Answer
    /** A window's basal analysis; null when its turn came after Overview closed ([Turns.Piece.onlyWhileOpen]). */
    suspend fun basal(days: Int, saved: Boolean): Engine.Answer?
}

/**
 * Overview from the engine on the phone. It opens on the answers saved by the last computation,
 * read at once, and computes in the background those that are older than the store: when Overview
 * asks ([refresh]), and after each write to the store while Harmonic is on screen.
 *
 * The light pieces of all three windows (outcomes, glucose profile, Meal size, insulin) read
 * today, so every reading makes them older: they are computed only while Overview is open, or
 * when none are held. Each window's basal analysis, the costliest piece, is made once a day and
 * when a past day changes, after the light pieces and Day; the 90-day one only while Overview is
 * open. Each piece keeps its last answer until its new one lands, and [updating] says while any
 * is older than the store. One per process ([of]).
 */
class EngineOverview internal constructor(
    private val engine: OverviewEngine,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : OverviewLink {
    private val light = Held<Map<Window, OverviewAnswer>>()
    private val basal = Window.entries.associateWith { Held<List<BasalSlot>>() }

    private val asks = Asks(scope, Tab.Overview) {
        val since = HarmonicData.writes.value
        readLight(since, saved = true)
        basal.keys.forEach { readBasal(it, since, saved = true) }
        if (!light.current && (Turns.open == Tab.Overview || light.value == null)) readLight(since, saved = false)
        // The 90-day analysis computes only while Overview is open (Turns); skipped, it stays older.
        basal.filterValues { !it.current }.keys.forEach { readBasal(it, since, saved = false) }
    }

    private suspend fun readLight(since: Long, saved: Boolean) =
        light.land(engine.overview(saved), since) { EngineJson.overview(it).ifEmpty { null } }

    private suspend fun readBasal(window: Window, since: Long, saved: Boolean) {
        val answer = engine.basal(window.days, saved) ?: return
        basal.getValue(window).land(answer, since) { EngineJson.basal(it) }
    }

    override fun answer(window: Window): OverviewAnswer? =
        light.value?.get(window)?.let { it.copy(basal = basal.getValue(window).value ?: emptyList()) }

    override val updating: Boolean by derivedStateOf { !light.current || basal.values.any { !it.current } }

    override fun refresh() = asks.ask()

    companion object {
        private var instance: EngineOverview? = null

        /** The process's one Overview: an activity created again gets the same answers. Call on the main thread. */
        fun of(context: Context): EngineOverview = instance ?: EngineOverview(Engine(context)).also { instance = it }
    }
}
