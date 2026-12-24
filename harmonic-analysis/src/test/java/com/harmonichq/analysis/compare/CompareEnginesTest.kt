package com.harmonichq.analysis.compare

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPInputStream

/** The comparison of the two engines, on Python's saved answers for the made-up history. */
class CompareEnginesTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val said = mutableListOf<String>()

    private fun saved(moment: String): PythonAnswers {
        val out = folder.newFolder()
        for (file in listOf("store.sqlite", "answers.json") + if (moment == "whole") PIECES.map { "${it.name}.json" } else emptyList()) {
            javaClass.getResourceAsStream("/saved/$moment/$file.gz")!!.use { packed -> File(out, file).outputStream().use { GZIPInputStream(packed).copyTo(it) } }
        }
        return PythonAnswers(out)
    }

    /** An engine that gives [python]'s own answers, with [change] made in each. */
    private fun echo(python: PythonAnswers, change: (JsonElement) -> Unit = {}) = Fields.ALL.answers.map { name ->
        KotlinAnswer(listOf(name)) { store, moment, of ->
            assertTrue(store.length() > 0 && moment == python.moment)
            python.answers[if (of == null) name else "$name $of"].deepCopy().also(change)
        }
    }

    @Test
    fun kotlinGivesPythonsAnswersForTheMadeUpHistory() {
        MOMENTS.forEach { assertEquals("$it: $said", Outcome.SAME, compareEngines(saved(it), say = said::add)) }
    }

    @Test
    fun eachPieceIsTheSameAsPythonsButForWhatDiffersOnPurpose() {
        val outcome = comparePieces(saved("whole"), OnPurpose())
        assertEquals("$said", Outcome.SAME, outcome)
    }

    private fun comparePieces(python: PythonAnswers, onPurpose: OnPurpose) = comparePieces(python, PIECES.map { onPurpose.takenBack(it, python) }, said::add)

    @Test
    fun aDifferenceThatIsNotNamedIsFoundAndSoIsANameWithNoDifference() {
        val python = saved("whole")
        fun differ(onPurpose: OnPurpose) = said.clear().let { comparePieces(python, onPurpose) }.also { assertEquals(Outcome.DIFFERENT, it) }.let { said.filter { "compared" !in it } }
        val none = differ(OnPurpose(emptyList(), emptyList()))
        assertEquals("$none", 7, none.size)
        // A low that both have at the start of an episode.
        val wrong = differ(OnPurpose(joined = listOf(OnPurpose.Joined(listOf("0 given"), LOW_OF_ITS_OWN, "", 0.0))))
        assertTrue("$wrong", wrong.any { it.startsWith("  causes: IllegalStateException in Kotlin, at OnPurpose.kt:") })
    }

    @Test
    fun aWrongValueInAPieceIsFoundAndNamedAndNoValueIsSaid() {
        val python = saved("whole")
        fun wrong(change: (MutableMap<String, Any?>) -> Unit): String {
            said.clear()
            val rows = PIECES.single { it.name == "rows" }
            assertEquals(Outcome.DIFFERENT, comparePieces(python, listOf(Piece("rows") { rows.work(it).toMutableMap().also(change) }), said::add))
            assertFalse("$said", said.any { WRONG in it })
            return said.first()
        }
        assertEquals("  rows.revision: 1 differ", wrong { it["revision"] = WRONG })
        assertEquals("  rows.revision: 1 differ", wrong { it["revision"] = null })
        assertEquals("  rows.steps[][]: 1 differ", wrong { all ->
            all["steps"] = (all["steps"] as List<*>).let { steps -> listOf((steps[0] as List<*>).let { listOf(Math.nextUp(it[0] as Double), it[1]) }) + steps.drop(1) }
        })
        assertEquals("  rows (which ones): 1 differ", wrong { it.remove("revision") })
        assertEquals("  rows.readings (how many): 1 differ", wrong { it["readings"] = (it["readings"] as List<*>).drop(1) })
        assertEquals("  rows.readings[][]: 2 differ", wrong { all -> all["readings"] = (all["readings"] as List<*>).let { listOf(listOf(WRONG, -1.0)) + it.drop(1) } })
        assertTrue(wrong { error("the value was $WRONG") }.startsWith("  rows: IllegalStateException in Kotlin, at CompareEnginesTest.kt:"))
    }

    @Test
    fun onlyNumbersAtAPlaceItNamesMayDifferInTheirLastDigits() {
        val python = saved("whole")
        fun off(by: Double, near: String) = comparePieces(python, listOf(Piece("rows", near = { it == near }) { store ->
            PIECES.first().work(store).toMutableMap().also { all ->
                all["steps"] = (all["steps"] as List<*>).map { step -> (step as List<*>).map { it as Double * (1 + by) } }
            }
        }), said::add)
        assertEquals(Outcome.SAME, off(1e-10, "rows.steps[][]"))
        assertEquals("another place", Outcome.DIFFERENT, off(1e-10, "rows.readings[][]"))
        assertEquals("too much", Outcome.DIFFERENT, off(2e-9, "rows.steps[][]"))
    }

    @Test
    fun theSameAnswersAreTheSame() {
        for (moment in MOMENTS) {
            val python = saved(moment)
            assertEquals("$said", Outcome.SAME, compareEngines(python, echo(python), said::add))
        }
        assertFalse("$said", said.any { "Kotlin yet" in it })
    }

    @Test
    fun aWrongValueInAnyFieldIsFoundAndNamedAndNoValueIsSaid() {
        val python = saved("whole")
        val fields = File(javaClass.getResource("/app-fields.txt")!!.toURI()).readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        val answers = python.answers.entrySet().groupBy({ it.key.substringBefore(' ') }, { it.value })
        val missed = fields.filterNot { line ->
            val field = line.removeSuffix(" ~")
            val name = field.substringBefore('.').substringBefore('[')
            val path = field.removePrefix(name).replace("[]", ".[]").split('.').filter { it.isNotEmpty() }
            answers.getValue(name).any { answer ->
                val wrong = answer.deepCopy()
                if (!spoil(wrong, path)) return@any false
                val compared = Fields.Compared()
                Fields.ALL.compare(name, answer, wrong, compared)
                assertEquals(listOf(field), compared.differences.map { it.substringBefore(':') })
                assertFalse("${compared.differences}", compared.differences.any { WRONG in it })
                true
            }
        }
        // What the made-up history has none of. AppFieldsTest in harmonic-data has the same three.
        assertEquals(listOf("insights.changes.trials[].ending.outcomes[].key", "insights.changes.trials[].ending.outcomes[].state",
            "insights.guidance.candidates[].acknowledgment.state"), missed)
    }

    /** Puts a wrong value in the first field at [path] that has one; false when none has. */
    private fun spoil(at: JsonElement?, path: List<String>): Boolean {
        val inside = when (at) {
            is JsonArray -> (0 until at.size()).map { n -> at[n] to { new: JsonElement -> at.set(n, new); Unit } }
            is JsonObject -> at.keySet().toList().filter { path[0] == "*" || path[0] == it }.map { key -> at[key] to { new: JsonElement -> at.add(key, new) } }
            else -> return false
        }
        if (path.size > 1) return inside.any { (one, _) -> spoil(one, path.drop(1)) }
        // One that Python leaves out here is as wrong when Kotlin has it.
        if (at is JsonObject && inside.isEmpty()) return true.also { at.addProperty(path[0], WRONG) }
        val (value, put) = inside.firstOrNull { !it.first.isJsonNull } ?: inside.firstOrNull() ?: return false
        put(when {
            value is JsonPrimitive && value.isNumber && value.asDouble != 0.0 -> JsonPrimitive(value.asDouble * (1 + 2e-9))
            value is JsonPrimitive && value.isBoolean -> JsonPrimitive(!value.asBoolean)
            else -> JsonPrimitive(WRONG)
        })
        return true
    }

    @Test
    fun onlyAnUnroundedNumberMayDifferAndOnlyInItsLastDigits() {
        val answer = JsonObject().apply { add("timeline", JsonObject().apply { add("insulin_totals", JsonObject().apply { addProperty("basal", 17.123456789) }) }) }
        fun differs(field: String, was: Number, now: Number): Boolean {
            val (python, kotlin) = listOf(was, now).map { value -> answer.deepCopy().apply { getAsJsonObject("timeline").getAsJsonObject("insulin_totals").addProperty(field, value) } }
            return Fields.Compared().also { Fields.ALL.compare("day", python, kotlin, it) }.differences.isNotEmpty()
        }
        assertFalse(differs("basal", 17.123456789, 17.123456789 * (1 + 9e-10)))
        assertTrue(differs("basal", 17.123456789, 17.123456789 * (1 + 2e-9)))
        assertTrue(differs("basal", 0.0, 1e-12))
        assertFalse(differs("basal", 17, 17.0))
        fun rate(value: Double) = JsonObject().apply { addProperty("profile_rate_before", value) }
        assertEquals(1, Fields.Compared().also { Fields.ALL.compare("day", rate(0.8), rate(0.8000000000000002), it) }.differences.size)
    }

    @Test
    fun whatIsMissingOrTooManyIsFound() {
        val python = saved("2026-11-04")
        fun of(answer: String, change: (JsonObject) -> Unit): List<String> {
            val was = python.answers.getAsJsonObject(answer)
            return Fields.Compared().also { Fields.ALL.compare(answer.substringBefore(' '), was, was.deepCopy().also(change), it) }.differences.map { it.substringBefore(':') }
        }
        assertEquals(listOf("day.timeline.cgm (how many)"), of("day 2026-11-04") { it.getAsJsonObject("timeline").getAsJsonArray("cgm").remove(3) })
        assertEquals(listOf("day.timeline"), of("day 2026-11-04") { it.add("timeline", JsonNull.INSTANCE) })
        assertEquals(listOf("status.target_range.low"), of("status") { it.getAsJsonObject("target_range").remove("low") })
        assertEquals(listOf("insights.cases (which ones)"), of("insights") { it.getAsJsonObject("cases").add("made_up_$WRONG", JsonObject()) })
        assertEquals(listOf("status.earliest_data_day"), of("status") { it.addProperty("earliest_data_day", 20261030) })
        val turned = of("day 2026-11-04") { day -> day.getAsJsonObject("timeline").getAsJsonArray("cgm").let { it.add(it.remove(0)) } }
        assertTrue("$turned", "day.timeline.cgm[].t" in turned)
    }

    @Test
    fun aWrongAnswerFailsAndSoDoesOneThatCannotBeWorkedOut() {
        val python = saved("2026-11-04")
        assertEquals(Outcome.DIFFERENT, compareEngines(python, echo(python) { if (it is JsonObject && it.has("month")) it.addProperty("month", WRONG) }, said::add))
        assertTrue("$said", said.first() == "  navigator.month: 1 of 1 differ")
        said.clear()
        assertEquals(Outcome.DIFFERENT, compareEngines(python, listOf(KotlinAnswer(listOf("status")) { _, _, _ -> error("the value was $WRONG") }), said::add))
        assertTrue("$said", "IllegalStateException in Kotlin, at CompareEnginesTest.kt:" in said.first())
        assertFalse("$said", said.any { WRONG in it })
    }

    @Test
    fun partOfAnAnswerIsComparedInThatPartAlone() {
        val python = saved("2026-11-04")
        val outcomes = KotlinAnswer(listOf("overview.*.outcomes")) { _, _, _ ->
            JsonObject().apply { python.answers.getAsJsonObject("overview").entrySet().forEach { (days, one) -> add(days, JsonObject().apply { add("outcomes", one.asJsonObject["outcomes"]) }) } }
        }
        assertEquals("$said", Outcome.SAME, compareEngines(python, listOf(outcomes), said::add))
        assertTrue("$said", said.last().startsWith("  not in Kotlin yet: all or part of day, insights, navigator, overview, status"))
    }

    @Test
    fun comparingNothingIsNoSuccess() {
        assertEquals(Outcome.NOTHING_COMPARED, compareEngines(saved("2026-11-04"), emptyList(), said::add))
    }

    private companion object {
        val MOMENTS = listOf("whole", "2026-11-29", "2026-11-04")
        const val WRONG = "wrong-847261"
        const val LOW_OF_ITS_OWN = "2026-11-04 02:00"
    }
}
