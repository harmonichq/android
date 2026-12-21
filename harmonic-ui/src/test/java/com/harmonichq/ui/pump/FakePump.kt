package com.harmonichq.ui.pump

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** A pump for tests: it reports what it is told and records what the screens ask of it. */
class FakePump(status: PumpStatus = Made.connected, pairing: Pairing = Pairing.Ready) : PumpLink {
    override var status by mutableStateOf(status)
    override var pairing by mutableStateOf(pairing)
    val codes = mutableListOf<Pair<String, Boolean>>()
    var refreshes = 0
    var profileReads = 0
    var triedAgain = 0
    var left = 0

    override fun refresh(profile: Boolean) { refreshes++; if (profile) profileReads++ }
    override fun pair(code: String, long: Boolean) { codes += code to long; pairing = Pairing.Connecting }
    override fun tryAgain() { triedAgain++ }
    override fun leave() { left++ }
}

/**
 * Made-up pump states, as the design pictures draw them. Ages are measured from the real clock,
 * so "2 days ago" reads the same whenever the test runs; clock times are fixed at today's 2:10 PM.
 */
object Made {
    private fun today(h: Int, m: Int): Instant = LocalDate.now().atTime(LocalTime.of(h, m)).atZone(ZoneId.systemDefault()).toInstant()
    private val tenPastTwo = today(14, 10)

    private val weekday = PumpProfile(
        "Weekday",
        listOf(
            ProfileSegment(startMinutes = 0, basalMilliunits = 800, carbRatioThousandths = 10_000, correction = 34),
            ProfileSegment(startMinutes = 4 * 60, basalMilliunits = 1_800, carbRatioThousandths = 8_000, correction = 30),
            ProfileSegment(startMinutes = 7 * 60 + 30, basalMilliunits = 950, carbRatioThousandths = 10_000, correction = 34),
        ),
    )

    val connected
        get() = PumpStatus(
            connected = true,
            asOf = Instant.now(),
            insulinLeft = 142,
            battery = 78,
            controlIQ = true,
            cartridgeFilled = LocalDateTime.now().minus(Duration.ofDays(2).plusHours(3)),
            sensorEnds = Instant.now().plus(Duration.ofDays(6).plusHours(5)),
            profile = weekday,
        )

    val lowInsulin get() = connected.copy(insulinLeft = 18, insulinLow = true, alerts = listOf(PumpAlert("Low insulin", tenPastTwo)))

    val notConnected get() = connected.copy(connected = false, asOf = tenPastTwo)

    /**
     * The same three states with their ages measured from [nowMs], Now's made-up clock, not the real
     * one, so a picture drawn at Now's 2:30 reads Session "6 days left" and Site and cartridge "2 days
     * ago" whatever day it runs. Clock times stay today's 2:10 PM, as above.
     */
    fun at(nowMs: Long): Moment = Moment(nowMs)

    class Moment(nowMs: Long) {
        private val now = Instant.ofEpochMilli(nowMs)

        val connected = Made.connected.copy(
            asOf = now,
            cartridgeFilled = LocalDateTime.ofInstant(now, ZoneId.systemDefault()).minus(Duration.ofDays(2).plusHours(3)),
            sensorEnds = now.plus(Duration.ofDays(6).plusHours(5)),
        )

        val lowInsulin = connected.copy(insulinLeft = 18, insulinLow = true, alerts = listOf(PumpAlert("Low insulin", tenPastTwo)))

        val notConnected = connected.copy(connected = false, asOf = tenPastTwo)
    }
}
