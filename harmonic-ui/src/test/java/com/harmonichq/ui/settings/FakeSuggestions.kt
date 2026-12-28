package com.harmonichq.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalTime

/** The suggestions' settings, made up, kept in memory. */
class FakeSuggestions(settings: SuggestionSettings = SuggestionSettings()) : SuggestionsLink {
    override var settings by mutableStateOf(settings)
        private set

    override fun turnBoluses(on: Boolean) { settings = settings.copy(boluses = on) }
    override fun turnCarbs(on: Boolean) { settings = settings.copy(carbs = on) }
    override fun turnForecast(on: Boolean) { settings = settings.copy(forecast = on) }
    override fun turnMute(on: Boolean) { settings = settings.turningMute(on) }
    override fun turnMuteBoluses(on: Boolean) { settings = settings.muting(boluses = on) }
    override fun turnMuteCarbs(on: Boolean) { settings = settings.muting(carbs = on) }
    override fun muteFrom(start: LocalTime) { settings = settings.copy(muteStart = start) }
    override fun muteUntil(end: LocalTime) { settings = settings.copy(muteEnd = end) }
}
