package com.harmonichq.data.store

import com.harmonichq.analysis.python.round

/**
 * The rows that pump events become, by table: the engine's `tandemsource_map.events_to_rows` on the records that
 * `PumpEvents` makes. A row has a value for each of its table's columns.
 */
internal class PumpRows private constructor(
    val basal: List<Map<String, Any?>>,
    val bolus: List<MutableMap<String, Any?>>,
    val cgm: List<Map<String, Any?>>,
    val iob: List<Map<String, Any?>>,
    val pump: List<Map<String, Any?>>,
) {
    companion object {
        /** Seconds from 1970 to 2008, where the pump counts from. */
        private const val EPOCH_2008 = 1_199_145_600L

        private val READINGS = setOf("LidCgmDataGxb", "LidCgmDataG7", "LidCgmDataFsl2")
        private val FILLS = setOf("LidCartridgeFilled", "LidCannulaFilled", "LidTubingFilled")

        /** By the pump's code for where a basal rate came from. */
        private val DELIVERY = mapOf(0L to "algorithmDelivery (control-iq suspension)", 1L to "profileDelivery", 2L to "tempDelivery")

        /** By the pump's code for how a bolus ended. */
        private val COMPLETION = mapOf(0L to "User Aborted", 1L to "Terminated by Alarm", 2L to "Terminated by Malfunction", 3L to "Completed",
            5L to "Bolus rejected", 6L to "Aborted by PLGS")

        /** The pump's word for a bolus that still runs. */
        private const val RUNNING = 1L

        /** The pump writes its basal every five minutes. A longer gap is time it told nothing of, so no rate counts for over twice that. */
        private const val BASAL_EVERY = 5.0
        private const val BASAL_AT_MOST = 10.0

        /** What the pump writes for a rate it does not give (#327). */
        private const val NO_RATE = 0xFFFFL

        fun of(events: List<Map<String, Any?>>): PumpRows {
            fun requests(n: Int) = events.filter { it["name"] == "LidBolusRequestedMsg$n" }.associateBy { it.whole("bolusId") }
            val (first, second, third) = (1..3).map(::requests)
            return PumpRows(
                basal(events.filter { it["name"] == "LidBasalDelivery" }),
                boluses(events) { e -> e.whole("bolusId").let { bolus(e, first[it], second[it], third[it]) } },
                events.filter { it["name"] in READINGS }.map(::reading),
                events.filter { it["name"] == "LidBgReadingTaken" }
                    .map { mapOf("seq_num" to it.whole("seqNum")!!, "t" to time(it), "iob" to it.number("iob"), "event_id" to "81") },
                events.mapNotNull(::pumpEvent),
            )
        }

        /** The readings among [events] whose moment is known. */
        fun readings(events: List<Map<String, Any?>>): List<LivedMoments.Reading> =
            events.filter { it["name"] in READINGS && it["readingMoment"] != null }.map { e ->
                val row = reading(e)
                LivedMoments.Reading(e.whole("readingMoment"), row["t"] as String, row["bg"] as Double?, e.whole("seqNum"), e.whole("readingPumpTime"))
            }

        /** The stored text of a time in seconds since 2008. */
        fun wallOfPump(seconds: Long) = wall(EPOCH_2008 + seconds)

        private fun time(event: Map<String, Any?>) = wallOfPump(event.whole("pumpTimeSec")!!)

        private fun basal(events: List<Map<String, Any?>>) = events.sortedBy { it.whole("epochSec")!! }.let { inOrder ->
            inOrder.mapIndexed { i, e ->
                val minutes = inOrder.getOrNull(i + 1)?.let { minOf((it.whole("epochSec")!! - e.whole("epochSec")!!) / 60.0, BASAL_AT_MOST) }
                mapOf(
                    "seq_num" to e.whole("seqNum")!!,
                    "t" to time(e),
                    "delivery_type" to (DELIVERY[e.whole("commandedRateSourceRaw")] ?: "algorithmDelivery"),
                    "duration_mins" to (minutes ?: BASAL_EVERY),
                    "basal_rate" to round(e.number("commandedRate")!! / 1000, 3),
                    "profile_basal_rate" to e.whole("profileBasalRate")?.takeIf { it != NO_RATE }?.let { round(it / 1000.0, 3) },
                )
            }
        }

        private fun reading(e: Map<String, Any?>): Map<String, Any?> = mapOf(
            // The reading's own time: the pump stores what a sensor sends late all at once. 0 is none.
            "t" to (e.whole("egvTimeStamp")?.takeIf { it != 0L }?.let(::wallOfPump) ?: time(e)),
            // LOW and HIGH have no number.
            "bg" to if ((e.whole("glucoseValueStatusRaw") ?: 0L) == 0L) e.number("currentGlucoseDisplayValue")!! else null,
            "type" to "EGV",
        )

        /**
         * A row for each bolus. The pump writes the end of what it gave at once, and an extended bolus's later part goes with it (#324): while
         * it runs the row has what was given so far, up to the pump's last word of it, and no completion. One with nothing at once is stored under
         * the one record of its later part's start, so that events cut off in the middle of it make no second row.
         */
        private fun boluses(events: List<Map<String, Any?>>, row: (Map<String, Any?>) -> MutableMap<String, Any?>): List<MutableMap<String, Any?>> {
            fun named(name: String) = events.filter { it["name"] == name }
            val progress = named("LidBolusDelivery").filter { it.whole("requestedLater")!! > 0 }.sortedBy { it.whole("seqNum") }.associateBy { it.whole("bolusId") }
            val ends = named("LidBolexCompleted").associateBy { it.whole("bolusId") }
            fun allLater(e: Map<String, Any?>) = progress[e.whole("bolusId")]?.whole("requestedNow") == 0L
            return (named("LidBolusCompleted").filterNot(::allLater) + named("LidBolexActivated").filter(::allLater)).map { e -> row(e).also { whole(it, progress[e.whole("bolusId")], ends[e.whole("bolusId")]) } }
        }

        /** Adds an extended bolus's later part to its [row], from the pump's last word on its [progress] and its [end]. */
        private fun whole(row: MutableMap<String, Any?>, progress: Map<String, Any?>?, end: Map<String, Any?>?) {
            val last = end ?: progress ?: return
            val atOnce = row["insulin"] as Double? ?: 0.0
            row["insulin"] = if (end != null) atOnce + end.number("insulinDelivered")!! else maxOf(atOnce, progress!!.number("deliveredTotal")!! / 1000)
            row["requested_insulin"] = if (progress != null) (progress.whole("requestedNow")!! + progress.whole("requestedLater")!!) / 1000.0
            else (row["requested_insulin"] as Double? ?: 0.0) + end!!.number("insulinRequested")!!
            if (end != null) row["completion"] = COMPLETION[end.whole("completionStatusRaw")] else if (progress!!.whole("statusRaw") == RUNNING) row["completion"] = null
            row["completion_t"] = time(last)
            row["extended"] = 1L
        }

        private fun bolus(end: Map<String, Any?>, first: Map<String, Any?>?, second: Map<String, Any?>?, third: Map<String, Any?>?): MutableMap<String, Any?> {
            val carbs = first?.number("carbAmount")?.takeIf { it > 0 }
            return linkedMapOf(
                "seq_num" to end.whole("seqNum")!!,
                "t" to time(end),
                "description" to "Bolus",
                "completion" to COMPLETION[end.whole("completionStatusRaw")],
                "insulin" to end.number("insulinDelivered"),
                "requested_insulin" to end.number("insulinRequested"),
                "carbs" to carbs,
                "bg" to first?.number("bg")?.takeIf { it > 0 },
                "user_override" to second?.whole("userOverrideRaw"),
                "extended" to 0L, // 1 once its later part is in it ([whole]). With [bolus_options] of an extended one, 0 says that part is not known.
                "completion_t" to time(end),
                "bolus_options" to second?.whole("optionsRaw"),
                "correction_insulin" to third?.number("correctionBolusSize"),
                "food_insulin" to third?.number("foodBolusSize"),
                "pump_iob" to first?.number("iob"),
                "selected_iob" to second?.whole("selectedIobRaw"),
                "standard_percent" to second?.whole("standardPercent"),
                "extended_duration" to second?.whole("duration"),
                "declined_correction" to second?.whole("declinedCorrectionRaw"),
                // 0 is the pump's "none", and a ratio counts only with carbs.
                "isf" to second?.number("isf")?.takeIf { it != 0.0 },
                "target_bg" to second?.number("targetBg")?.takeIf { it != 0.0 },
                "carb_ratio" to first?.number("carbRatioRaw")?.takeIf { it != 0.0 && carbs != null }?.let { round(it / 1000, 4) },
            )
        }

        private fun pumpEvent(e: Map<String, Any?>): Map<String, Any?>? {
            val (type, minutes) = when {
                e["name"] in FILLS -> "Site/Cartridge Change" to 0.0
                e["name"] == "LidPumpingSuspended" -> "User Suspended" to 0.0
                e["name"] != "LidAaUserModeChange" -> return null
                e.whole("currentUserModeRaw") == 1L -> "Sleep" to 0.0
                e.whole("currentUserModeRaw") == 2L -> "Exercise" to (e.number("exerciseTime") ?: 0.0)
                else -> return null
            }
            return mapOf("seq_num" to e.whole("seqNum")!!, "t" to time(e), "event_type" to type, "duration_mins" to minutes)
        }
    }
}
