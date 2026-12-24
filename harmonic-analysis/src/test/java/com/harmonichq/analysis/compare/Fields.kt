package com.harmonichq.analysis.compare

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kotlin.math.abs

/**
 * The fields the app reads of the engine's answers (`app-fields.txt`), and whether two answers are the same in them.
 * What it says of a difference is the field's name in that list and how many differ, never a value or a name out of the data.
 */
class Fields private constructor(private val root: Field) {
    private class Field(val inside: MutableMap<String, Field> = linkedMapOf(), var near: Boolean = false)

    /** How many times each field was compared, and how many of those differed. */
    class Compared {
        val fields: Map<String, IntArray> get() = counts
        private val counts = sortedMapOf<String, IntArray>()

        val differences: List<String> get() = counts.filterValues { it[0] > 0 }.map { (field, n) -> "$field: ${n[0]} of ${n[1]}" }

        internal fun note(field: String, same: Boolean) {
            val count = counts.getOrPut(field) { intArrayOf(0, 0) }
            if (!same) count[0]++
            count[1]++
        }
    }

    /** The answers there are: `overview`, `basal` and so on. */
    val answers: Set<String> get() = root.inside.keys

    /** Only the fields that are one of [parts] or inside one, such as `overview.*.outcomes`. */
    fun only(parts: Collection<String>): Fields {
        val lines = lines()
        parts.forEach { part -> require(lines.any { it.isIn(part) }) { "no field the app reads is in $part" } }
        return of(lines.filter { line -> parts.any { line.isIn(it) } })
    }

    /** All but those. */
    fun without(parts: Collection<String>): Fields = of(lines().filterNot { line -> parts.any { line.isIn(it) } })

    /** Notes in [compared] each of the fields of the answer [name] (`day`), in Python's and in Kotlin's. */
    fun compare(name: String, python: JsonElement?, kotlin: JsonElement?, compared: Compared) =
        walk(root.inside[name] ?: error("no answer the app reads"), name, python, kotlin, compared)

    private fun walk(field: Field, path: String, python: JsonElement?, kotlin: JsonElement?, compared: Compared) {
        val items = field.inside["[]"]
        val named = field.inside["*"]
        when {
            field.inside.isEmpty() -> compared.note(path, same(python, kotlin, field.near))
            python is JsonArray && kotlin is JsonArray && items != null -> {
                compared.note("$path (how many)", python.size() == kotlin.size())
                if (python.size() == kotlin.size()) python.zip(kotlin).forEach { (p, k) -> walk(items, "$path[]", p, k, compared) }
            }
            python is JsonObject && kotlin is JsonObject && items == null -> {
                if (named == null) return field.inside.forEach { (key, one) -> walk(one, "$path.$key", python[key], kotlin[key], compared) }
                compared.note("$path (which ones)", python.keySet() == kotlin.keySet())
                python.keySet().intersect(kotlin.keySet()).forEach { walk(named, "$path.*", python[it], kotlin[it], compared) }
            }
            // At least one holds none of the fields: null or missing in both is the same.
            else -> compared.note(path, python == kotlin && (python == null || python.isJsonNull))
        }
    }

    private fun same(python: JsonElement?, kotlin: JsonElement?, near: Boolean): Boolean {
        if (python !is JsonPrimitive || kotlin !is JsonPrimitive || !python.isNumber || !kotlin.isNumber) return python == kotlin
        return same(python.asDouble, kotlin.asDouble, near)
    }

    /** The list's lines again. */
    private fun lines(field: Field = root, path: String = ""): List<String> =
        if (field.inside.isEmpty()) listOf(if (field.near) "$path ~" else path)
        else field.inside.flatMap { (key, one) -> lines(one, if (key == "[]" || path.isEmpty()) path + key else "$path.$key") }

    private fun String.isIn(part: String) = removeSuffix(" ~").let { it == part || it.startsWith("$part.") || it.startsWith("$part[]") }

    companion object {
        /** Every field the app reads. */
        val ALL: Fields by lazy {
            of(Fields::class.java.getResource("/app-fields.txt")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") })
        }

        private fun of(lines: List<String>): Fields {
            val root = Field()
            for (line in lines) {
                val last = line.removeSuffix(" ~").replace("[]", ".[]").split('.').fold(root) { at, key -> at.inside.getOrPut(key) { Field() } }
                last.near = line.endsWith(" ~")
            }
            return Fields(root)
        }
    }
}

private const val ALLOWANCE = 1e-9

internal fun same(python: Double, kotlin: Double, near: Boolean) =
    python == kotlin || near && abs(python - kotlin) <= ALLOWANCE * maxOf(abs(python), abs(kotlin))
