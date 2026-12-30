package com.harmonichq.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Past
import com.harmonichq.meals.SparkyFitness
import com.harmonichq.ui.meals.MealAccount
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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

/** The app's link to a SparkyFitness server, over a fake one and the encrypted file. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SparkyFitnessLinkTest {
    @get:Rule
    val dir = TemporaryFolder()

    private val sealing = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val login by lazy { SparkyFitnessLogin(dir.root) { sealing } }
    private var status = 400
    private var answer = """{"error":"Send an image, or a description of the meal.","code":"INVALID_REQUEST"}"""
    private val keys = mutableListOf<String?>()
    private var body = ""
    private var path = ""

    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            val files = HashMap<String, String>()
            session.parseBody(files)
            body = files["postData"].orEmpty()
            path = session.uri
            keys += session.headers["x-api-key"]
            val code = object : Response.IStatus { override fun getDescription() = "$status made-up"; override fun getRequestStatus() = status }
            return newFixedLengthResponse(code, "application/json", answer)
        }
    }

    @Before fun start() = server.start()
    @After fun stop() = server.stop()

    private fun link() = SparkyFitnessLink(login, { SparkyFitness("http://127.0.0.1:${server.listeningPort}", it.key) }, CoroutineScope(Dispatchers.Unconfined), { it() }, { ZoneId.of("America/Phoenix") })

    @Test
    fun anAddressAndKeyTheServerTakesAreKept() {
        val link = link()
        assertEquals(MealAccount.NotConnected(), link.account)
        link.connect("food.example.invalid/", " made-up-key ")
        assertEquals(MealAccount.Connected("food.example.invalid"), link.account)
        assertEquals(listOf<String?>("made-up-key"), keys)
        assertEquals("https://food.example.invalid", login.read()?.address)
        // Another process finds them.
        assertEquals(MealAccount.Connected("food.example.invalid"), link().account)
    }

    @Test
    fun aRefusedKeyIsNotKept() {
        status = 401
        answer = """{"error":"Authentication required."}"""
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        assertEquals(MealAccount.NotConnected("food.example.invalid", "API key refused"), link.account)
        assertNull(login.read())
        assertFalse(link.connecting)
    }

    @Test
    fun theKeyIsNeverSentOverPlainHttp() {
        val link = link()
        link.connect("http://food.example.invalid", "made-up-key")
        assertEquals(MealAccount.NotConnected("http://food.example.invalid", "Address must be https"), link.account)
        assertTrue(keys.isEmpty())
    }

    @Test
    fun theFileHoldsNeitherInTheClearAndDisconnectDeletesIt() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        val file = dir.root.listFiles()!!.single()
        assertEquals(SparkyFitnessLogin.FILE, file.name)
        val text = file.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse("made-up-key" in text || "food.example" in text)
        link.disconnect()
        assertEquals(MealAccount.NotConnected(), link.account)
        assertNull(login.read())
    }

    @Test
    fun whatHeAteIsAskedForUpToThePhonesDay() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 200
        answer = "[]"
        assertEquals(Past(emptyList()), runBlocking { link.past(Instant.parse("2026-03-15T02:30:00Z").toEpochMilli(), emptyList()) })
        assertEquals("/api/food-entries/range/2026-02-13/2026-03-14", path)
        answer = """{"searchResults":[]}"""
        assertEquals(emptyList<Meal>(), runBlocking { link.foods("oats") })
        assertEquals("/api/foods", path)
    }

    @Test
    fun hisRecipesAreAskedForWithHisKey() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 200
        answer = """[{"name":"Potato soup","total_servings":1,"created_at":"2026-03-13T18:20:00.000Z","foods":[{"food_name":"Potatoes","quantity":800,"unit":"g","serving_size":100,"serving_unit":"g","calories":80,"carbs":18,"protein":2,"fat":0}]}]"""
        assertEquals(listOf("Potato soup" to 36), runBlocking { link.recipes() }.whole.map { it.name to it.of(0.25)!!.macros.carbs })
        assertEquals("/api/meals" to "made-up-key", path to keys.last())
    }

    @Test
    fun aBarcodeIsLookedUp() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 200
        answer = """{"source":"not_found","food":null}"""
        val e = assertThrows(MealException::class.java) { runBlocking { link.product("012345678905") } }
        assertEquals("/api/foods/barcode/012345678905" to MealFailure.NotFound, path to e.failure)
    }

    @Test
    fun aMealIsSavedAtThePhonesTime() {
        val link = link()
        link.connect("food.example.invalid", "made-up-key")
        status = 201
        answer = "{}"
        runBlocking { link.save(Meal("Oats", listOf(Ingredient("Oats", "1 bowl", 40.0, Macros(150, 27, 5, 3)))), Instant.parse("2026-03-15T02:30:00Z").toEpochMilli(), Mealtime.Snack) }
        assertEquals("2026-03-14 19:30:00 snacks", JSONObject(body).run { "${getString("entry_date")} ${getString("entry_time")} ${getString("meal_type")}" })
    }
}
