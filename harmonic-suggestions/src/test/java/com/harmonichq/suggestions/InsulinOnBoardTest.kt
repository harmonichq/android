package com.harmonichq.suggestions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** Insulin on board told apart, on made-up boluses and basal, worked by hand from the curve. */
class InsulinOnBoardTest {
    // 2026-03-10 15:00 in Phoenix.
    private val now = Instant.parse("2026-03-10T22:00:00Z")
    private val profile = PumpProfile(listOf(ProfileSegment(0, 1.0, 40.0, 8.0, 110.0)))

    private fun ago(minutes: Long): Instant = now - Duration.ofMinutes(minutes)

    private fun of(boluses: List<Bolus> = emptyList(), basal: List<BasalDelivery> = emptyList()) =
        InsulinOnBoard.of(SuggestionInputs(now, emptyList(), boluses, basal, emptyList(), profile, SuggestionLimits(10.0)))

    @Test
    fun aBolusLeavesTheCurvesShare() {
        for ((minutes, share) in listOf(0L to 1.0, 20L to 0.984, 60L to 0.768, 70L to (0.768 + 0.623) / 2, 200L to 0.067, 280L to 0.003, 300L to 0.0, 600L to 0.0)) {
            assertEquals("$minutes minutes", share, of(listOf(Bolus(ago(minutes), 1.0))).bolus, 1e-9)
        }
    }

    @Test
    fun bolusesAdd() {
        val two = listOf(Bolus(ago(120), 2.0, pumpId = 8), Bolus(ago(20), 0.5, pumpId = 9))
        assertEquals(InsulinLeft(2 * 0.35 + 0.5 * 0.984, 0.0, now, two[1]), of(two))
        assertNull(of().newest)
    }

    /** One still to come, as a clock set back can date it, is not on board yet. */
    @Test
    fun aBolusAheadOfTheMomentIsNotCounted() = assertEquals(InsulinLeft(0.0, 0.0, now, null), of(listOf(Bolus(now.plusSeconds(60), 1.0))))

    @Test
    fun basalAtTheProfilesRateLeavesNone() = assertEquals(0.0, of(basal = (0L until 60).map { BasalDelivery(ago(300 - 5 * it), 5.0, 1.0, 1.0) }).basal, 1e-9)

    /** The hour from 80 to 20 minutes ago: twelve slices of 1/12 U, each at the share of its middle. */
    @Test
    fun basalHeldBackIsUnderZeroAndBasalAddedIsOver() {
        val middles = (0 until 12).map { 77.5 - 5 * it }
        val shares = middles.sumOf { m -> if (m > 60) 0.768 - 0.145 * (m - 60) / 20 else if (m > 40) 0.896 - 0.128 * (m - 40) / 20 else 0.984 - 0.088 * (m - 20) / 20 }
        assertEquals(-shares / 12, of(basal = listOf(BasalDelivery(ago(80), 60.0, 0.0, 1.0))).basal, 1e-9)
        assertEquals(shares / 12 * 0.5, of(basal = listOf(BasalDelivery(ago(80), 60.0, 1.5, 1.0))).basal, 1e-9)
        assertTrue(shares / 12 in 0.8..0.85)
    }

    @Test
    fun aRowWithNoProfileRateGoesByTheProfilesSchedule() =
        assertEquals(of(basal = listOf(BasalDelivery(ago(80), 60.0, 0.0, 1.0))), of(basal = listOf(BasalDelivery(ago(80), 60.0, 0.0))))

    @Test
    fun whatWasDeliveredOver300MinutesAgoLeavesNothing() =
        assertEquals(InsulinLeft(0.0, 0.0, now, Bolus(ago(301), 5.0)), of(listOf(Bolus(ago(301), 5.0)), listOf(BasalDelivery(ago(420), 120.0, 3.0, 1.0))))
}
