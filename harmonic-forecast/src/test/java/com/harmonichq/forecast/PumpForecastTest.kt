package com.harmonichq.forecast

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
            assertEquals("warmed up, cycle $i", i >= PumpForecast.WARM_UP_CYCLES, forecast.warmedUp)
        }
    }

    @Test
    fun aGapLongerThanTheMostStepsCountsAsTheMost() {
        fun after(steps: Int): PumpForecast.Forecast {
            val model = PumpForecast()
            model.cycle(listOf(PumpForecast.Reading(180.0, accepted = true, steps = 1)), insulin = 2.0, carbs = 30.0)
            return model.cycle(listOf(PumpForecast.Reading(120.0, accepted = true, steps = steps)), insulin = 0.0, carbs = 0.0)
        }

        val most = after(PumpForecast.MAX_STEPS)
        val longer = after(PumpForecast.MAX_STEPS + 1)
        val shorter = after(PumpForecast.MAX_STEPS - 1)

        assertEquals(most.smoothed, longer.smoothed, 0.0)
        assertEquals(most.trend, longer.trend, 0.0)
        assertEquals(most.in30, longer.in30, 0.0)
        assertEquals(most.in15, longer.in15, 0.0)
        assertNotEquals(most.trend, shorter.trend, 0.0)
    }
}
