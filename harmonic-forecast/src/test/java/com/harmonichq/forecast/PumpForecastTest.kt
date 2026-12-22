package com.harmonichq.forecast

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test

/** The model against its reference (docs/research/control-iq-forecast-model/model.py). All cycles are made up. */
class PumpForecastTest {
    @Test
    fun everyCycleMatchesTheReference() {
        val cycles = javaClass.getResourceAsStream("/harmonic-forecast/fixture.json")!!.reader().use {
            JsonParser.parseReader(it).asJsonArray
        }
        assertEquals(400, cycles.size())

        val model = PumpForecast()
        cycles.forEachIndexed { i, element ->
            val cycle = element.asJsonObject
            val readings = cycle["tokens"].asJsonArray.map {
                val token = it.asJsonArray
                PumpForecast.Reading(token[1].asDouble, accepted = token[0].asString == "v", steps = token[2].asInt)
            }

            val forecast = model.cycle(readings, cycle["insulin"].asDouble, cycle["carbs"].asDouble)

            assertEquals("smoothed glucose, cycle $i", cycle["smoothed"].asDouble, forecast.smoothed, 1e-9)
            assertEquals("trend, cycle $i", cycle["trend"].asDouble, forecast.trend, 1e-9)
            assertEquals("30-minute forecast, cycle $i", cycle["forecast30"].asDouble, forecast.in30, 1e-9)
            assertEquals("15-minute forecast, cycle $i", cycle["forecast15"].asDouble, forecast.in15, 1e-9)
        }
    }
}
