package com.harmonichq.analysis.overview

import com.harmonichq.analysis.meals.mealSize
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rules.Windows

/** Overview's cards, by the days of each window, named as the app reads them. */
fun overviewCards(store: Rows): Map<String, Any?> {
    val windows = Windows(store)
    val cards = mapOf(
        "outcomes" to outcomes(store), "time_of_day" to timeOfDay(windows), "meal_size" to mealSize(windows), "insulin" to insulin(windows),
        "basal" to basalChart(History(store)))
    return Windows.DAYS.associate { days -> "$days" to cards.mapValues { it.value.getValue(days) } }
}
