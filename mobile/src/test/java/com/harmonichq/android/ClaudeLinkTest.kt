package com.harmonichq.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.Claude
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Listed
import com.harmonichq.meals.Looked
import com.harmonichq.meals.Macros
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Recipe
import com.harmonichq.meals.Recipes
import com.harmonichq.meals.Said
import com.harmonichq.meals.Sorted
import com.harmonichq.ui.meals.ClaudeAccount
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import javax.crypto.KeyGenerator

/** The app's link to Claude, over a fake one and the encrypted file. The key is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ClaudeLinkTest {
    @get:Rule
    val dir = TemporaryFolder()

    private val sealing = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val kept by lazy { ClaudeKey(dir.root) { sealing } }
    private var status = 200
    private var answer = "{}"
    private val keys = mutableListOf<String?>()
    private var body = ""

    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            val files = HashMap<String, String>()
            if (session.method == Method.POST) session.parseBody(files)
            body = files["postData"].orEmpty()
            keys += session.headers["x-api-key"]
            val code = object : Response.IStatus { override fun getDescription() = "$status made-up"; override fun getRequestStatus() = status }
            return newFixedLengthResponse(code, "application/json", answer)
        }
    }

    @Before fun start() = server.start()
    @After fun stop() = server.stop()

    private fun link() = HarmonicClaude(kept, { Claude(it, "http://127.0.0.1:${server.listeningPort}") }, CoroutineScope(Dispatchers.Unconfined), { it() }, { ZoneId.of("America/Phoenix") })

    @Test
    fun aKeyClaudeTakesIsKeptAndNotInTheClear() {
        val link = link()
        assertEquals(ClaudeAccount.NotConnected(), link.account)
        link.connect(" made-up-claude-key ")
        assertEquals(ClaudeAccount.Connected, link.account)
        assertEquals(listOf<String?>("made-up-claude-key"), keys)
        // Another process finds it.
        assertEquals(ClaudeAccount.Connected, link().account)
        val file = dir.root.listFiles()!!.single()
        assertEquals(ClaudeKey.FILE, file.name)
        assertFalse("made-up-claude-key" in file.readBytes().toString(Charsets.ISO_8859_1))
        link.disconnect()
        assertEquals(ClaudeAccount.NotConnected(), link.account)
        assertNull(kept.read())
    }

    @Test
    fun aRefusedKeyIsNotKept() {
        status = 401
        val link = link()
        link.connect("made-up-claude-key")
        assertEquals(ClaudeAccount.NotConnected("Claude refused the key"), link.account)
        assertNull(kept.read())
        assertFalse(link.connecting)
    }

    @Test
    fun hisWordsGoWithThePhonesTime() {
        val link = link()
        link.connect("made-up-claude-key")
        answer = """{"content":[{"type":"text","text":"{\"parts\":[{\"words\":\"two eggs\",\"name\":\"eggs\",\"brand\":\"\",\"item\":\"\",\"kind\":\"food\",\"numbers\":[],\"amount\":null,\"guessed\":false,\"left_out\":[],\"swaps\":[],\"amounts\":[]}],\"mealtime\":null}"}],"stop_reason":"end_turn"}"""
        assertEquals(Sorted(listOf(Said.Food("two eggs", "eggs")), null), runBlocking { link.sort("two eggs", emptyList(), Recipes(listOf(Recipe("Potato soup", emptyList(), 1.0, Instant.parse("2026-03-12T02:30:00Z")))), emptyList(), emptyList(), Instant.parse("2026-03-15T02:30:00Z").toEpochMilli()) })
        assertTrue("Saturday 2026-03-14" in body && "19:30" in body)
        assertTrue("the day he entered a recipe is the phone's too", "Potato soup" in body && "Wednesday 2026-03-11" in body)
    }

    @Test
    fun aDishIsLookedUpWithHisKey() {
        val link = link()
        link.connect("made-up-claude-key")
        answer = """{"content":[{"type":"text","text":"{\"found\":\"listed\",\"size\":false,\"dishes\":[{\"number\":1,\"amount\":0.5,\"guessed\":false,\"dish\":\"\",\"about\":\"\",\"estimate\":null}]}"}],"stop_reason":"end_turn"}"""
        val fry = Ingredient("Fries", "1 medium", 1.0, Macros(330, 43, 4, 16), unit = "medium")
        val found = runBlocking { link.look("half a medium fry", "medium fry", "Burger Barn", listOf(Listed(fry, "FatSecret"))) } as Looked.One
        assertEquals("Medium fry" to 22, found.food.name to found.food.macros.carbs)
        assertTrue("half a medium fry" in body)
        assertEquals("made-up-claude-key", keys.last())
    }

    @Test
    fun withNoKeyNothingIsSent() {
        val e = assertThrows(MealException::class.java) { runBlocking { link().sort("two eggs", emptyList(), Recipes(), emptyList(), emptyList(), 0) } }
        assertEquals(MealFailure.ClaudeRefusedKey, e.failure)
        assertTrue(keys.isEmpty())
    }
}
