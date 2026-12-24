package com.harmonichq.analysis.rows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Made-up settings and boluses, by hand, for the rules of the engine's `settings.py`, `epochs.py` and `ic_history.py`. */
class SettingsTest {
    private fun day(d: Int, clock: String = "09:00:00") = WallTime.parse("2026-06-%02d $clock".format(d))

    private fun segment(start: Int, basal: Double = 0.6, factor: Int = 30, ratio: Double = 7.0) = ProfileSegment(start, basal, factor, ratio, 110)

    private fun snapshot(d: Int, vararg segments: ProfileSegment = arrayOf(segment(0)), active: Int = 4, other: List<ProfileSegment> = listOf(segment(0, 1.0, 50, 9.0))) =
        Snapshot(day(d), active, listOf(Profile(0, other), Profile(4, segments.asList())))

    private fun bolus(d: Int, clock: String = "08:00:00", ratio: Double? = null, factor: Double? = null) = BolusEvent(day(d, clock), carbRatio = ratio, correctionFactor = factor)

    // --- Changes

    @Test
    fun aChangeIsDatedAtTheSnapshotThatShowsIt() {
        val first = snapshot(1)
        assertEquals(emptyList<SettingChange>(), changes(listOf(first, snapshot(2))))
        assertEquals(
            listOf(SettingChange.Switch(day(5), 4, 0), SettingChange.Edit(day(5), 4, Parameter.CORRECTION_FACTOR, listOf(Programmed(0, 30.0)), listOf(Programmed(0, 40.0)))),
            changes(listOf(snapshot(5, segment(0, factor = 40), active = 0), first)),
        )
        assertEquals("a profile seen for the first time", emptyList<SettingChange>(), changes(listOf(first.copy(profiles = first.profiles.drop(1)), snapshot(2))))
    }

    @Test
    fun aDayWrapsRound() {
        val grid = halfHours(listOf(Programmed(600, 2.0), Programmed(75, 1.0)))
        assertEquals(listOf(2.0, 2.0, 2.0, 1.0), grid.take(4))
        assertEquals(listOf(1.0, 2.0), grid.subList(19, 21))
        assertEquals(List(48) { null }, halfHours(emptyList()))
        // A segment inside a half hour does not show at either end of it.
        assertEquals(emptyList<Parameter>(), differences(Profile(1, listOf(segment(0))), Profile(2, listOf(segment(0), segment(605, basal = 9.0), segment(615)))))
        assertEquals(listOf(Parameter.BASAL_RATE, Parameter.CARB_RATIO), differences(Profile(1, listOf(segment(0))), Profile(2, listOf(segment(0, 0.7, ratio = 7.5)))))
    }

    @Test
    fun aProfileThatThePumpDoesNotHaveHasNoValues() = assertEquals(emptyList<Programmed>(), snapshot(1, active = 9).schedule(Parameter.CARB_RATIO))

    @Test
    fun valuesGoToThePumpsStep() {
        assertEquals(listOf(0.812, 0.814), listOf(0.8125, 0.8135).map(::basalAtPumpStep))
        assertEquals(listOf(9.9, 10.0, 10.0, 10.0, 12.0), listOf(9.94, 9.96, 10.0, 10.5, 11.5).map(::carbRatioAtPumpStep))
    }

    // --- The correction factor of a meal

    @Test
    fun aBolusHasItsOwnFactorOrTheProfiles() {
        val factors = CorrectionFactors(listOf(snapshot(9, segment(0, factor = 44)), snapshot(5, segment(360, factor = 35), segment(1200, factor = 25))))
        assertEquals(41.0, factors.at(bolus(6, factor = 41.0)))
        assertEquals("not positive is none", 35.0, factors.at(bolus(6, factor = 0.0)))
        assertEquals("before the first segment", 25.0, factors.at(bolus(6, "05:59:59")))
        assertEquals(44.0, factors.at(bolus(9, "09:00:00")))
        assertNull("before the first snapshot", factors.at(bolus(5, "08:59:59")))
        assertNull(CorrectionFactors(listOf(snapshot(1, segment(0, factor = 0)))).at(bolus(2)))
        assertNull(CorrectionFactors(listOf(snapshot(1, active = 9))).at(bolus(2)))
        assertEquals(50.0, CorrectionFactors(50.0).at(bolus(2, factor = 41.0)))
        assertNull(CorrectionFactors(0.0).at(bolus(2, factor = 41.0)))
    }

