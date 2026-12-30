package com.harmonichq.watch

/**
 * Meals he speaks into the watch (#430), as the watch link hands them on: his words are worked out as Meal on the phone does, and a meal's carbs are his to
 * use once it is saved. `meal` is the id the watch made for the recording. In the app it is the phone's own Meal; in the tests a fake.
 */
interface WatchMeals {
    /** The meal whose carbs the watch logged last. It outlives a link, which ends with the pump service. */
    var logged: String?

    /** Whether the phone can listen, or null when nothing is offered: SparkyFitness is not set up, or Android is too old. */
    val speak: WatchSpeak?

    /** He tapped the microphone on the watch while it was off: the phone may ask for it once more. */
    fun askForMicrophone()

    /** Works [words] out as the meal [meal]. It saves nothing. */
    suspend fun workOut(meal: String, words: String): WatchMeal

    /** Saves [meal] in SparkyFitness, unless it has it, if it still is as it was sent. */
    suspend fun save(meal: String): WatchSaved

    /** Takes the carbs of [meal] for a bolus or the carb log: true once, for a saved meal whose carbs were not used on either device. */
    suspend fun take(meal: String): Boolean

    /** The carbs [take] took were not sent or logged after all. */
    suspend fun giveBack(meal: String)

    /** The carbs [take] took went into the [bolus], or into the carb log, by the request [request], which had [grams]. For the phone's record alone (#453). */
    suspend fun fed(meal: String, request: String, bolus: Boolean, grams: Int)

    /**
     * [grams] he typed on the watch were sent in a [bolus] or logged, by the request [request]: whether they are those of a saved meal not used yet, which his food diary has.
     * They are used then.
     */
    suspend fun typed(grams: Int, request: String, bolus: Boolean): Boolean
}

/** What the state's `speak` says: it can listen, Harmonic was not opened since it last started, or it may not use the microphone. */
enum class WatchSpeak(val wire: String) { READY("ready"), OPEN("open"), MIC("mic") }

/** A meal as the watch shows it: its [foods] in Meal's order, what his words left out by name, and its [total] carbs, null while a food has none. */
data class WatchMeal(val foods: List<WatchFood>, val leftOut: List<String> = emptyList(), val total: Int? = null)

/** One food, with the line [under] it as Meal words it, and its [carbs], null when it has no figures. */
data class WatchFood(val name: String, val under: String, val unsure: Boolean, val carbs: Int?)

/** What came of a save, and [why] it was not. */
data class WatchSaved(val outcome: Outcome, val why: String? = null) {
    enum class Outcome(val wire: String) { SAVED("saved"), NOT_SAVED("notSaved"), CHANGED("changed") }
}
