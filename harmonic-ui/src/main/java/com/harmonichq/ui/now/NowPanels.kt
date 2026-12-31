package com.harmonichq.ui.now

import com.harmonichq.ui.food.today
import com.harmonichq.ui.food.FoodChange
import com.harmonichq.ui.food.FoodDays
import com.harmonichq.meals.Had
import com.harmonichq.meals.Found
import com.harmonichq.meals.Candy
import com.harmonichq.meals.Meal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Later
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.PreBoluses
import com.harmonichq.bolus.WaitingPreBolus
import com.harmonichq.bolus.Quote
import com.harmonichq.ui.meals.ClaudeLink
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.tuning.RoundOnNow
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.reflect.KClass

/** What a waiting panel says while the pump is asked. */
internal enum class Wait(val word: String) {
    Sending("Sending"),
    Checking("Checking"),
    Canceling("Canceling"),
    Logging("Logging"),
}

/** What the Bolus panel works out: a bolus, a pre-bolus (#54), or the Finish of the one pending. */
internal enum class Kind(val word: String) { Bolus("Bolus"), PreBolus("Pre-bolus"), Finish("Finish") }

/** The panel up over Now, if any. */
internal sealed interface Step {
    /** Bolus, first step: carbs and blood sugar. */
    data object Enter : Step
    /** Bolus, second step (#123): the pump beside Harmonic, then the dose, which he can type over. */
    data object Compare : Step
    /** Bolus, third step: the recap, the dose, and Deliver. */
    data object Recap : Step
    data object Log : Step
    /** Find a food, from Log carbs (#427). */
    data object Find : Step
    /** Meal, from Now, Bolus' first step or Log carbs (#419): [NowPanels.meal] has what it shows. */
    data object Meal : Step
    /** Everything asked of him and under way, in full (#245). */
    data object Queue : Step
    /** A request is with the pump. [amount] is "6.70 U" or "20 g". */
    data class Working(val wait: Wait, val amount: String) : Step
    /** What came of it. [hundredths] and [carbs] are the bolus asked for, [amount] as in [Working]. [had] is the candy he logged, such as "12 Skittles". [stops] is the extended bolus whose later part he stopped. */
    data class Answered(val answer: Answer, val amount: String, val hundredths: Int, val carbs: Int, val had: String? = null, val stops: RunningExtended? = null) : Step
}

/**
 * Bolus and Log carbs: which panel is up, what is typed in it, and the requests it sends.
 *
 * One per process for a link, pump and [rounds] ([of]), so turning the phone, or any activity made
 * again, finds the panel as it was, a request under way included. Every request runs to its end
 * on the process's main thread, never cut off with the screen; Now then shows it as the bolus in
 * progress. Deliver sends only from the recap, once; Deliver and Try again send only while Bolus
 * is still offered, read just before; otherwise the panel closes to Now.
 *
 * The blood sugar follows the reading while the panel is open, until he types one. Next on the first
 * step fixes the quote, the blood sugar and the Correction switch for the compare step and the recap. The dose follows the
 * calculator until he types one; then it is his until the panel is opened again. Each time the
 * compare step opens, Harmonic's own answer is asked for afresh; it is shown beside the pump's, never read into
 * the dose, and kept with the bolus as the compare step showed it at its Next.
 */
