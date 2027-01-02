package com.harmonichq.data

import com.harmonichq.ui.day.Basal
import com.harmonichq.ui.day.Bolus
import com.harmonichq.ui.day.CarbEntry
import com.harmonichq.ui.day.Cgm
import com.harmonichq.ui.day.CurvePoint
import com.harmonichq.ui.day.DayAnswer
import com.harmonichq.ui.day.DayNavigator
import com.harmonichq.ui.day.Finding
import com.harmonichq.ui.day.GlucoseShares
import com.harmonichq.ui.day.InsulinTotals
import com.harmonichq.ui.day.Lever
import com.harmonichq.ui.day.NavigatorDay
import com.harmonichq.ui.day.Prompt
import com.harmonichq.ui.day.PumpEvent
import com.harmonichq.ui.day.Span
import com.harmonichq.ui.day.Stretch
import com.harmonichq.ui.day.TargetRange
import com.harmonichq.ui.day.Timeline
import com.harmonichq.ui.overview.BasalEstimate
import com.harmonichq.ui.overview.BasalSlot
import com.harmonichq.ui.overview.BolusCount
import com.harmonichq.ui.overview.Boluses
import com.harmonichq.ui.overview.ByMethod
import com.harmonichq.ui.overview.ByType
import com.harmonichq.ui.overview.Insulin
import com.harmonichq.ui.overview.InsulinPart
import com.harmonichq.ui.overview.MealLine
import com.harmonichq.ui.overview.MealSize
import com.harmonichq.ui.overview.MealSizeRow
import com.harmonichq.ui.overview.Metrics
import com.harmonichq.ui.overview.Outcomes
import com.harmonichq.ui.overview.OverviewAnswer
import com.harmonichq.ui.overview.Pooled
import com.harmonichq.ui.overview.Previous
import com.harmonichq.ui.overview.ProfileBin
import com.harmonichq.ui.overview.TimeOfDay
import com.harmonichq.ui.overview.Window
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * The engine's answers ([Analysis]) as the screens' types. Each field is the
 * engine's, renamed; a field the engine serves as null is null, except a time-of-day percentile
 * of a bin without enough days, which the Overview never draws (NaN).
 */
internal object EngineJson {
    private val wall = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /** The engine's wall-clock time, "YYYY-MM-DD HH:MM:SS". */
    fun time(s: String): LocalDateTime = LocalDateTime.parse(s, wall)
    fun time(t: LocalDateTime): String = wall.format(t)

    // --- Overview ----------------------------------------------------------------------------

    /** `overviewCards` in `harmonic-analysis`: each window answered. */
    fun overview(o: JSONObject): Map<Window, OverviewAnswer> =
        Window.entries.associateWith { overviewAnswer(o.getJSONObject("${it.days}")) }

    private fun overviewAnswer(o: JSONObject) = OverviewAnswer(
        outcomes = outcomes(o.getJSONObject("outcomes")),
        timeOfDay = timeOfDay(o.getJSONObject("time_of_day")),
        basal = basal(o.getJSONArray("basal")),
        mealSize = mealSize(o.getJSONObject("meal_size")),
        insulin = insulin(o.getJSONObject("insulin")),
    )

    /** The half hours that have a rate set. Where the pump's settings were never read, only those with a basal record do. */
    private fun basal(slots: JSONArray): List<BasalSlot> = slots.objects().filter { !it.isNull("current") }.map(::basalSlot)

    private fun outcomes(o: JSONObject): Outcomes {
        val p = o.getJSONObject("previous")
        return Outcomes(
            windowDays = o.getInt("window_days"),
            spanStart = o.timeOrNull("span_start"),
            spanEnd = o.timeOrNull("span_end"),
            metrics = metrics(o.getJSONObject("metrics")),
            previous = Previous(p.getInt("window_days"), p.timeOrNull("span_start"), p.timeOrNull("span_end"), metrics(p.getJSONObject("metrics"))),
        )
    }

    private fun metrics(o: JSONObject) = Metrics(
        tir = o.num("tir"), tbrLvl1 = o.num("tbr_lvl1"), tbrLvl2 = o.num("tbr_lvl2"),
        tarLvl1 = o.num("tar_lvl1"), tarLvl2 = o.num("tar_lvl2"),
        meanGlucose = o.num("mean_glucose"), gmi = o.num("gmi"), cv = o.num("cv"),
        nReadings = o.getInt("n_readings"),
    )