    // --- Since when a setting has been what it is

    private fun basal(d: Int, clock: String, rate: Double?) = BasalEvent(day(d, clock), "algorithmDelivery", programmed = rate)

    @Test
    fun aHalfHoursRateIsItsCommonestThatDay() {
        val records = listOf(1 to 0.6, 2 to 0.6, 3 to 0.8, 4 to 0.8).flatMap { (d, rate) ->
            listOf(basal(d, "12:01:00", rate), basal(d, "12:06:00", rate), basal(d, "12:11:00", 0.3), basal(d, "15:00:00", 0.9), basal(d, "16:00:00", null))
        }
        assertEquals(mapOf(24 to day(3, "12:01:00"), 30 to null), basalSlotChanges(records.reversed()))
        assertEquals(Epoch(day(3, "12:01:00"), null), basalEpoch(records))
        assertEquals(Epoch(null, null), basalEpoch(emptyList()))
        // Of two as common, the higher.
        assertEquals(mapOf(16 to null), basalSlotChanges(listOf(basal(1, "08:00:00", 0.5), basal(1, "08:05:00", 0.7), basal(2, "08:00:00", 0.7))))
    }

    @Test
    fun theSettingsShowACarbRatioFromTheirFirstSnapshotOrItsLastChange() {
        assertEquals(Epoch(null, null), carbRatioEpoch(emptyList()))
        assertEquals(Epoch(null, day(1)), carbRatioEpoch(listOf(snapshot(5, segment(0, factor = 40)), snapshot(1))))
        assertEquals("a switch to other ratios", Epoch(day(5), null), carbRatioEpoch(listOf(snapshot(1), snapshot(5, active = 0), snapshot(6, active = 0))))
        assertEquals("a switch to the same ones", Epoch(null, day(1)), carbRatioEpoch(listOf(snapshot(1), snapshot(5, active = 0, other = listOf(segment(0))))))
    }

    @Test
    fun aCarbRatioOnBolusesCountsFromItsSecondDay() {
        fun epoch(vararg ratios: Double?) = carbRatioEpochFromBoluses(ratios.mapIndexed { i, ratio -> bolus(i + 1, ratio = ratio) })
        assertEquals(Epoch(null, null), epoch(null, null))
        assertEquals(Epoch(null, day(1, "08:00:00")), epoch(5.0, 5.0, 4.0))
        assertEquals(Epoch(null, day(1, "08:00:00")), epoch(5.0, 5.0, 4.5, 5.0, 5.0))
        assertEquals(Epoch(day(3, "08:00:00"), null), epoch(5.0, 5.0, 4.0, null, 4.0))
        assertEquals("none for two days", Epoch(null, day(1, "08:00:00")), epoch(5.0, 4.0, 5.0))
        assertEquals("the first is left out", Epoch(null, day(2, "08:00:00")), epoch(4.0, 5.0, 5.0))
    }

    @Test
    fun theLaterChangeWinsAndTheEarlierProof() {
        fun together(settings: Epoch, boluses: Epoch) = together(settings, boluses, windowStart = day(10))
        assertEquals(Epoch(day(25), null), together(Epoch(day(20), null), Epoch(day(25), null)))
        assertEquals(Epoch(day(25), null), together(Epoch(null, day(28)), Epoch(day(25), null)))
        assertEquals(Epoch(null, day(15)), together(Epoch(null, day(28)), Epoch(null, day(15))))
        assertEquals("proven for all of the window", Epoch(null, null), together(Epoch(null, day(28)), Epoch(null, day(10))))
        assertEquals("the settings alone do not prove it", Epoch(null, day(5)), together(Epoch(null, day(5)), Epoch(null, null)))
    }

    // --- Which past carb ratio a run of meals is evidence for

    private fun ratios(vararg of: Pair<Int, Double>) = of.map { (start, ratio) -> Programmed(start, ratio) }

