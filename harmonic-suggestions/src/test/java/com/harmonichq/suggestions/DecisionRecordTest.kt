package com.harmonichq.suggestions

import com.google.gson.JsonParser
import com.harmonichq.suggestions.ForecastAnswer.Cause
import com.harmonichq.suggestions.ForecastAnswer.Stop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Decisions kept and worked out again, with the app's own rules on made-up readings and a made-up profile. */
class DecisionRecordTest {
    @get:Rule val temporary = TemporaryFolder()
    private val folder get() = File(temporary.root, "decisions")
    private val record by lazy { DecisionRecord(folder) }

    // 2026-03-10 15:00 in Phoenix, some ten seconds after the newest reading. A time has more than milliseconds.
    private val newest = Instant.parse("2026-03-10T22:00:00.123Z")
    private val now = newest.plusNanos(10_123_456_789)
    private fun ago(minutes: Long): Instant = newest - Duration.ofMinutes(minutes)

    private fun inputs(
        correctionFactor: Double = 40.0, carbRatio: Double = 9.0, segments: List<ProfileSegment> = listOf(ProfileSegment(0, 0.8, correctionFactor, carbRatio, 100.0)),
        boluses: List<Bolus> = emptyList(), basal: List<BasalDelivery> = emptyList(), readings: Long = 100, stop: BasalStop? = null, mgdl: (Long) -> Double = { 200.0 + it % 2 },
    ) = SuggestionInputs(
        now, (readings - 1 downTo 0L).map { Glucose(ago(it * 5), mgdl(it * 5)) }, boluses, basal, emptyList(), PumpProfile(segments), SuggestionLimits(10.0), stop = stop,
    )

    private fun moment(inputs: SuggestionInputs? = inputs()) =
        Moment(now, boluses = true, carbs = true, quiet = false, pumpConnected = true, bolusBusy = false, lastBolus = LastBolus.None, inputs = inputs, onBoard = 1.25)

    private fun SuggestionInputs.newest(change: (Glucose) -> Glucose) = copy(glucose = glucose.dropLast(1) + change(glucose.last()))

    /** Decided as the app does, by [s]. */
    private fun decide(m: Moment, s: Suggestions = Suggestions(), bolusesOn: Boolean = true, round: Boolean = false): Decision {
        val r = s.read(m)
        return Decision(
            m.now, newest, Decision.Trigger.NEW_READING, "abc1234", ZoneId.systemDefault().id, m, now.minusSeconds(2), Decision.OnBoard(1.25, now.minusSeconds(1)), bolusesOn, round, r.worked,
            (r.bolus as? Change.Started)?.live?.let { Decision.Offer(it.runId, it.id, it.dismissed, it.quiet) },
            (r.carbs as? CarbsChange.Started)?.live?.let { Decision.Offer(it.runId, it.id, it.dismissed, it.quiet) },
        )
    }

    private fun startsDuring(): Suggestions {
        lateinit var s: Suggestions
        s = Suggestions(workOut = { inputs, onBoard, asked -> s.bolusStarted(); ForecastSuggestion.at(inputs, onBoard, asked) })
        return s
    }

    private fun DecisionRecord.all(unreadable: Int = 0) = buildList { assertEquals("lines that could not be read", unreadable, read { add(it) }) }
    private fun keptAndRead(d: Decision): Decision { record.add(d); return record.all().last() }

    private val falling = { it: Long -> if (it > 60) 160.0 + it % 2 else 90.0 + it }

