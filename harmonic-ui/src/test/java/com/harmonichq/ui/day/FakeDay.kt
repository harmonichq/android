package com.harmonichq.ui.day

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Day with made-up answers in the engine's shapes. It records what it is asked. A day it is
 * asked to open is answered from [later] only when [answerLater] says so, so a test can see what
 * stays on screen meanwhile. An answer marks its prompt answered, as the engine's store does.
 */
class FakeDay(state: DayState) : DayLink {
    override var state by mutableStateOf(state)
    override var updating by mutableStateOf(false)
    val opened = mutableListOf<LocalDate>()
    val months = mutableListOf<YearMonth>()
    val answers = mutableListOf<Pair<Prompt, PromptAnswer>>()
    /** Answers held back until [answerLater]. */
    val later = mutableMapOf<LocalDate, DayAnswer>()

    override fun open(date: LocalDate) {
        opened += date
    }

    override suspend fun current(date: LocalDate) = state.days[date]

    override fun month(month: YearMonth) {
        months += month
    }

    override suspend fun answer(prompt: Prompt, answer: PromptAnswer): Boolean {
        if (!writes) return false
        answers += prompt to answer
        state = state.copy(prompts = state.prompts.map { if (it == prompt) it.copy(answer = answer.wire) else it })
        return true
    }

    /** Whether the history can be written. */
    var writes = true

    override suspend fun changeCarbs(entry: CarbEntry, grams: Int) = log { if (it == entry) it.copy(grams = grams.toDouble()) else it }
    override suspend fun removeCarbs(entry: CarbEntry) = log { it.takeIf { it != entry } }

    private fun log(change: (CarbEntry) -> CarbEntry?): Boolean {
        if (writes) state = state.copy(days = state.days.mapValues { (_, d) -> d.copy(carbEntries = d.carbEntries.mapNotNull(change)) })
        return writes
    }

    fun answerLater(date: LocalDate) {
        state = state.copy(days = state.days + (date to later.getValue(date)))
    }
}

/** The pictures' day: Sunday 25 May. */
val SUNDAY: LocalDate = LocalDate.of(2025, 5, 25)

/** [sunday] with both causes on its 1:12 PM meal, which `Made`'s first pattern counts first. */
fun counted(): DayAnswer = sunday().copy(findings = listOf(Finding(SUNDAY.atTime(13, 12), "meal", 96.0, listOf(Lever("carb_undercount", "Carb undercount"), Lever("late_bolus", "Late bolus")))))

/** That Sunday with four of its boluses extended (#324): over, stopped early, without the part that came later, and still running. */
fun extended(): DayAnswer = counted().let { d ->
    val later = mapOf(13 to 120, 14 to 45, 16 to null, 21 to 15)
    d.copy(timeline = d.timeline.copy(boluses = d.timeline.boluses.map { b -> if (b.t.hour in later) b.copy(extended = true, laterMinutes = later[b.t.hour], running = b.t.hour == 21) else b }))
}

/**
 * The pictures' Sun 25 May: in range overnight, a meal at 6:55, a gap in the sensor from 9:00
 * to 11:15, highs through the afternoon, a suspend at 11:06, a late bolus counted at 1:10 PM,
 * and sleep to 7:00 and from 11:00 PM. With [until], the readings stop there, as today's do.
 */
