package com.harmonichq.analysis.rows

/** One basal record: what the pump gave, and what its profile had programmed. */
data class BasalEvent(
    val t: WallTime,
    val deliveryType: String,
    val minutes: Double? = null,
    /** Units an hour, as given. */
    val rate: Double? = null,
    /** Units an hour, as the profile had it then. */
    val programmed: Double? = null,
)

/** One bolus. What the pump did not record is null. */
data class BolusEvent(
    val t: WallTime,
    val completion: String? = null,
    val units: Double? = null,
    val requested: Double? = null,
    val carbs: Double? = null,
    val bg: Double? = null,
    /** The pump's own mark that the size it worked out was changed. It does not say which way: [overrideGap] does. */
    val overridden: Int? = null,
    /** 1 for an extended bolus with its later part in it. */
    val extended: Int? = null,
    /** The pump's code for how the bolus was started. */
    val options: Int? = null,
    /** The parts of the bolus asked for, not of what was given. */
    val correctionUnits: Double? = null,
    val foodUnits: Double? = null,
    /** All insulin on board before this bolus, as the pump had it. */
    val onBoard: Double? = null,
    /** How much of an extended bolus was to be given at once, in percent, and the minutes that the rest was to take. */
    val immediatePercent: Int? = null,
    val extendedMinutes: Int? = null,
    /** The settings that the pump worked this bolus out with. */
    val correctionFactor: Double? = null,
    val carbRatio: Double? = null,
    val target: Double? = null,
    val number: Long? = null,
    /** When it ended, or for an extended one that runs, up to when [units] is known. */
    val ended: WallTime? = null,
) {
    /** Whether some of it was to be given later. */
    val isExtended: Boolean get() = options == 1 || options == 5 || extended == 1

    /** Whether it is an extended bolus whose later part is not known: [units] is then what was given at once (#324). */
    val incomplete: Boolean get() = isExtended && extended != 1

    /** The size asked for less the size that the pump worked out. Not known for an extended bolus, whose parts do not add up. */
    val overrideGap: Double?
        get() = if (isExtended || requested == null || foodUnits == null || correctionUnits == null) null
        else requested - (foodUnits + correctionUnits)

    /** Whether Control-IQ gave it by itself. Null where the pump did not say, or said something else. */
    val automatic: Boolean?
        get() = when (options) {
            3, 6 -> true
            0, 1, 2, 4, 5, 7 -> false
            else -> null
        }
}

/** One glucose reading for a five-minute slot. [bg] is null where the sensor gave none, or two readings disagree. */
data class CgmReading(val t: WallTime, val bg: Double?)

/** Something else the pump did: sleep, exercise, a site change. */
data class PumpEvent(val t: WallTime, val type: String, val minutes: Double? = null) {
    companion object {
        const val SITE_CHANGE = "Site/Cartridge Change"
    }
}

/** Carbs entered on the phone or the watch, or as the answer to a question. */
data class CarbEntry(
    val id: Long,
    val t: WallTime,
    /** Null only where [certainty] is `unknown`. */
    val grams: Double?,
    /** `exact`, `estimate` or `unknown`. */
    val certainty: String,
    /** `manual`, `rise-prompt` or `low-prompt`. */
    val source: String,
    val note: String?,
    val enteredAt: WallTime,
) {
    init {
        require(certainty in CERTAINTIES && source in SOURCES && (grams != null || certainty == "unknown")) { "not a carb entry" }
    }

    private companion object {
        val CERTAINTIES = setOf("exact", "estimate", "unknown")
        val SOURCES = setOf("manual", "rise-prompt", "low-prompt")
    }
}

/** An answer to one of Day's questions: which rule asked ([detector]), and the moment it asked about. */
data class PromptResponse(
    val id: Long,
    val detector: String,
    val anchor: WallTime,
    val answer: String,
    val carbEntryId: Long?,
    val answeredAt: WallTime,
)

/** A suggestion that was snoozed: when, by which [version] of the rules, and the [state] that it had then, as JSON. */
data class Snooze(val subject: String, val decidedAt: String, val version: String, val state: String)