    /** By the reason each gives; null for a suggestion. */
    private val silent: List<Pair<String?, () -> Decision>> = listOf(
        null to { decide(moment()) },
        Decision.PUMP_NOT_CONNECTED to { decide(moment().copy(pumpConnected = false)) },
        Decision.PRE_BOLUS to { decide(moment().copy(preBolus = true)) },
        Decision.BOLUS_RUNNING to { decide(moment().copy(bolusBusy = true)) },
        Decision.BOLUS_RUNNING to { Suggestions().let { s -> s.bolusStarted(); decide(moment().copy(bolusesStarted = 0), s) } },
        Decision.BOLUS_STARTED to { decide(moment(), startsDuring()) },
        "UNREAD: Could not read the pump's clock" to { decide(moment(null).copy(unread = "Could not read the pump's clock")) },
        Decision.NO_READING to { decide(moment(inputs().let { i -> i.copy(glucose = i.glucose.dropLast(3)) })) },
        Decision.BOLUSES_OFF to { decide(moment().copy(boluses = false), bolusesOn = false) },
        Decision.TUNING_ROUND to { decide(moment().copy(boluses = false), round = true) },
        Decision.MUTED to { decide(moment().copy(quiet = true)) },
        Decision.THREW to { Decision(now, newest, Decision.Trigger.READING_REJECTED, "abc1234", "America/Phoenix", error = "made up") },
        Stop.SENSOR_ERROR.name to { decide(moment(inputs().copy(newestHasNoValue = true))) },
        Stop.READING_AGE.name to { decide(moment(inputs().newest { it.copy(time = now.plusSeconds(360)) })) },
        Stop.GLUCOSE_UNCHANGED.name to { decide(moment(inputs { 200.0 })) },
        Stop.GLUCOSE_JUMPED.name to { decide(moment(inputs { if (it == 0L) 300.0 else 200.0 })) },
        Stop.READING_REJECTED.name to { decide(moment(inputs().newest { it.copy(accepted = false) })) },
        Stop.CARBS_ASKED.name to { decide(moment(inputs(mgdl = falling, boluses = listOf(Bolus(ago(30), 3.0))))) },
        Stop.GLUCOSE_LOW.name to { decide(moment(inputs { 70.0 - minOf(it, 10) })) },
        Stop.FORECAST_LOW.name to { decide(moment(inputs(carbRatio = 0.01, mgdl = falling, boluses = listOf(Bolus(ago(30), 3.0))))) },
        Stop.OVER_MAX_ON_BOARD.name to { decide(moment().copy(onBoard = 10.5)) },
        Stop.JUST_BOLUSED.name to { decide(moment().copy(lastBolus = LastBolus.Delivered(Bolus(now.minusSeconds(60), 0.1, 77)))) },
        Stop.TOO_SMALL.name to { decide(moment(inputs { 100.0 + it % 2 })) },
        Stop.PUMP_STOPPED.name to { decide(moment().copy(pumpStopped = true)) },
        Stop.PUMP_STOPPED.name to { decide(moment().copy(pumpStopped = null)) },
        Stop.EXERCISE.name to { decide(moment().copy(exercising = true)) },
        Stop.EXERCISE_UNKNOWN.name to { decide(moment().copy(exercising = null)) },
        Cause.VALUE_MISSING.name to { decide(moment().copy(onBoard = null)) },
        Cause.VALUE_MISSING.name to { decide(moment(inputs(correctionFactor = Double.NaN))) },
        Cause.CORRECTION_FACTOR.name to { decide(moment(inputs(correctionFactor = 0.0))) },
        Cause.NOT_WARMED_UP.name to { decide(moment(inputs(readings = 10))) },
        // A basal row from before the profile's first segment, with no rate of its own.
        Cause.FAILED.name to { decide(moment(inputs(segments = listOf(ProfileSegment(600, 0.8, 40.0, 9.0, 100.0)), basal = listOf(BasalDelivery(ago(400), 60.0, 0.5))))) },
    )