@Stable
internal class NowPanels(
    private val link: NowLink,
    private val pump: PumpLink,
    val rounds: List<RoundOnNow>,
    val meals: MealLink,
    private val claude: ClaudeLink,
    private val scope: CoroutineScope,
) {
    var step by mutableStateOf<Step?>(null)
        private set

    var carbs by mutableStateOf("")
    /** The Pre-bolus switch. */
    var preBolusOn by mutableStateOf(false)
        private set
    /** The Correction switch as he left it (#165): on each time the panel opens, and kept while it takes no tap. */
    private var correctionOn by mutableStateOf(true)
    /** A pre-bolus's target, mg/dL, as typed; filled from Settings each time the switch turns on. */
    var target by mutableStateOf("")
    /** The pending pre-bolus this panel finishes, as the dose was last worked out with it; null for any other bolus. */
    var finishing by mutableStateOf<PreBolus?>(null)
        private set
    /** Blood sugar he typed; null while the reading fills it in. */
    private var typed by mutableStateOf<String?>(null)
    /** The last quote worked out; while the next is worked out, it stays on show. */
    var quote by mutableStateOf<Quote?>(null)
        private set
    /** The quote the compare step and the recap show, as it stood at the first step's Next, and its blood sugar as the box showed it. */
    var recap by mutableStateOf<Quote?>(null)
        private set
    var recapBloodSugar by mutableStateOf<String?>(null)
        private set
    /** Whether [recapBloodSugar] was the current reading's: not typed, and not old. */
    var recapBloodSugarNow by mutableStateOf(false)
        private set
    /** Dose he typed; null while the calculator fills it in. */
    private var typedDose by mutableStateOf<String?>(null)
    /** The dose the panel offers, hundredths, as the quote gave it at the first step's Next. */
    var calculated by mutableIntStateOf(0)
        private set
    /** Harmonic's answer on the compare step; null while it works. */
    var harmonic by mutableStateOf<HarmonicAnswer?>(null)
        private set
    /** Counts the compare step's openings, so an answer to an earlier one is never shown. */
    private var asking = 0
    /** What the confirm step stands on, as it stood at the compare step's Next: sent and kept with the bolus. */
    private var compared: Compared? = null
    /** The dose on the recap, in hundredths, as it stood at the compare step's Next: never under the pump's smallest. */
    var dose by mutableIntStateOf(0)
        private set
    /** The recap's Adjusted line, hundredths: the dose typed less the calculator's, as they stood at Next. */
    var recapAdjusted by mutableIntStateOf(0)
        private set
    /** The recap's Below target (a pre-bolus) or Pre-bolus line (a Finish), hundredths, as they stood at the first step's Next. */
    var recapBelowTarget by mutableIntStateOf(0)
        private set
    var recapTarget by mutableIntStateOf(0)
        private set
    var recapPreBolusLine by mutableIntStateOf(0)
        private set
    var recapSuggestedLine by mutableIntStateOf(0)
        private set
    /** Whether the compare step and the recap stand on the carbs alone, as the Correction switch stood at the first step's Next. */
    var recapCorrectionOff by mutableStateOf(false)
        private set
    /** Below 70 with Correction off: the hundredths not taken off, as they stood at the first step's Next; 0 for none. */
    var recapNotTakenOff by mutableIntStateOf(0)
        private set
    /** The Extended switch as he left it (#324): off each time the panel opens. */
    private var extendedOn by mutableStateOf(false)
    /** Whether the recap's dose can be extended, as it stood at the compare step's Next, so that the switch never changes under his finger. */
    var extendable by mutableStateOf(false)
        private set
    /** The share of the dose to give at once, percent, as he left it. */
    private var share by mutableIntStateOf(SHARE)
    /** How long the later part takes. */
    var laterMinutes by mutableIntStateOf(LATER_MINUTES)
        private set
    /** What the recap works out, as it stood at Next. */
    var recapKind by mutableStateOf(Kind.Bolus)
        private set
    /** X on the pre-bolus left this bar: "Pre-bolus ended", with Undo. */
    var ended by mutableStateOf<PreBolus?>(null)
        private set
    /** The number in Log carbs: how many of what is [counted], or grams. */
    var grams by mutableStateOf("")
    /** What Log carbs counts (#427): a candy of his, or the food he [found]; null for plain grams. */
    var counted by mutableStateOf<Candy?>(null)
        private set
    /** The food he looked up for this entry. */
    var found by mutableStateOf<Candy?>(null)
        private set
    /** What he types on Find a food. */
    var finding by mutableStateOf("")

    /** Meal (#419). */
    val meal = MealEntry(meals, claude, scope, { link.state.zone }, { link.state.nowMs }, { pump.status.connected }, link::recordedSince)
    /** What he ate, for Food and for what Meal says is left (#431). */
    internal val food = FoodDays(meals, scope) { link.state.nowMs }
    internal val foodChange = FoodChange(meals, scope, food, meal::changes)
    /** The calories left of today, as last read; null while that is not known, or could not be read again. */
    val left: Int? get() = food[link.today].takeIf { it.failure == null }?.food?.left
    /** Those he speaks into the watch (#430). */
    val spoken = SpokenMeals(link, meal, scope)
    /** Where Meal was opened: its carbs go to that panel. From Now he says which, once it is saved. */
    private var mealFrom by mutableStateOf<Step?>(null)
    val mealIsLogged get() = mealFrom === Step.Log
    val mealIsOnNow get() = mealFrom == null

    /** What he tapped into the slot's full place on Now, and all there was then; null while it goes by urgency. */
    private var swap by mutableStateOf<Pair<KClass<out Part>, List<KClass<out Part>>>?>(null)

    /** Next was tapped before the quote for what is typed came: it goes on when that quote does. */
    private var nextWaits = false

    /** The bolus this panel sent or names: what Check again and Cancel bolus ask about. */
    private var bolusId: String? = null

    /** The last Deliver on a suggestion, on Now or the Forecast page: Try again does it again, still only while the suggestion is current. */
    private var suggested: (() -> Unit)? = null

    /** Now as it stands. */
    val model get() = NowModel(link.state, pump.status, rounds)

    val bloodSugarTyped get() = typed != null

    /** The blood sugar in its box: what he typed, or the reading's, "<40" and ">400" included. */
    val bloodSugar get() = typed ?: model.bloodSugarText.orEmpty()

    fun openBolus() {
        meal.clear()
        startBolus()
    }

    private fun startBolus() {
        carbs = ""
        typed = null
        typedDose = null
        quote = null
        compared = null
        preBolusOn = false
        correctionOn = true
        extendedOn = false
        share = SHARE
        laterMinutes = LATER_MINUTES
        finishing = link.state.preBolus
        show(Step.Enter)
    }

    /** The pre-bolus being finished as it is now: a suggestion can be delivered from the notification or the watch with the panel open (#399). One that lapsed is still finished. */
    private fun latest() = finishing?.let { it.copy(suggested = link.suggested(it)) }

    /** Whether a Finish was worked out before the last suggestion: then the panel is back at its first step, to work it out again. */
    private fun outdated(): Boolean {
        val latest = latest()
        if (recapKind != Kind.Finish || latest == finishing) return false
        finishing = latest
        typedDose = null
        quote = null
        show(Step.Enter)
        return true
    }

    /** The Extended switch as it shows. */
    val extended get() = extendedOn && extendable

    fun switchExtended(on: Boolean) {
        if (extendable) extendedOn = on
    }

    /** What [share] percent of the dose comes to, hundredths, rounded half up. */
    private fun atOnce(share: Int) = (dose * share + 50) / 100

    /** The pump takes no part at once under its smallest bolus, but for none at all. */
    private fun takes(share: Int) = atOnce(share).let { it == 0 || it >= BolusRequests.MIN_HUNDREDTHS }

    /** The share given at once, percent: the one he left, or the next the pump takes of this dose. */
    val shareNow get() = (share..MOST_NOW step SHARE_STEP).firstOrNull(::takes) ?: MOST_NOW

    /** The two parts of the dose, hundredths, which always make it. */
    val partNow get() = atOnce(shareNow)
    val partLater get() = dose - partNow

    /** The next share up or down that the pump takes; null where there is none. */
    fun nextShare(up: Boolean): Int? = (if (up) shareNow + SHARE_STEP..MOST_NOW step SHARE_STEP else shareNow - SHARE_STEP downTo 0 step SHARE_STEP).firstOrNull(::takes)

    fun stepShare(up: Boolean) {
        share = nextShare(up) ?: return
    }

    /** The next time up or down that a later part can take; null where there is none. */
    fun nextLater(up: Boolean): Int? = (laterMinutes + if (up) LATER_STEP else -LATER_STEP).takeIf { it in BolusRequests.LATER_MINUTES }

    fun stepLater(up: Boolean) {
        laterMinutes = nextLater(up) ?: return
    }

    /** What the panel works out now. */
    val kind get() = when {
        finishing != null -> Kind.Finish
        preBolusOn -> Kind.PreBolus
        else -> Kind.Bolus
    }

    /** The Pre-bolus switch: on fills Target from Settings. Not offered while one is pending. */
    fun switchPreBolus(on: Boolean) {
        if (finishing != null) return
        preBolusOn = on
        if (on) target = link.state.preBolusTarget.toString()
    }

    /** Whether the Correction switch takes a tap: there is a blood sugar to correct. */
    val correctable get() = asked.second != null

    /** The Correction switch as it shows: off while there is no blood sugar. */
    val correction get() = correctionOn && correctable

    fun switchCorrection(on: Boolean) {
        if (correctable) correctionOn = on
    }

    /** He turned Correction off, for a bolus that would have one. A pre-bolus is all correction. */
    private val correctionOff get() = !correctionOn && correctable && kind != Kind.PreBolus

    /** The correction in the last quote, hundredths: its Blood sugar and On board, as the recap shows them. */
    val correctionEffect get() = quote?.takeIf { it.bloodSugar != null }?.let { it.forBloodSugar + it.onBoard }

    /** Below 70 with Correction off, how much more the dose is than with it on, hundredths; 0 for no red line. */
    private fun notTakenOff(q: Quote): Int {
        if (!correctionOff || (q.bloodSugar ?: return 0) >= NowModel.LOW_UNDER) return 0
        return (doseOf(q, correctionOff = true) ?: 0) - (doseOf(q, correctionOff = false) ?: 0)
    }

    /** The first step's red line, by the last quote. */
    val notTakenOff get() = quote?.let(::notTakenOff) ?: 0

    /**
     * Below target, hundredths: from the lower of [q]'s blood sugar and the pump's target down to
     * the pre-bolus target, at the pump's correction factor, rounded down; none without a blood
     * sugar or a target.
     */
    private fun belowTarget(q: Quote): Int? = target.toIntOrNull()?.let { PreBoluses.belowTarget(q, it) }

    /**
     * Finish's Pre-bolus line, hundredths: Below target, only as far as [q]'s calculator left it,
     * the smaller of Below target and the pump's insulin on board less the calculator's On board.
     */
    private fun preBolusLine(q: Quote, p: PreBolus) = PreBoluses.line(q, waiting(p), pumpOnBoard)

    /** Finish's Suggested line, hundredths: the same of what the suggestions delivered since put below target (#399). */
    private fun suggestedLine(q: Quote, p: PreBolus) = PreBoluses.suggestedLine(q, waiting(p), pumpOnBoard)

    private fun waiting(p: PreBolus) = WaitingPreBolus(p.id, p.sentMs, p.hundredths, p.target, p.belowTarget, p.suggested)
    private val pumpOnBoard get() = java.math.BigDecimal.valueOf(model.pump.onBoard ?: 0.0).movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toInt()

    /**
     * The dose [answer] gives for what the panel works out, for its carbs alone with [correctionOff];
     * null when there is none to give.
     */
    private fun doseOf(answer: Quote, correctionOff: Boolean = this.correctionOff): Int? {
        val q = if (correctionOff) answer.carbsOnly() else answer
        return when (kind) {
            Kind.Bolus -> q.hundredths
            Kind.PreBolus -> belowTarget(q)?.let { q.hundredths + it }
            Kind.Finish -> finishing!!.let { PreBoluses.finishDose(q, preBolusLine(q, it) + suggestedLine(q, it)) }
        }
    }

    /** The dose the last quote gives on the first step; null when there is none to give. */
    private val offered get() = quote?.let { doseOf(it) }

    /** The dose in its box on the compare step: what he typed, or the one offered. */
    val doseText get() = typedDose ?: NowModel.hundredths(calculated)

    fun typeDose(text: String) {
        typedDose = text
    }

    /** The dose the compare step's Next takes, hundredths: what he typed (none while the box is empty), or the one offered. */
    private val amount get() = typedDose.let { if (it == null) calculated else it.toBigDecimalOrNull()?.movePointRight(2)?.toInt() }

    /** [NowModel.card] as the slot holds it: what he swapped to first, until that goes or another thing comes. */
    fun inPlace(card: List<Part>): List<Part> = swap?.takeIf { (_, all) -> all == card.map { it::class } }
        ?.let { (first, _) -> card.sortedBy { it::class != first } } ?: card

    /** A tap on the slot's line, for what [inPlace] gave as [shown]: the other of two takes the full place; more open the list. It sends nothing. */
    fun tapLine(shown: List<Part>) {
        if (shown.size > 2) show(Step.Queue) else swap = shown.last()::class to model.card.map { it::class }
    }

    /** What is asked and under way is now of these [kinds]: a swap for any others is over, and the list closes with fewer than two. */
    fun settle(kinds: List<KClass<out Part>>) {
        if (swap?.second != kinds) swap = null
        if (step === Step.Queue && kinds.size < 2) close()
    }

    /** Done on [round]. What he swapped it for has the full place again, so that Undo's bar never takes its row. */
    fun roundDone(round: RoundOnNow) {
        swap = null
        round.done()
    }

    fun openLog() = openLog("")

    /** Log on Carbs needed: Log carbs with its grams in. */
    fun openLog(carbs: CarbsNeeded) = openLog(carbs.grams.toString())

    private fun openLog(filled: String) {
        meal.clear()
        startLog(filled)
    }

    /** What Log carbs had in it as it opened. */
    private var filled = ""

    /** With an amount in it already it is on grams, so that they are never read as a count of candy. */
    private fun startLog(filled: String) {
        found = null
        count(if (filled.isEmpty()) meals.candies.firstOrNull() else null)
        grams = filled
        this.filled = filled
        show(Step.Log)
    }

    /** Log carbs counts [candy], or grams for null. Another than before clears the number, which counted something else. */
    fun count(candy: Candy?) {
        if (candy == counted) return
        counted = candy
        grams = ""
    }

    fun openFind() {
        if (step !== Step.Log) return
        finding = ""
        show(Step.Find)
    }

    /** [food] is counted by its servings, for this entry. */
    fun count(food: Found) {
        if (step !== Step.Find) return
        found = food.candy(food.name, 1.0, food.carbs ?: return).also(::count)
        show(Step.Log)
    }

    /** What Log logs now: his candy and how many, or his grams; null while that comes to nothing, or to more than Log carbs takes. */
    val had: Had? get() = (counted?.let { c -> grams.toDoubleOrNull()?.let { Had(c, it) } } ?: grams.takeIf { counted == null }?.toIntOrNull()?.let(Had::grams))?.takeIf { it.grams in 1..MealEntry.MAX_GRAMS }

    /** Carbs in the panel Meal was opened from; empty on Now, and while Log carbs counts candy. */
    val mealCarbs get() = when (mealFrom) {
        Step.Log -> if (counted == null) grams else ""
        Step.Enter -> carbs
        else -> ""
    }

    /** Meal on Now, or on Food for a past [day]. */
    fun openMealOnNow(day: LocalDate? = null) {
        if (step != null) return
        mealFrom = null
        meal.clear()
        meal.open("", day = day)
        food.read(link.today)
        show(Step.Meal)
    }

    /** Meal on Food, with [again] that he had on [day], [id] in his diary, as its rows (#443). */
    fun eatAgain(again: Meal, day: LocalDate, id: String) {
        if (step != null) return
        foodChange.close()
        openMealOnNow()
        // One whose save he did not wait for would stand in its place; it stays under "Saved, carbs not used".
        meal.seen()
        meal.addAgain(again, day, id)
    }

    fun openMeal() {
        // A second tap, or one while the panel slides away.
        if (step !== Step.Enter && step !== Step.Log) return
        mealFrom = step
        meal.open(mealCarbs, forLow = mealIsLogged)
        food.read(link.today)
        show(Step.Meal)
    }

    /** He approved the meal's figures: SparkyFitness saves it, and once it has, its carbs are in Carbs and the panel it came from is back, unless they may be used already. From Now, he says what they are for. */
    fun approveMeal() {
        // Not while the panel slides away.
        if (step !== Step.Meal) return
        meal.save(mealCarbs, here = { step === Step.Meal }, use = if (mealIsOnNow || meal.day != null) null else ::fillFromMeal)
    }

    /** Use, or Add, on a saved meal: its carbs are in the panel Meal was opened from. */
    fun useMeal() = meal.use(mealCarbs, here = { step === Step.Meal }, use = ::fillFromMeal)

    /** Bolus or Log carbs on a saved meal, from Now: that panel opens with its carbs in. */
    fun openWithMeal(log: Boolean) = meal.use("", here = { step === Step.Meal && (log || model.deliverable) }) { total ->
        if (log) startLog("$total") else { startBolus(); carbs = "$total" }
    }

    /** Done on a saved meal. */
    fun mealSeen() {
        if (step !== Step.Meal) return
        meal.seen()
        if (mealIsOnNow) close()
    }

    private fun fillFromMeal(total: Int) {
        if (mealIsLogged) { count(null); grams = "$total" } else carbs = "$total"
        leaveMeal()
    }

    private fun leaveMeal() = show(mealFrom)

    fun typeBloodSugar(text: String) {
        typed = text
    }

    /** The carbs and blood sugar the quote is asked for: the reading's, at 40 or 400 for Dexcom's bounds, until he types one. */
    val asked get() = (if (kind == Kind.PreBolus) 0 else carbs.toIntOrNull() ?: 0) to (typed?.toIntOrNull() ?: model.bloodSugar.takeIf { typed == null })

    /** The quote, when it is for what is asked now. */
    val currentQuote get() = quote?.takeIf { (it.carbs to it.bloodSugar) == asked }

    /**
     * Whether the first step's Next can be tapped: as the last quote has it, so a digit typed does
     * not darken Next for the moment its quote takes. None with no quote to compare (no bolus
     * settings from the pump; a pre-bolus with no blood sugar or target).
     */
    val offersNext get() = offered != null

    /** Whether the compare step's Next can be tapped: a dose of at least the pump's smallest. */
    val comparesNext get() = (amount ?: 0) >= BolusRequests.MIN_HUNDREDTHS

    /** A quote worked out for what was asked, and for a Finish of [of] as it then was; a Next that waited for it goes on. */
    fun quoted(q: Quote?, of: PreBolus?) {
        if (of != finishing) return
        quote = q
        if (nextWaits) next()
    }

    /** Next: from the first step to the compare step, from the compare step to the recap. */
    fun next() {
        if (step === Step.Compare) return confirm()
        val latest = latest()
        if (latest != finishing) {
            // A suggestion since: the quote on show is from before it, so Next waits for a new one.
            finishing = latest
            quote = null
            nextWaits = true
            return
        }
        val q = currentQuote
        nextWaits = q == null && offersNext
        if (q == null) return
        calculated = doseOf(q) ?: return
        recap = q
        recapBloodSugar = bloodSugar.takeIf { q.bloodSugar != null }
        recapBloodSugarNow = !bloodSugarTyped && model.level != Level.Old
        recapKind = kind
        recapTarget = target.toIntOrNull() ?: 0
        recapBelowTarget = belowTarget(q) ?: 0
        recapCorrectionOff = correctionOff
        recapNotTakenOff = notTakenOff(q)
        val counted = if (correctionOff) q.carbsOnly() else q
        recapPreBolusLine = finishing?.let { preBolusLine(counted, it) } ?: 0
        recapSuggestedLine = finishing?.let { suggestedLine(counted, it) } ?: 0
        compare()
    }

    /** The compare step's Next: the dose and what it stands on, as they are now, and the recap. */
    private fun confirm() {
        val q = recap ?: return
        val d = amount ?: return
        if (d < BolusRequests.MIN_HUNDREDTHS || outdated()) return
        dose = d
        recapAdjusted = d - calculated
        compared = Compared(q, calculated, if (typedDose == null) null else d, harmonic, correction = !recapCorrectionOff)
        extendable = recapKind == Kind.Bolus && d >= BolusRequests.MIN_EXTENDED_HUNDREDTHS && link.state.extended == null
        show(Step.Recap)
    }

    /**
     * The compare step opens, and Harmonic is asked afresh with the frozen quote's carbs and target, so its insulin
     * required covers the same meal and aims at the same number; an answer that comes after the step has closed is not shown.
     */
    private fun compare() {
        val q = recap ?: return
        show(Step.Compare)
        harmonic = null
        val n = ++asking
        val preBolus = finishing
        scope.launch {
            val answer = link.askHarmonic(q.carbs, q.target, preBolus)
            if (n == asking && step === Step.Compare) harmonic = answer
        }
    }

    /** Back: from the recap to the compare step, from the compare step to the first; from Meal to the panel it came from; from Find a food to Log carbs. */
    fun back() = when (step) {
        Step.Recap -> compare()
        Step.Meal -> meal.back(here = { step === Step.Meal }, leave = ::leaveMeal)
        Step.Find -> show(Step.Log)
        else -> show(Step.Enter)
    }

    fun deliver() {
        if (step !== Step.Recap || outdated()) return
        val q = recap ?: return
        val c = compared ?: return
        when (recapKind) {
            Kind.Bolus -> {
                val (h, carbs) = dose to q.carbs
                val later = if (extended) Later(partLater, laterMinutes) else null
                send(h, carbs) { link.bolus(h, carbs, c, later) }
            }
            Kind.PreBolus -> {
                val (h, to, below) = Triple(dose, recapTarget, recapBelowTarget)
                send(h, 0) { link.preBolus(h, to, below, c) }
            }
            Kind.Finish -> {
                val (h, carbs, line) = Triple(dose, q.carbs, recapPreBolusLine + recapSuggestedLine)
                val p = finishing!!
                send(h, carbs) { link.finish(p, h, carbs, line, c) }
            }
        }
    }

    /** X on the pre-bolus card: ends it at once, and leaves the bar with Undo. */
    fun endPreBolus(p: PreBolus) {
        link.endPreBolus(p)
        ended = p
    }

    /** Undo on the bar: the pre-bolus is pending again. */
    fun undoEnd() {
        val p = ended ?: return
        ended = null
        link.undoEndPreBolus(p)
    }

    /** The bar goes, unless Undo or another X has already replaced it. */
    fun closeEnded(p: PreBolus) {
        if (ended === p) ended = null
    }

    /**
     * Deliver on a suggestion, sent only while Bolus is offered. When a new reading changed or
     * ended the suggestion, nothing is sent and the panel closes to what is behind it, which shows the new one.
     * [alsoDismissed] is the Forecast page's Deliver, which sends one he dismissed too.
     */
    fun deliver(suggestion: Suggestion, alsoDismissed: Boolean = false) {
        if (!model.deliverable) return close()
        suggested = { deliver(suggestion, alsoDismissed) }
        val amount = units(suggestion.hundredths)
        val working = Step.Working(Wait.Sending, amount)
        show(working)
        val held = meal.hold()
        scope.launch {
            val answer = link.deliver(suggestion, alsoDismissed)
            if (answer == null || answer.outcome == Outcome.NOT_SENT) meal.release(held)
            if (step !== working) return@launch
            if (answer == null) show(null) else {
                bolusId = answer.id
                show(Step.Answered(answer, amount, suggestion.hundredths, 0))
            }
        }
    }

    fun log() {
        val had = had ?: return
        val g = had.grams
        // A saved meal's carbs are in his diary already, also when he types them. Those Carbs needed asks for are new food.
        val saved = if (counted == null) meal.behind(grams) else null
        val typed = if (counted == null && saved == null && grams != filled) meal.typed(g) else null
        val diary = had.takeIf { saved == null && typed == null }
        run(Wait.Logging, "$g g", 0, g, had.words, request = endingOffers(Outcome.NOT_LOGGED, if (counted == null) g else 0, saved, typed) { link.logCarbs(g, diary) } ?: return close())
    }

    /** Check again, from Now or a result: asks the pump about [bolus]; it never sends one. */
    fun check(bolus: CurrentBolus) {
        bolusId = bolus.id
        run(Wait.Checking, units(bolus.hundredths), bolus.hundredths, bolus.carbs) { link.check(bolus.id) }
    }

    /** Cancel bolus, from Now. */
    fun cancel(bolus: CurrentBolus) {
        bolusId = bolus.id
        run(Wait.Canceling, units(bolus.hundredths), bolus.hundredths, bolus.carbs) { link.cancel(bolus.id) }
    }

    /** Stop, on Now's card: ends what is still to come of [extended] (#324). */
    fun stop(extended: RunningExtended) =
        run(Wait.Canceling, units(extended.hundredths), extended.hundredths, 0, stops = extended) { link.stop(extended) }

    /** The result's own button: Try again or Check again. */
    fun again() {
        val done = step as? Step.Answered ?: return
        done.stops?.let { return stop(it) }
        val id = bolusId
        when (done.answer.outcome) {
            Outcome.NOT_SENT -> if (suggested != null || !outdated()) (suggested ?: resend)?.invoke()
            Outcome.NOT_LOGGED -> log()
            Outcome.CANCEL_NO_ANSWER, Outcome.CANCELING ->
                if (id != null) run(Wait.Canceling, done.amount, done.hundredths, done.carbs) { link.cancel(id) }
            else -> if (id != null) run(Wait.Checking, done.amount, done.hundredths, done.carbs) { link.check(id) }
        }
    }

    fun close() = show(null)

    /** A result that closes by itself (Sent to pump, Bolus canceled, Logged), once it has been seen. */
    fun closeAnswered(done: Step.Answered) {
        if (step === done) show(null)
    }

    /** Try again on a bolus not sent: the same request again, still only while Bolus is offered. */
    private var resend: (() -> Unit)? = null

    private fun send(hundredths: Int, carbs: Int, request: suspend () -> Answer) {
        suggested = null
        resend = { send(hundredths, carbs, request) }
        if (!model.deliverable) return close()
        val saved = meal.behind("$carbs")
        run(Wait.Sending, units(hundredths), hundredths, carbs, request = endingOffers(Outcome.NOT_SENT, carbs, saved, if (saved == null) meal.typed(carbs) else null) { request().also { bolusId = it.id } } ?: return close())
    }

    /**
     * [request], a bolus or carbs. From now on no saved meal's carbs are offered, unless it ends in [nothing], when it is known that none were recorded.
     * Null when it is for the carbs of [saved] meals and the watch has used them since (#430). [typed] is one whose carbs he typed himself.
     * [grams] are the request's. The record joins it to its meals (#453), also to those in Carbs that he typed another number over, though the number is his own.
     */
    private fun endingOffers(nothing: Outcome, grams: Int, saved: MealEntry.Used?, typed: MealEntry.Saved?, request: suspend () -> Answer): (suspend () -> Answer)? {
        val spent = saved?.meals.orEmpty() + listOfNotNull(typed)
        val held = meal.take(saved?.meals.orEmpty()) ?: return null
        meal.spend(spent)
        val fed = spent.ifEmpty { if (grams > 0) meal.filled else emptyList() }
        return { request().also { if (it.outcome == nothing) meal.release(held, spent) else meal.fed(fed, bolus = nothing == Outcome.NOT_SENT, it.id, grams, typed = typed != null, it.entry) } }
    }

    private fun run(wait: Wait, amount: String, hundredths: Int, carbs: Int, had: String? = null, stops: RunningExtended? = null, request: suspend () -> Answer) {
        val working = Step.Working(wait, amount)
        show(working)
        scope.launch {
            val answer = request()
            if (step === working) show(Step.Answered(answer, amount, hundredths, carbs, had, stops))
        }
    }

    private fun show(next: Step?) {
        nextWaits = false
        step = next
    }

    private fun units(hundredths: Int) = "${NowModel.hundredths(hundredths)} U"

    companion object {
        /** Results that close by themselves, after [CLOSE_AFTER_MS]; the others wait for him. */
        val CLOSES = setOf(Outcome.SENT, Outcome.CANCELED, Outcome.LOGGED)
        const val CLOSE_AFTER_MS = 2_500L
        /** What Extended starts at: half now, and the rest over two hours. */
        private const val SHARE = 50
        private const val LATER_MINUTES = 120
        private const val SHARE_STEP = 10
        private const val MOST_NOW = 90
        private const val LATER_STEP = 30
        /** How long "Pre-bolus ended" and "15 g logged" offer Undo. */
        const val UNDO_FOR_MS = 10_000L

        private var instance: NowPanels? = null
        /** The process's panels, once there are any. */
        val current get() = instance

        /** The process's panels for [link], [pump], [rounds], [meals] and [claude]: an activity made again gets the same ones. Main thread only. */
        fun of(link: NowLink, pump: PumpLink, rounds: List<RoundOnNow>, meals: MealLink = MealLink.None, claude: ClaudeLink = ClaudeLink.None): NowPanels =
            instance?.takeIf { it.link === link && it.pump === pump && it.rounds == rounds && it.meals === meals && it.claude === claude }
                ?: NowPanels(link, pump, rounds, meals, claude, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)).also { instance = it }
    }
}
