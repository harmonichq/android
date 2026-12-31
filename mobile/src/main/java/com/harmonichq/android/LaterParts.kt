package com.harmonichq.android

import kotlin.math.max

/**
 * What each of the pump's records of an extended bolus's later part adds (#324). The pump tells how much of the whole bolus it has given, about
 * every five minutes and at the end, and then the later part's own total once more.
 */
internal class LaterParts {
    private val given = HashMap<Int, Double>()

    /** The units of the later part given since the record before, from one that has [total] of the whole bolus given, [atOnce] of it asked for at once. */
    fun progress(bolusId: Int, total: Double, atOnce: Double): Double = more(bolusId, total - atOnce)

    /** The same from the later part's end, which has all it gave. */
    fun end(bolusId: Int, delivered: Double): Double = more(bolusId, delivered)

    private fun more(bolusId: Int, now: Double): Double {
        val before = given[bolusId] ?: 0.0
        given[bolusId] = max(before, now)
        return (now - before).takeIf { it > ROUNDING } ?: 0.0
    }

    private companion object {
        /** The end's total is the pump's 32-bit float of the last record's thousandths. */
        const val ROUNDING = 0.0005
    }
}
