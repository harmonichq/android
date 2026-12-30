package com.harmonichq.meals

import com.google.gson.Gson
import java.io.File
import java.util.UUID
import kotlin.math.roundToLong

/**
 * What he counts when he treats a low (#427): one of it has [carbs] g and [calories], as SparkyFitness or he has them. A food he
 * looks up for one entry is one too, counted in its servings. [known] is the food there; none while SparkyFitness has yet to make
 * it, which it does once for an [id]. The food is kept there by [size] [unit], which is [pieces] of these.
 */
data class Candy(
    val name: String,
    val carbs: Double,
    val calories: Double,
    val protein: Double = 0.0,
    val fat: Double = 0.0,
    val known: KnownFood? = null,
    val size: Double = 1.0,
    val unit: String = "piece",
    val pieces: Double = 1.0,
    val id: String = UUID.randomUUID().toString(),
) {
    /** The carbs of one in thousandths of a gram: what the phone and the watch both count with, so that they never differ. */
    val thousandths get() = (carbs * 1000).roundToLong().toInt()

    /** The carbs of [count] of them as Harmonic logs them, to the nearest gram. */
    fun grams(count: Double) = (((count * 100).roundToLong() * thousandths + 50_000) / 100_000).toInt()

    companion object {
        const val CALORIES_PER_GRAM = 4.0

        /** A plain number of grams: his food "Carbs", counted by the gram. Its id never changes, so there is one. */
        val PLAIN = Candy("Carbs", 1.0, CALORIES_PER_GRAM, size = 100.0, unit = Ingredient.GRAMS, pieces = 100.0, id = UUID.nameUUIDFromBytes("harmonic carbs".toByteArray()).toString())
    }
}

/** A food of his as a search finds it, by its serving of [size] [unit]. [carbs] and [calories] are null when they are not listed. */
data class Found(val name: String, val size: Double, val unit: String, val carbs: Double?, val calories: Double?, val protein: Double, val fat: Double, val known: KnownFood) {
    val serving get() = Ingredient.portion(size, unit)

    /** How many pieces a serving is, when SparkyFitness counts it in pieces. */
    val pieces get() = size.takeIf { unit.trim().lowercase() in PIECES }

    /** One of [pieces] in a serving that has [carbs]. With no calories listed they are the carbs' own. */
    fun candy(name: String, pieces: Double, carbs: Double) = Candy(
        name, carbs / pieces, (calories ?: (carbs * Candy.CALORIES_PER_GRAM)) / pieces, protein / pieces, fat / pieces, known, size, unit, pieces,
    )

    private companion object {
        val PIECES = setOf("piece", "pieces", "pc", "pcs", "each", "candy", "candies", "tablet", "tablets")
    }
}

/** His candies, the default first, in [file]. */
class Candies(private val file: File) {
    fun all(): List<Candy> = if (file.exists()) Gson().fromJson(file.readText(), Array<Candy>::class.java).toList() else emptyList()

    /** Adds [candy], or puts it in the place of the one with its id. */
    fun keep(candy: Candy) = change { all -> if (all.any { it.id == candy.id }) all.map { if (it.id == candy.id) candy else it } else all + candy }

    fun remove(id: String) = change { all -> all.filter { it.id != id } }

    fun makeDefault(id: String) = change { all -> all.sortedBy { it.id != id } }

    @Synchronized
    private fun change(to: (List<Candy>) -> List<Candy>): List<Candy> = to(all()).also { file.replace(Gson().toJson(it)) }
}

/** All of [text] or what was there, whenever the phone stops. */
internal fun File.replace(text: String) {
    val next = File(parentFile, "$name.next")
    next.outputStream().use { it.write(text.toByteArray()); it.fd.sync() }
    check(next.renameTo(this)) { "$name was not kept" }
}
