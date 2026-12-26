package com.harmonichq.analysis.insights

import com.harmonichq.analysis.carbratio.BlockRatio
import com.harmonichq.analysis.causes.Cause
import com.harmonichq.analysis.causes.Episode
import com.harmonichq.analysis.causes.Happening
import com.harmonichq.analysis.causes.Judgement
import com.harmonichq.analysis.causes.MealEaten
import com.harmonichq.analysis.causes.Rebounded
import com.harmonichq.analysis.causes.WentLow
import com.harmonichq.analysis.estimates.Frequency
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.WallTime
import java.security.MessageDigest

/** What can be a pattern: highs or lows that follow the same thing, by the [causes] that make it. */
enum class PatternKind(val key: String, val title: String, internal val causes: List<Cause>, internal val over: CountedOver, internal val chips: List<String>) {
    HIGHS_AFTER_MEALS("highs_after_meals", "Highs after meals", listOf(Cause.CARB_UNDERCOUNT, Cause.LATE_BOLUS), CountedOver.MEALS, listOf("highs", "meals")),
    LOWS_AFTER_MEALS("lows_after_meals", "Lows after meals", listOf(Cause.MEAL_OVER_DELIVERY), CountedOver.MEALS, listOf("lows", "meals")),
    HIGHS_AFTER_LOWS("highs_after_treating_lows", "Highs after treating lows", listOf(Cause.OVER_TREATED_LOW), CountedOver.LOWS, listOf("highs")),
    LOWS_AFTER_CORRECTIONS(
        "lows_after_correcting_highs", "Lows after correcting highs", listOf(Cause.STACKED_CORRECTIONS, Cause.CORRECTION_ON_BOARD), CountedOver.LOWS, listOf("lows", "corrections"),
    ),
    ;

    val subject: String get() = "pattern:$key"

    /** Whether a change of the carb ratio, up or down, answers it. */
    internal fun answeredBy(raise: Boolean): Boolean = when (this) {
        HIGHS_AFTER_MEALS -> !raise
        LOWS_AFTER_MEALS -> raise
        HIGHS_AFTER_LOWS, LOWS_AFTER_CORRECTIONS -> false
    }
}

/** A pattern in the history: how often it was [seen], and what is behind it. */
class Pattern(
    val kind: PatternKind,
    val seen: Frequency,
    val habits: List<Habit>,
    /** The priority of the carb ratio's changes, whichever way they go. Null where no carb ratio is behind it: none is set, or it is not about meals. */
    private val ratioPriority: Int?,
    /** The blocks whose carb ratio is to change in the way that answers it. */
    private val ratios: List<BlockRatio>,
) {
    private val worst: Habit? = habits.maxByOrNull { it.priority }

    /** Whether a new carb ratio is what it asks for, and not a [habit] to change. */
    val byRatio: Boolean = ratios.isNotEmpty() && (worst == null || ratioPriority!! > worst.priority)

    /** The habit that it asks to change. Null with neither. */
    val habit: Habit? = if (byRatio) null else worst

    val priority: Int? = if (byRatio) ratioPriority else habit?.priority

    /** What it asks for, by the name it is saved under. */
    val action: String? = if (byRatio) Parameter.CARB_RATIO.key else habit?.cause?.habit

    /** Whether the app has only one habit to tell of, which then stands for it. */
    val isOneHabit: Boolean = habits.size == 1 && ratioPriority == null

    /** Whether its place among the suggestions does not hold at the low end of what the habit's rate can be. */
    val wide: Boolean = habit != null && habit.footing != Footing.SURE

    internal val seriousness: String? = if (byRatio) RECURRING_LOW.takeIf { ratios.first().lowsRecur } else habit?.seriousness?.key

    /** Changes when something else is behind it, by the engine's own sum. */
    internal val fingerprint: String = sha256((habits.map { it.cause.habit } + listOfNotNull(ratioPriority?.let { setting(Parameter.CARB_RATIO) })).sorted().joinToString(",")).take(16)
}

internal const val RECURRING_LOW = "recurring_low"

internal fun setting(parameter: Parameter) = "setting:${parameter.key}"

internal fun sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

/**
 * The patterns there are. They are counted in [episodes] where each is judged by all that came up to five hours after
 * it, and [habits] come from those where it is judged up to the next: the engine has it so. [blocks] are the carb
 * ratios, and [ratioPriority] that of their changes.
 */
internal fun patterns(episodes: List<Episode>, habits: List<Habit>, blocks: List<BlockRatio>, ratioPriority: Int): List<Pattern> = PatternKind.entries.mapNotNull { kind ->
    val seen = Frequency(broughtOn(episodes, kind).size, count(episodes, kind.over))
    if (seen.times == 0) return@mapNotNull null
    Pattern(
        kind, seen, kind.causes.mapNotNull { cause -> habits.firstOrNull { it.cause == cause } },
        ratioPriority.takeIf { kind.over == CountedOver.MEALS && blocks.isNotEmpty() }, blocks.filter { it.moves && kind.answeredBy(it.raises) },
    )
}

internal val BlockRatio.raises: Boolean get() = suggested!! > block.ratio!!

/**
 * A meal or a low that a pattern counts, and [what] it is: a [MealEaten] or a [WentLow]. [start] is when what brought it
 * on was: a correction, and else the same as [t]. [told] is when Day tells of its cause: at the rebound of a low where that was
 * told apart, and else the same as [t]. [causes] are all of the pattern's that were found for it, in the pattern's order.
 */
class Counted internal constructor(val what: Happening, val start: WallTime, val told: WallTime, val causes: List<Cause>) {
    val t: WallTime get() = what.t
}

/**
 * The meals and lows that a pattern of this [kind] counts, each once: those that drove an episode with one of its
 * causes. One that has two causes starts where the first has it. Stacked corrections have the low that they brought on,
 * in whichever episode it is.
 */
internal fun broughtOn(episodes: List<Episode>, kind: PatternKind): List<Counted> {
    val lows = episodes.flatMap { it.happenings }.filterIsInstance<WentLow>()
    fun counted(one: Happening, judged: Judgement): Happening? = when (one) {
        is MealEaten, is WentLow -> one
        is Rebounded -> WentLow(one.low)
        else -> judged.nadir?.t?.let { nadir -> lows.firstOrNull { nadir in it.start..it.end } }
    }
    val found = LinkedHashMap<WallTime, Triple<Happening, WallTime, WallTime>>()
    for (cause in kind.causes) for (episode in episodes) {
        if (episode.driver?.cause != cause) continue
        val at = episode.driver.happening
        val judged = episode.judgements.flatten().first { it.cause == cause && it.silence == null }
        val brought = counted(at, judged) ?: continue
        val start = if (cause == Cause.STACKED_CORRECTIONS) at.t else judged.correction?.t ?: brought.t
        found.putIfAbsent(brought.t, Triple(brought, start, if (at is Rebounded) at.t else brought.t))
    }
    // A cause that drove nothing is told of all the same, as Day does.
    val causes = HashMap<WallTime, MutableSet<Cause>>()
    for (episode in episodes) for ((one, judgements) in episode.happenings.zip(episode.judgements)) for (judged in judgements) {
        if (judged.silence == null && judged.cause in kind.causes) counted(one, judged)?.let { causes.getOrPut(it.t, ::HashSet) += judged.cause }
    }
    return found.map { (t, one) -> Counted(one.first, one.second, one.third, kind.causes.filter { it in causes[t].orEmpty() }) }
}