    private fun timeOfDay(o: JSONObject): TimeOfDay {
        val range = o.getJSONObject("target_range")
        val pooled = o.optJSONObject("pooled")?.let { p ->
            Pooled(p.getInt("bin_minutes"), p.getJSONArray("bins").objects().map { b ->
                ProfileBin(
                    b.getInt("minute"), b.optDouble("median"), b.optDouble("p10"), b.optDouble("p25"),
                    b.optDouble("p75"), b.optDouble("p90"), b.getBoolean("supported"),
                )
            })
        }
        return TimeOfDay(range.getInt("low"), range.getInt("high"), pooled)
    }

    private fun basalSlot(o: JSONObject) = BasalSlot(
        slot = o.getInt("slot"),
        current = o.getDouble("current"),
        // A slot without evidence is served an estimate whose value is null.
        estimate = o.optJSONObject("estimate")?.takeUnless { it.isNull("value") }
            ?.let { BasalEstimate(it.getDouble("value"), it.getDouble("lo"), it.getDouble("hi")) },
        assertsMove = o.getBoolean("asserts_move"),
        direction = o.str("direction"),
    )

    /** Meal size: each size's two lines, Climb and At 3 h, as their median and middle half (ADR 602). */
    private fun mealSize(o: JSONObject) = MealSize(
        horizonHours = o.getInt("horizon_hours"),
        sizes = o.getJSONArray("sizes").objects().map { s ->
            val at3h = s.getJSONObject("at_3h")
            MealSizeRow(
                carbsFrom = s.int("carbs_from"), carbsTo = s.int("carbs_to"), count = s.getInt("count"),
                climb = mealLine(s.getJSONObject("climb")),
                at3hCount = at3h.getInt("count"), at3h = mealLine(at3h),
            )
        },
    )

    private fun mealLine(o: JSONObject) = MealLine(o.num("median"), o.num("p25"), o.num("p75"))

    private fun insulin(o: JSONObject) = Insulin(
        deliveryDays = o.getInt("delivery_days"),
        dailyDose = o.optJSONObject("daily_dose")?.num("units"),
        basal = part(o.optJSONObject("basal")),
        bolus = part(o.optJSONObject("bolus")),
        boluses = o.getJSONObject("boluses").let { b ->
            Boluses(b.num("count"), count(b.optJSONObject("manual")), count(b.optJSONObject("control_iq")))
        },
        carbsGrams = o.optJSONObject("carbs")?.num("grams"),
        byType = o.getJSONObject("by_type").let {
            ByType(part(it.optJSONObject("food")), part(it.optJSONObject("correction")), part(it.optJSONObject("override")), part(it.optJSONObject("control_iq")))
        },
        byMethod = o.getJSONObject("by_method").let {
            ByMethod(part(it.optJSONObject("standard")), part(it.optJSONObject("extended")), part(it.optJSONObject("quick")), part(it.optJSONObject("control_iq")))
        },
    )

    private fun part(o: JSONObject?) = InsulinPart(o?.num("units"), o?.num("share"))
    private fun count(o: JSONObject?) = BolusCount(o?.num("count"), o?.num("share"))

    // --- Day ---------------------------------------------------------------------------------

    /** `dayFrame` in `harmonic-analysis`. */
    class Frame(val first: YearMonth?, val latest: LocalDate?, val targetRange: TargetRange, val prompts: List<Prompt>)

    fun frame(o: JSONObject): Frame {
        val range = o.getJSONObject("target_range")
        return Frame(
            first = o.str("earliest_data_day")?.let { YearMonth.from(LocalDate.parse(it)) },
            latest = o.str("latest_data_day")?.let(LocalDate::parse),
            targetRange = TargetRange(range.getInt("low"), range.getInt("high")),
            prompts = o.getJSONArray("prompts").objects().map(::prompt),
        )
    }