fun sunday(until: LocalTime? = null, logged: Boolean = false, suggested: Boolean = false, preBolus: Int? = null): DayAnswer {
    val date = SUNDAY
    val at = { h: Double -> date.atStartOfDay().plusSeconds((h * 3600).roundToInt().toLong()) }
    val keys = listOf(0.0 to 98, 3.0 to 102, 6.0 to 96, 7.2 to 112, 8.8 to 176, 10.0 to 168, 11.6 to 112, 13.0 to 92, 14.0 to 132, 15.0 to 214, 17.4 to 220, 18.8 to 164, 20.4 to 204, 22.0 to 150, 23.0 to 166, 24.0 to 196)
    fun bg(h: Double): Double {
        val (a, b) = keys.zipWithNext().first { (a, b) -> h >= a.first && h <= b.first }
        var f = (h - a.first) / (b.first - a.first)
        f = f * f * (3 - 2 * f)
        return a.second + (b.second - a.second) * f
    }
    val cgm = (0 until 288).map { it * 5 / 60.0 }
        .filter { it < 9.0 || it >= 11.25 }
        .filter { until == null || at(it).toLocalTime() <= until }
        .map { Cgm(at(it), Math.round(bg(it)).toDouble()) }
    val boluses = listOf(
        Bolus(at(6 + 55 / 60.0), 1.86, 13.0, 98.0, false),
        Bolus(at(8 + 20 / 60.0), 1.30, 0.0, 176.0, false),
        if (suggested) Bolus(at(10 + 20 / 60.0), 0.30, null, null, false, suggested = true) else Bolus(at(10 + 20 / 60.0), 1.39, null, null, false),
        Bolus(at(13 + 12 / 60.0), 6.40, 45.0, 96.0, false),
        // With [preBolus], one 3.08 U before the 1:12 PM meal, that many minutes before it, or -1 for one that met no meal.
        *listOfNotNull(preBolus?.let { Bolus(at(13 + 12 / 60.0 - maxOf(it, 18) / 60.0), 3.08, null, 212.0, false, preBolus = true, minutes = it.takeIf { m -> m >= 0 }) }).toTypedArray(),
        Bolus(at(14 + 50 / 60.0), 2.85, 20.0, 205.0, false, corrected = 0.85),
        Bolus(at(16 + 20 / 60.0), 1.10, 0.0, 218.0, false),
        Bolus(at(18 + 35 / 60.0), 4.20, 30.0, 170.0, false),
        Bolus(at(21 + 20 / 60.0), 2.10, 15.0, 172.0, false),
    ).filter { until == null || it.t.toLocalTime() <= until }
    val random = Random(4)
    val basal = (0 until 72).flatMap { i ->
        val h = i / 3.0
        if (until != null && at(h).toLocalTime() > until) return@flatMap emptyList()
        val v = bg(h)
        val diff = (if (v < 118) -1 else 1) * (0.1 + random.nextDouble() * 0.35 + if (v > 195) 0.3 else 0.0)
        if (h >= 11.0 && h < 11.4) {
            listOf(Basal(at(11.0), "control-iq", 6.0, 0.85, 0.85), Basal(at(11.1), "control-iq suspension", 14.0, 0.0, null))
        } else {
            listOf(Basal(at(h), "control-iq", 20.0, (0.85 + diff).coerceAtLeast(0.05), 0.85))
        }
    }
    val pumpEvents = if (logged) listOf(PumpEvent(at(9.5), PumpEvent.SITE_CHANGE, null)) else emptyList()
    val carbs = if (logged) listOf(CarbEntry(1, at(11 + 40 / 60.0), 16.0, "estimated", "manual")) else emptyList()
    return DayAnswer(
        date = date,
        timeline = Timeline(
            cgm = cgm,
            boluses = boluses,
            basal = basal,
            pumpEvents = pumpEvents,
            sleepWindows = listOf(Span(date.atStartOfDay(), at(7.0)), Span(at(23.0), date.plusDays(1).atStartOfDay())),
            insulinTotals = totals(boluses),
        ),
        carbEntries = carbs,
        findings = listOf(Finding(at(13 + 10 / 60.0), "meal", 92.0, listOf(Lever("late-bolus", "Late bolus")))),
        glucose = shares(cgm),
    )
}

/** The insulin of a day of [boluses], with [basal] U of basal where the pump's profile had 20.4 U. */
fun totals(boluses: List<Bolus>, basal: Double = 29.3) = InsulinTotals(basal, basal + boluses.sumOf { it.insulin }, 20.4)

internal fun shares(cgm: List<Cgm>): GlucoseShares {
    val percent = { n: Int -> Math.round(1000.0 * n / cgm.size) / 10.0 }
    return GlucoseShares(percent(cgm.count { it.bg in 70.0..180.0 }), percent(cgm.count { it.bg < 70 }), percent(cgm.count { it.bg > 180 }))
}

/**
 * [sunday] on a day the clock moved by [hours] at [at] o'clock, in the order it was lived, as the
 * phone answers it: with no gap in the sensor, and running on past midnight after a move back.
 */
