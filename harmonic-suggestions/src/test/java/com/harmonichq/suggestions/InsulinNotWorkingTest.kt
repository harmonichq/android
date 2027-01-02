package com.harmonichq.suggestions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** What [InsulinNotWorking] calls insulin that is not working. */
internal data class NotWorkingLimits(
    /** Glucose has been over [HIGH] for this long. */
    val highFor: Duration,
    /** The bolus insulin that acted in that time should have brought glucose down this far, in mg/dL. */
    val fallExpected: Double,
    /** It came down less than this share of that. */
    val shareSeen: Double,
    /** No carbs in this long. */
    val noCarbsFor: Duration,
) {
    companion object {
        const val HIGH = 180.0
    }
}

/** The pump was stopped, or refilled, [from] one moment [until] another: the same one for a refill. */
internal data class Interruption(val from: Instant, val until: Instant = from)

/** How far glucose should have come down and how far it did, in mg/dL: under zero when it rose. */
internal data class Falls(val expected: Double, val seen: Double)

/**
 * Whether insulin seems not to be working, tried against recorded history before the app has any such thing (#96,
 * docs/research/insulin-not-working.md). It cannot tell a failing site from a day when insulin does less.
 */
internal object InsulinNotWorking {
    /** The falls at [inputs]' newest reading when they say so; null when they do not, or it cannot be known. [interrupted] are the pump's stops and refills. */
    fun at(inputs: SuggestionInputs, limits: NotWorkingLimits, interrupted: List<Interruption> = emptyList()): Falls? {
        val readings = inputs.glucose.sortedBy { it.time }
        val newest = readings.lastOrNull() ?: return null
        val from = newest.time - limits.highFor
        val first = readings.indexOfLast { it.time <= from + WOBBLE }.takeIf { it >= 0 } ?: return null
        val during = readings.drop(first)
        if (during.any { !it.accepted || it.mgdl <= NotWorkingLimits.HIGH }) return null
        if (from - during.first().time > LONGEST_GAP || during.zipWithNext().any { (a, b) -> b.time - a.time > LONGEST_GAP }) return null
        if (inputs.carbs.any { it.time > newest.time - limits.noCarbsFor }) return null

        val start = during.first()
        if (interrupted.any { it.until >= start.time && it.from <= newest.time }) return null
        val factor = Scheduled.at(inputs.now, inputs.profile)?.correctionFactor ?: return null
        fun left(bolus: Bolus, at: Instant) = if (at < bolus.time) bolus.units else ForecastSuggestion.acting(bolus, at)
        val expected = inputs.boluses.filter { it.time <= newest.time }.sumOf { left(it, start.time) - left(it, newest.time) } * factor
        val seen = start.mgdl - newest.mgdl
        return Falls(expected, seen).takeIf { expected >= limits.fallExpected && seen < expected * limits.shareSeen }
    }

    private operator fun Instant.minus(other: Instant) = Duration.between(other, this)
    private val WOBBLE: Duration = Duration.ofMinutes(1)
    private val LONGEST_GAP: Duration = Duration.ofMinutes(15)
}

class InsulinNotWorkingTest {
    private val now = Instant.parse("2026-11-10T19:00:00Z")
    private fun ago(minutes: Int) = now - Duration.ofMinutes(minutes.toLong())

    /** Steady at 250 for four hours, 2 U given two hours ago at 40 mg/dL a unit, nothing eaten. */
    private val failedSite = inputs { 250.0 }

    private fun inputs(bolusAgo: Int = 120, mgdl: (Int) -> Double) = SuggestionInputs(
        now = now,
        glucose = (240 downTo 0 step 5).map { Glucose(ago(it), mgdl(it)) },
        boluses = listOf(Bolus(ago(bolusAgo), 2.0)),
        basal = emptyList(),
        carbs = emptyList(),
        profile = PumpProfile(listOf(ProfileSegment(0, 0.8, 40.0, 10.0, 110.0))),
        settings = SuggestionLimits(10.0),
    )

    private fun at(inputs: SuggestionInputs, interrupted: List<Interruption> = emptyList()) = InsulinNotWorking.at(inputs, LIMITS, interrupted)

    @Test
    fun highAndSteadyAfterACorrection_isNotWorking() {
        // 0.99 of it was still to act when it was given, 0.14 two hours on: 1.70 U acted.
        val falls = at(failedSite)!!
        assertEquals(68.0, falls.expected, 0.1)
        assertEquals(0.0, falls.seen, 0.0)
    }

    @Test
    fun risingAfterACorrection_isNotWorking() = assertNotNull(at(inputs { 300.0 - it / 4.0 }))

    @Test
    fun aCorrectionThatBringsItDown_isWorking() = assertNull(at(inputs { 200.0 + it / 2.0 }))

    @Test
    fun aCorrectionJustGiven_isNotJudged() = assertNull(at(inputs(bolusAgo = 30) { 250.0 }))

    @Test
    fun aReadingInRange_isNotJudged() = assertNull(at(inputs { if (it == 60) 180.0 else 250.0 }))

    @Test
    fun carbs_areNotJudged() {
        assertNull(at(failedSite.copy(carbs = listOf(Carbs(ago(239), 10.0)))))
        assertNotNull(at(failedSite.copy(carbs = listOf(Carbs(ago(240), 10.0)))))
    }

    @Test
    fun aStopOrARefill_isNotJudged() {
        assertNull(at(failedSite, listOf(Interruption(ago(60))))) // A refill.
        assertNull(at(failedSite, listOf(Interruption(ago(130), ago(60)))))
        assertNull(at(failedSite, listOf(Interruption(ago(150), now + Duration.ofMinutes(10)))))
        assertNotNull(at(failedSite, listOf(Interruption(ago(180), ago(130)))))
    }

    @Test
    fun aGapInTheReadings_isNotJudged() {
        fun without(vararg minutes: Int) = failedSite.copy(glucose = failedSite.glucose.filter { it.time !in minutes.map(::ago) })
        assertNotNull(at(without(60, 65)))
        assertNull(at(without(60, 65, 70)))
        assertNull(at(failedSite.copy(glucose = failedSite.glucose.takeLast(20))))
    }

    @Test
    fun aRejectedReading_isNotJudged() =
        assertNull(at(failedSite.copy(glucose = failedSite.glucose.map { if (it.time == ago(60)) it.copy(accepted = false) else it })))

    private companion object {
        val LIMITS = NotWorkingLimits(Duration.ofHours(2), fallExpected = 60.0, shareSeen = 0.25, noCarbsFor = Duration.ofHours(4))
    }
}
