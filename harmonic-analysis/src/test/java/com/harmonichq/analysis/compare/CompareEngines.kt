package com.harmonichq.analysis.compare

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.harmonichq.analysis.day.dayFrame
import com.harmonichq.analysis.day.dayPicker
import com.harmonichq.analysis.day.dayShown
import com.harmonichq.analysis.insights.insightsShown
import com.harmonichq.analysis.overview.overviewCards
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.rows.Database
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.system.exitProcess

/**
 * One of the engine's answers as Kotlin works it out, or the [parts] of it that Kotlin has so far, named as in
 * `app-fields.txt` (`overview.*.outcomes`). [work] is given a copy of the store, the moment that is now, and what
 * the answer is of: the day or the month, or nothing.
 */
class KotlinAnswer(val parts: List<String>, val work: (store: File, moment: LocalDateTime, of: String?) -> JsonElement) {
    val name = parts.map { it.substringBefore('.').substringBefore('[') }.distinct().single()
}

/** What Kotlin works out so far. Each piece of the plan adds its answers. */
val KOTLIN: List<KotlinAnswer> = listOf(
    kotlin("overview") { store, _, _ -> overviewCards(store) },
    kotlin("status") { store, moment, _ -> dayFrame(store, WallTime.of(moment)) },
    kotlin("day") { store, _, day -> dayShown(store, LocalDate.parse(day).toEpochDay()) },
    kotlin("navigator") { store, _, month -> dayPicker(store, YearMonth.parse(month)) },
    kotlin("insights") { store, _, _ -> insightsShown(store) },
)

private fun kotlin(vararg parts: String, work: (Rows, moment: LocalDateTime, of: String?) -> Map<String, Any?>) = KotlinAnswer(parts.toList()) { store, moment, of ->
    JsonParser.parseString(json(Database(store).use { work(it, moment, of) }, compact = true))
}

/** Python's answers, what its pieces give, and the store they are of, in [folder] as `engine_answers.py` writes them. */
class PythonAnswers(private val folder: File) {
    val store = File(folder, "store.sqlite")
    private val read = JsonParser.parseString(File(folder, "answers.json").readText()).asJsonObject
    val moment: LocalDateTime = LocalDateTime.parse(read["moment"].asString.replace(' ', 'T'))
    val answers: JsonObject = read.getAsJsonObject("answers")

    fun piece(name: String): JsonObject = File(folder, "$name.json").reader().use { JsonParser.parseReader(it).asJsonObject }
}

enum class Outcome { SAME, DIFFERENT, NOTHING_COMPARED }

/**
 * Compares [kotlin]'s answers with [python]'s in every field the app reads, and [say]s which differ. No value is ever
 * said, nor any name out of the data, so that it can be run on a real history.
 */
fun compareEngines(python: PythonAnswers, kotlin: List<KotlinAnswer> = KOTLIN, say: (String) -> Unit): Outcome {
    val compared = Fields.Compared()
    var failed = false
    for (one in kotlin) {
        val fields = Fields.ALL.only(one.parts)
        val asked = python.answers.entrySet().filter { it.key.substringBefore(' ') == one.name }
        for ((name, answer) in asked) {
            val worked = try {
                val copy = File.createTempFile("kotlin", ".sqlite", python.store.parentFile)
                try {
                    one.work(python.store.copyTo(copy, overwrite = true), python.moment, name.substringAfter(' ', "").ifEmpty { null })
                } finally {
                    copy.delete()
                }
            } catch (e: Exception) {
                failed = true
                say("  ${one.name}: ${whereItFailed(e)}")
                continue
            }
            fields.compare(one.name, answer, worked, compared)
        }
    }
    val differences = compared.differences
    differences.forEach { say("  $it differ") }
    val parts = kotlin.flatMap { it.parts }
    val left = Fields.ALL.without(parts)
    say("  ${compared.fields.size - differences.size} fields the same, ${differences.size} different")
    if (left.answers.isNotEmpty()) say("  not in Kotlin yet: all or part of ${left.answers.joinToString()}")
    return when {
        failed || differences.isNotEmpty() -> Outcome.DIFFERENT
        compared.fields.isEmpty() -> Outcome.NOTHING_COMPARED
        else -> Outcome.SAME
    }
}

/**
 * `<python 3.14> <database> <cut-off days, or -> <days>`, as Gradle's `compareEngines` calls it. The database is only
 * read. What is copied of it goes to a folder of this user's alone, and is deleted at the end.
 */
fun main(args: Array<String>) {
    val (python, database, cutOffs, days) = args
    if (!File(database).isFile) stop("there is no such database")
    val moments = cutOffs.split(',')
    if (moments.any { it != "-" && runCatching { LocalDate.parse(it) }.isFailure }) stop("a cut-off is a day such as 2026-12-05")
    val folder = Files.createTempDirectory("compare-engines").toFile()
    var asking: Process? = null
    Runtime.getRuntime().addShutdownHook(Thread {
        asking?.destroyForcibly()?.waitFor()
        folder.deleteRecursively()
    })
    val outcomes = moments.flatMapIndexed { n, moment ->
        println(if (moment == "-") "At the newest reading" else "At the end of $moment")
        val out = File(folder, "$n")
        asking = ProcessBuilder(python, "-m", "engine_answers", database, out.path, moment, days).inheritIO().start()
        if (asking!!.waitFor() != 0) stop("Python has no answers to compare with")
        PythonAnswers(out).let { found -> listOf(comparePieces(found) { println(it) }, compareEngines(found) { println(it) }) }.also { out.deleteRecursively() }
    }
    if (KOTLIN.isNotEmpty() && Outcome.NOTHING_COMPARED in outcomes) stop("no answer the app reads was compared")
    println(if (Outcome.DIFFERENT in outcomes) "The two engines differ." else "The two engines give the same answers.")
    exitProcess(if (Outcome.DIFFERENT in outcomes) 1 else 0)
}

private fun stop(why: String): Nothing {
    System.err.println(why)
    exitProcess(2)
}
