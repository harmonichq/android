package com.harmonichq.suggestions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.TreeMap

/**
 * Works out again every decision the phone saved, and fails when one comes out differently. It runs only when given a copy of
 * the phone's `files/harmonic-decisions` (docs/suggestions.md, "The record of decisions"), so the normal build never reads real data:
 *
 *   ./gradlew :harmonic-suggestions:test --tests '*DecisionReplayTest' -Pharmonic.decisions=<folder> -i
 *
 * It prints how many there are, how many came out the same, how often each reason for silence was given, and when
 * each that differs was made, under which commit. One made under another commit can differ because the rules have changed since.
 */
class DecisionReplayTest {
    @Test
    fun replay() {
        val folder = System.getProperty("harmonic.decisions")
        assumeTrue("No decisions given", folder != null)
        var count = 0
        val reasons = TreeMap<String, Int>()
        val different = mutableListOf<String>()
        val unreadable = DecisionRecord(File(folder!!)).read { decision ->
            count++
            reasons.merge(decision.silence ?: "none: suggested", 1, Int::plus)
            val differs = DecisionRecord.replay(decision)
            if (differs.isNotEmpty()) different += "${decision.at} (commit ${decision.commit}): ${differs.take(3).joinToString("; ")}"
        }
        println("Decisions: $count. The same: ${count - different.size}. Different: ${different.size}. Lines that could not be read: $unreadable.")
        reasons.forEach { (reason, times) -> println("  $times $reason") }
        different.forEach { println("  Different: $it") }
        assertTrue("no decisions in $folder", count > 0)
        assertEquals("decisions that came out differently", emptyList<String>(), different)
    }
}
