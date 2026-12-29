package com.harmonichq.ui.now

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Product
import com.harmonichq.meals.Said
import com.harmonichq.meals.Sorted
import com.harmonichq.meals.SparkyFitness
import com.harmonichq.ui.meals.ClaudeAccount
import com.harmonichq.ui.meals.ClaudeLink
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.meals.BarcodeScanner
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.meals.Scan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/**
 * Meal (#419), opened from Now, Bolus and Log carbs: the foods he puts together, each something he has eaten before, words SparkyFitness
 * estimates, a product by its barcode or his own figures, and his approval of all of them. The order is fixed: no food gives carbs to anyone; [save] saves the
 * meal in SparkyFitness, and only once it is saved are its carbs handed on, to Bolus or Log carbs. It has no way to the pump.
 *
 * A saved meal's carbs are his to use for [KEPT_MS], and only while [recordedSince] says that no bolus or carbs were recorded since; it is asked each
 * time they are about to be shown or used, but for a [save] that is answered at once and goes on into Carbs. Deliver and Log take them away before anything is sent ([hold]).
 */
@Stable
internal class MealEntry(
    private val link: MealLink,
    private val claude: ClaudeLink,
    private val scope: CoroutineScope,
    private val zone: () -> ZoneId,
    private val nowMs: () -> Long,
    private val connected: () -> Boolean,
    private val recordedSince: suspend (Long) -> Boolean?,
) {
    /** What it shows: the meal, one row's figures, or an empty row for figures of his own. */
    sealed interface Stage {
        data object Table : Stage
        data class Fix(val id: Int) : Stage
        data class New(val name: String) : Stage
    }

    /**
     * One food of the meal. With no [food] it has no figures: SparkyFitness is still estimating [words] or looking up [barcode], or
     * [failure] says why it did not. Of a [product] it found, [failure] is what is not listed, and he fills that in. A food of a past meal
     * in another amount is one too, whose amount is not known. With [asked], the day he asked on, Claude has yet to say what the words are.
     * [mealtime] is the one his words named.
     * [from] is where the figures are from, and [part] the past meal it came with.
     */
    data class Row(val id: Int, val words: String = "", val food: Ingredient? = null, val failure: MealFailure? = null, val from: String = "", val part: Part? = null, val barcode: String = "", val product: Product? = null, val asked: LocalDate? = null, val mealtime: Mealtime? = null) {
        val name get() = food?.name ?: product?.name ?: if (barcode.isEmpty()) words else "Barcode $barcode"
        /** It has only a barcode, or words that point at another meal, or may: none is a food's name. */
        val unnamed get() = food == null && product == null && (barcode.isNotEmpty() || asked != null || failure == MealFailure.NotFound)
        val waiting get() = food == null && failure == null
        /** Asking again could bring its figures. */
        val again get() = failure != null && product == null && failure != MealFailure.NotFound
    }

    /** A past meal among the rows: its [name] stands for its foods while all [size] of them do. */
    class Part(val name: String, val size: Int)

    /**
     * The save of [meal] as his [mealtime], eaten at [at], approved with [carbs] in Carbs. Its figures stay as they were, and it stays at hand until
     * SparkyFitness has said whether it has it. Once it has [failed] nobody knows.
     * [left] is one from before the panel was opened, whose carbs may be dosed by now, or from before he changed Carbs: it is only seen through.
     */
    data class Attempt(val meal: Meal, val mealtime: Mealtime, val at: Long, val carbs: String, val failed: MealFailure? = null, val left: Boolean = false)

    /** A meal SparkyFitness has, which he approved at [at]. */
    class Saved(val meal: Meal, val mealtime: Mealtime, val at: Long) {
        val grams get() = meal.total.carbs
    }

    /** What SparkyFitness is asked about [attempt]. */
    enum class Asking { Saving, Looking }

    /** The saved [meals] whose carbs, [grams] in all, were put in Carbs. */
    class Used(val meals: List<Saved>) {
        val name = meals.joinToString(", ") { it.meal.name }
        val grams = meals.sumOf { it.grams }
    }

    /** A meal he can add with no estimate; [under] says when he ate it, or how much of the food it is, and [from] the same on its rows. */
    data class Offered(val meal: Meal, val under: String, val from: String)

    var stage by mutableStateOf<Stage>(Stage.Table)
        private set
    /** He is in the box: what he can add stands under it, and not the rows. */
    var adding by mutableStateOf(false)
        private set
    var words by mutableStateOf("")
        private set
    var rows by mutableStateOf<List<Row>>(emptyList())
        private set
    var attempt by mutableStateOf<Attempt?>(null)
        private set
    var asking by mutableStateOf<Asking?>(null)
        private set
    /** The scanner could not open. The mark tries it again, and the digits can be typed. */
    var scannerNotReady by mutableStateOf(false)
        private set
    /** Why the meals he has eaten are not here. */
    var pastFailure by mutableStateOf<MealFailure?>(null)
        private set
    /** His own name for the meal, and the mealtime he picked. */
    private var called by mutableStateOf("")
    private var picked by mutableStateOf<Mealtime?>(null)

    /** What he has eaten, as SparkyFitness last had it, and the foods its last search found. */
    private var past by mutableStateOf<List<PastMeal>>(emptyList())
    private var foods by mutableStateOf<List<Meal>>(emptyList())
    private var reading: Job? = null
    /** When Meal was opened: the list goes by it, so that it does not move while he reads it. */
    private var openedMs by mutableLongStateOf(0L)
    private var used by mutableStateOf<Used?>(null)

    /** The saved meal on show. */
    var saved by mutableStateOf<Saved?>(null)
        private set
    /** He has seen [saved]: opened again, Meal is for the next one. */
    private var said = false
    /** The saved meals after which no Deliver or Log was tapped, and those of them after which nothing was recorded, as last asked. */
    private var unused by mutableStateOf<List<Saved>>(emptyList())
    private var free by mutableStateOf<List<Saved>>(emptyList())
    /** It is being asked what was recorded since. */
    private var checking by mutableStateOf(false)
    /** Counts what makes an answer still to come worthless: a later question, and a Deliver or Log. */
    private var checks = 0

    /** When he added the first food of the rows. */
    private var startedMs = 0L
    /** When the rows were started, of a meal he left and is back at; null for any other. */
    var reopened by mutableStateOf<Long?>(null)
        private set

    /** What Claude was asked: "lunch yesterday" is another meal on another day, or once he has eaten more. */
    private data class Asked(val words: String, val day: LocalDate, val past: List<PastMeal>)

    /** The answers for this meal, by the words they are for: the estimates, and what Claude [sorted]. Those asked for and not yet answered, and those paid for. */
    private class Estimates(
        val asked: MutableSet<String> = mutableSetOf(), val paid: MutableMap<String, Meal> = mutableMapOf(),
        val sorting: MutableSet<Pair<String, LocalDate>> = mutableSetOf(), val sorted: MutableMap<Asked, Sorted> = mutableMapOf(),
    )
    private var estimates = Estimates()
    private var lastId = 0
    /** Counts the looks, so that the answer to one he left is not used. */
    private var looks = 0
    /** Counts the meals, so that a code read for one that is gone is not used. */
    private var meals = 0

    /** Whether SparkyFitness is set up. */
    val offered get() = link.account is MealAccount.Connected
    val saving get() = asking == Asking.Saving

    /** The saved meals behind [carbs], as Carbs has them now: none once he has typed another number. */
    fun behind(carbs: String) = used?.takeIf { it.grams.toString() == carbs }

    /** The name it is saved under: his own, or made from its foods. Null while a row has no figures and he gave none. */
    val name: String? get() = attempt?.meal?.name ?: called.trim().ifEmpty { null } ?: made

    private val made: String? get() {
        if (rows.isEmpty() || rows.any { it.food == null }) return null
        val whole = rows.mapNotNull { it.part }.distinct().filter { p -> rows.count { it.part === p } == p.size }
        return rows.map { r -> r.part?.takeIf { it in whole }?.name ?: r.name }.distinctBy(String::lowercase)
            // "Iced latte, banana", but not "iced latte, bBQ ribs".
            .mapIndexed { i, n -> if (i > 0 && n.drop(1).none(Char::isUpperCase)) n.replaceFirstChar(Char::lowercase) else n }.joinToString(", ")
    }

    fun rename(name: String) {
        if (attempt == null) called = name
    }

    /** The meal of the day it is saved as: his pick, else what his words named, else the clock's. */
    val mealtime: Mealtime get() = attempt?.mealtime ?: picked ?: rows.lastOrNull { it.mealtime != null }?.mealtime ?: Mealtime.at(local(nowMs()).toLocalTime())

    fun pick(mealtime: Mealtime) {
        if (attempt == null) picked = mealtime
    }

    /** The meal as it stands, or null while there is none or a row has no figures: what he does not know is never 0 g. */
    val meal: Meal? get() = attempt?.meal ?: name?.takeIf { rows.isNotEmpty() && rows.all { it.food != null } }?.let { n ->
        Meal(n, rows.map { it.food!! }, rows.map { it.words }.filter(String::isNotBlank).distinct().joinToString(", ").take(SparkyFitness.MAX_DESCRIPTION))
    }

    /** What Carbs would hold after [meal], or null when that is more than it takes. */
    fun total(carbs: String): Int? = meal?.let { it.total.carbs + (behind(carbs)?.grams ?: 0) }?.takeIf { it <= MAX_GRAMS }

    /** Whether the carbs of [meal] can be used: known not to be dosed or logged, and less than 2 hours old. One already in Carbs is never [free]. */
    fun offers(meal: Saved) = meal in free && recent(meal.at) && connected()

    /** Whether they may be, once it is known what was recorded since. */
    fun mayOffer(meal: Saved) = checking && meal in unused && recent(meal.at) && connected()

    /** The saved meals whose carbs he did not use, for the head of the list: only while no other meal is begun. */
    val waiting: List<Saved> get() = if (rows.isEmpty() && words.isBlank()) unused.filter(::offers) else emptyList()

    /** Not one from later than now either: the clock was set back, and what was recorded since cannot be told by it. */
    private fun recent(ms: Long) = nowMs() - ms in 0 until KEPT_MS

    /** Whether [save] has something to do with [carbs] in Carbs. One he [Attempt.left] puts nothing there. */
    fun saves(carbs: String) = attempt?.left == true || total(carbs) != null && rows.size <= SparkyFitness.MAX_FOODS

    /**
     * What he can add with no estimate, one line for the same meal: first what he ate most often around this time of day, then the last eaten.
     * With words, the meals and foods that have them all, each in its name, its ingredients, the words he once described it with, or when he
     * ate it ("lunch yesterday"). With none, not a meal that is already in this one.
     */
    val offers: List<Offered> by derivedStateOf {
        val typed = wordsOf(words)
        val now = local(openedMs)
        val often = past.filter { it.time?.let { t -> near(t, now.toLocalTime()) } == true }.groupingBy { key(it.meal) }.eachCount()
        val here = rows.mapNotNull { it.part?.name }.toSet()
        // At the head of the list already, where a tap does not save it again.
        val first = waiting.map { key(it.meal) }.toSet()
        val eaten = past.filter { key(it.meal) !in first }.map { offered(it, now.toLocalDate()) }
            .filter { o -> if (typed.isEmpty()) o.meal.name !in here else has(typed, listOf(o.meal.name, o.under) + o.meal.ingredients.map { it.name }) }
            .distinctBy { key(it.meal) }
            .sortedByDescending { often[key(it.meal)] ?: 0 }
        val names = eaten.map { it.meal.name.lowercase() }.toSet()
        val others = if (typed.isEmpty()) emptyList() else foods.filter { it.name.lowercase() !in names && has(typed, listOf(it.name)) }.map { Offered(it, "$SAVED_FOOD · ${it.ingredients.first().portion}", SAVED_FOOD) }
        eaten + others
    }

    /** The panel opens afresh, with nothing of a meal in Carbs. One whose save was tried is seen through first, and one he left is still there. */
    fun clear() {
        used = null
        if (asking == Asking.Looking) stopLooking()
        if (said) saved = null
        stage = Stage.Table
        leaveBox()
        attempt = attempt?.copy(left = true)
        if (attempt == null && rows.isEmpty()) {
            picked = null
            meals++
        }
        reopened = startedMs.takeIf { attempt == null && rows.isNotEmpty() }
    }

    /** Meal is opened with [carbs] in Carbs. Others than he approved the meal with are his own, and stand. */
    fun open(carbs: String) {
        attempt = attempt?.let { if (it.carbs == carbs) it else it.copy(left = true) }
        if (reopened?.let { nowMs() - it >= KEPT_MS } == true) reset()
        if (saved != null) said = true
        openedMs = nowMs()
        check()
        scannerNotReady = false
        // A food may have changed since the last search.
        foods = emptyList()
        read()
    }

    /** Reads what he has eaten. */
    fun read() {
        if (reading?.isActive == true) return
        reading = scope.launch {
            var why: MealFailure? = null
            pastFailure = failing { link.past(nowMs(), past).let { past = it.meals; why = it.failure } } ?: why
        }
    }

    /** A saved meal in the list, tapped: what its carbs are for. */
    fun show(meal: Saved) {
        saved = meal
        said = true
        check()
    }

    /** Done on a meal that is saved. */
    fun seen() {
        saved = null
    }

    /**
     * He tapped Bolus, Log carbs or Use on [saved], with [carbs] in Carbs: once it is known that nothing was recorded since, [use] gets what Carbs is to hold.
     * Not when he has left it by then, which [here] tells.
     */
    fun use(carbs: String, here: () -> Boolean, use: (Int) -> Unit) {
        val meal = saved ?: return
        if (checking) return
        check {
            val total = total(meal, carbs)
            if (here() && saved === meal && offers(meal) && total != null) {
                saved = null
                fill(meal, carbs, use)
            }
        }
    }

    /** What Carbs would hold after a saved [meal], or null when that is more than it takes. */
    fun total(meal: Saved, carbs: String): Int? = (meal.grams + (behind(carbs)?.grams ?: 0)).takeIf { it <= MAX_GRAMS }

    private fun fill(meal: Saved, carbs: String, use: (Int) -> Unit) {
        val all = Used(behind(carbs)?.meals.orEmpty() + meal)
        used = all
        use(all.grams)
    }

    /**
     * Asks what was recorded since the saved meals whose carbs he did not use, then runs [then]. Nothing since one is nothing since a later one either,
     * and one after which something was is over for good. A Deliver, a Log or a later question meanwhile makes the answer worthless.
     */
    private fun check(then: () -> Unit = {}) {
        val n = ++checks
        free = emptyList()
        unused = unused.filter { recent(it.at) }
        val asked = unused.filter { it !in used?.meals.orEmpty() }.sortedBy { it.at }
        checking = asked.isNotEmpty()
        if (!checking) return then()
        scope.launch {
            var over = 0
            var since: Boolean? = true
            while (since == true && over < asked.size) {
                since = recordedSince(asked[over].at)
                if (since == true) over++
            }
            if (n == checks) {
                unused = unused - asked.take(over).toSet()
                free = if (since == false) asked.drop(over) else emptyList()
                checking = false
            }
            then()
        }
    }

    /** Deliver or Log was tapped: no saved meal's carbs are offered any more. Gives them, for [release] should nothing have been recorded. */
    fun hold(): List<Saved> {
        checks++
        checking = false
        free = emptyList()
        return unused.also { unused = emptyList() }
    }

    /** The pump did not get the bolus, or the carbs were not logged: [held] can be offered again. */
    fun release(held: List<Saved>) {
        unused = held + unused
    }

    /** Clear, on a meal he left. */
    fun startOver() {
        if (attempt == null) reset()
    }

    /** Forgets the meal at hand; the one [used] stays. */
    private fun reset() {
        stage = Stage.Table
        rows = emptyList()
        reopened = null
        called = ""
        picked = null
        attempt = null
        // An answer still to come is for the meal that is gone.
        estimates = Estimates()
        meals++
        leaveBox()
    }

    /** He is in the box. */
    fun enterBox() {
        if (attempt == null && stage == Stage.Table) adding = true
    }

    private fun leaveBox() {
        adding = false
        words = ""
        scannerNotReady = false
    }

    fun type(text: String) {
        words = text.take(SparkyFitness.MAX_DESCRIPTION)
    }

    /** Looks for his words among his foods, which costs no estimate. Without an answer there are only the meals he has eaten. */
    suspend fun search() {
        val typed = words.trim()
        if (typed.length < 2) return
        failing { link.foods(typed).let { if (typed == words.trim()) foods = it } }
    }

    /** Opens [scanner]. The code it reads is a row, and words he has not added stay in the box. Closing it changes nothing. */
    fun scan(scanner: BarcodeScanner) {
        val mine = meals
        scannerNotReady = false
        scanner.scan { scan ->
            // It is for the meal it was opened on, as long as that takes foods.
            if (mine == meals && attempt == null) when (scan) {
                is Scan.Code -> { adding = false; addBarcode(scan.digits) }
                Scan.Closed -> Unit
                Scan.NotReady -> scannerNotReady = true
            }
        }
    }

    private fun addBarcode(digits: String) {
        val row = Row(++lastId, barcode = digits)
        put(listOf(row))
        look(row)
    }

    /** Looks up the barcode of [row], which costs nothing. The answer is for that row alone, while it waits. */
    private fun look(row: Row) {
        scope.launch {
            var found: Product? = null
            val why = failing { found = link.product(row.barcode) }
            rows = rows.map { if (it.id == row.id && it.waiting) it.copy(food = found?.food, failure = why ?: found?.lacks, product = found) else it }
        }
    }

    /**
     * Add: his words are a row. Claude says which of them is a meal he has eaten before, and SparkyFitness estimates the rest, or all of them
     * with no key for Claude. Each costs him a call of a model, but not for words of this meal already answered, by Claude on the same day and with the same diary.
     * The digits of a barcode are looked up instead.
     */
    fun add() {
        val typed = words.trim()
        if (!adding || typed.isEmpty()) return
        if (BARCODE.matches(typed)) {
            leaveBox()
            return addBarcode(typed)
        }
        val row = Row(++lastId, typed).asking(claude.account is ClaudeAccount.Connected)
        put(listOf(row))
        leaveBox()
        ask(row)
    }

    private fun put(more: List<Row>) {
        if (rows.isEmpty()) {
            startedMs = nowMs()
            reopened = null
        }
        rows = rows + more
    }

    /** The same words or barcode again, for a row that got no answer. */
    fun retry(id: Int) {
        val at = rows.find { it.id == id && it.again } ?: return
        // He may have taken Claude's key out since.
        val row = at.copy(failure = null).asking(at.asked != null && claude.account is ClaudeAccount.Connected)
        rows = rows.map { if (it.id == id) row else it }
        stage = Stage.Table
        if (row.barcode.isNotEmpty()) look(row) else ask(row)
    }

    /** This row for Claude, as of now, or for the estimate. */
    private fun Row.asking(claude: Boolean) = copy(asked = if (claude) local(nowMs()).toLocalDate() else null)

    private fun ask(row: Row) = if (row.asked != null) sort(row.words, row.asked) else estimate(row.words)

    /**
     * Asks Claude what [typed], asked on [day], is, with the meals of his diary. When that was not read it is read again, and when it still is not nothing is
     * asked: a meal he points at could not be found. Nor is it when its row is gone by then. An answer that fails is not made up for by an estimate.
     */
    private fun sort(typed: String, day: LocalDate) {
        val mine = estimates
        val at = nowMs()
        if (!mine.sorting.add(typed to day)) return
        scope.launch {
            if (pastFailure != null) read()
            reading?.join()
            val asked = Asked(typed, day, past)
            val wanted = mine === estimates && rows.any { it.sorts(typed, day) }
            val why = pastFailure ?: if (!wanted || asked in mine.sorted) null else failing { mine.sorted[asked] = claude.sort(typed, past, at) }
            mine.sorting -= typed to day
            if (!wanted || mine !== estimates) return@launch
            if (why == null) place(typed, day, mine.sorted.getValue(asked))
            else rows = rows.map { if (it.sorts(typed, day)) it.copy(failure = why) else it }
        }
    }

    private fun Row.sorts(typed: String, day: LocalDate) = waiting && asked == day && words == typed

    /** The rows of [typed] become what [sorted], asked on [day], says: past meals with the diary's figures, and one row for all there is to estimate, where the first of it stood. */
    private fun place(typed: String, day: LocalDate, sorted: Sorted) {
        val foods = sorted.parts.filterIsInstance<Said.Food>()
        // With nothing else in them his words go as he typed them.
        val estimated = if (foods.size == sorted.parts.size) typed else foods.joinToString(", ") { it.words }
        var placed = false
        rows = rows.flatMap { row ->
            if (!row.sorts(typed, day)) return@flatMap listOf(row)
            placed = true
            sorted.parts.flatMap { said ->
                when (said) {
                    is Said.Eaten -> said.meals.flatMap { eaten(offered(it, day), said.otherAmount) }
                    is Said.NotFound -> listOf(Row(++lastId, said.words, failure = MealFailure.NotFound))
                    is Said.Food -> if (said === foods.first()) listOf(Row(++lastId, estimated)) else emptyList()
                    is Said.Other -> emptyList()
                }
            }.map { it.copy(mealtime = sorted.mealtime) }
        }
        if (!placed) return
        leaveGone()
        if (foods.isNotEmpty()) estimate(estimated)
    }

    /** The foods of a past meal as rows, with the diary's figures, or in [otherAmount], with none until he says how much. */
    private fun eaten(offered: Offered, otherAmount: Boolean): List<Row> {
        val part = Part(offered.meal.name, offered.meal.ingredients.size)
        return offered.meal.ingredients.map { food ->
            val row = Row(++lastId, offered.meal.words, food, from = offered.from, part = part)
            if (!otherAmount) row
            else row.copy(food = null, failure = MealFailure.NoAmount, product = food.exact.run { Product(food.name, food.amount, food.unit, serving = null, listOf(calories, carbs, protein, fat), food.others, food.known) })
        }
    }

    /** Every row waiting for [typed] gets the answer: one estimate for the same words. */
    private fun estimate(typed: String) {
        val mine = estimates
        mine.paid[typed]?.let { return answered(typed, it) }
        if (!mine.asked.add(typed)) return
        scope.launch {
            val why = failing { mine.paid[typed] = link.estimate(typed) }
            mine.asked -= typed
            if (mine !== estimates) return@launch
            if (why == null) answered(typed, mine.paid.getValue(typed))
            else rows = rows.map { if (it.waiting && it.asked == null && it.words == typed) it.copy(failure = why) else it }
        }
    }

    private fun answered(typed: String, meal: Meal) {
        rows = rows.flatMap { row -> if (row.waiting && row.asked == null && row.words == typed) meal.ingredients.map { Row(++lastId, typed, it, from = "Estimated", mealtime = row.mealtime) } else listOf(row) }
        leaveGone()
    }

    /** The row he was looking at is others now. */
    private fun leaveGone() {
        (stage as? Stage.Fix)?.let { at -> if (rows.none { it.id == at.id }) stage = Stage.Table }
    }

    /** He tapped [offered]: its foods are rows, with their own figures. */
    fun add(offered: Offered) {
        // The list is gone after the first of two quick taps.
        if (attempt != null || !adding && rows.isNotEmpty()) return
        put(eaten(offered, otherAmount = false))
        leaveBox()
    }

    /** Enter figures: an empty row's panel, with his words as the name. */
    fun enterFigures() {
        if (!adding) return
        stage = Stage.New(words.trim())
        leaveBox()
    }

    fun fix(id: Int) {
        if (attempt == null && stage == Stage.Table) stage = Stage.Fix(id)
    }

    /** Done on a row's panel, or on an empty one, with [food] as he left it. A second tap finds the panel gone and does nothing. */
    fun done(food: Ingredient) {
        when (val s = stage) {
            is Stage.New -> put(listOf(Row(++lastId, food = food)))
            is Stage.Fix -> rows = rows.map { r ->
                // Other figures, for an amount, than it came with are his own.
                val had = r.food ?: r.product?.basis
                val his = had == null || (if (had.amount > 0) had.scaled(food.amount) else had).macros != food.macros
                // Words that point at another meal, or may, are not this one's: they would find it for that meal tomorrow.
                if (r.id != s.id) r else r.copy(words = if (r.failure == MealFailure.NotFound || r.asked != null) "" else r.words, food = food, failure = null, asked = null, from = if (his) "" else r.from, part = r.part?.takeIf { food.name == r.name })
            }
            Stage.Table -> return
        }
        stage = Stage.Table
    }

    fun remove() {
        val at = stage as? Stage.Fix ?: return
        rows = rows.filter { it.id != at.id }
        if (rows.isEmpty()) {
            called = ""
            reopened = null
        }
        stage = Stage.Table
    }

    /**
     * He approved the figures: the meal is saved in SparkyFitness, and once it is, [use] gets what Carbs, now [carbs], is to hold.
     * With no [use], when he has left the meal by then, which [here] tells, or opened the panel afresh, it is [saved] on show instead.
     * A try again looks in the diary first, and [use] then waits, as after a slow save, until it is known that nothing was recorded since the first.
     */
    fun save(carbs: String, here: () -> Boolean, use: ((Int) -> Unit)?) {
        val before = attempt
        if (asking != null || stage != Stage.Table || !saves(carbs)) return
        val now = before?.copy(failed = null) ?: Attempt(meal ?: return, mealtime, nowMs(), carbs)
        attempt = now
        asking = Asking.Saving
        // Not by [nowMs], which stands still while the app is away.
        val tapped = SystemClock.elapsedRealtime()
        scope.launch {
            val why = failing { if (before == null || !link.saved(now.meal, now.at)) link.save(now.meal, now.at, now.mealtime) }
            val a = attempt ?: return@launch
            when {
                why != null -> { asking = null; attempt = a.copy(failed = why) }
                use == null || a.left || !here() || total(carbs) == null -> say(a, here)
                // Its answer to the tap itself: no time for a bolus in between.
                before == null && SystemClock.elapsedRealtime() - tapped < AT_ONCE_MS -> {
                    asking = null
                    reset()
                    fill(landed(a), carbs, use)
                }
                else -> say(a, here) { meal -> total(meal, carbs)?.let { fill(meal, carbs, use) } }
            }
        }
    }

    /** SparkyFitness has [a], whose carbs he has not used yet. */
    private fun landed(a: Attempt) = Saved(a.meal, a.mealtime, a.at).also { unused = unused + it }

    /** SparkyFitness has [a]: once it is known whether its carbs can still be used, [use] gets it if they can, or it is on show. Saving stands until then. */
    private fun say(a: Attempt, here: () -> Boolean, use: ((Saved) -> Unit)? = null) {
        val meal = landed(a)
        asking = Asking.Saving
        check {
            asking = null
            // He can have left it, or typed other Carbs, while it was asked.
            val left = attempt?.left != false
            reset()
            if (use != null && !left && here() && offers(meal)) return@check use(meal)
            saved = meal
            said = here()
        }
    }

    /**
     * One step back, and from the meal itself [leave], for the panel it came from, where its rows wait. A save is not gone back on.
     * From one that failed, another meal starts once SparkyFitness has said it does not have this one. When it does not answer, he leaves,
     * and the meal is still to be seen through. [here] tells whether he still looks at it.
     */
    fun back(here: () -> Boolean, leave: () -> Unit) {
        when {
            saving -> Unit
            asking == Asking.Looking -> { stopLooking(); leave() }
            attempt?.failed != null -> look(here, leave)
            stage != Stage.Table -> stage = Stage.Table
            adding -> leaveBox()
            else -> leave()
        }
    }

    private fun look(here: () -> Boolean, leave: () -> Unit) {
        val a = attempt ?: return
        val n = ++looks
        asking = Asking.Looking
        scope.launch {
            var has = false
            val why = failing { has = link.saved(a.meal, a.at) }
            if (n != looks) return@launch
            asking = null
            when {
                has -> say(a, here)
                // Closed meanwhile, which does not lose it.
                !here() -> Unit
                why != null -> { attempt = a.copy(failed = why); leave() }
                else -> reset()
            }
        }
    }

    private fun stopLooking() {
        looks++
        asking = null
    }

    private fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone())

    private suspend fun failing(request: suspend () -> Unit): MealFailure? = try {
        request()
        null
    } catch (e: MealException) {
        e.failure
    }

    companion object {
        /** Carbs takes three digits. */
        const val MAX_GRAMS = 999
        /** How long a meal he left, and the carbs of a saved one, are kept for him. */
        private const val KEPT_MS = 2 * 3_600_000L
        /** How soon SparkyFitness has to have a meal for its carbs to be used with no look at what was recorded. */
        private const val AT_ONCE_MS = 60_000L
        private const val SAVED_FOOD = "Saved food"

        /** A barcode's digits and nothing else: EAN-8, UPC-A, EAN-13 or GTIN-14. Any other number is words. */
        private val BARCODE = Regex("[0-9]{8}|[0-9]{12,14}")

        /** What makes two meals the same to him. */
        private fun key(meal: Meal): Pair<String, Macros> = meal.name.lowercase() to meal.total

        /** Within 2 hours of each other on the clock, also around midnight. */
        private fun near(a: LocalTime, b: LocalTime) = abs(ChronoUnit.MINUTES.between(a, b)).let { minOf(it, 24 * 60 - it) } <= 120

        private fun wordsOf(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

        /** Whether every word [typed] starts one of the words of [texts]. */
        private fun has(typed: List<String>, texts: List<String>): Boolean {
            val all = texts.flatMap(::wordsOf)
            return typed.all { t -> all.any { it.startsWith(t) } }
        }

        /** "Lunch yesterday", "Dinner Monday" or "Breakfast Mar 3", and the words he described it with, since the model may have named it otherwise. */
        private fun offered(past: PastMeal, today: LocalDate): Offered {
            val day = when (val ago = today.toEpochDay() - past.day.toEpochDay()) {
                0L -> "today"
                1L -> "yesterday"
                in 2L..6L -> past.day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
                else -> DAY.format(past.day)
            }
            val type = Mealtime.entries.find { it.type == past.type }?.name ?: past.type
            val at = "$type $day".trim().replaceFirstChar(Char::uppercase)
            val words = past.meal.words
            return Offered(past.meal, if (words.isBlank() || words.equals(past.meal.name, ignoreCase = true)) at else "$at · $words", at)
        }

        private val DAY = DateTimeFormatter.ofPattern("MMM d", Locale.US)
    }
}