    @Test fun everyReasonForSilenceIsKeptAndWorksOutTheSameAgain() {
        for ((reason, decision) in silent) {
            val made = decision()
            assertEquals(reason, made.silence)
            val kept = keptAndRead(made)
            assertEquals(reason, kept.silence)
            assertEquals("$reason", made.moment, kept.moment)
            assertEquals("$reason", made.suggestion to made.carbsNeeded, kept.suggestion to kept.carbsNeeded)
            assertEquals("$reason", emptyList<String>(), DecisionRecord.replay(kept))
        }
        val missing = (Stop.entries.map { it.name } + Cause.entries.map { it.name }) - silent.mapNotNull { it.first }.toSet()
        assertEquals("reasons with no case here", emptyList<String>(), missing)
    }

    @Test fun anOfferIsKeptWithItsIds() {
        val s = Suggestions()
        val made = decide(moment().copy(quiet = true), s)
        assertEquals(made, keptAndRead(made))
        assertEquals(Decision.Offer(s.live!!.runId, s.live!!.id, dismissed = false, quiet = true), made.suggestion)
        assertNull(made.carbsNeeded)
    }

    @Test fun anOfferWithMissedBasalAndCarbsNeededWorkOutTheSameAgain() {
        val missed = keptAndRead(decide(moment(inputs(correctionFactor = 100.0, stop = BasalStop(ago(48), ago(3))))))
        val forecast = (missed.worked!!.said as Standing.Answered).forecast as ForecastAnswer.Amount
        assertTrue("$forecast", forecast.figures.missedBasal > 0)
        assertEquals(emptyList<String>(), DecisionRecord.replay(missed))
        val carbs = keptAndRead(decide(moment(inputs(mgdl = falling, boluses = listOf(Bolus(ago(30), 3.0))))))
        assertTrue((carbs.worked!!.said as Standing.Answered).carbs is CarbsAnswer.Needed)
        assertTrue(carbs.carbsNeeded != null)
        assertEquals(emptyList<String>(), DecisionRecord.replay(carbs))
    }

    /** #399. One saved before it, with nothing worked out, is in [silent]. */
    @Test fun aDecisionTellsWhichTargetWasUsed() {
        val made = decide(moment(inputs().copy(preBolus = PreBolusAim(80, ago(-15)))))
        val kept = keptAndRead(made)
        assertEquals(made, kept)
        val figures = ((kept.worked!!.said as Standing.Answered).forecast as ForecastAnswer.Amount).figures
        assertEquals(80.0, figures.target, 0.0)
        assertEquals("and how much would reach the usual one", figures.needed - (inputs().profile.segments.first().targetBg - 80) / figures.correctionFactor, figures.neededToUsualTarget!!, 1e-9)
        assertEquals(emptyList<String>(), DecisionRecord.replay(kept))
        val without = kept.copy(moment = kept.moment!!.copy(inputs = kept.moment!!.inputs!!.copy(preBolus = null)))
        assertNotEquals(emptyList<String>(), DecisionRecord.replay(without))
        assertEquals("the usual target", emptyList<String>(), DecisionRecord.replay(keptAndRead(decide(moment()))))
    }

    @Test fun aMutedCarbsNeededIsKeptAsQuiet() {
        val m = moment(inputs(mgdl = falling, boluses = listOf(Bolus(ago(30), 3.0))))
        val kept = keptAndRead(decide(m.copy(carbsQuiet = true)))
        assertTrue(kept.carbsNeeded!!.quiet)
        assertEquals(emptyList<String>(), DecisionRecord.replay(kept))
        assertNotEquals("and shows when it is not", emptyList<String>(), DecisionRecord.replay(kept.copy(carbsNeeded = kept.carbsNeeded!!.copy(quiet = false))))
    }

