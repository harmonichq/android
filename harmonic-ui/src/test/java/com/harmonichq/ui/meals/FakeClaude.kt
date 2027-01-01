package com.harmonichq.ui.meals

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.Claude
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Listed
import com.harmonichq.meals.Looked
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Recipes
import com.harmonichq.meals.Said
import com.harmonichq.meals.Sorted
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Instant
import java.time.ZoneId
import kotlin.concurrent.thread

/** A made-up Claude. It finds a past meal by its id, among those it is given. */
class FakeClaude(account: ClaudeAccount = ClaudeAccount.Connected) : ClaudeLink {
    override var account by mutableStateOf(account)
    override var connecting by mutableStateOf(false)
    val connects = mutableListOf<String>()
    /** The words it was asked about, and the meals, recipes and foods it was given with the last. */
    val asked = mutableListOf<String>()
    var given = emptyList<PastMeal>()
    var givenRecipes = Recipes()
    var givenFoods = emptyList<Ingredient>()
    var givenBrands = emptyList<String>()
    var failure: MealFailure? = null
    /** Holds each answer until it is completed. */
    var hold: CompletableDeferred<Unit>? = null
    /** Its answer; without one all he typed is food to estimate. */
    var parts: ((List<PastMeal>) -> List<Said>)? = null
    var mealtime: Mealtime? = null
    /** What it was asked to look up: his words, the food's name and its restaurant, and what was listed for it. */
    val looks = mutableListOf<Triple<String, String, String>>()
    var listed = emptyList<Listed>()
    /** What it finds by the food's name, with none that there is nothing, and why it fails. */
    val finds = mutableMapOf<String, Looked>()
    var lookFailure: MealFailure? = null
    var holdLook: CompletableDeferred<Unit>? = null
    /** What Claude itself would answer to the request it is given, as JSON. The app's own [Claude] then asks a server on this computer and reads that. */
    var answers: ((JSONObject) -> String)? = null

    override fun connect(key: String) {
        connects += key
    }

    override fun disconnect() {
        account = ClaudeAccount.NotConnected()
    }

    override suspend fun sort(words: String, meals: List<PastMeal>, recipes: Recipes, saved: List<Ingredient>, brands: List<String>, nowMs: Long): Sorted {
        asked += words
        given = meals
        givenRecipes = recipes
        givenFoods = saved
        givenBrands = brands
        hold?.await()
        failure?.let { throw MealException(it) }
        answers?.let { return over(it) { address -> Claude("made-up-key", address).sort(words, meals, recipes, saved, Instant.ofEpochMilli(nowMs).atZone(ZoneId.of("UTC")), brands) } }
        return Sorted(parts?.invoke(meals) ?: listOf(Said.Food(words)), mealtime)
    }

    override suspend fun look(words: String, name: String, brand: String, listed: List<Listed>): Looked {
        looks += Triple(words, name, brand)
        this.listed = listed
        if (name !in finds) holdLook?.await()
        lookFailure?.let { throw MealException(it) }
        return finds[name] ?: throw MealException(MealFailure.NothingFound)
    }

    /** [ask], with the address of a server that takes one request and answers it. */
    private fun <T> over(answers: (JSONObject) -> String, ask: (String) -> T): T = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
        thread {
            server.accept().use { call ->
                val from = call.getInputStream()
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) head.append(from.read().toChar())
                val length = Regex("(?i)content-length: *([0-9]+)").find(head)!!.groupValues[1].toInt()
                val asked = JSONObject(JSONObject(String(from.readNBytes(length))).getJSONArray("messages").getJSONObject(0).getString("content"))
                val said = JSONObject().put("stop_reason", "end_turn").put("content", JSONArray().put(JSONObject().put("type", "text").put("text", answers(asked)))).toString().toByteArray()
                call.getOutputStream().run { write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${said.size}\r\nConnection: close\r\n\r\n".toByteArray() + said); flush() }
            }
        }
        ask("http://127.0.0.1:${server.localPort}")
    }
}
