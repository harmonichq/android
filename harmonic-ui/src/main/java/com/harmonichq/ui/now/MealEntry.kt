package com.harmonichq.ui.now

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.harmonichq.meals.Countable
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Library
import com.harmonichq.meals.Listed
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.MealLine
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Product
import com.harmonichq.meals.Recipe
import com.harmonichq.meals.Recipes
import com.harmonichq.meals.Said
import com.harmonichq.meals.Sorted
import com.harmonichq.meals.Source
import com.harmonichq.meals.SparkyFitness
import com.harmonichq.meals.counted
import com.harmonichq.meals.several
import com.harmonichq.ui.meals.ClaudeAccount
import com.harmonichq.ui.meals.ClaudeLink
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.meals.BarcodeScanner
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.meals.Scan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import com.harmonichq.meals.Looked

/**
 * Meal (#419), opened from Now, Bolus and Log carbs: the foods he puts together, each something he has eaten before, some of a recipe of his, words
 * SparkyFitness estimates, a product by its barcode or his own figures, and his approval of all of them. The order is fixed: no food gives carbs to anyone; [save] saves the
 * meal in SparkyFitness, and once it is saved, or the save failed and he taps for them, are its carbs handed on, to Bolus or Log carbs. It has no way to the pump.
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
    /** What it shows. */
    sealed interface Stage {
        /** The meal, the box he types in, or with no meal begun the box over what he may have again. */
        data object Table : Stage
        /** All he cooked this week. */
        data object Cooked : Stage
        /** The meal's own name, to change. */
        data object Name : Stage
        /** The ingredients of a food that has several, and how much of it he has: one of [PARTS], or another he is [typing]. */
        data class Parts(val id: Int, val typing: Boolean = false) : Stage
        /** The figures of one row, or of one ingredient of it. One he has just added [asks] for its amount. */
        data class Fix(val id: Int, val asks: Boolean = false) : Stage
        /** The dishes that fit the words of the row [id], to choose from. */
        data class Which(val id: Int) : Stage
        /** An empty row, for figures of his own. */
        data class New(val name: String) : Stage

        /**
         * How much of [what] he has: of the row with the id [row], or with none of a recipe he has not added. It [adds] that, or changes what he had.
         * He picks one of [choices], or is [typing] another. [from] is where Back goes.
         */
        data class HowMuch(val what: Countable, val row: Int? = null, val adds: Boolean = true, val typing: Boolean = false, val from: Stage = Table) : Stage {
            val choices get() = if (what.counts == Ingredient.RECIPE) SHARES else COUNTS
        }
    }

    /** What he typed and added at once. By its [id], since he can add the same words twice. */
    data class Sentence(val id: Int, val text: String)

    /** Where a row's figures are from. */
    sealed interface From {
        data object Estimated : From
        data object Scanned : From
        data object SavedFood : From
        /** A past meal of [day], [id] in his diary. */
        data class Eaten(val day: String, val id: String) : From
        data class Cooked(val day: String) : From
        /** The food database [name] lists it (#456). */
        data class Database(val name: String) : From
        /** Claude's estimate from the web, by these [sources] (#456). */
        data class Web(val sources: List<Source>) : From
    }

    /**
     * One food of the meal. With no [food] it has no figures: SparkyFitness is still estimating [words] or looking up [barcode], or
     * [failure] says why it did not. Of a [product] it found, [failure] is what is not listed, and he fills that in. A food of a past meal
     * in an amount that cannot be worked out is one too. With [asked], the day he asked on, Claude has yet to say what the words are.
     * [mealtime] is the one his words named. [sentence] is the one it came from, which it keeps whatever becomes of it, and [pointed] says that its words
     * point at a meal that was not found, which he had estimated.
     * [then] is how much he had of it in the past meal.
     * New food, of the restaurant or maker [brand] if he named one, goes to SparkyFitness as [ask], or as his [words] when they are all there is to it, and is one row, named as he [called] it. An estimate of
     * several ingredients has them in [parts], each a row of its own, and [food] is all of them. They are for his [share] of it.
     * One of a [brand] that Claude sorted out [looks], to Claude and the web in SparkyFitness's place (#456). The food databases are searched for [item], its plain name on the menu.
     * When his words fit several dishes it has no figures until he says [which] (#471).
     * [from] is where the figures are from, and [part] the past meal it came with. Of a [recipe] he has [count], or has yet to say how much. A product is counted once, and is then a food like any other.
     * [past] is the past meal's id in his diary and [estimate] what the model said, whatever he changed since: for the record alone (#453).
     */
    data class Row(
        val id: Int, val words: String = "", val food: Ingredient? = null, val failure: MealFailure? = null, val from: From? = null, val part: Part? = null, val barcode: String = "", val product: Product? = null,
        val asked: LocalDate? = null, val mealtime: Mealtime? = null, val sentence: Sentence? = null, val pointed: Boolean = false, val then: Double? = null, val recipe: Recipe? = null, val count: Double? = null,
        val ask: String = words, val called: String = words, val brand: String? = null, val looks: Boolean = false, val item: String = called, val parts: List<Row> = emptyList(), val share: Double = 1.0,
        val past: String? = null, val estimate: Meal? = null, val which: Looked.Which? = null,
    ) {
        val name get() = food?.name ?: product?.name ?: recipe?.name ?: if (barcode.isEmpty()) called else "Barcode $barcode"
        /** It has only a barcode, or words that point at another meal, or may: none is a food's name. */
        val unnamed get() = food == null && product == null && (barcode.isNotEmpty() || asked != null || pointed || failure == MealFailure.NotFound)
        val waiting get() = food == null && failure == null && which == null
        /** It waits for an answer about his words, which stand over it on Meal: it is not drawn. */
        val awaited get() = waiting && sentence != null
        /** Asking again could bring its figures. */
        val again get() = failure != null && product == null && recipe == null && failure != MealFailure.NotFound && failure != MealFailure.NothingFound
        /** Its words point at a meal that was not found, or may point at one since Claude has not said, or could not be looked up, and can be estimated all the same. */
        val estimable get() = failure == MealFailure.NotFound && barcode.isEmpty() || failure != null && (asked != null || looks)
        /** What a count says how much of: a recipe, and a product until he has said. */
        val counted: Countable? get() = recipe ?: product?.takeIf { food == null && it.lacks == null }
        /** This food, made of these [parts], and no estimate once each of them has his own figures. The amount of the last one left is not the food's. */
        fun of(parts: List<Row>) = copy(parts = parts, from = from.takeIf { parts.any { it.from != null } }, food = Meal(name, parts.map { it.food!! }).asOne(name).copy(portion = ""))

        /** As the record has it, with its figures. */
        fun recorded(): MealLine.Food {
            val now = parts.ifEmpty { listOf(this) }.map { it.food!!.macros }
            return MealLine.Food(
                food!!,
                when (from) {
                    From.Estimated -> MealLine.Food.ESTIMATE
                    From.Scanned -> MealLine.Food.BARCODE
                    From.SavedFood -> MealLine.Food.SAVED_FOOD
                    is From.Eaten -> MealLine.Food.PAST_MEAL
                    is From.Cooked -> MealLine.Food.RECIPE
                    is From.Database -> MealLine.Food.DATABASE
                    is From.Web -> MealLine.Food.WEB
                    null -> MealLine.Food.OWN
                },
                barcode.ifEmpty { null }, recipe?.name, past, parts.map { it.recorded() }.ifEmpty { null },
                estimate?.ingredients?.takeIf { said -> said.map { it.macros } != now }?.map { MealLine.Food(it, MealLine.Food.ESTIMATE) },
            )
        }

        /** [share] of the whole: every ingredient goes with it, one he corrected too. */
        fun had(share: Double) = if (share == this.share) this else copy(share = share).of(parts.map { it.copy(food = it.food!! * (share / this.share)) })
    }

    /** [row] was [at] this place in the rows of [mine]. */
    class Removed(val row: Row, internal val at: Int, internal val mine: Draft)

    /** A past meal among the rows: its [name] stands for its foods while all [size] of them do. */
    class Part(val name: String, val size: Int)

    /**
     * The save of [meal] as his [mealtime], eaten at [at], approved at [savedMs] with [carbs] in Carbs. He gave that time himself if it was [earlier], and it is of a past [day] if he opened Meal there. Its figures stay as they were, and it stays at hand until
     * SparkyFitness has said whether it has it. Once it has [failed] nobody knows.
     * [left] is one from before the panel was opened, whose carbs may be dosed by now, or from before he changed Carbs: it is only seen through.
     * [id] is Harmonic's own, for the record (#453). [his] is the meal he had open when the watch saved this one. [unsaved] is the meal for its carbs, which he can use once it has failed.
     */
    data class Attempt(val meal: Meal, val mealtime: Mealtime, val at: Long, val savedMs: Long, val carbs: String, val earlier: Boolean = false, val day: LocalDate? = null, val failed: MealFailure? = null, val left: Boolean = false, val his: Draft? = null, val unsaved: Saved? = null, val id: String = UUID.randomUUID().toString())

    /** A meal SparkyFitness has, which he ate at [at], on [day] of his diary, and approved at [savedMs], or one whose save failed, until it is [inDiary]. The carbs of one of a [past] day are never his to use. [id] is its [Attempt]'s. */
    class Saved(val id: String, val meal: Meal, val mealtime: Mealtime, val at: Long, val savedMs: Long, val day: LocalDate, val past: Boolean, inDiary: Boolean = true) {
        var inDiary by mutableStateOf(inDiary)
        val grams get() = meal.total.carbs
    }

    /** What SparkyFitness is asked about [attempt]. */
    enum class Asking { Saving, Looking }

    /** The saved [meals] whose carbs, [grams] in all, were put in Carbs. */
    class Used(val meals: List<Saved>) {
        val name get() = (if (meals.all { it.inDiary }) "" else "Not in your diary · ") + meals.joinToString(", ") { it.meal.name }
        val grams = meals.sumOf { it.grams }
    }

    /** What he can add with no estimate: its [name], and [under] that when or how often he had it. No carbs: he picks by what it is. */
    sealed interface Offered {
        val name: String
        val under: String

        /** [meals] he has eaten, all of them added at once, or a food of his. */
        data class Eaten(override val name: String, override val under: String, val meals: List<Pair<Meal, From>>) : Offered
        /** A recipe, of which he then says how much. */
        data class Cooked(val recipe: Recipe, override val under: String) : Offered {
            override val name get() = recipe.name
        }
    }

    /**
     * A meal at hand, until it is saved: its [rows], the name he [called] it and the mealtime he [picked]. An answer still to come is for the one that asked.
     * It is of now, or of the past [day] he opened Meal on.
     */
    class Draft(day: LocalDate? = null, val spoken: Boolean = false) {
        var day by mutableStateOf(day)
        /** When he ate it, once he has said. */
        var ate by mutableStateOf<Long?>(null)
        var rows by mutableStateOf<List<Row>>(emptyList())
        var called by mutableStateOf("")
        var picked by mutableStateOf<Mealtime?>(null)
        /** [picked] is what a spoken meal was worked out with, and not his pick. */
        var settled = false
        /** The foods of a past meal that a sentence, by its id, left out or swapped for others. */
        var leftOut by mutableStateOf<Map<Int, List<String>>>(emptyMap())
        /** When he added the first food. */
        var startedMs = 0L
        /** The rows Eat again gave it: with nothing changed since, it does not take the place of a meal that waits. */
        var again: List<Row>? = null
        /** Its carbs may have been used after a save that failed: they are not offered once it is saved. */
        var spent by mutableStateOf(false)

        /** The answers for this meal, by the words they are for: the estimates, with the restaurant or maker too, and what Claude [sorted]. Those asked for and not yet answered, and those paid for. */
        val asked = mutableSetOf<Pair<String, String?>>()
        val paid = mutableMapOf<Pair<String, String?>, Meal>()
        /** The same for the dishes looked up. */
        val looking = mutableSetOf<Pair<String, String?>>()
        val looked = mutableMapOf<Pair<String, String?>, Looked>()
        val sorting = mutableSetOf<Pair<String, LocalDate>>()
        val sorted = mutableMapOf<Asked, Sorted>()

        /** His own name for it, or one made from the foods that have figures; null while none has. */
        val name: String? get() = called.trim().ifEmpty { null } ?: made

        /** As it stands, or null while there is none or a row has no figures: what he does not know is never 0 g. */
        val meal: Meal? get() = name?.takeIf { rows.isNotEmpty() && rows.all { it.food != null } }?.let { n ->
            Meal(n, rows.map { it.food!! }, rows.map { it.words }.filter(String::isNotBlank).distinct().joinToString(", ").take(SparkyFitness.MAX_DESCRIPTION))
        }

        /** The rows as they stand on Meal: a food with no figures yet is first when a sentence gave it, so that he sees it. */
        val listed get() = ordered.filterNot { it.awaited }
        val ordered get() = rows.sortedBy { it.food != null || it.sentence == null }

        private val made: String? get() {
            val whole = rows.mapNotNull { it.part }.distinct().filter { p -> rows.count { it.part === p } == p.size }
            return rows.filter { it.food != null }.map { r -> r.part?.takeIf { it in whole }?.name ?: r.name }.distinctBy(String::lowercase).listed()
        }
    }

    var stage by mutableStateOf<Stage>(Stage.Table)
        private set
    /** He is in the box: what matches his words stands under it, and not the rows. */
    var adding by mutableStateOf(false)
        private set
    /** The sentence he is changing in the box. Whatever he adds from there takes the place of all it gave. */
    var editing by mutableStateOf<Sentence?>(null)
        private set
    var words by mutableStateOf("")
        private set
    /** What he had typed and not added when he tapped Edit. It is back in the box once he is done with the sentence. */
    private var aside = ""
    private var draft by mutableStateOf(Draft())
    val rows get() = draft.rows
    /** The food he swiped off the meal last, while Undo still brings it back. */
    var removed by mutableStateOf<Removed?>(null)
        private set
    /**
     * The meals he left before Save: at most one typed, and one [Draft.spoken] into the watch (#430). A typed one waits while he looks for another, and is
     * gone once he adds anything to another typed one. A spoken one is gone once he speaks another.
     */
    private var waits by mutableStateOf<List<Draft>>(emptyList())
    /** The one of them that Meal shows: the one he started last. */
    private val left get() = waits.filter { it.rows.isNotEmpty() }.maxByOrNull { it.startedMs }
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
    /** Why his recipes are not here. */
    var recipesFailure by mutableStateOf<MealFailure?>(null)
        private set

    /** What he has eaten, as SparkyFitness last had it, and the foods its last search found. */
    private var past by mutableStateOf<List<PastMeal>>(emptyList())
    private var foods by mutableStateOf<List<Meal>>(emptyList())
    private var recipes by mutableStateOf(Recipes())
    /** All the foods he has saved there, and why they are not here: only Claude is given them. */
    private var library = Library()
    private var libraryFailure: MealFailure? = null
    /** The ids there of all he has eaten in the days [past] has, also of what is not in it for a missing figure. */
    private var eatenFoods = emptySet<String>()
    private var readingLibrary: Job? = null
    private var reading: Job? = null
    private var readingRecipes: Job? = null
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
    /** The saved meals whose carbs Harmonic has neither dosed nor logged, offered or not. */
    private var unspent = emptyList<Saved>()
    /** It is being asked what was recorded since. */
    private var checking by mutableStateOf(false)
    /** Counts what makes an answer still to come worthless: a later question, and a Deliver or Log. */
    private var checks = 0

    /** What Claude was asked: "lunch yesterday" is another meal on another day, or once he has eaten, cooked or saved more. */
    data class Asked(val words: String, val day: LocalDate, val past: List<PastMeal>, val recipes: Recipes, val saved: List<Ingredient>, val brands: List<String>)

    private var lastId = 0
    /** Counts the looks, so that the answer to one he left is not used. */
    private var looks = 0
    /** Counts the times Meal was opened or its meal forgotten, so that a code read before then is not used. */
    private var meals = 0

    /** Whether SparkyFitness is set up. */
    val offered get() = link.account is MealAccount.Connected
    val saving get() = asking == Asking.Saving

    /** The saved meals behind [carbs], as Carbs has them now: none once he has typed another number. */
    fun behind(carbs: String) = used?.takeIf { it.grams.toString() == carbs }

    /** The saved meals whose carbs were put in Carbs, also once he has typed another number there. */
    val filled get() = used?.meals.orEmpty()

    /** The saved meal whose carbs [grams] are, when he types them himself: his diary has them already. */
    fun typed(grams: Int) = unspent.find { it.inDiary && it.grams == grams && recent(it.savedMs) }

    /** The name it is saved under: his own, or made from its foods. */
    val name: String? get() = attempt?.meal?.name ?: draft.name

    /** He taps the name, to change it. */
    fun startNaming() {
        if (attempt == null && stage == Stage.Table) stage = Stage.Name
    }

    /** Done on the name. With none it is made from the foods again. */
    fun rename(name: String) {
        if (attempt == null && stage == Stage.Name) draft.called = name.also { stage = Stage.Table }
    }

    /** Meal was opened from Log carbs, which is for lows (#427). */
    private var forLow by mutableStateOf(false)

    /** The meal of the day it is saved as: his pick, else what his words named, else Blood sugar from Log carbs, else that of the time he ate. */
    val mealtime: Mealtime get() = attempt?.mealtime ?: mealtimeOf(draft, forLow)

    private fun mealtimeOf(d: Draft, forLow: Boolean) = (d.picked ?: d.rows.lastOrNull { it.mealtime != null }?.mealtime ?: Mealtime.BloodSugar.takeIf { forLow })?.takeIf { it in mealtimes } ?: Mealtime.at(local(at(d)).toLocalTime())

    /** When he ate [d]: now, unless he has said. On a past day the clock's time, until he has. */
    private fun at(d: Draft) = d.ate ?: d.day?.let { on(it, local(nowMs()).toLocalTime()) } ?: nowMs()
    private fun on(day: LocalDate, time: LocalTime) = day.atTime(time).atZone(zone()).toInstant().toEpochMilli()
    private val Draft.earlier get() = day != null || ate != null

    /** The past day the meal is of, or null for today. */
    val day: LocalDate? get() = attempt.let { if (it == null) draft.day else it.day }

    /** When he ate it, or null for now. */
    val ate: Long? get() = attempt.let { if (it == null) at(draft).takeIf { draft.earlier } else it.at.takeIf { _ -> it.earlier } }

    /** The time the clock for [ate] opens on. */
    val clock: LocalTime get() = local(at(draft)).toLocalTime()

    /** Whether he can have eaten at [time]: today not later than now. */
    fun canEat(time: LocalTime) = draft.day != null || time <= local(nowMs()).toLocalTime()

    /** He ate at [time]. This very minute is now. */
    fun eat(time: LocalTime) {
        if (attempt != null || !canEat(time)) return
        if (draft.settled) { draft.picked = null; draft.settled = false }
        val now = local(nowMs())
        draft.ate = if (draft.day == null && time == now.toLocalTime().truncatedTo(ChronoUnit.MINUTES)) null else on(draft.day ?: now.toLocalDate(), time)
    }

    /** [day] as he would say it, such as "yesterday". */
    fun said(day: LocalDate) = day(day, local(nowMs()).toLocalDate())

    /** Those he can pick: Blood sugar unless SparkyFitness has said it has no such category. */
    val mealtimes: List<Mealtime> get() = if (link.hasLows == false) Mealtime.entries - Mealtime.BloodSugar else Mealtime.entries

    /** The last save found no category for lows. Nothing was sent, so the meal is still his to change. */
    var noLows by mutableStateOf(false)
        private set

    fun pick(mealtime: Mealtime) {
        if (attempt == null) { draft.picked = mealtime; draft.settled = false }
    }

    /** The meal being saved, or as it stands. */
    val meal: Meal? get() = attempt?.meal ?: draft.meal

    /** What Carbs would hold after [meal], or null when that is more than it takes. */
    fun total(carbs: String): Int? = meal?.let { it.total.carbs + (behind(carbs)?.grams ?: 0) }?.takeIf { it <= MAX_GRAMS }

    /** Whether the carbs of [meal] can be used: known not to be dosed or logged, and less than 2 hours old. One already in Carbs is never [free]. */
    fun offers(meal: Saved) = meal in free && recent(meal.at) && connected()

    /** Whether they may be, once it is known what was recorded since. */
    fun mayOffer(meal: Saved) = checking && meal in unused && recent(meal.at) && connected()

    /** The saved meals whose carbs he did not use, for the head of the list: only while no other meal is begun. */
    val waiting: List<Saved> get() = if (rows.isEmpty() && words.isBlank()) unused.filter { it.inDiary && offers(it) } else emptyList()

    /** Not one from later than now either: the clock was set back, and what was recorded since cannot be told by it. */
    private fun recent(ms: Long) = nowMs() - ms in 0 until KEPT_MS

    /** The meal whose save failed, while its carbs can be used all the same, or may be. */
    val unsaved: Saved? get() = attempt?.unsaved?.takeIf { asking == null && (offers(it) || mayOffer(it)) }

    /** Whether the carbs of the meal at hand may have been used already. */
    val spent get() = draft.spent

    /** Whether [save] has something to do with [carbs] in Carbs. One he [Attempt.left] puts nothing there. */
    fun saves(carbs: String) = attempt?.left == true || total(carbs) != null && rows.size <= SparkyFitness.MAX_FOODS

    /** The meal he left before Save: its name, when he started it, and the past day it is of. */
    val unfinished: Triple<String, Long, LocalDate?>? get() = left?.let { d -> Triple(d.name ?: d.rows.first().name, d.startedMs, d.day) }

    val listed get() = draft.listed

    /** The food that keeps the meal from having its carbs: one he has to fix, before one still to be answered. */
    val lacking: Row? get() = draft.ordered.run { find { it.failure != null || it.which != null } ?: find { it.waiting } }

    /** The sentences his rows came from, in their order. */
    val sentences get() = rows.mapNotNull { it.sentence }.distinct()

    /** What is being done, and [under] it what to know about that. */
    data class Work(val words: String, val under: String? = null)

    /** What [sentence] waits for, none when all of it is answered. It names the foods estimated only beside others, and those looked up always. */
    fun work(sentence: Sentence): List<Work> {
        val awaited = rows.filter { it.awaited && it.sentence == sentence }
        if (awaited.any { it.asked != null }) return listOf(Work("Looking in your diary…"))
        val (looked, estimated) = awaited.partition { it.looks }
        fun List<Row>.names() = joinToString(", ") { it.name.within() }
        return listOfNotNull(
            if (looked.isEmpty()) null else Work("Looking up ${looked.names()} on the web…", "Only the first time. Can take a few minutes."),
            if (estimated.isEmpty()) null else Work(if (looked.isEmpty() && rows.none { it.food != null }) "Estimating…" else "Estimating ${estimated.names()}…"),
        )
    }

    /** The row [id], or the ingredient of one. */
    fun row(id: Int): Row? = rows.find { it.id == id } ?: rows.flatMap { it.parts }.find { it.id == id }

    /** The food that [id] is an ingredient of. */
    private fun whole(id: Int): Row? = rows.find { r -> r.parts.any { it.id == id } }

    /** What his sentences left out of a past meal or swapped for others, by name. */
    val leftOut get() = sentences.flatMap { draft.leftOut[it.id].orEmpty() }

    /** His recipes of the last 7 days, the last entered first. */
    val cooked: List<Offered.Cooked> by derivedStateOf {
        val today = local(openedMs).toLocalDate()
        recipes.whole.sortedByDescending { it.entered }.filter { today.toEpochDay() - local(it.entered.toEpochMilli()).toLocalDate().toEpochDay() in 0 until 7 }
            .map { Offered.Cooked(it, cookedOn(it).replaceFirstChar(Char::uppercase) + if (it.servings == 1.0) "" else ", ${counted(it.servings, it.counts)}") }
    }

    /** The day he entered [recipe], as he would say it [today], such as "yesterday". */
    fun cookedOn(recipe: Recipe, today: LocalDate = local(openedMs).toLocalDate()) = day(local(recipe.entered.toEpochMilli()).toLocalDate(), today)

    /**
     * What he may have again as his [mealtime], from what the diary has as that and nothing else: all he had then yesterday, unless some of it is missing,
     * then what he has most often of the last [LATELY] times, then last. For lows he had one thing or another, so there is no "all he had" of a day.
     */
    val again: List<Offered.Eaten> by derivedStateOf {
        val today = local(openedMs).toLocalDate()
        val those = past.filter { mealtime.has(it.type) }
        // One that is saved is on the page already, where a tap does not save it again.
        val kept = waiting.map { key(it.meal) }
        // The same dish today is the last one he ate.
        val sooner = kept + those.filter { it.day == today }.map { key(it.meal) }
        val yesterday = if (mealtime == Mealtime.BloodSugar) emptyList() else those.filter { it.day == today.minusDays(1) }.takeIf { m -> m.none { it.partly } && m.singleOrNull()?.let { key(it.meal) in sooner } != true }.orEmpty()
        val here = kept + listOfNotNull(yesterday.singleOrNull()).map { key(it.meal) }
        val lately = those.map { it.day }.distinct().take(LATELY)
        val often = those.filter { key(it.meal) !in here }.groupBy { key(it.meal) }.values
            .map { same -> same.first() to same.map { it.day }.distinct().count { it in lately } }.sortedByDescending { it.second }
            .map { (last, times) -> Offered.Eaten(last.meal.name, if (times > 1) "$times of your last ${lately.size}" + (if (mealtime == Mealtime.BloodSugar) "" else " ${several(mealtime.name.lowercase())}") else if (mealtime == Mealtime.BloodSugar) day(last.day, today).replaceFirstChar(Char::uppercase) else last.at(today), listOf(last.meal to last.from(today))) }
        (listOfNotNull(yesterday.takeIf { it.isNotEmpty() }?.let { whole(it, today) }) + often).take(AGAIN)
    }

    /** All he had at one mealtime yesterday, over its foods. */
    private fun whole(meals: List<PastMeal>, today: LocalDate) =
        Offered.Eaten("Yesterday’s ${meals.first().word}", meals.flatMap { m -> m.meal.ingredients.map { it.name } }.listed().orEmpty(), meals.map { it.meal to it.from(today) })

    /**
     * What has all the words he types, one line for the same meal: his recipes, then what he has eaten, first what he ate most often around this time of day,
     * then the last eaten, and his foods. A meal has them in its name, its ingredients, the words he once described it with, or when he
     * ate it ("lunch yesterday"), and the line says which. Yesterday's are there by their mealtime, whole, where that and their foods have the words.
     */
    val matches: List<Offered> by derivedStateOf {
        val typed = wordsOf(words)
        if (typed.isEmpty()) return@derivedStateOf emptyList()
        val now = local(openedMs)
        val today = now.toLocalDate()
        val made = recipes.whole.sortedByDescending { it.entered }.map { Offered.Cooked(it, "Cooked ${cookedOn(it)}") }.filter { o -> has(typed, listOf(o.name, o.under) + o.recipe.foods.map { it.name }) }
        // The same dish today is the last one he ate.
        val todays = past.filter { it.day == today }.map { key(it.meal) }.toSet()
        val yesterday = past.filter { it.day == today.minusDays(1) }.groupBy { it.type }.values.filter { m -> m.none { it.partly } && m.singleOrNull()?.let { key(it.meal) in todays } != true }.map { it to whole(it, today) }.filter { (_, o) -> has(typed, listOf(o.name, o.under)) }
        val there = yesterday.mapNotNull { (meals, _) -> meals.singleOrNull() }.map { key(it.meal) }
        val often = past.filter { it.time?.let { t -> near(t, now.toLocalTime()) } == true }.groupingBy { key(it.meal) }.eachCount()
        val eaten = past.filter { key(it.meal) !in there }.mapNotNull { p -> p.having(typed, today)?.let { p to Offered.Eaten(p.meal.name, it, listOf(p.meal to p.from(today))) } }
            .distinctBy { (p, _) -> key(p.meal) }.sortedByDescending { (p, _) -> often[key(p.meal)] ?: 0 }.map { it.second }
        val names = eaten.map { it.name.lowercase() }.toSet()
        val others = foods.filter { it.name.lowercase() !in names && has(typed, listOfNotNull(it.name, it.ingredients.first().brand)) }.distinctBy { Triple(it.name.lowercase(), it.ingredients.first().portion, it.total.carbs) }.map { Offered.Eaten(it.name, "${if (it.ingredients.first().estimated) "Saved estimate" else "Saved food"}, ${it.ingredients.first().portion}", listOf(it to From.SavedFood)) }
        made + yesterday.map { it.second } + eaten + others
    }

    /** The panel opens afresh, with nothing of a meal in Carbs. One whose save was tried is seen through first, and one he left is still there. */
    fun clear() {
        used = null
        removed = null
        if (asking == Asking.Looking) stopLooking()
        if (said) saved = null
        stage = Stage.Table
        aside = ""
        leaveBox()
        attempt = attempt?.copy(left = true)
        meals++
        if (attempt != null) return
        when {
            rows.isEmpty() -> emptied()
            left != null && rows == draft.again && draft.ate == null && draft.picked == null && draft.called.isEmpty() -> draft = Draft(opened)
            else -> setAside()
        }
    }

    /** He left the meal at hand: it waits, and he may start another. */
    private fun setAside() {
        wait(draft)
        draft = Draft(opened)
    }

    /** [mine] waits, in place of one of its kind, unless he started that one later: he spoke again while this one was open. */
    private fun wait(mine: Draft) {
        val other = waits.find { it.spoken == mine.spoken }
        if (other != null && other.startedMs > mine.startedMs) return forget(mine)
        other?.let(::forget)
        waits = waits + mine
    }

    /** With no food left in the meal at hand, what he adds next is another meal: typed, of the day Meal was opened on, with nothing he said of this one. */
    private fun emptied() {
        if (rows.isEmpty()) draft = Draft(opened)
    }

    /** An answer still to come has no row to go to, nothing more is asked for it, and the watch sees by this that it is gone. */
    private fun forget(mine: Draft) {
        mine.rows = emptyList()
        waits = waits - mine
    }

    /** The past day Meal was opened on. */
    private var opened: LocalDate? = null

    /** Meal is opened with [carbs] in Carbs, or on Food for a past [day]. Others than he approved the meal with are his own, and stand. */
    fun open(carbs: String, forLow: Boolean = false, day: LocalDate? = null) {
        this.forLow = forLow
        opened = day
        if (rows.isEmpty()) draft.day = day
        noLows = false
        link.lookForLows()
        attempt = attempt?.let { if (it.carbs == carbs) it else it.copy(left = true) }
        waits.filter { nowMs() - it.startedMs >= KEPT_MS }.forEach(::forget)
        if (saved != null) said = true
        openedMs = nowMs()
        check()
        scannerNotReady = false
        // A food or a recipe may have changed since they were last read.
        foods = emptyList()
        recipes = Recipes()
        read()
    }

    /** Reads what he has eaten, his recipes and the foods he has saved, each whether or not the others can be read. */
    fun read() {
        readPast()
        readRecipes()
        readLibrary()
    }

    private fun readLibrary() {
        if (claude.account !is ClaudeAccount.Connected || readingLibrary?.isActive == true) return
        readingLibrary = scope.launch {
            var read = Library()
            libraryFailure = failing { read = link.library() }
            library = read
        }
    }

    /** Waits for the foods he has saved, which are read again when they were not. [libraryFailure] says whether they were. */
    private suspend fun libraryRead() {
        // Not read either when his key was not known yet.
        if (libraryFailure != null || readingLibrary == null) readLibrary()
        readingLibrary?.join()
    }

    private fun readRecipes() {
        if (readingRecipes?.isActive == true) return
        readingRecipes = scope.launch {
            var read = Recipes()
            recipesFailure = failing { read = link.recipes() }
            recipes = read
        }
    }

    private fun readPast() {
        if (reading?.isActive == true) return
        reading = scope.launch {
            var why: MealFailure? = null
            pastFailure = failing { link.past(nowMs(), past).let { past = it.meals; eatenFoods = it.foods; why = it.failure } } ?: why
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
     * He tapped Bolus, Log carbs or Use on [saved], or on the meal whose save failed, with [carbs] in Carbs: once it is known that nothing was recorded since, [use] gets what Carbs is to hold.
     * Not when he has left it by then, which [here] tells.
     */
    fun use(carbs: String, here: () -> Boolean, use: (Int) -> Unit) {
        val meal = saved ?: unsaved ?: return
        if (checking) return
        check {
            val total = total(meal, carbs)
            if (here() && (saved === meal || unsaved === meal) && offers(meal) && total != null) {
                saved = null
                attempt = attempt?.copy(left = true)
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
        // One in Carbs stays: Deliver and Log ask for it.
        unused = unused.filter { recent(it.at) || it in used?.meals.orEmpty() }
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

    /** [hold], for a Deliver or Log of the carbs of the saved meals [using]. Null when they were used already: the watch and the phone both can. */
    fun take(using: List<Saved>): List<Saved>? {
        if (!unused.containsAll(using) || !unspent.containsAll(using)) return null
        spend(using)
        return hold()
    }

    /** The carbs of [meals] are dosed or logged. */
    fun spend(meals: List<Saved>) { unspent = unspent - meals.toSet() }

    /** The [bolus] with [grams], or the log of them, by [request] is for [meals], [typed] as in [MealLine.Fed]: for the record alone. [entry] is the store's id of what the phone logged. */
    fun fed(meals: List<Saved>, bolus: Boolean, request: String, grams: Int, typed: Boolean = false, entry: Long? = null) =
        meals.forEach { link.record(MealLine.Fed(it.id, nowMs(), if (bolus) MealLine.Fed.BOLUS else MealLine.Fed.CARBS, request, entry, it.grams, grams, typed)) }

    /** The pump did not get the bolus, or the carbs were not logged: [held] can be offered again, and the carbs of [spent] are not used after all. */
    fun release(held: List<Saved>, spent: List<Saved> = emptyList()) {
        unused = held.filter(::unchanged) + unused
        unspent = unspent + spent.filter(::unchanged)
    }

    /** When the carbs of a meal by this name on this day were last changed on Food. */
    private val changed = mutableMapOf<Pair<String, LocalDate>, Long>()

    /** He changes the carbs of the saved meal [name] of [day] on Food, or deletes it (#443): those it was approved with are not offered any more. */
    fun changes(name: String, day: LocalDate) {
        val diary = name.trim() to day
        changed[diary] = nowMs()
        unused = unused.filter { it.diary != diary }
        free = free.filter { it.diary != diary }
        unspent = unspent.filter { it.diary != diary }
    }

    /** How Food knows it. */
    private val Saved.diary get() = SparkyFitness.kept(meal.name) to day

    /** For one that was not [unused] at the change: its bolus or its save was under way. */
    private fun unchanged(meal: Saved) = changed[meal.diary].let { it == null || it < meal.savedMs }

    /** He is back at the meal he left. */
    fun resume() {
        draft = left ?: return
        removed = null
        waits = waits - draft
        leaveBox()
    }

    /** Clear, on the meal he left. */
    fun startOver() {
        left?.let(::forget)
    }

    /** [attempt] is over with nothing saved, and the meal is his to change. Carbs of it that he may have used, or has in Carbs, are not offered with it again. */
    private fun undo() {
        attempt?.unsaved?.let {
            if (it !in unused || it in used?.meals.orEmpty()) draft.spent = true
            else {
                unused = unused - it
                free = free - it
                unspent = unspent - it
            }
        }
        attempt = null
    }

    /** Forgets the meal at hand; the one [used] stays. */
    private fun reset() {
        removed = null
        stage = Stage.Table
        // The watch sees by this that it is finished.
        draft.rows = emptyList()
        draft = Draft(opened)
        attempt = null
        meals++
        leaveBox()
    }

    /** He is in the box. */
    fun enterBox() {
        if (attempt == null && stage == Stage.Table) adding = true
    }

    /** Edit: he is in the box on [sentence]. */
    fun edit(sentence: Sentence) {
        if (attempt != null || stage != Stage.Table || adding) return
        editing = sentence
        aside = words
        words = sentence.text
        adding = true
    }

    private fun leaveBox() {
        adding = false
        editing = null
        words = aside
        aside = ""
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

    /** Opens [scanner]. The code it reads is a row, and words he has not added stay in the box, but for a sentence it takes the place of. Closing it changes nothing. */
    fun scan(scanner: BarcodeScanner) {
        val mine = meals
        scannerNotReady = false
        scanner.scan { scan ->
            // It is for the meal it was opened on, as long as that takes foods.
            if (mine == meals && attempt == null) when (scan) {
                is Scan.Code -> addBarcode(scan.digits, keepsWords = editing == null)
                Scan.Closed -> Unit
                Scan.NotReady -> scannerNotReady = true
            }
        }
    }

    private fun addBarcode(digits: String, keepsWords: Boolean) {
        val row = Row(++lastId, barcode = digits)
        put(listOf(row))
        if (keepsWords) adding = false else leaveBox()
        look(row)
    }

    /**
     * Looks up the barcode of [row], which costs nothing. The answer is for that row alone, while it waits. How much he has of the product nobody knows
     * until he says: it is asked at once if he is still looking at the meal, or at this row, else once he taps the row.
     */
    private fun look(row: Row) {
        val mine = draft
        scope.launch {
            var found: Product? = null
            val why = failing { found = link.product(row.barcode) }
            if (mine.rows.none { it.id == row.id && it.waiting }) return@launch
            val answered = row.copy(failure = why ?: found?.lacks ?: MealFailure.NoAmount, product = found, from = From.Scanned)
            mine.rows = mine.rows.map { if (it.id == row.id) answered else it }
            if (mine === draft && (stage == Stage.Table && !adding || stage == Stage.Fix(row.id))) answered.counted?.let { stage = Stage.HowMuch(it, row.id) }
        }
    }

    /**
     * Add: his words are a row. Claude says which of them is a meal he has eaten before, and SparkyFitness estimates the rest, or all of them
     * with no key for Claude. Each costs him a call of a model, but not for words of this meal already answered, by Claude on the same day and with the same diary.
     * The digits of a barcode are looked up instead.
     */
    fun add() {
        val typed = words.trim()
        if (!adding) return
        if (typed.isEmpty()) return editing?.let(::remove) ?: Unit
        if (BARCODE.matches(typed)) return addBarcode(typed, keepsWords = false)
        val row = sentence(typed)
        put(listOf(row))
        leaveBox()
        ask(draft, row)
    }

    /** Remove, in the box he emptied: all that [sentence] gave is gone. */
    private fun remove(sentence: Sentence) {
        removed = null
        draft.rows = rows.filter { it.sentence != sentence }
        emptied()
        leaveBox()
    }

    private fun sentence(text: String) = Row(++lastId, text, sentence = Sentence(lastId, text)).asking(claude.account is ClaudeAccount.Connected)

    /** [add] for words he spoke into the watch (#430), in a meal of their own, which waits as one he left. */
    fun speak(words: String): Draft {
        link.lookForLows()
        read()
        val row = sentence(words.trim().take(SparkyFitness.MAX_DESCRIPTION))
        return Draft(spoken = true).also {
            it.startedMs = nowMs()
            it.rows = listOf(row)
            // Whatever the clock says, he spoke this one last.
            waits.find(Draft::spoken)?.let(::forget)
            waits = waits + it
            ask(it, row)
        }
    }

    /** [spoken] is worked out: the mealtime his words named, or the clock's, stays its own from now on. */
    fun settleMealtime(spoken: Draft): Mealtime = mealtimeOf(spoken, forLow = false).also { spoken.settled = spoken.picked == null; spoken.picked = it }

    /**
     * [more] are in the meal: at its end, or in place of all that the sentence he is [editing] gave. The first ones of a typed meal end the typed one he left
     * before, unless they come [again] from Food, where he does not see that it waits.
     */
    private fun put(more: List<Row>, again: Boolean = false) {
        removed = null
        if (rows.isEmpty()) {
            if (!again && !draft.spoken) waits.find { !it.spoken }?.let(::forget)
            draft.startedMs = nowMs()
        }
        val old = editing
        draft.rows = if (old == null) rows + more else rows.takeWhile { it.sentence != old } + more + rows.dropWhile { it.sentence != old }.filter { it.sentence != old }
    }

    /** The same words or barcode again, for a row that got no answer. */
    fun retry(id: Int) {
        val at = rows.find { it.id == id && it.again } ?: return
        // He may have taken Claude's key out since.
        val claude = claude.account is ClaudeAccount.Connected
        val row = at.copy(failure = null, looks = at.looks && claude).asking(at.asked != null && claude)
        draft.rows = rows.map { if (it.id == id) row else it }
        stage = Stage.Table
        if (row.barcode.isNotEmpty()) look(row) else ask(draft, row)
    }

    /** Estimate, on a row whose words point at a meal that was not found, or that Claude gave no answer for, or could not look up. Its words are asked about once for each tap. */
    fun estimate() {
        val at = (stage as? Stage.Fix)?.let { s -> rows.find { it.id == s.id && it.estimable } } ?: return
        draft.rows = rows.map { if (it.id == at.id) it.copy(failure = null, asked = null, looks = false, pointed = !it.looks) else it }
        stage = Stage.Table
        estimate(draft, at.ask to at.brand)
    }

    /** This row for Claude, as of now, or for the estimate. */
    private fun Row.asking(claude: Boolean) = copy(asked = if (claude) local(nowMs()).toLocalDate() else null)

    private fun ask(mine: Draft, row: Row) = if (row.asked != null) sort(mine, row.words, row.asked) else if (row.looks) look(mine, row.ask, row.called, row.brand!!, row.item) else estimate(mine, row.ask to row.brand)

    /**
     * Asks Claude what [typed], asked on [day], is, with the meals of his diary, his recipes and the foods he has saved. When one of them was not read it is read again, and when it still is
     * not nothing is asked: what he points at could not be found. Nor is it when its row is gone by then. An answer that fails is not made up for by an estimate.
     */
    private fun sort(mine: Draft, typed: String, day: LocalDate) {
        val at = nowMs()
        if (!mine.sorting.add(typed to day)) return
        scope.launch {
            if (pastFailure != null) readPast()
            if (recipesFailure != null) readRecipes()
            libraryRead()
            reading?.join()
            readingRecipes?.join()
            // A menu would be paid for with each sentence: its dishes go once Claude has found that he names the restaurant, to the look-up (#471).
            val (eaten, others) = library.branded.partition { it.known?.foodId in eatenFoods }
            val asked = Asked(typed, day, past, recipes, library.own + eaten, others.mapNotNull { it.brand }.distinct().sorted())
            val wanted = mine.rows.any { it.sorts(typed, day) }
            val why = pastFailure ?: recipesFailure ?: libraryFailure ?: if (!wanted || asked in mine.sorted) null else failing { mine.sorted[asked] = claude.sort(typed, asked.past, asked.recipes, asked.saved, asked.brands, at) }
            mine.sorting -= typed to day
            if (!wanted) return@launch
            if (why == null) place(mine, typed, day, mine.sorted.getValue(asked))
            else mine.rows = mine.rows.map { if (it.sorts(typed, day)) it.copy(failure = why) else it }
        }
    }

    private fun Row.sorts(typed: String, day: LocalDate) = waiting && asked == day && words == typed

    /**
     * The rows of [typed] become what [sorted], asked on [day], says: past meals with the diary's figures, recipes and the foods he has saved with their own, and one row for each food to
     * estimate, or to look up when he named its restaurant or maker, all of them asked for at once. What he left out or swapped is kept by its name.
     */
    private fun place(mine: Draft, typed: String, day: LocalDate, sorted: Sorted) {
        val foods = sorted.parts.flatMap { part -> if (part is Said.Eaten) part.swaps.map { it.new } else listOf(part) }.filterIsInstance<Said.Food>()
        // With nothing else in them his words are kept as he typed them, and for one food also go so.
        val all = sorted.parts.all { it is Said.Food }
        fun ask(food: Said.Food) = food.ask(if (all && foods.size == 1) typed else food.words)
        val gone = sorted.parts.filterIsInstance<Said.Eaten>().flatMap { part -> part.foods.map { it.first }.filter { food -> food in part.leftOut || part.swaps.any { it.old == food } }.map { it.food.name } }
        fun rowsOf(said: Said): List<Row> = when (said) {
            is Said.Eaten -> {
                val parts = said.meals.associateWith { Part(it.meal.name, it.meal.ingredients.size) }
                said.foods.flatMap { (then, now) ->
                    val swap = said.swaps.find { it.old == then }
                    if (swap != null) rowsOf(swap.new)
                    else if (then in said.leftOut) emptyList()
                    else listOf(eaten(then.meal.meal, then.food, now, then.meal.from(day), parts.getValue(then.meal)))
                }
            }
            is Said.Cooked -> {
                val food = said.count?.let(said.recipe::of)
                listOf(Row(++lastId, food = food, failure = if (food == null) MealFailure.NoAmount else null, from = From.Cooked(cookedOn(said.recipe, day)), recipe = said.recipe, count = said.count))
            }
            is Said.Saved -> {
                val row = Row(++lastId, said.words, said.now, from = From.SavedFood, brand = said.food.brand)
                listOf(if (said.now == null) row.lacking(said.food) else row)
            }
            is Said.NotFound -> listOf(Row(++lastId, said.words, failure = MealFailure.NotFound))
            is Said.Food -> listOf(Row(++lastId, if (all) typed else said.words, ask = ask(said), called = said.name, brand = said.brand, looks = said.brand != null, item = said.item))
            is Said.Other -> emptyList()
        }
        var placed = false
        mine.rows = mine.rows.flatMap { row ->
            if (!row.sorts(typed, day)) return@flatMap listOf(row)
            placed = true
            row.sentence?.let { mine.leftOut += it.id to gone }
            sorted.parts.flatMap(::rowsOf).map { it.copy(mealtime = sorted.mealtime, sentence = row.sentence) }
        }
        if (!placed) return
        // His words can have named no food.
        if (mine === draft) emptied()
        foods.distinctBy { ask(it) to it.brand }.forEach { food -> food.brand.let { if (it != null) look(mine, ask(food), food.name, it, food.item) else estimate(mine, ask(food) to null) } }
    }

    /** The foods of a past meal as rows, with the diary's figures. */
    private fun eaten(meal: Meal, from: From): List<Row> {
        val part = Part(meal.name, meal.ingredients.size)
        return meal.ingredients.map { eaten(meal, it, it, from, part) }
    }

    /** One food of a past [meal], which he had as [then], as he has it [now], or with no figures until he says how much. */
    private fun eaten(meal: Meal, then: Ingredient, now: Ingredient?, from: From, part: Part): Row {
        val row = Row(++lastId, meal.words, now, from = from, part = part, then = then.amount, past = (from as? From.Eaten)?.id)
        return if (now != null) row else row.lacking(then)
    }

    /** This row of [food], with no figures until he says how much. */
    private fun Row.lacking(food: Ingredient) =
        copy(failure = MealFailure.NoAmount, product = food.exact.run { Product(food.name, food.amount, food.unit, serving = null, listOf(calories, carbs, protein, fat), food.others, food.known, estimated = food.estimated) })

    /** Every row waiting for [of], words and the restaurant or maker he named, gets the answer: one estimate for the same. */
    private fun estimate(mine: Draft, of: Pair<String, String?>) {
        mine.paid[of]?.let { return answered(mine, of, it) }
        if (!mine.asked.add(of)) return
        scope.launch {
            val why = failing { mine.paid[of] = link.estimate(of.first, of.second) }
            mine.asked -= of
            if (why == null) answered(mine, of, mine.paid.getValue(of))
            else mine.rows = mine.rows.map { if (it.estimates(of)) it.copy(failure = why) else it }
        }
    }

    private fun Row.estimates(of: Pair<String, String?>) = waiting && asked == null && !looks && ask to brand == of

    /** Every row waiting for [words] of the restaurant or maker [brand], which he calls [name], gets the answer. Claude has the foods he has saved of it, then what the food databases list for the menu's [item], before it looks on the web. Once for the same. */
    private fun look(mine: Draft, words: String, name: String, brand: String, item: String) {
        val of = words to brand
        mine.looked[of]?.let { return found(mine, of, it) }
        if (!mine.looking.add(of)) return
        scope.launch {
            libraryRead()
            // One he has saved would be estimated.
            val why = libraryFailure ?: failing { mine.looked[of] = claude.look(words, name, brand, library.of(brand).map { Listed(it, database = null) } + link.listed("$brand $item")) }
            mine.looking -= of
            if (why == null) found(mine, of, mine.looked.getValue(of))
            else mine.rows = mine.rows.map { if (it.looksUp(of)) it.copy(failure = why) else it }
        }
    }

    private fun Row.looksUp(of: Pair<String, String?>) = waiting && asked == null && looks && ask to brand == of

    private fun found(mine: Draft, of: Pair<String, String?>, looked: Looked) {
        mine.rows = mine.rows.map { row ->
            if (!row.looksUp(of)) row
            else when (looked) {
                is Looked.One -> row.being(looked)
                is Looked.Which -> row.copy(which = looked)
            }
        }
    }

    /** This row, once it is known to be [dish]. */
    private fun Row.being(dish: Looked.One): Row {
        val from = when (dish) {
            is Looked.There -> From.Database(dish.database)
            is Looked.Saved -> From.SavedFood
            is Looked.Web -> From.Web(dish.sources)
        }
        return Row(++lastId, words, dish.food, from = from, mealtime = mealtime, sentence = sentence, called = called, brand = brand, estimate = if (dish is Looked.Web) Meal(dish.food.name, listOf(dish.food)) else null)
    }

    /** He has [dish], of those that fit. */
    fun choose(dish: Looked.One) {
        val s = stage as? Stage.Which ?: return
        draft.rows = rows.map { if (it.id == s.id) it.being(dish) else it }
        stage = Stage.Table
    }

    /** None of those that fit is what he has: he gives the figures, or has them estimated. */
    fun chooseNone() {
        val s = stage as? Stage.Which ?: return
        draft.rows = rows.map { if (it.id == s.id) it.copy(which = null, failure = MealFailure.NothingFound) else it }
        stage = Stage.Fix(s.id)
    }

    private fun answered(mine: Draft, of: Pair<String, String?>, meal: Meal) {
        mine.rows = mine.rows.map { row ->
            if (!row.estimates(of)) return@map row
            // Words that point at another meal do not go with this one, nor are they its name: they would find it for that meal tomorrow.
            val food = Row(++lastId, if (row.pointed) "" else row.words, from = From.Estimated, mealtime = row.mealtime, sentence = row.sentence, ask = "", called = if (row.pointed) meal.name else row.called, estimate = meal)
            if (meal.ingredients.size == 1) food.copy(food = meal.asOne(food.name)) else food.of(meal.ingredients.map { Row(++lastId, food = it, from = From.Estimated) })
        }
    }

    /** He tapped [offered]: its foods are rows, with their own figures, or of a recipe he is asked how much. */
    fun add(offered: Offered) {
        // The list is gone after the first of two quick taps.
        if (attempt != null || stage != Stage.Table && stage != Stage.Cooked || !adding && rows.isNotEmpty()) return
        when (offered) {
            is Offered.Cooked -> stage = Stage.HowMuch(offered.recipe, from = stage)
            is Offered.Eaten -> {
                val rows = offered.meals.flatMap { (meal, from) -> eaten(meal, from) }
                put(rows)
                leaveBox()
                // One serving of it, until he says how much.
                rows.singleOrNull()?.takeIf { it.from == From.SavedFood }?.let { stage = Stage.Fix(it.id, asks = true) }
            }
        }
    }

    /** [meal] that he had on [day], [id] in his diary, picked on Food: its foods are rows as from the list. One whose save was tried is seen through first. */
    fun addAgain(meal: Meal, day: LocalDate, id: String) {
        if (attempt != null) return
        put(eaten(meal, From.Eaten(day(day, local(openedMs).toLocalDate()), id)), again = true)
        draft.again = rows
    }

    /** The line under Cooked this week that opens the rest. */
    fun showCooked() {
        if (stage == Stage.Table) stage = Stage.Cooked
    }

    /** Other, on How much or a food's ingredients. */
    fun typeCount() {
        stage = when (val s = stage) {
            is Stage.HowMuch -> s.copy(typing = true)
            is Stage.Parts -> s.copy(typing = true)
            else -> return
        }
    }

    /** He has [share] of the food on show, whose ingredients go with it. */
    fun share(share: Double) {
        val s = stage as? Stage.Parts ?: return
        draft.rows = rows.map { if (it.id == s.id) it.had(share) else it }
    }

    /** Add, or Done, on How much: he has [count] of it. A second tap finds the panel gone and does nothing. */
    fun have(count: Double) {
        val s = stage as? Stage.HowMuch ?: return
        val food = s.what.of(count) ?: return
        if (s.row != null) draft.rows = rows.map { if (it.id == s.row) it.copy(food = food, failure = null, count = count) else it }
        else (s.what as? Recipe)?.let {
            put(listOf(Row(++lastId, food = food, from = From.Cooked(cookedOn(it)), recipe = it, count = count)))
            leaveBox()
        }
        stage = Stage.Table
    }

    /** Enter numbers: an empty row's panel, with his words as the name. They stay in the box until it is done. */
    fun enterNumbers() {
        if (adding && stage == Stage.Table) stage = Stage.New(words.trim())
    }

    /** He tapped a row: its figures, or how much of it he has. */
    fun fix(id: Int) {
        if (attempt != null || stage != Stage.Table) return
        val row = rows.find { it.id == id } ?: return
        stage = if (row.parts.isNotEmpty()) Stage.Parts(id) else if (row.which != null) Stage.Which(id) else row.counted?.let { of -> Stage.HowMuch(of, id, adds = false).let { it.copy(typing = row.count != null && row.count !in it.choices) } } ?: Stage.Fix(id)
    }

    /** He tapped an ingredient of the food on show. */
    fun fixPart(id: Int) {
        if (stage is Stage.Parts) stage = Stage.Fix(id)
    }

    /** Done on a food's ingredients, which are changed already. */
    fun seenParts() {
        if (stage is Stage.Parts) stage = Stage.Table
    }

    /** The row [id] becomes what [to] makes of it, or is gone. An ingredient takes its food along, and the last one gone takes it away. */
    private fun change(id: Int, to: (Row) -> Row?) {
        val whole = whole(id)
        draft.rows = rows.mapNotNull { r ->
            if (r.id == id) to(r)
            else if (r !== whole) r
            else r.parts.mapNotNull { if (it.id == id) to(it) else it }.ifEmpty { null }?.let(r::of)
        }
        stage = if (whole != null && rows.any { it.id == whole.id }) Stage.Parts(whole.id) else Stage.Table
    }

    /** Done on a row's panel, or on an empty one, with [food] as he left it. A second tap finds the panel gone and does nothing. */
    fun done(food: Ingredient) {
        when (val s = stage) {
            is Stage.New -> { put(listOf(Row(++lastId, food = food))); leaveBox(); stage = Stage.Table }
            is Stage.Fix -> change(s.id) { r ->
                // Other figures, for an amount, than it came with are his own.
                val had = r.food ?: r.product?.basis
                val his = had == null || (if (had.amount > 0) had.scaled(food.amount) else had).macros != food.macros
                // Another amount of what a label counts is said as the first was.
                val worded = (r.product?.takeIf { it.lacks == null && food.amount != r.food?.amount }?.worded(food) ?: food)
                    // A saved food was unsure only of its amount, which is his now, also when he leaves it as it was. One from the web is until he changes it.
                    .let { if (r.from == From.SavedFood || r.from is From.Web && it.amount != r.food?.amount) it.copy(unsure = false) else it }
                    .let { it.copy(brand = it.brand ?: r.brand) }
                // Words that point at another meal, or may, are not this one's: they would find it for that meal tomorrow.
                r.copy(words = if (r.unnamed) "" else r.words, food = worded, failure = null, asked = null, from = if (his) null else r.from, part = r.part?.takeIf { food.name == r.name })
            }
            else -> return
        }
    }

    /** Remove on the panel of the row [id]. A second tap finds another panel, or none, and does nothing. */
    fun remove(id: Int?) {
        val shown = when (val s = stage) {
            is Stage.Fix -> s.id
            is Stage.Parts -> s.id
            is Stage.HowMuch -> s.row
            else -> null
        }
        if (id == null || id != shown) return
        removed = null
        change(id) { null }
        emptied()
    }

    /** He swiped [row] off the meal. */
    fun swipeOff(row: Row) {
        if (attempt != null || row !in rows) return
        removed = Removed(row, rows.indexOf(row), draft)
        draft.rows = rows - row
        emptied()
    }

    /** Undo: the food he swiped off is back where it was, as it was, and so is a meal that had no other. */
    fun undoRemoved() {
        val back = removed ?: return
        removed = null
        draft = back.mine
        draft.rows = rows.take(back.at) + back.row + rows.drop(back.at)
    }

    /** Undo's time is up. */
    fun removedOver() {
        removed = null
    }

    /**
     * He approved the figures: the meal is saved in SparkyFitness, and once it is, [use] gets what Carbs, now [carbs], is to hold.
     * With no [use], when he has left the meal by then, which [here] tells, or opened the panel afresh, it is [saved] on show instead.
     * A try again looks in the diary first, and [use] then waits, as after a slow save, until it is known that nothing was recorded since the first.
     */
    fun save(carbs: String, here: () -> Boolean, use: ((Int) -> Unit)?) {
        val before = attempt
        if (asking != null || stage != Stage.Table || !saves(carbs)) return
        begin(before?.copy(failed = null) ?: Attempt(meal ?: return, mealtime, at(draft), nowMs(), carbs, draft.earlier, draft.day))
        // Not by [nowMs], which stands still while the app is away.
        val tapped = SystemClock.elapsedRealtime()
        scope.launch {
            val a = sent(before) ?: return@launch
            when {
                use == null || a.day != null || a.left || !here() || total(carbs) == null -> say(a, here)
                // Its answer to the tap itself: no time for a bolus in between.
                before == null && !a.earlier && !draft.spent && SystemClock.elapsedRealtime() - tapped < AT_ONCE_MS -> {
                    asking = null
                    val saved = landed(a)
                    reset()
                    fill(saved, carbs, use)
                }
                else -> say(a, here) { meal -> total(meal, carbs)?.let { fill(meal, carbs, use) } }
            }
        }
    }

    private fun begin(now: Attempt) {
        if (attempt == null) link.record(MealLine.Approved(now.id, now.savedMs, now.at, now.meal.name, now.mealtime.type, rows.map { it.recorded() }))
        attempt = now
        // What is saved is the meal without it.
        removed = null
        noLows = false
        asking = Asking.Saving
    }

    /** SparkyFitness is asked to save [attempt], after a look in the diary when it was tried [before]. The attempt once it has it, or null, and [attempt] or [noLows] says why not. */
    private suspend fun sent(before: Attempt?): Attempt? {
        val now = attempt ?: return null
        var diary: String? = null
        val why = failing { diary = (before?.let { link.saved(now.meal, now.at) } ?: SparkyFitness.Kept(link.save(now.meal, now.at, now.mealtime))).id }
        if (why == null) inDiary(now, diary)
        val a = attempt ?: return null
        if (why == null) return a
        asking = null
        noLows = why == MealFailure.NoLows
        if (noLows) undo()
        else {
            attempt = a.copy(failed = why, unsaved = a.unsaved ?: if (draft.spent) null else offer(a, inDiary = false))
            check()
        }
        return null
    }

    private fun inDiary(a: Attempt, id: String?) = link.record(MealLine.InDiary(a.id, nowMs(), id))

    /** [spoken] as SparkyFitness has it, its carbs not used. */
    fun savedAs(spoken: Spoken) = unused.find { it.inDiary && it.meal === spoken.meal }?.let(::listOf)

    /**
     * [save] for a meal the watch has, while it is as it went there. Another meal's save is waited for, and one that failed is seen through first. The meal he
     * has open waits as the one he left, and the words he typed are back in the box after. Its carbs go nowhere: they can be taken, by the watch or the phone.
     */
    suspend fun save(spoken: Spoken): SpokenMeals.Save {
        while (true) {
            snapshotFlow { asking }.first { it == null }
            val a = attempt
            if (a == null || a.meal === spoken.meal) break
            settle(a)?.let { return SpokenMeals.Save.Not(it) }
        }
        if (savedAs(spoken) != null) return SpokenMeals.Save.Saved
        val before = attempt
        val mine = spoken.draft
        val his = before?.his ?: draft
        if (before == null) {
            if (spoken.meal == null || mine.meal != spoken.meal || mine.picked != spoken.mealtime || mine.earlier) return SpokenMeals.Save.Changed
            atHand(mine)
        }
        begin(before?.copy(failed = null) ?: Attempt(spoken.meal!!, spoken.mealtime, nowMs(), nowMs(), carbs = "", his = his))
        val asked = SystemClock.elapsedRealtime()
        val a = sent(before)
        if (a == null) {
            attempt?.failed?.let { return SpokenMeals.Save.Not(it) }
            noLows = false
            if (his !== mine) {
                waits = waits - his
                wait(mine)
                // Meal may have been opened on another day meanwhile.
                draft = if (his.rows.isEmpty()) Draft(opened) else his
            }
            leaveBox()
            return SpokenMeals.Save.Not(MealFailure.NoLows)
        }
        asking = null
        val saved = landed(a)
        reset()
        if (saved !in unused) return SpokenMeals.Save.Changed
        val atOnce = before == null && SystemClock.elapsedRealtime() - asked < AT_ONCE_MS
        if (atOnce || recordedSince(a.at) != true) return SpokenMeals.Save.Saved
        unused = unused - saved
        return SpokenMeals.Save.Changed
    }

    /** [mine] is the meal at hand, and the one that was waits. */
    private fun atHand(mine: Draft) {
        waits = waits - mine
        if (rows.isNotEmpty() && draft !== mine) wait(draft)
        draft = mine
        meals++
        stage = Stage.Table
        if (editing == null) aside = words
        editing = null
        adding = false
    }

    /** [back] from the failed save [a], for the watch: a meal SparkyFitness does not have waits. Why it did not say, or null. */
    private suspend fun settle(a: Attempt): MealFailure? {
        val n = ++looks
        asking = Asking.Looking
        var has: SparkyFitness.Kept? = null
        val why = failing { has = link.saved(a.meal, a.at) }
        // He went back or closed meanwhile.
        if (n != looks) return null
        asking = null
        when {
            why != null -> attempt = a.copy(failed = why)
            has != null -> { inDiary(a, has?.id); say(a, here = { false }) }
            else -> { undo(); setAside() }
        }
        return why
    }

    /** SparkyFitness has [a]. Its carbs are his to use, unless he did after a save that failed. */
    private fun landed(a: Attempt) = a.unsaved?.also { it.inDiary = true } ?: if (draft.spent) asSaved(a) else offer(a)

    /** [a], whose carbs he has not used yet. Those of a past day are not for now. */
    private fun offer(a: Attempt, inDiary: Boolean = true) = asSaved(a, inDiary).also { if (!it.past && unchanged(it)) { unused = unused + it; unspent = unspent + it } }

    private fun asSaved(a: Attempt, inDiary: Boolean = true) = Saved(a.id, a.meal, a.mealtime, a.at, a.savedMs, local(a.at).toLocalDate(), past = a.day != null, inDiary)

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
     * One that failed waits as the meal he left once SparkyFitness has said it does not have it. When it does not answer, he leaves,
     * and the meal is still to be seen through. [here] tells whether he still looks at it.
     */
    fun back(here: () -> Boolean, leave: () -> Unit) {
        when {
            saving -> Unit
            asking == Asking.Looking -> { stopLooking(); leave() }
            attempt?.failed != null -> look(here, leave)
            stage != Stage.Table -> stage = when (val s = stage) {
                is Stage.HowMuch -> if (s.typing) s.copy(typing = false) else s.from
                is Stage.Parts -> if (s.typing) s.copy(typing = false) else Stage.Table
                is Stage.Fix -> whole(s.id)?.let { Stage.Parts(it.id) } ?: Stage.Table
                else -> Stage.Table
            }
            adding -> leaveBox()
            else -> leave()
        }
    }

    private fun look(here: () -> Boolean, leave: () -> Unit) {
        val a = attempt ?: return
        val n = ++looks
        asking = Asking.Looking
        scope.launch {
            var has: SparkyFitness.Kept? = null
            val why = failing { has = link.saved(a.meal, a.at) }
            if (n != looks) return@launch
            asking = null
            when {
                has != null -> { inDiary(a, has?.id); say(a, here) }
                // Closed meanwhile, which does not lose it.
                !here() -> Unit
                why != null -> { attempt = a.copy(failed = why); leave() }
                else -> { undo(); setAside(); leaveBox() }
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
        /** How many times back "4 of your last 10 lunches" looks, and how many meals to have again there are at most. */
        private const val LATELY = 10
        private const val AGAIN = 3
        /** What he picks from: shares of a whole recipe, and counts of anything else. */
        private val SHARES = listOf(1.0 / 8, 1.0 / 4, 1.0 / 3, 1.0 / 2, 1.0)
        private val COUNTS = listOf(0.5, 1.0, 1.5, 2.0)
        /** Shares of a food he had estimated. */
        val PARTS = listOf(0.5, 0.75, 1.0, 1.5)

        /** A barcode's digits and nothing else: EAN-8, UPC-A, EAN-13 or GTIN-14. Any other number is words. */
        private val BARCODE = Regex("[0-9]{8}|[0-9]{12,14}")

        /** What makes two meals the same to him: an estimate of the same dish has other figures each time. */
        private fun key(meal: Meal) = meal.name.lowercase()

        /** Within 2 hours of each other on the clock, also around midnight. */
        private fun near(a: LocalTime, b: LocalTime) = abs(ChronoUnit.MINUTES.between(a, b)).let { minOf(it, 24 * 60 - it) } <= 120

        private fun wordsOf(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

        /** Whether every word [typed] starts one of the words of [texts]. */
        private fun has(typed: List<String>, texts: List<String>): Boolean {
            val all = texts.flatMap(::wordsOf)
            return typed.all { t -> all.any { it.startsWith(t) } }
        }

        /** [day] as he would say it [today]: "yesterday", "Friday" or "Mar 3". */
        private fun day(day: LocalDate, today: LocalDate) = when (today.toEpochDay() - day.toEpochDay()) {
            0L -> "today"
            1L -> "yesterday"
            in 2L..6L -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
            else -> DAY.format(day)
        }

        /** The mealtime it was, such as "lunch". */
        private val PastMeal.word get() = Mealtime.entries.find { it.has(type) }?.words?.lowercase() ?: type
        private fun PastMeal.from(today: LocalDate) = From.Eaten(day(day, today), id)
        /** "Lunch yesterday", "Dinner Monday" or "Breakfast Mar 3". */
        private fun PastMeal.at(today: LocalDate) = "$word ${day(day, today)}".trim().replaceFirstChar(Char::uppercase)

        /**
         * The line under it where it has all of [typed], or null: when he ate it, its foods if they have what its name and that do not, or else
         * the words he described it with, since the model may have named it otherwise.
         */
        private fun PastMeal.having(typed: List<String>, today: LocalDate): String? {
            val foods = meal.ingredients.map { it.name }
            val known = listOf(meal.name, at(today))
            return when {
                has(typed, known) -> at(today)
                has(typed, known + foods) -> foods.listed()
                has(typed, known + foods + meal.words) -> "${day(day, today).replaceFirstChar(Char::uppercase)}, “${meal.words}”"
                else -> null
            }
        }

        /** Names in one line: "Iced latte, banana", but not "iced latte, bBQ ribs". */
        private fun List<String>.listed(): String? = mapIndexed { i, n -> if (i > 0) n.within() else n }.joinToString(", ").ifEmpty { null }

        private val DAY = DateTimeFormatter.ofPattern("MMM d", Locale.US)
    }
}

/** A name inside a line: "waiting for grilled zucchini". */
internal fun String.within() = if (drop(1).none(Char::isUpperCase)) replaceFirstChar(Char::lowercase) else this