    /** Version 1 had the pump's Sleep, and a suggestion was quiet unless that was off. A line leaves out what is null. */
    @Test fun aLineOfVersion1ReadsAndWorksOutTheSame() {
        for ((sleep, quiet) in listOf("true" to true, "false" to false, null to true)) for (carbsAsked in listOf(false, true)) {
            val m = moment(if (carbsAsked) inputs(mgdl = falling, boluses = listOf(Bolus(ago(30), 3.0))) else inputs())
            val made = decide(m.copy(quiet = quiet))
            record.add(made)
            val file = File(folder, "2026-03-10.jsonl")
            val line = JsonParser.parseString(file.readLines().last()).asJsonObject
            line.addProperty("version", 1)
            line["moment"].asJsonObject.run { remove("quiet"); remove("carbsQuiet"); if (sleep != null) addProperty("sleep", sleep.toBoolean()) }
            line["worked"].asJsonObject["said"].asJsonObject["value"].asJsonObject.run { remove("quiet"); remove("carbsQuiet"); addProperty("sleep", sleep == "true") }
            file.writeText("$line\n")
            val kept = record.all().single()
            assertEquals(1, kept.version)
            assertEquals("the same one line at a time", kept, DecisionRecord.decision("$line"))
            assertEquals("Sleep $sleep", made.moment, kept.moment)
            assertEquals("Sleep $sleep", made.worked, kept.worked)
            assertEquals("Sleep $sleep", emptyList<String>(), DecisionRecord.replay(kept))
            if (!carbsAsked) assertEquals("Sleep $sleep", if (quiet) Decision.SLEEP else null, kept.silence)
        }
    }

    /** The app's count of boluses means nothing to the run that works it out again. */
    @Test fun anOfferAfterAnEarlierBolusWorksOutTheSameAgain() {
        val s = Suggestions()
        repeat(3) { s.bolusStarted() }
        val kept = keptAndRead(decide(moment().copy(bolusesStarted = 3), s))
        assertNull(kept.silence)
        assertEquals(emptyList<String>(), DecisionRecord.replay(kept))
    }

    @Test fun aBolusStartingMeanwhileKeepsWhatWasSetAside() {
        val kept = keptAndRead(decide(moment(), startsDuring()))
        assertTrue(kept.worked!!.startedDuring)
        assertTrue((kept.worked!!.said as Standing.Answered).forecast is ForecastAnswer.Amount)
        assertNull(kept.suggestion)
    }

    @Test fun aChangeInWhatWasSavedShows() {
        val d = decide(moment())
        val inputs = d.moment!!.inputs!!
        fun with(changed: SuggestionInputs) = d.copy(moment = d.moment!!.copy(inputs = changed))
        val said = d.worked!!.said as Standing.Answered
        val amount = said.forecast as ForecastAnswer.Amount
        fun answered(forecast: ForecastAnswer) = d.copy(worked = d.worked!!.copy(said = said.copy(forecast = forecast)))
        for ((what, changed) in mapOf(
            "a reading" to with(inputs.newest { it.copy(mgdl = it.mgdl + 1) }),
            "the profile" to with(inputs.copy(profile = PumpProfile(inputs.profile.segments.map { it.copy(isf = 41.0) }))),
            "On board" to d.copy(moment = d.moment!!.copy(onBoard = null)),
            "the amount" to answered(amount.copy(hundredths = amount.hundredths + 5)),
            "a figure" to answered(amount.copy(figures = amount.figures.copy(lowest = amount.figures.lowest + 0.00001))),
            "a figure that is no number" to answered(amount.copy(figures = amount.figures.copy(lowest = Double.NaN))),
            "the offer" to d.copy(suggestion = null),
            "the answer" to d.copy(worked = null),
        )) assertNotEquals(what, emptyList<String>(), DecisionRecord.replay(changed))
        assertEquals("the last digits", emptyList<String>(), DecisionRecord.replay(answered(amount.copy(figures = amount.figures.copy(lowest = amount.figures.lowest + 1e-9)))))
    }

