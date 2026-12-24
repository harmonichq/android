package com.harmonichq.analysis.overview

import com.harmonichq.analysis.meals.mealSize
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rules.Windows

/** Overview's cards that Kotlin works out, by the days of each window, named as the app reads them. */
fun overviewCards(store: Rows): Map<String, Any?> {
    val windows = Windows(store)
    val cards = mapOf("time_of_day" to timeOfDay(windows), "meal_size" to mealSize(windows), "insulin" to insulin(windows))
    return Windows.DAYS.associate { days -> "$days" to cards.mapValues { it.value.getValue(days) } }
}