fun travelled(at: Double, hours: Double): DayAnswer {
    val s = sunday()
    val midnight = SUNDAY.atStartOfDay()
    fun LocalDateTime.plusHours(h: Double) = plusSeconds((h * 3600).roundToInt().toLong())
    val moved = midnight.plusHours(at)
    val end = midnight.plusDays(1)
    fun <T> List<T>.lived(t: (T) -> LocalDateTime, put: (T, LocalDateTime, Int) -> T) =
        map { if (t(it) < moved) it else put(it, t(it).plusHours(hours), 1) }.filter { t(it) < end }
    val gap = (108 until 135).map { Cgm(midnight.plusMinutes(it * 5L), 176 - (it - 108) * 1.9) }
    val line = s.timeline.cgm.filter { it.t.hour < 9 } + gap + s.timeline.cgm.filter { it.t.hour >= 9 }
    val night = line.take(120).map { Cgm(it.t.plusDays(1), it.bg + 98) }
    return s.copy(
        timeline = s.timeline.copy(
            cgm = (line + night).lived({ it.t }) { r, t, i -> r.copy(t = t, stretch = i) },
            basal = (s.timeline.basal + s.timeline.basal.take(30).map { it.copy(t = it.t.plusDays(1)) }).lived({ it.t }) { r, t, i -> r.copy(t = t, stretch = i) },
            boluses = s.timeline.boluses.lived({ it.t }) { r, t, i -> r.copy(t = t, stretch = i) },
            stretches = (-hours * 60).roundToInt().let { back -> listOf(Stretch(midnight, moved, null, -back), Stretch(moved.plusHours(hours), end, -back, null)) },
        ),
        findings = s.findings.lived({ it.t }) { f, t, i -> f.copy(t = t, stretch = i) },
    )
}

/** [sunday] with five boluses from 3:22 to 3:34 PM, a mistyped 50 g at 11:40 AM, a tuning round's own 15 g, and two boluses Control-IQ gave by itself. */
fun bunched(): DayAnswer = sunday(logged = true).let { s ->
    fun at(h: Int, m: Int) = SUNDAY.atTime(h, m)
    val own = listOf(22 to 0.40, 25 to 0.35, 28 to 0.30, 31 to 0.25, 34 to 0.20).map { (m, units) -> Bolus(at(15, m), units, null, null, false) }
    val controlIq = listOf(at(4, 10) to 0.24, at(16, 20) to 0.24).map { (t, units) -> Bolus(t, units, null, null, false, controlIq = true) }
    val boluses = (s.timeline.boluses.filter { it.t != at(16, 20) } + own + controlIq).sortedBy { it.t }
    s.copy(
        timeline = s.timeline.copy(boluses = boluses, insulinTotals = totals(boluses)),
        carbEntries = listOf(s.carbEntries.single().copy(grams = 50.0), CarbEntry(2, at(20, 5), 15.0, "exact", "manual", CarbEntry.ROUND_NOTE + "r")),
    )
}

/** A quieter Saturday 24 May, for picking another day. */
fun saturday(): DayAnswer {
    val date = SUNDAY.minusDays(1)
    val s = sunday()
    val shift = { t: LocalDateTime -> t.minusDays(1) }
    return DayAnswer(
        date = date,
        timeline = s.timeline.copy(
            cgm = s.timeline.cgm.map { Cgm(shift(it.t), it.bg * 0.85 + 12) },
            boluses = s.timeline.boluses.take(3).map { it.copy(t = shift(it.t)) },
            basal = s.timeline.basal.map { it.copy(t = shift(it.t)) },
            sleepWindows = s.timeline.sleepWindows.map { Span(shift(it.start), shift(it.end)) },
            insulinTotals = totals(s.timeline.boluses.take(3), 27.9),
        ),
        carbEntries = emptyList(),
        findings = emptyList(),
    )
}

/** The low of the pictures' panel: Sat 24 May, 10:35 PM, 60. */
val LOW_SAT = low(LocalDateTime.of(2025, 5, 24, 22, 35), 60)
/** A second low: Wed 21 May, 3:10 AM, 64. */
val LOW_WED = low(LocalDateTime.of(2025, 5, 21, 3, 10), 64)
/** A rise never bolused for: Thu 22 May, 1:40 PM, 236. */
val RISE_THU = rise(LocalDateTime.of(2025, 5, 22, 13, 40), 236)

/** A low at [nadir] mg/dL, its readings two hours either side shaped as in the picture. */
fun low(at: LocalDateTime, nadir: Int): Prompt {
    val keys = listOf(0.0 to 104.0, 0.5 to 92.0, 1.0 to 80.0, 1.5 to 69.0, 2.0 to nadir.toDouble(), 2.3 to 72.0, 2.6 to 100.0, 3.0 to 134.0, 3.5 to 148.0, 4.0 to 150.0)
    return prompt(Prompt.LOW, at, nadir, keys, "Did you eat carbs to treat this low?")
}

/** A rise to [peak] mg/dL after a meal with no bolus. */
fun rise(at: LocalDateTime, peak: Int): Prompt {
    val keys = listOf(0.0 to 118.0, 0.5 to 116.0, 1.0 to 124.0, 1.5 to 168.0, 2.0 to peak.toDouble(), 2.5 to 224.0, 3.0 to 196.0, 3.5 to 172.0, 4.0 to 160.0)
    return prompt(Prompt.RISE, at, peak, keys, "Did you eat without a bolus?")
}

