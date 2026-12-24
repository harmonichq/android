package com.harmonichq.analysis.rows

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * A time on the pump's clock, to the microsecond, with no zone, as the history stores it. The time between two is the
 * clock's, so it is an hour out over a change to or from daylight saving, as it is for the Python engine.
 */
@JvmInline
value class WallTime(val micros: Long) : Comparable<WallTime> {
    /** The day it is on, in days since 1970. */
    val day: Long get() = Math.floorDiv(micros, DAY)

    val minuteOfDay: Int get() = (Math.floorMod(micros, DAY) / 60_000_000).toInt()

    operator fun minus(other: WallTime): Duration = (micros - other.micros).microseconds
    operator fun minus(time: Duration): WallTime = WallTime(micros - time.inWholeMicroseconds)
    operator fun plus(time: Duration): WallTime = WallTime(micros + time.inWholeMicroseconds)
    override fun compareTo(other: WallTime): Int = micros.compareTo(other.micros)

    /** As the history stores it, `2026-12-01 08:30:00`. */
    override fun toString(): String = Math.floorMod(micros, DAY).let { of ->
        val second = of / 1_000_000
        "${LocalDate.ofEpochDay(day)} ${two(second / 3600)}:${two(second / 60 % 60)}:${two(second % 60)}"
    }

    companion object {
        private const val DAY = 86_400_000_000L

        private fun two(n: Long) = n.toString().padStart(2, '0')

        /** [at] to the second, as the history stores a time. */
        fun of(at: LocalDateTime) = WallTime(at.toEpochSecond(ZoneOffset.UTC) * 1_000_000)

        /** Reads a stored time, and refuses text of any other form. */
        fun parse(text: String): WallTime {
            require(text.length == 19 && text[4] == '-' && text[7] == '-' && text[10] == ' ' && text[13] == ':' && text[16] == ':') {
                "not a stored time"
            }
            fun number(from: Int, to: Int): Int {
                var n = 0
                for (i in from until to) {
                    require(text[i] in '0'..'9') { "not a stored time" }
                    n = n * 10 + (text[i] - '0')
                }
                return n
            }
            return of(LocalDateTime.of(number(0, 4), number(5, 7), number(8, 10), number(11, 13), number(14, 16), number(17, 19)))
        }
    }
}
