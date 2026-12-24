package com.harmonichq.analysis.python

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.withSign

/**
 * Python's arithmetic as the engine uses it, bit for bit, so that Kotlin's answers are Python's
 * (`docs/design/native-engine.md`, section 6). It is Python 3.14's, the version in the app: `sum` and `stdev`
 * give other last digits in versions before 3.12.
 *
 * Only what the engine calls on the way to an answer of the app's is here. The engine's data holds no
 * infinity and no NaN, so neither has a meaning here.
 */

/** `round(x, digits)`: to the nearest, by the value the bits really hold, and a true half to the even digit. */
fun round(x: Double, digits: Int): Double {
    if (x == 0.0) return x
    val rounded = BigDecimal(x).setScale(digits, RoundingMode.HALF_EVEN).nearest()
    return if (rounded == 0.0 && x < 0) -0.0 else rounded
}

/** `round(x)`: a whole number, a half to the even one. */
fun round(x: Double): Long = Math.rint(x).toLong()

/** `sum(xs)` of floats, which carries what each step loses and adds it at the end. */
fun sum(xs: Iterable<Double>): Double {
    var total = 0.0
    var lost = 0.0
    for (x in xs) {
        val next = total + x
        lost += if (abs(total) >= abs(x)) (total - next) + x else (x - next) + total
        total = next
    }
    return total + lost
}

/** `math.fsum(xs)`: the exact sum, rounded once. */
fun fsum(xs: Iterable<Double>): Double {
    // Numbers that do not overlap, the smallest first, whose exact sum is that of all so far.
    val parts = ArrayList<Double>()
    for (each in xs) {
        var x = each
        var kept = 0
        for (i in parts.indices) {
            var y = parts[i]
            if (abs(x) < abs(y)) x = y.also { y = x }
            val high = x + y
            val low = y - (high - x)
            if (low != 0.0) parts[kept++] = low
            x = high
        }
        while (parts.size > kept) parts.removeAt(parts.size - 1)
        if (x != 0.0) parts.add(x)
    }
    var n = parts.size
    if (n == 0) return 0.0
    var high = parts[--n]
    var low = 0.0
    while (n > 0) {
        val x = high
        val y = parts[--n]
        high = x + y
        low = y - (high - x)
        if (low != 0.0) break
    }
    // An exact half: the parts below say which way it goes.
    if (n > 0 && ((low < 0 && parts[n - 1] < 0) || (low > 0 && parts[n - 1] > 0))) {
        val twice = low * 2
        val away = high + twice
        if (twice == away - high) high = away
    }
    return high
}

/** `statistics.fmean(xs)`. */
fun fmean(xs: Collection<Double>): Double = fsum(xs) / some(xs).size

/** `statistics.mean(xs)`: the exact mean, rounded once. Its last digit can differ from [fmean]'s. */
fun mean(xs: Collection<Double>): Double {
    val total = some(xs).fold(Fraction.ZERO) { sum, x -> sum + Fraction.of(x) }
    return (total / xs.size).toDouble()
}

/** `statistics.stdev(xs)`: of a sample, exact until the one rounding of its root. */
fun stdev(xs: Collection<Double>): Double {
    require(xs.size >= 2) { "two or more are needed" }
    val all = xs.map(Fraction::of)
    val total = all.fold(Fraction.ZERO) { sum, x -> sum + x }
    val squares = all.fold(Fraction.ZERO) { sum, x -> sum + x * x }
    // The sum of squares about the mean, times n.
    val about = squares * Fraction.of(xs.size.toDouble()) - total * total
    return (about / xs.size / (xs.size - 1)).sqrt()
}

/** `statistics.median(xs)`. */
fun median(xs: Collection<Double>): Double {
    val sorted = some(xs).sorted()
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
}

/** `statistics.quantiles(xs, n=n, method="inclusive")`: the [n] - 1 cuts. */
fun quantiles(xs: Collection<Double>, n: Int): List<Double> {
    val sorted = some(xs).sorted()
    if (sorted.size == 1) return List(n - 1) { sorted[0] }
    return (1 until n).map { i ->
        val at = i * (sorted.size - 1)
        val past = at % n
        (sorted[at / n] * (n - past) + sorted[at / n + 1] * past) / n
    }
}

/** `f"{x:.{digits}f}"`. */
fun fixed(x: Double, digits: Int): String {
    val text = BigDecimal(x).setScale(digits, RoundingMode.HALF_EVEN).abs().toPlainString()
    return if (x < 0 || 1 / x < 0) "-$text" else text
}

