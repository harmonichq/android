package com.harmonichq.clock

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The pump's clock against the phone's. The pump dates everything by its own wall clock in
 * [zone], and that clock drifts: on 17 December 2026 Connor's ran 2.5 minutes slow, and dated a
 * 17:19 bolus 17:17 (issue #86). Every pump time the app stores or shows is moved onto the phone's
 * clock here, so the pump's times agree with Dexcom's and the phone's own.
 *
 * The phone measures the pump's clock ([measured]) and keeps each drift it found from the pump
 * time it was found at. A time is moved by the drift found last before it, so a time moves the
 * same way however often it is read: the store writes the last day again at every sync, and a
 * reading moved differently the second time would be stored twice. A new drift is kept only when
 * it differs from the last by [TOLERANCE] or more. Times before the first measurement are taken as
 * the pump gave them, as the store already holds them.
 *
 * Those drifts are against the wall clock in [zone], so they hold only while the phone stays in it.
 * The clock therefore also keeps the pump's own offset from UTC, measured at the same moments, which
 * no change of the phone's zone or of daylight saving moves ([inSequence], issue #181). The store is
 * still written through the drifts, as before; what doses is dated by the offset. A time from before
 * the offset was first measured is read through the drifts, in the zone the phone was in then. A phone
 * that had no drifts yet has no moment for it.
 *
 * Pump times are seconds since 2008 on the pump's wall clock, as pumpX2 gives them.
 */
class PumpClock private constructor(
    val zone: ZoneId,
    private val drifts: List<Drift>,
    /** When the phone last measured the pump's clock, or null when it never has. */
    val measuredAt: Instant?,
    /** The pump's clock against UTC, for each stretch the phone kept measuring it the same. */
    private val stretches: List<Stretch>,
    private val phoneOffsets: List<PhoneOffset>,
    /** The phone's zone when [stretches] began, or null when it never was or there were no [drifts] before it. */
    private val firstZone: ZoneId?,
) {
    /** The pump's clock ran [behind] the phone's (negative when ahead) from the pump time [from] on. */
    private data class Drift(val from: Long, val behind: Duration)

    /** The pump's clock ran [behind] UTC at every measurement [from] one [until] another, none more than [MEASURED_WITHIN] after the last. */
    private data class Stretch(val from: Instant, val until: Instant, val behind: Duration)

    /** The phone's offset from UTC was [offset] at its measurements [from] one [until] another. */
    private data class PhoneOffset(val from: Instant, val until: Instant, val offset: ZoneOffset)

    /**
     * The phone's instant for a pump time. In the hour that repeats when clocks go back this is the
     * first one, and in the hour that is skipped when they go forward it counts on from the hour
     * before, both as Python's zone-tagged times do on the website.
     */
    fun instant(pumpTimeSec: Long): Instant = asGiven(pumpTimeSec) + behindAt(pumpTimeSec)

    /** Whether a measured drift moves [pumpTimeSec]: false for a time before the first measurement, which is taken as given. */
    fun covers(pumpTimeSec: Long): Boolean = drifts.any { it.from <= pumpTimeSec }

    /** A pump time moved onto the phone's clock, still in seconds since 2008 on the wall clock: what the pump would have said had it kept the phone's time. */
    fun onPhoneClock(pumpTimeSec: Long): Long =
        LocalDateTime.ofInstant(instant(pumpTimeSec), zone).toEpochSecond(ZoneOffset.UTC) - EPOCH_2008

    /** The first moment a pump time can be from, and the last. They differ when the clock was changed and the phone cannot tell which side it is from. */
    data class Dated(val at: Instant, val latest: Instant)

    /**
     * The instants, up to [now], of pump times given in the order the pump recorded them. An offset
     * from UTC counts only for the time the pump can have had it: from the last measurement of the one
     * before it to the first of the one after. Of what is left, only instants in the pump's order do.
     * A time none explains is from while the clock was set more than once between two measurements; so is
     * every later one until a time from after the phone was back, or half an hour on if it was there. A gap in the records while it was away
     * can hide that, so what came before the gap can be as much newer. A time from before the offset was
     * first measured is taken as [instant] took it then, in the zone the phone was in; it is null on a
     * phone that had measured no drift either. The zone the phone is in now plays no part.
     */
    fun inSequence(pumpTimes: List<Long>, now: Instant): List<Dated?> {
        val start = stretches.firstOrNull()?.from ?: return pumpTimes.map { null }
        val can = pumpTimes.map { possible(it, start, now) }
        val dated = arrayOfNulls<Dated>(pumpTimes.size)
        var reached: Instant? = null
        var back: Instant? = null // From when a time can be believed again, while times are unexplained.
        for ((k, t) in pumpTimes.withIndex()) {
            val after = reached
            val since = back
            if (can[k].isEmpty() && after == null && firstZone == null && utc(t) + stretches[0].behind < start) continue
            val first = can[k].filter { (after == null || it >= after - WOBBLE) && (since == null || it >= since) }.minOrNull()
            if (first != null) {
                back = null
                reached = maxOf(after ?: first, first)
                dated[k] = Dated(first, first)
            } else {
                back = since ?: after?.let { a ->
                    // With the phone there from then on, the clock was set and set back between two measurements.
                    val settled = a + MEASURED_WITHIN.multipliedBy(2)
                    if (stretches.any { it.from <= a + WOBBLE && settled <= it.until }) settled else stretches.firstOrNull { it.from > a + WOBBLE }?.from
                } ?: Instant.MAX
                dated[k] = Dated(after ?: Instant.EPOCH, Instant.MAX) // It is from before the next one dated.
            }
        }
        // Then the last moment of each, from the newest back.
        var before: Instant? = null
        var next: Int? = null
        var unseen = Duration.ZERO
        var left: Instant? = null // When the phone went away, if a gap in the records then can hide that the clock was set and set back,
        var hidden = Duration.ZERO // and by how much.
        for (k in pumpTimes.indices.reversed()) {
            val (at, until) = dated[k] ?: continue
            if (until != at) {
                dated[k] = Dated(at, minOf(until, before ?: until))
                continue
            }
            // A clock set back makes the pump's times run back. With no sign of that, they can be another pump's, from before it was measured.
            fun behind(i: Int) = Duration.between(utc(pumpTimes[i]), dated[i]!!.at)
            val step = (next?.let(::behind) ?: stretches.last().behind) - behind(k)
            if (step > WOBBLE) unseen = if (next == null || pumpTimes[next] >= pumpTimes[k]) unseen + step else Duration.ZERO
            val last = can[k].filter { it <= (before ?: it) + WOBBLE }.maxOrNull() ?: can[k].max()
            before = minOf(before ?: last, last)
            val following = next?.let { dated[it]!!.at } ?: now
            val gap = Duration.between(at, following)
            if (gap > MEASURED_WITHIN) {
                stretches.zipWithNext().firstOrNull { (a, b) -> Duration.between(a.until, b.from) > MEASURED_WITHIN && a.until < following && b.from > at }?.let { (a, _) ->
                    left = a.until
                    hidden += gap
                }
            }
            val newer = if (left?.let { at + hidden >= it - WOBBLE } == true) hidden else Duration.ZERO
            next = k
            dated[k] = Dated(at, maxOf(at + unseen, at + newer, last))
        }
        return dated.asList()
    }

    /** The instants a pump time can be, by each offset the pump had, up to [now] where one is; [start] is when the first was measured. */
    private fun possible(pumpTimeSec: Long, start: Instant, now: Instant): List<Instant> {
        val then = firstZone?.let { asGiven(pumpTimeSec, it) + behindAt(pumpTimeSec) }?.takeIf { it <= start + WOBBLE }
        val all = listOfNotNull(then) + stretches.mapIndexedNotNull { i, s ->
            (utc(pumpTimeSec) + s.behind).takeIf { it >= (stretches.getOrNull(i - 1)?.until ?: start) - WOBBLE && it <= (stretches.getOrNull(i + 1)?.from ?: it) + WOBBLE }
        }
        return all.filter { it <= now + WOBBLE }.ifEmpty { all }
    }

    /**
     * The instants of pump times given in the order the pump recorded them, whatever the phone's zone or
     * daylight saving did since: for what is shown, and for glucose (#181). Each is the one [instant] gives wherever
     * the pump's offset allows it, and one that cannot be dated is too: this never refuses, so nothing
     * that counts insulin may read it.
     */
    fun moments(pumpTimes: List<Long>, now: Instant): List<Instant> {
        val start = stretches.firstOrNull()?.from ?: return pumpTimes.map(::instant)
        return pumpTimes.zip(inSequence(pumpTimes, now)) { t, dated ->
            val given = instant(t)
            fun Instant.near(other: Instant) = Duration.between(this, other).abs() <= WOBBLE
            val possible = possible(t, start, now)
            when {
                dated == null -> beforeOffsets(t, start, now) ?: given
                possible.none { it.near(dated.at) } -> given
                possible.any { it.near(given) } && given >= dated.at - WOBBLE && given <= dated.latest + WOBBLE -> given
                else -> dated.at
            }
        }
    }

    /**
     * Every instant, up to [now], a pump time can be from: more than one when the pump's clock was set
     * near then. It always holds the one [moments] gives.
     */
    fun canBe(pumpTimeSec: Long, now: Instant): Set<Instant> =
        stretches.firstOrNull()?.let { possible(pumpTimeSec, it.from, now) }.orEmpty().toSet() + moments(listOf(pumpTimeSec), now)

    /** A pump time from before [start], in the offset the phone had then; null when the phone has not changed zone since. */
    private fun beforeOffsets(pumpTimeSec: Long, start: Instant, now: Instant): Instant? {
        if (phoneOffsets.none { zone.rules.getOffset(it.from) != it.offset }) return null
        val wall = LocalDateTime.ofInstant(utc(pumpTimeSec) + behindAt(pumpTimeSec), ZoneOffset.UTC)
        val given = instant(pumpTimeSec)
        return phoneRead(wall, now).filter { it <= start + WOBBLE }.minByOrNull { Duration.between(it, given).abs() }
    }

    /** Whether the pump's offset was first measured by [from], so a pump time [inSequence] cannot date is from before it. */
    fun keptSince(from: Instant): Boolean = stretches.firstOrNull()?.let { it.from <= from } == true

    /** Whether the phone's own offset was kept by [from], so [phoneRead] knows which it had then. */
    fun phoneKeptSince(from: Instant): Boolean = phoneOffsets.firstOrNull()?.let { it.from <= from } == true

    /**
     * When, up to [now], the phone's wall clock can have read [wall]: once, unless its offset changed
     * near then, or never. An offset counts from the last measurement with the one before it to the
     * first with the one after.
     */
    fun phoneRead(wall: LocalDateTime, now: Instant): Set<Instant> {
        val current = PhoneOffset(measuredAt ?: Instant.MIN, now, zone.rules.getOffset(now))
        val kept = if (phoneOffsets.lastOrNull()?.offset == current.offset) phoneOffsets else phoneOffsets + current
        val before = (firstZone?.rules?.getValidOffsets(wall) ?: listOf(kept.first().offset)).map { wall.toInstant(it) }.filter { it < kept.first().from }
        return (before + kept.mapIndexedNotNull { i, own ->
            wall.toInstant(own.offset).takeIf { it >= (kept.getOrNull(i - 1)?.until ?: own.from) && it < (kept.getOrNull(i + 1)?.from ?: Instant.MAX) }
        }).filter { it <= now }.toSet()
    }

    /**
     * The phone's offset from UTC from each moment it changed, as far back as it was kept, and last the
     * one at [now]. A change of daylight saving counts from its own moment; any other from when the
     * phone was first seen with the new offset.
     */
    fun phoneZones(now: Instant): List<Pair<Instant, ZoneOffset>> {
        val seen = phoneOffsets.filter { it.from < now }.map { it.from to it.offset } + (now to zone.rules.getOffset(now))
        return seen.mapIndexed { i, (from, offset) ->
            val before = seen.getOrNull(i - 1)
            val saving = zone.rules.previousTransition(from)?.takeIf { it.instant > (before?.first ?: from) && it.offsetBefore == before?.second && it.offsetAfter == offset }
            (saving?.instant ?: from) to offset
        }
    }

    /** How far the pump's wall clock is ahead of the phone's at [now], or null when it was never measured. */
    fun aheadOfPhone(now: Instant): Duration? =
        stretches.lastOrNull()?.let { it.behind.negated() - Duration.ofSeconds(zone.rules.getOffset(now).totalSeconds.toLong()) }

    /** The clock after the pump said its time was [pumpTimeSec] when the phone's clock read [phoneNow]. */
    fun measured(pumpTimeSec: Long, phoneNow: Instant): PumpClock {
        val offset = zone.rules.getOffset(phoneNow)
        val found = Stretch(phoneNow, phoneNow, Duration.between(utc(pumpTimeSec), phoneNow))
        // The phone's own clock can be set back: what it dated later than now is not known.
        val known = stretches.filter { it.from < phoneNow }.map { it.copy(until = minOf(it.until, phoneNow)) }
        val last = known.lastOrNull()
        val same = last != null && Duration.between(last.until, phoneNow) <= MEASURED_WITHIN && (found.behind - last.behind).abs() < TOLERANCE
        val all = if (same) known.dropLast(1) + last.copy(until = phoneNow) else known + found
        val old = all.indexOfLast { it.from <= phoneNow - KEPT }.coerceAtLeast(0)
        val phone = phoneOffsets.lastOrNull()
        return PumpClock(
            zone,
            drifts.with(Drift(pumpTimeSec, Duration.between(asGiven(pumpTimeSec), phoneNow))),
            phoneNow,
            all.drop(old),
            if (phone != null && phone.offset == offset) phoneOffsets.dropLast(1) + phone.copy(until = phoneNow) else phoneOffsets + PhoneOffset(phoneNow, phoneNow, offset),
            if (old > 0) null else firstZone ?: zone.takeIf { drifts.isNotEmpty() && stretches.isEmpty() },
        )
    }

    /** These drifts and [found], which is kept only when it differs from the last one before it. */
    private fun List<Drift>.with(found: Drift): List<Drift> {
        val kept = filter { it.from < found.from }
        val last = kept.lastOrNull()?.behind
        val changed = last == null || (found.behind - last).abs() >= TOLERANCE || kept.size < size
        return if (changed) kept + found else this
    }

    /** The clock as text, for [decode]: the drifts as they were always kept, then the offsets (#181). */
    fun encode(): String = listOf(
        (listOf(measuredAt?.toEpochMilli()?.toString().orEmpty()) + drifts.map { "${it.from}:${it.behind.seconds}" }).joinToString(";"),
        stretches.joinToString(";") { "${it.from.epochSecond}:${it.until.epochSecond}:${it.behind.seconds}" },
        phoneOffsets.joinToString(";") { "${it.from.epochSecond}:${it.until.epochSecond}:${it.offset.totalSeconds}" },
        firstZone?.id.orEmpty(),
    ).joinToString("|")

    private fun asGiven(pumpTimeSec: Long, zone: ZoneId = this.zone): Instant =
        LocalDateTime.ofEpochSecond(pumpTimeSec + EPOCH_2008, 0, ZoneOffset.UTC).atZone(zone).toInstant()

    /** A pump time read as if the pump's wall clock were UTC. */
    private fun utc(pumpTimeSec: Long): Instant = Instant.ofEpochSecond(pumpTimeSec + EPOCH_2008)

    private fun behindAt(pumpTimeSec: Long): Duration =
        drifts.lastOrNull { it.from <= pumpTimeSec }?.behind ?: Duration.ZERO

    companion object {
        /** A drift this close to the last one is the same drift, wobbled by Bluetooth's delay and the pump's whole seconds. */
        val TOLERANCE: Duration = Duration.ofSeconds(10)

        /** The most two measurements of a clock nobody set differ. */
        private val WOBBLE: Duration = Duration.ofSeconds(60)

        /** The phone measures the clock at each reading. Longer than this between two, and it was away: the clock can have been set and set back. */
        private val MEASURED_WITHIN: Duration = Duration.ofMinutes(15)

        /** Longer than any reader looks back. */
        private val KEPT: Duration = Duration.ofDays(8)

        private const val EPOCH_2008 = 1199145600L

        /** A clock never measured: every pump time as the pump gave it. */
        fun unmeasured(zone: ZoneId) = PumpClock(zone, emptyList(), null, emptyList(), emptyList(), null)

        /**
         * The clock [encode] wrote, or an unmeasured one when [text] is missing or unreadable. Text
         * from before the offsets were kept (#181) gives its drifts, and no offset yet.
         */
        fun decode(zone: ZoneId, text: String?): PumpClock {
            val sections = text?.split("|") ?: return unmeasured(zone)
            return try {
                val parts = sections[0].split(";")
                PumpClock(
                    zone,
                    numbers(parts.drop(1)).map { (from, behind) -> Drift(from, Duration.ofSeconds(behind)) }.sortedBy { it.from },
                    parts[0].takeIf { it.isNotEmpty() }?.let { Instant.ofEpochMilli(it.toLong()) },
                    numbers(section(sections, 1)).map { (from, until, behind) -> Stretch(Instant.ofEpochSecond(from), Instant.ofEpochSecond(until), Duration.ofSeconds(behind)) },
                    numbers(section(sections, 2)).map { (from, until, offset) -> PhoneOffset(Instant.ofEpochSecond(from), Instant.ofEpochSecond(until), ZoneOffset.ofTotalSeconds(offset.toInt())) },
                    sections.getOrNull(3)?.takeIf { it.isNotEmpty() }?.let(ZoneId::of),
                )
            } catch (e: RuntimeException) {
                unmeasured(zone)
            }
        }

        private fun section(sections: List<String>, i: Int) = sections.getOrNull(i)?.takeIf { it.isNotEmpty() }?.split(";").orEmpty()

        private fun numbers(parts: List<String>) = parts.map { part -> part.split(":").map { it.toLong() } }
    }
}
