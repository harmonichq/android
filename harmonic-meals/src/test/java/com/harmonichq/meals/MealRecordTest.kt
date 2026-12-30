package com.harmonichq.meals

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The record of his meals (#453), as it stands in its file. Every value is made up. */
class MealRecordTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun `each line is JSON of its own, with nothing for what it does not know`() {
        val file = File(dir.root, "harmonic-meals/runs.jsonl")
        val rice = Ingredient("Rice", "1 cup", 150.0, Macros(205, 45, 4, 0))
        MealRecord(file).add(MealLine.Approved("a", 2, 1, "Rice", "lunch", listOf(MealLine.Food(rice, MealLine.Food.PAST_MEAL, pastMeal = "p1"))))
        // Another run of the app goes on in the same file.
        MealRecord(file).add(MealLine.InDiary("a", 3, "d1"))
        MealRecord(file).add(MealLine.Fed("a", 4, MealLine.Fed.BOLUS, "b1", null, 45, 40, typed = false))
        assertEquals(
            listOf(
                """{"kind":"approved","meal":"a","t":2,"ate":1,"name":"Rice","mealtime":"lunch","foods":[{"name":"Rice","amount":150.0,"unit":"g","calories":205,"carbs":45,"protein":4,"fat":0,"from":"past meal","pastMeal":"p1"}]}""",
                """{"kind":"inDiary","meal":"a","t":3,"diary":"d1"}""",
                """{"kind":"fed","meal":"a","t":4,"to":"bolus","request":"b1","carbs":45,"sent":40,"typed":false}""",
            ).map(JsonParser::parseString),
            file.readLines().map(JsonParser::parseString),
        )
    }
}
