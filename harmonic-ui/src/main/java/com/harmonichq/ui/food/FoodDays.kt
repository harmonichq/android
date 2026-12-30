package com.harmonichq.ui.food

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.DayFood
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.ui.meals.MealLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.time.LocalDate

/** The days of his food read since the app started (#431), for Food and for Meal's line. In memory only, and each day's figures are its own. */
@Stable
internal class FoodDays(private val link: MealLink, private val scope: CoroutineScope, private val nowMs: () -> Long) {
    /** What is known of a day: its [food] as it was at [at], from the [read] of that number, whether it is being [reading], and why the last read brought nothing. */
    data class Day(val food: DayFood? = null, val at: Long = 0, val reading: Boolean = false, val failure: MealFailure? = null, val read: Int = 0)

    private val days = mutableStateMapOf<LocalDate, Day>()
    private val reads = mutableMapOf<LocalDate, Job>()
    /** How many reads were asked for, which numbers them. */
    var asked = 0
        private set
    /** The calories of the calendar's days, as last read. */
    private val calendar = mutableStateMapOf<LocalDate, DayFood>()
    private val ranges = mutableMapOf<LocalDate, Job>()

    /** The top card shows its figures and dials. Closed at first, and then as he left it. */
    var opened by mutableStateOf(false)
    /** SparkyFitness was disconnected while the app ran: Food has nothing more to show. */
    var gone by mutableStateOf(false)
        private set
    private var connected = false

    operator fun get(day: LocalDate) = days[day] ?: Day()

    /** Asks for [day] again, instead of a read under way, which may be from before what he just ate. Its figures stay until the new ones are here. */
    fun read(day: LocalDate) = read(day, background = false)

    /** Reads [day] for a swipe to it, unless something is known of it. A failure says nothing: he has not asked. */
    fun ready(day: LocalDate) {
        if (day !in days) read(day, background = true)
    }

    private fun read(day: LocalDate, background: Boolean) {
        reads[day]?.cancel()
        val read = ++asked
        days[day] = this[day].copy(reading = true)
        reads[day] = scope.launch {
            days[day] = try {
                Day(link.day(day), nowMs(), read = read)
            } catch (e: MealException) {
                ensureActive() // A read that was replaced can still fail, and says nothing of the newer one.
                if (background) {
                    days -= day
                    return@launch
                }
                this@FoodDays[day].copy(reading = false, failure = e.failure)
            }
        }
    }

    /** Asks for the calendar's days [from] to [to], instead of a read of them under way. Without an answer they stay as they are, and open all the same. */
    fun readCalendar(from: LocalDate, to: LocalDate) {
        ranges[to]?.cancel()
        ranges[to] = scope.launch {
            try {
                calendar += link.days(from, to)
            } catch (e: MealException) {
                ensureActive()
            }
        }
    }

    /** What the calendar has of [day], when he logged something then. */
    fun logged(day: LocalDate): DayFood? = calendar[day]?.takeIf { it.eaten > 0 }

    /** Forgets every day once he disconnects: the next server may be another. */
    fun follow(connected: Boolean) {
        gone = !connected && (this.connected || gone)
        this.connected = connected
        if (!gone) return
        (reads.values + ranges.values).forEach { it.cancel() }
        reads.clear()
        ranges.clear()
        days.clear()
        calendar.clear()
    }
}
