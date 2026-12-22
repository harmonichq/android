package com.harmonichq.oref

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.harmonichq.oref.Json.double
import com.harmonichq.oref.Json.doubles
import com.harmonichq.oref.Json.obj
import com.harmonichq.oref.Json.string
import java.time.Instant

/**
 * OpenAPS oref0 v0.7.1, unmodified, as an advisor: inputs in, oref0's suggestion out.
 *
 * It cannot dose. It has no pump, no bolus layer and no way to reach either; its only
 * output is [Oref0Suggestion]. Start it once ([start]) and keep it: loading oref0 takes
 * a moment, each [suggest] after that is quick. Close it when done.
 */
class Oref0 private constructor(private val runtime: Oref0Runtime) : AutoCloseable {

    /** oref0's suggestion for [inputs]. */
    suspend fun suggest(inputs: Oref0Inputs): Oref0Suggestion {
        val answer = Json.parse(runtime.eval("__require('harmonic-oref/main.js', './advise.js')(${Json.quote(toJson(inputs))})"))
        return read(answer, runtime.takeLog())
    }

    override fun close() = runtime.close()

    companion object {
        suspend fun start(): Oref0 = Oref0(Oref0Runtime.start())

        private fun toJson(inputs: Oref0Inputs): String {
            fun ms(i: Instant) = JsonPrimitive(i.toEpochMilli())
            val o = JsonObject()
            o.add("now", ms(inputs.now))
            o.add("glucose", Json.array(inputs.glucose.map { g ->
                JsonObject().apply { add("t", ms(g.time)); addProperty("mgdl", g.mgdl) }
            }))
            o.add("boluses", Json.array(inputs.boluses.map { b ->
                JsonObject().apply { add("t", ms(b.time)); addProperty("units", b.units) }
            }))
            o.add("basal", Json.array(inputs.basal.map { d ->
                JsonObject().apply { add("t", ms(d.start)); addProperty("minutes", d.minutes); addProperty("rate", d.unitsPerHour) }
            }))
            o.add("carbs", Json.array(inputs.carbs.map { c ->
                JsonObject().apply { add("t", ms(c.time)); addProperty("grams", c.grams) }
            }))
            o.add("profile", JsonObject().apply {
                addProperty("diaHours", inputs.profile.insulinHours)
                add("segments", Json.array(inputs.profile.segments.map { s ->
                    JsonObject().apply {
                        addProperty("startMinute", s.startMinute)
                        addProperty("basalRate", s.basalRate)
                        addProperty("isf", s.isf)
                        addProperty("carbRatio", s.carbRatio)
                        addProperty("targetBg", s.targetBg)
                    }
                }))
            })
            o.addProperty("maxBasal", inputs.settings.maxBasal)
            o.add("preferences", JsonObject().apply {
                inputs.settings.preferences.forEach { (k, v) ->
                    when (v) {
                        is Boolean -> addProperty(k, v)
                        is Number -> addProperty(k, v)
                        else -> addProperty(k, v.toString())
                    }
                }
                addProperty("max_iob", inputs.settings.maxIob)
            })
            return Json.write(o)
        }

        /** How soon oref0 says its carbs are needed, as its reason writes it. */
        private val CARBS_WITHIN = Regex("""add'l carbs req w/in (\d+)m""")

        private fun read(answer: JsonObject, log: List<String>): Oref0Suggestion {
            val s = answer.obj("suggestion") ?: JsonObject()
            val preds = s.obj("predBGs")
            val profile = answer.obj("profile")
            val rate = s.double("rate")
            val minutes = s.double("duration")
            return Oref0Suggestion(
                smbUnits = s.double("units") ?: 0.0,
                reason = s.string("reason") ?: "",
                eventualBg = s.double("eventualBG"),
                predictions = Predictions(
                    iob = preds?.doubles("IOB"),
                    zeroTemp = preds?.doubles("ZT"),
                    cob = preds?.doubles("COB"),
                    uam = preds?.doubles("UAM"),
                ),
                insulinReq = s.double("insulinReq"),
                bg = s.double("bg"),
                iob = s.double("IOB") ?: answer.obj("iob")?.double("iob"),
                cob = s.double("COB") ?: answer.obj("meal")?.double("mealCOB"),
                informationalTempBasal = if (rate != null && minutes != null) TempBasal(rate, minutes) else null,
                error = s.string("error"),
                log = log,
                carbsReq = s.double("carbsReq")?.let { g ->
                    CarbsReq(Math.round(g).toInt(), CARBS_WITHIN.find(s.string("reason") ?: "")?.groupValues?.get(1)?.toInt())
                },
                currentBasal = profile?.double("current_basal"),
                correctionFactor = profile?.double("sens"),
                target = profile?.double("min_bg"),
                glucoseStatus = answer.obj("glucoseStatus")?.let(::glucoseStatus),
            )
        }

        private fun glucoseStatus(o: JsonObject): GlucoseStatus? {
            return GlucoseStatus(
                glucose = o.double("glucose") ?: return null,
                delta = o.double("delta") ?: return null,
                shortAvgDelta = o.double("short_avgdelta") ?: return null,
                longAvgDelta = o.double("long_avgdelta") ?: return null,
                time = Instant.ofEpochMilli((o.double("date") ?: return null).toLong()),
            )
        }
    }
}