/** `repr(x)`: the shortest digits that read back as [x], and of those the nearest to it. */
fun repr(x: Double): String {
    if (x == 0.0) return if (1 / x < 0) "-0.0" else "0.0"
    val exact = BigDecimal(abs(x))
    val shortest = (1..17).firstNotNullOf { digits ->
        // The nearest first. Just above a power of two only the one further off may read back.
        listOf(RoundingMode.HALF_EVEN, RoundingMode.UP, RoundingMode.DOWN)
            .map { exact.round(MathContext(digits, it)) }.firstOrNull { it.nearest() == abs(x) }
    }.stripTrailingZeros()
    val digits = shortest.unscaledValue().toString()
    val point = digits.length - shortest.scale() // how many digits stand before the point
    val text = when {
        point > 16 || point < -3 -> {
            val power = point - 1
            digits[0] + (if (digits.length > 1) "." + digits.drop(1) else "") +
                (if (power < 0) "e-" else "e+") + abs(power).toString().padStart(2, '0')
        }
        point <= 0 -> "0." + "0".repeat(-point) + digits
        point >= digits.length -> digits + "0".repeat(point - digits.length) + ".0"
        else -> digits.take(point) + "." + digits.drop(point)
    }
    return if (x < 0) "-$text" else text
}

/** The nearest float, read from the text as Python reads one: `BigDecimal.toDouble` is not the same code on every phone. */
private fun BigDecimal.nearest(): Double = toString().toDouble()

private fun some(xs: Collection<Double>): Collection<Double> = xs.also { require(it.isNotEmpty()) { "one or more are needed" } }

/** An exact fraction, its denominator above zero. It is not reduced, which nothing here needs. */
private class Fraction(private val over: BigInteger, private val under: BigInteger) {
    operator fun plus(o: Fraction) = Fraction(over * o.under + o.over * under, under * o.under).lean()
    operator fun minus(o: Fraction) = this + Fraction(-o.over, o.under)
    operator fun times(o: Fraction) = Fraction(over * o.over, under * o.under)
    operator fun div(by: Int) = Fraction(over, under * by.toBigInteger())

    /** The powers of two both have are all that adding floats piles up. */
    private fun lean(): Fraction {
        val shared = if (over.signum() == 0) under.lowestSetBit else minOf(over.lowestSetBit, under.lowestSetBit)
        return Fraction(over shr shared, under shr shared)
    }

    /** The nearest float, a half to the even one. */
    fun toDouble(): Double {
        if (over.signum() == 0) return 0.0
        // Scaled so that the whole part has 55 or 56 bits, more than a float's 53. Any rest makes the last bit odd, so the one rounding is right.
        val shift = 55 - over.abs().bitLength() + under.bitLength()
        val (whole, rest) = scaled(shift)
        return nearest(whole, rest, shift).withSign(over.signum())
    }

    /** The float nearest to its square root. */
    fun sqrt(): Double {
        if (over.signum() == 0) return 0.0
        var shift = 110 - over.bitLength() + under.bitLength()
        if (shift % 2 != 0) shift++
        val (square, rest) = scaled(shift)
        val root = root(square)
        return nearest(root, rest || root * root != square, shift / 2)
    }

    /** The size of this times two to the power [shift], as a whole number, and whether anything was left over. */
    private fun scaled(shift: Int): Pair<BigInteger, Boolean> {
        val (whole, rest) = (over.abs() shl maxOf(shift, 0)).divideAndRemainder(under shl maxOf(-shift, 0))
        return whole to (rest.signum() != 0)
    }

    private fun nearest(whole: BigInteger, rest: Boolean, shift: Int): Double =
        Math.scalb((if (rest) whole.setBit(0) else whole).toLong().toDouble(), -shift)

    companion object {
        val ZERO = Fraction(BigInteger.ZERO, BigInteger.ONE)

        fun of(x: Double): Fraction {
            val exact = BigDecimal(x)
            return if (exact.scale() <= 0) Fraction(exact.toBigIntegerExact(), BigInteger.ONE)
            // A float is a whole number over a power of two, and has as many places as that power.
            else Fraction(exact.multiply(BigDecimal(BigInteger.ONE shl exact.scale())).toBigIntegerExact(), BigInteger.ONE shl exact.scale())
        }

        /** The whole part of the square root (`BigInteger.sqrt` is not on every phone the app runs on). */
        private fun root(square: BigInteger): BigInteger {
            var root = BigDecimal(sqrt(square.toDouble())).toBigInteger()
            while (true) {
                val next = (root + square / root) shr 1
                if ((next - root).abs() <= BigInteger.ONE) break
                root = next
            }
            while (root * root > square) root -= BigInteger.ONE
            while ((root + BigInteger.ONE).pow(2) <= square) root += BigInteger.ONE
            return root
        }
    }
}