    @Test
    fun equalNeighboursAreOneBlockAlsoAcrossMidnight() {
        assertEquals(
            listOf(RatioBlock(1200, 480, 6.0, listOf(1200, 0, 360)), RatioBlock(480, 1200, 5.0, listOf(480))),
            ratioBlocks(ratios(480 to 5.0, 0 to 6.0, 360 to 6.0, 1200 to 6.0)),
        )
        assertEquals(listOf(RatioBlock(0, 1440, 6.0, listOf(0, 700))), ratioBlocks(ratios(0 to 6.0, 700 to 6.0)))
        assertEquals("not a ratio", listOf(null, 6.0), ratioBlocks(ratios(0 to 0.0, 700 to 6.0)).map { it.ratio })
        assertEquals(emptyList<RatioBlock>(), ratioBlocks(emptyList()))
    }

    @Test
    fun aRunIsProofOnlyInsideOneBlockAndOneStretchOfSettings() {
        val snapshots = listOf(
            snapshot(1, segment(0, ratio = 6.0), segment(480, ratio = 5.0), segment(1200, ratio = 6.0)),
            snapshot(3, segment(0, ratio = 6.0), segment(480, ratio = 5.0), segment(1200, ratio = 6.0)),
            snapshot(5, active = 0, other = listOf(segment(0, ratio = 6.0), segment(480, ratio = 5.0), segment(1200, ratio = 6.0))),
        )
        fun run(start: WallTime, end: WallTime, vararg boluses: Pair<WallTime, Double?>) = MealRunEvidence(start, end, boluses.asList())
        fun proven(run: MealRunEvidence) = proveRuns(listOf(run), snapshots)[run.start]

        val lunch = day(2, "12:00:00")
        val evening = day(3, "23:30:00")
        assertEquals(ProvenRun(PastBlock(480, 1200, 5.0), day(5)), proven(run(lunch, day(2, "16:00:00"), lunch to 5.0, day(2, "13:00:00") to 5.0)))
        assertEquals("over midnight", ProvenRun(PastBlock(1200, 480, 6.0), day(5)), proven(run(evening, day(4, "05:00:00"), evening to 6.0, day(4, "00:30:00") to 6.0)))
        assertEquals("under today's settings", ProvenRun(PastBlock(480, 1200, 5.0), null), proven(run(day(5), day(5, "13:00:00"), day(5) to 5.0)))

        assertNull("before the first snapshot", proven(run(day(1, "08:59:59"), day(1, "12:00:00"), day(1, "08:59:59") to 5.0)))
        assertNull("over a switch", proven(run(day(5, "08:30:00"), day(5), day(5, "08:30:00") to 5.0)))
        assertNull("over two blocks", proven(run(day(2, "07:30:00"), day(2, "12:00:00"), day(2, "07:30:00") to 6.0, day(2, "08:30:00") to 6.0)))
        assertNull("one with no ratio", proven(run(lunch, day(2, "16:00:00"), lunch to 5.0, day(2, "13:00:00") to null)))
        assertNull("another ratio", proven(run(lunch, day(2, "16:00:00"), lunch to 5.5)))
        assertNull("no bolus", proven(run(lunch, day(2, "16:00:00"))))
        assertEquals(emptyMap<WallTime, ProvenRun>(), proveRuns(listOf(run(lunch, lunch, lunch to 5.0)), emptyList()))
    }

    @Test
    fun aPastBlockIsHeldAgainstTheRatiosThereNow() {
        val now = ratios(0 to 6.0, 480 to 5.0, 1200 to 6.5)
        assertEquals(listOf(5.0, 6.0), ratiosNow(PastBlock(400, 1200, 5.0), now))
        assertEquals(listOf(6.0, 6.5), ratiosNow(PastBlock(1200, 480, 5.0), now))
        assertEquals("one is not a ratio", emptyList<Double>(), ratiosNow(PastBlock(0, 1440, 5.0), ratios(0 to 6.0, 480 to 0.0)))
    }

    /** As the Python engine writes them. */
    @Test
    fun namesAreThePythonEngines() {
        assertEquals("ich1_WzEyMDAsNDgwLCI2Il0", PastBlock(1200, 480, 6.0).id)
        assertEquals("ich1_WzAsMTQ0MCwiNS4yNSJd", PastBlock(0, 1440, 5.25).id)
        assertEquals("ich1_WzAsMTQ0MCwiMTAwIl0", PastBlock(0, 1440, 100.0).id)
        assertEquals("icr1_WyIyMDI2LTA2LTAyVDEyOjAwOjAwIl0", mealRunId(day(2, "12:00:00")))
    }
}