private fun prompt(detector: String, at: LocalDateTime, key: Int, keys: List<Pair<Double, Double>>, question: String): Prompt {
    val start = at.minusHours(2)
    val cgm = (0..48).map { i ->
        val h = i * 5 / 60.0
        val (a, b) = keys.zipWithNext().first { (a, b) -> h >= a.first && h <= b.first }
        val f = (h - a.first) / (b.first - a.first)
        Cgm(start.plusMinutes(i * 5L), Math.round(a.second + (b.second - a.second) * f).toDouble())
    }
    return Prompt(detector, at.minusMinutes(25), key.toDouble(), at, question, null, 1.0, cgm, null)
}

/**
 * The navigator for April and May: readings every day from 28 April to 25 May, one line wandering
 * through meals with now and then a high or a low, as in the picker's picture. A month runs from a
 * week before it to a week after.
 */
fun navigator(today: LocalDate = SUNDAY): Map<YearMonth, DayNavigator> {
    val first = LocalDate.of(2025, 3, 24)
    val random = Random(21)
    val curves = mutableMapOf<LocalDate, List<CurvePoint>>()
    var g = 120.0
    var d = first
    while (d <= today) {
        val bad = random.nextDouble(0.0, 0.6)
        val peaks = listOf(random.nextDouble(7.0, 9.5) to 45 + 190 * bad * random.nextDouble(), random.nextDouble(12.0, 14.5) to 50 + 170 * bad, random.nextDouble(18.0, 20.5) to 45 + 230 * bad * random.nextDouble(0.5, 1.0))
        val dip = if (random.nextDouble() < 0.5) listOf(3.5, 16.5, 22.8)[random.nextInt(3)] else null
        curves[d] = (0 until 48).map { k ->
            val h = k / 2.0
            val v = 108 + peaks.sumOf { (c, a) -> a * exp(-((h - c) / 1.5) * ((h - c) / 1.5)) } - (if (dip != null) 62 * exp(-((h - dip) / 0.8) * ((h - dip) / 0.8)) else 0.0) + random.nextDouble(-5.0, 5.0)
            g += (v - g) * 0.75
            CurvePoint(k / 48.0, Math.round(g.coerceIn(52.0, 285.0)).toDouble())
        }
        d = d.plusDays(1)
    }
    return listOf(YearMonth.of(2025, 4), YearMonth.of(2025, 5)).associateWith { m ->
        val days = generateSequence(m.atDay(1).minusDays(7)) { it.plusDays(1) }.takeWhile { it <= m.atEndOfMonth().plusDays(7) }.map { day ->
            val curve = curves[day].orEmpty()
            NavigatorDay(day, curve.isNotEmpty(), 0, 0, 0, curve)
        }.toList()
        DayNavigator(m, days)
    }
}

/** Day as the pictures show it, with [prompts] still to answer. */
fun dayState(prompts: List<Prompt> = listOf(LOW_SAT), day: DayAnswer = sunday()) = DayState(
    today = SUNDAY,
    latest = SUNDAY,
    first = YearMonth.of(2025, 3),
    days = mapOf(day.date to day),
    navigator = navigator(),
    prompts = prompts,
)

/**
 * A day with every kind of row, made up: the clustered day with a low at 5:30 PM, a pre-bolus, a suggestion, two meals with a
 * late bolus and one pattern of its own.
 */
fun everything(): DayAnswer = bunched().let { s ->
    val cgm = s.timeline.cgm.map { r ->
        val h = r.t.hour + r.t.minute / 60.0
        val deep = when { h in 16.6..17.75 -> (h - 16.6) / 1.15; h in 17.75..18.9 -> (18.9 - h) / 1.15; else -> 0.0 }
        r.copy(bg = Math.round(r.bg + (61 - r.bg) * deep * deep * (3 - 2 * deep)).toDouble())
    }
    val boluses = (s.timeline.boluses + Bolus(SUNDAY.atTime(18, 12), 1.50, null, 66.0, false, preBolus = true, minutes = 23) + Bolus(SUNDAY.atTime(22, 40), 0.30, null, null, false, suggested = true)).sortedBy { it.t }
    fun finding(h: Int, m: Int, kind: String, title: String) = Finding(SUNDAY.atTime(h, m), kind, null, listOf(Lever(title, title)))
    s.copy(
        timeline = s.timeline.copy(cgm = cgm, boluses = boluses, insulinTotals = totals(boluses)),
        findings = listOf(finding(13, 12, "meal", "Late bolus"), finding(17, 45, "low", "Stacked corrections"), finding(21, 20, "meal", "Late bolus")),
        glucose = shares(cgm),
    )
}
