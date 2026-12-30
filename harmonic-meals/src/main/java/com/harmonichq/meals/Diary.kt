package com.harmonichq.meals

import com.google.gson.Gson
import java.io.File
import java.time.LocalDateTime
import java.util.UUID

/** [count] of [candy], as he counted it. */
data class Had(val candy: Candy, val count: Double) {
    val grams get() = candy.grams(count)

    /** As Logged says it: "12 Skittles". None for plain grams, which it has said. */
    val words get() = "${Ingredient.number(count)} ${candy.name}".takeIf { candy != Candy.PLAIN }

    companion object {
        fun grams(grams: Int) = Had(Candy.PLAIN, grams.toDouble())
    }
}

/** Carbs Harmonic has logged that his diary is to have (#427): [had], eaten at [at] on his clock. [id] is the log's own. */
class Eaten(val id: String, at: LocalDateTime, val had: Had) {
    private val time = at.toString()
    val at: LocalDateTime get() = LocalDateTime.parse(time)

    /** What SparkyFitness knows the entry by, so that it takes it once however often it is sent. */
    internal val clientId get() = UUID.nameUUIDFromBytes(id.toByteArray()).toString()
}

/**
 * What waits to be written to his diary, in [file], from the log until SparkyFitness has said it has it (#427). [server] is his, or null
 * while none is set up: then nothing more is taken, and what waits stays.
 */
class Diary(private val file: File, private val server: () -> SparkyFitness?) {
    /** How many entries wait, and why the last try did not write them. */
    data class Waiting(val count: Int, val failure: MealFailure? = null)

    fun waiting(): List<Eaten> = synchronized(file) { if (file.exists()) Gson().fromJson(file.readText(), Array<Eaten>::class.java).toList() else emptyList() }

    fun add(eaten: Eaten) {
        if (server() == null) return
        change { all -> if (all.any { it.id == eaten.id }) all else all + eaten }
    }

    /** Tries each entry once. One that fails keeps none of the others back. */
    @Synchronized
    fun send(): Waiting {
        val sparky = server() ?: return Waiting(waiting().size)
        var failure: MealFailure? = null
        for (eaten in waiting()) try {
            sparky.add(eaten)
            change { all -> all.filter { it.id != eaten.id } }
        } catch (e: MealException) {
            failure = e.failure
        } catch (e: Exception) {
            // The disk is full: it stays on the list, and SparkyFitness takes it once all the same.
            failure = MealFailure.Failed
        }
        return Waiting(waiting().size, failure)
    }

    private fun change(to: (List<Eaten>) -> List<Eaten>) = synchronized(file) { file.replace(Gson().toJson(to(waiting()))) }
}
