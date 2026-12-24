package com.harmonichq.data

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** An engine's reply becomes a finished value in the background, so a screen that asked for it never waits (#156). */
class EngineAnswerTest {
    @Test fun theThreadThatAskedIsFreeWhileTheAnswerIsRead() = runBlocking {
        val asker = CountDownLatch(1)
        launch { asker.countDown() } // runs on this thread, once it is free
        val answer = Engine.Answer.of("""{"answer": {"bg": 120}, "current": true}""") { o: JSONObject ->
            asker.await(5, TimeUnit.SECONDS) to o.getInt("bg")
        }
        assertEquals(true to 120, answer.value)
        assertTrue(answer.current)
    }

    @Test fun aReplyWithNoAnswerIsNothing() = runBlocking {
        val answer = Engine.Answer.of("""{"answer": null, "current": false}""", EngineJson::overview)
        assertNull(answer.value)
        assertFalse(answer.current)
    }

    @Test fun insightsKeptReadIsReadFromItsReply() = runBlocking {
        val kept = File(System.getProperty("harmonic.engineAnswers") ?: error("run through Gradle"), "insights.json").readText()
        val answer = Engine.Answer.of("""{"answer": $kept, "current": true}""", InsightsJson::read)
        assertTrue(answer.value!!.answers.guidance.candidates.isNotEmpty())
    }

    @Test fun anOlderReplyThatCannotBeReadIsNothingSoANewOneIsWorkedOut() = runBlocking {
        val answer = Engine.Answer.of("""{"answer": {"14": {}}, "current": false}""", EngineJson::overview)
        assertNull(answer.value)
        assertFalse(answer.current)
    }

    @Test fun aCurrentReplyThatCannotBeReadFailsSoItIsAskedAgain() = runBlocking {
        val read = runCatching { Engine.Answer.of("""{"answer": {}, "current": true}""") { a: JSONArray -> a.length() } }
        assertTrue(read.isFailure)
    }
}