    @Test fun aDecisionMadeInAnotherZoneWorksOutTheSameAgain() {
        val here = TimeZone.getDefault()
        // 15:00 in Phoenix is 23:00 in Berlin, under another segment.
        val profile = listOf(ProfileSegment(0, 0.8, 40.0, 9.0, 100.0), ProfileSegment(22 * 60, 0.8, 60.0, 9.0, 110.0))
        val made = try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
            decide(moment(inputs(segments = profile)))
        } finally {
            TimeZone.setDefault(here)
        }
        val kept = keptAndRead(made)
        assertEquals("Europe/Berlin", kept.zone)
        assertEquals(emptyList<String>(), DecisionRecord.replay(kept))
        assertNotEquals("the zone matters here", emptyList<String>(), DecisionRecord.replay(kept.copy(zone = here.id)))
        assertEquals(here, TimeZone.getDefault())
    }

    /** One added to these later has to be set here, too, so that this shows that it is kept. */
    @Test fun everyPartOfWhatWasKnownComesBack() {
        val bolus = Bolus(ago(20), 1.0 / 3, 77, later = true)
        val basal = BasalDelivery(ago(30), 5.1, 0.7, 0.8)
        val carbs = Carbs(ago(40), 45.5, CarbSource.WITH_BOLUS, 0.9)
        val glucose = Glucose(ago(0), 142.5, accepted = false)
        val limits = SuggestionLimits(3.5, 45)
        val inputs = SuggestionInputs(now, listOf(glucose), listOf(bolus), listOf(basal), listOf(carbs), PumpProfile(listOf(ProfileSegment(30, 0.1, 40.0, 9.5, Double.POSITIVE_INFINITY))), limits, true, BasalStop(ago(50), ago(10)), PreBolusAim(80, ago(-15)), toCome = 1.2)
        val full = Moment(now, true, true, true, true, true, LastBolus.Delivered(bolus), inputs, true, "made up", 4, 2.345, null, null, true)

        val bareInputs = SuggestionInputs(newest, emptyList(), emptyList(), emptyList(), emptyList(), PumpProfile(emptyList()), SuggestionLimits(0.0))
        for ((all, bare) in listOf(
            full to Moment(newest, false, false, false, false, false, LastBolus.None, null), inputs to bareInputs, limits to bareInputs.settings,
            glucose to Glucose(now, 0.0), bolus to Bolus(now, 0.0), basal to BasalDelivery(now, 0.0, 0.0), carbs to Carbs(now, 0.0),
        )) for (field in all.javaClass.declaredFields.filterNot { it.isSynthetic || java.lang.reflect.Modifier.isStatic(it.modifiers) }) {
            field.isAccessible = true
            assertNotEquals("set ${all.javaClass.simpleName}.${field.name} above", field.get(bare), field.get(all))
        }

        val kept = keptAndRead(Decision(now, newest, Decision.Trigger.READING_REJECTED, "abc1234", "UTC", full))
        assertEquals(full, kept.moment)
        assertEquals(Decision.Trigger.READING_REJECTED, kept.trigger)
        for (last in listOf(LastBolus.None, LastBolus.Unknown)) assertEquals(last, keptAndRead(Decision(now, newest, Decision.Trigger.NEW_READING, "", "UTC", full.copy(lastBolus = last))).moment!!.lastBolus)
    }

    // The files.

    /** A small one, told apart by its reading. */
    private fun small(at: String) = Decision(Instant.parse(at), newest, Decision.Trigger.NEW_READING, "abc1234", "UTC", error = "made up")
    private fun times() = record.all().map { it.at.toString() }
    private fun names() = folder.list()!!.sorted()

    @Test fun aLineCutOffByAStopLosesNoOther() {
        record.add(small("2026-03-10T10:00:00Z"))
        val file = File(folder, "2026-03-10.jsonl")
        file.appendText(file.readText().take(40))
        assertEquals(1, record.all(unreadable = 1).size)
        record.add(small("2026-03-10T10:05:00Z"))
        assertEquals(listOf("2026-03-10T10:00:00Z", "2026-03-10T10:05:00Z"), record.all(unreadable = 1).map { it.at.toString() })
        record.add(small("2026-03-11T10:00:00Z"))
        assertEquals("nor once compressed", 3, record.all(unreadable = 1).size)
    }

    @Test fun aDayThatIsOverIsCompressed() {
        record.add(small("2026-03-10T23:55:00Z"))
        record.add(small("2026-03-10T23:59:59.999Z"))
        assertEquals(listOf("2026-03-10.jsonl"), names())
        record.add(small("2026-03-11T00:00:00Z"))
        assertEquals(listOf("2026-03-10.jsonl.gz", "2026-03-11.jsonl"), names())
        assertEquals(listOf("2026-03-10T23:55:00Z", "2026-03-10T23:59:59.999Z", "2026-03-11T00:00:00Z"), times())
    }

    @Test fun aStopWhileADayIsCompressedLosesNothingAndReadsNothingTwice() {
        val all = listOf("2026-03-10T10:00:00Z", "2026-03-10T10:05:00Z", "2026-03-11T00:00:00Z")
        all.take(2).forEach { record.add(small(it)) }
        val plain = File(folder, "2026-03-10.jsonl")
        val packed = File(folder, "2026-03-10.jsonl.gz")
        // Stopped with the compressed one half written.
        File(folder, "2026-03-10.jsonl.gz.tmp").writeBytes(byteArrayOf(1, 2, 3))
        assertEquals(all.take(2), times())
        // Stopped with it in place, and the plain one there yet.
        GZIPOutputStream(packed.outputStream()).use { it.write(plain.readBytes()) }
        assertEquals(all.take(2), times())
        record.add(small(all[2]))
        assertEquals(listOf("2026-03-10.jsonl.gz", "2026-03-11.jsonl"), names())
        assertEquals(all, times())
    }

    @Test fun aClockSetBackOverMidnightLosesNothingAndReadsNothingTwice() {
        for (at in listOf("2026-03-10T23:55:00Z", "2026-03-11T00:00:00Z", "2026-03-10T23:58:00Z")) record.add(small(at))
        assertEquals(listOf("2026-03-10.jsonl", "2026-03-10.jsonl.gz", "2026-03-11.jsonl"), names())
        val all = listOf("2026-03-10T23:55:00Z", "2026-03-10T23:58:00Z", "2026-03-11T00:00:00Z")
        assertEquals(all, times())
        record.add(small("2026-03-11T00:05:00Z"))
        assertEquals(listOf("2026-03-10.jsonl.gz", "2026-03-11.jsonl"), names())
        assertEquals(all + "2026-03-11T00:05:00Z", times())
        assertEquals(2, GZIPInputStream(File(folder, "2026-03-10.jsonl.gz").inputStream()).bufferedReader().readLines().size)
    }

    /** The same reading can throw the same twice. */
    @Test fun twoThatThrewAlikeAreTwo() {
        for (at in listOf("2026-03-10T10:00:00Z", "2026-03-10T10:00:01Z", "2026-03-11T10:00:00Z")) record.add(small(at))
        assertEquals(3, times().size)
    }

    /** What cannot be read again is not thrown away, and holds up no other day. */
    @Test fun aCompressedDayThatIsDamagedKeepsItsPlainOne() {
        record.add(small("2026-03-10T10:00:00Z"))
        File(folder, "2026-03-10.jsonl.gz").writeBytes(byteArrayOf(1, 2, 3))
        for (at in listOf("2026-03-11T10:00:00Z", "2026-03-12T10:00:00Z")) assertTrue(runCatching { record.add(small(at)) }.isFailure)
        assertEquals(listOf("2026-03-10.jsonl", "2026-03-10.jsonl.gz", "2026-03-11.jsonl.gz", "2026-03-12.jsonl"), names())
        assertEquals("2026-03-10.jsonl.gz is damaged", runCatching { record.read {} }.exceptionOrNull()?.message)
    }
}
