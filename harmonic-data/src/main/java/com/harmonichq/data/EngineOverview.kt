package com.harmonichq.data

import android.content.Context
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.overview.OverviewAnswer
import com.harmonichq.ui.overview.OverviewLink
import com.harmonichq.ui.overview.Window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** What Overview reads from the engine ([Engine] on the phone; a fake in tests): `saved` reads what is kept at once. */
internal fun interface OverviewEngine {
    suspend fun overview(saved: Boolean): Engine.Answer<Map<Window, OverviewAnswer>>
}

/**
 * Overview from the engine on the phone. It opens on the answers saved by the last computation,
 * read at once, and computes in the background those that are older than the store: when Overview
 * asks ([refresh]), and after each write to the store while Harmonic is on screen.
 *
 * Its cards, of all three windows together, read today, so every reading makes them older: they are computed only
 * while Overview is open, or when none are held. The last answer stays until the new one lands, and [updating] says
 * while it is older than the store. One per process ([of]).
 */
class EngineOverview internal constructor(
    private val engine: OverviewEngine,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : OverviewLink {
    private val held = Held<Map<Window, OverviewAnswer>>(Turns.OVERVIEW)

    private val asks = Asks(scope, Tab.Overview) {
        val since = HarmonicData.writes.value
        held.land(engine.overview(saved = true), since)
        if (!held.current && (Turns.open == Tab.Overview || held.value == null)) held.land(engine.overview(saved = false), since)
    }

    override fun answer(window: Window): OverviewAnswer? = held.value?.get(window)

    override val updating: Boolean get() = !held.current

    override fun refresh() = asks.ask()

    companion object {
        private var instance: EngineOverview? = null

        /** The process's one Overview: an activity created again gets the same answers. Call on the main thread. */
        fun of(context: Context): EngineOverview = instance ?: EngineOverview(Engine(context)).also { instance = it }
    }
}
