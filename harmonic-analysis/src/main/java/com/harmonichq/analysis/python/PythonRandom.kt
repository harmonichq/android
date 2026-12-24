package com.harmonichq.analysis.python

import kotlin.math.floor

/**
 * Python's `random.Random(seed)`, a Mersenne Twister, with the two draws the engine makes for its ranges. The same [seed]
 * gives the same draws as Python's.
 */
class PythonRandom(seed: Int) {
    private val state = IntArray(N)
    private var next = N

    init {
        require(seed >= 0) { "Python takes a seed's size alone, and the engine's are not below zero" }
        state[0] = 19650218
        for (i in 1 until N) state[i] = 1812433253 * mixed(i) + i
        // The seed is a key of one word.
        var i = 1
        repeat(N) {
            state[i] = (state[i] xor (mixed(i) * 1664525)) + seed
            if (++i == N) { state[0] = state[N - 1]; i = 1 }
        }
        repeat(N - 1) {
            state[i] = (state[i] xor (mixed(i) * 1566083941)) - i
            if (++i == N) { state[0] = state[N - 1]; i = 1 }
        }
        state[0] = 1 shl 31
    }

    private fun mixed(i: Int) = state[i - 1] xor (state[i - 1] ushr 30)

    /** `randrange(n)`: a whole number from 0 up to and without [n]. */
    fun randrange(n: Int): Int {
        require(n > 0) { "nothing to draw from" }
        val spare = Integer.numberOfLeadingZeros(n)
        while (true) {
            val drawn = word() ushr spare
            if (drawn in 0 until n) return drawn
        }
    }

    /** `choices(from, k=k)`: [k] drawn, each from all of them. */
    fun <T> choices(from: List<T>, k: Int): List<T> {
        require(from.isNotEmpty()) { "nothing to draw from" }
        return List(k) { from[floor(random() * from.size).toInt()] }
    }

    /** `random()`: from 0 up to and without 1. */
    private fun random(): Double {
        val high = word() ushr 5
        val low = word() ushr 6
        return (high * 67108864.0 + low) * (1.0 / 9007199254740992.0)
    }

    private fun word(): Int {
        if (next == N) twist()
        var y = state[next++]
        y = y xor (y ushr 11)
        y = y xor ((y shl 7) and 0x9d2c5680.toInt())
        y = y xor ((y shl 15) and 0xefc60000.toInt())
        return y xor (y ushr 18)
    }

    private fun twist() {
        for (i in 0 until N) {
            val y = (state[i] and (1 shl 31)) or (state[(i + 1) % N] and 0x7fffffff)
            state[i] = state[(i + M) % N] xor (y ushr 1) xor (if (y and 1 != 0) 0x9908b0df.toInt() else 0)
        }
        next = 0
    }

    private companion object {
        const val N = 624
        const val M = 397
    }
}