    /** `dayShown` in `harmonic-analysis`. */
    fun day(date: LocalDate, o: JSONObject): DayAnswer {
        val t = o.getJSONObject("timeline")
        return DayAnswer(
            date = date,
            profileRateBefore = o.num("profile_rate_before"),
            glucose = o.optJSONObject("glucose")?.let { GlucoseShares(it.getDouble("in_range"), it.getDouble("below"), it.getDouble("above")) },
            timeline = Timeline(
                cgm = t.getJSONArray("cgm").objects().mapNotNull(::cgm),
                boluses = t.getJSONArray("boluses").objects().map {
                    Bolus(time(it.getString("t")), it.getDouble("insulin"), it.num("carbs"), it.num("bg"), it.getBoolean("extended"), stretch = it.optInt("stretch"), controlIq = it.optBoolean("control_iq"),
                        laterMinutes = it.num("later_mins")?.roundToInt(), running = it.optBoolean("running"), corrected = it.num("corrected") ?: 0.0)
                },
                basal = t.getJSONArray("basal").objects().map {
                    Basal(time(it.getString("t")), it.str("delivery_type"), it.num("duration_mins"), it.num("basal_rate"), it.num("profile_basal_rate"), it.optInt("stretch"))
                },
                pumpEvents = t.getJSONArray("pump_events").objects().map {
                    PumpEvent(time(it.getString("t")), it.getString("event_type"), it.num("duration_mins"), it.optInt("stretch"))
                },
                sleepWindows = t.getJSONArray("sleep_windows").objects().map { Span(time(it.getString("start")), time(it.getString("end"))) },
                insulinTotals = t.optJSONObject("insulin_totals")?.let {
                    InsulinTotals(it.getDouble("basal"), it.getDouble("total"), it.num("basal_programmed"))
                },
                // Only on a day the phone's clock changed (`lived.py`).
                stretches = t.optJSONArray("stretches")?.objects()?.map {
                    Stretch(time(it.getString("start")), time(it.getString("end")), it.int("before"), it.int("after"))
                }.orEmpty(),
            ),
            carbEntries = o.getJSONArray("carb_entries").objects().map {
                CarbEntry(it.getLong("id"), time(it.getString("t")), it.num("grams"), it.getString("certainty"), it.getString("source"), it.optString("note").takeIf { n -> n.isNotEmpty() && !it.isNull("note") }, it.optInt("stretch"))
            },
            findings = o.getJSONArray("findings").objects().map {
                Finding(time(it.getString("t")), it.getString("kind"), it.num("bg"),
                    it.getJSONArray("levers").objects().map { l -> Lever(l.getString("lever"), l.getString("title")) }, it.optInt("stretch"))
            },
        )
    }

    /** `dayPicker` in `harmonic-analysis`. */
    fun navigator(o: JSONObject): DayNavigator {
        return DayNavigator(YearMonth.parse(o.getString("month")), o.getJSONArray("days").objects().map {
            NavigatorDay(
                LocalDate.parse(it.getString("iso")), it.getBoolean("has_data"), it.getInt("lows"), it.getInt("highs"),
                it.getInt("tir"), it.getJSONArray("curve").objects().map { c -> CurvePoint(c.getDouble("x"), c.getDouble("bg")) },
            )
        })
    }

    private fun prompt(o: JSONObject) = Prompt(
        detector = o.getString("detector"),
        anchorT = time(o.getString("anchor_t")),
        keyBg = o.getDouble("key_bg"),
        keyT = time(o.getString("key_t")),
        question = o.getString("question"),
        context = o.str("context"),
        ageDays = o.getDouble("age_days"),
        cgm = o.getJSONArray("cgm").objects().mapNotNull(::cgm),
        answer = o.str("answer"),
    )

    /**
     * A reading, or null for one with no value: the engine withholds a slot's value where its
     * records disagree (its ADR 519). Left out, as the website's Day leaves it out, it is a gap
     * in the line, as a missing reading is.
     */
    private fun cgm(o: JSONObject): Cgm? = o.num("bg")?.let { Cgm(time(o.getString("t")), it, o.optInt("stretch")) }

    // --- JSON helpers --------------------------------------------------------------------------

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)
    private fun JSONObject.num(key: String): Double? = if (isNull(key)) null else getDouble(key)
    private fun JSONObject.int(key: String): Int? = if (isNull(key)) null else getInt(key)
    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else getString(key)
    private fun JSONObject.timeOrNull(key: String): LocalDateTime? = str(key)?.let(::time)
}
